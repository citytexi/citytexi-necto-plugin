// Port of Necto's NectoJSONSchema.swift (SDK/iOS/Sources/NectoModel).
// Supported keywords: type, properties, required, additionalProperties (boolean),
// items, enum, minimum, maximum, minLength, maxLength, minItems, maxItems.
// Unsupported keywords are ignored.

const isObject = (v) => v !== null && typeof v === "object" && !Array.isArray(v);
const isNumber = (v) => typeof v === "number" && Number.isFinite(v);

// Swift prints Double 1 as "1.0"; mimic so messages match Necto.
const swiftDouble = (n) => (Number.isInteger(n) ? n.toFixed(1) : String(n));

function deepEqual(a, b) {
  if (a === b) return true;
  if (Array.isArray(a)) {
    return Array.isArray(b) && a.length === b.length && a.every((x, i) => deepEqual(x, b[i]));
  }
  if (isObject(a)) {
    if (!isObject(b)) return false;
    const ka = Object.keys(a);
    return ka.length === Object.keys(b).length && ka.every((k) => Object.hasOwn(b, k) && deepEqual(a[k], b[k]));
  }
  return false;
}

const join = (path, key) => (path === "" ? key : `${path}.${key}`);
const fail = (path, reason) => ({ path, reason });

function typeMatches(value, type) {
  switch (type) {
    case "object": return isObject(value);
    case "array": return Array.isArray(value);
    case "string": return typeof value === "string";
    case "number": return isNumber(value);
    case "integer": return isNumber(value) && Number.isInteger(value);
    case "boolean": return typeof value === "boolean";
    case "null": return value === null;
    default: return true;
  }
}

function check(value, schema, path) {
  if (!isObject(schema)) return null;

  if (typeof schema.type === "string" && !typeMatches(value, schema.type)) {
    return fail(path, `must be of type ${schema.type}`);
  }

  if (Array.isArray(schema.enum) && !schema.enum.some((e) => deepEqual(e, value))) {
    return fail(path, "is not one of the allowed values");
  }

  if (isNumber(value)) {
    if (isNumber(schema.minimum) && value < schema.minimum) {
      return fail(path, `must be greater than or equal to ${swiftDouble(schema.minimum)}`);
    }
    if (isNumber(schema.maximum) && value > schema.maximum) {
      return fail(path, `must be less than or equal to ${swiftDouble(schema.maximum)}`);
    }
  } else if (typeof value === "string") {
    const length = [...value].length;
    if (isNumber(schema.minLength) && length < schema.minLength) {
      return fail(path, `must be at least ${Math.trunc(schema.minLength)} characters`);
    }
    if (isNumber(schema.maxLength) && length > schema.maxLength) {
      return fail(path, `must be at most ${Math.trunc(schema.maxLength)} characters`);
    }
  } else if (Array.isArray(value)) {
    if (isNumber(schema.minItems) && value.length < schema.minItems) {
      return fail(path, `must contain at least ${Math.trunc(schema.minItems)} items`);
    }
    if (isNumber(schema.maxItems) && value.length > schema.maxItems) {
      return fail(path, `must contain at most ${Math.trunc(schema.maxItems)} items`);
    }
    if (schema.items !== undefined) {
      for (let i = 0; i < value.length; i++) {
        const f = check(value[i], schema.items, `${path}[${i}]`);
        if (f) return f;
      }
    }
  } else if (isObject(value)) {
    if (Array.isArray(schema.required)) {
      for (const key of schema.required) {
        if (typeof key !== "string") continue;
        if (!Object.hasOwn(value, key)) return fail(join(path, key), "is required");
      }
    }

    const properties = isObject(schema.properties) ? schema.properties : {};
    if (schema.additionalProperties === false) {
      for (const key of Object.keys(value)) {
        if (!Object.hasOwn(properties, key)) return fail(join(path, key), "is not declared in the schema");
      }
    }

    for (const [key, propertySchema] of Object.entries(properties)) {
      if (!Object.hasOwn(value, key)) continue;
      const f = check(value[key], propertySchema, join(path, key));
      if (f) return f;
    }
  }

  return null;
}

/** Returns the first failure `{ path, reason }`, or `null` when valid. */
export function validate(value, schema) {
  return check(value, schema, "");
}
