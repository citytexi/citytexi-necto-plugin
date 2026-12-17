# network-interceptor OkHttp 어댑터 설계

이슈: #5 (상위 #2). 계약: `plugins/network-interceptor/contract.md`. 코어 설계: `docs/superpowers/specs/2026-12-08-network-interceptor-kmp-core-design.md`. 동작의 원본은 계약이다. 이 문서는 계약 8절 어댑터를 OkHttp application `Interceptor`로 어떻게 구현하고 배포할지 정한다.

## 의도

Android 앱의 OkHttp 호출을 Necto 패널에서 목킹하고, 값을 바꾸고, 중단점으로 멈춘다. Ktor 어댑터(#7)와 같은 코어(`network-interceptor-core`)에 붙는다. Ktor OkHttp 엔진 안에 붙은 경우에는 안쪽 어댑터로서 Ktor 어댑터가 낸 표식을 알아보고 규칙을 두 번 적용하지 않는다(계약 6절).

판단 기준은 정확성, 안정성, 확장성이다. 구현 난도와 작업량은 기준이 아니다.

## 목표

- `io.github.citytexi:network-interceptor-okhttp`(Kotlin 패키지 `io.github.citytexi.necto.networkinterceptor.okhttp`). `:core`에만 의존한다.
- OkHttp application `Interceptor`가 계약 8절 인터페이스(`beginCall` … `endCall`)로 목, 값 변경, 중단점을 처리한다.
- `NetworkInterceptorInnerAdapter`를 구현하고 계약 6절 `X-Necto-Interceptor-Pass` 표식을 처리한다: 헤더는 늘 지우고, 토큰이 유효하면 코어 없이 통과한다.
- 가로챈 호출의 `NectoNetworkReporting` 보고는 코어가 `endCall`에서 한다(코어 설계 "Network 패널 보고"). 어댑터는 `endCall`을 모든 경로에서 정확히 한 번 부르기만 한다.
- 구독자가 없으면 그대로 통과, 타임아웃이 지나면 원래 값으로 진행, 연결이 끊기면 대기 중인 요청을 모두 해제(모두 코어가 정하고, 어댑터는 결정대로 진행).
- 디버그 빌드에서만 동작: 코어(`-necto`의 `NetworkInterceptorPlugin.core`)를 debug에서만 만들고, release에서는 `null`을 넘긴다.

## 완료 조건 (이슈 #5)

| 이슈 #5 항목 | 확인하는 테스트 (아래 "테스트") |
|---|---|
| 목킹 | 목킹 |
| 값 변경 | 값 변경, 응답 바디 보존 |
| 중단점 | 중단점 |
| 타임아웃 | 타임아웃 |
| 연결 끊김(대기 중 해제), 구독자 없음 통과 | 연결 끊김, 중단점 |
| 표식 처리 | 표식 |
| `NectoNetworkReporting` 보고 | 보고 |
| 디버그 빌드에서만 | `core == null` 통과(표식), 수동 확인 |

## 하지 않는 것

- 코어 공개 API 변경. 필요하면 별도 이슈.
- OkHttp 5 런타임 매트릭스 테스트(CI 워크플로 변경이 필요). 후속 이슈로 남긴다(PR 때 이슈를 만든다). 그때까지 OkHttp 5 호환은 검증 전 가정이고, README에는 "4.12.x에서 검증"이라고 적는다.
- Brotli 등 gzip·deflate 밖의 `Content-Encoding` 해제.

## 실패로 보는 것

- 표식 헤더가 서버로 나가는 것. 위조 토큰으로 규칙을 건너뛰는 것.
- 규칙이 없거나 Necto가 연결되지 않은 호출에서 바디를 읽거나 버퍼링하는 것.
- 잘린 미리보기를 원래 바디 대신 보내는 것.
- 취소된 OkHttp 호출이 중단점 타임아웃까지 스레드를 잡고 있는 것. `endCall`을 빠뜨리거나 두 번 부르는 것.
- 리다이렉트 홉마다 다시 매칭하는 것(계약 6절 "호출 단위").

## 제약

- OkHttp `Interceptor.intercept`는 블로킹 함수다. 동기 `execute()`는 호출 스레드, `enqueue()`는 Dispatcher 스레드에서 돈다. 코어 함수는 suspend다.
- OkHttp는 취소를 알리는 콜백을 인터셉터에 주지 않는다. `chain.call().isCanceled()`로만 알 수 있다. `callTimeout`도 만료되면 `cancel()`을 부른다.
- application interceptor는 `RetryAndFollowUpInterceptor`(리다이렉트·재시도·인증 재요청)와 `BridgeInterceptor`(`Host`, `Accept-Encoding`, `Content-Length`, `Cookie`, 투명 gzip) 바깥이다. 그래서 앱이 만든 요청을 한 번 보고, 리다이렉트를 따라간 최종 응답을 본다(계약 6절). 앱이 `Accept-Encoding`을 직접 달지 않았으면 응답은 이미 풀려 있고 `Content-Encoding`이 없다.
- `BridgeInterceptor`는 `RequestBody.contentType()`이 있으면 `Content-Type` 헤더를 그 값으로 덮어쓰고, `Content-Length`를 바디 길이로 다시 단다.
- OkHttp `Headers.Builder`는 비ASCII·제어 문자에서 `IllegalArgumentException`을 던진다. 코어는 패널 입력을 ASCII로 검사하지만(계약 4절), URL은 모든 클라이언트 규칙을 검사하지 못한다(계약 9절).
- `minSdk` 26, JVM 17, Kotlin 2.0.21, AGP 8.7.3, OkHttp 4.12.0(카탈로그에 이미 있음).

## 접근 방식

### 모듈 형태 (내 판단: Android 라이브러리)

| 안 | 내용 | 결과 |
|---|---|---|
| A | `com.android.library` + `kotlin.android` (`:necto`와 같음) | `:core`의 Android 변형을 그대로 소비. detekt type resolution 배선(`detektRelease`)이 이미 있음 |
| B | Kotlin JVM 라이브러리 | `:core`에 JVM 타깃이 없어 소비할 수 없음. 코어에 타깃을 더해야 함(코어 변경) |
| C | KMP `androidTarget()`만 | 얻는 것이 없고 iOS에서는 OkHttp가 없음 |

A. OkHttp는 이 저장소에서 Android용이다(계약 8절 "Android: OkHttp, Ktor").

### OkHttp 의존 (코디네이터 결정: `api`)

| 안 | 내용 | 결과 |
|---|---|---|
| A | `api(okhttp 4.12.0)` | 공개 클래스가 `okhttp3.Interceptor`를 구현해 타입이 공개 API다. 앱의 OkHttp가 낮으면 Gradle이 4.12.0으로 올린다. OkHttp 5도 `Interceptor` API가 같다. 버전이 어긋나 조용히 깨지는 일이 없다 |
| B | `compileOnly` | 앱 그래프를 건드리지 않지만 앱의 OkHttp가 4.12보다 낮으면 런타임에 `NoSuchMethodError`가 조용히 난다. 코어 설계가 `-necto`에서 같은 이유로 버린 안 |

### 공개 API (코디네이터 결정: A)

| 안 | 내용 | 결과 |
|---|---|---|
| A | `NetworkInterceptorOkHttp(core: NetworkInterceptorCore?)`. `null`이면 표식만 지우고 통과. abort는 공개 `NetworkInterceptorAbortedException`(`java.io.IOException` 하위) | Ktor 어댑터와 같은 모양. main 소스셋에서 클라이언트를 만드는 앱이 release에서도 컴파일된다. 앱이 우리 중단을 다른 네트워크 실패와 구별할 수 있다 |
| B | `core` non-null | 앱이 debug 소스셋에서만 인터셉터를 붙여야 한다. DI로 클라이언트를 만드는 앱은 소스셋을 나눠야 한다 |
| C | abort를 일반 `IOException`으로 | 계약은 만족하지만 앱이 구별할 수 없다. 나중에 하위 타입으로 바꾸는 것은 더하기라 가능하지만, 처음부터 두는 편이 안정적 |

예외는 반드시 `IOException` 하위다. OkHttp는 `enqueue` 경로에서 `IOException`이 아닌 예외를 크래시로 다룬다.

최소 지원 OkHttp는 4.12.0이다(버전 카탈로그 `okhttp`). README와 `NetworkInterceptorOkHttp` KDoc에 적는다. 두 곳 모두 debug 소스셋에서 `NetworkInterceptorPlugin.core`를, release에서 `null`을 넘기는 연결 예를 둔다.

### 취소 감지 (내 판단: 주기 확인)

| 안 | 내용 | 결과 |
|---|---|---|
| A | 코어 함수를 `runBlocking`으로 부르는 동안 형제 코루틴이 `call.isCanceled()`를 50ms마다 확인. 취소면 코어 대기를 취소하고 `endCall(CANCELLED)`, `IOException("Canceled")` | 취소된 호출이 최대 50ms 안에 풀린다. 코어 대기가 없을 때(바로 결정)는 확인 비용이 없다 |
| B | 확인 안 함 | 취소된 호출이 중단점 타임아웃(기본 30초)이나 시작 대기 동안 스레드를 잡는다. 계약 8절 "취소되면 `endCall(cancelled)`" 위반 |

스레드 인터럽트(`Thread.interrupt`)도 취소로 본다: `runBlocking`이 던지는 `InterruptedException`을 잡아 `endCall(CANCELLED)` 뒤 `InterruptedIOException`으로 던진다.

### network interceptor로 잘못 붙인 경우 (내 판단: 통과 + 경고)

`chain.connection() != null`이면 network interceptor다. 여기서 규칙을 적용하면 리다이렉트 홉마다 다시 매칭되고 `Accept-Encoding` 같은 네트워크 계층 헤더가 보인다(계약 6절 위반). 표식 헤더만 지우고 코어 없이 통과하며, 코어 `logger`로 WARN을 인터셉터 인스턴스당 한 번 남긴다. 예외를 던지면 디버그 도구가 앱 호출을 깨뜨린다.

## 설계

### 모듈

```
plugins/network-interceptor/kmp/okhttp/
  build.gradle.kts          // android.library → kotlin.android → vanniktech.publish (순서: 플러그인 CLAUDE.md)
  consumer-rules.pro        // 필요 없으면 두지 않는다(리플렉션 없음)
  api/okhttp.api            // apiDump
  src/main/kotlin/io/github/citytexi/necto/networkinterceptor/okhttp/
  src/test/kotlin/...
```

- `explicitApi()`, `-Xjvm-default=all`, JVM 17, `compileSdk` 35, `minSdk` 26, namespace `io.github.citytexi.necto.networkinterceptor.okhttp`.
- 의존: `api(project(":core"))`, `api(libs.okhttp)`. 테스트: `kotlin("test")`, `kotlinx-coroutines-test`, `okhttp-mockwebserver`.
- `mavenPublishing.coordinates("io.github.citytexi", "network-interceptor-okhttp", version)`, POM 이름·설명.
- `settings.gradle.kts`의 `include`에 `":okhttp"`를 더한다.

### 공개 API

```kotlin
public class NetworkInterceptorOkHttp(core: NetworkInterceptorCore?) : Interceptor, NetworkInterceptorInnerAdapter {
    override fun intercept(chain: Interceptor.Chain): Response
}
public class NetworkInterceptorAbortedException(message: String, cause: Throwable?) : IOException(message, cause) {
    public constructor(message: String)
}
// OkHttpClient.Builder().addInterceptor(NetworkInterceptorOkHttp(core)).build()
```

- 기본 인자 없는 생성자(코어 설계의 안정성 규칙). 설정을 더할 때는 오버로드 생성자나 설정 객체를 더한다.
- 그 밖은 모두 `internal`.

### 호출 흐름 (`intercept`)

1. 요청에서 `X-Necto-Interceptor-Pass`를 모두 지운다. 지운 값 중 하나라도 `core?.isPassThrough(token)`이 `true`면 `chain.proceed(지운 요청)`을 그대로 돌려준다.
2. `core == null`이거나 network interceptor면 `chain.proceed(지운 요청)`.
3. `callId = "okhttp-" + 32자 16진 난수`. `RequestHead`: 메서드, `normalizeUrl(request.url.toString())`, 헤더(요청 헤더 + 바디의 `contentType()`이 있고 `Content-Type` 헤더가 없으면 그것), `BodyPresence`(바디 없음 → NONE, `isDuplex()`·`isOneShot()` → STREAMING, 그 밖 READABLE). `contentLength() == 0`인 바디도 READABLE이다.
4. `beginCall` → `NeedBody`면 요청 바디를 캡처해 `provideRequestBody`.
5. `Fail` → `NetworkInterceptorAbortedException`. `Respond` → 목 응답(아래). `Proceed` → 요청을 다시 만들어 `chain.proceed`, 받은 응답으로 응답 단계.
6. 응답 단계: `receiveResponse` → `NeedBody`면 응답 바디 캡처 → `provideResponseBody` 또는 `provideResponseBodyUnavailable(NOT_READABLE)` → `Deliver`/`Fail`.
7. `try/finally`로 `endCall`을 정확히 한 번: 응답을 돌려주면 `COMPLETED`, 취소·인터럽트면 `CANCELLED`, 그 밖 예외면 `FAILED`. 응답 바디 스트리밍은 `intercept`가 돌아간 뒤에도 이어지지만 호출의 끝은 응답을 돌려준 때로 본다(Ktor 어댑터와 같음).

### 코어 호출과 취소

- 코어 함수 하나하나를 내부 `CoreBridge.await { core.xxx(...) }`로 부른다: `runBlocking { val work = async { block() }; val watch = launch { while (!call.isCanceled()) delay(50); work.cancel() }; try { work.await() } finally { watch.cancel() } }`.
- `work`가 취소로 끝나면 `call.isCanceled()`일 때 `IOException("Canceled")`(OkHttp가 취소된 호출에 던지는 것과 같은 메시지)을 던지고 결과는 `CANCELLED`.
- 확인 주기는 `internal const val CANCEL_POLL_INTERVAL_MILLISECONDS = 50L`로 두고 KDoc에 뜻(취소된 호출이 풀리기까지의 최대 지연)을 적는다. 공개 KDoc(`NetworkInterceptorOkHttp`)에도 값을 적는다.
- 교착 없음: `runBlocking`은 호출 스레드를 막는다. 코어는 대기·재개에 자기 scope(`SupervisorJob + Dispatchers.Default` 또는 앱이 넘긴 scope)만 쓰고 호출 스레드나 `Dispatchers.Main`을 쓰지 않는다. 이것을 테스트로 고정한다(아래).
- 테스트 경계: 인터셉터는 코어를 내부 인터페이스 `CoreCalls`(코어 어댑터 함수 7개)로 부른다. 공개 생성자는 `NetworkInterceptorCore`를 감싼 구현을 넘기고, 테스트는 `internal` 생성자로 기록용 구현을 넣어 `endCall` 횟수와 결과를 센다. 공개 API는 늘지 않는다.

### 요청 바디

- `NeedBody`일 때만 읽는다. `RequestBody.writeTo`에 앞 524289바이트까지만 모으고 넘으면 내부 신호 예외로 쓰기를 멈추는 sink를 넘긴다(큰 업로드를 끝까지 읽지 않음). `byteCount`: 잘리지 않았으면 모은 크기, 잘렸으면 `contentLength()`가 0 이상이면 그 값, 아니면 524289(계약 4절).
- `Unchanged`: 원래 `RequestBody`를 그대로 쓴다. STREAMING이 아닌 바디는 OkHttp 계약상 여러 번 쓸 수 있으므로 "앞부분 + 나머지"를 따로 잇지 않아도 원래 바이트 전체가 간다. 헤드가 바뀌어 `Content-Type`이 달라졌으면 원래 바디를 새 미디어 타입으로 감싼다(`writeTo`·`contentLength`·`isOneShot`·`isDuplex` 위임).
- `Replaced(bytes)`: `bytes.toRequestBody(미디어 타입)`. `None`: 바디 없음. 단 OkHttp는 `POST`·`PUT`·`PATCH`·`PROPPATCH`·`REPORT`에 바디를 요구하므로(`HttpMethod.requiresRequestBody`) 그 경우 빈 바디를 넣는다. `GET`·`HEAD`에 바디가 있으면 OkHttp가 `IllegalArgumentException`을 던진다 → 아래 "클라이언트가 거부한 요청".
- 미디어 타입: 결정 헤드의 `Content-Type`을 `toMediaTypeOrNull()`로 파싱한다. 파싱되면 바디의 미디어 타입으로 쓰고 `BridgeInterceptor`가 헤더를 단다. 파싱되지 않으면 바디 미디어 타입은 `null`, 헤더를 그대로 두고 WARN 로그를 남긴다(Ktor 어댑터와 같음).
- 헤드의 `Content-Length` 헤더는 버린다(`BridgeInterceptor`가 바디로 단다).

### 요청 헤드 적용

- 헤드가 원래 것과 같은 객체면 요청을 바꾸지 않는다.
- 바뀌면 `request.newBuilder()`로 `method(헤드 메서드, 바디)`, `url(헤드 url)`, `headers(헤드 헤더)`를 새로 만든다. `tag`는 유지된다.
- URL이 `toHttpUrlOrNull()`로 파싱되지 않거나, 메서드·헤더·바디 조합을 OkHttp가 `IllegalArgumentException`으로 거부하면 `cause`를 단 `NetworkInterceptorAbortedException`으로 실패한다. 결과는 `FAILED`.
- 클라이언트가 거부한 요청: 헤드나 바디가 바뀐 요청에서 `chain.proceed`가 `IllegalArgumentException`을 던지면 같은 예외로 감싼다. 앱이 만든 그대로인 요청의 예외는 그대로 둔다(Ktor 어댑터의 `refused`와 같음).

### 목 응답 (`Respond`)

- `Response.Builder()`: `request` = 그 시점의 요청, `protocol` HTTP/1.1, `code` = 상태, `message` = `""`, 헤더, 바디 = mock 바이트(없으면 빈 바디), `sentRequestAtMillis`·`receivedResponseAtMillis` = 지금.
- 이 헤드로 `receiveResponse`. `NeedBody`면 mock 바이트를 `provideResponseBody`로.
- `Deliver`의 바디: `Unchanged` → mock 바이트, `Replaced` → 그 바이트(헤더 `Content-Length` 맞춤, `Content-Encoding` 제거), `None` → 빈 바디.
- 바디의 미디어 타입은 헤더의 `Content-Type`.

### 응답

- `BodyPresence`: `101` → STREAMING, `Content-Type`이 `text/event-stream` → STREAMING, `Content-Encoding`이 있고 `identity`가 아니며 gzip·x-gzip·deflate가 아니면 NOT_READABLE, 그 밖 READABLE.
- `NeedBody`면 `response.peekBody(524289)`로 앞부분만 본다(원래 응답의 바디 소스는 그대로 남는다).
  - 인코딩 없음: `CapturedBody`(잘렸으면 `byteCount` = `Content-Length` 헤더가 있으면 그 값, 아니면 524289).
  - 인코딩 있음: 다 읽은 바디(524289 미만)는 okio `GzipSource`/`InflaterSource`(zlib, 실패하면 raw deflate)로 524289바이트까지 푼다. 풀리지 않으면 `provideResponseBodyUnavailable(NOT_READABLE)`. 상한을 넘는 압축 바디는 빈 잘린 미리보기(`byteCount` = 읽은 크기, `isTruncated`)로 넘긴다(Ktor 어댑터와 같음, `bodyTooLarge`).
- `Deliver`:
  - 헤드와 바디가 그대로면 원래 응답을 그대로 돌려준다.
  - `Unchanged`: 원래 바디를 그대로 두고 상태·헤더만 바꾼다(`newBuilder().code().headers()`).
  - `Replaced`: 원래 바디를 닫고 새 바디. `Content-Encoding` 제거, `Content-Length` = 새 크기.
  - `None`: 원래 바디를 닫고 빈 바디.
  - `message`는 상태가 바뀌어도 원래 값을 둔다.
- `Fail`: 원래 응답을 닫고 `NetworkInterceptorAbortedException`.

### abort 메시지

`reason.message`에 `network-interceptor`가 없으면 `"network-interceptor: "`를 앞에 붙인다(Ktor 어댑터와 같음, 계약 7절).

## 테스트

`okhttp/src/test`(JVM 단위 테스트, MockWebServer, 실제 시간 코어 + 테스트 연결 상태). 위 "완료 조건" 표의 항목을 모두 덮는다. 가상 시간을 쓰지 않는 이유: `runBlocking`이 OkHttp 스레드를 막고 코어는 자기 scope에서 실제 시간으로 기다리므로 테스트 스케줄러로 시간을 넘길 수 없다. 대신 시간 상한을 숫자로 둔다: 타임아웃 규칙은 200ms, 취소·인터럽트·연결 끊김 뒤 호출은 1초 안에 끝나야 하고, 교착 테스트는 5초 안에 끝나지 않으면 실패.

- 목킹: 서버에 요청이 가지 않고 mock 상태·헤더·바디가 앱에 옴. 응답 `modify`가 목에도 적용됨. `hitCount` 증가.
- 값 변경: 요청 `setHeader`·`removeHeader`·`replaceBody`·`patchJson`(NeedBody 경로), 응답 `setStatus`·`setHeader`·`replaceBody`·`patchJson`. 서버가 받은 값과 앱이 받은 값을 확인. 큰 바디(> 524288)에서 `Unchanged`면 원래 바이트 전체가 감. 규칙이 없으면 바디를 읽지 않음(one-shot 바디가 그대로 감).
- 중단점: 구독자(`interceptsObserve` 수집)가 있으면 멈추고 `interceptsResume` continue(수정 포함)·abort(`NetworkInterceptorAbortedException`). 구독자가 없으면 통과하고 `hitCount` 그대로.
- 타임아웃: `breakpointTimeoutMilliseconds`를 짧게 두고 원래 값으로 진행.
- 연결 끊김: 대기 중 연결 상태를 `false`로 바꾸면 원래 값으로 진행. 미연결이면 규칙 없이 통과.
- 응답 바디 보존: 응답 바디가 524288바이트를 넘을 때 응답 `setHeader` 규칙과 응답 중단점 continue 뒤 원래 바이트 전체가 앱에 옴. 응답 규칙이 없으면 `chain.proceed`가 준 `Response` 객체가 그대로 돌아옴(기록용 chain으로 확인).
- 인터럽트: 중단점 대기 중 호출 스레드를 `interrupt()` → `InterruptedIOException`, `endCall(CANCELLED)` 한 번.
- 취소: 중단점 대기 중 `call.cancel()` → `IOException`, 코어 이벤트 `ended`/`cancelled`, 스레드가 곧 풀림. 기록용 `CoreCalls`로 `endCall(CANCELLED)`이 정확히 한 번 불림을 확인한다(성공·실패·abort 경로도 각 한 번).
- 교착 없음: `Dispatchers.setMain`으로 단일 스레드를 메인으로 두고, 그 스레드에서 `execute()`로 호출해 중단점에 멈추게 한다(메인 스레드가 막힘). 다른 스레드에서 `interceptsResume`을 보내면 호출이 끝난다. 코어가 메인이나 호출 스레드를 쓰면 시간 초과로 실패한다.
- 표식: 유효 토큰 → 코어 없이 통과하고 헤더가 서버에 없음. 위조 토큰 → 헤더는 지워지고 규칙 적용. `core == null` → 헤더만 지움.
- network interceptor로 붙이면 규칙 없이 통과. 같은 인스턴스로 두 번 호출해도 기록용 logger의 WARN은 1건.
- 응답 `BodyPresence`와 압축(이벤트의 `bodyUnavailable`과 `lastError.reason`으로 확인):
  - gzip 응답(앱이 `Accept-Encoding: gzip`을 닮)에 `patchJson` → 풀어서 적용, `Content-Encoding` 제거.
  - deflate(zlib)와 raw deflate 모두 풀림.
  - gzip이라 적고 평문 → `bodyNotReadable`, 원래 바이트 전달.
  - `Content-Encoding: br` → `NOT_READABLE`(`bodyNotReadable`), 원래 바이트 전달.
  - 상한을 넘는 gzip 바디 → `bodyTooLarge`, 원래 바이트 전달.
  - `text/event-stream` 응답 → `streamingBody`, 바디를 읽지 않음. `101`은 MockWebServer로 만들 수 없어 `BodyPresence` 판정 함수의 단위 테스트로 확인.
- 리다이렉트: 리다이렉트를 따른 최종 응답에만 응답 규칙, 요청은 한 번 매칭.
- 보고: `NetworkInterceptorConfig.reporter`에 가짜 `CallReporter`를 넣고 적중한 호출이 보고됨.
- 수정된 요청을 OkHttp가 거부 → `NetworkInterceptorAbortedException`, `FAILED`: 파싱되지 않는 URL(중단점 수정), `GET`으로 바꾸고 바디를 둔 요청.
- `POST`에 `BodyChoice.None`(중단점 수정이 없는 경우 코어가 None을 주지 않으므로 기록용 `CoreCalls`로) → 빈 바디로 보냄.
- 파싱되지 않는 `Content-Type`(`json`) → 헤더 그대로 서버에 가고 WARN 1건.
- `endCall` 횟수: 성공, 규칙 abort, 서버 연결 실패(`IOException`), 취소 각각 정확히 한 번, 결과 값이 맞음.

### 수동 확인 (PR 전, 디버그 앱)

Necto 데스크톱 + Necto Android SDK 0.3.2 + 에뮬레이터(API 26 이상)에 OkHttp 앱을 붙인다. 목 규칙, 요청 중단점 continue·abort, Network 패널에 적중 호출이 최종 값으로 보이는지 확인한다. release 빌드(`core = null`)에서 호출이 바뀌지 않는지 확인한다. 이 워커는 기기 확인을 하지 않으므로 PR 본문 체크리스트로 남긴다.
- Ktor와 함께 쓰는 경우의 통합 확인은 `:ktor` 테스트(`FakeInner`)가 이미 한다. `:okhttp`는 `:ktor`를 몰라야 하므로(모듈 경계) 여기서는 토큰만 쓴다.

## 함께 고칠 것 (범위 밖 파일, 코디네이터 허가)

- `kmp/konsist/.../ScopeRulesTest.kt`: `expected`에 `"okhttp" to "main"`, `testSourceSets`에 `"okhttp" to "test"`, 스크립트 목록에 `okhttp/build.gradle.kts`. 더하기만 한다. 없으면 `okhttp`가 스캔 범위에서 빠져도 경계 규칙이 통과한다.
- `kmp/konsist/.../ModuleImportRulesTest.kt`: `MODULE_PACKAGES`에 `"okhttp"`, `FORBIDDEN_IMPORTS`에 `okhttp → ktor, necto`, 기존 `core`·`ktor`·`necto`에 `okhttp`를 금지로 더한다. 더하기만 한다. 없으면 `everyPublishedModuleIsInTheTables`가 실패한다.
- `plugins/network-interceptor/CLAUDE.md` 모듈 표에 `:okhttp` 한 줄.
- 루트 `README.md`: OkHttp 절만 더한다. 기존 문단은 바꾸지 않는다(다른 워커와 겹침). 최소 OkHttp 버전을 적는다.

## 남는 것

- `.claude/rules/kmp-library.md`의 배포 모듈 목록(`:core`, `:ktor`, `:necto`)에 `:okhttp`를 더하는 일은 허가 범위 밖이라 완료 보고에 남긴다.

## 빌더에게 남긴 것

- 내부 파일 나누기(파일당 top-level 타입 하나 규칙), 로그 문구.
- `peekBody` 뒤 응답 바디 해제 순서의 세부.
