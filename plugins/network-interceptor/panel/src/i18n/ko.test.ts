import assert from "node:assert/strict";
import test from "node:test";
import { readSource, sourceFiles } from "../model/test-support.ts";
import { KO } from "./ko.ts";

const NEWER_FORMAT = "This rule uses a newer format than this panel. Update the panel to edit it.";
const ACTIVE_RULES =
  "{count} rules active. Rules keep applying while the app is connected, even if you disable this panel. Turn rules off or delete them to stop.";

test("required notices have Korean text", () => {
  assert.equal(KO[NEWER_FORMAT], "이 패널보다 새로운 형식의 규칙입니다. 패널을 업데이트하세요.");
  assert.ok(KO[ACTIVE_RULES]?.includes("{count}"));
});

test("every t() literal in the UI has a Korean entry", () => {
  const files = sourceFiles().filter((file) => file.startsWith("ui/") || file === "i18n/index.ts");
  assert.ok(files.some((file) => file.startsWith("ui/")));
  const missing: string[] = [];
  let seen = 0;
  for (const file of files) {
    for (const match of readSource(file).matchAll(/\bt\("([^"]+)"/g)) {
      seen += 1;
      if (!(match[1] in KO)) missing.push(`${file}: ${match[1]}`);
    }
  }
  assert.ok(seen > 0);
  assert.deepEqual(missing, []);
});

test("Korean entries keep the placeholders of their source", () => {
  for (const [source, ko] of Object.entries(KO)) {
    const names = (text: string) => [...text.matchAll(/\{(\w+)\}/g)].map((match) => match[1]).sort();
    assert.deepEqual(names(ko), names(source), source);
  }
});
