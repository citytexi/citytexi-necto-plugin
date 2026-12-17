# network-interceptor OkHttp 어댑터 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `io.github.citytexi:network-interceptor-okhttp` 모듈을 만들어 OkHttp application `Interceptor`가 계약 8절 인터페이스로 목·값 변경·중단점을 처리하게 한다.

**Architecture:** `:okhttp`는 Android 라이브러리(`android.library` → `kotlin.android` → `vanniktech.publish`)이고 `:core`와 OkHttp에만 `api`로 의존한다. 공개 타입은 `NetworkInterceptorOkHttp`와 `NetworkInterceptorAbortedException` 둘이다. 인터셉터는 내부 인터페이스 `CoreCalls`로 코어를 부르고, 블로킹 경계(`CoreBridge`)가 `runBlocking` + `isCanceled()` 확인으로 suspend 코어를 감싼다.

**Tech Stack:** Kotlin 2.0.21, AGP 8.7.3, OkHttp 4.12.0, okio, kotlinx-coroutines 1.9.0, MockWebServer 4.12.0, Konsist.

**Spec:** `docs/superpowers/specs/2026-12-17-network-interceptor-okhttp-design.md` (계약: `plugins/network-interceptor/contract.md`)

## Global Constraints

- 패키지 `io.github.citytexi.necto.networkinterceptor.okhttp`, 좌표 `io.github.citytexi:network-interceptor-okhttp`, namespace 같음.
- `explicitApi()`, `-Xjvm-default=all`, JVM 17, `compileSdk` 35, `minSdk` 26. 공개 생성자에 기본 인자 금지.
- 의존: `api(project(":core"))`, `api(libs.okhttp)`. 최소 OkHttp 4.12.0(README·KDoc에 적음).
- 상수: `BODY_CAPTURE_LIMIT`(코어, 524288), 캡처는 `BODY_CAPTURE_LIMIT + 1`까지. `CANCEL_POLL_INTERVAL_MILLISECONDS = 50L`. 헤더 `PASS_THROUGH_HEADER`(코어).
- abort 예외는 `java.io.IOException` 하위. 메시지에 `network-interceptor`가 없으면 `"network-interceptor: "`를 앞에 붙인다.
- 파일당 top-level 타입 하나, 로컬 함수 금지, 공개 top-level 함수 파일은 `@file:JvmName("<파일>Kt")`. ktlint·detekt·Konsist 우회 금지.
- Gradle 명령은 `plugins/network-interceptor/kmp`에서 실행한다.

## Review Focus

1. 응답 바디가 상한보다 클 때 헤더만 바뀌어도 원래 바이트 전체가 간다 → Task 4 `largeResponseKeepsAllBytesAfterHeaderEdit`.
2. 앱이 같은 헤더 이름으로 표식을 두 번 달거나 대소문자를 바꿔 달아도 모두 지워진다 → Task 1 `strips every marker header case-insensitively`.
3. 비동기 `enqueue` 호출의 abort가 크래시가 아니라 `onFailure(IOException)`로 간다 → Task 5 `enqueueAbortGoesToOnFailure`.
4. 규칙이 없는 호출에서 one-shot 요청 바디가 한 번만 쓰여 서버에 그대로 간다 → Task 3 `oneShotBodyUntouchedWithoutRules`.
5. 코어 대기 중 메인 스레드가 막혀도 재개된다(교착 없음) → Task 2 `blockedMainThreadStillResumes`.

---

### Task 1: 모듈 골격, 표식 처리, Konsist 표

**Files:**
- Create: `plugins/network-interceptor/kmp/okhttp/build.gradle.kts`
- Create: `.../okhttp/src/main/kotlin/io/github/citytexi/necto/networkinterceptor/okhttp/NetworkInterceptorOkHttp.kt`
- Create: `.../okhttp/NetworkInterceptorAbortedException.kt`, `.../okhttp/CoreCalls.kt`, `.../okhttp/RealCoreCalls.kt`
- Modify: `plugins/network-interceptor/kmp/settings.gradle.kts` (`include(":core", ":ktor", ":necto", ":okhttp", ":konsist")`)
- Modify: `kmp/konsist/.../ModuleImportRulesTest.kt`, `kmp/konsist/.../ScopeRulesTest.kt` (더하기만)
- Test: `.../okhttp/src/test/kotlin/.../okhttp/PassThroughTest.kt`, `TestSupport.kt`

**Interfaces:**
- Produces:
  - `public class NetworkInterceptorOkHttp(core: NetworkInterceptorCore?) : Interceptor, NetworkInterceptorInnerAdapter` + `internal constructor(calls: CoreCalls?)`.
  - `public class NetworkInterceptorAbortedException(message: String, cause: Throwable?) : IOException`, `public constructor(message: String)`.
  - `internal interface CoreCalls { val logger: InterceptorLogger; suspend fun beginCall(id, RequestHead): RequestStep; suspend fun provideRequestBody(id, CapturedBody): RequestDecision; suspend fun receiveResponse(id, ResponseHead): ResponseStep; suspend fun provideResponseBody(id, CapturedBody): ResponseDecision; suspend fun provideResponseBodyUnavailable(id, BodyPresence): ResponseDecision; fun endCall(id, CallOutcome); fun isPassThrough(token: String): Boolean }`, `internal class RealCoreCalls(core: NetworkInterceptorCore) : CoreCalls`.
  - 테스트 지원: `TestCore`(ktor `TestSupport`와 같은 모양, `MutableStateFlow` 연결 상태와 `config` 블록을 받음), `RecordingCalls(delegate: CoreCalls) : CoreCalls`(endCall 기록), `RecordingLogger`.

- [ ] **Step 1: build.gradle.kts** — `necto/build.gradle.kts`의 plugins 순서·kotlin·android 블록을 따르고, `dependencies { api(project(":core")); api(libs.okhttp); testImplementation(kotlin("test")); testImplementation(libs.kotlinx.coroutines.test); testImplementation(libs.okhttp.mockwebserver) }`, `mavenPublishing { coordinates("io.github.citytexi", "network-interceptor-okhttp", version.toString()); pom { name; description("OkHttp adapter for the Necto Network Interceptor plugin.") } }`.
- [ ] **Step 2: 실패 테스트 `PassThroughTest`** (MockWebServer + `OkHttpClient.Builder().addInterceptor(...)`):
  - `validTokenSkipsCoreAndStripsHeader`: mock 규칙이 있어도 `isPassThrough`가 참인 토큰(`core.issuePassThroughToken("outer")`)이면 서버가 요청을 받고 `takeRequest().getHeader(PASS_THROUGH_HEADER) == null`, 규칙 `hitCount == 0`.
  - `forgedTokenIsStrippedAndRulesApply`: `"0".repeat(32)` → 헤더 없음, mock 응답, `hitCount == 1`.
  - `stripsEveryMarkerHeaderCaseInsensitively`: `x-necto-interceptor-pass` 두 개 → 서버 요청에 없음.
  - `nullCoreOnlyStripsHeader`: `NetworkInterceptorOkHttp(null)` → 서버가 받고 헤더 없음.
  - `networkInterceptorPassesThroughAndWarnsOnce`: `addNetworkInterceptor`로 붙이고 mock 규칙 → 서버가 두 번 받음, `hitCount == 0`, 기록 logger WARN 1건.
- [ ] **Step 3: 실패 확인** `./gradlew :okhttp:testDebugUnitTest` → 컴파일 실패.
- [ ] **Step 4: 구현** — `intercept`: 요청의 `PASS_THROUGH_HEADER` 값들(`headers(name)`, OkHttp는 대소문자 무시)을 읽고 `removeHeader`. 하나라도 `isPassThrough`면 통과. `calls == null`이거나 `chain.connection() != null`이면 통과(WARN은 `AtomicBoolean`로 한 번). 그 밖은 Task 3·4가 채울 `OkHttpCall(...).run(chain, request)`로 넘긴다(이 태스크에서는 통과로 두고 Task 3에서 교체). KDoc: 최소 OkHttp 4.12.0, application interceptor로 마지막에 붙일 것, debug에서 `NetworkInterceptorPlugin.core`·release에서 `null` 연결 예, 취소 확인 주기 50ms.
- [ ] **Step 5: Konsist 표** — `MODULE_PACKAGES += "okhttp" to "$BASE_PACKAGE.okhttp"`; `FORBIDDEN_IMPORTS`: `core`·`ktor`·`necto` 목록에 `"$BASE_PACKAGE.okhttp"` 추가, `"okhttp" to listOf("$BASE_PACKAGE.ktor", "$BASE_PACKAGE.necto")`. `forbiddenImportsFlagsChildAndWildcardOnly`에 `assertEquals(listOf("$BASE_PACKAGE.ktor.X"), forbiddenImports("okhttp", listOf("$BASE_PACKAGE.ktor.X", "$BASE_PACKAGE.Core")))` 추가. `ScopeRulesTest`: `"okhttp" to "main"`, `"okhttp" to "test"`, `"okhttp/build.gradle.kts"`.
- [ ] **Step 6: 통과 확인** `./gradlew :okhttp:testDebugUnitTest :konsist:test` → PASS.
- [ ] **Step 7: Commit** `feat: #5 network-interceptor-okhttp 모듈과 표식 처리를 더한다`

### Task 2: 블로킹 경계와 취소 (`CoreBridge`)

**Files:**
- Create: `.../okhttp/CoreBridge.kt`
- Test: `.../okhttp/CoreBridgeTest.kt`

**Interfaces:**
- Produces: `internal object CoreBridge { const val CANCEL_POLL_INTERVAL_MILLISECONDS = 50L; fun <T> await(call: okhttp3.Call, block: suspend () -> T): T }`. 취소면 `IOException("Canceled")`, 인터럽트면 `WaitInterruptedException : InterruptedIOException`(인터럽트 플래그 복원, 코어 정리 뒤). 둘 다 내부 표지 `CallCancelledException`이 아니라 위 예외를 직접 던지고, 호출자(`OkHttpCall`)는 `call.isCanceled() || e is WaitInterruptedException`으로 `CANCELLED`를 정한다(`SocketTimeoutException`도 `InterruptedIOException`이라 타입으로 구별).

- [ ] **Step 1: 실패 테스트**
  - `returnsBlockResult`: `await(call) { 42 } == 42`.
  - `cancelReleasesWithin1s`: 블록이 `awaitCancellation()`, 다른 스레드에서 100ms 뒤 `call.cancel()` → `IOException` 메시지 `"Canceled"`, 경과 < 1000ms.
  - `interruptGivesInterruptedIOException`: 대기 중 스레드 `interrupt()` → `InterruptedIOException`, 경과 < 1000ms.
  - `blockRunsOffCallerThread`: 블록 안의 `Thread.currentThread()`가 호출 스레드가 아님.
  - `interruptJoinsCleanupBeforeThrowing`: 블록이 `try { awaitCancellation() } finally { cleaned = true }`, 인터럽트 → 예외가 나왔을 때 `cleaned == true`, 인터럽트 플래그가 다시 켜져 있음.
  - `call`은 MockWebServer 없이 `OkHttpClient().newCall(Request.Builder().url("http://localhost/").build())`.
- [ ] **Step 2: 실패 확인** → 컴파일 실패.
- [ ] **Step 3: 구현** — `work = CoroutineScope(Dispatchers.Default).async { block() }`를 `runBlocking` 이벤트 루프 밖에서 시작한다(인터럽트로 루프가 버려져도 코어의 취소 정리 `BreakpointQueue`·`BreakpointStage`가 Default에서 돈다). `runBlocking { 감시 launch: CANCEL_POLL_INTERVAL_MILLISECONDS마다 call.isCanceled()면 work.cancel(); work.await() }`. `InterruptedException`(runBlocking이 플래그를 지운 상태)을 잡으면 `work.cancel()`, `runBlocking { work.join() }`으로 정리를 기다린 뒤 `Thread.currentThread().interrupt()`, `WaitInterruptedException`(internal, `InterruptedIOException` 하위) 던짐. 취소면 `IOException("Canceled")`.
- [ ] **Step 4: 통과 확인** `./gradlew :okhttp:testDebugUnitTest --tests '*CoreBridgeTest'`.
- [ ] **Step 5: Commit** `feat: #5 OkHttp 어댑터의 코어 호출 경계와 취소 처리`

### Task 3: 요청 단계 (헤드, 바디 캡처, 적용, 목)

**Files:**
- Create: `.../okhttp/OkHttpCall.kt` (호출 하나: `run`, `endCall` 정확히 한 번), `.../okhttp/RequestBodies.kt` (캡처·미디어 타입 감싸기), `.../okhttp/OkHttpHeaders.kt` (변환), `.../okhttp/MockResponses.kt`
- Modify: `NetworkInterceptorOkHttp.kt` (통과 자리를 `OkHttpCall`로)
- Test: `.../okhttp/RequestStageTest.kt`

**Interfaces:**
- Consumes: `CoreCalls`, `CoreBridge.await`.
- Produces: `internal class OkHttpCall(calls: CoreCalls, chain: Interceptor.Chain, callId: String) { fun run(request: Request): Response }`; `internal object RequestEdits { fun apply(request: Request, head: RequestHead, choice: BodyChoice, logger: InterceptorLogger): Request }`(`RequestHead`와 `Unchanged`·`None`은 테스트가 만들 수 있어 단위 테스트 가능); `internal object MockResponses { fun build(request: Request, status: Int, headers: List<Header>, bytes: ByteArray): Response }`; `internal object RequestBodies { fun presence(body: RequestBody?): BodyPresence; fun capture(body: RequestBody): CapturedBody; fun withMediaType(body: RequestBody, type: MediaType?): RequestBody; fun bodyForMethod(method: String, body: RequestBody?): RequestBody? }`; `internal object OkHttpHeaders { fun toCore(headers: Headers): List<Header>; fun toOkHttp(headers: List<Header>): Headers }`. 응답 단계는 `ResponseStage(calls, callId)`의 `receive(call: Call, response: Response)`·`receiveMock(call: Call, request: Request, decision: RequestDecision.Respond)`로 넘긴다. 이 태스크에서 `ResponseStage`를 최소 형태(`receiveResponse` 뒤 `Deliver` 헤드만 적용)로 만들고 Task 4가 바디 처리를 채운다. `receiveMock`은 `MockResponses.build`로 응답을 만든 뒤 응답 규칙만 적용한다.

- [ ] **Step 1: 실패 테스트** (`TestCore` + MockWebServer, 규칙 JSON은 ktor `modifyRule`과 같은 모양):
  - `mockSkipsServer`: mock `{status:201, headers:[X-Mock:1], body:{utf8,"hi"}}` → `server.requestCount == 0`, 응답 201·헤더·`"hi"`, `hitCount == 1`.
  - `requestSetHeaderAndRemoveHeader`: 서버 요청에 새 헤더 있고 지운 헤더 없음.
  - `requestReplaceBody`: 서버 바디가 새 바이트, `Content-Length`가 새 크기.
  - `requestPatchJson`: `{"a":1}` → 서버 `{"a":2}`.
  - `largeRequestUnchangedSendsAllBytes`: 600000바이트 POST에 `setHeader`만이 아니라 `patchJson` 규칙(NeedBody 유발, `bodyTooLarge`로 실패) → 서버가 600000바이트 전부 받음, `lastErrorReason == "bodyTooLarge"`.
  - `oneShotBodyUntouchedWithoutRules`: `isOneShot() = true`인 바디, 규칙 없음 → `writeTo` 1회, 서버가 받음.
  - `oneShotWithPatchJsonFailsStreaming`: 같은 바디 + `patchJson` → `lastErrorReason == "streamingBody"`, 서버가 원래 바디를 받음.
  - `unparsableContentTypeSentAsGiven`: `setHeader Content-Type json` → 서버 헤더 `json`, WARN 1건.
  - `RequestEditsTest.unparsableUrlAborts`: `apply(request, head{url="http://exa mple/"}, Unchanged, logger)` → `NetworkInterceptorAbortedException`. `getWithBodyAborts`: POST 바디 요청에 `head{method="GET"}`, `Unchanged` → `NetworkInterceptorAbortedException`(cause `IllegalArgumentException`). `postWithNoneGetsEmptyBody`: `head{method="POST"}`, `BodyChoice.None` → 결과 바디 길이 0.
  - `endCallOncePerPath`(`RecordingCalls`): 성공 → `COMPLETED` 1회; mock 규칙 → `COMPLETED` 1회; 서버 연결 실패(`server.shutdown()` 뒤) → `FAILED` 1회.
  - `RequestBodiesTest.bodyForMethod`: `RequestBodies.bodyForMethod("POST", null)`은 길이 0 바디, `("GET", null)`은 `null`. 코어 결정은 `internal` 생성자라 테스트가 만들 수 없으므로 `None`·거부·abort 경로는 이 헬퍼와 Task 5의 중단점 resume으로 확인한다.
- [ ] **Step 2: 실패 확인** `./gradlew :okhttp:testDebugUnitTest --tests '*RequestStageTest' --tests '*RequestEditsTest' --tests '*RequestBodiesTest'` → 컴파일 실패.
- [ ] **Step 3: 구현** — 스펙 "호출 흐름"·"요청 바디"·"요청 헤드 적용"·"목 응답". `callId = "okhttp-" + 32자 16진`(`SecureRandom` 아님, `kotlin.random.Random` 16바이트, ktor와 같음). 캡처 sink: `ForwardingSink`가 아닌 `Sink` 구현이 앞 524289바이트를 `Buffer`에 모으고 넘으면 내부 `CaptureLimitReached` 예외로 멈춤. `endCall`은 `finally`에서 `outcome` 필드로.
- [ ] **Step 4: 통과 확인** `./gradlew :okhttp:testDebugUnitTest` → PASS.
- [ ] **Step 5: Commit** `feat: #5 OkHttp 어댑터 요청 단계(목, 요청 변경)`

### Task 4: 응답 단계 (presence, peek, 디코딩, deliver)

**Files:**
- Create: `.../okhttp/ResponseStage.kt`, `.../okhttp/ResponseBodies.kt` (object: `presence`, `supportsContentEncoding`, `decodeContent`; okio `GzipSource`, `InflaterSource`, 524289바이트 상한)
- Test: `.../okhttp/ResponseStageTest.kt`, `.../okhttp/ResponseBodiesTest.kt`

**Interfaces:**
- Produces: `internal class ResponseStage(calls: CoreCalls, callId: String) { fun receive(call: Call, response: Response): Response; fun receiveMock(call: Call, request: Request, decision: RequestDecision.Respond): Response }`; `internal fun responsePresence(code: Int, headers: Headers): BodyPresence`; `internal fun decodeContent(encoding: String, bytes: ByteArray): ByteArray?`; `internal fun supportsContentEncoding(encoding: String): Boolean`.

- [ ] **Step 1: 실패 테스트**
  - `responseSetStatusAndHeader`, `responseReplaceBody`(`Content-Length` 새 크기, `Content-Encoding` 없음), `responsePatchJson`.
  - `modifyAppliesToMock`: mock + 응답 `setHeader` → 둘 다 반영, 두 규칙 `hitCount == 1`.
  - `largeResponseKeepsAllBytesAfterHeaderEdit`: 600000바이트 응답 + 응답 `setHeader`(헤더 변경 경로)와 응답 `patchJson`(NeedBody 유발)을 같이 → 앱이 새 헤더와 600000바이트 전부, `patchJson` 규칙 `bodyTooLarge`.
  - `noResponseRuleReturnsSameResponse`: 기록용 chain이 돌려준 `Response` 객체와 `===`.
  - `gzipPatchJsonDecodes`: 앱이 `Accept-Encoding: gzip`, 서버 gzip `{"a":1}` → 앱 `{"a":2}`, `Content-Encoding` 없음.
  - `gzipLabelPlainBodyNotReadable`: `bodyNotReadable`, 앱이 원래 바이트.
  - `brotliNotReadable`: `Content-Encoding: br` → `bodyNotReadable`, 원래 바이트.
  - `oversizedGzipTooLarge`: 압축 바디 > 524289바이트(난수 바이트 gzip) → `bodyTooLarge`, 원래 바이트.
  - `eventStreamIsStreaming`: `text/event-stream` + `patchJson` → `streamingBody`, 바디를 읽지 않음(바디 소스를 감싼 기록용 chain에서 읽은 바이트 0).
  - `redirectFinalOnly`: 302 → 200, 응답 `setHeader` 규칙 → 앱 응답에 헤더, `hitCount == 1`, 요청 규칙 `hitCount == 1`.
  - `ResponseBodiesTest`: gzip, zlib deflate, raw deflate, 깨진 gzip → `null`, gzip bomb → 524289바이트에서 멈춤. `ResponseBodies.presence(101, ...) == STREAMING`, `br` → `NOT_READABLE`, `identity` → `READABLE`.
- [ ] **Step 2: 실패 확인** `./gradlew :okhttp:testDebugUnitTest --tests '*ResponseStageTest' --tests '*ResponseBodiesTest'` → FAIL.
- [ ] **Step 3: 구현** — 스펙 "응답". `peekBody(BODY_CAPTURE_LIMIT + 1L)`. `Fail`이면 `response.close()` 뒤 abort 예외. `Replaced`·`None`이면 원래 바디 닫음. `Unchanged`이고 헤드가 같으면 원래 `response` 그대로.
- [ ] **Step 4: 통과 확인** `./gradlew :okhttp:testDebugUnitTest` → PASS.
- [ ] **Step 5: Commit** `feat: #5 OkHttp 어댑터 응답 단계(응답 변경, 압축 해제)`

### Task 5: 중단점·타임아웃·연결 끊김·취소·보고 통합 테스트

**Files:**
- Test: `.../okhttp/BreakpointTest.kt`, `.../okhttp/EndCallTest.kt`

**Interfaces:**
- Consumes: Task 1의 `TestCore`(연결 `MutableStateFlow`, `breakpointTimeoutMilliseconds`, `reporter`), `RecordingCalls`; 코어 `handlers.interceptsObserve`/`interceptsResume`.

- [ ] **Step 1: 테스트** (구독자는 `interceptsObserve(JsonObject(emptyMap()))`을 별도 코루틴에서 수집, `paused` 이벤트의 `interceptId`로 resume):
  - `requestBreakpointContinueWithEdit`: `headers` 교체 → 서버가 새 헤더.
  - `responseBreakpointContinueWithEdit`: `status: 503` → 앱 503.
  - `breakpointAbort`: 앱 `NetworkInterceptorAbortedException`, `endCall(FAILED)` 1회.
  - `breakpointWithoutSubscriberPasses`: 구독 없음 → 바로 통과, `hitCount == 0`.
  - `breakpointTimeoutProceedsOriginal`: `breakpointTimeoutMilliseconds = 200` → 원래 값, 1초 안, 이벤트 `ended`/`timeout`.
  - `disconnectReleasesWaiting`: 대기 중 연결 `false` → 1초 안 원래 값, `ended`/`disconnected`.
  - `notConnectedSkipsRules`: 처음부터 미연결 → 규칙 없이 통과.
  - `cancelWhilePausedEndsCancelledOnce`: 대기 중 `call.cancel()` → `IOException`, 1초 안, `endCall(CANCELLED)` 정확히 1회, `ended`/`cancelled`.
  - `interruptWhilePausedEndsCancelledOnce`: 스레드 `interrupt()` → `InterruptedIOException`, `CANCELLED` 1회, `ended`/`cancelled` 이벤트, 그 뒤 새 구독자가 그 `interceptId`의 `paused`를 받지 않음.
  - `blockedMainThreadStillResumes`: `Dispatchers.setMain(단일 스레드)`, 그 스레드에서 `execute()`로 요청 중단점에 멈춤(메인이 막힘), 테스트 스레드에서 `interceptsResume` continue → 5초 안에 응답.
  - `largeResponseBreakpointContinueKeepsAllBytes`: 600000바이트 응답 + 응답 중단점 continue(수정 없음) → 앱이 600000바이트 전부.
  - `postBreakpointHeaderEditKeepsBody`: POST 요청 중단점 continue 헤더 수정 → 서버가 원래 바디 그대로.
  - `enqueueAbortGoesToOnFailure`: `enqueue` + abort → `onFailure`의 예외가 `NetworkInterceptorAbortedException`.
  - `hitCallIsReported`: `reporter`가 받은 호출 1건(시작·끝 2회 보고는 코어 책임: 받은 `InterceptedCall` 수가 2).
- [ ] **Step 2: 실행** `./gradlew :okhttp:testDebugUnitTest --tests '*BreakpointTest'` → PASS. 이 태스크는 Task 2–4 동작을 코어 중단점과 함께 확인하는 통합 테스트다. 각 동작의 단위 테스트(취소·인터럽트 `CoreBridgeTest`, `endCall` 횟수·거부 `RequestStageTest`·`RequestEditsTest`)는 그 동작을 만든 태스크에 있다. 실패하면 해당 태스크 코드를 고친다.
- [ ] **Step 3: Commit** `test: #5 OkHttp 어댑터 중단점·취소·보고 테스트`

### Task 6: 문서, API 덤프, 전체 검사

**Files:**
- Modify: `plugins/network-interceptor/CLAUDE.md` (모듈 표에 `| :okhttp | io.github.citytexi:network-interceptor-okhttp | OkHttp application Interceptor. Android 전용 |`)
- Modify: `README.md` (OkHttp 절만 추가: 의존 선언, debug/release 연결 예, 최소 4.12.0·4.12.x에서 검증, application interceptor 마지막에 붙임)
- Create: `plugins/network-interceptor/kmp/okhttp/api/okhttp.api` (`./gradlew apiDump`)

- [ ] **Step 1:** 문서 수정. 기존 README 문단은 바꾸지 않는다.
- [ ] **Step 2:** `./gradlew apiDump` → `okhttp/api/okhttp.api`에 공개 타입 두 개만(`NetworkInterceptorOkHttp`, `NetworkInterceptorAbortedException`). 다른 덤프 diff 없음.
- [ ] **Step 3:** `./gradlew ktlintFormat` 뒤 `./gradlew check` → BUILD SUCCESSFUL.
- [ ] **Step 4:** 완료 보고에 수동 확인 체크리스트(스펙 "수동 확인": 목 규칙, 요청 중단점 continue·abort, Network 패널 최종 값, release `core = null` 무변경)를 PR 본문용으로 남긴다.
- [ ] **Step 5: Commit** `docs: #5 OkHttp 어댑터 사용법과 API 덤프`
