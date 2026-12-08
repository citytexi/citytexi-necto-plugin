# network-interceptor 계약

앱의 HTTP 호출을 Necto 패널에서 목킹하고, 값을 바꾸고, 중단점으로 멈추는 device 플러그인의 계약이다. 어댑터(OkHttp, URLSession, Ktor commonMain, KMP iOS 브리지)와 패널은 이 문서만 보고 구현한다. 같은 규칙은 모든 플랫폼에서 같게 매칭되고 같게 적용된다.

입출력 스키마의 원본은 `panel/manifest.json`이다(`contract/schemas.mjs`가 생성한다). 이 문서의 필드 이름·범위는 manifest와 같고, 이 문서의 예시 블록은 테스트가 manifest 스키마로 검증한다(10절).

## 1. 개요와 버전 정책

| 항목 | 값 |
|---|---|
| 플러그인 `id` | `com.citytexi.network-interceptor` |
| 종류 | device |
| 바인딩 이름 접두어 | `necto.device.network-interceptor.` |
| `binding.version` | 모든 operation `1` |

앱에는 이 플러그인의 Necto 등록이 하나만 있다. 어댑터는 모두 그 하나의 등록(규칙 저장소, 중단점 대기열)에 붙는다. OkHttp와 Ktor를 함께 쓰는 Android 앱도, URLSession과 Ktor를 함께 쓰는 iOS 앱도 등록은 하나다.

### 더하기만 한다

이 계약은 배포 뒤 기존 필드의 이름·타입·뜻을 바꾸지 않는다. 기능은 다음 방법으로만 더한다.

- 출력에 필드를 더한다. 출력 스키마는 열려 있다(`additionalProperties`를 `false`로 두지 않는다).
- 입력에 선택 필드를 더한다. 생략하면 지금과 같게 동작해야 한다.
- 태그 유니온(`action.type`, `Operation.op`, 이벤트 `type`, `match.url.type`)과 사유 문자열(`ended.reason`, `lastError.reason`, resume 출력 `reason`, `bodyUnavailable`)에 값을 더한다.

### 읽는 쪽의 규칙

출력에서 값이 늘 수 있는 집합에는 manifest가 `enum`을 걸지 않는다. 대상: 이벤트 `type`, `ended.reason`, `lastError.reason`, `bodyUnavailable`, resume 출력 `reason`, 출력 쪽 `action.type`, 출력 쪽 `Operation.op`, 출력 쪽 `match.url.type`, 출력 쪽 `target`(`action.target`, `intercept.target`), 출력 쪽 Body `encoding`. 앱보다 오래된 패널이 새 값을 받아도 `INVALID_OUTPUT`이 나지 않게 하기 위해서다. 그래서 읽는 쪽은 모르는 값을 견뎌야 한다.

- 모르는 이벤트 `type`은 무시한다.
- 모르는 사유(`reason`, `bodyUnavailable`)는 문자열 그대로 보여 준다.
- 모르는 `action.type`, `Operation.op`, `match.url.type`, `action.target`을 가진 규칙은 목록에 그대로 보여 주고, 패널이 그 규칙을 고쳐 다시 보내지 않는다.
- 모르는 `intercept.target`을 가진 `paused` 이벤트는 그대로 보여 주고, 패널은 그 중단점에 수정 필드 없는 `continue` 또는 `abort`만 보낸다.
- 모르는 `encoding`의 바디는 내용을 해석하지 않고 `encoding` 값과 `data`를 그대로 보여 주며, 그 바디는 수정하지 않는다.
- 모르는 필드는 무시한다.

### `binding.version`을 올리는 때

Necto는 바인딩 이름과 버전이 정확히 같을 때만 호출을 잇는다. 범위나 대체는 없다.

- 출력에 필드를 더함: 올리지 않는다.
- 기본값이 있는 선택 입력을 더함: 올리지 않는다.
- 필수 필드를 없애거나 이름을 바꿈, 타입을 바꿈, 값의 뜻을 바꿈: 올린다.

이 계약은 위 "더하기만 한다"를 지키므로 `binding.version`은 `1`로 유지한다. 올려야 하는 변경은 이 계약의 변경이 아니라 새 계약이다.

## 2. 불변 규칙과 적용 조건

### 저장과 수명

- 규칙은 앱 디스크(디버그 빌드)에 저장되고 `rules.remove` 전까지 남는다. 앱을 재시작해도 남는다.
- 규칙의 원본은 앱이다. 패널은 `rules.list`로 읽고 `rules.set`·`rules.remove`로 바꾼다.

### 불변 규칙: Necto 연결 중에만 적용

규칙은 Necto가 연결되어 있을 때만 적용된다. 연결 판정은 `NectoSDK.host != null`이다(Android `NectoSDK.host`, 상태 변화는 `NectoSDK.status`; iOS `NectoSDK.host`, 상태 변화는 `NectoSDK.statusUpdates`). 연결되어 있지 않으면 모든 요청은 규칙 없이 실제 서버로 간다. 패널 로드는 연결 판정에 쓰지 않는다.

### 시작 대기

앱 시작 직후 아직 연결되지 않았을 때, 저장된 `enabled: true` 규칙과 맞는 요청만 연결을 기다린다.

- 기준점: 대기 창은 코어가 만들어진 시각(앱 초기화에서 인터셉터를 설치한 시점)에 열리고, 대기 시간 뒤에 닫힌다. 시작 대기는 실행마다 한 번이다.
- 대기 시간: 기본 3000ms. 앱이 어댑터 설정으로 바꿀 수 있다.
- 창이 열려 있을 때 온 요청은 창이 닫힐 때까지만 기다린다. 2900ms에 온 요청은 100ms 기다린다.
- 창 안에서 연결되면 기다리던 요청에 규칙을 적용한다.
- 창이 닫히면 기다리던 요청은 규칙 없이 실제 서버로 간다. 코어는 이때 로그를 남긴다(예: "Necto 미연결, 규칙 N개 대기 후 실제 서버로 진행").
- 창이 닫힌 뒤 연결되면, 이미 나간 요청은 그대로이고 연결 이후의 요청부터 요청 규칙을 적용한다. 이미 나간 요청의 응답 단계는 아래 "단계마다 연결 판정"을 따른다.
- 맞는 `enabled` 규칙이 없는 요청은 기다리지 않는다. 규칙을 끄면 대기도 사라진다.

### 중단점은 구독자가 필요하다

중단점은 연결에 더해 `intercepts.observe` 구독자가 있어야 걸린다.

- 시작 대기 창 안: 연결과 구독자를 함께 기다린다. 창이 닫힐 때까지 구독자가 없으면 그 중단점은 걸리지 않고 통과한다.
- 그 밖: 구독자가 없으면 바로 통과한다.

### 단계마다 연결 판정

연결 판정은 단계마다 따로 한다. 요청 단계(1–3단계, 6절)는 어댑터가 `beginCall`을 부를 때, 응답 단계(4–5단계)는 `receiveResponse`를 부를 때 판정한다(8절).

- 응답 단계에 연결되어 있지 않으면 응답 규칙(응답 `modify`, 응답 중단점)을 적용하지 않고 응답을 그대로 넘긴다. 요청 단계에서 규칙을 적용했어도 마찬가지다.
- 요청 단계에 연결되어 있지 않았어도 응답 단계에 연결되어 있으면 응답 규칙을 적용한다.
- 시작 대기는 요청 단계에서만 한다. 응답 단계는 연결을 기다리지 않는다.

### 연결이 끊길 때

연결이 끊기면 대기 중인 중단점은 모두 멈춘 시점의 원래 값으로 진행하고, 각각 `ended`/`disconnected`로 끝난다(구독자가 없어 이벤트는 전달되지 않을 수 있다). 멈추기 전에 적용한 규칙은 그대로 두고, 그 호출의 남은 단계(요청 중단점 뒤의 `mock`)는 적용하지 않는다. 끊긴 뒤의 요청에는 규칙을 적용하지 않는다.

### 패널 비활성화

Necto에서 이 플러그인을 Disable해도 앱은 그 사실을 알 수 없다. 앱이 연결되어 있는 한 규칙은 계속 적용된다. 다른 패널(Network 등)로 옮겨도 마찬가지다. 규칙을 멈추려면 패널에서 규칙을 끄거나(`enabled: false`) 지운 뒤 비활성화한다. 패널은 이 동작을 사용자에게 알린다.

## 3. operation

| operation id | binding | kind | timeoutMs |
|---|---|---|---|
| `rules.list` | `necto.device.network-interceptor.rules.list` v1 | once | 3000 |
| `rules.set` | `necto.device.network-interceptor.rules.set` v1 | once | 3000 |
| `rules.remove` | `necto.device.network-interceptor.rules.remove` v1 | once | 3000 |
| `intercepts.observe` | `necto.device.network-interceptor.intercepts.observe` v1 | stream | 0 |
| `intercepts.resume` | `necto.device.network-interceptor.intercepts.resume` v1 | once | 3000 |

- 입력 스키마의 모든 object는 `additionalProperties: false`로 닫혀 있다. 오타 필드는 Necto가 거부한다.
- 출력 스키마는 열려 있다.
- 값이 없으면 `null`을 보내지 않고 필드를 생략한다.
- 대기 중인 중단점을 따로 조회하는 operation은 없다. `intercepts.observe`가 구독 직후 대기 중인 중단점을 모두 먼저 보낸다.

### 입력 크기 상한

`rules.set`과 `intercepts.resume`의 입력은 UTF-8로 직렬화한 JSON이 57344바이트 이하여야 한다. 모든 플랫폼에서 같다.

- 이유: Necto Android SDK는 호스트→앱 프레임을 65536바이트(`NectoMessageSession.MAXIMUM_INBOUND_BYTES`)까지만 읽고, 더 큰 프레임을 받으면 Necto 세션을 닫는다. 세션이 닫히면 연결이 끊긴 것이라, 대기 중인 중단점이 모두 원래 값으로 진행하고 `ended`/`disconnected`로 끝난다(2절). 57344바이트는 프레임의 나머지(바인딩 이름, 요청 id 등)에 8192바이트를 남긴 값이다. iOS SDK는 호스트→앱 프레임을 32 MiB까지 읽지만, 같은 입력이 모든 플랫폼에서 같게 처리되도록 같은 상한을 쓴다. 앱→호스트 방향(출력, 이벤트)은 두 플랫폼 모두 32 MiB까지라 이 상한이 없다.
- 크기 측정: 공백 없이 직렬화하고, 비ASCII 문자와 `/`를 이스케이프하지 않은 JSON의 UTF-8 바이트 수다. 패널에서는 `new TextEncoder().encode(JSON.stringify(input)).length`와 같다.
- 패널: 보내기 전에 크기를 재고, 57344바이트를 넘으면 보내지 않고 상한을 넘었다는 메시지를 사용자에게 보여 준다.
- 코어: 57344바이트를 넘는 입력은 `INVALID_INPUT`으로 거부한다(9절). 패널 검사를 놓친 입력을 막는 두 번째 방어선이다.
- 결과: v1에서 mock 응답 바디, `replaceBody`의 바디, 중단점 바디 수정은 이 상한 안에 들어야 한다. 4절의 바디 상한 524288바이트는 앱이 보내는 바디와 코어의 바디 검사 기준이고, 패널이 보내는 바디에는 이 입력 상한이 먼저 걸린다. 더 큰 바디를 보내는 방법은 나중에 새 operation으로 더한다(더하기만 한다).
- 스키마: 입력 Body의 `data`는 `maxLength: 57344`(문자 수)다. 진짜 상한은 위 바이트 검사다.

### `rules.list`

입력은 빈 객체다. 출력은 저장된 모든 규칙을 적용 순서대로 담고, 각 규칙에 출력 전용 필드(5절)를 더한다.

```json rules.list input
{}
```

```json rules.list output
{
  "rules": [
    {
      "id": "6a0f3c5e-2b1d-4c8e-9f7a-1e2d3c4b5a69",
      "name": "프로필 목",
      "enabled": true,
      "match": { "method": "GET", "url": { "type": "glob", "value": "https://api.example.com/users/*/profile" } },
      "action": {
        "type": "mock",
        "response": {
          "status": 200,
          "headers": [{ "name": "Content-Type", "value": "application/json" }],
          "body": { "encoding": "utf8", "data": "{\"grade\":\"VIP\"}" }
        }
      },
      "hitCount": 3,
      "lastHitAtMilliseconds": 1765180800000
    },
    {
      "id": "0d9e8f7a-6b5c-4d3e-8f2a-1b0c9d8e7f6a",
      "enabled": false,
      "match": { "url": { "type": "exact", "value": "https://api.example.com/feed?page=1" } },
      "action": {
        "type": "modify",
        "target": "response",
        "operations": [{ "op": "patchJson", "patch": [{ "op": "replace", "path": "/items/0/title", "value": "바뀐 제목" }] }]
      },
      "remaining": 0,
      "hitCount": 1,
      "lastHitAtMilliseconds": 1765180900000,
      "lastError": { "reason": "bodyNotJson", "message": "response body is not JSON", "atMilliseconds": 1765180850000 }
    }
  ]
}
```

### `rules.set`

입력 `{ "rule": Rule, "index"?: integer }`. 출력 `{ "rule": Rule + 출력 전용 필드 }`.

- 같은 `id`의 규칙이 있으면 교체하고, 없으면 추가한다.
- `index`(0 이상)가 있으면 그 규칙을 결과 목록의 `index` 위치에 둔다. `index`는 결과 목록에서 그 규칙의 최종 위치다. 결과 목록의 마지막 위치보다 크면 맨 뒤다. 예: `[a, b, c]`에서 `a`를 `index: 2`로 보내면 `[b, c, a]`, 새 규칙 `d`를 `index: 1`로 보내면 `[a, d, b, c]`, 새 규칙 `d`를 `index: 9`로 보내면 `[a, b, c, d]`다.
- `index`가 없으면 기존 규칙은 제자리, 새 규칙은 맨 뒤다.
- 규칙을 교체하면 `hitCount`, `lastHitAtMilliseconds`는 유지하고 `lastError`는 지운다.
- 스키마를 통과해도 뜻이 맞지 않는 규칙은 코어가 거부한다(9절). 거부하면 저장된 규칙은 바뀌지 않는다.

```json rules.set input
{
  "rule": {
    "id": "3c2b1a09-8f7e-4d6c-9b5a-4f3e2d1c0b9a",
    "name": "유저 등급 VIP로",
    "enabled": true,
    "match": { "method": "GET", "url": { "type": "glob", "value": "https://api.example.com/users/*" } },
    "action": {
      "type": "modify",
      "target": "response",
      "operations": [
        { "op": "setStatus", "value": 200 },
        { "op": "setHeader", "name": "Cache-Control", "value": "no-store" },
        { "op": "patchJson", "patch": [{ "op": "replace", "path": "/grade", "value": "VIP" }] }
      ]
    },
    "remaining": 1
  },
  "index": 0
}
```

```json rules.set input
{
  "rule": {
    "id": "6a0f3c5e-2b1d-4c8e-9f7a-1e2d3c4b5a69",
    "name": "프로필 목",
    "enabled": true,
    "match": { "method": "GET", "url": { "type": "glob", "value": "https://api.example.com/users/*/profile" } },
    "action": {
      "type": "mock",
      "response": {
        "status": 200,
        "headers": [{ "name": "Content-Type", "value": "application/json" }],
        "body": { "encoding": "utf8", "data": "{\"grade\":\"VIP\"}" }
      }
    }
  }
}
```

```json rules.set input
{
  "rule": {
    "id": "9b8a7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d",
    "enabled": true,
    "match": { "method": "POST", "url": { "type": "exact", "value": "https://api.example.com/orders" } },
    "action": { "type": "breakpoint", "target": "request" }
  }
}
```

오타 필드(`remainig`)는 스키마가 거부한다.

```json rules.set input invalid
{
  "rule": {
    "id": "9b8a7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d",
    "enabled": true,
    "match": { "url": { "type": "glob", "value": "*" } },
    "remainig": 3,
    "action": { "type": "breakpoint", "target": "request" }
  }
}
```

```json rules.set output
{
  "rule": {
    "id": "3c2b1a09-8f7e-4d6c-9b5a-4f3e2d1c0b9a",
    "name": "유저 등급 VIP로",
    "enabled": true,
    "match": { "method": "GET", "url": { "type": "glob", "value": "https://api.example.com/users/*" } },
    "action": {
      "type": "modify",
      "target": "response",
      "operations": [
        { "op": "setStatus", "value": 200 },
        { "op": "setHeader", "name": "Cache-Control", "value": "no-store" },
        { "op": "patchJson", "patch": [{ "op": "replace", "path": "/grade", "value": "VIP" }] }
      ]
    },
    "remaining": 1,
    "hitCount": 0
  }
}
```

### `rules.remove`

입력 `{ "id": string }`. 출력 `{ "removed": boolean }`. 없는 `id`는 에러가 아니라 `removed: false`다.

```json rules.remove input
{ "id": "3c2b1a09-8f7e-4d6c-9b5a-4f3e2d1c0b9a" }
```

```json rules.remove output
{ "removed": true }
```

### `intercepts.observe`, `intercepts.resume`

입출력은 7절에 있다.

## 4. 공통 형식

### Headers

```
Headers = [{ "name": string, "value": string }]
```

- 배열이다. 같은 이름이 여러 번 나올 수 있다(`Set-Cookie`).
- `name`은 1자 이상이다.
- 이름 비교는 대소문자를 구분하지 않는다. 순서와 원래 대소문자는 보존한다.

패널이 보내는 헤더(`setHeader`의 `name`·`value`, mock 응답의 `headers`, resume 수정의 `headers`)는 다음을 지켜야 한다. 어기면 코어가 `INVALID_INPUT`으로 거부한다(9절).

- `name`: RFC 9110 token이다. 문자는 `A-Z a-z 0-9`와 ``! # $ % & ' * + - . ^ _ ` | ~``만 쓴다.
- `value`: 보이는 ASCII 문자(0x21–0x7E)와 SP(0x20), HTAB(0x09)만 쓴다. CR, LF, NUL, 그 밖의 제어 문자, 비ASCII 문자는 쓸 수 없다.

나중에 허용 범위를 넓히는 것은 거부하던 입력을 받는 것이라 더하기에 해당한다. 앱이 보내는 헤더(이벤트, `rules.*` 출력)는 이 제한을 받지 않는다. 이벤트의 헤더는 클라이언트가 가진 값 그대로다.

### Body

```
Body = { "encoding": "utf8" | "base64", "data": string, "byteCount"?: integer, "isTruncated"?: boolean }
```

- 바디는 앱 코드가 보는 디코딩된 바이트다. `Content-Encoding`(gzip 등) 압축을 푼 뒤의 바이트다.
- `encoding`: 앱은 보내는 바이트가 유효한 UTF-8이면 `utf8`, 아니면 `base64`로 보낸다. 패널은 둘 중 어느 것으로도 보낼 수 있다.
- 상한: 524288바이트(512 KiB, 디코딩된 원본 바이트 기준). 더 크면 앱은 앞 524288바이트만 보내고 `isTruncated: true`로 표시한다. 패널이 보내는 바디는 이보다 작은 입력 크기 상한(3절)에 먼저 걸린다.
- 잘린 바디의 `encoding`: 앱은 실제로 보내는 바이트로 고른다. 잘린 앞부분이 다중 바이트 UTF-8 문자 중간에서 끝나면, 끝의 불완전한 바이트(최대 3바이트)를 떼어 낸 뒤 UTF-8 유효성을 본다. 유효하면 떼어 낸 바이트를 뺀 앞부분을 `utf8`로 보낸다. 유효하지 않으면 앞 524288바이트를 그대로 `base64`로 보낸다. 어느 쪽이든 `isTruncated`는 `true`이고, `byteCount`는 아래 정의를 따른다.
- `byteCount`: 잘리지 않았으면 원본 바디 전체의 바이트 수다. 잘렸으면(`isTruncated: true`) 하한이다: 어댑터가 디코딩된 전체 크기를 미리 알면(압축되지 않은 응답의 `Content-Length`, OkHttp `RequestBody.contentLength()`, iOS `httpBody` 길이) 그 값, 모르면 읽은 바이트 수(524289)다. 어느 쪽이든 `data`의 바이트 수보다 크다. 패널은 `isTruncated: true`이면 `byteCount`를 'N바이트 이상'으로 보여 준다.
- 바디가 없으면 `body`를 생략한다. 빈 바디(0바이트)는 `data: ""`다. 앱이 보내는 이벤트에서는 `byteCount: 0`도 함께 둔다(아래 표).

`byteCount`와 `isTruncated`가 있는 곳은 정해져 있다.

| 바디 | `byteCount`, `isTruncated` |
|---|---|
| 앱이 `intercepts.observe` 이벤트에 담은 `request.body`, `response.body` | 반드시 있다 |
| 규칙에 저장된 바디(mock `response.body`, `replaceBody`의 `body`), `rules.*` 출력 포함 | 없다 |
| 패널이 보내는 바디(`rules.set`, `intercepts.resume`) | 보내도 되고, 앱은 무시한다. 앱은 `data`로 다시 센다 |

어댑터는 바디를 바꿔 넘길 때 `Content-Length`를 새 바이트 수에 맞춘다. 압축을 푼 바디를 다시 넘길 때는 `Content-Encoding`을 정리해, 앱 코드가 받은 바이트와 헤더가 맞게 한다.

### Request

```
Request = { "method": string, "url": string, "headers": Headers, "body"?: Body, "bodyUnavailable"?: string }
```

- `method`: HTTP 메서드. 소문자가 없는 RFC 9110 token(`A-Z`, `0-9`, token 기호)이다.
- `url`: 요청 URL 전체 문자열(scheme, host, port, path, query). 앱이 보내는 `url`은 아래 정규형이다.

### URL 정규형

어댑터는 `Request.url`을 이 정규형으로 보고하고, 코어는 이 정규형으로 매칭한다(5절 "URL 매칭"). HTTP 클라이언트마다 URL 문자열을 다르게 직렬화해도 같은 규칙이 같게 맞게 하기 위해서다.

1. scheme과 host는 소문자로 바꾼다.
2. 기본 포트는 뺀다: `http`의 80, `https`의 443. 그 밖의 포트는 남긴다.
3. 경로가 비어 있으면 `/`로 둔다.
4. fragment(`#`부터 끝까지)는 뺀다.
5. 퍼센트 인코딩은 RFC 3986 §6.2.2로 정규화한다. 비예약 문자(`A-Z a-z 0-9 - . _ ~`)를 인코딩한 `%XX`는 그 문자로 디코딩하고, 나머지 `%XX`의 16진 숫자는 대문자로 바꾼다.
6. 그 밖은 클라이언트가 서버로 보낼 바이트 그대로 둔다. 쿼리 순서, `+`, 빈 쿼리(`?`로 끝남), 경로의 `.`·`..` 세그먼트, 경로의 대소문자를 바꾸지 않는다.

| 클라이언트의 URL | 정규형 |
|---|---|
| `HTTPS://API.Example.com:443/users?id=1#top` | `https://api.example.com/users?id=1` |
| `http://example.com` | `http://example.com/` |
| `https://example.com:8443/a%7eb/%2fc?q=%e2%82%ac` | `https://example.com:8443/a~b/%2Fc?q=%E2%82%AC` |
| `https://example.com/search?q=a+b&lang=ko` | `https://example.com/search?q=a+b&lang=ko` (그대로) |

### Response

```
Response = { "status": integer, "headers": Headers, "body"?: Body, "bodyUnavailable"?: string }
```

`status`의 범위는 방향에 따라 다르다.

- 앱이 보내는 값(이벤트, `rules.*` 출력): 범위 없는 정수. 서버는 999 같은 비표준 코드를 보낼 수 있다.
- 패널이 보내는 값(mock 응답, resume 응답 수정): 100 이상 999 이하 정수. 스키마가 검사한다.
- `setStatus`의 `value`도 100 이상 999 이하 정수다. 스키마는 이 필드의 타입을 검사하지 않고, 코어가 검사한다(9절).

### `bodyUnavailable`

앱이 보내는 이벤트의 Request·Response에만 있다. 바디가 있지만 읽지 않았거나 읽을 수 없다는 뜻이다. `body` 생략(바디 없음)과 구분한다.

| 값 | 뜻 |
|---|---|
| `streamingBody` | 스트리밍 바디라 읽지 않았다. 응답: `Content-Type: text/event-stream`, 프로토콜 업그레이드(`101`). 요청: OkHttp `RequestBody`의 `isDuplex()` 또는 `isOneShot()`이 `true`인 바디 |
| `notReadable` | 어댑터가 바디를 볼 수 없다. 예: URLSession 업로드 태스크(파일·스트림에서 올리는 바디)는 바디가 `URLProtocol`에 전달되지 않는다. 응답의 `Content-Encoding`을 어댑터가 풀 수 없거나, 다 읽은 바디가 그 인코딩으로 풀리지 않는다 |

iOS `URLProtocol`에서 요청의 `httpBodyStream`은 스트리밍 바디가 아니다. 다른 바디와 같이 상한까지 읽는다(7절 "바디를 읽을 수 없는 경우").

값은 나중에 늘 수 있다. 모르는 값은 그대로 보여 준다.

## 5. 규칙

```
Rule = {
  "id": string, "name"?: string, "enabled": boolean,
  "match": { "method"?: string, "url": { "type": "glob" | "exact", "value": string } },
  "action": Action,
  "remaining"?: integer
}
```

| 필드 | 필수 | 설명 |
|---|---|---|
| `id` | 예 | 패널이 만드는 UUID 문자열(1–128자). `rules.set`은 같은 `id`면 교체, 없으면 추가 |
| `name` | 아니오 | 표시용(200자 이하) |
| `enabled` | 예 | `false`면 매칭하지 않는다. 시작 대기도 하지 않는다 |
| `match.method` | 아니오 | HTTP 메서드. 소문자가 없는 RFC 9110 token(`A-Z`, `0-9`, token 기호), 1–32자. 생략하면 모든 메서드. 요청 메서드와 정확히 같아야 맞는다 |
| `match.url` | 예 | `type`과 `value`(1자 이상). 아래 URL 매칭 |
| `action` | 예 | 태그 유니온. 아래 action |
| `remaining` | 아니오 | 남은 적용 횟수. 생략하면 무제한 |

### `remaining`

- 패널 입력: 1 이상. 0은 스키마가 거부한다.
- 앱 출력: 0 이상. `remaining`은 `hitCount`가 오를 때만 1 줄고, 그 밖에는 줄지 않는다(6절 "적중과 `remaining`"). 적중으로 `remaining`이 0이 되면 앱은 그 규칙을 `enabled: false`, `remaining: 0`으로 바꾸고 목록에 남긴다.
- 다 쓴 규칙을 다시 켜려면 패널은 `rules.set`에 `enabled: true`와 함께 `remaining`을 1 이상으로 보내거나 생략한다(생략하면 무제한). `remaining: 0`을 그대로 돌려보내면 거부된다.

### 출력 전용 필드

앱이 `rules.list`, `rules.set` 출력에서 더한다. 패널은 `rules.set` 입력에 넣지 않는다(입력 스키마가 거부한다).

| 필드 | 필수 | 설명 |
|---|---|---|
| `hitCount` | 예 | 적용 횟수(0 이상). 6절 적중 |
| `lastHitAtMilliseconds` | 아니오 | 마지막 적용 시각(Unix epoch 밀리초) |
| `lastError` | 아니오 | 마지막 적용 실패. `{ "reason": string, "message": string, "atMilliseconds": integer }` |

### URL 매칭

비교 대상은 앱 코드가 만든 요청 URL을 4절 "URL 정규형"으로 바꾼 전체 문자열(scheme, host, port, path, query 포함)이다. 대소문자를 구분한다. `exact`·`glob`의 `value`는 이 정규형에 맞춰 쓴다(예: host는 소문자, `https`의 `:443`은 쓰지 않음). 코어는 `value`를 정규화하지 않고 그대로 비교한다.

- `exact`: 문자열 전체가 `value`와 같아야 맞는다.
- `glob`: `value` 전체가 URL 전체와 맞아야 한다(부분 일치 아님).
  - `*`: `/`를 포함한 아무 문자 0개 이상.
  - `?`: 유니코드 코드 포인트 하나. UTF-16 서로게이트 쌍으로 쓰는 문자(예: 이모지)도 하나로 센다.
  - `\`: 다음 문자 하나를 그대로 비교한다(`\*`는 문자 `*`, `\\`는 문자 `\`, `\?`는 문자 `?`).
  - 그 밖의 문자는 그대로 비교한다.
  - `*` 하나는 모든 요청에 맞는다.
  - `\`로 끝나는 `value`는 잘못된 glob이고, `rules.set`이 거부한다.

### action

`type`으로 구분하는 태그 유니온이다. 패널 입력의 `type`은 `mock`, `modify`, `breakpoint` 중 하나다. 앱 출력의 `type`에는 나중에 값이 더해질 수 있다.

| `type` | 필드 | 동작 |
|---|---|---|
| `mock` | `response`: MockResponse (필수) | 서버에 보내지 않고 이 응답을 돌려준다. 요청 단계에서 동작한다 |
| `modify` | `target`: `"request"` \| `"response"` (필수), `operations`: [Operation] (필수, 1개 이상) | 대상 값에 operation을 순서대로 적용한다 |
| `breakpoint` | `target`: `"request"` \| `"response"` (필수) | 대상 단계에서 멈추고 패널의 resume을 기다린다(7절) |

`mock`의 응답:

```
MockResponse = { "status": integer, "headers"?: Headers, "body"?: Body }
```

`status`는 100–999다. `headers`를 생략하면 헤더 없음, `body`를 생략하면 바디 없음이다. 어댑터는 `body`에 맞게 `Content-Length`를 붙인다.

### Operation

`op`으로 구분하는 태그 유니온이다. 패널 입력의 `op`는 아래 다섯 중 하나다.

| `op` | 필드 | 대상 | 동작 |
|---|---|---|---|
| `setStatus` | `value`: integer(100–999) | response만 | 상태 코드를 교체한다 |
| `setHeader` | `name`, `value`: string | request, response | 같은 이름(대소문자 무시) 헤더를 모두 지우고 하나로 설정한다 |
| `removeHeader` | `name` | request, response | 같은 이름(대소문자 무시) 헤더를 모두 지운다 |
| `replaceBody` | `body`: Body | request, response | 바디 전체를 교체한다. 바디 내용을 읽지 않는다 |
| `patchJson` | `patch`: [RFC 6902 operation] | request, response | 바디를 UTF-8 JSON으로 읽어 패치를 적용하고 다시 직렬화한다 |

RFC 6902 operation은 `{ "op": "add" | "remove" | "replace" | "move" | "copy" | "test", "path": string, "from"?: string, "value"?: any }`이다. `from`은 `move`, `copy`에, `value`는 `add`, `replace`, `test`에 쓴다.

### 원자성과 `lastError.reason`

한 규칙의 operation은 원자적으로 적용한다. 하나라도 실패하면 그 규칙은 그 호출에 아무것도 적용하지 않고, `hitCount`를 올리지 않으며, `remaining`을 소비하지 않고(예약을 푼다, 6절), `enabled`를 바꾸지 않으며, `lastError`에 사유를 남긴다. 다음 규칙의 처리는 계속한다.

| `lastError.reason` | 뜻 |
|---|---|
| `bodyTooLarge` | 바디 내용이 필요한데 바디가 524288바이트를 넘어 잘렸다 |
| `bodyNotJson` | `patchJson` 대상 바디가 없거나 UTF-8 JSON이 아니다 |
| `patchFailed` | 패치 경로가 없거나 `test`가 실패했다 |
| `streamingBody` | 바디 내용이 필요한데 스트리밍 바디라 읽지 않았다 |
| `bodyNotReadable` | 바디 내용이 필요한데 어댑터가 바디를 볼 수 없다(`bodyUnavailable: "notReadable"`) |
| `unsupportedOperation` | 이 앱 버전이 모르거나 형식이 맞지 않는 operation이 있다. 규칙은 적용하지 않는다 |
| `unsupportedAction` | 이 앱 버전이 모르는 `action.type`이거나, 저장된 `mock` 응답을 쓸 수 없다(다른 앱 버전이 저장한 형식이 맞지 않음). 규칙은 적용하지 않고 `remaining`을 소비하지 않는다 |

값은 나중에 늘 수 있다. 패널은 모르는 값을 그대로 보여 주고, `message`(사람이 읽는 설명)를 함께 보여 준다. `atMilliseconds`는 실패 시각(Unix epoch 밀리초)이다.

## 6. 호출 단위, 적용 순서, 적중

### 호출 단위

규칙은 앱 코드가 낸 호출 한 번에 적용한다.

- 매칭 대상은 앱 코드가 만든 요청이다. 리다이렉트 홉마다 다시 매칭하지 않는다.
- 응답 `modify`와 응답 중단점은 리다이렉트를 따라간 뒤 앱이 받는 최종 응답에 적용한다. 클라이언트가 리다이렉트를 따르지 않게 설정되어 앱이 3xx를 받으면 그 3xx가 최종 응답이다.
- 헤더는 앱 코드가 설정한 헤더다. 네트워크 계층이 나중에 붙이는 헤더(`Host`, `Accept-Encoding`, `Content-Length`, 쿠키 저장소의 `Cookie`)는 보이지 않고 바꿀 수 없다.
- 클라이언트의 자동 재시도와 인증 재요청은 같은 호출 안의 일이다. 다시 매칭하지 않는다.
- 어댑터 위치: OkHttp는 application interceptor, Ktor는 `HttpSend` 앞 단계 플러그인, URLSession은 `URLProtocol`.

### 한 호출에 한 번

한 호출이 어댑터 두 개를 지나가도 규칙은 한 번만 적용한다. 다른 어댑터를 감쌀 수 있는 것은 Ktor 어댑터뿐이다(Ktor OkHttp 엔진에 OkHttp 어댑터가 붙은 경우, Ktor Darwin 엔진과 URLSession 어댑터를 함께 쓰는 경우).

- 바깥쪽 Ktor 어댑터가 규칙을 적용한다.
- 안쪽 OkHttp·URLSession 어댑터는 그 호출을 표식으로 알아보고 코어를 거치지 않고 그대로 통과시킨다.
- 표식은 서버로 나가지 않는다. 헤더를 표식으로 쓰면 안쪽 어댑터가 지운다.

표식은 헤더 `X-Necto-Interceptor-Pass`다. 값은 호출마다 새로 만든 토큰이고, 암호학적으로 안전한 난수 128비트를 소문자 16진수 32자로 쓴 것이다.

- 토큰은 그 호출의 `endCall`까지 유효하고, 그 사이 여러 번 확인할 수 있다. 같은 호출 안의 리다이렉트와 재시도가 모두 통과해야 하기 때문이다.
- 안쪽 어댑터는 이 헤더를 늘 지운다. 서버로 나가지 않는다. 토큰이 유효하면 코어를 거치지 않고 그대로 통과시키고, 유효하지 않거나 값이 이상하면 표식이 없는 보통 호출로 처리한다.
- 바깥 Ktor 어댑터는 엔진 체인에 안쪽 어댑터가 있을 때만 이 헤더를 붙인다. 안쪽 어댑터가 없으면 헤더를 붙이지 않는다.
- Ktor OkHttp 엔진은 `preconfigured`의 인터셉터와 엔진 `config { }` 블록이 만드는 인터셉터 중 안쪽 어댑터가 있는지 본다. `config`는 Ktor 내부 속성(`OkHttpConfig.config`)이라 리플렉션으로 읽는다. 읽지 못하면 안쪽 어댑터가 없다고 보고 헤더를 붙이지 않는다.
- Ktor Darwin 엔진과 URLSession 어댑터의 감지 규칙은 URLSession 어댑터(#8)에서 정해 이 문서에 더한다. 그 전에는 Darwin 엔진에 헤더를 붙이지 않는다.

안쪽 어댑터가 표식을 알아보지 못하면 한 호출에 규칙이 두 번 적용된다(`modify` 두 번, 중단점 두 번, `remaining` 두 번 소비).

### 적용 순서

여러 규칙이 같은 호출에 맞을 때 규칙 목록 순서(`rules.list` 순서)대로 다음 단계를 밟는다.

1. 요청 `modify`: 맞는 규칙을 모두 순서대로 적용한다.
2. 요청 `breakpoint`: 맞는 첫 규칙에서 멈춘다. 패널에는 1을 적용한 값이 보인다.
3. `mock`: 맞는 첫 규칙이 있으면 서버에 보내지 않고 그 응답을 쓴다. 없으면 실제 요청을 보낸다.
4. 응답 `modify`: 맞는 규칙을 모두 순서대로 적용한다. 목 응답에도 적용한다.
5. 응답 `breakpoint`: 맞는 첫 규칙에서 멈춘다.

매칭은 앱 코드가 만든 원래 요청 값으로 한다. 1단계나 요청 중단점에서 URL·메서드가 바뀌어도 뒤 단계의 매칭은 원래 값 기준이다. 규칙이 서로의 매칭을 바꾸지 않는다.

2단계에서 `abort`되면 3–5단계는 없다. 1단계에서 원자성 실패한 규칙은 건너뛰고 다음 규칙으로 간다.

### 적중과 `remaining`

`hitCount`는 규칙이 실제로 효과를 냈을 때만 올린다.

- `mock`, `modify`: 적용됐을 때.
- `breakpoint`: 실제로 멈췄을 때. 멈춘 뒤 `abort`, `timeout`, `cancelled`, `disconnected`로 끝나도 센다.

세지 않는 경우:

- 구독자가 없어 통과한 중단점.
- 시작 대기 창이 닫혀 규칙 없이 진행한 요청.
- 원자성 실패.
- 단계에서 첫 규칙만 쓰는 경우(2, 3, 5단계)에 쓰이지 않은 나머지 규칙.

`remaining`은 `hitCount`가 오를 때 정확히 1 소비되고, 그 밖에는 소비되지 않는다.

- 예약: 규칙이 효과를 내려는 순간 코어는 `remaining` 1을 원자적으로 예약한다. `mock`·`modify`는 적용할 때, `breakpoint`는 구독자를 확인해 실제로 멈추기로 정해졌을 때 예약한다. `remaining: 1`인 규칙에 호출 여러 개가 동시에 맞으면 정확히 한 호출만 예약을 얻는다. 예약을 얻지 못한 호출에서는 그 규칙이 맞지 않은 것으로 보고 다음 규칙으로 간다.
- 예약하지 않음: 구독자가 없어 통과하는 중단점, 시작 대기 창이 닫혀 규칙 없이 진행한 요청, 앞선 규칙이 쓰여 2·3·5단계에서 쓰이지 않은 규칙은 예약 시점에 이르지 않으므로 예약하지 않는다. `remaining`은 그대로다.
- 소비: 예약한 호출에서 적중(`hitCount` 증가)이 일어나면 예약한 1을 소비한다.
- 해제: 예약한 뒤 적중이 되지 않은 결과는 예약을 풀어 `remaining`을 그대로 둔다. 원자성 실패가 여기에 든다.
- `enabled`: 소비된 적중으로 `remaining`이 0이 될 때만 `false`가 된다(5절). 풀린 예약은 `enabled`를 바꾸지 않는다. 예: `remaining: 1`인 규칙이 `bodyNotJson`으로 실패하면 `enabled: true`, `remaining: 1` 그대로이고 `lastError`만 남는다.
- `remaining`을 생략한 규칙(무제한)은 예약·소비가 없다.

## 7. 중단점

### `intercepts.observe`

입력은 빈 객체다. 출력은 이벤트 스트림이고, 이벤트는 `type`으로 구분한다.

- 구독 직후 대기 중인 중단점을 모두 `paused`로 먼저 보낸다.
- 구독자가 여럿이면 모두에게 같은 이벤트를 보낸다.
- 모르는 `type`은 무시한다. 이벤트 종류는 나중에 늘 수 있다.

```
paused = { "type": "paused", "intercept": {
  "id": string, "ruleId": string, "target": "request" | "response",
  "pausedAtMilliseconds": integer, "deadlineAtMilliseconds": integer, "remainingMilliseconds": integer,
  "request": Request, "response"?: Response
} }
ended = { "type": "ended", "interceptId": string, "reason": string }
```

- `intercept.id`: 이 중단점의 id. resume의 `interceptId`로 쓴다.
- `request`: 늘 있다. `target`이 `request`면 요청 `modify`를 적용한 값이다. `target`이 `response`면 요청 단계 처리(요청 `modify`, 요청 중단점 수정)를 마친 최종 요청이다. 실제 응답이면 서버로 보낸 요청이고, `mock` 응답이면 서버로 보내지 않은 요청이다.
- `response`: `target`이 `response`일 때만 있다. 응답 `modify`를 적용한 값이다.
- `pausedAtMilliseconds`, `deadlineAtMilliseconds`: 멈춘 시각과 타임아웃 시각(Unix epoch 밀리초).
- `remainingMilliseconds`: 앱이 이 이벤트를 보낼 때 기기 시계로 잰 남은 시간(`deadlineAtMilliseconds − 보낸 시각`, 0 이상). 구독 직후 다시 보내는 `paused`도 보낼 때 다시 잰다.

`ended.reason`:

| 값 | 뜻 |
|---|---|
| `resumed` | `continue`로 진행했다 |
| `aborted` | `abort`로 실패 처리했다 |
| `timeout` | 타임아웃이 지나 원래 값으로 진행했다 |
| `cancelled` | 앱 쪽에서 호출이 취소됐다(클라이언트 타임아웃 포함) |
| `disconnected` | Necto 연결이 끊겨 원래 값으로 진행했다 |

값은 나중에 늘 수 있다. 모르는 값은 그대로 보여 준다.

```json intercepts.observe input
{}
```

```json intercepts.observe output
{
  "type": "paused",
  "intercept": {
    "id": "c4d3e2f1-a0b9-4c8d-8e7f-6a5b4c3d2e1f",
    "ruleId": "9b8a7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d",
    "target": "request",
    "pausedAtMilliseconds": 1765180800000,
    "deadlineAtMilliseconds": 1765180830000,
    "remainingMilliseconds": 30000,
    "request": {
      "method": "POST",
      "url": "https://api.example.com/orders",
      "headers": [
        { "name": "Content-Type", "value": "application/json" },
        { "name": "Authorization", "value": "Bearer abc" }
      ],
      "body": { "encoding": "utf8", "data": "{\"itemId\":42,\"count\":1}", "byteCount": 23, "isTruncated": false }
    }
  }
}
```

```json intercepts.observe output
{
  "type": "paused",
  "intercept": {
    "id": "e1f2a3b4-c5d6-4e7f-8a9b-0c1d2e3f4a5b",
    "ruleId": "1a2b3c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d",
    "target": "response",
    "pausedAtMilliseconds": 1765180800000,
    "deadlineAtMilliseconds": 1765180830000,
    "remainingMilliseconds": 30000,
    "request": { "method": "GET", "url": "https://api.example.com/events", "headers": [] },
    "response": {
      "status": 200,
      "headers": [{ "name": "Content-Type", "value": "text/event-stream" }],
      "bodyUnavailable": "streamingBody"
    }
  }
}
```

```json intercepts.observe output
{ "type": "ended", "interceptId": "c4d3e2f1-a0b9-4c8d-8e7f-6a5b4c3d2e1f", "reason": "resumed" }
```

### `intercepts.resume`

입력:

```
{ "interceptId": string, "action": "continue" | "abort", "request"?: RequestEdit, "response"?: ResponseEdit }
RequestEdit  = { "method"?: string, "url"?: string, "headers"?: Headers, "body"?: Body }
ResponseEdit = { "status"?: integer, "headers"?: Headers, "body"?: Body }
```

- `continue`, 수정 필드 없음: 멈춘 값 그대로 진행한다.
- `continue`, `request`(`target`이 `request`일 때) 또는 `response`(`target`이 `response`일 때): 그 값으로 바꿔 진행한다. 생략한 항목은 멈춘 값을 유지한다. `headers`를 보내면 헤더 전체를 그 배열로 교체한다.
- `ResponseEdit.status`는 100–999다.
- `RequestEdit.method`는 소문자가 없는 RFC 9110 token(`A-Z`, `0-9`, 4절 token 기호)이다. `RequestEdit.url`은 파싱되는 절대 `http`·`https` URL이다.
- `headers`는 4절 Headers의 패널 입력 제한을 따른다. `body`의 `data`는 `encoding`과 맞아야 하고(`base64`는 디코딩되어야 한다), 디코딩한 바이트(`utf8`은 UTF-8 인코딩 바이트)가 524288바이트 이하여야 한다. 입력 전체는 3절 입력 크기 상한(57344바이트) 이하다.
- `body`는 멈춘 값의 바디가 잘리지 않았고(`isTruncated: false`) `bodyUnavailable`이 없을 때만 보낼 수 있다. 그 밖에 `body`를 보내면 코어가 거부한다. 헤더·상태·메서드·URL은 언제나 바꿀 수 있다.
- `target`과 맞지 않는 수정 필드(`target`이 `request`인데 `response`를 보냄)는 코어가 거부한다.
- `abort`: 호출을 실패로 끝낸다. 수정 필드는 쓰지 않는다. 앱 코드가 받는 실패는 아래 표와 같고, 메시지에 network-interceptor가 중단했다고 적는다.

| 어댑터 | `abort` 실패 |
|---|---|
| OkHttp | `IOException` |
| URLSession | `URLError.cancelled` |
| Ktor | `NetworkInterceptorAbortedException`(`kotlinx.io.IOException` 하위) |

거부된 resume은 중단점을 끝내지 않는다. 중단점은 계속 기다린다.

출력 `{ "resumed": boolean, "reason"?: string }`:

- `resumed: true`: 이 resume이 적용됐다.
- `resumed: false`: 적용되지 않았다. 에러가 아니다. `reason`:
  - `notFound`: 그런 `interceptId`가 없다.
  - `alreadyEnded`: 이미 끝났다(타임아웃, 다른 패널의 resume 등). 패널은 "이미 끝남"을 보여 준다.
- 여러 패널이 같은 중단점을 resume하면 처음 것만 적용되고, 나머지는 `alreadyEnded`를 받는다.
- `reason` 값은 나중에 늘 수 있다.

```json intercepts.resume input
{
  "interceptId": "c4d3e2f1-a0b9-4c8d-8e7f-6a5b4c3d2e1f",
  "action": "continue",
  "request": {
    "headers": [{ "name": "Content-Type", "value": "application/json" }],
    "body": { "encoding": "utf8", "data": "{\"itemId\":42,\"count\":3}" }
  }
}
```

```json intercepts.resume input
{
  "interceptId": "e1f2a3b4-c5d6-4e7f-8a9b-0c1d2e3f4a5b",
  "action": "continue",
  "response": { "status": 503 }
}
```

```json intercepts.resume input
{ "interceptId": "c4d3e2f1-a0b9-4c8d-8e7f-6a5b4c3d2e1f", "action": "abort" }
```

`continue`, `abort` 밖의 `action`은 스키마가 거부한다.

```json intercepts.resume input invalid
{ "interceptId": "c4d3e2f1-a0b9-4c8d-8e7f-6a5b4c3d2e1f", "action": "skip" }
```

```json intercepts.resume output
{ "resumed": true }
```

```json intercepts.resume output
{ "resumed": false, "reason": "alreadyEnded" }
```

### 타임아웃

- 앱 쪽 기본 30000ms. 앱이 어댑터 설정으로 바꿀 수 있다. URLSession `timeoutIntervalForRequest` 기본값(60초)보다 짧아 클라이언트 타임아웃보다 먼저 끝난다.
- 지나면 멈춘 시점의 원래 값으로 진행하고 `ended`/`timeout`을 보낸다.
- 패널은 `remainingMilliseconds`를 이벤트를 받은 때부터 줄여 보여 준다. `deadlineAtMilliseconds`를 Mac 시계와 직접 비교하지 않는다.

### 바디를 읽을 수 없는 경우

- 바디 내용이 필요한 것은 `patchJson`과 중단점의 바디 표시·수정뿐이다. `setStatus`, `setHeader`, `removeHeader`, `replaceBody`는 바디 크기와 관계없이 적용한다.
- 어댑터는 코어가 바디를 요청할 때(`needBody`, 8절)만 최대 524288 + 1바이트까지 버퍼링한다. 상한을 넘으면 바디를 그대로 넘길 때 읽은 앞부분과 나머지를 이어 원래 바디 전체를 넘긴다. 잘린 미리보기를 대신 넘기지 않는다.
- 스트리밍 바디(4절 `bodyUnavailable`의 `streamingBody`: `text/event-stream` 응답, 프로토콜 업그레이드 `101`, OkHttp의 duplex·one-shot 요청 바디)는 읽지 않는다. 그 호출에서 바디 내용이 필요한 operation은 `streamingBody`로 실패한다(원자성 규칙대로).
- 어댑터가 볼 수 없는 바디(`notReadable`, 예: URLSession 업로드 태스크)에서는 바디 내용이 필요한 operation이 `bodyNotReadable`로 실패한다(원자성 규칙대로).
- iOS `URLProtocol`에서 요청의 `httpBodyStream`은 다른 바디와 같이 상한까지 읽는다. 상한을 넘으면 읽은 앞부분과 나머지 스트림을 이어 원래 바디 전체를 보낸다.
- 중단점에서 바디가 잘렸으면 `body`는 앞부분 미리보기(`isTruncated: true`)다. 스트리밍이거나 볼 수 없으면 `body`를 생략하고 `bodyUnavailable`에 `streamingBody` 또는 `notReadable`을 둔다. 어느 경우든 그 중단점의 바디는 수정할 수 없고, 헤더·상태·메서드·URL은 수정할 수 있다.

## 8. 코어와 어댑터

### 책임

- **코어**: 앱에 하나. 규칙 저장소(디스크 저장 포함), 적용 조건(연결, 시작 대기), 매칭, 규칙 적용, 중단점 대기열, `rules.*`·`intercepts.*` 핸들러, Necto 등록을 가진다.
- **어댑터**: HTTP 클라이언트의 호출을 코어에 넘기고, 코어가 정한 결과(그대로, 변경, 목, 중단 후 재개, 실패)를 클라이언트에 돌려준다. 규칙을 직접 해석하지 않는다. `Content-Length`·`Content-Encoding` 정리, 바디 버퍼링, `abort` 실패 생성, 한 호출 한 번 표식은 어댑터가 한다.

### 플랫폼별 코어

| 앱 | 코어 | 붙는 어댑터 |
|---|---|---|
| Android | Kotlin 코어 | OkHttp, Ktor |
| 순수 Swift iOS | Swift 코어 | URLSession |
| KMP iOS | Kotlin 코어(Swift로 export) | Ktor(Darwin 엔진), Swift URLSession |

KMP iOS 앱에서는 Kotlin 코어가 원본이다. Swift URLSession 어댑터도 그 코어에 붙으므로 한 iOS 앱에서 URLSession과 Ktor를 함께 써도 등록·규칙·중단점은 하나다.

### 어댑터↔코어 인터페이스

언어 중립 의사 시그니처다. 헤더는 4절 Headers, `url`은 4절 URL 정규형이다. 어댑터는 먼저 헤드(바디를 뺀 값)만 넘기고, 코어가 바디를 요청할 때만 바디를 버퍼링해 넘긴다. Swift URLSession 어댑터는 이 인터페이스에만 의존해 Swift 코어와 Kotlin 코어(Swift로 export된 것) 어느 쪽에도 붙는다.

```
beginCall(callId, head: RequestHead) -> RequestStep                 // 시작 대기·요청 중단점 동안 suspend 가능
provideRequestBody(callId, body: CapturedBody) -> RequestDecision    // 요청 중단점 동안 suspend 가능
receiveResponse(callId, head: ResponseHead) -> ResponseStep         // 응답 중단점 동안 suspend 가능
provideResponseBody(callId, body: CapturedBody) -> ResponseDecision  // 응답 중단점 동안 suspend 가능
provideResponseBodyUnavailable(callId, presence: notReadable) -> ResponseDecision  // needBody 뒤 바디를 볼 수 없을 때. 응답 중단점 동안 suspend 가능
endCall(callId, outcome: completed | failed | cancelled)            // 모든 종료 경로에서 정확히 한 번

RequestHead  = { method, url, headers, body: BodyPresence }
ResponseHead = { status, headers, body: BodyPresence }
BodyPresence = none | readable | streaming | notReadable
CapturedBody = { bytes, byteCount, isTruncated }      // bytes: 앞 최대 524288바이트. byteCount: 4절 정의(잘렸으면 하한)
RequestStep  = needBody | RequestDecision
ResponseStep = needBody | ResponseDecision
RequestDecision  = proceed(head, body: BodyChoice) | respond(response: { status, headers, bytes? }) | fail(abortReason)
ResponseDecision = deliver(head, body: BodyChoice) | fail(abortReason)
BodyChoice = unchanged | replaced(bytes) | none
```

- `callId`: 어댑터가 호출마다 만드는 고유 값. 한 호출의 함수는 모두 같은 `callId`를 쓴다.
- `BodyPresence`: 바디가 없으면 `none`, 읽을 수 있으면 `readable`, 스트리밍 바디면 `streaming`, 어댑터가 볼 수 없으면 `notReadable`이다(4절 `bodyUnavailable`, 7절 "바디를 읽을 수 없는 경우"). iOS `httpBodyStream` 요청 바디는 `readable`이다.
- `beginCall`: 어댑터는 앱 코드가 만든 요청의 헤드를 넘긴다. 코어는 결정(`RequestDecision`)이나 `needBody`를 돌려준다.
- `receiveResponse`: 어댑터는 앱이 받을 최종 응답의 헤드를 넘긴다. 코어는 결정(`ResponseDecision`)이나 `needBody`를 돌려준다.
- `needBody`: 어댑터는 바디를 최대 524288 + 1바이트까지 버퍼링하고, 앞 524288바이트와 4절 `byteCount`, 잘림 여부를 `provideRequestBody`·`provideResponseBody`로 넘긴다. 이 함수가 결정을 돌려준다. 코어는 이 바이트로 이벤트의 Body(4절)를 만든다.
- `provideResponseBodyUnavailable`: 응답 `needBody`를 받아 바디를 읽었지만 보여 줄 수 없을 때(예: `Content-Encoding: gzip`인데 바디가 gzip이 아니다) `provideResponseBody` 대신 부른다. 코어는 그 바디를 처음부터 `notReadable`이었던 것처럼 다룬다: 바디 내용이 필요한 operation은 `bodyNotReadable`로 실패하고, 중단점은 바디 없이 `bodyUnavailable: "notReadable"`로 멈춘다. 결정의 바디가 `unchanged`이면 어댑터는 읽은 원래 바이트를 그대로 넘긴다. 잘림(`bodyTooLarge`)과 구분하기 위한 것이다.
- 버퍼링 조건: 어댑터는 코어가 `needBody`를 돌려주지 않은 호출의 바디를 버퍼링하지 않는다. 코어는 그 단계에서 맞는 규칙이 바디 내용을 필요로 할 때만 `needBody`를 돌려준다: `patchJson`이 있는 `modify` 규칙, 구독자가 있어 실제로 멈출 `breakpoint` 규칙. `BodyPresence`가 `readable`이 아니면 `needBody`를 돌려주지 않고, 바디 내용이 필요한 operation은 `bodyNotJson`(바디 없음), `streamingBody`, `bodyNotReadable`로 실패한다. 중단점은 바디 없이 멈추고, 이벤트에서 `body`를 생략하며 스트리밍·볼 수 없는 바디에는 `bodyUnavailable`을 둔다.
- 결정의 바디(`BodyChoice`):
  - `unchanged`: 어댑터는 원래 바디를 넘긴다. 버퍼링했으면 버퍼링한 앞부분과 아직 읽지 않은 나머지 스트림을 이어 원래 바이트 전체를 넘긴다. 잘린 미리보기(앞 524288바이트)만 넘기지 않는다. `mock` 응답에서는 mock 바디가 원래 바디다.
  - `replaced(bytes)`: 어댑터는 이 바이트를 바디로 넘기고, 4절대로 `Content-Length`·`Content-Encoding`을 맞춘다. 원래 바디의 나머지 스트림은 닫는다.
  - `none`: 바디 없이 넘긴다.
- `proceed(head, body)`: 이 헤드(요청 `modify`·중단점 수정이 반영된 메서드, URL, 헤더)와 바디로 서버에 보낸다.
- `respond(response)`: 서버로 보내지 않고 이 응답을 쓴다(`mock`). 어댑터는 이어서 이 응답의 헤드로 `receiveResponse`를 부른다(4단계 응답 `modify`가 목 응답에도 적용된다). `needBody`를 받으면 mock 바디를 `provideResponseBody`로 넘긴다.
- `deliver(head, body)`: 이 헤드(상태, 헤더)와 바디로 앱 코드에 응답을 준다.
- `fail(abortReason)`: 호출을 실패로 끝낸다(`abort`). 어댑터는 7절 표의 실패를 앱 코드에 던진다.
- `endCall`: 성공, 실패, 취소 어느 경로든 정확히 한 번 부른다. `cancelled`면 코어는 그 호출의 중단점을 `ended`/`cancelled`로 끝낸다.
- 어댑터는 suspend 중인 호출이 취소되면 `endCall(callId, cancelled)`을 부른다. 코어는 대기 중인 결정을 버린다.
- 연결 판정은 `beginCall`과 `receiveResponse`에서 따로 한다(2절 "단계마다 연결 판정"). `beginCall` 때 Necto가 연결되어 있지 않고 시작 대기 대상도 아니면 코어는 즉시 `proceed`(원래 헤드, `unchanged`)를 돌려준다. `receiveResponse` 때 연결되어 있지 않으면 즉시 `deliver`(원래 헤드, `unchanged`)를 돌려준다.

### 등록 실패

같은 플러그인 `id`는 앱에 하나만 등록된다. 코어 두 개가 한 앱에 들어가면 두 번째 등록이 거부된다. 코어는 등록 실패를 로그로 남기고, 조용히 실패하지 않는다.

### 저장 형식

디스크 저장 형식은 코어 내부 구현이며 플랫폼 간 계약이 아니다. 한 앱에는 코어가 하나라 파일을 공유하지 않는다. 모든 코어는 다음을 따른다.

- 저장 파일에 `formatVersion`을 둔다.
- 읽은 파일의 모르는 필드는 지우지 않고 보존해 다시 쓴다. 새 버전 앱이 쓴 규칙을 옛 버전 앱이 읽고 저장해도 필드가 사라지지 않는다.

### 기존 Network 패널

가로챈 호출은 앱이 실제로 받은 최종 값으로 `NectoNetworkReporting`에 보고한다. 그래서 Necto 기본 Network 패널에서도 보인다.

## 9. 스키마 검증의 한계

Necto의 스키마 검증기는 `type`(문자열 하나), `properties`, `required`, `additionalProperties`(boolean), `items`, `enum`, `minimum`, `maximum`, `minLength`, `maxLength`, `minItems`, `maxItems`만 검사한다. 태그 유니온은 판별 필드를 `enum`으로 두고 모든 변형의 필드를 한 스키마에 선택 필드로 모았다. 그래서 스키마를 통과해도 다음은 잘못일 수 있고, 코어가 검사한다.

`rules.set`에서 코어가 거부하는 것:

- `action.type`별 필수 필드가 없음: `mock`에 `response`, `modify`에 `target`과 `operations`, `breakpoint`에 `target`.
- 변형에 속하지 않는 필드가 있음: `mock`에 `target`·`operations`, `breakpoint`에 `response`·`operations`, `modify`에 `response`.
- `Operation.op`별 필수 필드가 없거나 다른 변형의 필드가 있음: `setStatus`에 `value`(정수 100–999), `setHeader`에 `name`과 `value`(문자열), `removeHeader`에 `name`, `replaceBody`에 `body`, `patchJson`에 `patch`.
- `setStatus`가 `target: "request"`인 `modify`에 있음. `setStatus`는 response만 대상이다.
- RFC 6902 operation의 필드 조합이 맞지 않음(`move`·`copy`에 `from` 없음, `add`·`replace`·`test`에 `value` 없음), `path`·`from`이 JSON Pointer가 아님.
- 잘못된 glob(`\`로 끝남).
- `match.method`가 소문자가 없는 RFC 9110 token(`A-Z`, `0-9`, 4절 token 기호)이 아님.
- Body의 `data`가 `encoding`과 맞지 않음(잘못된 base64), 디코딩한 바이트가 524288바이트를 넘음.
- 헤더가 4절 Headers의 패널 입력 제한을 어김: `setHeader`의 `name`이 token이 아니거나 `value`에 허용되지 않는 문자가 있음, mock 응답 `headers`의 `name`·`value`가 같은 제한을 어김.
- 입력 전체가 57344바이트를 넘음(3절 입력 크기 상한).

`intercepts.resume`에서 코어가 거부하는 것:

- `target`과 맞지 않는 수정 필드.
- 잘린 바디나 `bodyUnavailable`인 바디에 `body`를 보냄.
- `abort`에 수정 필드를 보냄.
- `body`의 `data`가 `encoding`과 맞지 않음(`base64`가 디코딩되지 않음), 디코딩한 바이트(`utf8`은 UTF-8 인코딩 바이트)가 524288바이트를 넘음.
- `request.method`가 소문자가 없는 RFC 9110 token(`A-Z`, `0-9`, 4절 token 기호)이 아님.
- `request.url`이 파싱되는 절대 `http`·`https` URL이 아님.
- `headers`가 4절 Headers의 패널 입력 제한을 어김.
- 입력 전체가 57344바이트를 넘음(3절 입력 크기 상한).

거부는 성공 출력이 아니라 Necto 브리지 에러로 돌려준다. 코어는 에러 코드 `INVALID_INPUT`을 던진다(Android `NectoBridgeError`의 `NectoBridgeErrorCode.INVALID_INPUT`, iOS `.invalidInput`). 에러 메시지는 거부 사유를 사람이 읽을 수 있게 적는다. 호스트는 패널에 다른 에러 코드로 전달할 수 있다. 그래서 패널은 에러 코드에 의존하지 않는다. 어떤 에러든 거부로 보고 메시지를 그대로 보여 준다. 거부된 `rules.set`은 저장된 규칙을 바꾸지 않고, 거부된 `intercepts.resume`은 중단점을 끝내지 않는다.

`notFound`, `alreadyEnded`, 없는 `id`의 `rules.remove`는 거부가 아니라 정상 출력(`resumed: false`, `removed: false`)이다.

## 10. 예시 블록

이 문서의 예시 중 info string이 `json <operation> <input|output>`인 코드 블록은 그 operation의 입력·출력 스키마를 통과해야 하고, 끝에 `invalid`가 붙은 블록은 스키마가 거부해야 한다. `contract/contract.test.mjs`가 `tools/necto-contract/doc-examples.mjs`로 블록을 뽑아 검사한다. 실패 메시지의 줄 번호(`line`)는 여는 펜스 줄의 1부터 센 번호다. `invalid` 예시는 스키마가 잡는 것만 둔다. 9절의 코어 검사는 예시로 검증하지 않는다.
