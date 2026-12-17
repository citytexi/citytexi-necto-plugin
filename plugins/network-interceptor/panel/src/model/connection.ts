// Connection status and retry timing (spec "연결과 재연결"). Error codes are not relied on, except
// `TARGET_DISCONNECTED`, which alone says the app went away.
import { isObject } from "./json.ts";
import type { Problem } from "./validate.ts";

export const RETRY_DELAYS_MS = [1000, 2000, 4000, 8000, 16000, 30000];

/** Delay before retry number `attempt` (from 0); stays at the last delay after the table ends. */
export function retryDelay(attempt: number): number {
  const index = Math.min(Math.max(0, attempt), RETRY_DELAYS_MS.length - 1);
  return RETRY_DELAYS_MS[index];
}

export type RetryReason = "disconnected" | "noTarget" | "operationsUnavailable";

export type ConnectionStatus =
  | { kind: "unavailable" }
  | { kind: "connecting" }
  | { kind: "connected" }
  | { kind: "retrying"; reason: RetryReason; message: string | null; attempt: number; retryAt: number };

export const isDisconnectError = (error: unknown): boolean =>
  isObject(error) && error.code === "TARGET_DISCONNECTED";

/** A host error as the user sees it: its message, untranslated. */
export function toProblem(error: unknown): Extract<Problem, { kind: "host" }> {
  if (error instanceof Error) return { kind: "host", message: error.message };
  if (isObject(error) && typeof error.message === "string") return { kind: "host", message: error.message };
  return { kind: "host", message: String(error) };
}
