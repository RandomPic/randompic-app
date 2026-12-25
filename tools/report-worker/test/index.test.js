import { test } from "node:test";
import assert from "node:assert/strict";
import worker from "../src/index.js";

const HOUR_MS = 3_600_000;
const NOON = Date.UTC(2026, 11, 24, 12, 0, 0);
const ALICE = "203.0.113.1";
const BOB = "2001:db8::42";

/** Workers KV in memory: remembers every write, as an attacker reading the namespace would. */
function fakeKv() {
  const values = new Map();
  const writes = [];
  return {
    writes,
    get: async (key) => values.get(key) ?? null,
    put: async (key, value, options) => {
      values.set(key, value);
      writes.push({ key, value, options });
    },
  };
}

function relay(overrides = {}) {
  return {
    APP_KEY: "test-key",
    GITHUB_TOKEN: "gh-token",
    IP_HASH_KEY: "hash-key",
    GITHUB_REPO: "owner/randompic-triage",
    INTAKE_ENABLED: "true",
    MAX_PER_IP_PER_HOUR: "2",
    MAX_PER_DAY_GLOBAL: "100",
    RATE_LIMIT: fakeKv(),
    ...overrides,
  };
}

/** Sends one report from [ip]; GitHub is replaced, so nothing leaves the machine. */
async function send(env, ip) {
  const request = new Request("https://relay.example/report", {
    method: "POST",
    headers: { "x-randompic-key": "test-key", "cf-connecting-ip": ip },
    body: JSON.stringify({ schemaVersion: 1, category: "HOSTING", userDescription: "it froze" }),
  });
  return (await worker.fetch(request, env)).status;
}

function setUp(t) {
  t.mock.timers.enable({ apis: ["Date"], now: NOON });
  t.mock.method(globalThis, "fetch", async () => new Response("{}", { status: 201 }));
}

/** The keys that count one address, without the one that counts the whole day. */
function addressKeys(env) {
  return env.RATE_LIMIT.writes.map((write) => write.key).filter((key) => !key.startsWith("rl:global:"));
}

test("the client IP is never stored, neither as is nor as a hash anyone can recompute", async (t) => {
  setUp(t);
  for (const ip of [ALICE, BOB]) {
    const env = relay();
    assert.equal(await send(env, ip), 201);

    const stored = JSON.stringify(env.RATE_LIMIT.writes);
    assert.equal(stored.includes(ip), false, stored);

    // Four billion IPv4 addresses are quick to hash: only the secret keeps the address unknown.
    const other = relay({ IP_HASH_KEY: "another-key" });
    await send(other, ip);
    assert.equal(addressKeys(env).length, 1);
    assert.notEqual(addressKeys(env)[0], addressKeys(other)[0]);
  }
});

test("what counts an address is erased an hour after its last report", async (t) => {
  setUp(t);
  const env = relay();
  await send(env, ALICE);
  const write = env.RATE_LIMIT.writes.find(({ key }) => !key.startsWith("rl:global:"));
  assert.deepEqual(write.options, { expirationTtl: 3_600 });
});

test("reports from one address share the hourly limit, and other addresses keep theirs", async (t) => {
  setUp(t);
  const env = relay();
  assert.equal(await send(env, ALICE), 201);
  assert.equal(await send(env, ALICE), 201);
  assert.equal(await send(env, ALICE), 429);
  assert.equal(await send(env, BOB), 201);
});

test("the next hour starts a new count, under a key that cannot be linked to the last one", async (t) => {
  setUp(t);
  const env = relay({ MAX_PER_IP_PER_HOUR: "1" });
  assert.equal(await send(env, ALICE), 201);
  assert.equal(await send(env, ALICE), 429);
  t.mock.timers.tick(HOUR_MS);
  assert.equal(await send(env, ALICE), 201);

  const fingerprints = addressKeys(env).map((key) => key.split(":").at(-1));
  assert.equal(fingerprints.length, 2);
  assert.notEqual(fingerprints[0], fingerprints[1]);
});

test("the daily limit counts every address together", async (t) => {
  setUp(t);
  const env = relay({ MAX_PER_DAY_GLOBAL: "2" });
  assert.equal(await send(env, "198.51.100.1"), 201);
  assert.equal(await send(env, "198.51.100.2"), 201);
  assert.equal(await send(env, "198.51.100.3"), 429);
});
