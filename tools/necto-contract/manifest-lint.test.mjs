import { test } from "node:test";
import assert from "node:assert/strict";
import { lintManifest } from "./manifest-lint.mjs";

function validManifest() {
  return {
    schemaVersion: 1,
    id: "com.example.p",
    name: "P",
    description: "d",
    version: "0.1.0",
    author: "a",
    icon: { systemName: "star" },
    assets: ["index.html"],
    allowedOrigins: ["self"],
    operations: [
      {
        id: "x.y",
        title: "t",
        description: "d",
        kind: "once",
        binding: { name: "necto.device.x.y", version: 1 },
        inputSchema: { type: "object", properties: {}, additionalProperties: false },
        outputSchema: { type: "object" },
        timeoutMs: 3000,
      },
    ],
  };
}

test("최소 manifest는 통과", () => assert.deepEqual(lintManifest(validManifest()), []));
test("금지 키워드는 경로와 함께", () => { const m = validManifest(); m.operations[0].outputSchema.oneOf = [];
  assert.match(lintManifest(m).join("\n"), /x\.y outputSchema: unsupported keyword oneOf/); });
test("속성 이름은 키워드로 보지 않는다", () => { const m = validManifest();
  m.operations[0].inputSchema.properties = { pattern: { type: "string" } }; assert.deepEqual(lintManifest(m), []); });
test("중첩 입력 object가 열려 있으면 실패", () => { const m = validManifest();
  m.operations[0].inputSchema.properties = { a: { type: "object", properties: {} } };
  assert.match(lintManifest(m).join("\n"), /inputSchema\.properties\.a: additionalProperties must be false/); });
test("배열 items 안 출력 object가 닫혀 있으면 실패", () => { const m = validManifest();
  m.operations[0].outputSchema.properties = { xs: { type: "array", items: { type: "object", additionalProperties: false } } };
  assert.match(lintManifest(m).join("\n"), /outputSchema\.properties\.xs\.items: additionalProperties must not be false/); });
test("타입 배열 금지", () => { const m = validManifest(); m.operations[0].outputSchema.type = ["object", "null"];
  assert.match(lintManifest(m).join("\n"), /type must be a string/); });
test("바인딩 중복 금지", () => { const m = validManifest(); m.operations.push({ ...m.operations[0], id: "x.z" });
  assert.match(lintManifest(m).join("\n"), /duplicate binding/); });
test("timeoutMs 누락", () => { const m = validManifest(); delete m.operations[0].timeoutMs;
  assert.match(lintManifest(m).join("\n"), /timeoutMs/); });
test("잘못된 id 형식", () => { const m = validManifest(); m.id = "a b"; assert.notDeepEqual(lintManifest(m), []); });
test("properties가 있으면 type object여야 한다", () => { const m = validManifest();
  m.operations[0].outputSchema.properties = { a: { properties: {} }, b: { type: "string", properties: {} } };
  const out = lintManifest(m).join("\n");
  assert.match(out, /x\.y outputSchema\.properties\.a: properties requires type object/);
  assert.match(out, /x\.y outputSchema\.properties\.b: properties requires type object/);
  const ok = validManifest(); ok.operations[0].outputSchema.properties = { c: { type: "object", properties: {} } };
  assert.deepEqual(lintManifest(ok), []); });
