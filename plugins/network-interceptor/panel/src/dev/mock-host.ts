// Dev-only stand-in for the Necto host, so `yarn dev` runs the panel through the real `@necto/bridge`.
// It answers on the same channel Necto uses and checks every input, output and event against the manifest.
const MOCK_MARKER = "network-interceptor-mock-host";

import manifest from "../../manifest.json";
import { validate } from "../../../../../tools/necto-contract/schema.mjs";
import { OPERATIONS } from "../model/operations.ts";
import type { InterceptEvent, RequestValue, ResponseValue, ResumeInput, RulesSetInput } from "../model/types.ts";
import { mountControls, type MockControls } from "./controls.tsx";
import { MockRejection, SAMPLE_RULES, createMockStore } from "./mock-store.ts";

type HostError = { code: string; message: string; operationID?: string };
type Reply = { ok: true; value: unknown } | { ok: false; error: HostError };
type Message = { type: string; operationID?: string; input?: unknown; subscriptionID?: string };

interface ManifestOperation {
  id: string;
  kind: string;
  inputSchema: unknown;
  outputSchema: unknown;
}

const operations = manifest.operations as ManifestOperation[];
const ok = (value: unknown): Reply => ({ ok: true, value });
const fail = (code: string, message: string, operationID?: string): Reply => ({
  ok: false,
  error: operationID ? { code, message, operationID } : { code, message },
});
const describe = (failure: unknown): string => JSON.stringify(failure);

const sampleRequest: RequestValue = {
  method: "POST",
  url: "https://api.example.com/orders",
  headers: [
    { name: "Content-Type", value: "application/json" },
    { name: "Authorization", value: "Bearer abc" },
  ],
  body: { encoding: "utf8", data: '{"itemId":42,"count":1}', byteCount: 23, isTruncated: false },
};
const sampleResponse: ResponseValue = {
  status: 200,
  headers: [{ name: "Content-Type", value: "application/json" }],
  body: { encoding: "utf8", data: '{"orderId":"A-1001","status":"accepted"}', byteCount: 39, isTruncated: false },
};

export function installMockHost(): void {
  const store = createMockStore(SAMPLE_RULES, () => Date.now());
  const subscriptions = new Map<string, string>();
  let nextSubscription = 1;
  let connected = true;
  let rejectNext = false;

  function deliver(raw: unknown): void {
    const observe = operations.find((operation) => operation.id === OPERATIONS.interceptsObserve);
    const failure = validate(raw, observe?.outputSchema);
    for (const id of subscriptions.keys()) {
      if (failure) {
        subscriptions.delete(id);
        window.__nectoBridgeStreamError?.(id, {
          code: "INVALID_OUTPUT",
          message: `event does not match the manifest: ${describe(failure)}`,
        });
      } else {
        window.__nectoBridgeDeliver?.(id, raw as never);
      }
    }
  }

  const deliverLater = (event: InterceptEvent | undefined): void => {
    if (event) setTimeout(() => deliver(event), 0);
  };

  function run(id: string, input: unknown): unknown {
    switch (id) {
      case OPERATIONS.rulesList:
        return store.list();
      case OPERATIONS.rulesSet:
        return store.set(input as RulesSetInput);
      case OPERATIONS.rulesRemove:
        return store.remove(input as { id: string });
      case OPERATIONS.interceptsResume: {
        const { output, ended } = store.resume(input as ResumeInput);
        deliverLater(ended);
        return output;
      }
      default:
        throw new Error(`mock host has no handler for ${id}`);
    }
  }

  function call(message: Message): Reply {
    const operation = operations.find((candidate) => candidate.id === message.operationID);
    if (!operation) return fail("OPERATION_NOT_FOUND", `no operation ${message.operationID}`, message.operationID);
    const expected = message.type === "subscribe" ? "stream" : "once";
    if (operation.kind !== expected) return fail("INVALID_INPUT", `${operation.id} is a ${operation.kind} operation`);
    if (!connected) return fail("TARGET_DISCONNECTED", "The app disconnected (mock)", operation.id);
    const input = message.input ?? {};
    const inputFailure = validate(input, operation.inputSchema);
    if (inputFailure) return fail("INVALID_INPUT", `input does not match the manifest: ${describe(inputFailure)}`, operation.id);
    if (rejectNext) {
      rejectNext = false;
      return fail("PROVIDER_FAILED", "Rejected by the dev controls (mock)", operation.id);
    }
    if (message.type === "subscribe") {
      const id = `mock-subscription-${nextSubscription++}`;
      subscriptions.set(id, operation.id);
      setTimeout(() => {
        for (const intercept of store.pending()) deliver({ type: "paused", intercept });
      }, 0);
      return ok(id);
    }
    try {
      const output = run(operation.id, input);
      const outputFailure = validate(output, operation.outputSchema);
      if (outputFailure) return fail("INVALID_OUTPUT", `output does not match the manifest: ${describe(outputFailure)}`);
      return ok(output);
    } catch (error) {
      if (error instanceof MockRejection) return fail(error.code, error.message, operation.id);
      throw error;
    }
  }

  function answer(message: Message): Reply {
    switch (message.type) {
      case "context":
        return ok({
          protocolVersion: 1,
          pluginID: manifest.id,
          pluginVersion: manifest.version,
          sourceIdentity: MOCK_MARKER,
          operations: operations.map(({ id, kind }) => ({ id, kind, available: true })),
          ...(connected
            ? {
                target: {
                  targetHandle: "mock-target",
                  deviceID: "mock-target",
                  appBundleID: "com.example.mock",
                  appName: "Mock app",
                },
              }
            : {}),
          host: { nectoVersion: "mock", installationID: "mock" },
        });
      case "ready":
        return ok(null);
      case "invoke":
      case "subscribe":
        return call(message);
      case "unsubscribe":
        subscriptions.delete(message.subscriptionID ?? "");
        return ok(null);
      default:
        return fail("INVALID_INPUT", `unknown message type ${message.type}`);
    }
  }

  const pause = (target: string, request: RequestValue, response?: ResponseValue, timeoutMs?: number): string => {
    const intercept = store.pause(target, request, response, timeoutMs);
    if (connected) deliver({ type: "paused", intercept });
    return intercept.id;
  };

  const controls: MockControls = {
    requestBreakpoint: () => void pause("request", sampleRequest),
    responseBreakpoint: () => void pause("response", sampleRequest, sampleResponse),
    truncatedBody: () =>
      void pause("response", sampleRequest, {
        ...sampleResponse,
        body: { encoding: "utf8", data: '{"items":[{"id":1},{"id":2},', byteCount: 1048576, isTruncated: true },
      }),
    streamingBody: () =>
      void pause("response", { ...sampleRequest, method: "GET", body: undefined }, {
        status: 200,
        headers: [{ name: "Content-Type", value: "text/event-stream" }],
        bodyUnavailable: "streamingBody",
      }),
    unknownTarget: () => void pause("both", sampleRequest, sampleResponse),
    unknownEvent: () => deliver({ type: "resumedElsewhere", interceptId: "mock-intercept-0" }),
    shortTimeout: () => {
      const id = pause("request", sampleRequest, undefined, 3000);
      setTimeout(() => {
        const ended = store.expire(id);
        if (ended && connected) deliver(ended);
      }, 3000);
    },
    disconnect: () => {
      if (!connected) return;
      connected = false;
      store.endAll("disconnected");
      for (const id of subscriptions.keys()) {
        window.__nectoBridgeStreamError?.(id, { code: "TARGET_DISCONNECTED", message: "The app disconnected (mock)" });
      }
      subscriptions.clear();
    },
    reconnect: () => {
      connected = true;
    },
    rejectNextCall: () => {
      rejectNext = true;
    },
  };

  window.webkit = {
    ...window.webkit,
    messageHandlers: {
      ...window.webkit?.messageHandlers,
      necto: { postMessage: async (message: unknown) => answer(message as Message) as never },
    },
  };
  mountControls(controls);
}
