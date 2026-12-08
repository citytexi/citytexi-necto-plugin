// 계약 문서(Markdown)에서 검증할 예시 블록을 뽑는다.
// 대상: info string이 `json <operation> <input|output> [invalid]`인 펜스 코드 블록.
// 다른 코드 블록은 무시한다. `line`은 여는 펜스의 줄 번호(1부터)다.

const FENCE = /^ {0,3}(`{3,}|~{3,})(.*)$/;

/**
 * @param {string} markdown
 * @returns {Array<{ operation: string, side: "input" | "output", expect: "valid" | "invalid", json: unknown, line: number }>}
 */
export function extractExamples(markdown) {
  const lines = markdown.split(/\r?\n/);
  const examples = [];
  let open = null; // { marker, info, line, body: string[] }

  for (let i = 0; i < lines.length; i++) {
    const text = lines[i];
    if (open === null) {
      const m = FENCE.exec(text);
      if (m) open = { marker: m[1], info: m[2].trim(), line: i + 1, body: [] };
      continue;
    }
    const close = FENCE.exec(text);
    if (close && close[1][0] === open.marker[0] && close[1].length >= open.marker.length && close[2].trim() === "") {
      const example = toExample(open);
      if (example) examples.push(example);
      open = null;
    } else {
      open.body.push(text);
    }
  }
  if (open !== null) {
    const example = toExample(open);
    if (example) throw new Error(`line ${open.line}: code block is not closed`);
  }
  return examples;
}

function toExample({ info, line, body }) {
  const words = info.split(/\s+/);
  if (words[0] !== "json" || words.length < 3 || words.length > 4) return null;
  const [, operation, side, flag] = words;
  if (side !== "input" && side !== "output") return null;
  if (flag !== undefined && flag !== "invalid") return null;
  let json;
  try {
    json = JSON.parse(body.join("\n"));
  } catch (error) {
    throw new Error(`line ${line}: invalid JSON in ${operation} ${side} example: ${error.message}`);
  }
  return { operation, side, expect: flag === "invalid" ? "invalid" : "valid", json, line };
}
