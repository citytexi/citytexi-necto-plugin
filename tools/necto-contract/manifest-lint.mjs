// Necto manifest 형식과 이 저장소의 스키마 규칙을 검사한다. 문제 목록을 돌려주고, 없으면 [].

const ALLOWED = new Set([
  "type", "properties", "required", "additionalProperties", "items", "enum",
  "minimum", "maximum", "minLength", "maxLength", "minItems", "maxItems", "description",
]);

const isStr = (v) => typeof v === "string";
const isObj = (v) => v !== null && typeof v === "object" && !Array.isArray(v);

function walk(node, side, label, problems) {
  if (!isObj(node)) {
    problems.push(`${label}: schema must be an object`);
    return;
  }
  for (const key of Object.keys(node)) {
    if (!ALLOWED.has(key)) problems.push(`${label}: unsupported keyword ${key}`);
  }
  if ("type" in node && !isStr(node.type)) problems.push(`${label}: type must be a string`);
  if (side === "input" && node.type === "object" && node.additionalProperties !== false) {
    problems.push(`${label}: additionalProperties must be false`);
  }
  if (side === "output" && node.additionalProperties === false) {
    problems.push(`${label}: additionalProperties must not be false`);
  }
  if ("additionalProperties" in node && typeof node.additionalProperties !== "boolean") {
    problems.push(`${label}: additionalProperties must be a boolean`);
  }
  if ("properties" in node) {
    if (node.type !== "object") problems.push(`${label}: properties requires type object`);
    if (!isObj(node.properties)) problems.push(`${label}: properties must be an object`);
    else for (const [name, sub] of Object.entries(node.properties)) {
      walk(sub, side, `${label}.properties.${name}`, problems);
    }
  }
  if ("items" in node) walk(node.items, side, `${label}.items`, problems);
}

export function lintManifest(manifest) {
  const problems = [];
  if (!isObj(manifest)) return ["manifest: must be an object"];
  if (manifest.schemaVersion !== 1) problems.push("manifest: schemaVersion must be 1");
  for (const k of ["id", "name", "description", "version", "author"]) {
    if (!isStr(manifest[k])) problems.push(`manifest: ${k} must be a string`);
  }
  if (isStr(manifest.id) && !/^[A-Za-z0-9._-]+$/.test(manifest.id)) {
    problems.push("manifest: id must match /^[A-Za-z0-9._-]+$/");
  }
  if (!isObj(manifest.icon) || !isStr(manifest.icon.systemName)) {
    problems.push("manifest: icon.systemName must be a string");
  }
  for (const k of ["assets", "allowedOrigins", "operations"]) {
    if (!Array.isArray(manifest[k])) problems.push(`manifest: ${k} must be an array`);
  }
  if (!Array.isArray(manifest.operations)) return problems;

  const ids = new Set();
  const bindings = new Set();
  manifest.operations.forEach((op, i) => {
    if (!isObj(op)) { problems.push(`operation[${i}]: must be an object`); return; }
    const oid = isStr(op.id) ? op.id : `operation[${i}]`;
    for (const k of ["id", "title", "description", "kind", "binding", "inputSchema", "outputSchema", "timeoutMs"]) {
      if (!(k in op)) problems.push(`${oid}: missing ${k}`);
    }
    if ("kind" in op && op.kind !== "once" && op.kind !== "stream") {
      problems.push(`${oid}: kind must be once or stream`);
    }
    if (isStr(op.id)) {
      if (ids.has(op.id)) problems.push(`${oid}: duplicate operation id`);
      ids.add(op.id);
    }
    if ("binding" in op) {
      const b = op.binding;
      const nameOk = isObj(b) && isStr(b.name) &&
        (b.name.startsWith("necto.device.") || b.name.startsWith("necto.desktop."));
      if (!nameOk) problems.push(`${oid}: binding.name must start with necto.device. or necto.desktop.`);
      const verOk = isObj(b) && Number.isInteger(b.version) && b.version > 0;
      if (!verOk) problems.push(`${oid}: binding.version must be a positive integer`);
      if (nameOk && verOk) {
        const key = `${b.name}@${b.version}`;
        if (bindings.has(key)) problems.push(`${oid}: duplicate binding ${key}`);
        bindings.add(key);
      }
    }
    if ("timeoutMs" in op && !(Number.isInteger(op.timeoutMs) && op.timeoutMs >= 0)) {
      problems.push(`${oid}: timeoutMs must be an integer >= 0`);
    }
    if ("inputSchema" in op) walk(op.inputSchema, "input", `${oid} inputSchema`, problems);
    if ("outputSchema" in op) walk(op.outputSchema, "output", `${oid} outputSchema`, problems);
  });
  return problems;
}
