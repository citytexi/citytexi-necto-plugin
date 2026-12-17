// Small display helpers shared by the UI.
import { t } from "../i18n/index.ts";
import { isObject } from "../model/json.ts";
import type { Body, ListedRule } from "../model/types.ts";

export const formatTime = (milliseconds: number): string => new Date(milliseconds).toLocaleString();

/** A short summary of what a rule does, read from the listed value so it works for unknown rules too. */
export function actionSummary(rule: ListedRule): string {
  const action = rule.raw.action;
  if (!isObject(action) || typeof action.type !== "string") return "?";
  if (action.type === "mock" && isObject(action.response)) return `mock ${String(action.response.status)}`;
  if (action.type === "modify") {
    const count = Array.isArray(action.operations) ? action.operations.length : 0;
    return `modify ${String(action.target)} · ${t("{count} operations", { count })}`;
  }
  if (action.type === "breakpoint") return `breakpoint ${String(action.target)}`;
  return action.type;
}

/** The match part of a listed rule, read leniently. */
export function matchSummary(rule: ListedRule): { method: string | null; type: string; value: string } {
  const match = isObject(rule.raw.match) ? rule.raw.match : {};
  const url = isObject(match.url) ? match.url : {};
  return {
    method: typeof match.method === "string" ? match.method : null,
    type: typeof url.type === "string" ? url.type : "?",
    value: typeof url.value === "string" ? url.value : "",
  };
}

export function bodySize(body: Body): string | null {
  if (body.byteCount === undefined) return null;
  return body.isTruncated === true
    ? t("{count} bytes or more", { count: body.byteCount })
    : t("{count} bytes", { count: body.byteCount });
}
