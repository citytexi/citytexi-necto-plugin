// The panel's own copy of the core's checks (contract section 9), so mistakes show next to the field before
// anything is sent. The core still checks; its rejection message is shown as it is.
import type { Header, InputBody } from "./types.ts";

/** Decoded body bytes the core accepts (contract section 4). */
export const MAX_BODY_BYTES = 524288;

export type ErrorCode =
  | "required"
  | "headerName"
  | "headerValue"
  | "method"
  | "status"
  | "remaining"
  | "glob"
  | "jsonPointer"
  | "patch"
  | "patchJson"
  | "base64"
  | "bodyTooLarge"
  | "url"
  | "idLength"
  | "nameLength"
  | "operationsEmpty"
  | "setStatusTarget"
  | "inputTooLarge"
  | "notConnected"
  | "alreadyRemoved";

export interface FieldError {
  path: string;
  code: ErrorCode;
}

/** Why an action did not go through: a host rejection (shown as is) or the panel's own check. */
export type Problem = { kind: "host"; message: string } | { kind: "local"; code: ErrorCode };

const TOKEN = /^[!#$%&'*+\-.^_`|~0-9A-Za-z]+$/;
const UPPER_TOKEN = /^[!#$%&'*+\-.^_`|~0-9A-Z]+$/;
const HEADER_VALUE = /^[\t\x20-\x7e]*$/;
const BASE64 = /^[A-Za-z0-9+/]*={0,2}$/;
const PATCH_OPS = new Set(["add", "remove", "replace", "move", "copy", "test"]);

export const isHeaderName = (name: string): boolean => TOKEN.test(name);
export const isHeaderValue = (value: string): boolean => HEADER_VALUE.test(value);
export const isMethod = (method: string): boolean => method.length <= 32 && UPPER_TOKEN.test(method);
export const isStatus = (status: number): boolean => Number.isInteger(status) && status >= 100 && status <= 999;
export const isRemaining = (remaining: number): boolean => Number.isInteger(remaining) && remaining >= 1;
export const isRuleId = (id: string): boolean => id.length >= 1 && id.length <= 128;
export const isRuleName = (name: string): boolean => name.length <= 200;
export const isUrlValue = (value: string): boolean => value.length >= 1;

/** A glob may not end in a backslash that escapes nothing. */
export function isValidGlob(glob: string): boolean {
  let trailing = 0;
  for (let index = glob.length - 1; index >= 0 && glob[index] === "\\"; index--) trailing++;
  return trailing % 2 === 0;
}

/** RFC 6901: empty, or `/`-separated tokens where `~` is only followed by `0` or `1`. */
export function isJsonPointer(pointer: string): boolean {
  if (pointer === "") return true;
  return pointer.startsWith("/") && !/~(?![01])/.test(pointer);
}

/** Standard base64 with padding. Returns null for anything else (whitespace included). */
export function decodeBase64(data: string): Uint8Array | null {
  if (data.length % 4 !== 0 || !BASE64.test(data)) return null;
  try {
    const binary = atob(data);
    const bytes = new Uint8Array(binary.length);
    for (let index = 0; index < binary.length; index++) bytes[index] = binary.charCodeAt(index);
    return bytes;
  } catch {
    return null;
  }
}

/** Decoded byte count of a body, or null when base64 data does not decode. */
export function bodyByteLength(body: InputBody): number | null {
  if (body.encoding === "utf8") return new TextEncoder().encode(body.data).length;
  if (body.data.length % 4 !== 0 || !BASE64.test(body.data)) return null;
  const padding = body.data.endsWith("==") ? 2 : body.data.endsWith("=") ? 1 : 0;
  return (body.data.length / 4) * 3 - padding;
}

export function isAbsoluteHttpUrl(url: string): boolean {
  try {
    const parsed = new URL(url);
    return parsed.protocol === "http:" || parsed.protocol === "https:";
  } catch {
    return false;
  }
}

export function validateHeaders(headers: Header[], path: string): FieldError[] {
  const errors: FieldError[] = [];
  headers.forEach((header, index) => {
    if (!isHeaderName(header.name)) errors.push({ path: `${path}.${index}.name`, code: "headerName" });
    if (!isHeaderValue(header.value)) errors.push({ path: `${path}.${index}.value`, code: "headerValue" });
  });
  return errors;
}

export function validateBody(body: InputBody, path: string): FieldError[] {
  const length = bodyByteLength(body);
  if (length === null) return [{ path: `${path}.data`, code: "base64" }];
  if (length > MAX_BODY_BYTES) return [{ path: `${path}.data`, code: "bodyTooLarge" }];
  return [];
}

/** RFC 6902 operation list: known ops, JSON Pointers, and each op's required fields. */
export function validatePatch(value: unknown, path: string): FieldError[] {
  if (!Array.isArray(value)) return [{ path, code: "patch" }];
  const errors: FieldError[] = [];
  value.forEach((item: unknown, index) => {
    const at = `${path}.${index}`;
    if (item === null || typeof item !== "object" || Array.isArray(item)) {
      errors.push({ path: at, code: "patch" });
      return;
    }
    const operation = item as Record<string, unknown>;
    if (typeof operation.op !== "string" || !PATCH_OPS.has(operation.op)) {
      errors.push({ path: `${at}.op`, code: "patch" });
      return;
    }
    if (typeof operation.path !== "string" || !isJsonPointer(operation.path)) {
      errors.push({ path: `${at}.path`, code: "jsonPointer" });
    }
    if (operation.op === "move" || operation.op === "copy") {
      if (typeof operation.from !== "string" || !isJsonPointer(operation.from)) {
        errors.push({ path: `${at}.from`, code: "jsonPointer" });
      }
    }
    if ((operation.op === "add" || operation.op === "replace" || operation.op === "test") && !("value" in operation)) {
      errors.push({ path: `${at}.value`, code: "required" });
    }
  });
  return errors;
}
