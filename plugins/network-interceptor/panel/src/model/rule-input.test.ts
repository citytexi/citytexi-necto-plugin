import assert from "node:assert/strict";
import test from "node:test";
import { OUTPUT_ONLY_FIELDS } from "./known.ts";
import { parseRule } from "./parse.ts";
import { moveInput, toggleInput } from "./rule-input.ts";
import { contractRules, schemaFailure } from "./test-support.ts";
import type { ListedRule } from "./types.ts";

const listed = (index: number, change: (raw: Record<string, unknown>) => void = () => {}): ListedRule => {
  const raw = JSON.parse(JSON.stringify(contractRules()[index]));
  change(raw);
  const rule = parseRule(raw);
  assert.ok(rule);
  return rule;
};

test("toggling sends the known rule with only enabled changed", () => {
  const rule = listed(0);
  const result = toggleInput(rule, false);
  assert.ok(result.ok);
  assert.equal(result.input.index, undefined);
  assert.equal(result.input.rule.enabled, false);
  assert.deepEqual({ ...result.input.rule, enabled: true }, rule.known);
  for (const field of OUTPUT_ONLY_FIELDS) assert.ok(!(field in result.input.rule));
  assert.equal(schemaFailure("rules.set", "input", result.input), null);
});

test("turning on an exhausted rule is refused", () => {
  const exhausted = listed(1);
  assert.equal(exhausted.remaining, 0);
  assert.deepEqual(toggleInput(exhausted, true), { ok: false, reason: "exhausted" });
});

test("an unknown rule is never resent", () => {
  const unknown = listed(0, (raw) => ((raw.action as Record<string, unknown>).type = "delay"));
  assert.deepEqual(toggleInput(unknown, false), { ok: false, reason: "unknown" });
});

test("moving sends only the moved rule at its final index", () => {
  const a = listed(0);
  const unknown = listed(2, (raw) => ((raw.action as Record<string, unknown>).type = "delay"));
  const c = listed(4);
  const rules = [a, unknown, c];
  const result = moveInput(rules, c.id, -1);
  assert.ok(result.ok);
  assert.deepEqual(result.input, { rule: c.known, index: 1 });
  assert.ok(!JSON.stringify(result.input).includes(unknown.id));
  assert.equal(schemaFailure("rules.set", "input", result.input), null);
  assert.deepEqual(moveInput(rules, a.id, -1), { ok: false, reason: "edge" });
  assert.deepEqual(moveInput(rules, c.id, 1), { ok: false, reason: "edge" });
  assert.deepEqual(moveInput(rules, unknown.id, 1), { ok: false, reason: "unknown" });
});

test("an exhausted rule is not moved, because remaining 0 is not a valid input", () => {
  const a = listed(0);
  const exhausted = listed(2, (raw) => {
    raw.enabled = false;
    raw.remaining = 0;
  });
  assert.equal(exhausted.remaining, 0);
  assert.deepEqual(moveInput([a, exhausted], exhausted.id, -1), { ok: false, reason: "exhausted" });
});
