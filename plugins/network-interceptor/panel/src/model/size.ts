/**
 * Upper bound of a `rules.set` or `intercepts.resume` input, in UTF-8 bytes of its JSON (contract section 3).
 * Android Necto closes the session on host-to-app frames over 65536 bytes; this leaves 8192 for the frame.
 */
export const MAX_INPUT_BYTES = 57344;

const encoder = new TextEncoder();

/** Bytes of `input` serialized as the contract measures it. */
export function inputByteLength(input: unknown): number {
  return encoder.encode(JSON.stringify(input)).length;
}

export function fitsInputLimit(input: unknown): boolean {
  return inputByteLength(input) <= MAX_INPUT_BYTES;
}
