// Checks the build output that KMP `packageNectoPanel` and the app ship:
// - dist/manifest.json is byte-for-byte the generated manifest.json,
// - dist/index.html and dist/assets/ exist (the manifest's `assets`),
// - no file carries the dev mock host's marker (the mock must never ship).
import { existsSync, readdirSync, readFileSync, statSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

const MOCK_MARKER = "network-interceptor-mock-host";
const panel = fileURLToPath(new URL("..", import.meta.url));
const dist = join(panel, "dist");
const problems = [];

const manifest = join(panel, "manifest.json");
const distManifest = join(dist, "manifest.json");
if (!existsSync(distManifest)) {
  problems.push("dist/manifest.json is missing");
} else if (!readFileSync(distManifest).equals(readFileSync(manifest))) {
  problems.push("dist/manifest.json differs from manifest.json");
}
if (!existsSync(join(dist, "index.html"))) problems.push("dist/index.html is missing");
if (!existsSync(join(dist, "assets")) || !statSync(join(dist, "assets")).isDirectory()) {
  problems.push("dist/assets/ is missing");
}

function walk(directory) {
  for (const entry of readdirSync(directory, { withFileTypes: true })) {
    const path = join(directory, entry.name);
    if (entry.isDirectory()) walk(path);
    else if (readFileSync(path).includes(MOCK_MARKER)) problems.push(`${path} contains the dev mock host`);
  }
}
if (existsSync(dist)) walk(dist);

if (problems.length > 0) {
  for (const problem of problems) console.error(`check-dist: ${problem}`);
  process.exit(1);
}
console.log("check-dist: ok");
