import assert from "node:assert/strict";
import test from "node:test";
import {
  MAX_ENDED,
  applyEvent,
  beginResume,
  dismiss,
  emptyIntercepts,
  failResume,
  finishResume,
  markConnectionLost,
  remainingMs,
  setDraft,
  type InterceptsState,
} from "./intercepts-state.ts";
import { parseEvent } from "./parse.ts";
import { draftFromIntercept } from "./resume.ts";
import { contractExamples } from "./test-support.ts";
import type { Intercept } from "./types.ts";

const requestIntercept = (id = "i-1"): Intercept => {
  const event = parseEvent(contractExamples("intercepts.observe", "output")[0]);
  assert.ok(event && event.type === "paused");
  return { ...event.intercept, id };
};

const paused = (state: InterceptsState, intercept: Intercept, now = 1000): InterceptsState =>
  applyEvent(state, { type: "paused", intercept }, now);

const entry = (state: InterceptsState, id: string) => {
  const found = state.entries.find((candidate) => candidate.intercept.id === id);
  assert.ok(found);
  return found;
};

test("remaining never negative", () => {
  const state = paused(emptyIntercepts(), requestIntercept(), 1000);
  const item = entry(state, "i-1");
  assert.equal(remainingMs(item, 11000), 20000);
  assert.equal(remainingMs(item, 99999), 0);
  assert.ok(remainingMs(item, 500) <= 30000);
  assert.ok(remainingMs(item, 500) >= 0);
});

test("paused adds at the end and the same id updates in place keeping the draft", () => {
  let state = paused(emptyIntercepts(), requestIntercept("a"));
  state = paused(state, requestIntercept("b"));
  const draft = { ...draftFromIntercept(requestIntercept("a")), url: "https://changed.example.com/" };
  state = setDraft(state, "a", draft);
  const again = { ...requestIntercept("a"), remainingMilliseconds: 5000 };
  state = paused(state, again, 2000);
  assert.deepEqual(
    state.entries.map((item) => item.intercept.id),
    ["a", "b"],
  );
  const updated = entry(state, "a");
  assert.equal(updated.receivedAt, 2000);
  assert.equal(updated.intercept.remainingMilliseconds, 5000);
  assert.deepEqual(updated.draft, draft);
  assert.equal(updated.status, "waiting");
});

test("finishResume reasons", () => {
  let state = paused(emptyIntercepts(), requestIntercept("a"));
  state = paused(state, requestIntercept("b"));
  state = finishResume(beginResume(state, "a"), "a", { resumed: false, reason: "notFound" });
  state = finishResume(beginResume(state, "b"), "b", { resumed: false, reason: "futureReason" });
  assert.deepEqual([entry(state, "a").status, entry(state, "a").endReason], ["ended", "notFound"]);
  assert.equal(entry(state, "b").endReason, "futureReason");
});

test("finishResume without a reason uses notResumed", () => {
  const state = finishResume(paused(emptyIntercepts(), requestIntercept()), "i-1", { resumed: false });
  assert.equal(entry(state, "i-1").endReason, "notResumed");
});

test("ended before resume answer", () => {
  let state = beginResume(paused(emptyIntercepts(), requestIntercept()), "i-1");
  assert.equal(entry(state, "i-1").status, "sending");
  state = applyEvent(state, { type: "ended", interceptId: "i-1", reason: "resumed" }, 2000);
  state = finishResume(state, "i-1", { resumed: true });
  assert.deepEqual([entry(state, "i-1").status, entry(state, "i-1").endReason], ["ended", "resumed"]);
});

test("resume answer before ended", () => {
  let state = beginResume(paused(emptyIntercepts(), requestIntercept()), "i-1");
  state = finishResume(state, "i-1", { resumed: true });
  state = applyEvent(state, { type: "ended", interceptId: "i-1", reason: "resumed" }, 2000);
  assert.deepEqual([entry(state, "i-1").status, entry(state, "i-1").endReason], ["ended", "resumed"]);
});

test("a late resume answer does not change the ended reason", () => {
  let state = beginResume(paused(emptyIntercepts(), requestIntercept()), "i-1");
  state = applyEvent(state, { type: "ended", interceptId: "i-1", reason: "timeout" }, 2000);
  state = finishResume(state, "i-1", { resumed: false, reason: "alreadyEnded" });
  assert.equal(entry(state, "i-1").endReason, "timeout");
});

test("failResume keeps waiting", () => {
  let state = beginResume(paused(emptyIntercepts(), requestIntercept()), "i-1");
  state = failResume(state, "i-1", { kind: "host", message: "nope" });
  const item = entry(state, "i-1");
  assert.equal(item.status, "waiting");
  assert.deepEqual(item.error, { kind: "host", message: "nope" });
});

test("markConnectionLost then same paused revives with draft", () => {
  let state = paused(emptyIntercepts(), requestIntercept("a"));
  state = paused(state, requestIntercept("b"));
  state = beginResume(state, "b");
  const draft = { ...draftFromIntercept(requestIntercept("a")), method: "PUT" };
  state = setDraft(state, "a", draft);
  state = markConnectionLost(state);
  assert.deepEqual(
    state.entries.map((item) => item.status),
    ["unknown", "unknown"],
  );
  state = paused(state, requestIntercept("a"), 5000);
  assert.equal(entry(state, "a").status, "waiting");
  assert.deepEqual(entry(state, "a").draft, draft);
});

test("dismiss ignores waiting", () => {
  let state = paused(emptyIntercepts(), requestIntercept("a"));
  state = paused(state, requestIntercept("b"));
  state = paused(state, requestIntercept("c"));
  state = applyEvent(state, { type: "ended", interceptId: "b", reason: "timeout" }, 2000);
  state = dismiss(state, "a");
  state = dismiss(state, "b");
  assert.deepEqual(
    state.entries.map((item) => item.intercept.id),
    ["a", "c"],
  );
  state = dismiss(markConnectionLost(state), "c");
  assert.deepEqual(
    state.entries.map((item) => item.intercept.id),
    ["a"],
  );
});

test("ended for an unknown id changes nothing", () => {
  const state = paused(emptyIntercepts(), requestIntercept());
  assert.deepEqual(applyEvent(state, { type: "ended", interceptId: "other", reason: "timeout" }, 2000), state);
});

test("the oldest ended entry goes first past the limit", () => {
  assert.equal(MAX_ENDED, 50);
  let state = paused(emptyIntercepts(), requestIntercept("live"));
  for (let index = 0; index <= MAX_ENDED; index += 1) {
    state = paused(state, requestIntercept(`e${index}`));
    state = applyEvent(state, { type: "ended", interceptId: `e${index}`, reason: "timeout" }, 2000);
  }
  const ids = state.entries.map((item) => item.intercept.id);
  assert.equal(ids.length, MAX_ENDED + 1);
  assert.equal(ids[0], "live");
  assert.equal(ids.includes("e0"), false);
  assert.equal(ids.includes(`e${MAX_ENDED}`), true);
});

test("functions return a new state", () => {
  const before = emptyIntercepts();
  const after = paused(before, requestIntercept());
  assert.equal(before.entries.length, 0);
  assert.notEqual(after, before);
});

test("failResume keeps an unknown entry unknown", () => {
  let state = beginResume(paused(emptyIntercepts(), requestIntercept()), "i-1");
  state = markConnectionLost(state);
  state = failResume(state, "i-1", { kind: "host", message: "gone" });
  assert.equal(entry(state, "i-1").status, "unknown");
  assert.deepEqual(entry(state, "i-1").error, { kind: "host", message: "gone" });
});
