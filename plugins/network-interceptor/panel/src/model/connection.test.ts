import assert from "node:assert/strict";
import test from "node:test";
import { RETRY_DELAYS_MS, isDisconnectError, retryDelay, toProblem } from "./connection.ts";

test("retry delays back off up to 30 seconds", () => {
  assert.deepEqual(RETRY_DELAYS_MS, [1000, 2000, 4000, 8000, 16000, 30000]);
  assert.equal(retryDelay(0), 1000);
  assert.equal(retryDelay(1), 2000);
  assert.equal(retryDelay(5), 30000);
  assert.equal(retryDelay(9), 30000);
  assert.equal(retryDelay(-1), 1000);
});

test("only TARGET_DISCONNECTED means the app went away", () => {
  assert.equal(isDisconnectError({ code: "TARGET_DISCONNECTED", message: "gone" }), true);
  assert.equal(isDisconnectError({ code: "INVALID_INPUT" }), false);
  assert.equal(isDisconnectError(new Error("TARGET_DISCONNECTED")), false);
  assert.equal(isDisconnectError(null), false);
  assert.equal(isDisconnectError("TARGET_DISCONNECTED"), false);
});

test("toProblem keeps the message as it is", () => {
  assert.deepEqual(toProblem(new Error("x")), { kind: "host", message: "x" });
  assert.deepEqual(toProblem({ code: "INVALID_INPUT", message: "remaining must be at least 1" }), {
    kind: "host",
    message: "remaining must be at least 1",
  });
  assert.deepEqual(toProblem("plain"), { kind: "host", message: "plain" });
});
