import assert from "node:assert/strict";
import test from "node:test";
import { OPERATION_KINDS, OPERATIONS } from "./operations.ts";
import { manifestOperations, readSource, sourceFiles } from "./test-support.ts";

test("every panel operation exists in manifest with same kind", () => {
  const manifest = manifestOperations();
  assert.equal(manifest.length, 5);
  for (const id of Object.values(OPERATIONS)) {
    const declared = manifest.find((operation) => operation.id === id);
    assert.ok(declared, `${id} is not in manifest.json`);
    assert.equal(declared.kind, OPERATION_KINDS[id]);
  }
});

test("only bridge/client.ts calls necto.device", { todo: "Task 9" }, () => {
  const callers = sourceFiles()
    .filter((file) => !file.startsWith("dev/") && !file.endsWith(".test.ts") && !file.endsWith("test-support.ts"))
    .filter((file) => readSource(file).includes("necto.device"));
  assert.deepEqual(callers, ["bridge/client.ts"]);
});

test("client.ts uses no operation id string literal", { todo: "Task 9" }, () => {
  const source = readSource("bridge/client.ts");
  for (const literal of ['"rules.', '"intercepts.', "'rules.", "'intercepts."]) {
    assert.ok(!source.includes(literal), `client.ts contains ${literal}`);
  }
  for (const key of Object.keys(OPERATIONS)) {
    assert.ok(source.includes(`OPERATIONS.${key}`), `client.ts does not use OPERATIONS.${key}`);
  }
});
