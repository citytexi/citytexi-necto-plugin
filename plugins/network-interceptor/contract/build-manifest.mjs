// schemas.mjs의 buildManifest()로 panel/manifest.json을 만든다.
// 사용: node plugins/network-interceptor/contract/build-manifest.mjs [--check]
// --check: 쓰지 않고 비교만 한다. 다르면 종료 코드 1.

import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { buildManifest } from "./schemas.mjs";

const manifestPath = fileURLToPath(new URL("../panel/manifest.json", import.meta.url));
const generated = JSON.stringify(buildManifest(), null, 2) + "\n";

if (process.argv.includes("--check")) {
  let current = null;
  try {
    current = readFileSync(manifestPath, "utf8");
  } catch {
    // 파일이 없으면 다르다고 본다.
  }
  if (current !== generated) {
    console.error(`${manifestPath} is out of date. Run: node plugins/network-interceptor/contract/build-manifest.mjs`);
    process.exit(1);
  }
} else {
  mkdirSync(dirname(manifestPath), { recursive: true });
  writeFileSync(manifestPath, generated);
}
