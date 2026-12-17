// Test-only helpers: read the generated manifest and the contract document, and check values against the
// manifest schemas with the repository's own checker. Uses only `node:*` and repository files, so the root
// `npm test` can run panel tests without installing panel dependencies.
import { readdirSync, readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { validate } from "../../../../../tools/necto-contract/schema.mjs";
import { extractExamples } from "../../../../../tools/necto-contract/doc-examples.mjs";

const read = (relative: string): string => readFileSync(fileURLToPath(new URL(relative, import.meta.url)), "utf8");

export interface ManifestOperation {
  id: string;
  kind: string;
  inputSchema: unknown;
  outputSchema: unknown;
}

export function manifestOperations(): ManifestOperation[] {
  return JSON.parse(read("../../manifest.json")).operations;
}

function operation(id: string): ManifestOperation {
  const found = manifestOperations().find((candidate) => candidate.id === id);
  if (!found) throw new Error(`manifest has no operation ${id}`);
  return found;
}

/** Returns the first schema failure for `value` as `{ path, reason }`, or `null` when it passes. */
export function schemaFailure(id: string, side: "input" | "output", value: unknown): unknown {
  const op = operation(id);
  return validate(value, side === "input" ? op.inputSchema : op.outputSchema);
}

/** The contract document's valid example blocks for one operation and side. */
export function contractExamples(id: string, side: "input" | "output"): unknown[] {
  const examples: Array<{ operation: string; side: string; expect: string; json: unknown }> = extractExamples(
    read("../../../contract.md"),
  );
  return examples
    .filter((example) => example.operation === id && example.side === side && example.expect === "valid")
    .map((example) => example.json);
}

/** Source files under `src/`, as paths relative to `src/`. */
export function sourceFiles(): string[] {
  const root = fileURLToPath(new URL("../", import.meta.url));
  const files: string[] = [];
  const walk = (directory: string, prefix: string): void => {
    for (const entry of readdirSync(directory, { withFileTypes: true })) {
      const path = `${directory}/${entry.name}`;
      const relative = prefix === "" ? entry.name : `${prefix}/${entry.name}`;
      if (entry.isDirectory()) walk(path, relative);
      else files.push(relative);
    }
  };
  walk(root.replace(/\/$/, ""), "");
  return files.sort();
}

export function readSource(relative: string): string {
  return read(`../${relative}`);
}

/** Every rule in the contract's examples: the two listed rules (`rules.list` output) and the three sent ones. */
export function contractRules(): Array<Record<string, any>> {
  const listed = (contractExamples("rules.list", "output")[0] as { rules: Array<Record<string, any>> }).rules;
  const sent = contractExamples("rules.set", "input").map((input) => (input as { rule: Record<string, any> }).rule);
  return JSON.parse(JSON.stringify([...listed, ...sent]));
}
