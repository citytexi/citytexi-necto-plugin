import test from "node:test";
import assert from "node:assert/strict";
import { validate } from "./schema.mjs";

test("required 누락은 경로와 함께 실패", () => {
  assert.deepEqual(validate({}, { type: "object", required: ["id"] }), { path: "id", reason: "is required" });
});
test("닫힌 object의 선언 안 된 키", () => {
  assert.equal(validate({ a: { x: 1 } }, { properties: { a: { properties: {}, additionalProperties: false } } }).path, "a.x");
});
test("배열 원소 경로", () => {
  assert.equal(validate([1, "x"], { items: { type: "number" } }).path, "[1]");
});
test("문자열 길이는 코드 포인트로 센다", () => {
  assert.equal(validate("😀", { maxLength: 1 }), null);
  assert.equal(validate("한글", { maxLength: 2 }), null);
});
test("integer는 소수를 거부", () => {
  assert.equal(validate(1.5, { type: "integer" }).reason, "must be of type integer");
  assert.equal(validate(2, { type: "integer" }), null);
});
test("지원하지 않는 키워드는 무시", () => {
  assert.equal(validate("x", { oneOf: [{ type: "number" }], pattern: "^y$" }), null);
});
test("타입 배열은 검증하지 않는다", () => {
  assert.equal(validate(1, { type: ["string", "null"] }), null);
});
test("enum은 깊은 같음", () => {
  assert.equal(validate({ a: 1 }, { enum: [{ a: 1 }] }), null);
  assert.equal(validate("c", { enum: ["a", "b"] }).reason, "is not one of the allowed values");
});
test("null은 type null만 통과", () => {
  assert.equal(validate(null, { type: "object" }).reason, "must be of type object");
});
