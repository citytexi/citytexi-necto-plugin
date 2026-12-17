// The breakpoint list: paused calls in the order they paused, plus recently ended ones (spec "중단점 탭").
// Every function returns a new state. Times come in as arguments; nothing here reads a clock.
import type { InterceptDraft } from "./resume.ts";
import type { Intercept, InterceptEvent, ResumeOutput } from "./types.ts";
import type { Problem } from "./validate.ts";

export const MAX_ENDED = 50;

export type EntryStatus = "waiting" | "sending" | "unknown" | "ended";

export interface InterceptEntry {
  intercept: Intercept;
  /** Monotonic time the latest `paused` event for this id arrived. */
  receivedAt: number;
  status: EntryStatus;
  endReason?: string;
  draft: InterceptDraft | null;
  error: Problem | null;
}

export interface InterceptsState {
  entries: InterceptEntry[];
}

export const emptyIntercepts = (): InterceptsState => ({ entries: [] });

function update(
  state: InterceptsState,
  id: string,
  change: (entry: InterceptEntry) => InterceptEntry,
): InterceptsState {
  if (!state.entries.some((entry) => entry.intercept.id === id)) return state;
  return { entries: state.entries.map((entry) => (entry.intercept.id === id ? change(entry) : entry)) };
}

/** Drops the oldest ended entries past `MAX_ENDED`. Waiting and unknown entries are never dropped here. */
function capEnded(state: InterceptsState): InterceptsState {
  let excess = state.entries.filter((entry) => entry.status === "ended").length - MAX_ENDED;
  if (excess <= 0) return state;
  return {
    entries: state.entries.filter((entry) => {
      if (excess > 0 && entry.status === "ended") {
        excess -= 1;
        return false;
      }
      return true;
    }),
  };
}

const end = (entry: InterceptEntry, reason: string): InterceptEntry => ({ ...entry, status: "ended", endReason: reason });

export function applyEvent(state: InterceptsState, event: InterceptEvent, now: number): InterceptsState {
  if (event.type === "ended") return capEnded(update(state, event.interceptId, (entry) => end(entry, event.reason)));
  const { intercept } = event;
  if (state.entries.some((entry) => entry.intercept.id === intercept.id)) {
    return update(state, intercept.id, (entry) => {
      const revived: InterceptEntry = { ...entry, intercept, receivedAt: now, status: "waiting" };
      delete revived.endReason;
      return revived;
    });
  }
  return {
    entries: [...state.entries, { intercept, receivedAt: now, status: "waiting", draft: null, error: null }],
  };
}

export function markConnectionLost(state: InterceptsState): InterceptsState {
  return {
    entries: state.entries.map((entry) =>
      entry.status === "waiting" || entry.status === "sending" ? { ...entry, status: "unknown" } : entry,
    ),
  };
}

export const beginResume = (state: InterceptsState, id: string): InterceptsState =>
  update(state, id, (entry) => ({ ...entry, status: "sending", error: null }));

export function finishResume(state: InterceptsState, id: string, output: ResumeOutput): InterceptsState {
  return capEnded(
    update(state, id, (entry) =>
      entry.status === "ended" ? entry : end(entry, output.resumed ? "resumed" : (output.reason ?? "notResumed")),
    ),
  );
}

/**
 * A rejected resume does not end the breakpoint (contract section 7). An entry already marked unknown by a lost
 * connection stays unknown: the rejection says nothing about whether the app still holds the call.
 */
export function failResume(state: InterceptsState, id: string, problem: Problem): InterceptsState {
  return update(state, id, (entry) => {
    if (entry.status === "ended") return entry;
    return { ...entry, status: entry.status === "unknown" ? "unknown" : "waiting", error: problem };
  });
}

export const setDraft = (state: InterceptsState, id: string, draft: InterceptDraft | null): InterceptsState =>
  update(state, id, (entry) => ({ ...entry, draft }));

export function dismiss(state: InterceptsState, id: string): InterceptsState {
  return {
    entries: state.entries.filter(
      (entry) => entry.intercept.id !== id || (entry.status !== "ended" && entry.status !== "unknown"),
    ),
  };
}

/** Time left, counted from when the event arrived; never below 0 or above what the app reported. */
export function remainingMs(entry: InterceptEntry, now: number): number {
  const elapsed = Math.max(0, now - entry.receivedAt);
  return Math.max(0, entry.intercept.remainingMilliseconds - elapsed);
}
