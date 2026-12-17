import assert from "node:assert/strict";
import test from "node:test";
import type { JsonObject } from "./json.ts";
import { OUTPUT_ONLY_FIELDS, toKnownRule } from "./known.ts";
import { contractRules } from "./test-support.ts";

const withoutOutputOnly = (rule: JsonObject): JsonObject =>
  Object.fromEntries(Object.entries(rule).filter(([key]) => !OUTPUT_ONLY_FIELDS.includes(key)));

const clone = (rule: JsonObject): JsonObject => JSON.parse(JSON.stringify(rule));

test("every contract example rule is known and keeps its values", () => {
  const rules = contractRules();
  assert.equal(rules.length, 5);
  for (const rule of rules) {
    const known = toKnownRule(rule);
    assert.ok(known, `${rule.id} should be known`);
    assert.deepEqual(known, withoutOutputOnly(rule));
  }
});

const mock = (): JsonObject => clone(contractRules()[0]);
const modify = (): JsonObject => clone(contractRules()[1]);

test("unknown values make a rule unknown", () => {
  const cases: Array<[string, (rule: JsonObject) => void, () => JsonObject]> = [
    ["action.type", (r) => ((r.action as JsonObject).type = "delay"), mock],
    ["op", (r) => (((r.action as JsonObject).operations as JsonObject[])[0].op = "setCookie"), modify],
    ["match.url.type", (r) => (((r.match as JsonObject).url as JsonObject).type = "regex"), mock],
    ["action.target", (r) => ((r.action as JsonObject).target = "both"), modify],
    [
      "body encoding",
      (r) => ((((r.action as JsonObject).response as JsonObject).body as JsonObject).encoding = "gzip"),
      mock,
    ],
    ["top-level field", (r) => (r.priority = 1), mock],
    ["match field", (r) => ((r.match as JsonObject).host = "a"), mock],
    [
      "header field",
      (r) => ((((r.action as JsonObject).response as JsonObject).headers as JsonObject[])[0].extra = 1),
      mock,
    ],
    [
      "patch op",
      (r) =>
        ((((r.action as JsonObject).operations as JsonObject[])[0].patch as JsonObject[])[0].op = "merge"),
      modify,
    ],
    ["enabled type", (r) => (r.enabled = "yes"), mock],
    ["field of another variant", (r) => ((r.action as JsonObject).target = "response"), mock],
    ["operation field of another op", (r) => (((r.action as JsonObject).operations as JsonObject[])[0].name = "x"), modify],
  ];
  for (const [label, change, make] of cases) {
    const rule = make();
    change(rule);
    assert.equal(toKnownRule(rule), null, label);
  }
});
