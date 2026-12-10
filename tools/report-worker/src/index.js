import { handleReport } from "./handler.js";

/**
 * Per-IP fixed-window rate limiter backed by Workers KV.
 *
 * KV is eventually consistent and lacks atomic increment, so concurrent
 * requests within the same window can bypass the limit. This is acceptable:
 * the app key requirement already filters casual abuse, and strict enforcement
 * is not worth the cost of a Durable Object for a bug-report intake.
 */
function rateLimiter(env) {
  return {
    async check(ip) {
      const windowKey = `rl:${ip}:${Math.floor(Date.now() / 3_600_000)}`;
      const count = Number((await env.RATE_LIMIT.get(windowKey)) ?? 0);
      if (count >= Number(env.MAX_PER_IP_PER_HOUR)) return { allowed: false };
      await env.RATE_LIMIT.put(windowKey, String(count + 1), { expirationTtl: 3_600 });

      const dayKey = `rl:global:${Math.floor(Date.now() / 86_400_000)}`;
      const daily = Number((await env.RATE_LIMIT.get(dayKey)) ?? 0);
      if (daily >= Number(env.MAX_PER_DAY_GLOBAL)) return { allowed: false };
      await env.RATE_LIMIT.put(dayKey, String(daily + 1), { expirationTtl: 86_400 });

      return { allowed: true };
    },
  };
}

function githubIssueCreator(env) {
  return async (issue) => {
    const response = await fetch(`https://api.github.com/repos/${env.GITHUB_REPO}/issues`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${env.GITHUB_TOKEN}`,
        Accept: "application/vnd.github+json",
        "User-Agent": "randompic-report-relay",
        "Content-Type": "application/json",
      },
      body: JSON.stringify(issue),
    });
    return { ok: response.ok };
  };
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname !== "/report") {
      return new Response("not found", { status: 404 });
    }
    return handleReport(request, env, {
      rateLimiter: rateLimiter(env),
      createIssue: githubIssueCreator(env),
    });
  },
};
