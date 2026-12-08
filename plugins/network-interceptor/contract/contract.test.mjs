import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { validate } from "../../../tools/necto-contract/schema.mjs";
import { lintManifest } from "../../../tools/necto-contract/manifest-lint.mjs";
import { extractExamples } from "../../../tools/necto-contract/doc-examples.mjs";
import { buildManifest } from "./schemas.mjs";

const manifestPath = fileURLToPath(new URL("../panel/manifest.json", import.meta.url));
const contractPath = fileURLToPath(new URL("../contract.md", import.meta.url));
const op = (id) => buildManifest().operations.find((o) => o.id === id);

const validRuleIn = {
  id: "r1",
  enabled: true,
  match: { url: { type: "glob", value: "*" } },
  action: { type: "breakpoint", target: "response" },
};
const validRuleOut = { ...validRuleIn, hitCount: 0 };

test("manifest lint 통과", () => assert.deepEqual(lintManifest(buildManifest()), []));

test("커밋된 manifest.json이 생성 결과와 같다", () => {
  assert.equal(readFileSync(manifestPath, "utf8"), JSON.stringify(buildManifest(), null, 2) + "\n");
});

test("id, 바인딩, 종류, timeoutMs", () => {
  const m = buildManifest();
  assert.equal(m.id, "com.citytexi.network-interceptor");
  assert.deepEqual(m.operations.map((o) => [o.id, o.binding.name, o.binding.version, o.kind, o.timeoutMs]), [
    ["rules.list", "necto.device.network-interceptor.rules.list", 1, "once", 3000],
    ["rules.set", "necto.device.network-interceptor.rules.set", 1, "once", 3000],
    ["rules.remove", "necto.device.network-interceptor.rules.remove", 1, "once", 3000],
    ["intercepts.observe", "necto.device.network-interceptor.intercepts.observe", 1, "stream", 0],
    ["intercepts.resume", "necto.device.network-interceptor.intercepts.resume", 1, "once", 3000],
  ]);
});

test("출력은 미래 값을 받는다", () => {
  const out = op("intercepts.observe").outputSchema;
  assert.equal(validate({ type: "someFutureEvent" }, out), null);
  assert.equal(validate({ rules: [{ ...validRuleOut, action: { type: "fail" } }] }, op("rules.list").outputSchema), null);
});

test("입력은 미지원 action과 오타를 거부", () => {
  const set = op("rules.set").inputSchema;
  assert.equal(validate({ rule: { ...validRuleIn, action: { type: "fail" } } }, set).path, "rule.action.type");
  assert.equal(validate({ rule: { ...validRuleIn, enabeld: true } }, set).path, "rule.enabeld");
});

test("응답 status: 출력은 범위 없음, 입력은 100–999", () => {
  const paused = {
    type: "paused",
    intercept: {
      id: "i1", ruleId: "r1", target: "response",
      pausedAtMilliseconds: 0, deadlineAtMilliseconds: 30000, remainingMilliseconds: 30000,
      request: { method: "GET", url: "https://a", headers: [] },
      response: { status: 999, headers: [] },
    },
  };
  assert.equal(validate(paused, op("intercepts.observe").outputSchema), null);
  const resume = op("intercepts.resume").inputSchema;
  assert.equal(validate({ interceptId: "i1", action: "continue", response: { status: 999 } }, resume), null);
  assert.equal(validate({ interceptId: "i1", action: "continue", response: { status: 1000 } }, resume).path, "response.status");
});

test("문서 예시가 manifest 스키마와 맞는다", () => {
  for (const ex of extractExamples(readFileSync(contractPath, "utf8"))) {
    const o = op(ex.operation); assert.ok(o, `line ${ex.line}: unknown operation ${ex.operation}`);
    const failure = validate(ex.json, ex.side === "input" ? o.inputSchema : o.outputSchema);
    if (ex.expect === "valid") assert.equal(failure, null, `line ${ex.line}: ${failure?.path} ${failure?.reason}`);
    else assert.notEqual(failure, null, `line ${ex.line}: invalid example passed`);
  }
});
test("모든 operation의 입력·출력 유효 예시가 문서에 있다", () => {
  const exs = extractExamples(readFileSync(contractPath, "utf8")).filter(e => e.expect === "valid");
  for (const o of buildManifest().operations) for (const side of ["input", "output"])
    assert.ok(exs.some(e => e.operation === o.id && e.side === side), `${o.id} ${side}`);
});
test("observe 예시에 paused와 ended가 있다", () => {
  const types = extractExamples(readFileSync(contractPath, "utf8"))
    .filter(e => e.operation === "intercepts.observe" && e.side === "output").map(e => e.json.type);
  assert.ok(types.includes("paused") && types.includes("ended"));
});
test("extractExamples는 태그 없는 json 블록을 무시하고 깨진 JSON은 줄 번호로 실패", () => {
  assert.deepEqual(extractExamples("```json\n{}\n```"), []);
  assert.throws(() => extractExamples("a\n```json rules.list input\n{\n```"), /line 2/);
});

const pausedEvent = (requestBody) => ({
  type: "paused",
  intercept: {
    id: "i1", ruleId: "r1", target: "request",
    pausedAtMilliseconds: 0, deadlineAtMilliseconds: 30000, remainingMilliseconds: 30000,
    request: { method: "POST", url: "https://a/", headers: [], body: requestBody },
  },
});

test("입력 remaining 0은 rules.set이 rule.remaining에서 거부", () => {
  const failure = validate({ rule: { ...validRuleIn, remaining: 0 } }, op("rules.set").inputSchema);
  assert.equal(failure?.path, "rule.remaining");
});

test("observe paused 이벤트의 요청 바디에 byteCount가 없으면 실패", () => {
  const out = op("intercepts.observe").outputSchema;
  assert.equal(validate(pausedEvent({ encoding: "utf8", data: "{}", byteCount: 2, isTruncated: false }), out), null);
  const failure = validate(pausedEvent({ encoding: "utf8", data: "{}", isTruncated: false }), out);
  assert.equal(failure?.path, "intercept.request.body.byteCount");
});

test("입력 바디 data는 57344자 이하, 출력 바디 data는 제한 없음", () => {
  const limit = 57344;
  const set = op("rules.set").inputSchema;
  const mockRule = (data) => ({ rule: { ...validRuleIn,
    action: { type: "mock", response: { status: 200, body: { encoding: "utf8", data } } } } });
  const replaceRule = (data) => ({ rule: { ...validRuleIn,
    action: { type: "modify", target: "request", operations: [{ op: "replaceBody", body: { encoding: "utf8", data } }] } } });
  assert.equal(validate(mockRule("a".repeat(limit)), set), null);
  assert.equal(validate(mockRule("a".repeat(limit + 1)), set)?.path, "rule.action.response.body.data");
  assert.equal(validate(replaceRule("a".repeat(limit + 1)), set)?.path, "rule.action.operations[0].body.data");
  const resume = op("intercepts.resume").inputSchema;
  const big = { encoding: "utf8", data: "a".repeat(limit + 1) };
  assert.equal(validate({ interceptId: "i1", action: "continue", request: { body: big } }, resume)?.path, "request.body.data");
  assert.equal(validate({ interceptId: "i1", action: "continue", response: { body: big } }, resume)?.path, "response.body.data");
  const out = op("intercepts.observe").outputSchema;
  assert.equal(validate(pausedEvent({ encoding: "utf8", data: "a".repeat(limit + 1), byteCount: limit + 1, isTruncated: false }), out), null);
});

test("출력 쪽 target과 encoding은 미래 값을 받고, 입력 쪽은 거부", () => {
  const out = op("intercepts.observe").outputSchema;
  const ev = pausedEvent({ encoding: "futureEncoding", data: "x", byteCount: 1, isTruncated: false });
  ev.intercept.target = "futureTarget";
  assert.equal(validate(ev, out), null);
  const list = op("rules.list").outputSchema;
  assert.equal(validate({ rules: [{ ...validRuleOut, action: { type: "breakpoint", target: "futureTarget" } }] }, list), null);
  const set = op("rules.set").inputSchema;
  assert.equal(validate({ rule: { ...validRuleIn, action: { type: "breakpoint", target: "futureTarget" } } }, set)?.path, "rule.action.target");
  const resume = op("intercepts.resume").inputSchema;
  assert.equal(validate({ interceptId: "i1", action: "continue", request: { body: { encoding: "futureEncoding", data: "" } } }, resume)?.path, "request.body.encoding");
});

test("observe paused 이벤트에 remainingMilliseconds가 없으면 실패", () => {
  const out = op("intercepts.observe").outputSchema;
  const ev = pausedEvent({ encoding: "utf8", data: "{}", byteCount: 2, isTruncated: false });
  assert.equal(validate(ev, out), null);
  delete ev.intercept.remainingMilliseconds;
  assert.equal(validate(ev, out)?.path, "intercept.remainingMilliseconds");
  const negative = pausedEvent({ encoding: "utf8", data: "{}", byteCount: 2, isTruncated: false });
  negative.intercept.remainingMilliseconds = -1;
  assert.equal(validate(negative, out)?.path, "intercept.remainingMilliseconds");
});
