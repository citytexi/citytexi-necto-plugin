# network-interceptor 패널 설계

이슈: #4 (상위 #2). 계약: `plugins/network-interceptor/contract.md`. 동작과 입출력의 원본은 계약이다. 이 문서는 계약을 패널(웹)로 어떻게 구현할지 정한다.

판단 기준은 정확성, 안정성, 확장성이다. 구현 난도와 작업량은 기준이 아니다.

## 의도

앱의 HTTP 호출을 Necto에서 목킹하고, 값을 바꾸고, 중단점으로 멈추는 device 플러그인(#2)의 화면을 만든다. 앱 쪽(KMP 코어 #7, Ktor, Android 등록)은 이미 있고, 패널은 지금 KMP `:necto`가 넣는 자리표시 `index.html`뿐이다. 사용자는 이 패널로 규칙을 만들고 고치고 지우며, 중단점에 걸린 요청·응답을 보고 고쳐서 진행시키거나 중단한다.

## 목표

- 규칙 목록, 추가, 수정, 삭제, 순서 변경, 켜기·끄기 (`rules.list`, `rules.set`, `rules.remove`)
- 중단점에 걸린 요청·응답 목록, 상세, 값 수정, 이어가기(수정 반영), 그대로 진행, 중단 (`intercepts.observe`, `intercepts.resume`)
- 앱 연결이 끊기거나 플러그인이 업데이트돼도 패널이 깨지지 않음(이슈 완료 조건)
- 계약 문서의 operation만 호출함(이슈 완료 조건). 이것을 테스트로 고정
- `yarn dev`용 mock host로 앱 없이 화면 확인
- KMP `:necto`의 `packageNectoPanel`이 그대로 집어 가는 빌드 출력(`panel/dist`)

## 하지 않는 것

- 계약 변경, manifest 변경. `panel/manifest.json`은 생성 결과라 손대지 않는다.
- 패널 CI 워크플로, 루트 `package.json` 변경, KMP 빌드 변경. 범위(`plugins/network-interceptor/panel/`) 밖이다.
- `panel/dist` 커밋. 저장소 `.gitignore`가 `dist/`를 무시한다. 배포 전에 패널을 빌드하는 일은 배포 이슈(#16)에서 다룬다.
- glob 매칭 미리보기, 규칙 가져오기·내보내기, 중단점 이력 저장. 나중에 더할 수 있게만 둔다.
- 설정·상태의 브라우저 저장. 규칙의 원본은 앱이다(계약 2절).

## 실패로 보는 것 (안티 목표)

- 계약에 없는 operation을 호출하거나, 계약이 금지한 입력을 보내는 것. 특히 패널이 모르는 `action.type`·`op`·`match.url.type`·`target`·`encoding`이 든 규칙을 고쳐 다시 보내는 것(계약 1절).
- 모르는 이벤트 `type`·사유 문자열·필드를 받고 화면이 깨지거나 에러가 나는 것.
- 연결이 끊겼다 다시 붙을 때 사용자가 편집 중이던 규칙·중단점 수정 내용이 사라지는 것.
- 다시 읽은 규칙 목록이 편집 중인 규칙과 달라졌는데 말없이 덮어쓰는 것(어느 방향이든).
- 잘린 바디(`isTruncated: true`)나 `bodyUnavailable`인 바디를 수정해 보내는 것.
- 남은 시간을 `deadlineAtMilliseconds`와 Mac 시계를 비교해 보여 주는 것(계약 7절).
- 57344바이트를 넘는 입력을 보내 Android Necto 세션을 끊는 것(계약 3절).
- 패널을 꺼도 규칙이 계속 적용된다는 사실을 숨기는 것(계약 2절).

## 제약

- Necto 브리지: `@necto/bridge`의 `necto.device.send`(once)와 `necto.device.subscribe`(stream). 구독 핸들러를 건 뒤 `necto.ready()`를 부른다. 브리지는 `webkit.messageHandlers.necto`로 호스트와 말한다.
- device 플러그인이라 패널은 앱 패키지 안에 실려 간다. Android는 KMP `:necto`의 `packageNectoPanel`이 `panel/dist`를 Java 리소스로 넣고, `dist/manifest.json`이 `panel/manifest.json`과 바이트 단위로 같지 않으면 빌드를 실패시킨다.
- manifest `assets`는 `["index.html", "assets"]`다. 빌드 출력은 `dist/index.html`, `dist/assets/*`, `dist/manifest.json`이다.
- 에러 코드에 의존하지 않는다. 어떤 브리지 에러든 거부로 보고 메시지를 그대로 보여 준다(계약 9절). 단 연결 상태 판단에는 `TARGET_DISCONNECTED`를 쓴다(아래 "연결").
- 출력은 열려 있다. 모르는 필드·값을 견딘다(계약 1절 "읽는 쪽의 규칙").
- 입력 스키마는 닫혀 있다(`additionalProperties: false`). 값이 없으면 `null` 대신 필드를 생략한다(계약 3절).

## 접근 방법

코디네이터가 고른 것과 이유.

### 규칙 action 편집: 필드별 폼 (선택)

- **필드별 폼 (선택)**: mock 응답(status, headers 행, body), modify operation 5종을 행 단위로 추가·삭제, breakpoint target을 폼으로 편집한다. RFC 6902 `patch`만 JSON 텍스트로 편집한다(그 자체가 JSON 배열이다). 계약 9절 검사를 필드마다 바로 보여 줄 수 있어 정확성이 가장 높다. 새 op·action은 폼 부품을 더하면 된다.
- action만 JSON 텍스트: 오류를 JSON 위치로만 알려 준다. 모르는 값을 보낼 수 있다는 이점은 계약상 쓸 수 없다(모르는 값은 고쳐 보내지 않는다).
- 규칙 전체 JSON 편집: 정확성·사용성이 가장 낮다.

### UI 구현: Preact (선택)

- **Preact + hooks (선택)**: 선언적 렌더링이라 재연결, 이벤트 도착, 편집 중 상태가 한 곳(상태 → 화면)에서 반영된다. 화면이 늘어도 컴포넌트를 더하면 된다.
- vanilla TS(Necto 내장 패널 방식): 의존성이 없지만 상태가 늘수록 DOM과 상태가 어긋날 위험이 크다.
- 어느 쪽이든 브리지 호출·검증·상태 전이는 DOM 없는 순수 TS로 분리한다(필수).

### 패키지 매니저: yarn 4 (선택)

- **yarn 4, `packageManager` 고정, `yarn.lock` 커밋 (선택)**: 설치가 재현된다. 이 머신에는 yarn·corepack이 없어 `npx yarn@4.x`로 실행한다(전역 설치 안 함).
- yarn 1, npm: 탈락.

## 구조

모든 파일은 `plugins/network-interceptor/panel/` 아래다.

```
panel/
  manifest.json          생성 결과. 손대지 않는다
  package.json           packageManager yarn@4.x, engines.node, 정확한 버전 고정(^ 없음)
  yarn.lock, .yarnrc.yml nodeLinker: node-modules
  tsconfig.json          strict, erasableSyntaxOnly, allowImportingTsExtensions, noEmit
  vite.config.ts         outDir dist, 고정 파일 이름, manifest.json 복사
  index.html             vite 입구
  src/
    main.tsx             입구. import.meta.env.DEV일 때만 mock host를 동적 import
    model/               순수 TS. 외부 패키지 import 금지(node:* 만 테스트에서)
    bridge/client.ts     @necto/bridge를 부르는 유일한 파일
    ui/                  Preact 컴포넌트
    i18n/                영어 기본 + 한국어 문자열
    dev/                 mock host. 프로덕션 번들에 들어가지 않는다
```

### 의존성

- `@necto/bridge`: GitHub 릴리스 tarball(`https://github.com/toss/necto/releases/download/0.3.2/necto-bridge-0.3.2.tgz`)로 고정. `yarn.lock`에 checksum이 남는지 확인한다.
- `preact`, `vite`, `typescript`: 정확한 버전으로 고정. JSX는 `tsconfig`의 `jsxImportSource: "preact"`와 vite(esbuild) 설정으로 처리하고 Babel 프리셋은 쓰지 않는다.
- `engines.node`: Node 타입 스트리핑이 기본으로 켜진 최소 버전(`>=22.18.0`).

### 빌드 출력

- vite `base: "./"`, `outDir: "dist"`, 고정 파일 이름(`assets/[name].js`, `assets/[name].[ext]`). 내용 해시를 쓰지 않는다(Necto 내장 패널과 같다).
- vite 플러그인이 빌드 끝에 `panel/manifest.json`을 `dist/manifest.json`으로 바이트 그대로 복사한다. `public/`은 쓰지 않는다(manifest 원본이 하나여야 한다).
- `yarn build`는 `tsc --noEmit` 뒤 `vite build`, 그 뒤 `dist/manifest.json`과 원본이 같은지 확인한다.

## 순수 모델 (`src/model/`)

DOM, Preact, `@necto/bridge`를 import하지 않는다. 그래서 루트 `npm test`(`node --test`)가 패널 의존성 설치 없이 이 테스트를 집어 돌릴 수 있다. TS 문법은 타입 스트리핑으로 지워지는 것만 쓴다(enum, 매개변수 속성, namespace 금지. `erasableSyntaxOnly`로 강제). 상대 import는 `.ts` 확장자를 붙인다.

- `operations.ts`: 패널이 부르는 operation id 상수(`rules.list`, `rules.set`, `rules.remove`, `intercepts.observe`, `intercepts.resume`)와 kind. 브리지 클라이언트와 mock host가 이 상수만 쓴다.
- `types.ts`: 계약 타입. 출력 타입은 열려 있다(`type: string` 등). 입력 타입은 계약 입력 변형만 갖는다.
- `known.ts`: 규칙이 "패널이 아는 규칙"인지 판정한다. 아는 규칙은 다음을 모두 만족한다.
  - 입력에 쓰이는 필드(`id`, `name`, `enabled`, `match`, `action`, `remaining`)와 출력 전용 필드(`hitCount`, `lastHitAtMilliseconds`, `lastError`) 밖의 최상위 필드가 없다.
  - `match`에 `method`, `url` 밖의 필드가 없고 `match.url.type`이 `glob`·`exact`, `url`에 `type`·`value` 밖의 필드가 없다.
  - `action.type`이 `mock`·`modify`·`breakpoint`이고 그 변형의 필드만 있다. `target`이 `request`·`response`.
  - 모든 `op`가 다섯 중 하나이고 그 op의 필드만 있다. RFC 6902 operation의 `op`가 여섯 중 하나다(`value`는 아무 JSON).
  - 모든 바디의 `encoding`이 `utf8`·`base64`이고 `encoding`·`data`(·`byteCount`·`isTruncated`) 밖의 필드가 없다. 헤더 원소에 `name`·`value` 밖의 필드가 없다.
- `rule-input.ts`: 규칙 목록의 규칙에서 `rules.set` 입력 규칙을 만든다. 아는 규칙만 받는다. 출력 전용 필드를 빼고 나머지는 원래 값 그대로(구조적으로 같게) 둔다. 모르는 규칙이면 만들지 않고 이유를 돌려준다.
- `rule-draft.ts`: 폼 상태(문자열 위주 draft) ↔ 규칙. 규칙 → draft → 규칙 왕복은 손대지 않으면 원래 입력 규칙과 같다. 선택 필드의 있음·없음도 보존한다(예: mock `headers: []`와 생략은 다르게 남는다, `name` 생략과 `""`도 다르다). draft → 규칙은 필드별 오류 목록을 함께 돌려준다.
- `validate.ts`: 계약 9절 검사를 패널에서 먼저 한다. 헤더 `name` token, `value` 문자 범위, `method` token(대문자, 1–32자), status 100–999, `remaining` 1 이상 정수, glob이 `\`로 끝나지 않음, JSON Pointer(`""` 또는 `/`로 시작, `~0`·`~1` 밖의 `~` 금지), RFC 6902 필드 조합, base64 디코딩 가능, 디코딩한 바이트 524288 이하, resume URL이 절대 `http`·`https`, `id` 1–128자, `name` 200자 이하, `url.value` 1자 이상. 코어의 검사를 대신하지 않는다. 앱의 거부 메시지는 그대로 보여 준다.
- `size.ts`: `new TextEncoder().encode(JSON.stringify(input)).length`가 57344 이하인지. `rules.set`·`intercepts.resume` 입력은 보내기 직전에 반드시 이 검사를 지난다.
- `rules-state.ts`: 규칙 목록과 편집 상태의 상태 전이(reducer).
- `intercepts-state.ts`: 중단점 목록의 상태 전이(reducer).
- `resume.ts`: 중단점 수정 draft에서 `intercepts.resume` 입력을 만든다.
- `connection.ts`: 연결 상태 전이와 재시도 간격.
- `glob`, 순서 변경 index 계산 같은 나머지 순수 계산도 여기 둔다.

## 브리지 클라이언트 (`src/bridge/client.ts`)

`@necto/bridge`의 `necto.device.*`를 부르는 유일한 파일이다. operation id는 `model/operations.ts` 상수로만 넘긴다. 메서드: `context()`, `listRules()`, `setRule(input)`, `removeRule(id)`, `observe(onEvent, onError)`, `resume(input)`, `ready()`. `setRule`·`resume`은 보내기 전에 크기 검사를 하고, 넘으면 보내지 않고 에러를 돌려준다. UI는 이 클라이언트를 인터페이스(`HostPort`)로 받아, 테스트에서 가짜로 바꿀 수 있다.

## 화면

```
┌ Network Interceptor ─────────────────────────────── ● Connected  [Refresh] ┐
│ 3 rules active. Rules keep applying while the app is connected,             │
│ even if you disable this panel. Turn rules off or delete them to stop.      │
├ [Rules (5)] [Breakpoints (2)] ──────────────────────────────────────────────┤
│ ┌ list ───────────────────────────┐ ┌ editor / detail ────────────────────┐ │
│ │ ↑↓ [on] Profile mock  GET glob…  │ │                                     │ │
│ │        mock 200 · hits 3 · ∞     │ │                                     │ │
│ │ ↑↓ [off] Feed patch  exact …     │ │                                     │ │
│ │        modify response · 0 left  │ │                                     │ │
│ │        ⚠ bodyNotJson: response…  │ │                                     │ │
│ │ ↑↓ 🔒 (read-only) future.type    │ │                                     │ │
│ └──────────────────────────────────┘ └─────────────────────────────────────┘ │
└─────────────────────────────────────────────────────────────────────────────┘
```

스타일은 `@necto/bridge/theme.css`, `components.css`의 토큰과 클래스를 쓴다. 값을 하드코딩하지 않는다. 좁은 폭에서는 목록과 편집 영역이 위아래로 쌓인다.

### 머리띠

- 연결 상태: 연결됨, 연결 중, 끊김(다음 재시도까지 남은 초, 지금 재시도 버튼), 앱 미선택, Necto 밖.
- 켜진 규칙 수(`enabled: true`)를 늘 보여 주고, 패널을 꺼도 규칙이 적용된다는 안내를 함께 둔다(계약 2절).
- 새로고침 버튼: `rules.list`를 다시 읽는다.

### 규칙 탭

- 목록: 적용 순서대로. 행마다 켜기 스위치, 이름(없으면 match URL), 메서드, URL 종류와 값, action 요약, `hitCount`, 마지막 적중 시각, `remaining`(없으면 무제한), `lastError`(사유 문자열 그대로 + `message` + 시각). 모르는 사유도 문자열 그대로 보여 준다.
- 모르는 규칙: 원래 값을 읽기 전용으로 보여 준다(JSON). 켜기·끄기, 순서 변경, 편집을 막는다. 삭제만 된다(`rules.remove`는 `id`만 보낸다). 계약 1절이 이 규칙을 고쳐 다시 보내는 것을 금지하기 때문이다.
- 켜기·끄기: 아는 규칙만. `rule-input.ts`로 만든 입력에서 `enabled`만 바꿔 `rules.set`(`index` 없음)으로 보낸다. 다 쓴 규칙(`remaining: 0`)을 켜면 바로 보내지 않고 편집기를 열어 `remaining`을 받는다(빈 값은 무제한, 아니면 1 이상). `remaining: 0`을 그대로 보내지 않는다(계약 5절).
- 순서 변경: 위·아래 버튼. 아는 규칙만 움직인다. 그 규칙을 `rules.set`에 결과 목록 위치 `index`로 보낸다. 이웃이 모르는 규칙이어도 그 이웃은 다시 보내지 않는다.
- 삭제: 확인 단계를 거친 뒤 `rules.remove`. `removed: false`는 "이미 없음"으로 알리고 목록을 다시 읽는다.
- 모든 변경 뒤에는 `rules.list`를 다시 읽어 순서와 카운터를 맞춘다. `rules.set` 출력은 다시 읽기 전 즉시 반영에 쓴다.

### 규칙 편집기

- 공통: 이름, 켜기, 메서드(선택, 대문자 token), URL 종류(glob·exact) + 값, `remaining`(선택, 1 이상). URL 값 아래 "정규형으로 쓴다(host 소문자, 기본 포트 생략)" 안내.
- action 종류 선택: mock, modify, breakpoint. 종류를 바꾸면 그 변형의 필드만 남긴다.
  - mock: status, 헤더 행(추가·삭제), 바디(없음·utf8·base64 + data).
  - modify: target(request·response), operation 행 목록(추가·삭제·위아래). op 선택: setStatus(target이 response일 때만 고를 수 있음), setHeader(name, value), removeHeader(name), replaceBody(바디), patchJson(patch JSON 텍스트, 파싱한 배열을 RFC 6902 검사). operation은 1개 이상이어야 한다.
  - breakpoint: target.
- 오류는 필드 옆에 바로 보여 준다. 오류가 있거나 크기 상한을 넘으면 저장을 막는다.
- 새 규칙 `id`는 `crypto.randomUUID()`. 새 규칙은 `index` 없이(맨 뒤) 보낸다.
- 저장 거부(브리지 에러)는 메시지를 그대로 보여 주고 편집 내용을 유지한다.

### 중단점 탭

- 목록: 멈춘 순서대로. 행마다 target, 메서드, URL, 규칙 이름(목록에 없으면 `ruleId`), 남은 시간. 끝난 중단점은 사유(모르는 값은 문자열 그대로)와 함께 흐리게 남고, 닫기로 치운다. 끝난 항목은 최근 50개까지만 둔다.
- 남은 시간: 이벤트를 받은 순간의 단조 시계(`performance.now()`)와 `remainingMilliseconds`로 계산해 1초마다 줄인다. `deadlineAtMilliseconds`는 쓰지 않는다.
- 상세: 요청(메서드, URL, 헤더, 바디)과 `target: response`이면 응답(status, 헤더, 바디). 바디는 `utf8`이면 텍스트, `base64`면 base64 문자열, 모르는 `encoding`이면 `encoding` 값과 `data`를 그대로. `isTruncated: true`면 `byteCount`를 "N바이트 이상"으로. `bodyUnavailable`은 값 그대로(모르는 값 포함).
- 수정: target 쪽만 편집할 수 있다(요청 중단점은 요청, 응답 중단점은 응답). 메서드·URL·헤더·status는 언제나, 바디는 `isTruncated`가 `true`가 아니고 `bodyUnavailable`이 없고 `encoding`을 알 때만 편집할 수 있다.
- 버튼:
  - 이어가기: 바뀐 항목만 수정 필드로 보낸다(`continue`). 헤더는 바뀌었으면 배열 전체. 바뀐 게 없으면 수정 필드 없이 보낸다.
  - 그대로 진행: 수정 필드 없는 `continue`. 편집한 내용은 버린다.
  - 중단: 수정 필드 없는 `abort`.
- 모르는 `target`: 편집 영역을 숨기고 그대로 진행·중단만 둔다(계약 1절).
- resume 출력 `resumed: false`면 사유(`notFound`, `alreadyEnded`, 모르는 값은 문자열 그대로)를 보여 주고 끝난 것으로 표시한다. 브리지 에러면 메시지를 보여 주고 중단점은 기다리는 상태로 둔다(계약 7절: 거부된 resume은 중단점을 끝내지 않는다).
- 이벤트: `paused`는 `intercept.id`로 넣거나 갱신한다(같은 id가 다시 오면 남은 시간과 값을 새로 받고, 편집 중인 draft는 유지). `ended`는 그 id를 끝난 것으로 표시한다. 모르는 `type`은 무시한다. 형식이 이상한 이벤트(필수 필드 없음)도 무시한다.

## 연결

상태: `unavailable`(Necto 밖) → `connecting` → `connected` ↔ `disconnected`(재시도 예약). `noTarget`(앱 미선택, `context().target` 없음)과 `operationsUnavailable`(`context().operations`의 `available: false`, `unavailableReason`을 그대로 보여 줌)은 `disconnected`처럼 재시도한다.

- 연결 순서: `context()` → `observe` 구독 → `necto.ready()` → `rules.list`.
- 끊김 판단: 구독의 `onError`, 또는 어떤 호출이든 `TARGET_DISCONNECTED`. 그 밖의 에러는 그 동작의 거부로 보여 주고 연결 상태는 바꾸지 않는다.
- 재시도: 1, 2, 4, 8, 16, 30초(상한 30초) 간격. 지금 재시도 버튼은 즉시 시도하고 간격을 처음으로 돌린다. 연결되면 간격을 처음으로 돌린다. 다시 구독하기 전에 이전 구독은 해제를 시도한다(실패는 무시).
- 재연결 때 유지하는 것: 편집 중인 규칙 draft와 중단점 수정 draft는 상태에서 목록과 따로 있어 그대로 남는다.
- 재연결 뒤 규칙 충돌: 편집 중인 규칙은 편집을 시작할 때의 입력 규칙(기준)을 갖는다. 다시 읽은 목록에서 같은 `id`의 입력 규칙이 기준과 다르면 편집기 위에 "앱에서 이 규칙이 바뀌었다"를 알리고, 사용자가 고른다: 앱 값으로 다시 불러오기(draft 버림) 또는 내 편집 유지(저장하면 덮어씀). 규칙이 목록에서 사라졌으면 "앱에서 지워졌다"를 알리고, 저장하면 새로 추가된다는 것을 보여 준다. 알리기 전에는 draft도 목록도 덮어쓰지 않는다. 이 비교는 끊김과 상관없이 모든 다시 읽기에 쓴다(다른 패널이 바꾼 경우).
- 재연결 뒤 중단점: 끊길 때 기다리던 중단점은 "연결 끊김: 상태 모름"으로 표시하고 지우지 않는다. 다시 구독하면 앱이 아직 기다리는 중단점을 `paused`로 다시 보내므로, 같은 id는 다시 살아난다(draft 유지). 끝난 것에 resume하면 `notFound`·`alreadyEnded`가 와서 끝난 것으로 표시된다.

## 플러그인 업데이트

- 앱이 새 버전이면 모르는 값이 올 수 있다. 위 규칙(모르는 규칙 읽기 전용, 모르는 이벤트 무시, 모르는 사유 문자열 그대로, 모르는 필드 무시)으로 견딘다.
- 패널은 아무것도 브라우저에 저장하지 않으므로 업데이트로 깨질 저장 상태가 없다.
- 빌드 파일 이름은 고정이라 manifest `assets`(`index.html`, `assets`)가 그대로 맞는다.

## mock host (`src/dev/`)

`import.meta.env.DEV`일 때만 `main.tsx`가 동적 import한다. 프로덕션 번들에 들어가지 않는다(빌드 뒤 `dist`에 mock 코드가 없는지 확인).

- Necto 호스트와 같은 통로를 흉내 낸다: `window.webkit.messageHandlers.necto.postMessage`가 `context`, `ready`, `invoke`, `subscribe`, `unsubscribe`에 `{ ok, value }`·`{ ok: false, error }`로 답하고, 스트림 이벤트는 `window.__nectoBridgeDeliver`, 스트림 에러는 `window.__nectoBridgeStreamError`로 민다. 그래서 패널은 진짜 `@necto/bridge`를 거친다.
- `context.operations`는 `panel/manifest.json`의 operation으로 만든다. manifest에 없는 operation id는 `OPERATION_NOT_FOUND`.
- 입력은 manifest `inputSchema`로, 출력·이벤트는 `outputSchema`로 검사한다(`tools/necto-contract/schema.mjs`의 `validate`). 실패하면 Necto처럼 `INVALID_INPUT`·`INVALID_OUTPUT`.
- 규칙 저장소(순수 TS, `model`과 같은 규칙으로 테스트): 계약 3절 `rules.set`(같은 id 교체, `index` 의미, 교체 시 `hitCount`·`lastHitAtMilliseconds` 유지·`lastError` 삭제), `rules.remove`(`removed: false`), 코어 거부 일부(`remaining: 0`, `\`로 끝나는 glob, 57344바이트 초과)를 `INVALID_INPUT` 메시지로.
- 처음 데이터: 긴 URL, `lastError`(아는 사유와 모르는 사유), 다 쓴 규칙, 모르는 `action.type` 규칙, 여러 규칙.
- 개발용 조작 막대(mock 안에서만 그린다): 요청 중단점 만들기, 응답 중단점 만들기, 잘린 바디 중단점, `bodyUnavailable` 중단점, 모르는 `target` 중단점, 모르는 이벤트 보내기, 짧은 타임아웃 중단점(`ended`/`timeout`), 연결 끊기·다시 붙이기, 다음 호출 거부하기. 중단점 resume은 계약 7절대로 `resumed`/`alreadyEnded`/`notFound`와 `ended` 이벤트를 낸다.

## i18n

영어 기본, 한국어. `@necto/bridge`의 `locale`·`createTranslator`가 있으면 그것을 쓰고, 문자열 표는 `src/i18n/`에 둔다. 앱이 보낸 값(사유 문자열, 에러 메시지, 헤더)은 번역하지 않는다.

## 검증

- 단위 테스트: `node:test` + 타입 스트리핑, `src/**/*.test.ts`. 외부 패키지를 import하지 않는다(`node:*`와 저장소의 `tools/necto-contract/*.mjs`만). 루트 `npm test`가 집어 돌리고, 패널에도 같은 것을 도는 `test` 스크립트를 둔다.
- 타입 검사: `tsc --noEmit`(UI 포함).
- 빌드: `vite build` + `dist/manifest.json` 일치 확인 + `dist`에 mock 코드 없음 확인.
- 계약 테스트: 루트 `npm test`(기존 계약 테스트 포함)가 계속 통과.
- 화면: `yarn dev`를 브라우저로 열어 좁은 폭·넓은 폭에서 주요 흐름(규칙 추가·수정·삭제·순서, 중단점 이어가기·진행·중단, 끊김·재연결, 모르는 값) 확인.
- KMP: `packageNectoPanel`이 `dist`를 집는지 `./gradlew :necto:packageNectoPanel`로 확인(가능하면).

### 테스트로 고정할 것

- 패널이 부르는 operation id가 모두 manifest에 있고 kind가 같다. `src/` 아래(`dev/`, 테스트 제외)에서 `necto.device`를 부르는 파일은 `bridge/client.ts`뿐이고, 거기서 쓰는 operation id는 `model/operations.ts` 상수뿐이다(소스 검사).
- 패널이 만드는 모든 입력(규칙 저장, 켜기·끄기, 순서 변경, 삭제, resume 세 종류)이 manifest `inputSchema`를 통과한다(`tools/necto-contract/schema.mjs`).
- 모르는 규칙(모르는 `action.type`, `op`, `match.url.type`, `target`, `encoding`, 최상위·중첩 필드)은 `rules.set` 입력을 만들지 않는다.
- 아는 규칙의 켜기·끄기·순서 변경 입력은 원래 규칙에서 출력 전용 필드를 뺀 것과 바뀐 필드 하나만 다르다. 규칙 → draft → 규칙 왕복은 원래 입력 규칙과 같다.
- 다 쓴 규칙을 다시 켤 때 `remaining: 0`을 보내지 않는다.
- 57344바이트를 넘는 입력은 보내지 않는다(경계값 57344·57345).
- 9절 검사 각각의 통과·거부 경계.
- 중단점: 모르는 이벤트 `type` 무시, 같은 id `paused` 갱신 시 draft 유지, `ended` 처리, 남은 시간 계산이 받은 시각 기준, 잘린·`bodyUnavailable`·모르는 `encoding` 바디는 수정 불가, 모르는 `target`은 수정 필드 없이만, `abort`·그대로 진행은 수정 필드 없음, 바뀐 항목만 보냄.
- 재연결 중 편집 중인 규칙 draft와 중단점 draft가 남는다.
- 다시 읽은 규칙이 편집 기준과 다르면(바뀜, 지워짐) draft를 덮어쓰지 않고 충돌로 표시한다. 같으면 충돌이 없다(출력 전용 필드 차이는 무시).
- 재시도 간격과 초기화.
- mock 저장소의 `rules.set` `index` 의미(계약 3절 예 세 개), 교체 시 카운터 유지·`lastError` 삭제.

## 빌더에게 남기는 것

- 컴포넌트 분할, 파일 이름(위 구조 안에서), 스타일 세부.
- 정확한 의존성 버전(고정만 지키면 됨), vite 플러그인 구현 방식.
- mock 조작 막대의 모양.
