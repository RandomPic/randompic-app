import { handleReport } from "./handler.js";

const HOUR_MS = 3_600_000;
const DAY_MS = 86_400_000;

/**
 * What stands for an IP address in Workers KV during one hour: HMAC-SHA-256 of the hour and the
 * address, under a secret of the Worker (issue #222).
 *
 * A plain hash would not do: every IPv4 address can be hashed in minutes. With the hour in it, two
 * fingerprints of one address cannot be linked from one hour to the next.
 */
async function fingerprint(ip, hour, secret) {
  const encoder = new TextEncoder();
  const algorithm = { name: "HMAC", hash: "SHA-256" };
  const key = await crypto.subtle.importKey("raw", encoder.encode(secret), algorithm, false, ["sign"]);
  const digest = await crypto.subtle.sign("HMAC", key, encoder.encode(`${hour}:${ip}`));
  return Array.from(new Uint8Array(digest), (byte) => byte.toString(16).padStart(2, "0")).join("");
}

/**
 * Per-IP fixed-window rate limiter backed by Workers KV. The address itself is never written: a
 * count is kept under its fingerprint, and expires an hour after the last report that it counted.
 *
 * KV is eventually consistent and lacks atomic increment, so concurrent
 * requests within the same window can bypass the limit. This is acceptable:
 * the app key requirement already filters casual abuse, and strict enforcement
 * is not worth the cost of a Durable Object for a bug-report intake.
 */
function rateLimiter(env) {
  return {
    async check(ip) {
      const hour = Math.floor(Date.now() / HOUR_MS);
      const windowKey = `rl:ip:${await fingerprint(ip, hour, env.IP_HASH_KEY)}`;
      const count = Number((await env.RATE_LIMIT.get(windowKey)) ?? 0);
      if (count >= Number(env.MAX_PER_IP_PER_HOUR)) return { allowed: false };
      await env.RATE_LIMIT.put(windowKey, String(count + 1), { expirationTtl: 3_600 });

      const dayKey = `rl:global:${Math.floor(Date.now() / DAY_MS)}`;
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
