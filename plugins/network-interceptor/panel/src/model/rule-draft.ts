// Editor state for one rule, and its conversion to and from a contract rule. A draft keeps whether each
// optional field is present, so an untouched draft gives back exactly the rule it came from.
import {
  isMethod,
  isRemaining,
  isRuleId,
  isRuleName,
  isStatus,
  isUrlValue,
  isValidGlob,
  validateBody,
  validateHeaders,
  validatePatch,
  type FieldError,
} from "./validate.ts";
import type { Header, InputAction, InputBody, InputOperation, InputRule, PatchOperation, Target } from "./types.ts";

export interface HeaderDraft {
  name: string;
  value: string;
}

export interface BodyDraft {
  encoding: "utf8" | "base64";
  data: string;
}

export type OperationDraft =
  | { op: "setStatus"; value: string }
  | { op: "setHeader"; name: string; value: string }
  | { op: "removeHeader"; name: string }
  | { op: "replaceBody"; body: BodyDraft }
  | { op: "patchJson"; patchText: string };

export interface RuleDraft {
  id: string;
  /** Null when the rule has no `name`; `""` is a present, empty name. */
  name: string | null;
  enabled: boolean;
  /** `""` when the rule matches every method. */
  method: string;
  urlType: "glob" | "exact";
  urlValue: string;
  /** `""` when unlimited. */
  remaining: string;
  actionType: "mock" | "modify" | "breakpoint";
  mock: { status: string; headers: HeaderDraft[] | null; body: BodyDraft | null };
  modify: { target: Target; operations: OperationDraft[] };
  breakpointTarget: Target;
}

export function newDraft(id: string): RuleDraft {
  return {
    id,
    name: null,
    enabled: true,
    method: "",
    urlType: "glob",
    urlValue: "",
    remaining: "",
    actionType: "mock",
    mock: { status: "200", headers: null, body: null },
    modify: { target: "response", operations: [] },
    breakpointTarget: "request",
  };
}

const bodyDraft = (body: InputBody): BodyDraft => ({ encoding: body.encoding, data: body.data });
const headerDrafts = (headers: Header[]): HeaderDraft[] => headers.map(({ name, value }) => ({ name, value }));

function operationDraft(operation: InputOperation): OperationDraft {
  switch (operation.op) {
    case "setStatus":
      return { op: "setStatus", value: String(operation.value) };
    case "setHeader":
      return { op: "setHeader", name: operation.name, value: operation.value };
    case "removeHeader":
      return { op: "removeHeader", name: operation.name };
    case "replaceBody":
      return { op: "replaceBody", body: bodyDraft(operation.body) };
    case "patchJson":
      return { op: "patchJson", patchText: JSON.stringify(operation.patch, null, 2) };
  }
}

export function draftFromRule(rule: InputRule): RuleDraft {
  const draft = newDraft(rule.id);
  draft.name = rule.name ?? null;
  draft.enabled = rule.enabled;
  draft.method = rule.match.method ?? "";
  draft.urlType = rule.match.url.type;
  draft.urlValue = rule.match.url.value;
  draft.remaining = rule.remaining === undefined ? "" : String(rule.remaining);
  draft.actionType = rule.action.type;
  const action = rule.action;
  if (action.type === "mock") {
    draft.mock = {
      status: String(action.response.status),
      headers: action.response.headers ? headerDrafts(action.response.headers) : null,
      body: action.response.body ? bodyDraft(action.response.body) : null,
    };
  } else if (action.type === "modify") {
    draft.modify = { target: action.target, operations: action.operations.map(operationDraft) };
  } else {
    draft.breakpointTarget = action.target;
  }
  return draft;
}

const DIGITS = /^\d+$/;
const integer = (text: string): number | null => (DIGITS.test(text) ? Number(text) : null);

class Collector {
  readonly errors: FieldError[] = [];
  add(errors: FieldError[]): void {
    this.errors.push(...errors);
  }
  check(ok: boolean, path: string, code: FieldError["code"]): boolean {
    if (!ok) this.errors.push({ path, code });
    return ok;
  }
}

function mockAction(draft: RuleDraft, errors: Collector): InputAction {
  const status = integer(draft.mock.status);
  errors.check(status !== null && isStatus(status), "mock.status", "status");
  const response: { status: number; headers?: Header[]; body?: InputBody } = { status: status ?? 0 };
  if (draft.mock.headers !== null) {
    response.headers = headerDrafts(draft.mock.headers);
    errors.add(validateHeaders(response.headers, "mock.headers"));
  }
  if (draft.mock.body !== null) {
    response.body = bodyDraft(draft.mock.body);
    errors.add(validateBody(response.body, "mock.body"));
  }
  return { type: "mock", response };
}

function operation(draft: OperationDraft, target: Target, path: string, errors: Collector): InputOperation {
  switch (draft.op) {
    case "setStatus": {
      const value = integer(draft.value);
      if (target === "request") errors.check(false, path, "setStatusTarget");
      else errors.check(value !== null && isStatus(value), `${path}.value`, "status");
      return { op: "setStatus", value: value ?? 0 };
    }
    case "setHeader":
      errors.add(validateHeaders([{ name: draft.name, value: draft.value }], path).map(withoutIndex(path)));
      return { op: "setHeader", name: draft.name, value: draft.value };
    case "removeHeader":
      errors.add(validateHeaders([{ name: draft.name, value: "" }], path).map(withoutIndex(path)));
      return { op: "removeHeader", name: draft.name };
    case "replaceBody":
      errors.add(validateBody(draft.body, `${path}.body`));
      return { op: "replaceBody", body: bodyDraft(draft.body) };
    case "patchJson": {
      let patch: unknown;
      try {
        patch = JSON.parse(draft.patchText);
      } catch {
        errors.check(false, `${path}.patchText`, "patchJson");
        return { op: "patchJson", patch: [] };
      }
      errors.add(validatePatch(patch, `${path}.patch`));
      return { op: "patchJson", patch: patch as PatchOperation[] };
    }
  }
}

/** `validateHeaders` reports `<path>.0.name`; a single-header operation reports `<path>.name`. */
const withoutIndex = (path: string) => (error: FieldError): FieldError => ({
  ...error,
  path: error.path.replace(`${path}.0.`, `${path}.`),
});

function modifyAction(draft: RuleDraft, errors: Collector): InputAction {
  const { target, operations } = draft.modify;
  errors.check(operations.length > 0, "modify.operations", "operationsEmpty");
  return {
    type: "modify",
    target,
    operations: operations.map((item, index) => operation(item, target, `modify.operations.${index}`, errors)),
  };
}

/** The contract rule a draft describes, or null with every field error (paths are draft paths). */
export function ruleFromDraft(draft: RuleDraft): { rule: InputRule | null; errors: FieldError[] } {
  const errors = new Collector();
  errors.check(isRuleId(draft.id), "id", "idLength");
  if (draft.name !== null) errors.check(isRuleName(draft.name), "name", "nameLength");
  if (draft.method !== "") errors.check(isMethod(draft.method), "method", "method");
  if (errors.check(isUrlValue(draft.urlValue), "urlValue", "required") && draft.urlType === "glob") {
    errors.check(isValidGlob(draft.urlValue), "urlValue", "glob");
  }
  const remaining = draft.remaining === "" ? undefined : integer(draft.remaining);
  if (draft.remaining !== "") errors.check(remaining !== null && isRemaining(remaining as number), "remaining", "remaining");

  const action: InputAction =
    draft.actionType === "mock"
      ? mockAction(draft, errors)
      : draft.actionType === "modify"
        ? modifyAction(draft, errors)
        : { type: "breakpoint", target: draft.breakpointTarget };

  if (errors.errors.length > 0) return { rule: null, errors: errors.errors };

  const rule: InputRule = { id: draft.id, enabled: draft.enabled, match: { url: { type: draft.urlType, value: draft.urlValue } }, action };
  if (draft.name !== null) rule.name = draft.name;
  if (draft.method !== "") rule.match = { method: draft.method, url: rule.match.url };
  if (remaining !== undefined && remaining !== null) rule.remaining = remaining;
  return { rule, errors: [] };
}
