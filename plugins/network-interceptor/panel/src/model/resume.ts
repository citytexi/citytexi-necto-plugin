// The edit draft for one paused call, and the `intercepts.resume` input it makes (contract section 7).
// Only the paused side can be edited, and only fields that differ from the paused value are sent, so a
// value the panel cannot read back exactly is never overwritten by accident.
import { deepEqual } from "./json.ts";
import type { BodyDraft, HeaderDraft } from "./rule-draft.ts";
import type { Body, Header, InputBody, Intercept, RequestEdit, ResponseEdit, ResumeInput } from "./types.ts";
import { isAbsoluteHttpUrl, isMethod, isStatus, validateBody, validateHeaders, type FieldError } from "./validate.ts";

export interface InterceptDraft {
  method: string;
  url: string;
  /** `""` for a request intercept. */
  status: string;
  headers: HeaderDraft[];
  /** Null when the paused body cannot be edited. */
  body: BodyDraft | null;
}

export type ResumeKind = "apply" | "proceed" | "abort";

export const isKnownTarget = (intercept: Intercept): boolean =>
  intercept.target === "request" || intercept.target === "response";

/** The paused side's headers and body: the request for a request intercept, otherwise the response. */
function pausedSide(intercept: Intercept): { headers: Header[]; body?: Body; bodyUnavailable?: string } | null {
  if (intercept.target === "request") return intercept.request;
  if (intercept.target === "response") return intercept.response ?? null;
  return null;
}

const isKnownEncoding = (encoding: string): encoding is InputBody["encoding"] =>
  encoding === "utf8" || encoding === "base64";

export function canEditBody(intercept: Intercept): boolean {
  const side = pausedSide(intercept);
  if (!side || side.body === undefined || side.bodyUnavailable !== undefined) return false;
  return side.body.isTruncated !== true && isKnownEncoding(side.body.encoding);
}

export function draftFromIntercept(intercept: Intercept): InterceptDraft {
  const side = pausedSide(intercept) ?? intercept.request;
  const body = canEditBody(intercept) && side.body ? { encoding: side.body.encoding as InputBody["encoding"], data: side.body.data } : null;
  return {
    method: intercept.request.method,
    url: intercept.request.url,
    status: intercept.target === "response" && intercept.response ? String(intercept.response.status) : "",
    headers: side.headers.map(({ name, value }) => ({ name, value })),
    body,
  };
}

const DIGITS = /^\d+$/;

/** Fields of the draft that differ from the paused value, checked; errors are draft paths. */
function changes(intercept: Intercept, draft: InterceptDraft): { edit: RequestEdit & ResponseEdit; errors: FieldError[] } {
  const side = pausedSide(intercept);
  const edit: RequestEdit & ResponseEdit = {};
  const errors: FieldError[] = [];
  if (!side) return { edit, errors };
  if (intercept.target === "request") {
    if (draft.method !== intercept.request.method) {
      if (isMethod(draft.method)) edit.method = draft.method;
      else errors.push({ path: "method", code: "method" });
    }
    if (draft.url !== intercept.request.url) {
      if (isAbsoluteHttpUrl(draft.url)) edit.url = draft.url;
      else errors.push({ path: "url", code: "url" });
    }
  } else if (intercept.response && draft.status !== String(intercept.response.status)) {
    const status = DIGITS.test(draft.status) ? Number(draft.status) : null;
    if (status !== null && isStatus(status)) edit.status = status;
    else errors.push({ path: "status", code: "status" });
  }
  const headers = draft.headers.map(({ name, value }) => ({ name, value }));
  if (!deepEqual(headers, side.headers.map(({ name, value }) => ({ name, value })))) {
    const headerErrors = validateHeaders(headers, "headers");
    if (headerErrors.length === 0) edit.headers = headers;
    else errors.push(...headerErrors);
  }
  if (canEditBody(intercept) && draft.body && side.body) {
    const body: InputBody = { encoding: draft.body.encoding, data: draft.body.data };
    if (body.encoding !== side.body.encoding || body.data !== side.body.data) {
      const bodyErrors = validateBody(body, "body");
      if (bodyErrors.length === 0) edit.body = body;
      else errors.push(...bodyErrors);
    }
  }
  return { edit, errors };
}

export function buildResume(
  intercept: Intercept,
  draft: InterceptDraft | null,
  kind: ResumeKind,
): { input: ResumeInput | null; errors: FieldError[] } {
  const interceptId = intercept.id;
  if (kind === "abort") return { input: { interceptId, action: "abort" }, errors: [] };
  const input: ResumeInput = { interceptId, action: "continue" };
  if (kind === "proceed" || draft === null || !isKnownTarget(intercept)) return { input, errors: [] };
  const { edit, errors } = changes(intercept, draft);
  if (errors.length > 0) return { input: null, errors };
  if (Object.keys(edit).length > 0) {
    if (intercept.target === "request") input.request = edit as RequestEdit;
    else input.response = edit as ResponseEdit;
  }
  return { input, errors: [] };
}
