import assert from "node:assert/strict";
import test from "node:test";
import { parseRuleList } from "./parse.ts";
import { draftFromRule } from "./rule-draft.ts";
import {
  activeRuleCount,
  applyLoadError,
  applyRuleList,
  closeEditor,
  emptyRules,
  openNew,
  openRule,
  resolveConflict,
  updateDraft,
  type RulesState,
} from "./rules-state.ts";
import { contractExamples } from "./test-support.ts";
import type { ListedRule } from "./types.ts";

type Raw = Record<string, any>;

const rawRules = (): Raw[] =>
  JSON.parse(JSON.stringify((contractExamples("rules.list", "output")[0] as { rules: Raw[] }).rules));
const listed = (raws: Raw[]): ListedRule[] => parseRuleList({ rules: raws });
const FIRST = "6a0f3c5e-2b1d-4c8e-9f7a-1e2d3c4b5a69";

/** State with the contract list loaded and the first rule open, its name edited by the user. */
function editing(): RulesState {
  let state = applyRuleList(emptyRules(), listed(rawRules()));
  state = openRule(state, FIRST);
  assert.ok(state.editor);
  return updateDraft(state, { ...state.editor.draft, name: "내가 고친 이름" });
}

test("openRule opens a known rule with its draft", () => {
  const state = openRule(applyRuleList(emptyRules(), listed(rawRules())), FIRST);
  assert.equal(state.selectedId, FIRST);
  assert.ok(state.editor);
  assert.equal(state.editor.isNew, false);
  assert.equal(state.editor.dirty, false);
  assert.deepEqual(state.editor.draft, draftFromRule(state.rules![0].known!));
});

test("openRule on an unknown rule selects it without an editor", () => {
  const raws = rawRules();
  raws[0].action = { type: "rewrite" };
  const state = openRule(applyRuleList(emptyRules(), listed(raws)), FIRST);
  assert.equal(state.selectedId, FIRST);
  assert.equal(state.editor, null);
});

test("openNew starts an unsaved draft", () => {
  const state = openNew(applyRuleList(emptyRules(), listed(rawRules())), "new-1");
  assert.ok(state.editor);
  assert.equal(state.editor.isNew, true);
  assert.equal(state.editor.base, null);
  assert.equal(state.editor.draft.id, "new-1");
  assert.equal(closeEditor(state).editor, null);
});

test("updateDraft marks the editor dirty", () => {
  assert.equal(editing().editor?.dirty, true);
});

test("same rule refreshed is not a conflict", () => {
  const raws = rawRules();
  raws[0].hitCount = 99;
  const state = applyRuleList(editing(), listed(raws));
  assert.equal(state.editor?.conflict, null);
  assert.equal(state.editor?.draft.name, "내가 고친 이름");
});

test("changed conflict keeps draft", () => {
  const raws = rawRules();
  raws[0].name = "다른 패널이 바꾼 이름";
  let state = applyRuleList(editing(), listed(raws));
  assert.equal(state.editor?.conflict?.kind, "changed");
  assert.equal(state.editor?.draft.name, "내가 고친 이름");
  state = resolveConflict(state, "keep");
  assert.equal(state.editor?.conflict, null);
  assert.equal(state.editor?.base?.name, "다른 패널이 바꾼 이름");
  assert.equal(state.editor?.draft.name, "내가 고친 이름");
  state = applyRuleList(state, listed(raws));
  assert.equal(state.editor?.conflict, null);
});

test("changed reload replaces draft", () => {
  const raws = rawRules();
  raws[0].name = "다른 패널이 바꾼 이름";
  let state = applyRuleList(editing(), listed(raws));
  state = resolveConflict(state, "reload");
  const latest = state.rules![0].known!;
  assert.deepEqual(state.editor?.draft, draftFromRule(latest));
  assert.equal(state.editor?.dirty, false);
  assert.equal(state.editor?.conflict, null);
});

test("becameUnknown forbids keep", () => {
  const raws = rawRules();
  raws[0].action = { type: "rewrite" };
  let state = applyRuleList(editing(), listed(raws));
  assert.deepEqual(state.editor?.conflict, { kind: "becameUnknown" });
  assert.deepEqual(resolveConflict(state, "keep"), state);
  assert.deepEqual(resolveConflict(state, "reload"), state);
  state = resolveConflict(state, "saveAsNew", "new-id");
  assert.equal(state.editor?.draft.id, "new-id");
  assert.equal(state.editor?.isNew, true);
  assert.equal(state.editor?.base, null);
  assert.equal(state.editor?.conflict, null);
  assert.equal(state.editor?.draft.name, "내가 고친 이름");
});

test("saveAsNew needs a new id", () => {
  const raws = rawRules();
  raws[0].action = { type: "rewrite" };
  const state = applyRuleList(editing(), listed(raws));
  assert.deepEqual(resolveConflict(state, "saveAsNew"), state);
});

test("removed conflict then readd keeps id", () => {
  let state = applyRuleList(editing(), listed(rawRules().slice(1)));
  assert.deepEqual(state.editor?.conflict, { kind: "removed" });
  state = resolveConflict(state, "readd");
  assert.equal(state.editor?.isNew, true);
  assert.equal(state.editor?.base, null);
  assert.equal(state.editor?.conflict, null);
  assert.equal(state.editor?.draft.id, FIRST);
  assert.equal(state.editor?.draft.name, "내가 고친 이름");
  state = applyRuleList(state, listed(rawRules().slice(1)));
  assert.equal(state.editor?.conflict, null);
});

test("reload is ignored for removed", () => {
  const state = applyRuleList(editing(), listed(rawRules().slice(1)));
  assert.deepEqual(resolveConflict(state, "reload"), state);
  assert.deepEqual(resolveConflict(state, "keep"), state);
  assert.deepEqual(resolveConflict(state, "saveAsNew", "x"), state);
});

test("discard after becameUnknown keeps selection", () => {
  const raws = rawRules();
  raws[0].action = { type: "rewrite" };
  const state = resolveConflict(applyRuleList(editing(), listed(raws)), "discard");
  assert.equal(state.editor, null);
  assert.equal(state.selectedId, FIRST);
});

test("discard after removed clears selection", () => {
  const state = resolveConflict(applyRuleList(editing(), listed(rawRules().slice(1))), "discard");
  assert.equal(state.editor, null);
  assert.equal(state.selectedId, null);
});

test("reconnect keeps draft", () => {
  const before = editing();
  const after = applyLoadError(before, { kind: "host", message: "target disconnected" });
  assert.deepEqual(after.loadError, { kind: "host", message: "target disconnected" });
  assert.deepEqual(after.editor, before.editor);
  assert.deepEqual(after.rules, before.rules);
  assert.equal(applyRuleList(after, listed(rawRules())).loadError, null);
});

test("activeRuleCount", () => {
  const raws = rawRules();
  const extra = JSON.parse(JSON.stringify(raws[0]));
  extra.id = "extra";
  extra.enabled = true;
  assert.equal(activeRuleCount(emptyRules()), 0);
  assert.equal(activeRuleCount(applyRuleList(emptyRules(), listed([...raws, extra]))), 2);
});

test("a clean editor follows a changed rule without a conflict", () => {
  let state = openRule(applyRuleList(emptyRules(), listed(rawRules())), FIRST);
  const raws = rawRules();
  raws[0].name = "다른 패널이 바꾼 이름";
  state = applyRuleList(state, listed(raws));
  const latest = state.rules![0].known!;
  assert.equal(state.editor?.conflict, null);
  assert.deepEqual(state.editor?.draft, draftFromRule(latest));
  assert.deepEqual(state.editor?.base, latest);
  assert.equal(state.editor?.dirty, false);
});
