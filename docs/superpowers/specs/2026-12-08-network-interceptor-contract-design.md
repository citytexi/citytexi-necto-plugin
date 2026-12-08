# network-interceptor 계약 설계

이슈: #3 (상위 #2). 이 문서는 계약 문서와 `manifest.json`을 만들기 위한 설계다. 계약은 배포 뒤 바꾸지 않고 더하기만 한다.

## 의도

앱의 HTTP 통신을 Necto 패널에서 가로채 목킹하고, 값을 바꾸고, 중단점으로 멈춘다(#2). 어댑터 4개(OkHttp, URLSession, Ktor commonMain, KMP iOS 브리지)와 패널 하나가 이 계약 하나만 보고 각자 구현해도 모든 플랫폼에서 같게 동작해야 한다.

판단 기준은 정확성, 안정성, 확장성이다. 구현 난도와 작업량은 기준이 아니다.

- 정확성: 사용자가 기대한 요청에, 기대한 때에, 기대한 값으로 동작한다. 조용한 오동작이 없다.
- 안정성: 업데이트·재연결·재시작 뒤에도 같은 플러그인, 같은 동작으로 이어진다.
- 확장성: 기존 뜻·형식을 바꾸지 않고 더하기만으로 기능을 늘린다.

## 목표

- 플러그인 `id`, operation, 바인딩, 입출력 스키마 확정
- 규칙(매칭, 동작), 중단점 이벤트, resume 입력 형식 확정
- 바디 표현과 크기 상한, 타임아웃, 연결이 끊겼을 때와 구독자가 없을 때의 동작 확정
- 어댑터↔코어 인터페이스 확정(KMP iOS 앱에서 Swift URLSession 어댑터가 Kotlin 코어에 붙기 위해)
- 계약 문서와 `manifest.json`을 저장소에 머지

## 하지 않는 것

- 실패 주입(#11), 지연 주입(#12): 이 계약의 `action.type` 태그 유니온에 나중에 더한다.
- `regex` URL 매칭: 나중에 `url.type` 값으로 더한다.
- 헤더·쿼리·바디 조건 매칭: 나중에 `match`에 선택 필드로 더한다.
- 어댑터와 패널 구현(#4~#8).

## 실패로 보는 것 (안티 목표)

- Necto가 연결되지 않았는데 규칙이 적용되는 것. 사용자는 실제 서버 응답을 본다고 믿는다.
- 같은 규칙이 플랫폼마다 다르게 매칭되거나 다르게 적용되는 것.
- 중단점 때문에 앱이 무한히 기다리는 것.
- 규칙 일부만 적용되고 나머지는 조용히 빠지는 것.

## 제약 (Necto)

- 앱 브리지 이름·버전 쌍은 앱 전체에서 하나여야 한다. 중복은 SDK가 거부한다.
- 같은 플러그인 `id`는 앱에 하나만 등록된다. 중복 등록은 모든 빌드에서 거부된다.
- device 플러그인 패널은 어댑터 패키지(Swift 패키지, Gradle 모듈)에 리소스로 들어가 앱과 함께 배포된다. 그래서 한 앱 안에서는 패널과 앱 구현의 버전이 같다.
- 출력 스키마는 열어 둔다(`additionalProperties`를 `false`로 두지 않는다). 그래야 필드를 더해도 `binding.version`을 올리지 않는다.
- 한 operation은 하나의 브리지에만, 한 브리지는 하나의 operation에만 바인딩한다.
- 앱은 연결 상태를 안다: Android `NectoSDK.status`(StateFlow)·`NectoSDK.host`, iOS `NectoSDK.statusUpdates`·`NectoSDK.host`.
- device 플러그인은 `necto.desktop.http.request`와 shell 브리지를 쓸 수 없다.
- Necto의 스키마 검증기(`NectoJSONSchema.swift`, `NectoJsonSchema.kt`)는 `type`(문자열 하나), `properties`, `required`, `additionalProperties`(boolean), `items`, `enum`, `minimum`, `maximum`, `minLength`, `maxLength`, `minItems`, `maxItems`만 지원하고 나머지 키워드는 무시한다. `oneOf`, `anyOf`, `const`, `pattern`, 타입 배열(`["object","null"]`)은 검증되지 않는다. 그래서:
  - 태그 유니온(`action`, `Operation`, 이벤트)은 판별 필드를 `enum`으로 두고, 모든 변형의 필드를 한 스키마에 선택 필드로 모은다. 변형별 필수 필드와 조합 규칙은 코어와 패널이 검사한다(`rules.set`은 에러로 거부).
  - 값이 없음은 `null`이 아니라 필드 생략으로 표현한다(예: 바디 없음은 `body` 생략).
  - manifest에는 지원 키워드와 `description`만 쓴다. 무시되는 키워드를 적으면 검증되는 것처럼 보여 오해를 낳는다.

## 접근 방식

### 규칙의 수명 (결정: E)

| 안 | 내용 | 결과 |
|---|---|---|
| A | 앱 메모리에만 둠 | 재시작하면 조용히 사라짐. 정확성 실패 |
| B | 패널 storage가 원본, 연결 시 앱에 재전송 | 앱 시작~재전송 사이 요청 누락, 원본 둘. 정확성·안정성 실패 |
| C | 앱 디스크가 원본, 항상 적용 | Necto 없이도 목이 조용히 적용됨. 정확성 실패 |
| D | 앱이 원본, Necto 연결 중에만 적용 | 스플래시·init 요청 누락. 정확성 실패 |
| **E** | 앱 디스크가 원본, Necto 연결 중에만 적용, 앱 시작 때 맞는 요청은 연결을 잠시 기다림 | 스플래시 요청까지 적용, Necto가 없으면 항상 실제 응답 |

E의 시작 대기는 위험이 아니라 동작 명세다. 개발자가 로그로 원인을 알 수 있고, 규칙을 끄면 대기도 사라진다.

### 브리지 이름

- 일반 이름(`mocks.list`)은 같은 앱의 다른 플러그인과 충돌할 수 있다. Necto 기본 플러그인처럼 접두어를 붙인다: `necto.device.network-interceptor.*`.
- 규칙은 목·값 변경·중단점을 모두 담으므로 `mocks.*`가 아니라 `rules.*`로 한다. 실패·지연 주입을 더해도 이름이 맞다.

### 바디 변경 방식

- JSON Patch(RFC 6902)를 쓴다. JSON Merge Patch(RFC 7386)는 `null`을 값으로 넣을 수 없고 배열 원소 하나를 고칠 수 없다.

### URL 매칭

- 1차는 `glob`, `exact`만 둔다. 정규식 문법은 Java, NSRegularExpression, Kotlin/Native마다 달라 같은 규칙이 플랫폼마다 다르게 매칭될 수 있다. `glob`은 이 계약이 문법을 직접 정의한다.

## 계약

### 플러그인

- `id`: `com.citytexi.network-interceptor`
- 종류: device
- 앱에는 플러그인 등록이 하나만 있다. 어댑터(OkHttp, Ktor, URLSession)는 그 하나의 등록(규칙 저장소, 중단점 대기열)에 붙는다. 예: OkHttp와 Ktor를 함께 쓰는 Android 앱도 등록은 하나다.

### 코어와 어댑터 (사용자 결정: 혼용 지원)

- **코어**: 규칙 저장소(디스크 저장 포함), 적용 조건(연결·시작 대기), 매칭, 규칙 적용, 중단점 대기열, `rules.*`·`intercepts.*` 핸들러, Necto 등록을 가진다. 앱에 하나.
- **어댑터**: HTTP 클라이언트의 호출을 코어에 넘기고 코어가 정한 결과(그대로, 변경, 목, 중단 후 재개, 실패)를 클라이언트에 돌려준다. 규칙을 직접 해석하지 않는다.
- 코어 구현: Android는 Kotlin 코어 하나(OkHttp·Ktor 어댑터 공용). iOS 순수 Swift 앱은 Swift 코어. **KMP iOS 앱은 Kotlin 코어가 원본**이고, Swift URLSession 어댑터도 그 코어에 붙는다. 그래서 iOS 앱 하나에서 URLSession과 Ktor를 함께 써도 등록·규칙·중단점은 하나다.
- 계약 문서는 언어 중립적인 **어댑터↔코어 인터페이스**를 정의한다: 호출 시작(Request 전달, 코어 결정 수신), 응답 도착(Response 전달, 코어 결정 수신), 호출 취소 통지, 한 호출 한 번 적용을 위한 표식. 형식은 위 Request/Response/Body와 같다. Swift URLSession 어댑터는 이 인터페이스에만 의존해, Swift 코어와 Kotlin 코어(Swift로 export된 것) 어느 쪽에도 붙는다. #6은 이 인터페이스로 구현하고, #8은 Kotlin 코어를 이 인터페이스로 Swift에 내보낸다.
- 코어 두 개가 한 앱에 들어가면 두 번째 Necto 등록이 거부된다. 코어는 등록 실패를 로그로 남긴다(조용히 실패하지 않게).
- 디스크 저장 형식은 코어 내부 구현이며 플랫폼 간 계약이 아니다. 한 앱에는 코어가 하나라 파일을 공유할 일이 없다. 단 `formatVersion`과 모르는 필드 보존 규칙은 모든 코어가 따른다.

### operation

| operation id | binding | kind | timeoutMs |
|---|---|---|---|
| `rules.list` | `necto.device.network-interceptor.rules.list` v1 | once | 3000 |
| `rules.set` | `necto.device.network-interceptor.rules.set` v1 | once | 3000 |
| `rules.remove` | `necto.device.network-interceptor.rules.remove` v1 | once | 3000 |
| `intercepts.observe` | `necto.device.network-interceptor.intercepts.observe` v1 | stream | 0 |
| `intercepts.resume` | `necto.device.network-interceptor.intercepts.resume` v1 | once | 3000 |

대기 중인 중단점 목록 조회용 operation은 따로 두지 않는다. `intercepts.observe`가 구독 직후 대기 중인 중단점을 모두 먼저 보낸다. 쓰지 않는 브리지를 늘리지 않기 위해서다.

입력 스키마는 `additionalProperties: false`로 닫는다(오타를 거부해 정확성 확보). 출력 스키마는 연다.

### 공통 형식

**Headers**: `[{ "name": string, "value": string }]` 배열. 같은 이름이 여러 번 나올 수 있다(`Set-Cookie`). 객체 형식은 중복 헤더를 잃으므로 쓰지 않는다. 이름 비교는 대소문자를 구분하지 않는다.

**Body**:

```json
{ "encoding": "utf8" | "base64", "data": "...", "byteCount": 1234, "isTruncated": false }
```

- 바디는 앱 코드가 보는 디코딩된 바이트다(`Content-Encoding` 압축 해제 뒤). 어댑터는 바디를 바꾸면 `Content-Length`를 맞추고, 압축 해제한 바디를 다시 넘길 때 `Content-Encoding`을 정리한다.
- 어댑터는 바이트가 유효한 UTF-8이면 `utf8`, 아니면 `base64`로 보낸다. 패널은 둘 다 보낼 수 있다.
- `byteCount`, `isTruncated`는 앱이 보내는 이벤트에만 있다. 패널 입력에서는 무시한다.
- 상한: 512 KiB(원본 바이트 기준). Necto `NectoNetworkRecord.Body.CAPTURE_LIMIT`과 같다. 더 크면 앞부분만 보내고 `isTruncated: true`로 표시한다. 잘린 바디는 수정할 수 없다(아래 resume 참고).
- 생략: 바디 없음.

**Request**: `{ "method": string, "url": string, "headers": Headers, "body"?: Body, "bodyUnavailable"?: "streamingBody" }`

**Response**: `{ "status": integer, "headers": Headers, "body"?: Body, "bodyUnavailable"?: "streamingBody" }`

`bodyUnavailable`은 앱이 보내는 이벤트에만 있다. 바디가 있지만 읽지 않았다는 뜻이고, `body` 생략(바디 없음)과 구분한다. 출력이라 나중에 값을 더할 수 있다.

### 규칙

```json
{
  "id": "7f1c...",
  "name": "유저 등급 VIP로",
  "enabled": true,
  "match": {
    "method": "GET",
    "url": { "type": "glob", "value": "https://api.example.com/users/*" }
  },
  "action": { "type": "modify", "target": "response", "operations": [ ... ] },
  "remaining": 1
}
```

| 필드 | 필수 | 설명 |
|---|---|---|
| `id` | ✅ | 패널이 만드는 UUID 문자열. `rules.set`은 같은 `id`면 교체, 없으면 추가 |
| `name` | — | 표시용 |
| `enabled` | ✅ | `false`면 매칭하지 않음. 시작 대기도 하지 않음 |
| `match.method` | — | HTTP 메서드. 소문자가 없는 RFC 9110 token(`A-Z`, `0-9`, token 기호). 생략하면 모든 메서드 |
| `match.url` | ✅ | `{ type: "glob" \| "exact", value }` |
| `action` | ✅ | 아래 태그 유니온 |
| `remaining` | — | 남은 적용 횟수(1 이상). 생략하면 무제한. 0이 되면 `enabled: false`로 바뀌고 규칙은 남는다 |

앱이 `rules.list`에서 더해 주는 출력 전용 필드: `hitCount`(적용 횟수), `lastHitAtMilliseconds`, `lastError`(마지막 적용 실패 사유, 아래 참고).

**URL glob 문법**: 요청 URL 전체 문자열(scheme, host, path, query 포함)과 비교한다. `*`는 `/`를 포함해 0개 이상의 아무 문자, `?`는 아무 문자 하나, `\`는 다음 문자를 그대로 비교한다. 대소문자를 구분한다. `*` 하나는 모든 요청에 맞는다. `exact`는 문자열 전체가 같아야 한다.

**action 태그 유니온** (`type`으로 구분, 나중에 `fail`, `delay` 추가 예정):

- `{ "type": "mock", "response": Response }`: 서버에 보내지 않고 이 응답을 돌려준다. 요청 단계에서 동작한다.
- `{ "type": "modify", "target": "request" | "response", "operations": [Operation] }`
- `{ "type": "breakpoint", "target": "request" | "response" }`

**Operation** (`op`으로 구분):

| op | 필드 | 대상 | 동작 |
|---|---|---|---|
| `setStatus` | `value: integer` | response만 | 상태 코드 교체 |
| `setHeader` | `name`, `value` | 둘 다 | 같은 이름 헤더를 모두 지우고 하나로 설정 |
| `removeHeader` | `name` | 둘 다 | 같은 이름 헤더 모두 제거 |
| `replaceBody` | `body: Body` | 둘 다 | 바디 전체 교체 |
| `patchJson` | `patch: [RFC 6902 operation]` | 둘 다 | 바디를 JSON으로 읽어 패치 적용 |

규칙 하나의 operation은 원자적이다. 하나라도 실패하면(바디가 JSON이 아님, 패치 경로 없음, `test` 실패, 바디가 상한을 넘어 잘림) 그 규칙은 그 요청에 아무것도 적용하지 않고, `hitCount`를 올리지 않으며, `lastError`에 사유를 남긴다. 일부만 적용되는 조용한 오동작을 막기 위해서다.

### 호출 단위 (작성자 판단)

규칙은 **앱 코드가 낸 호출 한 번**에 적용한다. 정확성 근거: 사용자가 보는 것은 앱 코드가 주고받는 값이다.

- 매칭 대상은 앱 코드가 만든 요청이다. 리다이렉트 홉마다 다시 매칭하지 않는다.
- 응답 `modify`와 응답 중단점은 리다이렉트를 따라간 뒤 앱이 받는 최종 응답에 적용한다. 클라이언트가 리다이렉트를 따르지 않게 설정되어 3xx를 앱이 받으면 그 3xx가 최종 응답이다.
- 헤더는 앱 코드가 설정한 헤더다. 네트워크 계층이 나중에 붙이는 헤더(`Host`, `Accept-Encoding`, `Content-Length`, 쿠키 저장소의 `Cookie`)는 보이지 않고 바꿀 수 없다.
- 클라이언트의 자동 재시도·인증 재요청은 같은 호출 안의 일로 보고 다시 매칭하지 않는다.
- 어댑터 위치: OkHttp는 application interceptor, Ktor는 `HttpSend` 앞 단계 플러그인, URLSession은 `URLProtocol`.

**한 호출에 한 번만** 적용한다. 한 호출이 어댑터 두 개를 지나가도(Ktor OkHttp 엔진에 OkHttp 어댑터도 붙은 경우, Ktor Darwin 엔진과 URLSession 어댑터를 함께 쓰는 경우) 바깥쪽 어댑터 하나만 적용한다. 안쪽 어댑터는 그 호출을 그대로 통과시킨다. 표식 방법은 어댑터가 정하되, 표식이 서버로 나가면 안 된다(헤더를 쓰면 안쪽 어댑터가 지운다). 중복 적용을 막지 않으면 `modify`가 두 번 적용되고, 중단점이 두 번 걸리고, `remaining`이 두 번 줄어든다.

### 바디를 읽을 수 없는 경우 (작성자 판단)

- 바디 내용이 필요한 것은 `patchJson`과 중단점의 바디 표시·수정뿐이다. `setStatus`, `setHeader`, `removeHeader`, `replaceBody`는 바디 크기와 관계없이 적용한다.
- 어댑터는 바디 내용이 필요할 때만 최대 512 KiB + 1바이트까지 버퍼링한다. 상한을 넘으면 읽은 앞부분과 나머지를 이어 원래 바디 그대로 넘긴다.
- `Content-Type: text/event-stream` 응답과 프로토콜 업그레이드(WebSocket, `101`)는 바디를 읽지 않는다. 이 호출에서는 바디 내용이 필요한 동작이 실패로 처리된다.
- `lastError.reason` 값: `bodyTooLarge`, `bodyNotJson`, `patchFailed`, `streamingBody`. 출력이라 나중에 값을 더할 수 있다. `lastError`는 `{ reason, message, atMilliseconds }`.
- 중단점에서 바디가 잘리거나 스트리밍이면 `body`는 잘린 미리보기(`isTruncated: true`)이거나, 생략되고 `bodyUnavailable: "streamingBody"`이며, 그 중단점의 바디는 수정할 수 없다. 헤더·상태는 수정할 수 있다.

### 적중과 횟수 (작성자 판단)

- `hitCount`는 규칙이 실제로 효과를 냈을 때만 올린다. `mock`과 `modify`는 적용됐을 때, `breakpoint`는 실제로 멈췄을 때 올린다. 멈춘 뒤 `abort`나 `timeout`으로 끝나도 이미 센 것으로 본다.
- 세지 않는 경우: 구독자가 없어 통과한 중단점, 시작 대기 뒤 규칙 없이 진행한 요청, 원자성 실패.
- `remaining`은 매칭 시점에 원자적으로 줄인다. `remaining: 1`인 규칙에 요청 여러 개가 동시에 맞으면 정확히 하나만 적용된다. 원자성 실패면 줄인 값을 되돌린다.

### 적용 순서

여러 규칙이 같은 요청에 맞을 때, 규칙 목록 순서대로:

1. 요청 `modify` 규칙: 맞는 것을 모두 순서대로 적용
2. 요청 `breakpoint`: 맞는 첫 규칙에서 멈춤. 패널에는 1을 적용한 값이 보인다
3. `mock`: 맞는 첫 규칙이 있으면 서버 대신 그 응답. 없으면 실제 요청
4. 응답 `modify` 규칙: 맞는 것을 모두 순서대로 적용(목 응답에도 적용)
5. 응답 `breakpoint`: 맞는 첫 규칙에서 멈춤

매칭은 요청 값으로 한다. 1에서 URL이나 메서드가 바뀌어도 뒤 단계의 매칭은 원래 요청 값 기준이다(규칙이 서로의 매칭을 바꾸지 않게).

규칙 순서는 `rules.set`의 `index`로 정한다(아래).

### 적용 조건과 수명 (E)

- 규칙은 앱 디스크(디버그 빌드)에 저장되고 `rules.remove` 전까지 남는다. 저장 파일에는 `formatVersion`을 두고, 모르는 필드는 지우지 않고 보존한다.
- **불변 규칙**: 규칙은 Necto가 연결되어 있을 때(`NectoSDK.host != null`)만 적용된다.
- **시작 대기**: 앱 시작 뒤 아직 연결되지 않았을 때, 저장된 `enabled` 규칙과 맞는 요청만 연결을 기다린다. 대기 시간 안에 연결되면 규칙을 적용하고, 지나면 규칙 없이 실제 서버로 보낸다. 시작 대기는 실행마다 한 번만 한다.
  - 대기 창은 코어가 만들어진 시각(앱 초기화에서 인터셉터 설치 시점)에 시작해 대기 시간 뒤에 닫힌다. 창이 열려 있을 때 온 요청은 창이 닫힐 때까지만 기다린다(2.9초에 온 요청은 0.1초). 플랫폼마다 기준점이 같아야 같은 요청이 같게 처리된다.
  - 연결 판정은 `NectoSDK.host != null`이다. 패널 로드는 기다리지 않는다(중단점만 구독자를 기다림).
  - 창이 닫힌 뒤 연결되면, 이미 실제로 나간 요청은 그대로이고 연결 이후 요청부터 규칙이 적용된다. 기본 3000ms이고 앱이 어댑터 설정으로 바꿀 수 있다. 대기가 끝나면 로그를 남긴다(예: "Necto 미연결, 규칙 N개 대기 후 실제 서버로 진행").
- 중단점은 연결 외에 `intercepts.observe` 구독자가 있어야 걸린다. 시작 대기 때는 구독자를 기다리고, 대기 시간이 지나면 통과한다. 그 외에는 구독자가 없으면 바로 통과한다.
- 연결이 끊기면 대기 중인 중단점은 모두 원래 값(멈춘 시점의 값)으로 진행한다.
- **패널 비활성화 (사용자 결정: 연결 기준 유지)**: Necto에서 이 플러그인을 Disable해도 앱은 알 수 없어서, 앱이 연결되어 있으면 규칙은 계속 적용된다. 패널 구독 기준으로 바꾸면 다른 패널(Network 등)로 넘어가는 순간 목이 꺼지고 스플래시 요청도 빠져 주된 흐름의 정확성이 깨지므로, 연결 기준을 유지하고 이 동작을 계약 문서에 명시한다. 규칙을 멈추려면 패널에서 규칙을 끄거나 지운 뒤 비활성화한다.

### 중단점

**`intercepts.observe` 이벤트** (`type`으로 구분, 나중에 종류 추가 가능):

```json
{ "type": "paused", "intercept": {
    "id": "...", "ruleId": "...", "target": "request" | "response",
    "pausedAtMilliseconds": 0, "deadlineAtMilliseconds": 0, "remainingMilliseconds": 0,
    "request": Request, "response": Response
} }
{ "type": "ended", "interceptId": "...", "reason": "resumed" | "aborted" | "timeout" | "cancelled" | "disconnected" }
```

- `response`는 `target`이 `response`일 때만 있다.
- 구독 직후 대기 중인 중단점을 모두 `paused`로 먼저 보낸다.
- `cancelled`: 앱 쪽에서 요청이 취소됨(클라이언트 타임아웃 포함).

**`intercepts.resume` 입력**:

```json
{ "interceptId": "...", "action": "continue" | "abort", "request": Request, "response": Response }
```

- `continue`, 수정 필드 없음: 그대로 진행
- `continue`, `request`(target이 request일 때) 또는 `response`(target이 response일 때) 있음: 그 값으로 바꿔 진행. 필드 안에서 생략한 항목은 원래 값 유지. `body`를 보낼 수 있는 경우는 원래 바디가 잘리지 않았을 때만이다. 잘린 바디에 `body`를 보내면 거부한다.
- `abort`: 요청을 실패로 끝낸다. OkHttp는 `IOException`, URLSession은 `URLError.cancelled`, Ktor는 `IOException` 계열. 메시지에 network-interceptor가 중단했음을 적는다.

**출력**: `{ "resumed": boolean, "reason"?: "notFound" | "alreadyEnded" }`. 이미 타임아웃 등으로 끝난 중단점은 에러가 아니라 `resumed: false`로 답한다. 패널은 "이미 끝남"을 보여 준다. 여러 패널이 resume하면 처음 것만 적용된다.

**타임아웃**: 앱 쪽 기본 30초, 어댑터 설정으로 변경 가능. URLSession `timeoutIntervalForRequest` 기본 60초보다 짧게 잡아 클라이언트 타임아웃보다 먼저 끝나게 한다. 지나면 원래 값으로 진행하고 `ended`/`timeout`을 보낸다.

### `rules.*` 입출력

- `rules.list`: 입력 `{}`. 출력 `{ "rules": [Rule + 출력 전용 필드] }`, 적용 순서대로.
- `rules.set`: 입력 `{ "rule": Rule, "index"?: integer }`. `index`가 있으면 그 위치로 옮기거나 넣는다. 없으면 기존 규칙은 제자리, 새 규칙은 맨 뒤. 출력 `{ "rule": Rule + 출력 전용 필드 }`. 의미가 맞지 않는 규칙(`setStatus`를 request 대상에, 잘못된 glob 등)은 에러로 거부한다.
- `rules.remove`: 입력 `{ "id": string }`. 출력 `{ "removed": boolean }`. 없는 `id`는 `removed: false`.

### 기존 Network 패널

가로챈 요청은 `NectoNetworkReporting`으로 앱이 실제로 받은 최종 값으로 보고한다. 그래서 Necto 기본 Network 패널에서도 보인다.

## 저장소 배치 (작성자 판단)

- `plugins/network-interceptor/contract.md`: 계약 문서
- `plugins/network-interceptor/panel/manifest.json`: manifest. 어댑터 패키지가 이 패널 폴더를 리소스로 묶는다.
- manifest `version`: `0.1.0`. 첫 릴리스 때 릴리스 버전으로 맞춘다.

## 빌더에게 맡기는 것

- JSON Schema 세부 작성(위 형식 그대로 manifest에 옮김)
- 어댑터별 URL 문자열 직렬화가 같은지 확인. 다르면 계약 문서에 정규화 규칙을 더한다.
- 계약 위반 시 앱이 돌려줄 Necto 에러 코드 확인(`NectoBridgeError`로 `INVALID_INPUT`을 돌려줄 수 있는지)
- Necto 전송 메시지 크기 상한이 있으면 바디 상한 512 KiB와 맞는지 확인

## 구현 중 확정

최종 리뷰에서 정한 계약 규칙이다. 자세한 문장은 `plugins/network-interceptor/contract.md`가 원본이다.

- **입력 크기 상한** (위 "Necto 전송 메시지 크기 상한" 확인 결과): Necto Android SDK는 호스트→앱 프레임을 64 KiB(`NectoMessageSession.MAXIMUM_INBOUND_BYTES`)까지만 읽고, 넘으면 세션을 닫아 대기 중인 중단점이 모두 풀린다. 그래서 `rules.set`, `intercepts.resume` 입력은 UTF-8 JSON 57344바이트 이하로 모든 플랫폼에 같게 제한한다. 패널이 보내기 전에 재서 막고, 코어는 `INVALID_INPUT`으로 거부한다. 입력 Body `data`에 `maxLength: 57344`. v1에서 mock·`replaceBody`·중단점 바디 수정은 이 상한 안이고, 더 큰 전송은 나중에 새 operation으로 더한다. 앱→호스트(출력)는 32 MiB까지라 바디 상한 512 KiB와 맞는다.
- **URL 정규형** (위 "URL 문자열 직렬화" 확인 결과): 어댑터는 `Request.url`을 정규형으로 보고·매칭한다. scheme·host 소문자, 기본 포트 제거, 빈 경로는 `/`, fragment 제거, RFC 3986 §6.2.2 퍼센트 인코딩 정규화, 그 밖은 클라이언트가 보낼 바이트 그대로.
- **어댑터↔코어 바디 핸드셰이크**: `beginCall`·`receiveResponse`는 헤드만 받고 결정이나 `needBody`를 돌려준다. `needBody`일 때만 어댑터가 524288 + 1바이트까지 버퍼링해 `provideRequestBody`·`provideResponseBody`로 넘긴다. 결정의 바디는 `unchanged`(원래 바이트 전체, 잘린 미리보기가 아님) | `replaced(bytes)` | `none`. 코어는 `patchJson`이나 실제로 멈출 중단점이 있을 때만 바디를 요청한다.
- **헤더·resume 검사**: 패널이 보내는 헤더 이름은 RFC 9110 token, 값은 보이는 ASCII와 SP·HTAB만. resume은 base64 디코딩, 디코딩 뒤 524288바이트 이하, 메서드는 소문자가 없는 RFC 9110 token(`A-Z`, `0-9`, token 기호), URL은 절대 http·https URL, 입력 상한을 검사한다. 위반은 `INVALID_INPUT`. 나중에 허용 범위를 넓히는 것은 더하기다.
- **스트리밍·볼 수 없는 바디**: OkHttp 요청 바디는 `isDuplex()`나 `isOneShot()`이면 스트리밍. iOS `httpBodyStream`은 스트리밍이 아니라 상한까지 읽는다. 어댑터가 볼 수 없는 바디(URLSession 업로드 태스크)는 `bodyUnavailable: "notReadable"`, 바디가 필요한 operation은 `lastError.reason: "bodyNotReadable"`.
- **출력 쪽 `target`, `encoding`**: 나중에 값이 늘 수 있어 출력 스키마에서 `enum`을 뺀다. 입력은 그대로 닫는다.
- **연결 판정은 단계마다**: `beginCall`과 `receiveResponse`에서 따로 판정한다. 응답 단계에 끊겨 있으면 응답 규칙을 적용하지 않는다. 시작 대기는 요청 단계에서만 한다.
- **잘린 바디의 encoding**: 잘린 앞부분이 다중 바이트 문자 중간에서 끝나면 불완전한 끝 바이트를 떼고 UTF-8 유효성을 본다. `isTruncated`는 `true`.
- **잘린 바디의 `byteCount`는 하한**: 어댑터는 상한까지만 읽으므로 전체 크기를 모를 수 있다. 잘렸으면 미리 아는 디코딩된 전체 크기(압축되지 않은 응답 `Content-Length`, OkHttp `contentLength()`, iOS `httpBody` 길이), 모르면 읽은 바이트 수(524289)다. 패널은 'N바이트 이상'으로 보여 준다.
- **`rules.set`**: `index`는 결과 목록에서 그 규칙의 최종 위치다. 교체하면 `hitCount`, `lastHitAtMilliseconds`는 유지하고 `lastError`는 지운다.
- **`remaining` 예약**: 중단점은 구독자를 확인해 실제로 멈추기로 정해졌을 때 예약한다. 구독자가 없어 통과하는 중단점은 예약하지 않는다(위 "매칭 시점에 줄인다"를 대신한다).
- **중단점 남은 시간**: `paused` 이벤트에 `remainingMilliseconds`(필수, 0 이상)를 더한다. 앱이 보낼 때 기기 시계로 재고, 구독 직후 다시 보내는 이벤트도 다시 잰다. 패널은 이 값을 이벤트를 받은 때부터 줄여 보여 주고, `deadlineAtMilliseconds`를 Mac 시계와 비교하지 않는다(기기와 Mac 시계가 다를 수 있다).
- **메서드 표기**: `match.method`, `RequestEdit.method`는 소문자가 없는 RFC 9110 token(`A-Z`, `0-9`, token 기호)이다.
- **거부 에러 코드**: 코어는 `INVALID_INPUT`을 던지지만 호스트가 다른 코드로 전달할 수 있다. 패널은 코드에 의존하지 않고 어떤 에러든 거부로 보고 메시지를 보여 준다.
- **한 호출 한 번 표식**: OkHttp(#5)·URLSession(#6) 어댑터는 Ktor 어댑터(#7)가 표식을 계약에 더하기 전에 배포하지 않는다.
- **빈 바디**: `data: ""`. `byteCount: 0`은 이벤트에만 있다.
