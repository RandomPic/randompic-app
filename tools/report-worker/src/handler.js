export const MAX_BYTES = 65_536;
export const SCHEMA_VERSION = 1;

const APP_KEY_HEADER = "x-randompic-key";

/**
 * The categories the app's picker offers (bug-reporting.md §6, `ReportCategory` in shared/).
 * Anything else is refused: the category ends up in an issue title and a label.
 */
export const CATEGORIES = Object.freeze(["HOSTING", "JOINING", "IMPORTING", "VOTING", "REVEAL", "OTHER"]);

/** True when the Worker has its three secrets; an empty one counts as missing. */
function isConfigured(env) {
  return [env.APP_KEY, env.GITHUB_TOKEN, env.IP_HASH_KEY].every(isNonEmptyString);
}

function isNonEmptyString(value) {
  return typeof value === "string" && value.length > 0;
}

/** Constant-time string comparison to prevent timing attacks on the app key. */
function timingSafeEqual(a, b) {
  const encoder = new TextEncoder();
  const ab = encoder.encode(a);
  const bb = encoder.encode(b);
  if (ab.length !== bb.length) return false;
  let result = 0;
  for (let i = 0; i < ab.length; i++) {
    result |= ab[i] ^ bb[i];
  }
  return result === 0;
}

/**
 * Handles one bug report.
 *
 * Deliberately parses only schemaVersion and category. Everything else is
 * rendered as opaque text, so adding a DiagnosticEvent type in the app never
 * requires deploying this Worker.
 *
 * The client IP is used for rate limiting only. It is never logged, never
 * stored, and never written into an issue: the rate limiter keeps a keyed
 * fingerprint of it (index.js).
 */
export async function handleReport(request, env, deps) {
  if (env.INTAKE_ENABLED !== "true") {
    return new Response("intake disabled", { status: 503 });
  }
  // Audit S7: without APP_KEY, the prototype compared the header with undefined and let
  // requests without a key through. A Worker missing a secret refuses everything, before any
  // comparison.
  if (!isConfigured(env)) {
    return new Response("relay not configured", { status: 500 });
  }
  if (request.method !== "POST") {
    return new Response("method not allowed", { status: 405 });
  }
  if (!timingSafeEqual(request.headers.get(APP_KEY_HEADER) ?? "", env.APP_KEY)) {
    return new Response("unauthorized", { status: 401 });
  }

  const raw = await request.text();
  if (new TextEncoder().encode(raw).length > MAX_BYTES) {
    return new Response("payload too large", { status: 413 });
  }

  let report;
  try {
    report = JSON.parse(raw);
  } catch {
    return new Response("malformed json", { status: 400 });
  }
  if (report === null || typeof report !== "object" || Array.isArray(report)) {
    return new Response("malformed report", { status: 400 });
  }
  if (report.schemaVersion !== SCHEMA_VERSION) {
    return new Response("unsupported schema version", { status: 400 });
  }
  if (!CATEGORIES.includes(report.category)) {
    return new Response("unknown category", { status: 400 });
  }

  const ip = request.headers.get("cf-connecting-ip") ?? "unknown";
  const { allowed } = await deps.rateLimiter.check(ip);
  if (!allowed) {
    return new Response("rate limited", { status: 429 });
  }

  const result = await deps.createIssue(renderIssue(report));
  if (!result.ok) {
    return new Response("upstream failure", { status: 502 });
  }
  return new Response("created", { status: 201 });
}

function renderIssue(report) {
  // Checked against CATEGORIES by handleReport.
  const category = report.category;
  const version = report.app?.versionName ?? "unknown";
  const description = typeof report.userDescription === "string" ? report.userDescription : "";

  // Re-serialize the parsed object instead of embedding raw input to prevent
  // Markdown injection via embedded triple backticks.
  const safePayload = JSON.stringify(report, null, 2);

  return {
    title: `[${category}] ${firstLine(description)} (v${version})`,
    labels: ["from-app", `area:${category.toLowerCase()}`],
    body: [
      "## What the user reported",
      "",
      description || "_no description_",
      "",
      "## Diagnostics",
      "",
      "<details><summary>Full payload</summary>",
      "",
      "````json",
      safePayload,
      "````",
      "",
      "</details>",
    ].join("\n"),
  };
}

function firstLine(text) {
  const line = text.split("\n")[0].trim();
  if (!line) return "bug report";
  return line.length > 60 ? `${line.slice(0, 57)}...` : line;
}
