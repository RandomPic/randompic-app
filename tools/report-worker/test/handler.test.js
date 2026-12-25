import { test } from "node:test";
import assert from "node:assert/strict";
import { CATEGORIES, handleReport, MAX_BYTES } from "../src/handler.js";

const APP_KEY = "test-key";

function env(overrides = {}) {
  return {
    APP_KEY,
    GITHUB_TOKEN: "gh-token",
    IP_HASH_KEY: "hash-key",
    GITHUB_REPO: "owner/randompic-triage",
    INTAKE_ENABLED: "true",
    ...overrides,
  };
}

function request(body, { key = APP_KEY, ip = "203.0.113.1" } = {}) {
  return new Request("https://relay.example/report", {
    method: "POST",
    headers: {
      "content-type": "application/json",
      "x-randompic-key": key,
      "cf-connecting-ip": ip,
    },
    body: typeof body === "string" ? body : JSON.stringify(body),
  });
}

const validReport = {
  schemaVersion: 1,
  category: "HOSTING",
  userDescription: "the photo never appeared",
  app: { versionName: "1.0", versionCode: 1, buildType: "release", gitSha: "abc1234" },
  device: { manufacturer: "Google", model: "Pixel 8", apiLevel: 35 },
  events: [],
};

function deps() {
  const created = [];
  return {
    created,
    createIssue: async (issue) => {
      created.push(issue);
      return { ok: true };
    },
    rateLimiter: { check: async () => ({ allowed: true }) },
  };
}

test("a valid report creates an issue", async () => {
  const d = deps();
  const response = await handleReport(request(validReport), env(), d);

  assert.equal(response.status, 201);
  assert.equal(d.created.length, 1);
  assert.match(d.created[0].title, /HOSTING/);
  assert.match(d.created[0].body, /the photo never appeared/);
});

test("the client IP never reaches the issue", async () => {
  const d = deps();
  await handleReport(request(validReport), env(), d);
  assert.equal(d.created[0].body.includes("203.0.113.1"), false);
  assert.equal(JSON.stringify(d.created[0]).includes("203.0.113.1"), false);
});

test("a wrong app key is rejected", async () => {
  const d = deps();
  const response = await handleReport(request(validReport, { key: "wrong" }), env(), d);
  assert.equal(response.status, 401);
  assert.equal(d.created.length, 0);
});

test("malformed JSON is rejected", async () => {
  const d = deps();
  const response = await handleReport(request("{ not json"), env(), d);
  assert.equal(response.status, 400);
  assert.equal(d.created.length, 0);
});

test("an unknown schema version is rejected", async () => {
  const d = deps();
  const response = await handleReport(
    request({ ...validReport, schemaVersion: 999 }),
    env(),
    d
  );
  assert.equal(response.status, 400);
});

test("an oversized payload is rejected", async () => {
  const d = deps();
  const huge = { ...validReport, userDescription: "x".repeat(MAX_BYTES + 1) };
  const response = await handleReport(request(huge), env(), d);
  assert.equal(response.status, 413);
  assert.equal(d.created.length, 0);
});

test("a rate-limited request is rejected without creating an issue", async () => {
  const d = deps();
  d.rateLimiter = { check: async () => ({ allowed: false }) };
  const response = await handleReport(request(validReport), env(), d);
  assert.equal(response.status, 429);
  assert.equal(d.created.length, 0);
});

test("intake can be disabled by configuration", async () => {
  const d = deps();
  const response = await handleReport(request(validReport), env({ INTAKE_ENABLED: "false" }), d);
  assert.equal(response.status, 503);
  assert.equal(d.created.length, 0);
});

test("unknown event types are passed through untouched", async () => {
  const d = deps();
  const withFutureEvent = {
    ...validReport,
    events: [{ type: "an_event_type_added_later", atMs: 10, somethingNew: 3 }],
  };
  const response = await handleReport(request(withFutureEvent), env(), d);

  assert.equal(response.status, 201);
  assert.match(d.created[0].body, /an_event_type_added_later/);
});

test("a non-POST request is rejected with 405", async () => {
  const d = deps();
  const getRequest = new Request("https://relay.example/report", {
    method: "GET",
    headers: {
      "x-randompic-key": APP_KEY,
      "cf-connecting-ip": "203.0.113.1",
    },
  });
  const response = await handleReport(getRequest, env(), d);
  assert.equal(response.status, 405);
  assert.equal(d.created.length, 0);
});

test("an upstream GitHub failure returns 502", async () => {
  const d = deps();
  d.createIssue = async () => ({ ok: false });
  const response = await handleReport(request(validReport), env(), d);
  assert.equal(response.status, 502);
  assert.equal(d.created.length, 0);
});

// --- Audit S7 and the category allow-list (issue #38) ------------------------------------

for (const missing of ["APP_KEY", "GITHUB_TOKEN", "IP_HASH_KEY"]) {
  test(`a relay without ${missing} refuses every report`, async () => {
    for (const value of [undefined, ""]) {
      const d = deps();
      // With APP_KEY unset, a request without the header used to pass the comparison.
      const withoutKey = new Request("https://relay.example/report", {
        method: "POST",
        headers: { "content-type": "application/json", "cf-connecting-ip": "203.0.113.1" },
        body: JSON.stringify(validReport),
      });
      for (const req of [withoutKey, request(validReport)]) {
        const response = await handleReport(req, env({ [missing]: value }), d);
        assert.equal(response.status, 500, `${missing}=${value}`);
      }
      assert.equal(d.created.length, 0);
    }
  });
}

test("a request without the key header is rejected", async () => {
  const d = deps();
  const noHeader = new Request("https://relay.example/report", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(validReport),
  });
  const response = await handleReport(noHeader, env(), d);
  assert.equal(response.status, 401);
  assert.equal(d.created.length, 0);
});

test("every category of the app's picker is accepted", async () => {
  for (const category of CATEGORIES) {
    const d = deps();
    const response = await handleReport(request({ ...validReport, category }), env(), d);
    assert.equal(response.status, 201, category);
    assert.deepEqual(d.created[0].labels, ["from-app", `area:${category.toLowerCase()}`]);
  }
});

test("an unknown or missing category is rejected", async () => {
  for (const category of ["hosting", "BILLING", "OTHER] @everyone", "", 3, null, undefined]) {
    const d = deps();
    const response = await handleReport(request({ ...validReport, category }), env(), d);
    assert.equal(response.status, 400, String(category));
    assert.equal(d.created.length, 0);
  }
});

test("a report that is not an object is rejected", async () => {
  for (const body of ["null", "[]", "42", '"text"']) {
    const d = deps();
    const response = await handleReport(request(body), env(), d);
    assert.equal(response.status, 400, body);
    assert.equal(d.created.length, 0);
  }
});

test("the kill switch still works on a relay missing its secrets", async () => {
  const d = deps();
  const response = await handleReport(request(validReport), env({ INTAKE_ENABLED: "false", APP_KEY: undefined }), d);
  assert.equal(response.status, 503);
});
