import assert from "node:assert/strict";
import test from "node:test";
import { toKnownRule } from "../model/known.ts";
import { schemaFailure } from "../model/test-support.ts";
import type { InputRule, RequestValue } from "../model/types.ts";
import { MockRejection, SAMPLE_RULES, createMockStore } from "./mock-store.ts";

const rule = (id: string, extra: Partial<InputRule> = {}): InputRule => ({
  id,
  enabled: true,
  match: { url: { type: "glob", value: `https://${id}.example.com/*` } },
  action: { type: "breakpoint", target: "request" },
  ...extra,
});

const ids = (store: ReturnType<typeof createMockStore>): string[] =>
  store.list().rules.map((value) => value.id as string);

const abc = () => createMockStore([rule("a"), rule("b"), rule("c")] as never[], () => 1000);

const request: RequestValue = { method: "GET", url: "https://api.example.com/x", headers: [] };

test("index is the final position (contract section 3 examples)", () => {
  let store = abc();
  store.set({ rule: rule("a"), index: 2 });
  assert.deepEqual(ids(store), ["b", "c", "a"]);
  store = abc();
  store.set({ rule: rule("d"), index: 1 });
  assert.deepEqual(ids(store), ["a", "d", "b", "c"]);
  store = abc();
  store.set({ rule: rule("d"), index: 9 });
  assert.deepEqual(ids(store), ["a", "b", "c", "d"]);
});

test("without index a replaced rule stays and a new one goes last", () => {
  const store = abc();
  store.set({ rule: rule("b", { name: "B" }) });
  store.set({ rule: rule("d") });
  assert.deepEqual(ids(store), ["a", "b", "c", "d"]);
  assert.equal(store.list().rules[1].name, "B");
});

test("replacing keeps hitCount and lastHit and drops lastError", () => {
  const store = createMockStore(
    [
      {
        ...rule("a"),
        hitCount: 4,
        lastHitAtMilliseconds: 99,
        lastError: { reason: "bodyNotJson", message: "m", atMilliseconds: 98 },
      },
    ] as never[],
    () => 1000,
  );
  const output = store.set({ rule: rule("a", { name: "새" }) });
  const listed = store.list().rules[0];
  assert.equal(listed.hitCount, 4);
  assert.equal(listed.lastHitAtMilliseconds, 99);
  assert.equal("lastError" in listed, false);
  assert.deepEqual(output.rule, listed);
  assert.equal(schemaFailure("rules.set", "output", output), null);
});

test("a new rule starts with hitCount 0", () => {
  const store = abc();
  assert.equal(store.set({ rule: rule("d") }).rule.hitCount, 0);
});

test("core rejections", () => {
  const store = abc();
  assert.throws(() => store.set({ rule: rule("a", { remaining: 0 }) }), MockRejection);
  assert.throws(
    () => store.set({ rule: rule("a", { match: { url: { type: "glob", value: "https://x/\\" } } }) }),
    (error: unknown) => error instanceof MockRejection && error.code === "INVALID_INPUT",
  );
  assert.throws(() => store.set({ rule: rule("a", { name: "가".repeat(20000) }) }), MockRejection);
  assert.deepEqual(ids(store), ["a", "b", "c"]);
});

test("remove", () => {
  const store = abc();
  assert.deepEqual(store.remove({ id: "b" }), { removed: true });
  assert.deepEqual(store.remove({ id: "zzz" }), { removed: false });
  assert.deepEqual(ids(store), ["a", "c"]);
});

test("resume ends once; a second resume is alreadyEnded; an unknown id is notFound", () => {
  const store = abc();
  const intercept = store.pause("request", request);
  assert.equal(store.pending().length, 1);
  const first = store.resume({ interceptId: intercept.id, action: "continue" });
  assert.deepEqual(first.output, { resumed: true });
  assert.deepEqual(first.ended, { type: "ended", interceptId: intercept.id, reason: "resumed" });
  assert.deepEqual(store.resume({ interceptId: intercept.id, action: "abort" }).output, {
    resumed: false,
    reason: "alreadyEnded",
  });
  assert.deepEqual(store.resume({ interceptId: "nope", action: "continue" }).output, {
    resumed: false,
    reason: "notFound",
  });
  assert.equal(store.pending().length, 0);
});

test("abort ends with aborted", () => {
  const store = abc();
  const intercept = store.pause("request", request);
  assert.equal(store.resume({ interceptId: intercept.id, action: "abort" }).ended?.reason, "aborted");
});

test("pause, expire and endAll", () => {
  let time = 1000;
  const store = createMockStore([], () => time);
  const one = store.pause("request", request, undefined, 3000);
  const two = store.pause("response", request, { status: 200, headers: [] });
  assert.equal(one.remainingMilliseconds, 3000);
  assert.equal(one.deadlineAtMilliseconds, 4000);
  time = 2500;
  assert.equal(store.pending()[0].remainingMilliseconds, 1500);
  time = 9000;
  assert.equal(store.pending()[0].remainingMilliseconds, 0);
  assert.deepEqual(store.expire(one.id), { type: "ended", interceptId: one.id, reason: "timeout" });
  assert.equal(store.expire(one.id), null);
  assert.deepEqual(store.endAll("disconnected"), [{ type: "ended", interceptId: two.id, reason: "disconnected" }]);
  assert.equal(store.pending().length, 0);
  for (const intercept of [one, two]) {
    assert.equal(schemaFailure("intercepts.observe", "output", { type: "paused", intercept }), null);
  }
});

test("sample rules cover the cases the screen must show", () => {
  const store = createMockStore(SAMPLE_RULES, () => 1000);
  const listed = store.list();
  assert.equal(schemaFailure("rules.list", "output", listed), null);
  const rules = listed.rules;
  assert.ok(rules.length >= 3);
  assert.ok(rules.some((value) => value.remaining === 0));
  assert.ok(rules.some((value) => (value.action as { type: string }).type === "delay"));
  assert.ok(rules.some((value) => toKnownRule(value) === null));
  assert.ok(rules.some((value) => JSON.stringify(value.match).length > 120));
  const reasons = rules.map((value) => (value.lastError as { reason?: string } | undefined)?.reason);
  assert.ok(reasons.includes("bodyNotJson"));
  assert.ok(reasons.some((reason) => reason !== undefined && reason !== "bodyNotJson"));
});
