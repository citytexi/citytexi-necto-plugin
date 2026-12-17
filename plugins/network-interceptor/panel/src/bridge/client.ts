// The panel's `HostPort` over `@necto/bridge`: the only file that calls `necto.device`. It names operations
// only through `OPERATIONS`, makes no decisions, and lets every error through as the bridge threw it.
import { necto, type NectoJSONObject } from "@necto/bridge";
import type { HostContext, HostPort, Subscription } from "../model/session.ts";
import { OPERATIONS } from "../model/operations.ts";

const PANEL_OPERATIONS: readonly string[] = Object.values(OPERATIONS);

/** Contract inputs are plain JSON objects; the bridge types them as its own JSON type. */
const json = (value: object): NectoJSONObject => value as NectoJSONObject;

export function createBridgePort(): HostPort {
  return {
    isAvailable: () => necto.isAvailable(),
    async context(): Promise<HostContext> {
      const context = await necto.context();
      return {
        hasTarget: context.target !== undefined,
        unavailable: context.operations
          .filter((operation) => PANEL_OPERATIONS.includes(operation.id) && !operation.available)
          .map((operation) => ({ id: operation.id, reason: operation.unavailableReason ?? null })),
      };
    },
    listRules: () => necto.device.send(OPERATIONS.rulesList, {}),
    setRule: (input) => necto.device.send(OPERATIONS.rulesSet, json(input)),
    removeRule: (input) => necto.device.send(OPERATIONS.rulesRemove, json(input)),
    resume: (input) => necto.device.send(OPERATIONS.interceptsResume, json(input)),
    async observe(onEvent, onError): Promise<Subscription> {
      const subscription = await necto.device.subscribe(OPERATIONS.interceptsObserve, {}, onEvent, onError);
      return { unsubscribe: () => subscription.unsubscribe() };
    },
    ready: () => necto.ready(),
  };
}
