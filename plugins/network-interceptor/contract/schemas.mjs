// network-interceptor 계약의 스키마 조각과 manifest 생성.
// Necto 스키마 부분집합만 쓴다($ref, oneOf, const, pattern, 타입 배열 금지).
// mode "in": 입력 스키마. object마다 additionalProperties: false로 닫는다.
// mode "out": 출력 스키마. 열어 두고, 나중에 값이 늘 수 있는 집합에는 enum을 걸지 않는다.

const PLUGIN_ID = "com.citytexi.network-interceptor";
const BINDING_PREFIX = "necto.device.network-interceptor.";

function obj(mode, properties, required = []) {
  const node = { type: "object", properties };
  if (required.length > 0) node.required = required;
  if (mode === "in") node.additionalProperties = false;
  return node;
}

const str = (extra = {}) => ({ type: "string", ...extra });
const int = (extra = {}) => ({ type: "integer", ...extra });
const bool = () => ({ type: "boolean" });
const arr = (items, extra = {}) => ({ type: "array", items, ...extra });
// 입력은 아는 값만 받고, 출력은 나중에 값이 늘 수 있어 enum을 걸지 않는다.
const target = (mode) => (mode === "in" ? str({ enum: ["request", "response"] }) : str());
// 패널이 보내는 입력 전체의 상한(UTF-8 JSON 바이트). Necto Android SDK가 호스트→앱 프레임을 64 KiB까지만 읽는다.
// 스키마는 바디 data의 문자 수만 막는다. 진짜 상한은 패널과 코어의 바이트 검사다.
export const INPUT_BYTE_LIMIT = 57344;
// 입력: 클라이언트가 만들 수 있는 세 자리 코드. 출력: 서버가 비표준 코드(예: 999)를 보낼 수 있어 범위를 두지 않는다.
const status = (mode) => (mode === "in" ? int({ minimum: 100, maximum: 999 }) : int());

// 공통 형식

export function headers(mode) {
  return arr(obj(mode, { name: str({ minLength: 1 }), value: str() }, ["name", "value"]));
}

// measured: 앱이 보낸 이벤트의 바디라 byteCount, isTruncated가 늘 있다.
// 규칙에 저장된 바디(replaceBody, mock)는 패널이 보낸 값이라 출력에서도 measured가 아니다.
export function body(mode, { measured = mode === "out" } = {}) {
  return obj(mode, {
    encoding: mode === "in" ? str({ enum: ["utf8", "base64"] }) : str(),
    data: mode === "in" ? str({ maxLength: INPUT_BYTE_LIMIT }) : str(),
    byteCount: int({ minimum: 0 }),
    isTruncated: bool(),
  }, measured ? ["encoding", "data", "byteCount", "isTruncated"] : ["encoding", "data"]);
}

export function request(mode) {
  return obj(mode, {
    method: str(),
    url: str(),
    headers: headers(mode),
    body: body(mode),
    bodyUnavailable: str(),
  }, ["method", "url", "headers"]);
}

export function response(mode) {
  return obj(mode, {
    status: status(mode),
    headers: headers(mode),
    body: body(mode),
    bodyUnavailable: str(),
  }, ["status", "headers"]);
}

// intercepts.resume 입력. 생략한 필드는 원래 값을 유지한다.
export function requestEdit() {
  return obj("in", { method: str(), url: str(), headers: headers("in"), body: body("in") });
}

export function responseEdit() {
  return obj("in", { status: status("in"), headers: headers("in"), body: body("in") });
}

// mock action의 응답. 출력(rules.list)에서는 저장된 규칙을 그대로 돌려준다.
export function mockResponse(mode = "in") {
  return obj(mode, {
    status: status(mode),
    headers: headers(mode),
    body: body(mode, { measured: false }),
  }, ["status"]);
}

// 규칙

export function match(mode) {
  const urlType = mode === "in" ? str({ enum: ["glob", "exact"] }) : str();
  return obj(mode, {
    method: str({ minLength: 1, maxLength: 32 }),
    url: obj(mode, { type: urlType, value: str({ minLength: 1 }) }, ["type", "value"]),
  }, ["url"]);
}

const JSON_PATCH_OPS = ["add", "remove", "replace", "move", "copy", "test"];

export function operation(mode) {
  const op = mode === "in"
    ? str({ enum: ["setStatus", "setHeader", "removeHeader", "replaceBody", "patchJson"] })
    : str();
  return obj(mode, {
    op,
    value: { description: "setStatus: integer status code. setHeader: header value string." },
    name: str({ minLength: 1 }),
    body: body(mode, { measured: false }),
    patch: arr(obj(mode, {
      op: str({ enum: JSON_PATCH_OPS }),
      path: str(),
      from: str(),
      value: { description: "RFC 6902 value for add, replace, and test." },
    }, ["op", "path"])),
  }, ["op"]);
}

export function action(mode) {
  const type = mode === "in" ? str({ enum: ["mock", "modify", "breakpoint"] }) : str();
  const operations = arr(operation(mode), mode === "in" ? { minItems: 1 } : {});
  return obj(mode, {
    type,
    target: target(mode),
    response: mockResponse(mode),
    operations,
  }, ["type"]);
}

export function rule(mode) {
  const properties = {
    id: str({ minLength: 1, maxLength: 128 }),
    name: str({ maxLength: 200 }),
    enabled: bool(),
    match: match(mode),
    action: action(mode),
    // 출력에서는 0이 될 수 있다: 0이 되면 enabled가 false로 바뀌고 규칙은 남는다.
    remaining: int({ minimum: mode === "in" ? 1 : 0 }),
  };
  const required = ["id", "enabled", "match", "action"];
  if (mode === "out") {
    properties.hitCount = int({ minimum: 0 });
    properties.lastHitAtMilliseconds = int();
    properties.lastError = obj("out", {
      reason: str(),
      message: str(),
      atMilliseconds: int(),
    }, ["reason", "message", "atMilliseconds"]);
    required.push("hitCount");
  }
  return obj(mode, properties, required);
}

// 중단점

export function interceptEvent() {
  return obj("out", {
    type: str(),
    intercept: obj("out", {
      id: str(),
      ruleId: str(),
      target: target("out"),
      pausedAtMilliseconds: int(),
      deadlineAtMilliseconds: int(),
      // 앱이 보낼 때 기기 시계로 잰 남은 시간. 패널은 기기와 Mac 시계 차이와 관계없이 이 값으로 센다.
      remainingMilliseconds: int({ minimum: 0 }),
      request: request("out"),
      response: response("out"),
    }, ["id", "ruleId", "target", "pausedAtMilliseconds", "deadlineAtMilliseconds", "remainingMilliseconds", "request"]),
    interceptId: str(),
    reason: str(),
  }, ["type"]);
}

// manifest

function operationEntry(id, title, description, kind, inputSchema, outputSchema) {
  return {
    id,
    title,
    description,
    kind,
    binding: { name: BINDING_PREFIX + id, version: 1 },
    inputSchema,
    outputSchema,
    timeoutMs: kind === "stream" ? 0 : 3000,
  };
}

export function buildManifest() {
  return {
    schemaVersion: 1,
    id: PLUGIN_ID,
    name: "Network Interceptor",
    description: "Mock, modify, and pause the app's HTTP calls with rules and breakpoints.",
    version: "0.1.0",
    author: "citytexi",
    icon: { systemName: "arrow.left.arrow.right.circle" },
    assets: ["index.html", "assets"],
    allowedOrigins: ["self"],
    operations: [
      operationEntry(
        "rules.list",
        "List rules",
        "List all saved rules in apply order, with hit counts and the last apply error.",
        "once",
        obj("in", {}),
        obj("out", { rules: arr(rule("out")) }, ["rules"]),
      ),
      operationEntry(
        "rules.set",
        "Set rule",
        "Add a rule, or replace the rule with the same id. Pass index to move or insert it at that position.",
        "once",
        obj("in", { rule: rule("in"), index: int({ minimum: 0 }) }, ["rule"]),
        obj("out", { rule: rule("out") }, ["rule"]),
      ),
      operationEntry(
        "rules.remove",
        "Remove rule",
        "Remove a rule. Pass a rule id from rules.list as id; an unknown id returns removed false.",
        "once",
        obj("in", { id: str() }, ["id"]),
        obj("out", { removed: bool() }, ["removed"]),
      ),
      operationEntry(
        "intercepts.observe",
        "Observe intercepts",
        "Stream paused and ended breakpoint events. Calls pause only while a subscriber exists; pending pauses are sent first.",
        "stream",
        obj("in", {}),
        interceptEvent(),
      ),
      operationEntry(
        "intercepts.resume",
        "Resume intercept",
        "Resume a paused call. Pass an intercept id from an intercepts.observe paused event as interceptId.",
        "once",
        obj("in", {
          interceptId: str(),
          action: str({ enum: ["continue", "abort"] }),
          request: requestEdit(),
          response: responseEdit(),
        }, ["interceptId", "action"]),
        obj("out", { resumed: bool(), reason: str() }, ["resumed"]),
      ),
    ],
  };
}
