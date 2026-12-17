// The dev mock's app-side state: stored rules and paused calls, following contract sections 3, 5 and 7.
// Pure: no DOM, no bridge. Mock-only; the production bundle never imports it.
import type { JsonObject } from "../model/json.ts";
import { fitsInputLimit } from "../model/size.ts";
import type {
  Intercept,
  InterceptEvent,
  RequestValue,
  ResponseValue,
  ResumeInput,
  ResumeOutput,
  RulesSetInput,
} from "../model/types.ts";
import { isValidGlob } from "../model/validate.ts";

/** A core rejection, as the host would report it. */
export class MockRejection extends Error {
  readonly code = "INVALID_INPUT";
}

const DEFAULT_TIMEOUT_MS = 30000;
const clone = <T>(value: T): T => JSON.parse(JSON.stringify(value));

export interface MockStore {
  list(): { rules: JsonObject[] };
  set(input: RulesSetInput): { rule: JsonObject };
  remove(input: { id: string }): { removed: boolean };
  pause(target: string, request: RequestValue, response?: ResponseValue, timeoutMs?: number): Intercept;
  pending(): Intercept[];
  resume(input: ResumeInput): { output: ResumeOutput; ended?: InterceptEvent };
  expire(id: string): InterceptEvent | null;
  endAll(reason: string): InterceptEvent[];
}

export function createMockStore(initial: JsonObject[], now: () => number): MockStore {
  let rules: JsonObject[] = clone(initial);
  const paused = new Map<string, Intercept>();
  const ended = new Set<string>();
  let nextIntercept = 1;

  const withRemaining = (intercept: Intercept): Intercept => ({
    ...clone(intercept),
    remainingMilliseconds: Math.max(0, intercept.deadlineAtMilliseconds - now()),
  });

  const end = (id: string, reason: string): InterceptEvent => {
    paused.delete(id);
    ended.add(id);
    return { type: "ended", interceptId: id, reason };
  };

  return {
    list: () => ({ rules: clone(rules) }),

    set(input) {
      if (!fitsInputLimit(input)) throw new MockRejection("input is larger than 57344 bytes");
      const { rule, index } = input;
      if (rule.remaining === 0) throw new MockRejection("remaining must be at least 1");
      if (rule.match.url.type === "glob" && !isValidGlob(rule.match.url.value)) {
        throw new MockRejection("glob must not end with an unescaped backslash");
      }
      const at = rules.findIndex((value) => value.id === rule.id);
      const previous = at >= 0 ? rules[at] : null;
      const stored: JsonObject = { ...clone(rule) as unknown as JsonObject, hitCount: previous?.hitCount ?? 0 };
      if (previous && previous.lastHitAtMilliseconds !== undefined) {
        stored.lastHitAtMilliseconds = previous.lastHitAtMilliseconds;
      }
      const rest = rules.filter((value) => value.id !== rule.id);
      if (index !== undefined) rest.splice(Math.min(index, rest.length), 0, stored);
      else if (at >= 0) rest.splice(at, 0, stored);
      else rest.push(stored);
      rules = rest;
      return { rule: clone(stored) };
    },

    remove({ id }) {
      const before = rules.length;
      rules = rules.filter((value) => value.id !== id);
      return { removed: rules.length < before };
    },

    pause(target, request, response, timeoutMs = DEFAULT_TIMEOUT_MS) {
      const at = now();
      const intercept: Intercept = {
        id: `mock-intercept-${nextIntercept++}`,
        ruleId: (rules[0]?.id as string | undefined) ?? "mock-rule",
        target,
        pausedAtMilliseconds: at,
        deadlineAtMilliseconds: at + timeoutMs,
        remainingMilliseconds: timeoutMs,
        request: clone(request),
      };
      if (response) intercept.response = clone(response);
      paused.set(intercept.id, intercept);
      return clone(intercept);
    },

    pending: () => [...paused.values()].map(withRemaining),

    resume(input) {
      if (paused.has(input.interceptId)) {
        return {
          output: { resumed: true },
          ended: end(input.interceptId, input.action === "abort" ? "aborted" : "resumed"),
        };
      }
      return { output: { resumed: false, reason: ended.has(input.interceptId) ? "alreadyEnded" : "notFound" } };
    },

    expire: (id) => (paused.has(id) ? end(id, "timeout") : null),

    endAll: (reason) => [...paused.keys()].map((id) => end(id, reason)),
  };
}

const LONG_URL =
  "https://api.example.com/v2/organizations/acme-industries/projects/network-interceptor-panel/environments/staging/releases/*/artifacts?include=checksums,signatures&format=json";

/** First data for `yarn dev` (spec "mock host > 처음 데이터"). */
export const SAMPLE_RULES: JsonObject[] = [
  {
    id: "sample-profile-mock",
    name: "Profile mock",
    enabled: true,
    match: { method: "GET", url: { type: "glob", value: "https://api.example.com/users/*/profile" } },
    action: {
      type: "mock",
      response: {
        status: 200,
        headers: [{ name: "Content-Type", value: "application/json" }],
        body: { encoding: "utf8", data: '{"grade":"VIP"}' },
      },
    },
    hitCount: 3,
    lastHitAtMilliseconds: 1765180800000,
  },
  {
    id: "sample-long-url",
    enabled: true,
    match: { url: { type: "glob", value: LONG_URL } },
    action: {
      type: "modify",
      target: "response",
      operations: [{ op: "patchJson", patch: [{ op: "replace", path: "/items/0/title", value: "Changed title" }] }],
    },
    hitCount: 12,
    lastHitAtMilliseconds: 1765180900000,
    lastError: { reason: "bodyNotJson", message: "response body is not JSON", atMilliseconds: 1765180850000 },
  },
  {
    id: "sample-exhausted",
    name: "One-shot breakpoint",
    enabled: false,
    match: { method: "POST", url: { type: "exact", value: "https://api.example.com/orders" } },
    action: { type: "breakpoint", target: "request" },
    remaining: 0,
    hitCount: 1,
    lastHitAtMilliseconds: 1765180950000,
    lastError: { reason: "futureReason", message: "a reason this panel does not know", atMilliseconds: 1765180940000 },
  },
  {
    id: "sample-unknown-action",
    name: "Rule from a newer app",
    enabled: true,
    match: { url: { type: "glob", value: "https://api.example.com/slow/*" } },
    action: { type: "delay", milliseconds: 2000 },
    hitCount: 0,
  },
];
