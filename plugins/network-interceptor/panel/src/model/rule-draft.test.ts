import assert from "node:assert/strict";
import test from "node:test";
import { toKnownRule } from "./known.ts";
import { draftFromRule, newDraft, ruleFromDraft } from "./rule-draft.ts";
import { contractRules, schemaFailure } from "./test-support.ts";
import type { InputRule } from "./types.ts";

const known = (): InputRule[] =>
  contractRules().map((rule) => {
    const value = toKnownRule(rule);
    assert.ok(value);
    return value;
  });

test("draft round trip keeps every contract rule that can be sent", () => {
  for (const rule of known().filter((value) => value.remaining !== 0)) {
    const result = ruleFromDraft(draftFromRule(rule));
    assert.deepEqual(result.errors, []);
    assert.deepEqual(result.rule, rule);
    assert.equal(schemaFailure("rules.set", "input", { rule: result.rule }), null);
  }
});

test("an exhausted rule's draft asks for a new remaining count instead of sending 0", () => {
  const exhausted = known().find((value) => value.remaining === 0);
  assert.ok(exhausted);
  const draft = draftFromRule(exhausted);
  assert.equal(draft.remaining, "0");
  assert.deepEqual(ruleFromDraft(draft).errors, [{ path: "remaining", code: "remaining" }]);
  draft.remaining = "";
  const unlimited = ruleFromDraft(draft).rule;
  assert.ok(unlimited);
  assert.equal("remaining" in unlimited, false);
});

test("round trip tells an absent field from an empty one", () => {
  const base = known()[0];
  assert.equal(base.action.type, "mock");
  const variants: InputRule[] = [
    { ...base, name: "" },
    { ...base, action: { type: "mock", response: { status: 204, headers: [] } } },
    { ...base, action: { type: "mock", response: { status: 204 } } },
    { ...base, action: { type: "mock", response: { status: 200, body: { encoding: "utf8", data: "" } } } },
  ];
  delete (variants[2] as { name?: string }).name;
  for (const rule of variants) assert.deepEqual(ruleFromDraft(draftFromRule(rule)).rule, rule);
});

test("a new draft needs a URL value", () => {
  const result = ruleFromDraft(newDraft("id-1"));
  assert.equal(result.rule, null);
  assert.deepEqual(result.errors, [{ path: "urlValue", code: "required" }]);
});

test("a new draft with a URL is a mock rule with status 200", () => {
  const result = ruleFromDraft({ ...newDraft("id-1"), urlValue: "*" });
  assert.deepEqual(result.rule, {
    id: "id-1",
    enabled: true,
    match: { url: { type: "glob", value: "*" } },
    action: { type: "mock", response: { status: 200 } },
  });
});

test("invalid base64 body is a field error", () => {
  const draft = { ...newDraft("id-1"), urlValue: "*" };
  draft.mock = { ...draft.mock, body: { encoding: "base64", data: "@@" } };
  const result = ruleFromDraft(draft);
  assert.equal(result.rule, null);
  assert.deepEqual(result.errors, [{ path: "mock.body.data", code: "base64" }]);
});

test("setStatus on a request target is refused", () => {
  const draft = { ...newDraft("id-1"), urlValue: "*", actionType: "modify" as const };
  draft.modify = { target: "request", operations: [{ op: "setStatus", value: "200" }] };
  assert.deepEqual(ruleFromDraft(draft).errors, [{ path: "modify.operations.0", code: "setStatusTarget" }]);
});

test("modify needs at least one operation and valid patch text", () => {
  const draft = { ...newDraft("id-1"), urlValue: "*", actionType: "modify" as const };
  assert.deepEqual(ruleFromDraft(draft).errors, [{ path: "modify.operations", code: "operationsEmpty" }]);
  draft.modify = { target: "response", operations: [{ op: "patchJson", patchText: "[{" }] };
  assert.deepEqual(ruleFromDraft(draft).errors, [{ path: "modify.operations.0.patchText", code: "patchJson" }]);
});

test("switching the action type keeps only that variant's fields", () => {
  const rule = known()[0];
  const draft = { ...draftFromRule(rule), actionType: "breakpoint" as const, breakpointTarget: "response" as const };
  const result = ruleFromDraft(draft);
  assert.deepEqual(result.rule?.action, { type: "breakpoint", target: "response" });
});

test("field checks report draft paths", () => {
  const draft = {
    ...newDraft("id-1"),
    urlValue: "a\\",
    method: "get",
    remaining: "0",
    name: "n".repeat(201),
  };
  draft.mock = { status: "1000", headers: [{ name: "bad name", value: "ok" }], body: null };
  assert.deepEqual(ruleFromDraft(draft).errors, [
    { path: "name", code: "nameLength" },
    { path: "method", code: "method" },
    { path: "urlValue", code: "glob" },
    { path: "remaining", code: "remaining" },
    { path: "mock.status", code: "status" },
    { path: "mock.headers.0.name", code: "headerName" },
  ]);
});
