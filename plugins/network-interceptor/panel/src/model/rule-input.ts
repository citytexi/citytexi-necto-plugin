// `rules.set` inputs for list actions (turn on or off, move). They resend the rule exactly as listed, with
// output-only fields removed and one field changed. Unknown rules are never resent (contract section 1).
import type { ListedRule, RulesSetInput } from "./types.ts";

export type InputResult =
  | { ok: true; input: RulesSetInput }
  | { ok: false; reason: "unknown" | "exhausted" | "edge" };

export function toggleInput(rule: ListedRule, enabled: boolean): InputResult {
  if (!rule.known) return { ok: false, reason: "unknown" };
  // Contract section 5: an exhausted rule comes back on only with a new `remaining` (or none). Never send 0.
  if (enabled && rule.remaining === 0) return { ok: false, reason: "exhausted" };
  return { ok: true, input: { rule: { ...rule.known, enabled } } };
}

/** Moves a rule one place. `index` is the rule's final position in the resulting list (contract section 3). */
export function moveInput(rules: ListedRule[], id: string, direction: -1 | 1): InputResult {
  const from = rules.findIndex((rule) => rule.id === id);
  if (from < 0) return { ok: false, reason: "edge" };
  const rule = rules[from];
  if (!rule.known) return { ok: false, reason: "unknown" };
  // Resending an exhausted rule would send `remaining: 0`, which the input refuses (contract section 5).
  if (rule.remaining === 0) return { ok: false, reason: "exhausted" };
  const to = from + direction;
  if (to < 0 || to >= rules.length) return { ok: false, reason: "edge" };
  return { ok: true, input: { rule: rule.known, index: to } };
}
