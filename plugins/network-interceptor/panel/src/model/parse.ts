// Lenient readers for app output. The output schemas are open (contract section 1), so these keep unknown
// strings as they are, ignore unknown fields, and drop only what the panel cannot work with at all.
import { isObject, type JsonObject } from "./json.ts";
import { toKnownRule } from "./known.ts";
import type {
  Body,
  Header,
  Intercept,
  InterceptEvent,
  LastError,
  ListedRule,
  RequestValue,
  ResponseValue,
  ResumeOutput,
} from "./types.ts";

const isString = (value: unknown): value is string => typeof value === "string";
const isInteger = (value: unknown): value is number => typeof value === "number" && Number.isInteger(value);

export function parseRuleList(output: unknown): ListedRule[] {
  if (!isObject(output) || !Array.isArray(output.rules)) return [];
  const rules: ListedRule[] = [];
  for (const raw of output.rules) {
    const rule = parseRule(raw);
    if (rule) rules.push(rule);
  }
  return rules;
}

export function parseRule(raw: unknown): ListedRule | null {
  if (!isObject(raw) || !isString(raw.id)) return null;
  const rule: ListedRule = {
    raw,
    id: raw.id,
    enabled: raw.enabled === true,
    hitCount: isInteger(raw.hitCount) ? raw.hitCount : 0,
    known: toKnownRule(raw),
  };
  if (isString(raw.name)) rule.name = raw.name;
  if (isInteger(raw.lastHitAtMilliseconds)) rule.lastHitAtMilliseconds = raw.lastHitAtMilliseconds;
  if (isInteger(raw.remaining)) rule.remaining = raw.remaining;
  const lastError = parseLastError(raw.lastError);
  if (lastError) rule.lastError = lastError;
  return rule;
}

function parseLastError(value: unknown): LastError | null {
  if (!isObject(value) || !isString(value.reason)) return null;
  return {
    reason: value.reason,
    message: isString(value.message) ? value.message : "",
    atMilliseconds: isInteger(value.atMilliseconds) ? value.atMilliseconds : 0,
  };
}

function parseHeaders(value: unknown): Header[] | null {
  if (!Array.isArray(value)) return null;
  const headers: Header[] = [];
  for (const item of value) {
    if (!isObject(item) || !isString(item.name) || !isString(item.value)) return null;
    headers.push({ name: item.name, value: item.value });
  }
  return headers;
}

function parseBody(value: unknown): Body | undefined {
  if (!isObject(value) || !isString(value.encoding) || !isString(value.data)) return undefined;
  const body: Body = { encoding: value.encoding, data: value.data };
  if (isInteger(value.byteCount)) body.byteCount = value.byteCount;
  if (typeof value.isTruncated === "boolean") body.isTruncated = value.isTruncated;
  return body;
}

function withBody<T extends { body?: Body; bodyUnavailable?: string }>(target: T, source: JsonObject): T {
  const body = parseBody(source.body);
  if (body) target.body = body;
  if (isString(source.bodyUnavailable)) target.bodyUnavailable = source.bodyUnavailable;
  return target;
}

function parseRequest(value: unknown): RequestValue | null {
  if (!isObject(value) || !isString(value.method) || !isString(value.url)) return null;
  const headers = parseHeaders(value.headers);
  if (!headers) return null;
  return withBody<RequestValue>({ method: value.method, url: value.url, headers }, value);
}

function parseResponse(value: unknown): ResponseValue | null {
  if (!isObject(value) || !isInteger(value.status)) return null;
  const headers = parseHeaders(value.headers);
  if (!headers) return null;
  return withBody<ResponseValue>({ status: value.status, headers }, value);
}

function parseIntercept(value: unknown): Intercept | null {
  if (!isObject(value) || !isString(value.id) || !isString(value.ruleId) || !isString(value.target)) return null;
  if (!isInteger(value.remainingMilliseconds)) return null;
  const request = parseRequest(value.request);
  if (!request) return null;
  const intercept: Intercept = {
    id: value.id,
    ruleId: value.ruleId,
    target: value.target,
    pausedAtMilliseconds: isInteger(value.pausedAtMilliseconds) ? value.pausedAtMilliseconds : 0,
    deadlineAtMilliseconds: isInteger(value.deadlineAtMilliseconds) ? value.deadlineAtMilliseconds : 0,
    remainingMilliseconds: Math.max(0, value.remainingMilliseconds),
    request,
  };
  if (value.response !== undefined) {
    const response = parseResponse(value.response);
    if (!response) return null;
    intercept.response = response;
  }
  return intercept;
}

/** An `intercepts.observe` event, or null for an unknown `type` or a malformed event (both are ignored). */
export function parseEvent(event: unknown): InterceptEvent | null {
  if (!isObject(event)) return null;
  if (event.type === "paused") {
    const intercept = parseIntercept(event.intercept);
    return intercept ? { type: "paused", intercept } : null;
  }
  if (event.type === "ended") {
    if (!isString(event.interceptId) || !isString(event.reason)) return null;
    return { type: "ended", interceptId: event.interceptId, reason: event.reason };
  }
  return null;
}

export function parseResumeOutput(output: unknown): ResumeOutput {
  if (!isObject(output) || typeof output.resumed !== "boolean") return { resumed: false, reason: "invalidOutput" };
  return isString(output.reason) ? { resumed: output.resumed, reason: output.reason } : { resumed: output.resumed };
}

export function parseRemoveOutput(output: unknown): boolean {
  return isObject(output) && output.removed === true;
}
