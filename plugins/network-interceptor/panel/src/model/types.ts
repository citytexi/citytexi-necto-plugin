// Contract types (contract.md sections 4, 5, 7). Input types hold only the variants the panel may send.
// Output types stay open: strings where the contract says values may be added later.
import type { Json, JsonObject } from "./json.ts";

export type Target = "request" | "response";

export interface Header {
  name: string;
  value: string;
}

/** A body the panel sends. */
export interface InputBody {
  encoding: "utf8" | "base64";
  data: string;
}

/** A body the app sends. `encoding` may be a value this panel does not know. */
export interface Body {
  encoding: string;
  data: string;
  byteCount?: number;
  isTruncated?: boolean;
}

export interface MockResponse {
  status: number;
  headers?: Header[];
  body?: InputBody;
}

export interface PatchOperation {
  op: "add" | "remove" | "replace" | "move" | "copy" | "test";
  path: string;
  from?: string;
  value?: Json;
}

export type InputOperation =
  | { op: "setStatus"; value: number }
  | { op: "setHeader"; name: string; value: string }
  | { op: "removeHeader"; name: string }
  | { op: "replaceBody"; body: InputBody }
  | { op: "patchJson"; patch: PatchOperation[] };

export type InputAction =
  | { type: "mock"; response: MockResponse }
  | { type: "modify"; target: Target; operations: InputOperation[] }
  | { type: "breakpoint"; target: Target };

export interface InputRule {
  id: string;
  name?: string;
  enabled: boolean;
  match: { method?: string; url: { type: "glob" | "exact"; value: string } };
  action: InputAction;
  remaining?: number;
}

export interface RulesSetInput {
  rule: InputRule;
  index?: number;
}

export interface LastError {
  reason: string;
  message: string;
  atMilliseconds: number;
}

/** A rule as `rules.list` returned it. `known` is null when the panel must not edit or resend it. */
export interface ListedRule {
  raw: JsonObject;
  id: string;
  name?: string;
  enabled: boolean;
  hitCount: number;
  lastHitAtMilliseconds?: number;
  remaining?: number;
  lastError?: LastError;
  known: InputRule | null;
}

export interface RequestValue {
  method: string;
  url: string;
  headers: Header[];
  body?: Body;
  bodyUnavailable?: string;
}

export interface ResponseValue {
  status: number;
  headers: Header[];
  body?: Body;
  bodyUnavailable?: string;
}

export interface Intercept {
  id: string;
  ruleId: string;
  /** `request`, `response`, or a value this panel does not know. */
  target: string;
  pausedAtMilliseconds: number;
  deadlineAtMilliseconds: number;
  remainingMilliseconds: number;
  request: RequestValue;
  response?: ResponseValue;
}

export type InterceptEvent =
  | { type: "paused"; intercept: Intercept }
  | { type: "ended"; interceptId: string; reason: string };

export interface RequestEdit {
  method?: string;
  url?: string;
  headers?: Header[];
  body?: InputBody;
}

export interface ResponseEdit {
  status?: number;
  headers?: Header[];
  body?: InputBody;
}

export interface ResumeInput {
  interceptId: string;
  action: "continue" | "abort";
  request?: RequestEdit;
  response?: ResponseEdit;
}

export interface ResumeOutput {
  resumed: boolean;
  reason?: string;
}
