# network-interceptor 계약 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `com.citytexi.network-interceptor`의 계약 문서와 `manifest.json`을 만들고, 둘이 Necto 검증 규칙과 서로에 맞는지 자동 테스트로 고정한다.

**Architecture:** manifest의 스키마는 공유 조각(`schemas.mjs`)에서 생성한다(Necto 검증기는 `$ref`를 지원하지 않아 손으로 복제하면 어긋난다). Necto 검증기(Swift/Kotlin)를 JS로 옮긴 검증기로 계약 문서 속 예시 JSON을 manifest 스키마에 대고 검증해, 문서·manifest·Necto 동작이 한 테스트로 묶이게 한다. 의존성 없이 Node 내장 `node:test`만 쓴다.

**Tech Stack:** Node.js 20+ (`node:test`, ESM `.mjs`), JSON, Markdown(한국어)

**Spec:** `docs/superpowers/specs/2026-12-08-network-interceptor-contract-design.md` — 모든 값과 규칙의 근거. 실행자는 이 계획과 함께 읽는다.

## Global Constraints

- 플러그인 `id`: `com.citytexi.network-interceptor`. 바인딩 이름 접두어: `necto.device.network-interceptor.`. 모든 `binding.version`: `1`.
- operation과 `timeoutMs`: `rules.list` 3000, `rules.set` 3000, `rules.remove` 3000, `intercepts.observe` 0(stream), `intercepts.resume` 3000.
- manifest 스키마에 쓸 수 있는 키워드: `type`(문자열 하나), `properties`, `required`, `additionalProperties`(boolean), `items`, `enum`, `minimum`, `maximum`, `minLength`, `maxLength`, `minItems`, `maxItems`, `description`. 그 밖의 키워드(`oneOf`, `const`, `pattern`, `$ref`, 타입 배열)는 금지.
- 입력 스키마의 모든 object는 `additionalProperties: false`. 출력 스키마의 object는 어디에도 `additionalProperties: false`를 두지 않는다.
- 출력 스키마에는 나중에 값이 늘 수 있는 집합에 `enum`을 걸지 않는다: 이벤트 `type`, `ended.reason`, `lastError.reason`, `bodyUnavailable`, `resume` 출력 `reason`, 출력 쪽 `action.type`, `Operation.op`. Necto 개발용 폴더 패널이 앱보다 오래된 manifest일 때 `INVALID_OUTPUT`이 나지 않게 하기 위해서다.
- 값 없음은 `null`이 아니라 필드 생략.
- 바디 상한 512 KiB(524288바이트), 중단점 타임아웃 기본 30000ms, 시작 대기 기본 3000ms.
- manifest `version`: `"0.1.0"`, `icon.systemName`: `"arrow.left.arrow.right.circle"`, `assets`: `["index.html", "assets"]`(패널 파일은 #4에서 만든다), `allowedOrigins`: `["self"]`, `author`: `"citytexi"`.
- 문서와 커밋 메시지는 한국어, Conventional Commits.

## Review Focus

1. Necto가 무시하는 키워드를 manifest에 쓰면 검증되는 것처럼 보이지만 통과한다 → lint가 금지 키워드를 경로와 함께 실패시켜야 한다 (Task 2).
2. 중첩 object 하나만 입력에서 열려 있거나 출력에서 닫혀 있어도 오타 거부·확장성이 깨진다 → lint가 루트가 아니라 모든 중첩 object를 검사해야 한다 (Task 2).
3. 커밋된 `manifest.json`을 손으로 고쳐 생성 결과와 어긋난다 → 생성 결과와 바이트 단위로 같아야 한다 (Task 3).
4. 계약 문서 예시가 manifest와 어긋난다(필드 이름 오타, 바뀐 필수 필드) → 문서의 모든 태그된 예시가 검증을 통과·실패해야 한다 (Task 4).
5. 문자열 길이를 UTF-16 단위로 재면 Necto(코드 포인트)와 한글·이모지에서 결과가 달라진다 → 검증기가 코드 포인트로 센다 (Task 1).

---

## File Structure

| 파일 | 책임 |
|---|---|
| `package.json` | `npm test` = `node --test`. 의존성 없음 |
| `tools/necto-contract/schema.mjs` | Necto `NectoJSONSchema` JS 이식(검증) |
| `tools/necto-contract/schema.test.mjs` | 이식 검증기 테스트 |
| `tools/necto-contract/manifest-lint.mjs` | Necto manifest 규칙 + 이 저장소 규칙 검사 |
| `tools/necto-contract/manifest-lint.test.mjs` | lint 테스트 |
| `tools/necto-contract/doc-examples.mjs` | Markdown에서 태그된 JSON 예시 추출 |
| `plugins/network-interceptor/contract/schemas.mjs` | 공유 스키마 조각과 operation 정의 |
| `plugins/network-interceptor/contract/build-manifest.mjs` | `schemas.mjs` → `panel/manifest.json` 생성(CLI) |
| `plugins/network-interceptor/panel/manifest.json` | 생성 결과(커밋) |
| `plugins/network-interceptor/contract.md` | 계약 문서 |
| `plugins/network-interceptor/contract/contract.test.mjs` | manifest lint, 생성 일치, 문서 예시 검증 |

---

### Task 1: Necto 스키마 검증기 이식

**Files:**
- Create: `package.json`
- Create: `tools/necto-contract/schema.mjs`
- Test: `tools/necto-contract/schema.test.mjs`

**Interfaces:**
- Produces: `validate(value: unknown, schema: object) -> { path: string, reason: string } | null` (첫 실패만, 통과면 `null`). `path`는 Swift와 같은 형식: 루트 `""`, 속성 `a.b`, 배열 `a[0]`.

참고 원본: `https://github.com/toss/necto/blob/main/SDK/iOS/Sources/NectoModel/NectoJSONSchema.swift` (`gh api repos/toss/necto/contents/SDK/iOS/Sources/NectoModel/NectoJSONSchema.swift -H "Accept: application/vnd.github.raw"`). 검사 순서·동작을 그대로 옮긴다: `type` → `enum`(깊은 같음) → 값 종류별(number: min/max, string: 길이, array: 개수→`items`, object: `required`→`additionalProperties`→`properties`). 모르는 `type` 값과 문자열이 아닌 `type`은 통과. `integer`는 정수인 number.

- [ ] **Step 1: `package.json` 작성** — `{"name":"citytexi-necto-plugin","private":true,"type":"module","scripts":{"test":"node --test"}}`

- [ ] **Step 2: 실패하는 테스트 작성** (`schema.test.mjs`, `node:test` + `node:assert/strict`)

```js
test("required 누락은 경로와 함께 실패", () => {
  assert.deepEqual(validate({}, { type: "object", required: ["id"] }), { path: "id", reason: "is required" });
});
test("닫힌 object의 선언 안 된 키", () => {
  assert.equal(validate({ a: { x: 1 } }, { properties: { a: { properties: {}, additionalProperties: false } } }).path, "a.x");
});
test("배열 원소 경로", () => {
  assert.equal(validate([1, "x"], { items: { type: "number" } }).path, "[1]");
});
test("문자열 길이는 코드 포인트로 센다", () => {
  assert.equal(validate("😀", { maxLength: 1 }), null);
  assert.equal(validate("한글", { maxLength: 2 }), null);
});
test("integer는 소수를 거부", () => {
  assert.equal(validate(1.5, { type: "integer" }).reason, "must be of type integer");
  assert.equal(validate(2, { type: "integer" }), null);
});
test("지원하지 않는 키워드는 무시", () => {
  assert.equal(validate("x", { oneOf: [{ type: "number" }], pattern: "^y$" }), null);
});
test("타입 배열은 검증하지 않는다", () => {
  assert.equal(validate(1, { type: ["string", "null"] }), null);
});
test("enum은 깊은 같음", () => {
  assert.equal(validate({ a: 1 }, { enum: [{ a: 1 }] }), null);
  assert.equal(validate("c", { enum: ["a", "b"] }).reason, "is not one of the allowed values");
});
test("null은 type null만 통과", () => {
  assert.equal(validate(null, { type: "object" }).reason, "must be of type object");
});
```

- [ ] **Step 3: 실패 확인** — Run: `node --test tools/necto-contract/schema.test.mjs` / Expected: FAIL (`Cannot find module`)

- [ ] **Step 4: `validate` 구현** (`schema.mjs`). 실패 문구는 Swift 원본 문자열 그대로(`is required`, `is not declared in the schema`, `must be of type <t>`, `is not one of the allowed values`, `must be greater than or equal to <n>` 등). 코드 포인트 길이는 `[...text].length`.

- [ ] **Step 5: 통과 확인** — Run: `npm test` / Expected: PASS 9

- [ ] **Step 6: 커밋** — `git add package.json tools/necto-contract/schema.mjs tools/necto-contract/schema.test.mjs && git commit -m "test: Necto 스키마 검증기 JS 이식 (#3)"`

---

### Task 2: manifest lint

**Files:**
- Create: `tools/necto-contract/manifest-lint.mjs`
- Test: `tools/necto-contract/manifest-lint.test.mjs`

**Interfaces:**
- Produces: `lintManifest(manifest: object) -> string[]` (문제 목록, 없으면 `[]`. 각 문자열은 operation id와 스키마 경로를 포함, 예: `rules.set inputSchema.properties.rule: additionalProperties must be false`).

검사 규칙:
- Necto manifest: `schemaVersion === 1`; `id`, `name`, `description`, `version`, `author` 문자열; `id`가 `/^[A-Za-z0-9._-]+$/`; `icon.systemName` 문자열; `assets`, `allowedOrigins`, `operations` 배열.
- operation: `id`, `title`, `description`, `kind`, `binding`, `inputSchema`, `outputSchema`, `timeoutMs` 모두 존재; `kind` ∈ `once`/`stream`; `binding.name`이 `necto.device.` 또는 `necto.desktop.`로 시작; `binding.version` 양의 정수; `timeoutMs` 0 이상 정수; operation `id` 중복 없음; `binding.name`+`version` 중복 없음.
- 이 저장소 규칙(Global Constraints): 허용 키워드 외 키 금지(단 `properties` 아래의 키는 속성 이름이라 제외); `type`은 문자열; 입력 쪽 모든 object 스키마(`type: "object"`)에 `additionalProperties: false`; 출력 쪽 어떤 스키마에도 `additionalProperties: false` 없음.

- [ ] **Step 1: 실패하는 테스트 작성.** 테스트 안에 통과하는 최소 manifest 픽스처(`validManifest()`: operation 하나, 입력 `{type:"object",properties:{},additionalProperties:false}`, 출력 `{type:"object"}`)를 두고, 한 곳씩 깨뜨린다.

```js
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
```

(픽스처 operation id는 `x.y`, binding은 `necto.device.x.y` v1.)

- [ ] **Step 2: 실패 확인** — Run: `node --test tools/necto-contract/manifest-lint.test.mjs` / Expected: FAIL
- [ ] **Step 3: `lintManifest` 구현.** 스키마 순회는 `properties`의 각 값, `items`만 따라간다(지원 키워드 중 하위 스키마를 갖는 것은 이 둘뿐).
- [ ] **Step 4: 통과 확인** — Run: `npm test` / Expected: PASS
- [ ] **Step 5: 커밋** — `git commit -m "test: manifest lint 추가 (#3)"` (두 파일 add)

---

### Task 3: 스키마 조각, manifest 생성, manifest.json

**Files:**
- Create: `plugins/network-interceptor/contract/schemas.mjs`
- Create: `plugins/network-interceptor/contract/build-manifest.mjs`
- Create: `plugins/network-interceptor/panel/manifest.json` (생성)
- Test: `plugins/network-interceptor/contract/contract.test.mjs`

**Interfaces:**
- Consumes: `validate` (Task 1), `lintManifest` (Task 2)
- Produces: `schemas.mjs`의 `export function buildManifest(): object`. `build-manifest.mjs`는 `buildManifest()` 결과를 `JSON.stringify(m, null, 2) + "\n"`으로 `panel/manifest.json`에 쓴다(`node plugins/network-interceptor/contract/build-manifest.mjs`). `--check` 인자면 쓰지 않고, 다르면 종료 코드 1.

스키마 조각은 `mode`(`"in"` | `"out"`)를 받는 함수로 만든다. `in`이면 object마다 `additionalProperties: false`, `out`이면 그 키를 두지 않는다. 필드는 spec "공통 형식", "규칙", "중단점", "`rules.*` 입출력" 절 그대로:

| 조각 | 필드 (✅ 필수) | 제약 |
|---|---|---|
| `headers(mode)` | 배열, 원소 `{name✅, value✅}` | `name` minLength 1 |
| `body(mode)` | `encoding✅`, `data✅`, `byteCount`(out ✅), `isTruncated`(out ✅) | `encoding` enum `utf8`/`base64`(입출력 모두, 닫힌 집합); `byteCount` integer ≥ 0 |
| `request(mode)` | out: `method✅ url✅ headers✅ body bodyUnavailable` | `bodyUnavailable` string(enum 없음) |
| `response(mode)` | out: `status✅ headers✅ body bodyUnavailable` | `status` integer 100–599 |
| `requestEdit()` / `responseEdit()` (resume 입력) | 모든 필드 선택: request `method url headers body`, response `status headers body` | 닫힘 |
| `mockResponse()` (rule 입력) | `status✅ headers body` | 닫힘 |
| `rule("in")` | `id✅ name enabled✅ match✅ action✅ remaining` | `id` 1–128자, `name` ≤ 200자, `remaining` integer ≥ 1 |
| `match` | `method`, `url✅ {type✅, value✅}` | `method` 1–32자; in: `url.type` enum `glob`/`exact`; `value` minLength 1 |
| `action("in")` | `type✅ target response operations` | in: `type` enum `mock`/`modify`/`breakpoint`, `target` enum `request`/`response`, `operations` minItems 1 |
| `operation("in")` | `op✅ value name body patch` | in: `op` enum `setStatus`/`setHeader`/`removeHeader`/`replaceBody`/`patchJson`; `value`는 `type` 없음(setStatus 정수, setHeader 문자열); `patch` 원소 `{op✅ path✅ from value}`, `op` enum RFC 6902 6종 |
| `rule("out")` | in 필드 + `hitCount✅`(integer ≥ 0), `lastHitAtMilliseconds`, `lastError {reason✅ message✅ atMilliseconds✅}` | 출력 enum 규칙은 Global Constraints |
| `interceptEvent()` (out) | `type✅`, `intercept {id✅ ruleId✅ target✅ pausedAtMilliseconds✅ deadlineAtMilliseconds✅ request✅ response}`, `interceptId`, `reason` | |

operation 입출력:

| op | input | output |
|---|---|---|
| `rules.list` | `{}` | `{ rules✅: [rule("out")] }` |
| `rules.set` | `{ rule✅: rule("in"), index: integer ≥ 0 }` | `{ rule✅: rule("out") }` |
| `rules.remove` | `{ id✅ }` | `{ removed✅: boolean }` |
| `intercepts.observe` | `{}` | `interceptEvent()` |
| `intercepts.resume` | `{ interceptId✅, action✅: enum continue/abort, request: requestEdit(), response: responseEdit() }` | `{ resumed✅: boolean, reason: string }` |

각 operation의 `title`·`description`은 영어 한 줄(Necto CLI help에 쓰인다). `description`에 선행 조건을 적는다. 예: resume은 "Resume a paused call. Pass an intercept id from an intercepts.observe paused event as interceptId."

- [ ] **Step 1: 실패하는 테스트 작성** (`contract.test.mjs`)

```js
test("manifest lint 통과", () => assert.deepEqual(lintManifest(buildManifest()), []));
test("커밋된 manifest.json이 생성 결과와 같다", () => {
  assert.equal(readFileSync(manifestPath, "utf8"), JSON.stringify(buildManifest(), null, 2) + "\n");
});
test("id, 바인딩, 종류, timeoutMs", () => {
  const m = buildManifest();
  assert.equal(m.id, "com.citytexi.network-interceptor");
  assert.deepEqual(m.operations.map(o => [o.id, o.binding.name, o.binding.version, o.kind, o.timeoutMs]), [
    ["rules.list", "necto.device.network-interceptor.rules.list", 1, "once", 3000],
    ["rules.set", "necto.device.network-interceptor.rules.set", 1, "once", 3000],
    ["rules.remove", "necto.device.network-interceptor.rules.remove", 1, "once", 3000],
    ["intercepts.observe", "necto.device.network-interceptor.intercepts.observe", 1, "stream", 0],
    ["intercepts.resume", "necto.device.network-interceptor.intercepts.resume", 1, "once", 3000],
  ]);
});
test("출력은 미래 값을 받는다", () => {
  const out = op("intercepts.observe").outputSchema;
  assert.equal(validate({ type: "someFutureEvent" }, out), null);
  assert.equal(validate({ rules: [{ ...validRuleOut, action: { type: "fail" } }] }, op("rules.list").outputSchema), null);
});
test("입력은 미지원 action과 오타를 거부", () => {
  const set = op("rules.set").inputSchema;
  assert.equal(validate({ rule: { ...validRuleIn, action: { type: "fail" } } }, set).path, "rule.action.type");
  assert.equal(validate({ rule: { ...validRuleIn, enabeld: true } }, set).path, "rule.enabeld");
});
```

(`validRuleIn`: `{id:"r1",enabled:true,match:{url:{type:"glob",value:"*"}},action:{type:"breakpoint",target:"response"}}`, `validRuleOut`: 같은 값 + `hitCount: 0`, `op(id)`는 `buildManifest()`에서 찾는 헬퍼.)

- [ ] **Step 2: 실패 확인** — Run: `node --test plugins/network-interceptor/contract/contract.test.mjs` / Expected: FAIL
- [ ] **Step 3: `schemas.mjs`와 `build-manifest.mjs` 구현**, 그다음 `node plugins/network-interceptor/contract/build-manifest.mjs`로 `manifest.json` 생성
- [ ] **Step 4: 통과 확인** — Run: `npm test` / Expected: PASS
- [ ] **Step 5: 커밋** — `git add plugins/network-interceptor && git commit -m "feat: network-interceptor manifest 추가 (#3)"`

---

### Task 4: 계약 문서와 예시 검증

**Files:**
- Create: `tools/necto-contract/doc-examples.mjs`
- Create: `plugins/network-interceptor/contract.md`
- Modify: `plugins/network-interceptor/contract/contract.test.mjs`

**Interfaces:**
- Consumes: `validate`, `buildManifest`
- Produces: `extractExamples(markdown: string) -> Array<{ operation: string, side: "input" | "output", expect: "valid" | "invalid", json: unknown, line: number }>`. 대상은 info string이 `json <operation> <input|output> [invalid]`인 코드 블록뿐이다. 예: ` ```json rules.set input `, ` ```json rules.set input invalid `. 다른 `json` 블록은 무시. JSON 파싱 실패는 줄 번호를 담아 throw.

`contract.md` 구성(한국어, spec의 결정을 계약 문체로 옮긴다. spec의 "접근 방식" 비교표와 결정 경위는 옮기지 않는다):
1. 개요와 버전 정책(더하기만 함, 언제 `binding.version`을 올리는지: plugin-manifest.md "When a bridge version moves")
2. 불변 규칙: Necto 연결 중에만 적용, 시작 대기(3000ms, 기준점, 연결 판정, 창 이후), 중단점은 구독자 필요, 연결 끊김 시 원래 값 진행, 패널 비활성화 동작
3. operation 표
4. 공통 형식: Headers, Body(상한 524288바이트, 인코딩 선택, 압축 해제 바이트), Request, Response, `bodyUnavailable`
5. 규칙: 필드 표, glob 문법, action, Operation 표, 원자성과 `lastError.reason` 값
6. 호출 단위와 한 호출 한 번 적용, 적용 순서(5단계), 적중·`remaining`
7. 중단점: 이벤트, resume 입력·출력, 타임아웃 30000ms, abort 플랫폼 대응표(OkHttp `IOException`, URLSession `URLError.cancelled`, Ktor `IOException` 계열)
8. 코어와 어댑터: 책임 분리, 플랫폼별 코어, 어댑터↔코어 인터페이스, 등록 실패 로그, 저장 형식(`formatVersion`, 모르는 필드 보존)
9. 스키마 검증의 한계: Necto가 검사하지 않는 것(변형별 필수 필드, `setStatus`는 response만 등)과 그것을 코어가 거부한다는 점

어댑터↔코어 인터페이스는 언어 중립 의사 시그니처로 적는다(형식은 4절과 같다):

```
beginCall(callId, request: Request) -> RequestDecision      // 시작 대기·요청 중단점 동안 suspend 가능
  RequestDecision = proceed(request) | respond(response) | fail(abortReason)
receiveResponse(callId, response: Response) -> ResponseDecision   // 응답 중단점 동안 suspend 가능
  ResponseDecision = deliver(response) | fail(abortReason)
endCall(callId, outcome: completed | failed | cancelled)    // 모든 종료 경로에서 정확히 한 번
```

한 호출 한 번 적용: 다른 어댑터를 감쌀 수 있는 것은 Ktor 어댑터뿐이다(OkHttp 엔진, Darwin 엔진). 계약은 "바깥쪽 Ktor 어댑터가 적용하고 안쪽 OkHttp·URLSession 어댑터는 통과, 표식은 서버로 나가지 않음"까지만 정하고, 표식 방법은 #7에서 정해 이 문서에 더한다고 적는다.

예시 블록: operation마다 `input`·`output` 유효 예시를 최소 하나씩 둔다(observe는 `paused`와 `ended` 둘 다). `invalid` 예시는 스키마가 잡는 것만 둔다: `rules.set input invalid`(오타 필드), `intercepts.resume input invalid`(`action: "skip"`).

- [ ] **Step 1: 실패하는 테스트 추가** (`contract.test.mjs`)

```js
test("문서 예시가 manifest 스키마와 맞는다", () => {
  for (const ex of extractExamples(readFileSync(contractPath, "utf8"))) {
    const o = op(ex.operation); assert.ok(o, `line ${ex.line}: unknown operation ${ex.operation}`);
    const failure = validate(ex.json, ex.side === "input" ? o.inputSchema : o.outputSchema);
    if (ex.expect === "valid") assert.equal(failure, null, `line ${ex.line}: ${failure?.path} ${failure?.reason}`);
    else assert.notEqual(failure, null, `line ${ex.line}: invalid example passed`);
  }
});
test("모든 operation의 입력·출력 유효 예시가 문서에 있다", () => {
  const exs = extractExamples(readFileSync(contractPath, "utf8")).filter(e => e.expect === "valid");
  for (const o of buildManifest().operations) for (const side of ["input", "output"])
    assert.ok(exs.some(e => e.operation === o.id && e.side === side), `${o.id} ${side}`);
});
test("observe 예시에 paused와 ended가 있다", () => {
  const types = extractExamples(readFileSync(contractPath, "utf8"))
    .filter(e => e.operation === "intercepts.observe" && e.side === "output").map(e => e.json.type);
  assert.ok(types.includes("paused") && types.includes("ended"));
});
test("extractExamples는 태그 없는 json 블록을 무시하고 깨진 JSON은 줄 번호로 실패", () => {
  assert.deepEqual(extractExamples("```json\n{}\n```"), []);
  assert.throws(() => extractExamples("a\n```json rules.list input\n{\n```"), /line 2/);
});
```

- [ ] **Step 2: 실패 확인** — Run: `npm test` / Expected: FAIL (`contract.md` 없음, `extractExamples` 없음)
- [ ] **Step 3: `extractExamples` 구현, `contract.md` 작성**
- [ ] **Step 4: 통과 확인** — Run: `npm test` / Expected: 전부 PASS
- [ ] **Step 5: spec 대조** — spec의 각 절(공통 형식, 규칙, 호출 단위, 바디, 적중, 적용 순서, 적용 조건과 수명, 중단점, 코어와 어댑터)에 대응하는 `contract.md` 절이 있는지 확인하고 빠진 것을 채운다
- [ ] **Step 6: 커밋** — `git add tools/necto-contract/doc-examples.mjs plugins/network-interceptor && git commit -m "docs: network-interceptor 계약 문서 추가 (#3)"`
