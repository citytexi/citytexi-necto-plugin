import assert from "node:assert/strict";
import test from "node:test";
import { parseEvent } from "./parse.ts";
import { buildResume, canEditBody, draftFromIntercept, isKnownTarget } from "./resume.ts";
import { contractExamples, schemaFailure } from "./test-support.ts";
import type { Intercept } from "./types.ts";

const intercepts = (): Intercept[] =>
  contractExamples("intercepts.observe", "output")
    .map((event) => parseEvent(event))
    .filter((event) => event?.type === "paused")
    .map((event) => (event as { intercept: Intercept }).intercept);

const requestIntercept = (): Intercept => intercepts()[0];
const responseIntercept = (): Intercept => intercepts()[1];

const passesSchema = (input: unknown): void => assert.equal(schemaFailure("intercepts.resume", "input", input), null);

test("contract examples: one request and one response intercept", () => {
  assert.equal(requestIntercept().target, "request");
  assert.equal(responseIntercept().target, "response");
});

test("apply with only the body changed sends only the body", () => {
  const intercept = requestIntercept();
  const draft = draftFromIntercept(intercept);
  assert.ok(draft.body);
  draft.body = { encoding: "utf8", data: '{"itemId":42,"count":3}' };
  const result = buildResume(intercept, draft, "apply");
  assert.deepEqual(result.errors, []);
  assert.deepEqual(result.input, {
    interceptId: intercept.id,
    action: "continue",
    request: { body: { encoding: "utf8", data: '{"itemId":42,"count":3}' } },
  });
  passesSchema(result.input);
});

test("changing one header sends the whole header array", () => {
  const intercept = requestIntercept();
  const draft = draftFromIntercept(intercept);
  draft.headers[1].value = "Bearer xyz";
  const result = buildResume(intercept, draft, "apply");
  assert.deepEqual(result.input?.request, {
    headers: [
      { name: "Content-Type", value: "application/json" },
      { name: "Authorization", value: "Bearer xyz" },
    ],
  });
  passesSchema(result.input);
});

test("apply with nothing changed sends no edit", () => {
  const intercept = requestIntercept();
  const result = buildResume(intercept, draftFromIntercept(intercept), "apply");
  assert.deepEqual(result.input, { interceptId: intercept.id, action: "continue" });
  passesSchema(result.input);
});

test("a request draft has no status and a response draft carries the status", () => {
  assert.equal(draftFromIntercept(requestIntercept()).status, "");
  const response = draftFromIntercept(responseIntercept());
  assert.equal(response.status, "200");
  response.status = "503";
  const result = buildResume(responseIntercept(), response, "apply");
  assert.deepEqual(result.input, { interceptId: responseIntercept().id, action: "continue", response: { status: 503 } });
  passesSchema(result.input);
});

test("bodyUnavailable body is not editable and never sent", () => {
  const intercept = responseIntercept();
  assert.equal(canEditBody(intercept), false);
  const draft = draftFromIntercept(intercept);
  assert.equal(draft.body, null);
  draft.body = { encoding: "utf8", data: "x" };
  const result = buildResume(intercept, draft, "apply");
  assert.equal(result.input?.response?.body, undefined);
  passesSchema(result.input);
});

test("truncated body is not editable", () => {
  const intercept = requestIntercept();
  assert.equal(canEditBody(intercept), true);
  const truncated: Intercept = {
    ...intercept,
    request: { ...intercept.request, body: { ...intercept.request.body!, isTruncated: true } },
  };
  assert.equal(canEditBody(truncated), false);
  const draft = draftFromIntercept(truncated);
  draft.body = { encoding: "utf8", data: "changed" };
  assert.equal(buildResume(truncated, draft, "apply").input?.request, undefined);
});

test("unknown body encoding is not editable", () => {
  const intercept = requestIntercept();
  const gzip: Intercept = {
    ...intercept,
    request: { ...intercept.request, body: { encoding: "gzip", data: "H4sI" } },
  };
  assert.equal(canEditBody(gzip), false);
  assert.equal(draftFromIntercept(gzip).body, null);
});

test("unknown target apply sends no edit", () => {
  const intercept: Intercept = { ...requestIntercept(), target: "both" };
  assert.equal(isKnownTarget(intercept), false);
  const draft = draftFromIntercept(requestIntercept());
  draft.method = "PUT";
  const result = buildResume(intercept, draft, "apply");
  assert.deepEqual(result.input, { interceptId: intercept.id, action: "continue" });
  passesSchema(result.input);
});

test("abort and proceed send no edit", () => {
  const intercept = requestIntercept();
  const draft = draftFromIntercept(intercept);
  draft.method = "PUT";
  const abort = buildResume(intercept, draft, "abort");
  const proceed = buildResume(intercept, draft, "proceed");
  assert.deepEqual(abort.input, { interceptId: intercept.id, action: "abort" });
  assert.deepEqual(proceed.input, { interceptId: intercept.id, action: "continue" });
  passesSchema(abort.input);
  passesSchema(proceed.input);
});

test("apply without a draft is the same as proceed", () => {
  const intercept = requestIntercept();
  assert.deepEqual(buildResume(intercept, null, "apply").input, { interceptId: intercept.id, action: "continue" });
});

test("invalid fields block the input", () => {
  const intercept = requestIntercept();
  const draft = draftFromIntercept(intercept);
  draft.headers[0].value = "한글";
  draft.method = "post";
  draft.url = "ftp://example.com";
  const result = buildResume(intercept, draft, "apply");
  assert.equal(result.input, null);
  assert.deepEqual(result.errors, [
    { path: "method", code: "method" },
    { path: "url", code: "url" },
    { path: "headers.0.value", code: "headerValue" },
  ]);
});

test("invalid response status blocks the input", () => {
  const draft = draftFromIntercept(responseIntercept());
  draft.status = "42";
  assert.deepEqual(buildResume(responseIntercept(), draft, "apply").errors, [{ path: "status", code: "status" }]);
});

test("invalid base64 body blocks the input", () => {
  const intercept = requestIntercept();
  const draft = draftFromIntercept(intercept);
  draft.body = { encoding: "base64", data: "not base64!" };
  assert.deepEqual(buildResume(intercept, draft, "apply").errors, [{ path: "body.data", code: "base64" }]);
});
