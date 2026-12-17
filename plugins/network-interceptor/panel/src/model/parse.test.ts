import assert from "node:assert/strict";
import test from "node:test";
import { parseEvent, parseRemoveOutput, parseResumeOutput, parseRuleList } from "./parse.ts";
import { contractExamples } from "./test-support.ts";

test("parses the contract rules.list output", () => {
  const [output] = contractExamples("rules.list", "output");
  const rules = parseRuleList(output);
  assert.equal(rules.length, 2);
  assert.equal(rules[0].id, "6a0f3c5e-2b1d-4c8e-9f7a-1e2d3c4b5a69");
  assert.equal(rules[0].name, "프로필 목");
  assert.equal(rules[0].hitCount, 3);
  assert.equal(rules[0].remaining, undefined);
  assert.equal(rules[1].remaining, 0);
  assert.equal(rules[1].enabled, false);
  assert.equal(rules[1].lastError?.reason, "bodyNotJson");
  assert.deepEqual(rules[1].raw, (output as { rules: unknown[] }).rules[1]);
});

test("keeps an unknown lastError reason and skips rules without a string id", () => {
  const rules = parseRuleList({
    rules: [
      { id: 7, enabled: true },
      {
        id: "a",
        enabled: true,
        match: { url: { type: "glob", value: "*" } },
        action: { type: "breakpoint", target: "request" },
        hitCount: 0,
        lastError: { reason: "futureReason", message: "m", atMilliseconds: 1 },
      },
    ],
  });
  assert.equal(rules.length, 1);
  assert.equal(rules[0].lastError?.reason, "futureReason");
});

test("a malformed list is empty", () => {
  assert.deepEqual(parseRuleList(null), []);
  assert.deepEqual(parseRuleList({ rules: "no" }), []);
});

test("parses the contract intercepts.observe events, with unknown fields", () => {
  const events = contractExamples("intercepts.observe", "output");
  assert.equal(events.length, 3);
  const [request, response, ended] = events.map((event) => parseEvent({ ...(event as object), extra: 1 }));
  assert.equal(request?.type, "paused");
  assert.equal(request?.type === "paused" && request.intercept.request.body?.data, '{"itemId":42,"count":1}');
  assert.equal(response?.type === "paused" && response.intercept.response?.bodyUnavailable, "streamingBody");
  assert.deepEqual(ended, {
    type: "ended",
    interceptId: "c4d3e2f1-a0b9-4c8d-8e7f-6a5b4c3d2e1f",
    reason: "resumed",
  });
});

test("ignores unknown and malformed events", () => {
  assert.equal(parseEvent({ type: "future" }), null);
  assert.equal(parseEvent({ type: "paused" }), null);
  assert.equal(parseEvent({ type: "ended", reason: "resumed" }), null);
  assert.equal(parseEvent("paused"), null);
});

test("resume and remove outputs", () => {
  assert.deepEqual(parseResumeOutput({ resumed: false, reason: "weird" }), { resumed: false, reason: "weird" });
  assert.deepEqual(parseResumeOutput({ resumed: true }), { resumed: true });
  assert.deepEqual(parseResumeOutput({}), { resumed: false, reason: "invalidOutput" });
  assert.equal(parseRemoveOutput({ removed: true }), true);
  assert.equal(parseRemoveOutput({ removed: "yes" }), false);
});
