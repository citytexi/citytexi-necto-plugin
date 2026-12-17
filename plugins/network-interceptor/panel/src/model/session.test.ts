import assert from "node:assert/strict";
import { afterEach, test } from "node:test";
import { draftFromIntercept } from "./resume.ts";
import { createSession, type Clock, type HostContext, type HostPort, type Session } from "./session.ts";
import { contractExamples, schemaFailure } from "./test-support.ts";

type Raw = Record<string, any>;

const rawRules = (): Raw[] =>
  JSON.parse(JSON.stringify((contractExamples("rules.list", "output")[0] as { rules: Raw[] }).rules));
const FIRST = "6a0f3c5e-2b1d-4c8e-9f7a-1e2d3c4b5a69";
const EXHAUSTED = "0d9e8f7a-6b5c-4d3e-8f2a-1b0c9d8e7f6a";
const pausedEvent = (): Raw => JSON.parse(JSON.stringify(contractExamples("intercepts.observe", "output")[0]));
const INTERCEPT = "c4d3e2f1-a0b9-4c8d-8e7f-6a5b4c3d2e1f";

/** Pending promise the test settles by hand. */
function deferred<T>(): { promise: Promise<T>; resolve: (value: T) => void; reject: (error: unknown) => void } {
  let resolve!: (value: T) => void;
  let reject!: (error: unknown) => void;
  const promise = new Promise<T>((ok, fail) => {
    resolve = ok;
    reject = fail;
  });
  return { promise, resolve, reject };
}

type Reply = { value?: unknown; error?: unknown; pending?: Promise<unknown> };

/** Fake host: records calls, answers from per-method queues (falling back to defaults). */
class FakePort implements HostPort {
  calls: string[] = [];
  available = true;
  context_: HostContext = { hasTarget: true, unavailable: [] };
  list: unknown = { rules: rawRules() };
  queues: Record<string, Reply[]> = {};
  inputs: Array<{ id: string; input: unknown }> = [];
  onEvent: (event: unknown) => void = () => undefined;
  onError: (error: unknown) => void = () => undefined;

  next(method: string, reply: Reply): void {
    (this.queues[method] ??= []).push(reply);
  }

  private answer(method: string, fallback: unknown): Promise<any> {
    this.calls.push(method);
    const reply = this.queues[method]?.shift();
    if (!reply) return Promise.resolve(fallback);
    if (reply.pending) return reply.pending;
    if ("error" in reply) return Promise.reject(reply.error);
    return Promise.resolve(reply.value);
  }

  private record(id: string, input: unknown): void {
    this.inputs.push({ id, input });
  }

  isAvailable(): boolean {
    this.calls.push("isAvailable");
    return this.available;
  }
  context(): Promise<HostContext> {
    return this.answer("context", this.context_);
  }
  listRules(): Promise<unknown> {
    return this.answer("listRules", this.list);
  }
  setRule(input: unknown): Promise<unknown> {
    this.record("rules.set", input);
    return this.answer("setRule", {});
  }
  removeRule(input: { id: string }): Promise<unknown> {
    this.record("rules.remove", input);
    return this.answer("removeRule", { removed: true });
  }
  resume(input: unknown): Promise<unknown> {
    this.record("intercepts.resume", input);
    return this.answer("resume", { resumed: true });
  }
  ready(): Promise<void> {
    return this.answer("ready", undefined);
  }
  async observe(onEvent: (event: unknown) => void, onError: (error: unknown) => void) {
    await this.answer("observe", undefined);
    this.onEvent = onEvent;
    this.onError = onError;
    return {
      unsubscribe: async () => {
        this.calls.push("unsubscribe");
      },
    };
  }
  count(method: string): number {
    return this.calls.filter((call) => call === method).length;
  }
}

class FakeClock implements Clock {
  time = 0;
  timers: Array<{ at: number; fn: () => void; handle: number; ms: number }> = [];
  private nextHandle = 1;
  now(): number {
    return this.time;
  }
  setTimeout(fn: () => void, ms: number): unknown {
    const handle = this.nextHandle++;
    this.timers.push({ at: this.time + ms, fn, handle, ms });
    return handle;
  }
  clearTimeout(handle: unknown): void {
    this.timers = this.timers.filter((timer) => timer.handle !== handle);
  }
  /** Delays of the timers waiting now. */
  get delays(): number[] {
    return this.timers.map((timer) => timer.ms);
  }
  async tick(ms: number): Promise<void> {
    this.time += ms;
    const due = this.timers.filter((timer) => timer.at <= this.time);
    this.timers = this.timers.filter((timer) => timer.at > this.time);
    for (const timer of due) timer.fn();
    await settle();
  }
}

async function settle(): Promise<void> {
  for (let index = 0; index < 20; index += 1) await new Promise((resolve) => setImmediate(resolve));
}

const disconnect = { code: "TARGET_DISCONNECTED", message: "target disconnected" };

let session: Session | null = null;
let port: FakePort;
let clock: FakeClock;

async function connected(): Promise<Session> {
  port = new FakePort();
  clock = new FakeClock();
  session = createSession(port, clock);
  session.start();
  await settle();
  return session;
}

afterEach(() => {
  // Every input the fake host received passes the manifest schema of its operation.
  for (const { id, input } of port?.inputs ?? []) assert.equal(schemaFailure(id, "input", input), null, id);
  session?.dispose();
  session = null;
});

test("connect order", async () => {
  const s = await connected();
  assert.deepEqual(port.calls, ["isAvailable", "context", "observe", "ready", "listRules"]);
  assert.equal(s.getState().connection.kind, "connected");
  assert.equal(s.getState().rules.rules?.length, 2);
});

test("unavailable does not retry", async () => {
  port = new FakePort();
  port.available = false;
  clock = new FakeClock();
  session = createSession(port, clock);
  session.start();
  await settle();
  assert.equal(session.getState().connection.kind, "unavailable");
  assert.equal(clock.timers.length, 0);
  assert.deepEqual(port.calls, ["isAvailable"]);
});

test("noTarget retries with backoff", async () => {
  port = new FakePort();
  port.context_ = { hasTarget: false, unavailable: [] };
  clock = new FakeClock();
  session = createSession(port, clock);
  session.start();
  await settle();
  const status = session.getState().connection;
  assert.equal(status.kind, "retrying");
  assert.equal(status.kind === "retrying" && status.reason, "noTarget");
  assert.deepEqual(clock.delays, [1000]);
  await clock.tick(1000);
  assert.equal(port.count("context"), 2);
  assert.deepEqual(clock.delays, [2000]);
});

test("operationsUnavailable shows reason", async () => {
  port = new FakePort();
  port.context_ = {
    hasTarget: true,
    unavailable: [{ id: "rules.list", reason: "The selected app does not provide this operation" }],
  };
  clock = new FakeClock();
  session = createSession(port, clock);
  session.start();
  await settle();
  const status = session.getState().connection;
  assert.ok(status.kind === "retrying");
  assert.equal(status.reason, "operationsUnavailable");
  assert.equal(status.message, "The selected app does not provide this operation");
  assert.deepEqual(clock.delays, [1000]);
  assert.equal(port.count("observe"), 0);
});

test("an unavailable operation the panel does not call is ignored", async () => {
  port = new FakePort();
  port.context_ = { hasTarget: true, unavailable: [{ id: "other.op", reason: null }] };
  clock = new FakeClock();
  session = createSession(port, clock);
  session.start();
  await settle();
  assert.equal(session.getState().connection.kind, "connected");
});

test("stream error marks waiting intercepts unknown and resubscribes after unsubscribe", async () => {
  const s = await connected();
  port.onEvent(pausedEvent());
  assert.equal(s.getState().intercepts.entries[0].status, "waiting");
  port.onError(disconnect);
  await settle();
  const status = s.getState().connection;
  assert.ok(status.kind === "retrying");
  assert.equal(status.reason, "disconnected");
  assert.equal(status.message, "target disconnected");
  assert.equal(s.getState().intercepts.entries[0].status, "unknown");
  await clock.tick(1000);
  const unsubscribe = port.calls.indexOf("unsubscribe");
  const secondObserve = port.calls.lastIndexOf("observe");
  assert.ok(unsubscribe > 0 && unsubscribe < secondObserve);
  assert.equal(port.count("observe"), 2);
  assert.equal(port.count("ready"), 1);
  assert.equal(s.getState().connection.kind, "connected");
  port.onEvent(pausedEvent());
  assert.equal(s.getState().intercepts.entries[0].status, "waiting");
});

test("events from an old subscription are ignored", async () => {
  const s = await connected();
  const oldOnEvent = port.onEvent;
  port.onError(disconnect);
  await clock.tick(1000);
  oldOnEvent(pausedEvent());
  assert.equal(s.getState().intercepts.entries.length, 0);
});

test("unknown event ignored", async () => {
  const s = await connected();
  const before = s.getState().intercepts;
  port.onEvent({ type: "future" });
  port.onEvent({ type: "paused" });
  assert.equal(s.getState().intercepts, before);
});

test("non-disconnect error keeps connection", async () => {
  const s = await connected();
  s.openRule(FIRST);
  const draft = { ...s.getState().rules.editor!.draft, name: "새 이름" };
  s.updateDraft(draft);
  port.next("setRule", { error: { code: "INVALID_INPUT", message: "bad glob" } });
  await s.saveDraft();
  assert.equal(s.getState().connection.kind, "connected");
  assert.deepEqual(s.getState().rules.editor?.saveError, { kind: "host", message: "bad glob" });
  assert.deepEqual(s.getState().rules.editor?.draft, draft);
  assert.equal(s.getState().rules.editor?.saving, false);
});

test("save success keeps the editor open with the saved rule as base", async () => {
  const s = await connected();
  s.openRule(FIRST);
  const draft = { ...s.getState().rules.editor!.draft, name: "새 이름" };
  s.updateDraft(draft);
  const saved = rawRules();
  saved[0].name = "새 이름";
  port.list = { rules: saved };
  await s.saveDraft();
  const editor = s.getState().rules.editor;
  assert.ok(editor);
  assert.equal(editor.base?.name, "새 이름");
  assert.equal(editor.dirty, false);
  assert.equal(editor.isNew, false);
  assert.equal(editor.conflict, null);
  assert.equal(port.count("listRules"), 2);
});

test("a new rule is sent without index and becomes saved", async () => {
  const s = await connected();
  s.openNew();
  const draft = { ...s.getState().rules.editor!.draft, urlValue: "https://api.example.com/*" };
  s.updateDraft(draft);
  await s.saveDraft();
  const sent = port.inputs.find((item) => item.id === "rules.set")?.input as Raw;
  assert.equal(sent.index, undefined);
  assert.equal(sent.rule.id, draft.id);
  assert.equal(s.getState().rules.editor?.isNew, false);
});

test("oversize input is never sent", async () => {
  const s = await connected();
  s.openNew();
  const draft = s.getState().rules.editor!.draft;
  s.updateDraft({
    ...draft,
    urlValue: "*",
    mock: { status: "200", headers: null, body: { encoding: "utf8", data: "a".repeat(57400) } },
  });
  await s.saveDraft();
  assert.equal(port.count("setRule"), 0);
  assert.deepEqual(s.getState().rules.editor?.saveError, { kind: "local", code: "inputTooLarge" });
});

test("an invalid draft is not sent", async () => {
  const s = await connected();
  s.openNew();
  await s.saveDraft();
  assert.equal(port.count("setRule"), 0);
});

test("toggle twice while pending sends once", async () => {
  const s = await connected();
  const pending = deferred<unknown>();
  port.next("setRule", { pending: pending.promise });
  const first = s.toggleRule(FIRST, false);
  assert.equal(await s.toggleRule(FIRST, false), "busy");
  pending.resolve({});
  assert.equal(await first, "sent");
  assert.equal(port.count("setRule"), 1);
  const sent = port.inputs[0].input as Raw;
  assert.equal(sent.rule.enabled, false);
  assert.equal(sent.rule.hitCount, undefined);
  assert.equal(port.count("listRules"), 2);
});

test("toggle rejection shows the message and reads the rules again", async () => {
  const s = await connected();
  port.next("setRule", { error: { code: "INVALID_INPUT", message: "no" } });
  await s.toggleRule(FIRST, false);
  assert.deepEqual(s.getState().notice, { kind: "host", message: "no" });
  assert.equal(s.getState().rules.rules?.[0].enabled, true);
});

test("exhausted toggle sends nothing", async () => {
  const s = await connected();
  assert.equal(await s.toggleRule(EXHAUSTED, true), "exhausted");
  assert.equal(port.count("setRule"), 0);
});

test("unknown rule toggle sends nothing", async () => {
  port = new FakePort();
  const raws = rawRules();
  raws[0].action = { type: "rewrite" };
  port.list = { rules: raws };
  clock = new FakeClock();
  session = createSession(port, clock);
  session.start();
  await settle();
  assert.equal(await session.toggleRule(FIRST, false), "unknown");
  assert.equal(port.count("setRule"), 0);
});

test("move sends the rule with its final index", async () => {
  const s = await connected();
  await s.moveRule(FIRST, 1);
  const sent = port.inputs[0].input as Raw;
  assert.equal(sent.index, 1);
  assert.equal(sent.rule.id, FIRST);
  await s.moveRule(FIRST, -1);
  assert.equal(port.count("setRule"), 1);
});

test("remove false refreshes", async () => {
  const s = await connected();
  port.next("removeRule", { value: { removed: false } });
  await s.removeRule(FIRST);
  assert.equal(port.count("listRules"), 2);
  assert.deepEqual(s.getState().notice, { kind: "local", code: "alreadyRemoved" });
});

test("removing the open rule closes its editor", async () => {
  const s = await connected();
  s.openRule(FIRST);
  port.list = { rules: rawRules().slice(1) };
  await s.removeRule(FIRST);
  assert.equal(s.getState().rules.editor, null);
  assert.equal(s.getState().rules.selectedId, null);
});

test("write while disconnected is refused", async () => {
  const s = await connected();
  port.onError(disconnect);
  await settle();
  await s.removeRule(FIRST);
  assert.equal(port.count("removeRule"), 0);
  assert.deepEqual(s.getState().notice, { kind: "local", code: "notConnected" });
  assert.equal(await s.toggleRule(FIRST, false), "notConnected");
  assert.equal(port.count("setRule"), 0);
});

test("resume twice while sending sends once", async () => {
  const s = await connected();
  port.onEvent(pausedEvent());
  const pending = deferred<unknown>();
  port.next("resume", { pending: pending.promise });
  const first = s.resume(INTERCEPT, "proceed");
  await s.resume(INTERCEPT, "abort");
  assert.equal(s.getState().intercepts.entries[0].status, "sending");
  pending.resolve({ resumed: true });
  await first;
  assert.equal(port.count("resume"), 1);
  assert.equal(s.getState().intercepts.entries[0].endReason, "resumed");
});

test("resume with an edited draft sends only the change", async () => {
  const s = await connected();
  port.onEvent(pausedEvent());
  const entry = s.getState().intercepts.entries[0];
  s.setInterceptDraft(INTERCEPT, { ...draftFromIntercept(entry.intercept), method: "PUT" });
  await s.resume(INTERCEPT, "apply");
  assert.deepEqual(port.inputs[0].input, { interceptId: INTERCEPT, action: "continue", request: { method: "PUT" } });
});

test("resume rejection keeps the breakpoint waiting", async () => {
  const s = await connected();
  port.onEvent(pausedEvent());
  port.next("resume", { error: { code: "INVALID_INPUT", message: "body not allowed" } });
  await s.resume(INTERCEPT, "proceed");
  const entry = s.getState().intercepts.entries[0];
  assert.equal(entry.status, "waiting");
  assert.deepEqual(entry.error, { kind: "host", message: "body not allowed" });
  assert.equal(s.getState().connection.kind, "connected");
});

test("call disconnect error retries", async () => {
  const s = await connected();
  port.next("setRule", { error: disconnect });
  await s.toggleRule(FIRST, false);
  let status = s.getState().connection;
  assert.ok(status.kind === "retrying");
  assert.equal(status.reason, "disconnected");
  assert.deepEqual(clock.delays, [1000]);

  await clock.tick(1000);
  assert.equal(s.getState().connection.kind, "connected");
  port.onEvent(pausedEvent());
  port.next("resume", { error: disconnect });
  await s.resume(INTERCEPT, "proceed");
  status = s.getState().connection;
  assert.ok(status.kind === "retrying");
  assert.deepEqual(clock.delays, [1000]);
  assert.equal(s.getState().intercepts.entries[0].status, "unknown");
});

test("list failure keeps connected with loadError", async () => {
  const s = await connected();
  port.next("listRules", { error: { code: "PROVIDER_FAILED", message: "x" } });
  await s.refreshRules();
  assert.equal(s.getState().connection.kind, "connected");
  assert.deepEqual(s.getState().rules.rules?.length, 2);
  assert.equal((s.getState().rules.loadError as { message: string }).message, "x");
});

test("list failure on the first read keeps connected", async () => {
  port = new FakePort();
  port.next("listRules", { error: { code: "PROVIDER_FAILED", message: "x" } });
  clock = new FakeClock();
  session = createSession(port, clock);
  session.start();
  await settle();
  assert.equal(session.getState().connection.kind, "connected");
  assert.equal(session.getState().rules.rules, null);
  assert.ok(session.getState().rules.loadError);
});

test("retryNow resets backoff", async () => {
  port = new FakePort();
  port.context_ = { hasTarget: false, unavailable: [] };
  clock = new FakeClock();
  session = createSession(port, clock);
  session.start();
  await settle();
  await clock.tick(1000);
  assert.deepEqual(clock.delays, [2000]);
  session.retryNow();
  await settle();
  assert.equal(port.count("context"), 3);
  assert.deepEqual(clock.delays, [1000]);

  port.context_ = { hasTarget: true, unavailable: [] };
  await clock.tick(1000);
  assert.equal(session.getState().connection.kind, "connected");
  port.onError(disconnect);
  await settle();
  assert.deepEqual(clock.delays, [1000]);
});

test("context failure retries as disconnected", async () => {
  port = new FakePort();
  port.next("context", { error: new Error("host gone") });
  clock = new FakeClock();
  session = createSession(port, clock);
  session.start();
  await settle();
  const status = session.getState().connection;
  assert.ok(status.kind === "retrying");
  assert.equal(status.reason, "disconnected");
  assert.equal(status.message, "host gone");
});

test("save with becameUnknown conflict sends nothing", async () => {
  const s = await connected();
  s.openRule(FIRST);
  const raws = rawRules();
  raws[0].action = { type: "rewrite" };
  port.list = { rules: raws };
  await s.refreshRules();
  assert.deepEqual(s.getState().rules.editor?.conflict, { kind: "becameUnknown" });
  await s.saveDraft();
  assert.equal(port.count("setRule"), 0);
  s.resolveConflict("saveAsNew");
  const editor = s.getState().rules.editor;
  assert.ok(editor && editor.draft.id !== FIRST && editor.isNew);
});

test("save with an unresolved changed or removed conflict sends nothing", async () => {
  const s = await connected();
  s.openRule(FIRST);
  s.updateDraft({ ...s.getState().rules.editor!.draft, name: "내 편집" });
  const raws = rawRules();
  raws[0].name = "바뀜";
  port.list = { rules: raws };
  await s.refreshRules();
  assert.equal(s.getState().rules.editor?.conflict?.kind, "changed");
  await s.saveDraft();
  port.list = { rules: rawRules().slice(1) };
  await s.refreshRules();
  assert.equal(s.getState().rules.editor?.conflict?.kind, "removed");
  await s.saveDraft();
  assert.equal(port.count("setRule"), 0);
  s.resolveConflict("readd");
  await s.saveDraft();
  assert.equal(port.count("setRule"), 1);
  assert.equal((port.inputs[0].input as Raw).rule.id, FIRST);
});

test("draft survives reconnect", async () => {
  const s = await connected();
  s.openRule(FIRST);
  const draft = { ...s.getState().rules.editor!.draft, name: "편집 중" };
  s.updateDraft(draft);
  port.onError(disconnect);
  await settle();
  assert.deepEqual(s.getState().rules.editor?.draft, draft);
  await clock.tick(1000);
  assert.equal(s.getState().connection.kind, "connected");
  assert.deepEqual(s.getState().rules.editor?.draft, draft);
  assert.equal(s.getState().rules.editor?.conflict, null);
});

test("intercept draft survives reconnect", async () => {
  const s = await connected();
  port.onEvent(pausedEvent());
  const draft = { ...draftFromIntercept(s.getState().intercepts.entries[0].intercept), url: "https://x.example.com/" };
  s.setInterceptDraft(INTERCEPT, draft);
  port.onError(disconnect);
  await clock.tick(1000);
  port.onEvent(pausedEvent());
  assert.deepEqual(s.getState().intercepts.entries[0].draft, draft);
  assert.equal(s.getState().intercepts.entries[0].status, "waiting");
});

test("subscribers hear every change and dispose stops retries", async () => {
  const s = await connected();
  let heard = 0;
  const stop = s.subscribe(() => {
    heard += 1;
  });
  s.openRule(FIRST);
  assert.equal(heard, 1);
  stop();
  s.closeEditor();
  assert.equal(heard, 1);
  port.onError(disconnect);
  await settle();
  s.dispose();
  assert.equal(clock.timers.length, 0);
});

test("a toggle stays pending until the list is read again", async () => {
  const s = await connected();
  const list = deferred<unknown>();
  port.next("listRules", { pending: list.promise });
  const first = s.toggleRule(FIRST, false);
  await settle();
  assert.equal(await s.toggleRule(FIRST, false), "busy");
  await s.moveRule(FIRST, 1);
  list.resolve({ rules: rawRules() });
  await first;
  assert.equal(port.count("setRule"), 1);
});

test("a resume rejected after the connection dropped stays unknown", async () => {
  const s = await connected();
  port.onEvent(pausedEvent());
  const pending = deferred<unknown>();
  port.next("resume", { pending: pending.promise });
  const sent = s.resume(INTERCEPT, "proceed");
  port.onError(disconnect);
  pending.reject(disconnect);
  await sent;
  assert.equal(s.getState().intercepts.entries[0].status, "unknown");
});

test("a late disconnect error from before a reconnect keeps the new connection", async () => {
  const s = await connected();
  const pending = deferred<unknown>();
  port.next("setRule", { pending: pending.promise });
  const sent = s.toggleRule(FIRST, false);
  port.onError(disconnect);
  await clock.tick(1000);
  assert.equal(s.getState().connection.kind, "connected");
  pending.reject(disconnect);
  await sent;
  await settle();
  assert.equal(s.getState().connection.kind, "connected");
});

test("toggling the rule open in a clean editor updates the editor without a conflict", async () => {
  const s = await connected();
  s.openRule(FIRST);
  const toggled = rawRules();
  toggled[0].enabled = false;
  port.list = { rules: toggled };
  await s.toggleRule(FIRST, false);
  const editor = s.getState().rules.editor;
  assert.equal(editor?.conflict, null);
  assert.equal(editor?.draft.enabled, false);
  assert.equal(editor?.base?.enabled, false);
  assert.equal(editor?.dirty, false);
  assert.equal(port.count("setRule"), 1);
});
