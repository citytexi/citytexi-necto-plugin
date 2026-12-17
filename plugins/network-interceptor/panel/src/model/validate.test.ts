import assert from "node:assert/strict";
import test from "node:test";
import {
  bodyByteLength,
  decodeBase64,
  isAbsoluteHttpUrl,
  isHeaderName,
  isHeaderValue,
  isJsonPointer,
  isMethod,
  isRemaining,
  isRuleId,
  isRuleName,
  isStatus,
  isUrlValue,
  isValidGlob,
  MAX_BODY_BYTES,
  validateBody,
  validateHeaders,
  validatePatch,
} from "./validate.ts";

test("header value rejects non-ascii and CRLF", () => {
  assert.equal(isHeaderValue("a\r\nb"), false);
  assert.equal(isHeaderValue("한"), false);
  assert.equal(isHeaderValue("\u0000"), false);
  assert.equal(isHeaderValue("a\tb c"), true);
  assert.equal(isHeaderValue(""), true);
});

test("header name is an RFC 9110 token", () => {
  assert.equal(isHeaderName("X-A"), true);
  assert.equal(isHeaderName("!#$%&'*+-.^_`|~09Az"), true);
  assert.equal(isHeaderName("X A"), false);
  assert.equal(isHeaderName(""), false);
  assert.equal(isHeaderName("X:A"), false);
});

test("validateHeaders reports each bad field by path", () => {
  assert.deepEqual(
    validateHeaders(
      [
        { name: "ok", value: "fine" },
        { name: "bad name", value: "x\n" },
      ],
      "mock.headers",
    ),
    [
      { path: "mock.headers.1.name", code: "headerName" },
      { path: "mock.headers.1.value", code: "headerValue" },
    ],
  );
});

test("method is an uppercase token of 1 to 32 characters", () => {
  assert.equal(isMethod("GET"), true);
  assert.equal(isMethod("M-SEARCH"), true);
  assert.equal(isMethod("A".repeat(32)), true);
  assert.equal(isMethod("A".repeat(33)), false);
  assert.equal(isMethod("get"), false);
  assert.equal(isMethod(""), false);
});

test("status is an integer from 100 to 999, remaining at least 1", () => {
  assert.equal(isStatus(100), true);
  assert.equal(isStatus(999), true);
  assert.equal(isStatus(99), false);
  assert.equal(isStatus(1000), false);
  assert.equal(isStatus(200.5), false);
  assert.equal(isRemaining(1), true);
  assert.equal(isRemaining(0), false);
  assert.equal(isRemaining(1.5), false);
});

test("glob must not end with a single escaping backslash", () => {
  assert.equal(isValidGlob("a\\"), false);
  assert.equal(isValidGlob("a\\\\"), true);
  assert.equal(isValidGlob("a\\\\\\"), false);
  assert.equal(isValidGlob("*"), true);
});

test("JSON Pointer", () => {
  assert.equal(isJsonPointer(""), true);
  assert.equal(isJsonPointer("/a/~0/~1"), true);
  assert.equal(isJsonPointer("a"), false);
  assert.equal(isJsonPointer("/~2"), false);
  assert.equal(isJsonPointer("/a~"), false);
});

test("patch field combinations", () => {
  assert.deepEqual(validatePatch([{ op: "replace", path: "/a", value: null }], "p"), []);
  assert.deepEqual(validatePatch([{ op: "move", path: "/a" }], "p"), [{ path: "p.0.from", code: "jsonPointer" }]);
  assert.deepEqual(validatePatch([{ op: "add", path: "/a" }], "p"), [{ path: "p.0.value", code: "required" }]);
  assert.deepEqual(validatePatch([{ op: "merge", path: "/a" }], "p"), [{ path: "p.0.op", code: "patch" }]);
  assert.deepEqual(validatePatch([{ op: "remove", path: "a" }], "p"), [{ path: "p.0.path", code: "jsonPointer" }]);
  assert.deepEqual(validatePatch({}, "p"), [{ path: "p", code: "patch" }]);
});

test("base64 decoding is strict", () => {
  assert.deepEqual(Array.from(decodeBase64("eyJ9") ?? []), [123, 34, 125]);
  assert.deepEqual(Array.from(decodeBase64("") ?? [9]), []);
  assert.equal(decodeBase64("abc"), null);
  assert.equal(decodeBase64("a b="), null);
  assert.equal(decodeBase64("@@@@"), null);
});

test("body byte length and the 524288-byte limit", () => {
  assert.equal(MAX_BODY_BYTES, 524288);
  assert.equal(bodyByteLength({ encoding: "utf8", data: "한" }), 3);
  assert.equal(bodyByteLength({ encoding: "base64", data: "@@" }), null);
  const atLimit = Buffer.alloc(MAX_BODY_BYTES).toString("base64");
  const overLimit = Buffer.alloc(MAX_BODY_BYTES + 1).toString("base64");
  assert.deepEqual(validateBody({ encoding: "base64", data: atLimit }, "b"), []);
  assert.deepEqual(validateBody({ encoding: "base64", data: overLimit }, "b"), [{ path: "b.data", code: "bodyTooLarge" }]);
  assert.deepEqual(validateBody({ encoding: "base64", data: "@@" }, "b"), [{ path: "b.data", code: "base64" }]);
});

test("absolute http and https URLs only", () => {
  assert.equal(isAbsoluteHttpUrl("https://a.example/x"), true);
  assert.equal(isAbsoluteHttpUrl("http://localhost:8080/"), true);
  assert.equal(isAbsoluteHttpUrl("ftp://a"), false);
  assert.equal(isAbsoluteHttpUrl("/rel"), false);
  assert.equal(isAbsoluteHttpUrl("not a url"), false);
});

test("length limits of id, name and url value", () => {
  assert.equal(isRuleId("a"), true);
  assert.equal(isRuleId("a".repeat(128)), true);
  assert.equal(isRuleId(""), false);
  assert.equal(isRuleId("a".repeat(129)), false);
  assert.equal(isRuleName("a".repeat(200)), true);
  assert.equal(isRuleName("a".repeat(201)), false);
  assert.equal(isUrlValue("a"), true);
  assert.equal(isUrlValue(""), false);
});
