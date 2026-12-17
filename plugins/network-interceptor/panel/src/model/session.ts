// Coordinates host calls (spec "연결과 재연결"): connection order, retries, re-subscribing, size checks before
// sending, and reading the rules again after a change. The host and the clock come in as arguments, so tests
// drive this with fakes. The UI reads `getState()` and calls the actions; it makes no host calls itself.
import {
  isDisconnectError,
  retryDelay,
  toProblem,
  type ConnectionStatus,
  type RetryReason,
} from "./connection.ts";
import {
  applyEvent,
  beginResume,
  dismiss,
  emptyIntercepts,
  failResume,
  finishResume,
  markConnectionLost,
  setDraft,
  type InterceptsState,
} from "./intercepts-state.ts";
import { OPERATIONS } from "./operations.ts";
import { parseEvent, parseRemoveOutput, parseResumeOutput, parseRuleList } from "./parse.ts";
import { buildResume, type InterceptDraft, type ResumeKind } from "./resume.ts";
import { ruleFromDraft, type RuleDraft } from "./rule-draft.ts";
import { moveInput, toggleInput } from "./rule-input.ts";
import * as rules from "./rules-state.ts";
import { deepEqual } from "./json.ts";
import { fitsInputLimit } from "./size.ts";
import type { ResumeInput, RulesSetInput } from "./types.ts";
import type { Problem } from "./validate.ts";

export interface HostContext {
  hasTarget: boolean;
  unavailable: { id: string; reason: string | null }[];
}

export interface Subscription {
  unsubscribe(): Promise<void>;
}

export interface HostPort {
  isAvailable(): boolean;
  context(): Promise<HostContext>;
  listRules(): Promise<unknown>;
  setRule(input: RulesSetInput): Promise<unknown>;
  removeRule(input: { id: string }): Promise<unknown>;
  observe(onEvent: (event: unknown) => void, onError: (error: unknown) => void): Promise<Subscription>;
  resume(input: ResumeInput): Promise<unknown>;
  ready(): Promise<void>;
}

export interface Clock {
  now(): number;
  setTimeout(fn: () => void, ms: number): unknown;
  clearTimeout(handle: unknown): void;
}

export interface SessionState {
  connection: ConnectionStatus;
  rules: rules.RulesState;
  intercepts: InterceptsState;
  /** The last list action's problem (toggle, move, remove, write while disconnected). */
  notice: Problem | null;
}

export type ToggleResult = "sent" | "exhausted" | "unknown" | "busy" | "notConnected";

export interface Session {
  getState(): SessionState;
  subscribe(listener: () => void): () => void;
  start(): void;
  retryNow(): void;
  refreshRules(): Promise<void>;
  openRule(id: string): void;
  openNew(): void;
  updateDraft(draft: RuleDraft): void;
  closeEditor(): void;
  resolveConflict(choice: rules.ConflictChoice, newId?: string): void;
  saveDraft(): Promise<void>;
  toggleRule(id: string, enabled: boolean): Promise<ToggleResult>;
  moveRule(id: string, direction: -1 | 1): Promise<void>;
  removeRule(id: string): Promise<void>;
  setInterceptDraft(id: string, draft: InterceptDraft | null): void;
  resume(id: string, kind: ResumeKind): Promise<void>;
  dismissIntercept(id: string): void;
  dismissNotice(): void;
  dispose(): void;
}

const PANEL_OPERATIONS: readonly string[] = Object.values(OPERATIONS);
const notConnected: Problem = { kind: "local", code: "notConnected" };
const inputTooLarge: Problem = { kind: "local", code: "inputTooLarge" };
const alreadyRemoved: Problem = { kind: "local", code: "alreadyRemoved" };

export function createSession(port: HostPort, clock: Clock): Session {
  let state: SessionState = {
    connection: { kind: "connecting" },
    rules: rules.emptyRules(),
    intercepts: emptyIntercepts(),
    notice: null,
  };
  const listeners = new Set<() => void>();
  /** Bumped by every connection attempt and by dispose; callbacks from an older attempt are ignored. */
  let generation = 0;
  let attempt = 0;
  let timer: unknown = null;
  let subscription: Subscription | null = null;
  let readySent = false;
  let disposed = false;

  const set = (change: Partial<SessionState>): void => {
    state = { ...state, ...change };
    for (const listener of [...listeners]) listener();
  };
  const setRules = (next: rules.RulesState): void => set({ rules: next });
  const setIntercepts = (next: InterceptsState): void => set({ intercepts: next });

  const cancelTimer = (): void => {
    if (timer !== null) clock.clearTimeout(timer);
    timer = null;
  };

  function scheduleRetry(reason: RetryReason, message: string | null): void {
    cancelTimer();
    const delay = retryDelay(attempt);
    attempt += 1;
    set({ connection: { kind: "retrying", reason, message, attempt, retryAt: clock.now() + delay } });
    timer = clock.setTimeout(() => {
      timer = null;
      void connect();
    }, delay);
  }

  function connectionLost(error: unknown): void {
    if (disposed) return;
    generation += 1;
    setIntercepts(markConnectionLost(state.intercepts));
    scheduleRetry("disconnected", toProblem(error).message);
  }

  /**
   * After a failed call: only a disconnect changes the connection, and only for the connection the call went
   * out on. A late error from before a reconnect must not drop the new connection.
   */
  function afterCallError(error: unknown, sentOn: number): void {
    if (isDisconnectError(error) && sentOn === generation && state.connection.kind === "connected") {
      connectionLost(error);
    }
  }

  async function connect(): Promise<void> {
    if (disposed) return;
    const current = ++generation;
    const stale = (): boolean => disposed || current !== generation;
    set({ connection: { kind: "connecting" } });
    try {
      const context = await port.context();
      if (stale()) return;
      if (!context.hasTarget) return scheduleRetry("noTarget", null);
      const missing = context.unavailable.find((item) => PANEL_OPERATIONS.includes(item.id));
      if (missing) return scheduleRetry("operationsUnavailable", missing.reason);
      if (subscription) {
        const previous = subscription;
        subscription = null;
        await previous.unsubscribe().catch(() => undefined);
        if (stale()) return;
      }
      const next = await port.observe(
        (event) => {
          if (!stale()) onEvent(event);
        },
        (error) => {
          if (!stale()) connectionLost(error);
        },
      );
      if (stale()) {
        await next.unsubscribe().catch(() => undefined);
        return;
      }
      subscription = next;
      if (!readySent) {
        await port.ready();
        readySent = true;
        if (stale()) return;
      }
      attempt = 0;
      set({ connection: { kind: "connected" } });
      await refreshRules();
    } catch (error) {
      if (!stale()) connectionLost(error);
    }
  }

  function onEvent(raw: unknown): void {
    const event = parseEvent(raw);
    if (event) setIntercepts(applyEvent(state.intercepts, event, clock.now()));
  }

  async function refreshRules(): Promise<void> {
    if (state.connection.kind !== "connected") return;
    const current = generation;
    try {
      const output = await port.listRules();
      if (disposed || current !== generation) return;
      setRules(rules.applyRuleList(state.rules, parseRuleList(output)));
    } catch (error) {
      if (disposed || current !== generation) return;
      if (isDisconnectError(error)) connectionLost(error);
      else setRules(rules.applyLoadError(state.rules, toProblem(error)));
    }
  }

  /** True when a write may go out; otherwise records why not. */
  function canWrite(): boolean {
    if (state.connection.kind === "connected") return true;
    set({ notice: notConnected });
    return false;
  }

  const isPending = (id: string): boolean => state.rules.pendingIds.includes(id);
  const setPending = (id: string, pending: boolean): void => {
    const others = state.rules.pendingIds.filter((value) => value !== id);
    setRules({ ...state.rules, pendingIds: pending ? [...others, id] : others });
  };

  /** Sends one rule change; problems go to `notice`. */
  /**
   * Sends one rule change; problems go to `notice`. The rule stays pending until the list is read again, so a
   * second click never works from the old list and sends the same change twice.
   */
  async function sendListChange(id: string, send: () => Promise<unknown>): Promise<void> {
    const sentOn = generation;
    setPending(id, true);
    try {
      await send();
    } catch (error) {
      set({ notice: toProblem(error) });
      afterCallError(error, sentOn);
    }
    try {
      await refreshRules();
    } finally {
      setPending(id, false);
    }
  }

  function updateEditor(change: (editor: rules.Editor) => rules.Editor): void {
    if (state.rules.editor) setRules({ ...state.rules, editor: change(state.rules.editor) });
  }

  async function saveDraft(): Promise<void> {
    const editor = state.rules.editor;
    if (!editor || editor.saving || editor.conflict !== null) return;
    const { rule } = ruleFromDraft(editor.draft);
    if (!rule || isPending(rule.id) || !canWrite()) return;
    const input: RulesSetInput = { rule };
    if (!fitsInputLimit(input)) return updateEditor((value) => ({ ...value, saveError: inputTooLarge }));
    const sentDraft = editor.draft;
    const sentOn = generation;
    updateEditor((value) => ({ ...value, saving: true, saveError: null }));
    setPending(rule.id, true);
    try {
      await port.setRule(input);
      updateEditor((value) =>
        value.draft.id === rule.id
          ? { ...value, saving: false, base: rule, isNew: false, dirty: !deepEqual(value.draft, sentDraft) }
          : value,
      );
    } catch (error) {
      updateEditor((value) => ({ ...value, saving: false, saveError: toProblem(error) }));
      afterCallError(error, sentOn);
    } finally {
      setPending(rule.id, false);
    }
    await refreshRules();
  }

  async function toggleRule(id: string, enabled: boolean): Promise<ToggleResult> {
    const rule = state.rules.rules?.find((candidate) => candidate.id === id);
    if (!rule) return "unknown";
    if (isPending(id)) return "busy";
    const result = toggleInput(rule, enabled);
    if (!result.ok) return result.reason === "exhausted" ? "exhausted" : "unknown";
    if (!canWrite()) return "notConnected";
    if (!fitsInputLimit(result.input)) {
      set({ notice: inputTooLarge });
      return "sent";
    }
    set({ notice: null });
    await sendListChange(id, () => port.setRule(result.input));
    return "sent";
  }

  async function moveRule(id: string, direction: -1 | 1): Promise<void> {
    const list = state.rules.rules;
    if (!list || isPending(id)) return;
    const result = moveInput(list, id, direction);
    if (!result.ok || !canWrite()) return;
    if (!fitsInputLimit(result.input)) return set({ notice: inputTooLarge });
    set({ notice: null });
    await sendListChange(id, () => port.setRule(result.input));
  }

  async function removeRule(id: string): Promise<void> {
    if (isPending(id) || !canWrite()) return;
    set({ notice: null });
    await sendListChange(id, async () => {
      const removed = parseRemoveOutput(await port.removeRule({ id }));
      if (!removed) set({ notice: alreadyRemoved });
      else if (state.rules.selectedId === id) setRules({ ...state.rules, selectedId: null, editor: null });
    });
  }

  async function resume(id: string, kind: ResumeKind): Promise<void> {
    const entry = state.intercepts.entries.find((value) => value.intercept.id === id);
    if (!entry || (entry.status !== "waiting" && entry.status !== "unknown")) return;
    if (!canWrite()) return;
    const { input } = buildResume(entry.intercept, entry.draft, kind);
    if (!input) return;
    if (!fitsInputLimit(input)) {
      return setIntercepts(failResume(state.intercepts, id, inputTooLarge));
    }
    const sentOn = generation;
    setIntercepts(beginResume(state.intercepts, id));
    try {
      const output = await port.resume(input);
      setIntercepts(finishResume(state.intercepts, id, parseResumeOutput(output)));
    } catch (error) {
      setIntercepts(failResume(state.intercepts, id, toProblem(error)));
      afterCallError(error, sentOn);
    }
  }

  return {
    getState: () => state,
    subscribe(listener) {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    start() {
      if (!port.isAvailable()) return set({ connection: { kind: "unavailable" } });
      void connect();
    },
    retryNow() {
      if (disposed || state.connection.kind === "unavailable") return;
      cancelTimer();
      attempt = 0;
      void connect();
    },
    refreshRules,
    openRule: (id) => setRules(rules.openRule(state.rules, id)),
    openNew: () => setRules(rules.openNew(state.rules, crypto.randomUUID())),
    updateDraft: (draft) => setRules(rules.updateDraft(state.rules, draft)),
    closeEditor: () => setRules(rules.closeEditor(state.rules)),
    resolveConflict(choice, newId) {
      const id = choice === "saveAsNew" ? (newId ?? crypto.randomUUID()) : newId;
      setRules(rules.resolveConflict(state.rules, choice, id));
    },
    saveDraft,
    toggleRule,
    moveRule,
    removeRule,
    setInterceptDraft: (id, draft) => setIntercepts(setDraft(state.intercepts, id, draft)),
    resume,
    dismissIntercept: (id) => setIntercepts(dismiss(state.intercepts, id)),
    dismissNotice: () => set({ notice: null }),
    dispose() {
      disposed = true;
      generation += 1;
      cancelTimer();
      const current = subscription;
      subscription = null;
      void current?.unsubscribe().catch(() => undefined);
      listeners.clear();
    },
  };
}
