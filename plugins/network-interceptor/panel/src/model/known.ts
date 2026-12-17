// Decides whether the panel fully understands a listed rule. Contract section 1: a rule with an action type,
// operation, URL type, target or body encoding the panel does not know is shown as it is and never edited or
// resent. Unknown fields count the same way: resending without them would drop what a newer app stored.
import { isObject, type Json, type JsonObject } from "./json.ts";
import type { InputRule } from "./types.ts";

/** Fields the app adds to rules in `rules.*` output. Never part of a `rules.set` input. */
export const OUTPUT_ONLY_FIELDS: readonly string[] = ["hitCount", "lastHitAtMilliseconds", "lastError"];

const RULE_FIELDS = ["id", "name", "enabled", "match", "action", "remaining"];
const PATCH_OPS = ["add", "remove", "replace", "move", "copy", "test"];

const isString = (value: Json | undefined): value is string => typeof value === "string";
const isInteger = (value: Json | undefined): value is number => typeof value === "number" && Number.isInteger(value);
const optional = (value: Json | undefined, check: (value: Json) => boolean): boolean =>
  value === undefined || check(value);

/** `value` is an object whose keys are all in `allowed` and include every key in `required`. */
function shaped(value: Json | undefined, allowed: string[], required: string[] = []): value is JsonObject {
  if (!isObject(value)) return false;
  return Object.keys(value).every((key) => allowed.includes(key)) && required.every((key) => key in value);
}

const isTarget = (value: Json | undefined): boolean => value === "request" || value === "response";

function isHeaders(value: Json): boolean {
  return (
    Array.isArray(value) &&
    value.every((header) => shaped(header, ["name", "value"], ["name", "value"]) && isString(header.name) && isString(header.value))
  );
}

function isBody(value: Json): boolean {
  return (
    shaped(value, ["encoding", "data", "byteCount", "isTruncated"], ["encoding", "data"]) &&
    (value.encoding === "utf8" || value.encoding === "base64") &&
    isString(value.data) &&
    optional(value.byteCount, isInteger) &&
    optional(value.isTruncated, (flag) => typeof flag === "boolean")
  );
}

function isPatchOperation(value: Json): boolean {
  return (
    shaped(value, ["op", "path", "from", "value"], ["op", "path"]) &&
    isString(value.op) &&
    PATCH_OPS.includes(value.op) &&
    isString(value.path) &&
    optional(value.from, isString)
  );
}

function isOperation(value: Json): boolean {
  if (!isObject(value)) return false;
  switch (value.op) {
    case "setStatus":
      return shaped(value, ["op", "value"], ["value"]) && isInteger(value.value);
    case "setHeader":
      return shaped(value, ["op", "name", "value"], ["name", "value"]) && isString(value.name) && isString(value.value);
    case "removeHeader":
      return shaped(value, ["op", "name"], ["name"]) && isString(value.name);
    case "replaceBody":
      return shaped(value, ["op", "body"], ["body"]) && isBody(value.body);
    case "patchJson":
      return (
        shaped(value, ["op", "patch"], ["patch"]) && Array.isArray(value.patch) && value.patch.every(isPatchOperation)
      );
    default:
      return false;
  }
}

function isAction(value: Json | undefined): boolean {
  if (!isObject(value)) return false;
  switch (value.type) {
    case "mock": {
      const response = value.response;
      return (
        shaped(value, ["type", "response"], ["response"]) &&
        shaped(response, ["status", "headers", "body"], ["status"]) &&
        isInteger(response.status) &&
        optional(response.headers, isHeaders) &&
        optional(response.body, isBody)
      );
    }
    case "modify":
      return (
        shaped(value, ["type", "target", "operations"], ["target", "operations"]) &&
        isTarget(value.target) &&
        Array.isArray(value.operations) &&
        value.operations.every(isOperation)
      );
    case "breakpoint":
      return shaped(value, ["type", "target"], ["target"]) && isTarget(value.target);
    default:
      return false;
  }
}

function isMatch(value: Json | undefined): boolean {
  if (!shaped(value, ["method", "url"], ["url"]) || !optional(value.method, isString)) return false;
  const url = value.url;
  return shaped(url, ["type", "value"], ["type", "value"]) && (url.type === "glob" || url.type === "exact") && isString(url.value);
}

/**
 * The rule's input part, structurally equal to the listed values, when the panel knows every field and value in
 * it. Null otherwise: such a rule is read-only and may only be removed.
 */
export function toKnownRule(raw: JsonObject): InputRule | null {
  const allowed = [...RULE_FIELDS, ...OUTPUT_ONLY_FIELDS];
  if (!shaped(raw, allowed, ["id", "enabled", "match", "action"])) return null;
  if (!isString(raw.id) || typeof raw.enabled !== "boolean") return null;
  if (!optional(raw.name, isString) || !optional(raw.remaining, isInteger)) return null;
  if (!isMatch(raw.match) || !isAction(raw.action)) return null;
  const input: JsonObject = {};
  for (const key of RULE_FIELDS) {
    const value = raw[key];
    if (value !== undefined) input[key] = JSON.parse(JSON.stringify(value));
  }
  return input as unknown as InputRule;
}
