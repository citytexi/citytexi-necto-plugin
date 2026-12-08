# network-interceptor KMP 코어와 Ktor 어댑터 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 계약(`plugins/network-interceptor/contract.md`)을 구현한 Kotlin 코어, Ktor 어댑터, Android Necto 등록 모듈을 `io.github.citytexi:network-interceptor-{core,ktor,necto}`로 빌드·테스트할 수 있게 만든다.

**Architecture:** `:core`는 Necto를 모르는 순수 KMP 엔진(규칙 저장, 매칭, 적용 순서, 중단점, 핸들러 로직)이다. `:ktor`는 `:core`에만 의존하는 Ktor 플러그인으로, `HttpRequestPipeline.Send` 바로 앞에 끼운 자체 단계에서 일한다. `:necto`는 Android 전용으로 `NectoPlugin` 등록·패널 리소스·연결 판정·보고를 맡고 앱은 `debugImplementation`으로 넣는다.

**Tech Stack:** Kotlin 2.0.21 Multiplatform, AGP 8.7.3, Gradle 8.14.3, JDK 17, kotlinx-coroutines 1.9.0, kotlinx-serialization-json 1.7.3, kotlinx-atomicfu 0.26.1(공통 코드 잠금), Ktor 3.0.3, OkHttp 4.12.0, Necto Android SDK 0.3.2(JitPack), `com.vanniktech.maven.publish` 0.30.0.

**Spec:** `docs/superpowers/specs/2026-12-08-network-interceptor-kmp-core-design.md`. 동작의 원본은 계약 문서다. 계약 절 번호(§)는 `contract.md` 기준이다.

## Global Constraints

- Gradle 프로젝트 루트: `plugins/network-interceptor/kmp/`. 모든 `./gradlew` 명령은 이 디렉터리에서 실행한다.
- Kotlin 2.0.21, AGP 8.7.3, Gradle 8.14.3, JVM 17, `compileSdk` 35, `minSdk` 26, coroutines 1.9.0, Ktor 3.0.3(컴파일), OkHttp 4.12.0(`compileOnly`).
- 타깃: `:core`·`:ktor`는 `androidTarget()`, `iosArm64()`, `iosSimulatorArm64()`. `:necto`는 Android 라이브러리만. `jvm()` 타깃은 두지 않는다.
- 모든 모듈 `explicitApi()`.
- 좌표/패키지: `:core` → `io.github.citytexi:network-interceptor-core` / `io.github.citytexi.necto.networkinterceptor`; `:ktor` → `io.github.citytexi:network-interceptor-ktor` / `io.github.citytexi.necto.networkinterceptor.ktor`; `:necto` → `io.github.citytexi:network-interceptor-necto` / `io.github.citytexi.necto.networkinterceptor.necto`.
- 아티팩트 버전 = `plugins/network-interceptor/panel/manifest.json`의 `version`(지금 `0.1.0`).
- `:core`와 `:ktor`는 Necto 타입에 의존하지 않는다. Necto(`com.github.toss.necto:necto-android:0.3.2`, `com.github.toss.necto:necto-network-plugin:0.3.2`)는 `:necto`만 `api`로 의존한다.
- 플러그인 `id` `com.citytexi.network-interceptor`, 바인딩 접두어 `necto.device.network-interceptor.`, 모든 `binding.version` `1`.
- 수치: 바디 상한 `524288`, 입력 상한 `57344`바이트, 시작 대기 기본 `3000`ms, 중단점 타임아웃 기본 `30000`ms.
- 표식 헤더 `X-Necto-Interceptor-Pass`, 토큰은 암호학적 난수 128비트 소문자 16진 32자.
- Necto 코드를 복사하지 않는다. 복사가 필요하면 그 파일에 Necto MIT 저작권 고지를 남긴다.
- 커밋: Conventional Commits, 메시지 끝 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. 규칙이 하나도 없거나 Necto 미연결일 때 Ktor 호출의 바디를 읽거나 스트리밍을 막음 → 기대: 바디를 한 바이트도 읽지 않고 그대로 통과. (Task 11 `noRuleCallDoesNotReadBody`)
2. 524288바이트를 넘는 요청·응답에 `patchJson` 규칙 → 기대: `bodyTooLarge`로 원자성 실패, 원래 바디 **전체**가 그대로 전달(잘린 미리보기 아님). (Task 11 `oversizedBodyIsForwardedWhole`)
3. 중단점에서 멈춘 동안 앱이 호출을 취소 → 기대: `ended`/`cancelled` 이벤트, 이후 resume은 `alreadyEnded`, `remaining`은 소비(멈췄으므로 적중). (Task 10 `cancelWhilePausedEndsCancelled`)
4. 저장 파일 쓰기 도중 앱이 죽어 파일이 깨짐 → 기대: 다음 실행에서 빈 목록으로 시작, 깨진 파일은 `rules.json.corrupt-<ms>`로 보존. (Task 6 `corruptFileIsPreservedAndStartsEmpty`)
5. 안쪽 OkHttp 어댑터가 Ktor 엔진과 **다른** OkHttpClient에만 있음 → 기대: Ktor가 표식 헤더를 붙이지 않음(서버에 헤더 없음). (Task 12 `innerAdapterOnOtherClientAddsNoHeader`)

---

## File Structure

```
plugins/network-interceptor/kmp/
  settings.gradle.kts, build.gradle.kts, gradle.properties, gradle/libs.versions.toml, gradlew*, gradle/wrapper/*
  core/build.gradle.kts
  core/src/commonMain/kotlin/io/github/citytexi/necto/networkinterceptor/
    Limits.kt              // BODY_CAPTURE_LIMIT, INPUT_BYTE_LIMIT, PASS_THROUGH_HEADER, PLUGIN_ID
    AdapterApi.kt          // Header, RequestHead, ResponseHead, BodyPresence, CapturedBody, steps/decisions, CallOutcome, AbortReason
    Platform.kt            // ConnectionState, RuleStorage, CallReporter, InterceptedCall, InterceptorLogger, Clock, NetworkInterceptorConfig
    InvalidInputException.kt
    NetworkInterceptorInnerAdapter.kt
    UrlNormalizer.kt       // public fun normalizeUrl
    NetworkInterceptorCore.kt
    internal/Glob.kt, Matcher.kt, Validator.kt, JsonPatch.kt, RuleOperations.kt, EventBody.kt,
             RuleStore.kt, StorageFormat.kt, Gate.kt, BreakpointQueue.kt, Engine.kt, PassThroughTokens.kt, Handlers.kt
  core/src/androidMain/.../FileRuleStorage.kt
  core/src/iosMain/.../FileRuleStorage.kt
  core/src/commonTest/..., core/src/androidUnitTest/...
  ktor/build.gradle.kts
  ktor/src/commonMain/.../ktor/NetworkInterceptorKtor.kt, KtorBodies.kt, EngineInspection.kt (expect), ContentDecoding.kt (expect), NetworkInterceptorAbortedException.kt
  ktor/src/androidMain/.../ktor/EngineInspection.android.kt, ContentDecoding.android.kt
  ktor/src/iosMain/.../ktor/EngineInspection.ios.kt, ContentDecoding.ios.kt
  ktor/src/commonTest/..., ktor/src/androidUnitTest/...
  necto/build.gradle.kts
  necto/src/main/kotlin/.../necto/NetworkInterceptorPlugin.kt, OperationSink.kt, JsonBridge.kt, NectoReporting.kt
  necto/src/main/panel-placeholder/index.html
  necto/src/test/kotlin/...
.github/workflows/kmp.yml
LICENSE, README.md, plugins/network-interceptor/contract.md (§6, §7 수정)
```

---

### Task 1: Gradle 프로젝트, 배포 설정, LICENSE

**Files:**
- Create: `plugins/network-interceptor/kmp/{settings.gradle.kts,build.gradle.kts,gradle.properties,gradle/libs.versions.toml}`, wrapper(Gradle 8.14.3), `core/build.gradle.kts`, `ktor/build.gradle.kts`, `necto/build.gradle.kts`, `core/src/commonMain/.../Limits.kt`, `core/src/commonTest/.../LimitsTest.kt`
- Create: `LICENSE`(MIT, `Copyright (c) 2026 citytexi`)
- Modify: `.gitignore`(`.gradle/`, `build/`, `local.properties`, `.kotlin/`)

**Interfaces:**
- Produces: `public const val PLUGIN_ID: String = "com.citytexi.network-interceptor"`, `BODY_CAPTURE_LIMIT: Int = 524_288`, `INPUT_BYTE_LIMIT: Int = 57_344`, `PASS_THROUGH_HEADER: String = "X-Necto-Interceptor-Pass"` (Limits.kt). 저장소: `mavenCentral()`, `google()`, `maven("https://jitpack.io")`(Necto만, `content { includeGroup("com.github.toss.necto") }`).

- [ ] **Step 1: Write the failing test** `LimitsTest.limitsMatchContract`: 네 상수가 위 값과 같음.
- [ ] **Step 2: Run** `./gradlew :core:testDebugUnitTest` → FAIL(프로젝트 없음 또는 상수 없음).
- [ ] **Step 3: 빌드 구성.** 루트 `build.gradle.kts`에서 `version`을 `../panel/manifest.json`의 `version`으로 읽어(`groovy.json.JsonSlurper`) 모든 모듈에 설정하고 `group = "io.github.citytexi"`. `gradle.properties`에 `version`을 따로 두지 않는다(값이 하나). vanniktech 플러그인으로 POM: name, description, url `https://github.com/citytexi/citytexi-necto-plugin`, license MIT, developer `citytexi`, scm. 서명은 `signAllPublications()`를 `-PsignRelease`일 때만 켠다(로컬 `publishToMavenLocal`이 키 없이 동작). `:necto` POM에 `<repositories>`를 넣지 않는다.
- [ ] **Step 4: Run** `./gradlew :core:testDebugUnitTest :core:compileKotlinIosSimulatorArm64 :ktor:compileKotlinIosSimulatorArm64 :necto:assembleDebug` → PASS.
- [ ] **Step 5: Run** `./gradlew publishToMavenLocal` 후 `ls ~/.m2/repository/io/github/citytexi/` → `network-interceptor-core`, `network-interceptor-ktor`, `network-interceptor-necto` 각 `0.1.0` 존재. `network-interceptor-ktor-0.1.0.pom`(android 변형 포함)에 `necto` 문자열이 없음(`grep -r necto ~/.m2/repository/io/github/citytexi/network-interceptor-ktor*` 결과 없음).
- [ ] **Step 6: Commit** `chore: network-interceptor KMP Gradle 프로젝트와 MIT 라이선스 추가`

### Task 2: 어댑터 API 타입, URL 정규형, glob 매칭

**Files:**
- Create: `core/src/commonMain/.../{AdapterApi.kt,Platform.kt,InvalidInputException.kt,NetworkInterceptorInnerAdapter.kt,UrlNormalizer.kt}`, `internal/{Glob.kt,Matcher.kt}`
- Test: `core/src/commonTest/.../{UrlNormalizerTest.kt,MatcherTest.kt}`

**Interfaces:**
- Produces (설계 문서 "어댑터↔코어 인터페이스" 블록과 이름·형태 동일): `Header`, `RequestHead`, `ResponseHead`, `BodyPresence { NONE, READABLE, STREAMING, NOT_READABLE }`, `CapturedBody`, `RequestStep`/`RequestDecision.{Proceed,Respond,Fail}`, `ResponseStep`/`ResponseDecision.{Deliver,Fail}`, `BodyChoice.{Unchanged,Replaced,None}`, `CallOutcome { COMPLETED, FAILED, CANCELLED }`, `public class AbortReason(public val message: String)`.
- Produces (Platform.kt): `ConnectionState { val isConnected: StateFlow<Boolean> }`, `RuleStorage { suspend fun read(): ByteArray?; suspend fun write(bytes: ByteArray) }`, `CallReporter { fun report(call: InterceptedCall) }`, `InterceptedCall(id: String, state: InterceptedCall.State /* STARTED, COMPLETED, FAILED */, method: String, url: String, startedAtMilliseconds: Long, requestHeaders: List<Header>, requestBody: CapturedBody?, status: Int?, responseHeaders: List<Header>, responseBody: CapturedBody?, durationMilliseconds: Long?, errorSummary: String?)`, `InterceptorLogger { fun log(level: Level, message: String); enum Level { DEBUG, INFO, WARN, ERROR }; companion val None }`, `Clock { fun nowEpochMilliseconds(): Long; companion val System }`, `NetworkInterceptorConfig(startupWaitMilliseconds: Long = 3_000, breakpointTimeoutMilliseconds: Long = 30_000)`. 모두 일반 클래스(data class 아님).
- Produces: `public class InvalidInputException(message: String) : Exception(message)`, `public interface NetworkInterceptorInnerAdapter`(멤버 없음), `public fun normalizeUrl(url: String): String`.
- Produces (internal): `internal object Glob { fun isValid(pattern: String): Boolean; fun matches(pattern: String, text: String): Boolean }`, `internal fun ruleMatches(match: JsonObject, method: String, normalizedUrl: String): Boolean`(match JSON은 계약 §5 형태).

- [ ] **Step 1: Write failing tests.** `UrlNormalizerTest.contractTable`: 계약 §4 표 네 줄(`HTTPS://API.Example.com:443/users?id=1#top` → `https://api.example.com/users?id=1` 등) 그대로. 추가: `http://h:80/` → `http://h/`, `https://h:8080` → `https://h:8080/`, `https://h/a/./b/../c` 그대로, `https://h/?` 그대로, `https://h/%41` → `https://h/A`, `https://h/%3a` → `https://h/%3A`. `MatcherTest`: `*`는 모든 URL; `https://a/*/p`는 `https://a/x/y/p`에 맞음(`*`가 `/` 포함); `?` 한 글자; `\*`는 문자 `*`; 부분 일치 아님(`https://a/x`는 `https://a/xy`에 안 맞음); `Glob.isValid("abc\\")`는 false; `exact`는 전체 동일만; `match.method` `GET`은 `POST`에 안 맞음, 생략하면 모든 메서드; 대소문자 구분(`https://A/`≠`https://a/`).
- [ ] **Step 2: Run** `./gradlew :core:testDebugUnitTest --tests '*UrlNormalizerTest*' --tests '*MatcherTest*'` → FAIL.
- [ ] **Step 3: Implement.** `normalizeUrl`은 문자열을 직접 파싱(scheme `://` authority path query fragment). 플랫폼 URL 파서를 쓰지 않는다(계약 §4-6 "그 밖은 그대로"를 지키려면 재직렬화하면 안 됨). glob은 백트래킹 없는 반복 매처(`*` 위치 기억 방식)로 O(n·m) 보장.
- [ ] **Step 4: Run** 같은 명령 → PASS. `./gradlew :core:iosSimulatorArm64Test` → PASS.
- [ ] **Step 5: Commit** `feat: network-interceptor 코어 어댑터 API, URL 정규형, glob 매칭`

### Task 3: 입력 검사 (계약 §9)

**Files:**
- Create: `core/src/commonMain/.../internal/Validator.kt`
- Test: `core/src/commonTest/.../ValidatorTest.kt`

**Interfaces:**
- Produces: `internal object Validator { fun checkRulesSet(input: JsonObject); fun checkResume(input: JsonObject, paused: PausedSnapshot); fun serializedByteCount(element: JsonElement): Int; fun decodeBody(body: JsonObject): ByteArray }`. 실패는 `InvalidInputException`(사람이 읽는 사유). `PausedSnapshot(target: String, requestBodyEditable: Boolean, responseBodyEditable: Boolean)`는 Task 9가 만든다; 이 Task에서 internal class로 정의한다.

- [ ] **Step 1: Write failing tests** — 계약 §9 목록을 한 항목당 한 테스트로: `mockWithoutResponse`, `mockWithTarget`, `breakpointWithOperations`, `modifyWithResponse`, `setStatusOnRequest`, `setStatusOutOfRange`(99, 1000), `setStatusNonInteger`(`"200"`), `setHeaderBadName`(`"X Bad"`), `setHeaderBadValue`(값에 `\n`, `é`), `patchMoveWithoutFrom`, `patchAddWithoutValue`, `patchBadPointer`(`"a/b"`), `globEndingWithBackslash`, `methodLowercase`(`"get"`), `bodyBadBase64`, `bodyTooLarge`(디코딩 524289바이트), `inputOverLimit`(직렬화 57345바이트), `mockHeadersBad`. resume: `fieldNotMatchingTarget`, `bodyOnTruncated`, `abortWithEdits`, `badUrl`(`"ftp://x"`, `"/rel"`), `badMethod`. 통과 케이스: 계약 문서의 `rules.set input`·`intercepts.resume input` 예시(비 `invalid`)를 그대로 넣어 예외 없음. `serializedByteCount`: `{"a":"é/"}` → 11(공백 없음, `é`는 2바이트, `/` 이스케이프 없음).
- [ ] **Step 2: Run** `./gradlew :core:testDebugUnitTest --tests '*ValidatorTest*'` → FAIL.
- [ ] **Step 3: Implement** 검사 함수들. 크기는 `Json.encodeToString(JsonElement)`의 UTF-8 바이트 수(kotlinx 기본 출력이 계약 §3 정의와 같음을 위 테스트가 고정).
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat: network-interceptor 코어 입력 검사`

### Task 4: JSON Patch와 규칙 operation (원자성)

**Files:**
- Create: `core/src/commonMain/.../internal/{JsonPatch.kt,RuleOperations.kt}`
- Test: `core/src/commonTest/.../{JsonPatchTest.kt,RuleOperationsTest.kt}`

**Interfaces:**
- Produces: `internal object JsonPatch { fun apply(doc: JsonElement, patch: JsonArray): JsonElement }`(실패 시 `PatchFailure`). `internal class Message(var status: Int?, var headers: List<Header>, var body: BodyState)`, `internal sealed interface BodyState { object Absent; class Bytes(val bytes: ByteArray, val isTruncated: Boolean); object Streaming; object NotReadable; object NotCaptured }`. `internal fun applyOperations(target: Message, operations: JsonArray): OperationResult` → `OperationResult.Applied(Message 사본)` | `OperationResult.Failed(reason: String, message: String)`, `reason`은 `bodyTooLarge | bodyNotJson | patchFailed | streamingBody | bodyNotReadable`. `internal fun needsBodyContent(operations: JsonArray): Boolean`(`patchJson` 있으면 true).

- [ ] **Step 1: Write failing tests.** JsonPatch: RFC 6902 Appendix A의 예 중 add/remove/replace/move/copy/test 각 1개 이상, 배열 `-` 추가, `~0`/`~1` 이스케이프, 없는 경로 remove → 실패, test 불일치 → 실패. RuleOperations: `setHeader`는 같은 이름(대소문자 무시) 모두 지우고 하나; `removeHeader`; `replaceBody`는 잘린 바디에도 적용; `patchJson`이 잘린 바디면 `bodyTooLarge`, 바디 없음/비JSON이면 `bodyNotJson`, `Streaming`이면 `streamingBody`, `NotReadable`이면 `bodyNotReadable`; 두 번째 op 실패 시 첫 op 효과도 없음(원본 `Message` 불변).
- [ ] **Step 2: Run** `./gradlew :core:testDebugUnitTest --tests '*JsonPatchTest*' --tests '*RuleOperationsTest*'` → FAIL.
- [ ] **Step 3: Implement.** 사본에 적용, 모두 성공하면 사본 반환. `patchJson` 재직렬화는 공백 없는 kotlinx 출력.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat: network-interceptor 규칙 operation과 JSON Patch`

### Task 5: 이벤트 Body 생성 (계약 §4)

**Files:**
- Create: `core/src/commonMain/.../internal/EventBody.kt`
- Test: `core/src/commonTest/.../EventBodyTest.kt`

**Interfaces:**
- Produces: `internal fun eventBody(captured: CapturedBody): JsonObject`(`encoding`, `data`, `byteCount`, `isTruncated` 항상 포함), `internal fun bodyUnavailable(presence: BodyPresence): String?`(`STREAMING`→`"streamingBody"`, `NOT_READABLE`→`"notReadable"`).

- [ ] **Step 1: Write failing tests.** 유효 UTF-8 → `utf8`; 비UTF-8 → `base64`; 빈 바디 → `data:""`, `byteCount:0`; 잘림 + 끝이 3바이트 문자 중간(앞 524286바이트 ASCII + `€` 3바이트 중 2바이트) → `utf8`, `data` 길이 524286, `isTruncated:true`, `byteCount`는 입력값 유지; 잘림 + 끝 떼어도 무효 → 전체 524288바이트 `base64`.
- [ ] **Step 2: Run** `./gradlew :core:testDebugUnitTest --tests '*EventBodyTest*'` → FAIL.
- [ ] **Step 3: Implement.** UTF-8 검증은 직접 구현(공통 코드, 플랫폼 디코더의 대체 문자 동작에 의존하지 않음).
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat: network-interceptor 이벤트 바디 인코딩`

### Task 6: 규칙 저장소, 저장 형식, `remaining` 예약, 파일 저장

**Files:**
- Create: `core/src/commonMain/.../internal/{RuleStore.kt,StorageFormat.kt}`, `core/src/androidMain/.../FileRuleStorage.kt`, `core/src/iosMain/.../FileRuleStorage.kt`
- Test: `core/src/commonTest/.../{RuleStoreTest.kt,StorageFormatTest.kt}`, `core/src/androidUnitTest/.../FileRuleStorageTest.kt`

**Interfaces:**
- Consumes: `RuleStorage`, `Clock`, `InterceptorLogger`(Task 2).
- Produces: `internal class RuleStore(storage: RuleStorage, clock: Clock, logger: InterceptorLogger, scope: CoroutineScope)` with `suspend fun load()`, `fun snapshot(): List<StoredRule>`, `suspend fun set(rule: JsonObject, index: Int?): StoredRule`, `suspend fun remove(id: String): Boolean`, `fun reserve(ruleId: String): Reservation?`(무제한 규칙은 `Reservation.Unlimited`, 소진되면 null), `fun consume(r: Reservation)`(hitCount+1, lastHit, remaining−1, 0이면 `enabled=false`), `fun release(r: Reservation)`, `fun recordError(ruleId: String, reason: String, message: String)`. `internal class StoredRule(val rule: JsonObject, val hitCount: Long, val lastHitAtMilliseconds: Long?, val lastError: JsonObject?, val extra: JsonObject)` + `fun toOutput(): JsonObject`(계약 §5 출력 전용 필드 병합). `StorageFormat.encode/decode`(형식 `{ "formatVersion": 1, "rules": [ { "rule", "hitCount", "lastHitAtMilliseconds"?, "lastError"? } ] }`, 모르는 최상위·항목 필드 보존).
- Produces: Android `public class FileRuleStorage(file: java.io.File) : RuleStorage` + `public companion object { public fun default(context: android.content.Context): FileRuleStorage }`(`noBackupFilesDir/necto-network-interceptor/rules.json`). iOS `public class FileRuleStorage(path: String) : RuleStorage` + `companion fun default(): FileRuleStorage`(Application Support `/necto-network-interceptor/rules.json`). 둘 다 임시 파일 쓰고 이름 바꾸기.

- [ ] **Step 1: Write failing tests.** RuleStore: 계약 §3 `index` 예 세 개(`[a,b,c]`에서 `a`를 `index:2` → `[b,c,a]`, 새 `d` `index:1` → `[a,d,b,c]`, `index:9` → 맨 뒤); 교체 시 `hitCount` 유지·`lastError` 삭제; `remaining:1`에 `reserve` 두 번 → 두 번째 null; `release` 후 다시 `reserve` 가능, `enabled` 불변; `consume`으로 0 → `enabled:false`, `remaining:0`; 동시성: `remaining:1` 규칙에 `Dispatchers.Default`에서 1000개 코루틴이 `reserve` → 정확히 1개 성공. StorageFormat: 모르는 필드(`"future": {"x":1}` 최상위와 항목 안) 왕복 보존; `formatVersion: 2` 파일도 읽고 다시 쓸 때 보존. `corruptFileIsPreservedAndStartsEmpty`(Review Focus 4): 가짜 storage가 `"{not json"` → `load()` 후 목록 비어 있음, storage에 `preserveCorrupt` 호출됨 — 이를 위해 `RuleStorage`에 `suspend fun preserveCorrupt(bytes: ByteArray) {}` 기본 메서드를 더한다(Android/iOS 구현은 `rules.json.corrupt-<epochMs>`로 이름 바꿈). FileRuleStorageTest(Robolectric 없이 `java.io.File` 임시 디렉터리): 쓰기·읽기 왕복, `preserveCorrupt` 파일 생성.
- [ ] **Step 2: Run** `./gradlew :core:testDebugUnitTest --tests '*RuleStore*' --tests '*StorageFormat*' --tests '*FileRuleStorage*'` → FAIL.
- [ ] **Step 3: Implement.** 목록과 예약 상태는 `kotlinx.atomicfu.locks.SynchronizedObject` + `synchronized` 하나로 보호(`reserve`/`consume`/`release`는 suspend가 아님). 저장 I/O는 잠금 밖 `scope`에서. `set`/`remove`는 즉시 저장, 적중·에러는 500ms 디바운스 저장.
- [ ] **Step 4: Run** → PASS, `./gradlew :core:iosSimulatorArm64Test` → PASS.
- [ ] **Step 5: Commit** `feat: network-interceptor 규칙 저장소와 파일 저장`

### Task 7: `rules.*` 핸들러

**Files:**
- Create: `core/src/commonMain/.../internal/Handlers.kt`(rules 부분), `NetworkInterceptorCore.kt`(생성자와 `handlers`만)
- Test: `core/src/commonTest/.../RulesHandlersTest.kt`

**Interfaces:**
- Produces: `public class NetworkInterceptorCore(storage: RuleStorage, connection: ConnectionState, config: NetworkInterceptorConfig = NetworkInterceptorConfig(), reporter: CallReporter? = null, logger: InterceptorLogger = InterceptorLogger.None, clock: Clock = Clock.System, scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default))` with `public val handlers: InterceptorHandlers`. `public interface InterceptorHandlers { suspend fun rulesList(input: JsonElement): JsonElement; suspend fun rulesSet(input: JsonElement): JsonElement; suspend fun rulesRemove(input: JsonElement): JsonElement; suspend fun interceptsResume(input: JsonElement): JsonElement; fun interceptsObserve(input: JsonElement): Flow<JsonElement> }`(이 Task는 `rules*` 세 메서드만 선언·구현하고, `interceptsResume`·`interceptsObserve`는 Task 9가 인터페이스에 더한다). 코어는 생성 시 `scope`에서 `RuleStore.load()`를 시작하고, 모든 핸들러·어댑터 함수는 로드 완료를 기다린다.

- [ ] **Step 1: Write failing tests.** `rules.set` 후 `rules.list`가 순서·출력 전용 필드(`hitCount:0`)를 포함; 거부된 `rules.set`(Task 3 거부 케이스 하나) 뒤 목록 불변; `rules.remove` 없는 id → `{"removed":false}`; `remaining:0`으로 다시 켜기 → 거부; 계약 `rules.set output` 예시와 같은 모양.
- [ ] **Step 2: Run** `./gradlew :core:testDebugUnitTest --tests '*RulesHandlersTest*'` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat: network-interceptor rules 핸들러`

### Task 8: 연결·구독자·시작 대기 (Gate)

**Files:**
- Create: `core/src/commonMain/.../internal/Gate.kt`
- Test: `core/src/commonTest/.../GateTest.kt`

**Interfaces:**
- Produces: `internal class Gate(connection: ConnectionState, startupWaitMilliseconds: Long, scope: CoroutineScope)` with `val isConnected: Boolean`, `val subscriberCount: StateFlow<Int>`, `fun addSubscriber(): () -> Unit`(해제 함수), `suspend fun awaitConnectionForStartup(): Boolean`(창 안이면 연결되거나 창이 닫힐 때까지 suspend; 연결되면 true), `suspend fun awaitSubscriberForStartup(): Boolean`, `val disconnects: Flow<Unit>`(`true→false` 전이마다). 창 기준점은 `Gate` 생성 시각(코루틴 가상 시간).

- [ ] **Step 1: Write failing tests** (`runTest`, `backgroundScope`): 2900ms 시점 호출은 100ms 뒤 false로 끝남; 창 안에서 1000ms에 연결 → 그 시점 true; 창 닫힌 뒤 호출은 즉시(가상 시간 0 경과) false; 연결 상태에서 즉시 true; `addSubscriber` 해제 후 `subscriberCount` 0; `disconnects`가 끊김마다 한 번.
- [ ] **Step 2: Run** `./gradlew :core:testDebugUnitTest --tests '*GateTest*'` → FAIL.
- [ ] **Step 3: Implement** `StateFlow` + `withTimeoutOrNull(남은 창)`.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat: network-interceptor 연결 판정과 시작 대기`

### Task 9: 중단점 대기열, `intercepts.observe`·`intercepts.resume`

**Files:**
- Create: `core/src/commonMain/.../internal/BreakpointQueue.kt`; Modify: `internal/Handlers.kt`
- Test: `core/src/commonTest/.../BreakpointQueueTest.kt`

**Interfaces:**
- Consumes: `Gate`(Task 8), `Validator.checkResume`, `eventBody`(Task 5).
- Produces: `internal class BreakpointQueue(clock: Clock, timeoutMilliseconds: Long, gate: Gate, scope: CoroutineScope)` with `suspend fun pause(ruleId: String, target: String, request: JsonObject, response: JsonObject?, snapshot: PausedSnapshot): PauseResult`. `PauseResult.Continue(requestEdit: JsonObject?, responseEdit: JsonObject?)` | `PauseResult.Abort` | `PauseResult.Original(reason: String /* timeout, disconnected */)`. 호출 취소 시 `ended`/`cancelled`를 내고 `CancellationException`을 다시 던진다. `fun observe(): Flow<JsonElement>`(구독 등록 → 스냅샷 `paused`(남은 시간 재측정) → 실시간). `fun resume(input: JsonObject): JsonObject`(`{"resumed":true}` | `{"resumed":false,"reason":"notFound"|"alreadyEnded"}`; 검사 실패는 `InvalidInputException`, 중단점 유지).

- [ ] **Step 1: Write failing tests.** `paused` 이벤트 필드(계약 §7 예시 모양, `remainingMilliseconds` = 30000); 30000ms 경과 → `Original("timeout")` + `ended/timeout`; resume `continue` 수정 → `Continue(edit)` + `ended/resumed`; 두 번째 resume → `alreadyEnded`; 없는 id → `notFound`; 거부된 resume 뒤에도 대기 유지; 연결 끊김 → `Original("disconnected")`; `cancelWhilePausedEndsCancelled`(Review Focus 3, 큐 수준: 취소 → `ended/cancelled`, 이후 resume `alreadyEnded`); 늦은 구독자가 대기 중 중단점을 `paused`로 받고 `remainingMilliseconds`가 경과만큼 줄어 있음; 구독 시작과 새 pause가 겹쳐도 같은 `paused`가 두 번 오지 않음; 두 구독자 모두 같은 이벤트.
- [ ] **Step 2: Run** `./gradlew :core:testDebugUnitTest --tests '*BreakpointQueueTest*'` → FAIL.
- [ ] **Step 3: Implement.** 끝내기는 `CompletableDeferred.complete`의 반환값으로 하나만 이기게 한다. `observe`는 `channelFlow`에서 잠금 아래 구독자 등록과 스냅샷을 한 번에, `awaitClose`에서 `Gate` 구독자 해제.
- [ ] **Step 4: Run** → PASS.
- [ ] **Step 5: Commit** `feat: network-interceptor 중단점 대기열과 intercepts 핸들러`

### Task 10: 엔진 (어댑터 API, 적용 순서, 적중, 보고, 표식 토큰)

**Files:**
- Create: `core/src/commonMain/.../internal/{Engine.kt,PassThroughTokens.kt}`; Modify: `NetworkInterceptorCore.kt`(어댑터 함수 위임)
- Test: `core/src/commonTest/.../{EngineOrderTest.kt,EngineConditionsTest.kt,EngineBodyTest.kt,PassThroughTokensTest.kt}`

**Interfaces:**
- Consumes: Task 2–9 전부.
- Produces: `NetworkInterceptorCore`의 `beginCall`, `provideRequestBody`, `receiveResponse`, `provideResponseBody`, `endCall`, `issuePassThroughToken(callId): String`, `isPassThrough(token): Boolean`(설계 문서 시그니처 그대로). 단계는 `internal interface Stage { suspend fun run(call: CallState): StageResult }`의 목록(요청: modify, breakpoint, mock / 응답: modify, breakpoint)으로 둔다.

- [ ] **Step 1: Write failing tests.** 테스트 헬퍼 `FakeConnection(MutableStateFlow)`, 메모리 storage, `runTest` 가상 시간.
  - EngineOrderTest: 계약 §6 1–5단계 — 요청 modify 둘 다 순서대로 적용; 요청 중단점의 `paused.request`에 1단계 반영; 맞는 mock 둘 중 첫 번째만 쓰고 두 번째 `hitCount` 0; mock 응답에 응답 modify 적용; abort 후 3–5단계 없음(`Fail`); 1단계에서 URL을 바꿔도 3단계 매칭은 원래 URL 기준; 원자성 실패 규칙은 건너뛰고 다음 규칙 적용, `lastError` 기록, `remaining` 불변.
  - EngineConditionsTest: 미연결·대기 대상 아님 → 즉시 `Proceed(원래, Unchanged)`; 맞는 `enabled` 규칙 + 창 안 → 연결 시 적용; 창 닫힘 → 규칙 없이 진행, 로그 1회, 적중 없음; 응답 단계 미연결 → 즉시 `Deliver(원래, Unchanged)`(요청 단계에서 적용했어도); 구독자 없는 중단점 → 통과, `remaining` 불변; `cancelWhilePausedEndsCancelled`: 응답 중단점 대기 중 `beginCall` 코루틴 취소 + `endCall(CANCELLED)` → `ended/cancelled`, `hitCount` 1, `remaining` 소비.
  - EngineBodyTest: `patchJson` 규칙 + `READABLE` → `NeedBody`; 규칙 없음 → `NeedBody` 아님(`noRuleNoNeedBody`); `STREAMING` + `patchJson` → `NeedBody` 아님, `streamingBody` 실패; 잘린 `CapturedBody` + `patchJson` → `bodyTooLarge`, 결정 바디 `Unchanged`; 중단점 + 잘린 바디 → resume `body` 거부; `respond` 뒤 `receiveResponse`에 mock 바디가 원래 바디.
  - 보고: `reporter`에 적중한 호출만 `STARTED`(요청 단계 끝)와 `COMPLETED`/`FAILED`(`endCall`) 두 번, 적중 없는 호출은 0번.
  - PassThroughTokensTest: 토큰 32자 소문자 16진; `endCall` 전 `isPassThrough` 여러 번 true; `endCall` 뒤 false; 임의 문자열 false.
- [ ] **Step 2: Run** `./gradlew :core:testDebugUnitTest --tests '*Engine*' --tests '*PassThroughTokensTest*'` → FAIL.
- [ ] **Step 3: Implement.** 호출 상태는 `callId` 맵(잠금 보호). 토큰 난수는 `kotlin.random.Random`이 아니라 플랫폼 보안 난수(`expect fun secureRandomBytes(n: Int): ByteArray`: Android `java.security.SecureRandom`, iOS `SecRandomCopyBytes`).
- [ ] **Step 4: Run** `./gradlew :core:testDebugUnitTest :core:iosSimulatorArm64Test` → PASS.
- [ ] **Step 5: Commit** `feat: network-interceptor 엔진과 표식 토큰`

### Task 11: Ktor 플러그인 (commonMain)

**Files:**
- Create: `ktor/src/commonMain/.../ktor/{NetworkInterceptorKtor.kt,KtorBodies.kt,NetworkInterceptorAbortedException.kt,EngineInspection.kt,ContentDecoding.kt}`, `ktor/src/iosMain/.../ktor/{EngineInspection.ios.kt,ContentDecoding.ios.kt}`, `ktor/src/androidMain/...`의 actual 자리(Task 12에서 채움, 여기서는 `false`/`null`)
- Test: `ktor/src/commonTest/.../ktor/KtorPluginTest.kt`

**Interfaces:**
- Consumes: `NetworkInterceptorCore`의 어댑터 함수, `normalizeUrl`, `BODY_CAPTURE_LIMIT`, `PASS_THROUGH_HEADER`.
- Produces: `public class NetworkInterceptorKtorConfig { public var core: NetworkInterceptorCore? = null }`, `public val NetworkInterceptorKtor: ClientPlugin<NetworkInterceptorKtorConfig>`, `public class NetworkInterceptorAbortedException(message: String) : kotlinx.io.IOException(message)`. `internal expect fun engineHasInnerAdapter(engine: HttpClientEngine): Boolean`, `internal expect fun decodeContent(encoding: String, bytes: ByteArray): ByteArray?`(지원 안 하면 null).

- [ ] **Step 1: Write failing tests** (`MockEngine`, 코어는 연결된 `FakeConnection`과 메모리 storage):
  - `coreNullPassesThrough`, `mockRuleReturnsMockWithoutHittingEngine`(MockEngine 호출 0회), `requestModifyReachesEngine`, `responseModifyReachesApp`, `requestBreakpointResumeWithEdit`(observe 구독 → paused → resume 수정 → 엔진이 수정값 받음), `abortThrowsAbortedException`(`IOException` 하위, 메시지에 `network-interceptor`).
  - `noRuleCallDoesNotReadBody`(Review Focus 1): 요청 바디가 읽히면 실패하는 `WriteChannelContent`와 응답 채널을 추적; 규칙 없음·미연결 둘 다 읽은 바이트 0.
  - `oversizedBodyIsForwardedWhole`(Review Focus 2): 600000바이트 요청·응답 + `patchJson` 규칙 → 엔진·앱이 받은 바이트가 원본 600000바이트와 같음, 규칙 `lastError.reason == "bodyTooLarge"`.
  - `cancelCallsEndCallCancelled`: 중단점 대기 중 요청 코루틴 취소 → 코어에 `ended/cancelled`.
  - `streamingResponseIsNotBuffered`: `Content-Type: text/event-stream` 응답 + 응답 중단점 → `paused.response.bodyUnavailable == "streamingBody"`, 앱은 바디를 스트림으로 받음.
- [ ] **Step 2: Run** `./gradlew :ktor:testDebugUnitTest` → FAIL.
- [ ] **Step 3: Implement.** `on(Send)`. 요청 헤드는 앱이 설정한 헤더(`request.headers`)와 `OutgoingContent.headers`, `contentType`. 바디 버퍼링은 `NeedBody`일 때만 `KtorBodies.capture(content, BODY_CAPTURE_LIMIT + 1)`로 하고 `Unchanged`면 "앞부분 + 나머지 채널"을 이어 붙인 `OutgoingContent`로 교체. 목·바뀐 응답 생성에 Ktor 내부 API가 필요하면 `KtorBodies.kt` 한 파일에만 둔다. `endCall`은 `try/finally`에서 정확히 한 번(`CancellationException` → `CANCELLED`, 그 밖 예외 → `FAILED`). `engineHasInnerAdapter(client.engine)`은 설치 때 한 번 계산하고, true일 때만 엔진에 넘기는 요청에 `PASS_THROUGH_HEADER: issuePassThroughToken(callId)`를 붙인다. 응답 `Content-Encoding`이 있으면 `decodeContent`로 풀어 코어에 넘기고, null이면 `BodyPresence.NOT_READABLE`.
- [ ] **Step 4: Run** `./gradlew :ktor:testDebugUnitTest :ktor:iosSimulatorArm64Test` → PASS.
- [ ] **Step 5: Commit** `feat: network-interceptor Ktor 플러그인`

### Task 12: Ktor Android 연동 (OkHttp 엔진, 리다이렉트, 재시도, gzip, 표식)

**Files:**
- Modify: `ktor/src/androidMain/.../ktor/{EngineInspection.android.kt,ContentDecoding.android.kt}`, `ktor/build.gradle.kts`(`compileOnly` OkHttp 엔진, `testImplementation` `ktor-client-okhttp`, `mockwebserver:4.12.0`, `-PktorTestVersion`)
- Test: `ktor/src/androidUnitTest/.../ktor/{OkHttpEngineTest.kt,EngineInspectionTest.kt}`

**Interfaces:**
- Consumes: `NetworkInterceptorInnerAdapter`(Task 2), Task 11 expect 선언.
- Produces: OkHttp 엔진 감지 규칙(설계 문서 "한 호출 한 번 표식"): 엔진 클래스 이름이 `io.ktor.client.engine.okhttp.OkHttpEngine`일 때만 OkHttp 타입에 접근; `OkHttpConfig.preconfigured?.interceptors`와 `OkHttpClient.Builder().apply(config.config).interceptors()`에 `NetworkInterceptorInnerAdapter` 구현체가 있으면 true. `decodeContent`: `gzip`, `x-gzip`, `deflate`는 `java.util.zip`으로 풀고 그 밖은 null.

- [ ] **Step 1: Write failing tests** (`MockWebServer`):
  - `redirectAppliesResponseRulesToFinalOnly`: 302 → 200; 응답 modify 규칙이 최종 200에만 적용, 요청 매칭은 원래 URL로 한 번(규칙 `hitCount` 1).
  - `retryIsOneCall`: `HttpRequestRetry`를 먼저 설치하고 우리 플러그인을 나중에 설치, 서버가 503 후 200 → 요청 modify `hitCount` 1. KDoc에 이 설치 순서를 적는다.
  - `gzipResponseIsDecodedForPatch`: `Content-Encoding: gzip` JSON + `patchJson` → 앱이 받은 바디는 패치된 평문, `Content-Encoding` 없음, `Content-Length` 일치.
  - `innerAdapterGetsTokenAndServerSeesNoHeader`: 엔진 `config { addInterceptor(FakeInner()) }`(`FakeInner : Interceptor, NetworkInterceptorInnerAdapter`가 헤더를 읽어 `core.isPassThrough` 확인 후 지움) → `FakeInner`가 true를 봄, 서버 요청에 `X-Necto-Interceptor-Pass` 없음.
  - `innerAdapterOnOtherClientAddsNoHeader`(Review Focus 5): 다른 `OkHttpClient`에만 `FakeInner`, Ktor 엔진에는 없음 → 서버 요청에 헤더 없음.
  - `noInnerAdapterAddsNoHeader`, EngineInspectionTest: `preconfigured`에 `FakeInner` → true; CIO 등 다른 엔진 → false(클래스 없음 예외 없이).
- [ ] **Step 2: Run** `./gradlew :ktor:testDebugUnitTest` → FAIL.
- [ ] **Step 3: Implement.** `build.gradle.kts`: `providers.gradleProperty("ktorTestVersion")`가 있으면 `androidUnitTest` 런타임 클래스패스의 `io.ktor` 그룹을 그 버전으로(Necto `KtorCapture`와 같은 방식).
- [ ] **Step 4: Run** `./gradlew :ktor:testDebugUnitTest` → PASS. `./gradlew :ktor:testDebugUnitTest -PktorTestVersion=3.6.2` → PASS.
- [ ] **Step 5: Commit** `feat: network-interceptor Ktor OkHttp 엔진 연동과 표식 감지`

### Task 13: `:necto` 모듈 (등록, 스키마, 연결, 보고, 패널 리소스)

**Files:**
- Create: `necto/src/main/kotlin/.../necto/{NetworkInterceptorPlugin.kt,OperationSink.kt,JsonBridge.kt,NectoReporting.kt}`, `necto/src/main/panel-placeholder/index.html`; Modify: `necto/build.gradle.kts`(패널 리소스 태스크)
- Test: `necto/src/test/kotlin/.../necto/{RegistrationTest.kt,ContractConformanceTest.kt,JsonBridgeTest.kt,PanelResourcesTest.kt}`

**Interfaces:**
- Consumes: `NetworkInterceptorCore`, `InterceptorHandlers`, `FileRuleStorage.default`, `CallReporter`, `InvalidInputException`, `PLUGIN_ID`.
- Produces: `public class NetworkInterceptorPlugin(context: Context, config: NetworkInterceptorConfig = NetworkInterceptorConfig(), reporting: NectoNetworkReporting? = null) : NectoPlugin` with `public val core: NetworkInterceptorCore`, `id = PLUGIN_ID`, `panel = NectoPluginPanel.resources("necto-panels/com.citytexi.network-interceptor")`. `internal interface OperationSink { fun handle(name: String, version: Int, inputSchema: JsonObject, outputSchema: JsonObject, body: suspend (JsonElement) -> JsonElement); fun stream(name: String, version: Int, inputSchema: JsonObject, outputSchema: JsonObject, body: suspend (JsonElement, suspend (JsonElement) -> Unit) -> Unit) }`, `internal fun registerOperations(core: NetworkInterceptorCore, manifest: JsonObject, sink: OperationSink)`. `register(necto)`은 `NectoRegistrar`를 감싼 `OperationSink`로 `registerOperations`를 부른다(`NectoRegistrar` 생성자가 internal이라 테스트는 가짜 sink를 쓴다). `JsonBridge`: `NectoJsonValue` ↔ `JsonElement` 양방향.

- [ ] **Step 1: Write failing tests.**
  - RegistrationTest: 가짜 sink에 5개 등록 — 이름 `rules.list`, `rules.set`, `rules.remove`, `intercepts.resume`(handle)와 `intercepts.observe`(stream), 모두 version 1, 스키마가 manifest의 해당 operation `inputSchema`/`outputSchema`와 같음. `rules.set` 거부 입력 → `NectoBridgeError`이고 `code == NectoBridgeErrorCode.INVALID_INPUT`. 연결: `internal fun nectoConnection(status: StateFlow<NectoSDK.Status>, host: () -> NectoHost?, scope: CoroutineScope): ConnectionState`를 분리해 테스트는 가짜 `MutableStateFlow`로 `Stopped`→연결→`Stopped` 전이 시 `isConnected`가 `false→true→false`인지 본다. 플러그인은 `NectoSDK.status`, `{ NectoSDK.host }`를 넘긴다.
  - ContractConformanceTest: `contract.md`의 `json <op> input` 예시(비 invalid)를 핸들러에 넣고 출력이 manifest 출력 스키마를 `im.toss.necto.model.NectoJsonSchema.validate(...) == null`로 통과; `json <op> output` 예시가 같은 검증기를 통과. 파일 경로는 Gradle `systemProperty("networkInterceptor.contract", ...)`, `("networkInterceptor.manifest", ...)`로 넘긴다.
  - JsonBridgeTest: 숫자(정수·실수), 중첩 객체·배열, 문자열 이스케이프 왕복.
  - 보고: 가짜 `NectoNetworkReporting`이 `InterceptedCall` 두 번을 `NectoNetworkRecord` 두 번(같은 `id`, 시작 상태와 끝 상태)으로 받음.
  - PanelResourcesTest: 클래스로더에 `necto-panels/com.citytexi.network-interceptor/files.txt`, `manifest.json`, `index.html` 존재; 패키지된 manifest가 `plugins/network-interceptor/panel/manifest.json`과 바이트 동일.
- [ ] **Step 2: Run** `./gradlew :necto:testDebugUnitTest` → FAIL.
- [ ] **Step 3: Implement.** 패널 태스크(직접 작성): `plugins/network-interceptor/panel/dist`가 있으면 그것, 없으면 `panel/manifest.json` + `panel-placeholder/index.html`을 `build/generated/necto-panel/necto-panels/com.citytexi.network-interceptor/`로 복사하고 정렬된 `files.txt`를 쓴 뒤 Java 리소스 소스로 등록. 등록 실패(`NectoSDK.register` false)는 Necto 쪽이라 플러그인 KDoc에 확인 방법을 적고, `register` 안에서 중복 감지 시 로그를 남긴다. Android `Log` 기반 `InterceptorLogger` 기본값을 둔다.
- [ ] **Step 4: Run** `./gradlew :necto:testDebugUnitTest` → PASS.
- [ ] **Step 5: Commit** `feat: network-interceptor Necto 등록 모듈`

### Task 14: 계약 문서 갱신, README, CI

**Files:**
- Modify: `plugins/network-interceptor/contract.md` §6 "한 호출에 한 번", §7 `abort` 표
- Modify: `README.md`
- Create: `.github/workflows/kmp.yml`

- [ ] **Step 1: 계약 §6** — "표식 방법은 Ktor 어댑터(#7)에서 정해 이 문서에 더한다. … 배포하지 않는다." 문단을 설계 문서 "한 호출 한 번 표식"의 규칙(헤더 이름 `X-Necto-Interceptor-Pass`, 토큰 형식, `endCall`까지 유효·여러 번 확인, 안쪽 어댑터는 헤더를 늘 지우고 유효하면 코어 없이 통과·무효면 보통 호출, 바깥 어댑터는 엔진 체인에 안쪽 어댑터가 있을 때만 붙임, OkHttp 엔진 감지 규칙, Darwin은 #8)으로 바꾼다. 마지막 문장 "안쪽 어댑터가 표식을 알아보지 못하면 …"은 유지.
- [ ] **Step 2: 계약 §7** — `abort` 표 Ktor 행을 `NetworkInterceptorAbortedException`(`kotlinx.io.IOException` 하위)으로.
- [ ] **Step 3: Run** `node --test` (저장소 루트) → PASS(계약 예시 검사가 깨지지 않음).
- [ ] **Step 4: README** — 비공식 고지("Toss/Viva Republica와 관계없는 비공식 플러그인"), 라이선스 MIT, network-interceptor 설치: `mavenCentral()` + JitPack(`com.github.toss.necto`) 저장소, Android 앱 예(`debugImplementation("io.github.citytexi:network-interceptor-necto:0.1.0")`, `implementation(...-ktor)`, debug `NectoAndroid.start(app, listOf(plugin))`, `install(NetworkInterceptorKtor) { core = debugCoreOrNull }`), KMP 앱 예(commonMain은 `NetworkInterceptorCore?`만 받음), `HttpRequestRetry` 뒤에 설치.
- [ ] **Step 5: CI** — `kmp.yml`: `pull_request`·`push`(develop, main), `paths: plugins/network-interceptor/**`, `macos-latest`, JDK 17(temurin), `./gradlew check`와 `./gradlew :ktor:testDebugUnitTest -PktorTestVersion=3.6.2`를 `plugins/network-interceptor/kmp`에서 실행.
- [ ] **Step 6: Run** 로컬 `./gradlew check` → PASS(Android 단위 테스트 + iOS 시뮬레이터 테스트 전부).
- [ ] **Step 7: Commit** `docs: network-interceptor 표식 규칙과 Ktor abort 예외를 계약에 더하고 README·CI 추가`
