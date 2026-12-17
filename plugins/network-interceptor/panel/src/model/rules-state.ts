// The rule list, the open editor, and edit conflicts (spec "규칙 탭"). A refreshed list never touches the
// draft: when the saved rule moved on, the editor gets a conflict and the user decides what happens.
import { deepEqual } from "./json.ts";
import { draftFromRule, newDraft, type RuleDraft } from "./rule-draft.ts";
import type { InputRule, ListedRule } from "./types.ts";
import type { Problem } from "./validate.ts";

export type Conflict = { kind: "changed"; latest: InputRule } | { kind: "becameUnknown" } | { kind: "removed" };

export interface Editor {
  draft: RuleDraft;
  /** The saved rule the draft started from; null while the rule is not saved (new, or re-adding). */
  base: InputRule | null;
  isNew: boolean;
  dirty: boolean;
  conflict: Conflict | null;
  saving: boolean;
  saveError: Problem | null;
}

export interface RulesState {
  /** Null until the first list arrives. */
  rules: ListedRule[] | null;
  loadError: Problem | null;
  selectedId: string | null;
  editor: Editor | null;
  pendingIds: string[];
}

export type ConflictChoice = "reload" | "keep" | "discard" | "saveAsNew" | "readd";

export const emptyRules = (): RulesState => ({
  rules: null,
  loadError: null,
  selectedId: null,
  editor: null,
  pendingIds: [],
});

function conflictWith(rules: ListedRule[], base: InputRule): Conflict | null {
  const latest = rules.find((rule) => rule.id === base.id);
  if (!latest) return { kind: "removed" };
  if (latest.known === null) return { kind: "becameUnknown" };
  return deepEqual(latest.known, base) ? null : { kind: "changed", latest: latest.known };
}

export function applyRuleList(state: RulesState, rules: ListedRule[]): RulesState {
  const editor = state.editor;
  const next: RulesState = { ...state, rules, loadError: null };
  if (editor && editor.base !== null) {
    const conflict = conflictWith(rules, editor.base);
    // A clean editor has nothing to protect, so it follows the saved rule instead of asking.
    next.editor =
      conflict?.kind === "changed" && !editor.dirty
        ? { ...freshEditor(draftFromRule(conflict.latest), conflict.latest), saveError: editor.saveError }
        : { ...editor, conflict };
  }
  return next;
}

/** A failed read keeps the last list and the editor as they are. */
export const applyLoadError = (state: RulesState, problem: Problem): RulesState => ({ ...state, loadError: problem });

const freshEditor = (draft: RuleDraft, base: InputRule | null): Editor => ({
  draft,
  base,
  isNew: base === null,
  dirty: false,
  conflict: null,
  saving: false,
  saveError: null,
});

export function openRule(state: RulesState, id: string): RulesState {
  const rule = state.rules?.find((candidate) => candidate.id === id);
  if (!rule) return state;
  return { ...state, selectedId: id, editor: rule.known ? freshEditor(draftFromRule(rule.known), rule.known) : null };
}

export const openNew = (state: RulesState, id: string): RulesState => ({
  ...state,
  selectedId: null,
  editor: freshEditor(newDraft(id), null),
});

export const updateDraft = (state: RulesState, draft: RuleDraft): RulesState =>
  state.editor ? { ...state, editor: { ...state.editor, draft, dirty: true } } : state;

export const closeEditor = (state: RulesState): RulesState => ({ ...state, editor: null });

/** Applies the user's answer to a conflict. A choice that does not fit the conflict changes nothing. */
export function resolveConflict(state: RulesState, choice: ConflictChoice, newId?: string): RulesState {
  const editor = state.editor;
  const conflict = editor?.conflict;
  if (!editor || !conflict) return state;
  if (choice === "discard") {
    return { ...state, editor: null, selectedId: conflict.kind === "removed" ? null : state.selectedId };
  }
  if (conflict.kind === "changed" && choice === "reload") {
    return { ...state, editor: freshEditor(draftFromRule(conflict.latest), conflict.latest) };
  }
  if (conflict.kind === "changed" && choice === "keep") {
    return { ...state, editor: { ...editor, base: conflict.latest, conflict: null } };
  }
  if (conflict.kind === "becameUnknown" && choice === "saveAsNew" && newId !== undefined) {
    return {
      ...state,
      editor: { ...editor, draft: { ...editor.draft, id: newId }, base: null, isNew: true, conflict: null },
    };
  }
  if (conflict.kind === "removed" && choice === "readd") {
    return { ...state, editor: { ...editor, base: null, isNew: true, conflict: null } };
  }
  return state;
}

export const activeRuleCount = (state: RulesState): number =>
  (state.rules ?? []).filter((rule) => rule.enabled).length;
