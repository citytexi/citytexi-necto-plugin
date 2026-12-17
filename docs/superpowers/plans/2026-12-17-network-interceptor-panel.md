# network-interceptor 패널 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 계약의 operation 다섯 개만 써서 규칙 관리와 중단점 UI를 갖춘 network-interceptor 패널과 `yarn dev`용 mock host를 만든다.

**Architecture:** 판단·검증·상태 전이는 DOM과 외부 패키지가 없는 순수 TS(`src/model/`)에 둔다. `session.ts`가 `HostPort`·`Clock`을 주입받아 브리지 호출을 조정하고, `bridge/client.ts`는 `@necto/bridge`를 감싼 얇은 `HostPort` 구현이다. Preact UI는 session 상태를 그리고 동작을 부르기만 한다.

**Tech Stack:** TypeScript 5.9.3, Preact 10.29.8, Vite 7.3.8(esbuild JSX), `@necto/bridge` 0.3.2 tarball, yarn 4.19.0, `node:test` + Node 타입 스트리핑.

**Spec:** `docs/superpowers/specs/2026-12-17-network-interceptor-panel-design.md`. 계약: `plugins/network-interceptor/contract.md`. 실행자는 셋 다 읽는다.

## Global Constraints

- 수정 범위: `plugins/network-interceptor/panel/` 안(이 plan 문서 제외). `panel/manifest.json`, 루트 `package.json`, 계약 파일은 고치지 않는다.
- 의존성 버전은 `^`·`~` 없이 정확히 고정. `packageManager: "yarn@4.19.0"`, `engines.node: ">=22.18.0"`. `@necto/bridge`: `https://github.com/toss/necto/releases/download/0.3.2/necto-bridge-0.3.2.tgz`. `yarn.lock`에 그 항목의 `checksum`이 있어야 한다.
- yarn 실행: 전역 설치 없이 `npx -y yarn@4.19.0 <args>`(아래 `YARN`). `.yarnrc.yml`에 `nodeLinker: node-modules`.
- `src/model/**`, `src/dev/mock-store.ts`는 외부 패키지·DOM·`@necto/bridge`를 import하지 않는다. 테스트는 `node:*`와 저장소 `tools/necto-contract/schema.mjs`, `panel/manifest.json`만 읽는다. 상대 import는 `.ts` 확장자, 타입은 `import type`. enum·namespace·매개변수 속성 금지(`erasableSyntaxOnly`).
- 모델 안에서 `Date.now()`·`performance.now()`를 부르지 않는다. 시각은 인자 또는 `Clock`.
- 입력 크기 상한 `MAX_INPUT_BYTES = 57344`, 바디 상한 `MAX_BODY_BYTES = 524288`, 측정은 `new TextEncoder().encode(JSON.stringify(input)).length`.
- 값이 없으면 필드를 생략한다(`null`·`undefined` 값을 가진 키를 입력에 남기지 않는다).
- 브리지 에러 코드에 의존하지 않는다. 예외: `TARGET_DISCONNECTED`만 연결 끊김 판단에 쓴다. 앱이 준 메시지·사유는 번역하지 않고 그대로 보여 준다.
- 커밋은 Conventional Commits, 메시지 끝에 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. push 안 함.
- 테스트 실행: 패널에서 `node --test 'src/**/*.test.ts'`(= `YARN test`), 저장소 루트에서 `npm test`.

## Review Focus

1. 같은 요청에 여러 번 누름(규칙 켜기 연타, resume 연타): 보내는 중에는 같은 동작이 다시 나가지 않는다 → Task 8 `session` 테스트 `toggle twice while pending sends once`.
2. 편집 중 다른 패널이 같은 규칙을 지움 → 저장하면 같은 id로 다시 추가되고 말없이 사라지지 않는다 → Task 6 `removed conflict then readd keeps id`.
3. 헤더 값에 한글·개행을 붙여 넣음 → 저장 막힘과 필드 오류 → Task 3 `header value rejects non-ascii and CRLF`.
4. 남은 시간이 0 아래로 내려감·이벤트 뒤 시계가 거꾸로 감 → 0으로 고정 → Task 5 `remaining never negative`.
5. mock 응답 바디를 base64로 골랐는데 잘못된 문자열 → 필드 오류, 보내지 않음 → Task 4 `invalid base64 body is a field error`.

---

## 파일 구조

```
panel/
  package.json  .yarnrc.yml  yarn.lock  .gitignore  tsconfig.json  vite.config.ts  index.html
  scripts/check-dist.mjs           dist 검사(manifest 일치, mock 표식 없음)
  src/
    main.tsx                       입구
    model/
      json.ts                      Json 타입, deepEqual, isObject
      operations.ts                operation id 상수
      types.ts                     계약 타입
      parse.ts                     출력·이벤트 파싱(관대)
      validate.ts  size.ts         9절 검사, 크기
      known.ts                     아는 규칙 판정
      rule-input.ts                켜기·끄기·순서 입력
      rule-draft.ts                draft ↔ 규칙
      rules-state.ts               규칙 목록·편집기·충돌
      intercepts-state.ts          중단점 목록
      resume.ts                    resume draft·입력
      connection.ts                연결 상태, 재시도 간격
      session.ts                   HostPort·Clock 조정
      contract.test.ts 외 *.test.ts
    bridge/client.ts               HostPort 구현(@necto/bridge)
    i18n/ko.ts  i18n/index.ts      번역 표, t()
    ui/*.tsx                       컴포넌트
    dev/mock-store.ts              mock 규칙·중단점 저장소(순수)
    dev/mock-host.ts               webkit 채널 흉내
    dev/controls.tsx               개발용 조작 막대
```

---

### Task 1: 패널 프로젝트 골격과 빌드

**Files:**
- Create: `panel/package.json`, `panel/.yarnrc.yml`, `panel/.gitignore`, `panel/tsconfig.json`, `panel/vite.config.ts`, `panel/index.html`, `panel/src/main.tsx`, `panel/scripts/check-dist.mjs`, `panel/yarn.lock`(생성)

**Interfaces:**
- Produces: 스크립트 `dev`(vite), `build`(`tsc --noEmit && vite build && node scripts/check-dist.mjs`), `typecheck`(`tsc --noEmit`), `test`(`node --test 'src/**/*.test.ts'`). 빌드 출력 `panel/dist/{index.html,manifest.json,assets/*}`. mock 표식 문자열 상수값 `network-interceptor-mock-host`.

- [ ] **Step 1: 설정 파일 작성**
  - `package.json`: `name: "network-interceptor-panel"`, `private: true`, `type: "module"`, `packageManager`, `engines`, dependencies `@necto/bridge`(tarball URL), `preact: "10.29.8"`; devDependencies `typescript: "5.9.3"`, `vite: "7.3.8"`.
  - `.gitignore`: `.yarn/*`, `!.yarn/releases`, `.pnp.*`, `dist/`, `node_modules/`.
  - `tsconfig.json`: `strict`, `target/lib ES2022 + DOM`, `module: ESNext`, `moduleResolution: Bundler`, `jsx: react-jsx`, `jsxImportSource: preact`, `noEmit`, `allowImportingTsExtensions`, `verbatimModuleSyntax`, `erasableSyntaxOnly`, `allowJs`, `checkJs: false`, `resolveJsonModule`, `types: ["vite/client"]`, `include: ["src"]`, `exclude: ["src/**/*.test.ts"]`. `@types/node`를 더하지 않으므로 테스트 파일은 tsc가 검사하지 않고 Node 실행이 대신한다.
  - `vite.config.ts`: `base: "./"`, `build.outDir: "dist"`, `emptyOutDir: true`, 고정 이름(`assets/[name].js`, `assets/[name].js`, `assets/[name].[ext]`), `esbuild: { jsx: "automatic", jsxImportSource: "preact" }`, `resolve.alias`로 `react`·`react-dom`을 쓰지 않음(불필요), `server.fs.allow: ["../../.."]`(저장소 루트의 `tools/`와 `../manifest.json` 읽기). `closeBundle` 훅 플러그인이 `../manifest.json`을 `dist/manifest.json`으로 `copyFileSync`.
  - `index.html`: `<meta name="color-scheme" content="light dark">`, `<div id="root">`, `<script type="module" src="./src/main.tsx">`.
  - `src/main.tsx`: 지금은 `import "@necto/bridge/theme.css"; import "@necto/bridge/components.css";`와 `render(<p>Network Interceptor</p>, root)`. `if (import.meta.env.DEV) await import("./dev/mock-host.ts")`는 Task 10에서 더한다.
  - `scripts/check-dist.mjs`: `dist/manifest.json`과 `../manifest.json` 바이트 비교, `dist/index.html`·`dist/assets/` 존재, `dist` 아래 모든 파일에 `network-interceptor-mock-host`가 없는지. 실패하면 이유 출력 후 `process.exit(1)`.
- [ ] **Step 2: 설치**  Run: `cd plugins/network-interceptor/panel && npx -y yarn@4.19.0 install` → 성공, `yarn.lock` 생성. `grep -A6 '@necto/bridge@' yarn.lock`에 `checksum:` 줄이 있다.
- [ ] **Step 3: 빌드**  Run: `YARN build` → exit 0. `cmp dist/manifest.json manifest.json` 무출력.
- [ ] **Step 4: 검사 스크립트가 실제로 잡는지**  `echo network-interceptor-mock-host >> dist/assets/index.js && node scripts/check-dist.mjs` → exit 1. 다시 `YARN build`.
- [ ] **Step 5: 커밋**  `git add plugins/network-interceptor/panel && git commit -m "chore: network-interceptor 패널 프로젝트 골격을 만든다 (#4)"` (dist·node_modules가 스테이징되지 않았는지 `git status`로 확인).

### Task 2: operation 상수, 계약 타입, 출력 파싱, 계약 고정 테스트

**Files:**
- Create: `src/model/json.ts`, `src/model/operations.ts`, `src/model/types.ts`, `src/model/parse.ts`
- Test: `src/model/contract.test.ts`, `src/model/parse.test.ts`

**Interfaces:**
- Produces:
  - `json.ts`: `type Json = null|boolean|number|string|Json[]|{[k:string]:Json}`, `type JsonObject = {[k:string]:Json}`, `isObject(v: unknown): v is JsonObject`, `deepEqual(a: unknown, b: unknown): boolean`(객체 키 순서 무시).
  - `operations.ts`: `const OPERATIONS = { rulesList: "rules.list", rulesSet: "rules.set", rulesRemove: "rules.remove", interceptsObserve: "intercepts.observe", interceptsResume: "intercepts.resume" } as const`, `const OPERATION_KINDS: Record<OperationId, "once"|"stream">`, `type OperationId`.
  - `types.ts`: `Target = "request"|"response"`, `Header {name;value}`, `InputBody {encoding:"utf8"|"base64"; data}`, `Body {encoding: string; data: string; byteCount?: number; isTruncated?: boolean}`, `MockResponse {status; headers?: Header[]; body?: InputBody}`, `PatchOperation {op:"add"|"remove"|"replace"|"move"|"copy"|"test"; path; from?; value?: Json}`, `InputOperation` 유니온(5 op), `InputAction` 유니온(3 type), `InputRule {id; name?; enabled; match:{method?; url:{type:"glob"|"exact"; value}}; action: InputAction; remaining?}`, `RulesSetInput {rule: InputRule; index?: number}`, `LastError {reason; message; atMilliseconds}`, `ListedRule {raw: JsonObject; id; name?; enabled; hitCount; lastHitAtMilliseconds?; remaining?; lastError?: LastError; known: InputRule|null}`, `RequestValue {method; url; headers: Header[]; body?: Body; bodyUnavailable?: string}`, `ResponseValue {status; headers; body?; bodyUnavailable?}`, `Intercept {id; ruleId; target: string; pausedAtMilliseconds; deadlineAtMilliseconds; remainingMilliseconds; request: RequestValue; response?: ResponseValue}`, `InterceptEvent = {type:"paused"; intercept: Intercept} | {type:"ended"; interceptId: string; reason: string}`, `RequestEdit {method?; url?; headers?; body?: InputBody}`, `ResponseEdit {status?; headers?; body?: InputBody}`, `ResumeInput {interceptId; action:"continue"|"abort"; request?: RequestEdit; response?: ResponseEdit}`, `ResumeOutput {resumed: boolean; reason?: string}`.
  - `parse.ts`: `parseRuleList(output: unknown): ListedRule[]`(id가 문자열이 아닌 원소는 건너뜀; `known`은 Task 4 전까지 `null`, Task 4에서 `toKnownRule` 연결), `parseEvent(event: unknown): InterceptEvent|null`(모르는 `type`, 필수 필드 없음 → `null`), `parseResumeOutput(output: unknown): ResumeOutput`(`resumed`가 boolean 아니면 `{resumed:false, reason:"invalidOutput"}`), `parseRemoveOutput(output: unknown): boolean`.

- [ ] **Step 1: 실패하는 테스트**
  - `contract.test.ts`
    - `every panel operation exists in manifest with same kind`: `panel/manifest.json`을 `readFileSync`로 읽어 `OPERATIONS`의 각 id가 `operations[].id`에 있고 `kind`가 `OPERATION_KINDS`와 같다. manifest operation 수 == 5.
    - `only bridge/client.ts calls necto.device`: `src/`를 재귀로 읽어(`dev/`, `*.test.ts` 제외) `necto.device`를 포함한 파일 목록 == `["bridge/client.ts"]`. (Task 9 전에는 빈 목록이 나와 실패하는 것이 맞다 → 이 테스트는 `{ todo: "Task 9" }`로 두고 Task 9에서 todo를 푼다.)
    - `client.ts uses no operation id string literal`: Task 9에서 채운다(todo).
  - `parse.test.ts`: 계약 3절 `rules.list output` 예시를 넣으면 규칙 2개, 둘째의 `lastError.reason === "bodyNotJson"`, `remaining === 0`; 모르는 `reason: "futureReason"`도 그대로; `parseEvent({type:"future"}) === null`; `parseEvent({type:"paused"})`(intercept 없음) `=== null`; 계약 7절 `paused` 예시 두 개와 `ended` 예시가 파싱되고 모르는 필드 `extra`가 있어도 파싱됨; `parseResumeOutput({resumed:false, reason:"weird"})`의 reason 그대로.
- [ ] **Step 2: 실패 확인**  Run: `YARN test` → import 실패로 FAIL.
- [ ] **Step 3: 구현** (위 Interfaces 그대로).
- [ ] **Step 4: 통과 확인**  Run: `YARN test` → PASS(todo 2개 표시).
- [ ] **Step 5: 커밋**  `feat: 패널 operation 상수와 계약 타입·파서를 더한다 (#4)`

### Task 3: 9절 검사와 입력 크기

**Files:**
- Create: `src/model/validate.ts`, `src/model/size.ts`
- Test: `src/model/validate.test.ts`, `src/model/size.test.ts`

**Interfaces:**
- Produces:
  - `size.ts`: `MAX_INPUT_BYTES = 57344`, `inputByteLength(input: unknown): number`, `fitsInputLimit(input: unknown): boolean`.
  - `validate.ts`: `MAX_BODY_BYTES = 524288`; `type ErrorCode = "required"|"headerName"|"headerValue"|"method"|"status"|"remaining"|"glob"|"jsonPointer"|"patch"|"patchJson"|"base64"|"bodyTooLarge"|"url"|"idLength"|"nameLength"|"operationsEmpty"|"setStatusTarget"|"inputTooLarge"|"notConnected"`; `interface FieldError {path: string; code: ErrorCode}`; `type Problem = {kind:"host"; message: string} | {kind:"local"; code: ErrorCode}`; `isHeaderName(s)`, `isHeaderValue(s)`, `isMethod(s)`(token, 소문자 없음, 1–32자), `isStatus(n: number)`(정수 100–999), `isRemaining(n)`(정수 ≥1), `isValidGlob(s)`(끝이 `\` 하나로 끝나지 않음: 끝의 연속 `\` 개수가 홀수면 거짓), `isJsonPointer(s)`(`""` 또는 `/`로 시작, `~` 뒤에는 `0`·`1`만), `decodeBase64(s): Uint8Array|null`(표준 알파벳, 패딩 포함 길이 4의 배수, 공백 거부), `bodyByteLength(b: InputBody): number|null`(base64 실패면 null), `isAbsoluteHttpUrl(s)`(`new URL` 성공 + 프로토콜 `http:`/`https:`), `isRuleId(s)`(1–128자), `isRuleName(s)`(200자 이하), `isUrlValue(s)`(1자 이상), `validatePatch(value: unknown, path: string): FieldError[]`(배열, 원소마다 op 6종, `path` 포인터, move·copy는 `from` 포인터 필수, add·replace·test는 `value` 키 필수), `validateHeaders(h: Header[], path): FieldError[]`, `validateBody(b: InputBody, path): FieldError[]`.
  - token 문자: `A-Z a-z 0-9 ! # $ % & ' * + - . ^ _ \` | ~`. 헤더 값: 0x20–0x7E, 0x09.

- [ ] **Step 1: 실패하는 테스트** — 경계마다 하나씩:
  - `fitsInputLimit`: 직렬화 바이트가 정확히 57344인 객체 → true, 57345 → false(`{d: "a".repeat(57344 - 8)}`의 길이를 `inputByteLength`로 확인해 맞춘다), 한글 1자 = 3바이트로 센다.
  - `header value rejects non-ascii and CRLF`: `"a\r\nb"`, `"한"`, `"\u0000"` 거부; `"a\tb c"` 허용. 이름: `"X-A"` 허용, `"X A"`, `""`, `"X:A"` 거부.
  - method: `"GET"`, `"M-SEARCH"` 허용; `"get"`, `""`, 33자 거부. status 100·999 허용, 99·1000·200.5 거부. remaining 1 허용, 0 거부.
  - glob: `"a\\"`(끝 `\` 하나) 거부, `"a\\\\"`(`\\` 둘) 허용, `"*"` 허용.
  - pointer: `""`, `"/a/~0/~1"` 허용; `"a"`, `"/~2"` 거부. patch: move에 `from` 없으면 오류, add에 `value` 없으면 오류, `value: null`은 허용(키가 있음).
  - base64: `"eyJ9"` 디코드, `"abc"`·`"a b="`·`"@@@@"` null. 바디 바이트: utf8 `"한"` = 3, base64 524289바이트 → `bodyTooLarge`.
  - url: `https://a.example/x` 허용, `ftp://a`·`/rel`·`not a url` 거부.
  - 길이 경계(Task 4 `ruleFromDraft`에서 쓰는 검사 함수 `isRuleId(s)`·`isRuleName(s)`·`isUrlValue(s)`를 여기서 정의): id 1·128자 허용, 0·129자 거부; name 200자 허용, 201자 거부; url value 1자 허용, `""` 거부. 바디 524288바이트 허용(`bodyByteLength` 결과가 상한과 같으면 오류 없음), 524289 거부.
- [ ] **Step 2: 실패 확인** `YARN test` FAIL.
- [ ] **Step 3: 구현.**
- [ ] **Step 4: 통과 확인** `YARN test` PASS.
- [ ] **Step 5: 커밋** `feat: 패널 입력 검사와 크기 측정을 더한다 (#4)`

### Task 4: 아는 규칙 판정, 켜기·끄기·순서 입력, draft 왕복

**Files:**
- Create: `src/model/known.ts`, `src/model/rule-input.ts`, `src/model/rule-draft.ts`
- Modify: `src/model/parse.ts`(`known: toKnownRule(raw)`)
- Test: `src/model/known.test.ts`, `src/model/rule-input.test.ts`, `src/model/rule-draft.test.ts`

**Interfaces:**
- Consumes: Task 2 타입, Task 3 검사.
- Produces:
  - `known.ts`: `OUTPUT_ONLY_FIELDS = ["hitCount","lastHitAtMilliseconds","lastError"]`, `toKnownRule(raw: JsonObject): InputRule|null` — 스펙 "순수 모델 > known.ts"의 조건을 모두 만족하면 출력 전용 필드를 뺀 **같은 값**(새 객체, 필드 값은 원본과 `deepEqual`)을, 아니면 `null`. 타입이 맞지 않는 값(예: `enabled`가 문자열)도 `null`.
  - `rule-input.ts`: `type InputResult = {ok:true; input: RulesSetInput} | {ok:false; reason:"unknown"|"exhausted"|"edge"}`; `toggleInput(rule: ListedRule, enabled: boolean): InputResult`(known 없음 → unknown; `enabled && rule.remaining === 0` → exhausted; 그 밖은 known에서 `enabled`만 바꿈, `index` 없음); `moveInput(rules: ListedRule[], id: string, direction: -1|1): InputResult`(목표 위치가 범위 밖 → edge; 움직이는 규칙이 모르는 규칙 → unknown; `index = 현재 위치 + direction`, 규칙은 known 그대로).
  - `rule-draft.ts`: `HeaderDraft {name; value}`, `BodyDraft {encoding:"utf8"|"base64"; data}`, `OperationDraft = {op:"setStatus"; value: string} | {op:"setHeader"; name; value} | {op:"removeHeader"; name} | {op:"replaceBody"; body: BodyDraft} | {op:"patchJson"; patchText: string}`, `RuleDraft {id; name: string|null; enabled: boolean; method: string; urlType:"glob"|"exact"; urlValue: string; remaining: string; actionType:"mock"|"modify"|"breakpoint"; mock: {status: string; headers: HeaderDraft[]|null; body: BodyDraft|null}; modify: {target: Target; operations: OperationDraft[]}; breakpointTarget: Target}`; `newDraft(id: string): RuleDraft`(enabled true, urlType glob, actionType mock, status "200", headers null, body null, modify target response·operations [], breakpointTarget request); `draftFromRule(rule: InputRule): RuleDraft`(patchText = `JSON.stringify(patch, null, 2)`, 숫자는 `String`); `ruleFromDraft(d: RuleDraft): {rule: InputRule|null; errors: FieldError[]}` — `name === null`이면 생략, `method === ""`면 생략, `remaining === ""`면 생략, `headers === null`이면 생략, `body === null`이면 생략, 선택된 actionType 변형의 필드만, `setStatus`는 modify target이 request면 `setStatusTarget` 오류, operations 0개면 `operationsEmpty`, patchText 파싱 실패면 `patchJson`, 그 밖 Task 3 검사. 오류 `path`는 `"urlValue"`, `"mock.headers.0.name"`, `"modify.operations.2.patchText"` 같은 draft 경로.

- [ ] **Step 1: 실패하는 테스트**
  - `known.test.ts`: 계약 3·5절의 아는 규칙 예시(`rules.list output` 두 규칙, `rules.set input` 세 규칙)는 모두 known이고 `deepEqual(known, rawWithoutOutputOnly)`. 다음 각각은 `null`: `action.type:"delay"`, op `"setCookie"`, `match.url.type:"regex"`, `action.target:"both"`, mock body `encoding:"gzip"`, 최상위 `priority: 1`, `match.host`, 헤더 원소 `{name,value,extra}`, patch op `"merge"`, `enabled:"yes"`.
  - `rule-input.test.ts`: 켜기·끄기 입력은 known과 `enabled`만 다르고 `index` 없음, 출력 전용 필드 없음; `remaining: 0` 규칙을 켜면 `exhausted`; 모르는 규칙 → `unknown`; 3개 목록 `[a, U(모름), c]`에서 `c`를 위로 → `{rule: c, index: 1}`이고 U는 입력 어디에도 없음; 맨 위를 위로 → `edge`; 모든 ok 입력이 manifest `rules.set` `inputSchema`를 통과(`validate` from `tools/necto-contract/schema.mjs`).
  - `rule-draft.test.ts`: 위 아는 규칙 예시 다섯 개 각각 `ruleFromDraft(draftFromRule(r)).rule`이 `r`과 `deepEqual`(생략과 빈 값 구별: `headers: []`인 mock과 생략한 mock, `name: ""`과 생략을 각각 왕복); `newDraft` 그대로는 `urlValue` `required` 오류; `invalid base64 body is a field error`(mock body base64 `"@@"` → `{path:"mock.body.data", code:"base64"}`, rule null); setStatus+request → `setStatusTarget`; 종류를 modify로 바꾼 draft의 결과에 `response` 키 없음; 결과 입력 `{rule}`이 manifest `inputSchema` 통과.
- [ ] **Step 2: 실패 확인** FAIL.
- [ ] **Step 3: 구현**, `parse.ts`에 `known` 연결.
- [ ] **Step 4: 통과 확인** PASS.
- [ ] **Step 5: 커밋** `feat: 아는 규칙 판정과 규칙 입력·draft 변환을 더한다 (#4)`

### Task 5: 중단점 상태와 resume 입력

**Files:**
- Create: `src/model/intercepts-state.ts`, `src/model/resume.ts`
- Test: `src/model/intercepts-state.test.ts`, `src/model/resume.test.ts`

**Interfaces:**
- Consumes: Task 2 `Intercept`, `InterceptEvent`, `ResumeInput`, `ResumeOutput`; Task 3 검사; Task 4 `HeaderDraft`, `BodyDraft`.
- Produces:
  - `resume.ts`: `InterceptDraft {method; url; status: string; headers: HeaderDraft[]; body: BodyDraft|null}`; `isKnownTarget(i: Intercept): boolean`; `canEditBody(i: Intercept): boolean`(target 쪽 값의 body가 있고, `isTruncated !== true`, `bodyUnavailable` 없음, encoding이 utf8·base64); `draftFromIntercept(i): InterceptDraft`(target 쪽 값으로; 요청 target이면 status ""); `type ResumeKind = "apply"|"proceed"|"abort"`; `buildResume(i: Intercept, draft: InterceptDraft|null, kind: ResumeKind): {input: ResumeInput|null; errors: FieldError[]}` — proceed·abort는 수정 필드 없음; 모르는 target의 apply는 proceed와 같음; apply는 원래 값과 다른 항목만(헤더는 배열 전체를 `deepEqual`로 비교), body는 `canEditBody`일 때만 비교·전송.
  - `intercepts-state.ts`: `MAX_ENDED = 50`; `EntryStatus = "waiting"|"sending"|"unknown"|"ended"`; `InterceptEntry {intercept; receivedAt: number; status; endReason?: string; draft: InterceptDraft|null; error: Problem|null}`; `InterceptsState {entries: InterceptEntry[]}`; `emptyIntercepts()`; `applyEvent(s, e: InterceptEvent, now: number)`; `markConnectionLost(s)`(waiting·sending → unknown); `beginResume(s, id)`; `finishResume(s, id, out: ResumeOutput)`; `failResume(s, id, problem: Problem)`(→ waiting, error=problem); `setDraft(s, id, draft|null)`; `dismiss(s, id)`(ended·unknown만 제거); `remainingMs(e: InterceptEntry, now: number): number`. 모든 함수는 새 상태를 돌려준다.
  - 규칙: `paused` 같은 id → intercept·receivedAt 갱신, status waiting, draft 유지, 위치 유지. 새 id → 끝에 추가. `ended` → status ended, `endReason = reason`(이미 ended여도 덮어씀). `finishResume`: 이미 ended면 바꾸지 않음; 아니면 ended, reason = `resumed`(true) 또는 `out.reason ?? "notResumed"`. ended 항목이 50개를 넘으면 가장 오래된 ended부터 제거.

- [ ] **Step 1: 실패하는 테스트**
  - `remaining never negative`: received 1000, remainingMilliseconds 30000 → now 11000에서 20000, now 99999에서 0, now 500(시계 역행)에서 30000 이하.
  - `finishResume reasons`: `{resumed:false, reason:"notFound"}` → endReason `notFound`, `{resumed:false, reason:"futureReason"}` → `futureReason` 그대로.
  - `ended before resume answer` / `resume answer before ended`: 두 순서 모두 최종 `{status:"ended", endReason:"resumed"}`; ended `timeout` 뒤 늦은 `{resumed:false, reason:"alreadyEnded"}` → reason `timeout` 유지.
  - `failResume keeps waiting`, `markConnectionLost then same paused revives with draft`, `dismiss ignores waiting`, 51번째 ended에서 가장 오래된 것 제거, 모르는 이벤트는 `parseEvent`가 null이라 상태 불변(호출부 테스트는 Task 8).
  - resume: 계약 7절 요청 예시 intercept에서 body만 바꾼 apply → `{interceptId, action:"continue", request:{body:{encoding:"utf8", data:...}}}`(method·url·headers 없음); 헤더 하나 바꾸면 `request.headers`는 전체 배열; 아무것도 안 바꾼 apply → 수정 필드 없음; 응답 예시(`bodyUnavailable: "streamingBody"`)에서 `canEditBody` false, draft.body null, apply에 body 없음; `isTruncated:true`면 false; encoding `"gzip"`이면 false; target `"both"` apply → 수정 필드 없음; abort·proceed는 수정 필드 없음; 잘못된 헤더 → errors, input null; 모든 input이 manifest `intercepts.resume` `inputSchema` 통과.
- [ ] **Step 2–4:** FAIL 확인 → 구현 → PASS.
- [ ] **Step 5: 커밋** `feat: 중단점 상태와 resume 입력을 더한다 (#4)`

### Task 6: 규칙 목록·편집기·충돌 상태

**Files:**
- Create: `src/model/rules-state.ts`
- Test: `src/model/rules-state.test.ts`

**Interfaces:**
- Consumes: Task 2 `ListedRule`, Task 4 `RuleDraft`, `draftFromRule`, `newDraft`.
- Produces: `Conflict = {kind:"changed"; latest: InputRule} | {kind:"becameUnknown"} | {kind:"removed"}`; `Editor {draft: RuleDraft; base: InputRule|null; isNew: boolean; dirty: boolean; conflict: Conflict|null; saving: boolean; saveError: Problem|null}`; (`Problem`은 Task 3); `RulesState {rules: ListedRule[]|null; loadError: Problem|null; selectedId: string|null; editor: Editor|null; pendingIds: string[]}`; `emptyRules()`; `applyRuleList(s, rules)`(목록 교체, loadError 지움, editor가 있고 `isNew === false`이거나 저장된 적 있는 경우 기준과 비교해 conflict 계산: id 없음 → removed, known null → becameUnknown, `!deepEqual(known, base)` → changed, 같으면 conflict null. draft는 건드리지 않음); `applyLoadError(s, p)`(목록 유지); `openRule(s, id)`(known 없으면 editor null, selectedId만); `openNew(s, id)`; `updateDraft(s, draft)`(dirty true); `closeEditor(s)`; `resolveConflict(s, choice: "reload"|"keep"|"discard"|"saveAsNew"|"readd", newId?: string)` — reload: draft = draftFromRule(latest), base = latest, dirty false; keep(changed만): base = latest; discard: editor null(becameUnknown면 selectedId 유지, removed면 null); saveAsNew(becameUnknown만): draft.id = newId, isNew true, base null; readd(removed만): isNew true, base null, id 유지. 허용되지 않는 조합은 상태 불변. `activeRuleCount(s): number`(`enabled === true` 수).

- [ ] **Step 1: 실패하는 테스트**
  - `same rule refreshed is not a conflict`: hitCount만 다른 목록 → conflict null.
  - `changed conflict keeps draft`: 다른 이름으로 바뀐 목록 → kind changed, draft는 사용자가 고친 값 그대로; keep 뒤 base가 latest, 같은 목록 재적용 시 conflict null.
  - `becameUnknown forbids keep`: resolveConflict keep → 상태 불변; saveAsNew("new-id") → draft.id "new-id", isNew true.
  - `removed conflict then readd keeps id`: readd → isNew true, draft.id 원래 id.
  - `reconnect keeps draft`: applyLoadError 뒤에도 editor·draft 그대로, rules 그대로.
  - `activeRuleCount` 2(계약 예시 + 켜진 규칙 하나).
  - `changed reload replaces draft`: reload → draft == draftFromRule(latest), dirty false, conflict null.
  - `discard after becameUnknown keeps selection` / `discard after removed clears selection`.
  - `reload is ignored for removed`: 허용되지 않는 조합은 상태 불변.
- [ ] **Step 2–4:** FAIL → 구현 → PASS.
- [ ] **Step 5: 커밋** `feat: 규칙 목록과 편집 충돌 상태를 더한다 (#4)`

### Task 7: 연결 상태와 재시도 간격

**Files:**
- Create: `src/model/connection.ts`
- Test: `src/model/connection.test.ts`

**Interfaces:**
- Produces: `RETRY_DELAYS_MS = [1000, 2000, 4000, 8000, 16000, 30000]`; `retryDelay(attempt: number): number`(0부터, 끝 이후 30000); `ConnectionStatus = {kind:"unavailable"} | {kind:"connecting"} | {kind:"connected"} | {kind:"retrying"; reason:"disconnected"|"noTarget"|"operationsUnavailable"; message: string|null; attempt: number; retryAt: number}`; `isDisconnectError(e: unknown): boolean`(객체이고 `code === "TARGET_DISCONNECTED"`); `toProblem(e: unknown): Problem`(Error면 message, 아니면 `String(e)`, kind host).
- [ ] **Step 1: 테스트** — `retryDelay(0) === 1000`, `retryDelay(5) === 30000`, `retryDelay(9) === 30000`; `isDisconnectError({code:"TARGET_DISCONNECTED"})` true, `{code:"INVALID_INPUT"}`·`new Error()` false; `toProblem(new Error("x"))` → `{kind:"host", message:"x"}`.
- [ ] **Step 2–4:** FAIL → 구현 → PASS.
- [ ] **Step 5: 커밋** `feat: 연결 상태와 재시도 간격을 더한다 (#4)`

### Task 8: session — HostPort 조정

**Files:**
- Create: `src/model/session.ts`
- Test: `src/model/session.test.ts`(가짜 `HostPort`: 호출 기록, 각 메서드의 다음 응답·에러를 지정; 가짜 `Clock`: `now`를 수동으로 올리고 예약된 타이머를 `tick(ms)`로 실행)

**Interfaces:**
- Consumes: Task 2–7 전부.
- Produces:
  - `interface HostContext {hasTarget: boolean; unavailable: {id: string; reason: string|null}[]}`
  - `interface Subscription {unsubscribe(): Promise<void>}`
  - `interface HostPort {isAvailable(): boolean; context(): Promise<HostContext>; listRules(): Promise<unknown>; setRule(input: RulesSetInput): Promise<unknown>; removeRule(input: {id: string}): Promise<unknown>; observe(onEvent: (event: unknown) => void, onError: (error: unknown) => void): Promise<Subscription>; resume(input: ResumeInput): Promise<unknown>; ready(): Promise<void>}`
  - `interface Clock {now(): number; setTimeout(fn: () => void, ms: number): unknown; clearTimeout(handle: unknown): void}`
  - `interface SessionState {connection: ConnectionStatus; rules: RulesState; intercepts: InterceptsState; notice: Problem|null}`
  - `createSession(port: HostPort, clock: Clock): Session`, `interface Session {getState(): SessionState; subscribe(listener: () => void): () => void; start(): void; retryNow(): void; refreshRules(): Promise<void>; openRule(id: string): void; openNew(): void; updateDraft(d: RuleDraft): void; closeEditor(): void; resolveConflict(choice, newId?): void; saveDraft(): Promise<void>; toggleRule(id: string, enabled: boolean): Promise<"sent"|"exhausted"|"unknown"|"busy">; moveRule(id: string, direction: -1|1): Promise<void>; removeRule(id: string): Promise<void>; setInterceptDraft(id: string, d: InterceptDraft|null): void; resume(id: string, kind: ResumeKind): Promise<void>; dismissIntercept(id: string): void; dispose(): void}`. 새 규칙 id는 `crypto.randomUUID()`(Node·브라우저 전역).
  - 동작:
    - `start`: `isAvailable()` false → `unavailable`, 끝(타이머 없음). 아니면 connecting → `context()` → target 없음 → retrying noTarget; manifest operation 중 `unavailable`에 든 것 있음 → retrying operationsUnavailable(message = 첫 reason); 그 밖 → 이전 구독이 있으면 `unsubscribe()`(실패 무시) → `observe` → `ready()` → `listRules()` → connected, attempt 0. 각 단계 실패 중 `isDisconnectError`이거나 context·observe·ready 실패 → retrying disconnected(`markConnectionLost` 적용), `clock.setTimeout(retryDelay(attempt))` 뒤 다시 시도, attempt+1. `listRules` 실패(끊김 아님) → connected 유지, `applyLoadError`.
    - observe `onEvent` → `parseEvent` → null이면 무시, 아니면 `applyEvent(now)`; `paused`·`ended`가 오면 규칙 다시 읽기는 하지 않는다. `onError` → 끊김 처리(위와 같음).
    - `retryNow`: 예약 취소, attempt 0, 즉시 시도.
    - 쓰기 동작(`saveDraft`, `toggleRule`, `moveRule`, `removeRule`, `resume`)은 connected가 아니면 `notice = {kind:"local", code:"notConnected"}`로 끝(호출 없음). 같은 규칙 id가 `pendingIds`에 있으면 `"busy"`/무시. 입력이 `fitsInputLimit` 밖이면 호출 없이 `inputTooLarge`(편집기면 `saveError`, 중단점이면 `entry.error`). 호출 에러가 `isDisconnectError`면 끊김 처리도 한다. 성공한 `rules.set`·`rules.remove` 뒤 `refreshRules()`. `removed: false`도 `refreshRules()`.
    - `saveDraft`: editor.conflict가 `becameUnknown`이면 호출하지 않는다(사용자가 discard·saveAsNew를 골라야 함). `removed`도 readd 전에는 호출하지 않는다. `ruleFromDraft` 오류 → `saveError` 없이 편집기에 오류가 이미 보이므로 호출 안 함(UI가 저장 버튼을 막음); 성공 → editor 닫지 않고 base = 저장한 규칙, isNew false, dirty false; 거부 → `saveError = toProblem(e)`, draft 유지.
    - `resume`: `beginResume` → `buildResume` → `port.resume` → `finishResume(parseResumeOutput)` / 실패 → `failResume`. sending 중 다시 부르면 무시.

- [ ] **Step 1: 실패하는 테스트**
  - `connect order`: 호출 기록 == `["isAvailable","context","observe","ready","listRules"]`.
  - `unavailable does not retry`: `isAvailable` false → kind unavailable, 예약된 타이머 0개.
  - `noTarget retries with backoff`: 상태 retrying noTarget, 타이머 1000ms 예약; tick(1000) 뒤 다시 context, 다음 예약 2000ms.
  - `operationsUnavailable shows reason`: `unavailable: [{id:"rules.list", reason:"The selected app does not provide this operation"}]` → message 그 문자열.
  - `stream error marks waiting intercepts unknown and resubscribes after unsubscribe`: paused 하나 받은 뒤 onError → retrying, entry status unknown; tick 뒤 호출 기록에 `unsubscribe`가 두 번째 `observe`보다 먼저.
  - `non-disconnect error keeps connection`: `setRule`이 `{code:"INVALID_INPUT", message:"bad glob"}`로 거부 → connection connected, `editor.saveError.message === "bad glob"`, draft 그대로.
  - `oversize input is never sent`: mock body data 57400자 utf8 draft 저장 → `setRule` 호출 0번, saveError `inputTooLarge`.
  - `toggle twice while pending sends once`: 첫 `setRule`을 미해결로 두고 두 번 부름 → 두 번째 `"busy"`, `setRule` 1번.
  - `exhausted toggle sends nothing`: `remaining: 0` 규칙 켜기 → `"exhausted"`, 호출 0.
  - `remove false refreshes`: `{removed:false}` → `listRules` 다시 호출.
  - `write while disconnected is refused`: retrying 상태에서 `removeRule` → 호출 0, notice notConnected.
  - `resume twice while sending sends once`: sending 중 두 번째 `resume` 무시, `port.resume` 1번.
  - `call disconnect error retries`: `setRule`·`resume` 각각 `{code:"TARGET_DISCONNECTED"}`로 거부 → connection retrying disconnected, 1000ms 예약.
  - `list failure keeps connected with loadError`: 연결 중 `listRules`가 `{code:"PROVIDER_FAILED", message:"x"}` → connection connected, `rules.loadError.message === "x"`, 이전 목록 유지.
  - `operationsUnavailable` 테스트에 1000ms 타이머 예약 단언을 함께 둔다.
  - `retryNow resets backoff`: 두 번 실패(예약 1000, 2000) 뒤 `retryNow` → 즉시 시도, 실패하면 다음 예약 1000ms. 연결 성공 뒤 끊기면 다시 1000ms.
  - `save with becameUnknown conflict sends nothing`: `setRule` 호출 0.
  - `remove input passes schema`: 가짜 port가 받은 `removeRule` 입력과 `setRule`·`resume` 입력을 모두 manifest `inputSchema`로 `validate`해 통과(테스트 전체에 걸친 port 단언).
  - `unknown event ignored`: onEvent(`{type:"future"}`) → intercepts 불변.
  - `draft survives reconnect`: 편집 중 onError → 재연결 → `listRules` 결과가 같으면 editor.draft 그대로, conflict null.
- [ ] **Step 2–4:** FAIL → 구현 → PASS.
- [ ] **Step 5: 커밋** `feat: 패널 세션으로 브리지 호출을 조정한다 (#4)`

### Task 9: 브리지 클라이언트

**Files:**
- Create: `src/bridge/client.ts`
- Modify: `src/model/contract.test.ts`(todo 둘 해제)

**Interfaces:**
- Consumes: `HostPort`, `HostContext`, `Subscription`(Task 8), `OPERATIONS`(Task 2), `@necto/bridge`의 `necto`.
- Produces: `createBridgePort(): HostPort`. `context()`는 `necto.context()`의 `target` 유무와 `operations`에서 `OPERATIONS` 값에 해당하는 `available: false` 항목을 `HostContext`로 옮긴다. `observe`는 `necto.device.subscribe(OPERATIONS.interceptsObserve, {}, onEvent, onError)`. 나머지는 `necto.device.send(OPERATIONS.x, input)`. operation id 문자열 리터럴을 직접 쓰지 않는다. 에러는 잡지 않고 그대로 던진다.
- [ ] **Step 1: 테스트 todo 해제** — `only bridge/client.ts calls necto.device`(목록 == `["bridge/client.ts"]`), `client.ts uses no operation id string literal`(파일 내용에 `"rules.`·`"intercepts.`·`'rules.`·`'intercepts.`가 없고 `OPERATIONS.`이 다섯 키 모두 등장).
- [ ] **Step 2: 실패 확인** `YARN test` FAIL(파일 없음).
- [ ] **Step 3: 구현.**
- [ ] **Step 4:** `YARN test` PASS, `YARN typecheck` PASS.
- [ ] **Step 5: 커밋** `feat: necto 브리지 HostPort 구현을 더한다 (#4)`

### Task 10: mock host

**Files:**
- Create: `src/dev/mock-store.ts`, `src/dev/mock-host.ts`, `src/dev/controls.tsx`
- Modify: `src/main.tsx`(DEV에서만 `await import("./dev/mock-host.ts")` 후 `installMockHost()`)
- Test: `src/dev/mock-store.test.ts`

**Interfaces:**
- Consumes: Task 2 타입, Task 3 `fitsInputLimit`·`isValidGlob`, Task 4 `toKnownRule`.
- Produces:
  - `mock-store.ts`(순수): `createMockStore(initial: JsonObject[], now: () => number)` → `{list(): {rules: JsonObject[]}; set(input: RulesSetInput): {rule: JsonObject}; remove(input:{id:string}): {removed: boolean}; pause(target: string, request: RequestValue, response?: ResponseValue, timeoutMs?: number): Intercept; pending(): Intercept[]; resume(input: ResumeInput): {output: ResumeOutput; ended?: InterceptEvent}; expire(id: string): InterceptEvent|null; endAll(reason: string): InterceptEvent[]}`. `set` 거부는 `MockRejection`(`{code:"INVALID_INPUT", message}`)을 던진다: `remaining` 0, glob이 `isValidGlob` 거짓, 입력 57344바이트 초과. `SAMPLE_RULES`(스펙 "mock host > 처음 데이터": 긴 URL, 아는 사유·모르는 사유 `lastError`, `remaining: 0` 규칙, `action.type:"delay"` 규칙, 3개 이상).
  - `mock-host.ts`: 첫 줄 근처에 `const MOCK_MARKER = "network-interceptor-mock-host"`(빌드 검사용). `installMockHost(): void` — `window.webkit.messageHandlers.necto.postMessage`가 `context`(pluginID·operations는 `../../manifest.json`에서), `ready`, `invoke`, `subscribe`, `unsubscribe`에 답한다. `invoke`·`subscribe`의 `operationID`가 manifest에 없으면 `OPERATION_NOT_FOUND`. 입력은 manifest `inputSchema`로, 출력·이벤트는 `outputSchema`로 `tools/necto-contract/schema.mjs`의 `validate` 검사(실패 → `INVALID_INPUT`/`INVALID_OUTPUT`, message에 path). 이벤트는 `window.__nectoBridgeDeliver(subscriptionID, event)`, 끊김은 `window.__nectoBridgeStreamError(id, {code:"TARGET_DISCONNECTED", message})`. 끊긴 동안 `invoke`는 `TARGET_DISCONNECTED`. 구독 직후 `pending()`을 `paused`로 먼저 보낸다. `controls.tsx`를 별도 `div`에 렌더한다.
  - `controls.tsx`: 버튼 — Request breakpoint, Response breakpoint, Truncated body, Streaming body, Unknown target, Unknown event, Short timeout(3초 뒤 `expire` → `ended`/`timeout`), Disconnect, Reconnect, Reject next call.
- [ ] **Step 1: 실패하는 테스트**(`mock-store.test.ts`): 계약 3절 index 예 세 개(`[a,b,c]`에서 a를 index 2 → `[b,c,a]`, 새 d index 1 → `[a,d,b,c]`, 새 d index 9 → `[a,b,c,d]`); 교체 시 `hitCount`·`lastHitAtMilliseconds` 유지, `lastError` 삭제; `remaining: 0` 거부; 없는 id remove → false; resume 두 번째 → `{resumed:false, reason:"alreadyEnded"}`; 없는 id → `notFound`; `list()` 출력이 manifest `rules.list` outputSchema 통과.
- [ ] **Step 2–4:** FAIL → 구현 → PASS. `YARN typecheck` PASS.
- [ ] **Step 5: 빌드에서 빠지는지** `YARN build` → `check-dist` 통과(표식 없음).
- [ ] **Step 6: 커밋** `feat: yarn dev용 mock host를 더한다 (#4)`

### Task 11: i18n과 UI

**Files:**
- Create: `src/i18n/ko.ts`, `src/i18n/index.ts`, `src/ui/App.tsx`, `src/ui/use-session.ts`, `src/ui/Header.tsx`, `src/ui/RulesTab.tsx`, `src/ui/RuleRow.tsx`, `src/ui/RuleEditor.tsx`, `src/ui/MockFields.tsx`, `src/ui/OperationFields.tsx`, `src/ui/HeadersField.tsx`, `src/ui/BodyField.tsx`, `src/ui/ConflictBanner.tsx`, `src/ui/BreakpointsTab.tsx`, `src/ui/InterceptDetail.tsx`, `src/ui/ConfirmButton.tsx`, `src/ui/styles.css`
- Modify: `src/main.tsx`
- Test: `src/i18n/ko.test.ts`

**Interfaces:**
- Consumes: `Session`(Task 8), `createBridgePort`(Task 9), 모델 함수 전부.
- Produces:
  - `ko.ts`(순수): `KO: Record<string, string>` — 영어 원문 → 한국어. `index.ts`: `t = createTranslator({ ko: KO })`, `errorText(code: ErrorCode): string`(코드마다 영어 문장). 필수 문구: `"This rule uses a newer format than this panel. Update the panel to edit it."` → `"이 패널보다 새로운 형식의 규칙입니다. 패널을 업데이트하세요."`, 켜진 규칙 수 안내 `"{count} rules active. Rules keep applying while the app is connected, even if you disable this panel. Turn rules off or delete them to stop."`.
  - `use-session.ts`: `useSession(session: Session): SessionState`(`subscribe`로 다시 그림).
  - `ConfirmButton`: 첫 클릭은 "Confirm?" 상태로 바꾸고 3초 안 두 번째 클릭에 `onConfirm`. `window.confirm`은 쓰지 않는다(WKWebView에서 보장되지 않음).
  - 화면은 스펙 "화면" 절 그대로: 머리띠(연결 상태 + 지금 재시도, 켜진 규칙 수 안내, 새로고침, 새 규칙), 탭 두 개(`necto-tabs`), 목록 + 편집·상세(`necto-dock-layout`), 화면 상태 표의 문구, 모르는 규칙 읽기 전용 JSON(`necto-code-block`) + 위 안내, 충돌 배너 세 종류와 선택 버튼, 중단점 남은 시간 1초 갱신(`setInterval`은 UI에서만, `remainingMs(entry, performance.now())`; session의 `Clock.now`도 `performance.now`), 잘린 바디 "N bytes or more", 보내는 중 버튼 막음, 중단은 `necto-button-danger`로 이어가기와 떨어뜨림, 그대로 진행은 draft가 바뀌었으면 `ConfirmButton`, 규칙 삭제와 draft 버리기도 `ConfirmButton`.
  - `main.tsx`: DEV mock 설치 → `createSession(createBridgePort(), {now: () => performance.now(), setTimeout: (f, ms) => window.setTimeout(f, ms), clearTimeout: (h) => window.clearTimeout(h as number)})` → `render(<App session={session}/>)` → `session.start()`.
- [ ] **Step 1: 테스트**(`ko.test.ts`): `KO`의 키에 위 두 필수 문구가 있고, `src/ui`·`src/i18n/index.ts` 소스에서 `t("...")`로 부른 모든 리터럴 문자열이 `KO`의 키다(정규식 `t\("([^"]+)"` 수집).
- [ ] **Step 2: 실패 확인 → 구현 → 통과 확인** `YARN test`, `YARN typecheck`, `YARN build` 모두 PASS.
- [ ] **Step 3: 화면 확인** `YARN dev` → 브라우저(Orca 브라우저 또는 claude-in-chrome)로 열어, 폭 420px·1200px에서: 규칙 추가(mock·modify 5 op·breakpoint)·수정·삭제·위아래, 다 쓴 규칙 켜기, 모르는 규칙 읽기 전용과 안내, 켜진 규칙 수 안내, 요청·응답 중단점 이어가기(수정)·그대로 진행·중단, 잘린·스트리밍·모르는 target 중단점, 짧은 타임아웃, Disconnect·Reconnect 중 편집 유지, Reject next call 메시지, 빈·읽는 중·실패 상태. 결과를 기록해 완료 보고에 쓴다.
- [ ] **Step 4: 커밋** `feat: 규칙 관리와 중단점 UI를 더한다 (#4)`

### Task 12: 마무리 검증

**Files:** 없음(검증만). 문제를 찾으면 해당 Task 파일을 고치고 `fix:` 커밋.

- [ ] **Step 1:** 패널에서 `YARN test`, `YARN typecheck`, `YARN build` 모두 exit 0.
- [ ] **Step 2:** 저장소 루트에서 `npm test` → 기존 계약 테스트 + 패널 테스트 PASS, `node plugins/network-interceptor/contract/build-manifest.mjs --check` 차이 없음.
- [ ] **Step 3:** `plugins/network-interceptor/kmp`에서 `./gradlew :necto:packageNectoPanel` → `necto/build/generated/necto-panel/necto-panels/com.citytexi.network-interceptor/files.txt`에 `assets/index.js`, `index.html`, `manifest.json`이 있다. 못 돌리면 이유를 기록.
- [ ] **Step 4:** `git status`에 `dist/`, `node_modules/`, `.yarn/install-state.gz`가 없다.

---

## Self-Review 기록

- 스펙 대응: 목표 7개 → Task 1(빌드 출력), 2·9(operation만 호출), 4·6·11(규칙), 5·11(중단점), 7·8(연결·업데이트), 10(mock), 11(i18n). 화면 상태 표·충돌 세 경우·resume 순서·크기 상한·모르는 값 규칙 모두 테스트가 있는 Task가 있다.
- 타입 일관성: `ErrorCode`·`FieldError`·`Problem`은 Task 3에서 정의하고 뒤 Task가 그대로 쓴다. `HeaderDraft`·`BodyDraft`는 Task 4, `InterceptDraft`·`ResumeKind`는 Task 5, `HostPort`·`Clock`·`Session`은 Task 8.
