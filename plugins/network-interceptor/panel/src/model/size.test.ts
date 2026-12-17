import assert from "node:assert/strict";
import test from "node:test";
import { fitsInputLimit, inputByteLength, MAX_INPUT_BYTES } from "./size.ts";

const ofBytes = (total: number): { d: string } => {
  const overhead = inputByteLength({ d: "" });
  return { d: "a".repeat(total - overhead) };
};

test("the limit is 57344 bytes", () => {
  assert.equal(MAX_INPUT_BYTES, 57344);
});

test("exactly 57344 bytes fits, 57345 does not", () => {
  assert.equal(inputByteLength(ofBytes(57344)), 57344);
  assert.equal(fitsInputLimit(ofBytes(57344)), true);
  assert.equal(fitsInputLimit(ofBytes(57345)), false);
});

test("counts UTF-8 bytes, not characters", () => {
  assert.equal(inputByteLength({ d: "한" }) - inputByteLength({ d: "" }), 3);
});
