# #27 (C) KMP 코드·테스트 지적 정리 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** #25·#32 리뷰에서 넘긴 KMP 코드·테스트 Minor 지적 11건을 동작 변경 없이 정리한다.

**Architecture:** 테스트만 고치는 작업(Task 1, 2)과 `internal` 배포 코드를 정리하는 작업(Task 3, 4)으로 나눈다. 배포 코드 변경은 이름·위치·KDoc·주석과 상수 하나의 가시성뿐이고, 공개 API 덤프는 바뀌지 않는다.

**Tech Stack:** Kotlin Multiplatform, kotlin.test, kotlinx-coroutines-test, Gradle(`plugins/network-interceptor/kmp`).

**Spec:** `docs/superpowers/specs/2026-12-09-issue-27-kmp-cleanup-design.md`

경로 약어: `CORE` = `plugins/network-interceptor/kmp/core/src/commonMain/kotlin/io/github/citytexi/necto/networkinterceptor`, `CORE_T` = `plugins/network-interceptor/kmp/core/src/commonTest/kotlin/io/github/citytexi/necto/networkinterceptor`, `NECTO` = `plugins/network-interceptor/kmp/necto/src/main/kotlin/io/github/citytexi/necto/networkinterceptor/necto`, `NECTO_T` = `plugins/network-interceptor/kmp/necto/src/test/kotlin/io/github/citytexi/necto/networkinterceptor/necto`, `KTOR` = `plugins/network-interceptor/kmp/ktor/src`.

## Global Constraints

- 배포 코드 동작을 바꾸지 않는다. 바뀌는 배포 코드는 `internal` 선언의 이름·위치, KDoc과 주석, 9번 가시성 하나(`private` → `internal`)뿐이다.
- 공개 API 덤프 diff 0. `./gradlew apiDump`를 돌리지 않는다.
- 새 파일은 파일당 top-level 타입 하나, 파일 이름 = 타입 이름.
- `@Suppress`, baseline, 규칙 비활성화 금지.
- 고칠 범위는 `core/`, `ktor/`, `necto/`의 `src/` 아래뿐이다. `konsist/`, `.editorconfig`, `CLAUDE.md`, `.claude/`, `build.gradle.kts`, `libs.versions.toml`, CI는 건드리지 않는다.
- Gradle 명령은 `plugins/network-interceptor/kmp`에서 실행한다. 각 Task 끝에 `./gradlew ktlintFormat`을 돌린다.
- 커밋 메시지는 Conventional Commits, 끝에 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- 변이 확인은 확인 뒤 되돌리고 커밋하지 않는다(`git diff`가 의도한 변경만 보여야 한다).

## Review Focus

- 호출자 취소 중 브레이크포인트: 취소가 `Fail` 결정으로 바뀌지 않고 job이 끝나야 한다 → Task 1의 `isCompleted` 단언과 변이 확인.
- Necto 브리지 오류의 원인: 앱 로그에서 `INVALID_INPUT`의 원래 메시지를 따라갈 수 있어야 한다 → Task 2의 cause 단언.
- 기록 필드가 서로 뒤바뀜: Network 패널이 요청 헤더 자리에 응답 헤더를 보이면 안 된다 → Task 2의 끝에서 끝 테스트(값이 서로 다르게 고른 입력).
- 비ASCII 호스트 URL: `ü` 호스트가 계속 통과해야 한다 → 기존 `ValidatorTest` IDN 케이스(Task 4 Step에서 실행 확인).
- 저장 간격: 히트 수 저장이 500ms 뒤 한 번 일어나야 한다 → 기존 `RuleStoreTest`(Task 4에서 참조만 바꿈).

---

### Task 1: 테스트 가독성과 늘 참인 단언 (#1, #11)

**Files:**
- Modify: `CORE_T/EngineOrderTest.kt:143-149`, `:163-169`
- Modify: `CORE_T/EngineBodyTest.kt:174-180`
- Modify: `KTOR/commonTest/kotlin/io/github/citytexi/necto/networkinterceptor/ktor/KtorPluginTest.kt:396-402`
- Modify: `CORE_T/EngineConditionsTest.kt:164`
- Modify: `CORE_T/BreakpointQueueTest.kt:372`

**Interfaces:** 없음(테스트만).

- [ ] **Step 1: 보간 줄바꿈 4곳을 지역 `val`로 뺀다**

각 곳에서 `interceptsResume(` 바로 앞에 `val id = pausedId(events[0])`(KtorPluginTest는 `events.single()`)를 두고 raw string 안은 `"interceptId":"$id"`로 쓴다. 같은 테스트 안에 `id`가 이미 있으면 `interceptId`로 이름 짓는다. raw string 나머지 내용은 한 글자도 바꾸지 않는다.

- [ ] **Step 2: 늘 참인 단언 2곳을 바꾼다**

`EngineConditionsTest.kt:164`와 `BreakpointQueueTest.kt:372`의 `assertTrue(job.isCancelled)`를 `assertTrue(job.isCompleted)`로 바꾼다.

- [ ] **Step 3: 테스트 통과 확인**

Run: `./gradlew :core:testDebugUnitTest --tests '*EngineOrderTest' --tests '*EngineBodyTest' --tests '*EngineConditionsTest' --tests '*BreakpointQueueTest' :ktor:testDebugUnitTest --tests '*KtorPluginTest'`
Expected: BUILD SUCCESSFUL

- [ ] **Step 4: 변이 확인 (커밋하지 않음)**

영원히 매달리는 변이는 `runTest` 타임아웃으로 옛 단언에서도 실패하므로 쓰지 않는다. 가상 시간 안에서 끝나는 지연을 쓴다.

(a) `CORE/internal/BreakpointStage.kt`의 `currentCoroutineContext().ensureActive()` 바로 앞에 `withContext(NonCancellable) { delay(1_000) }`를 넣는다(import `kotlinx.coroutines.NonCancellable`, `delay`, `withContext`).
Run: `./gradlew :core:testDebugUnitTest --tests '*EngineConditionsTest.callerCancelWhilePausedRethrows'`
Expected: FAIL, 실패 위치는 `assertTrue(job.isCompleted)` 줄. 타임아웃 아님.
같은 변이를 둔 채 그 줄만 잠시 옛 `assertTrue(job.isCancelled)`로 바꿔 다시 돌린다 → PASS(옛 단언은 지연을 못 본다). 단언을 새 것으로 되돌리고 변이를 지운다.

(b) `CORE/internal/BreakpointQueue.kt:119` `catch (e: CancellationException)` 블록의 `throw e` 바로 앞에 같은 지연을 넣는다.
Run: `./gradlew :core:testDebugUnitTest --tests '*BreakpointQueueTest.cancelWhilePausedEndsCancelled'`
Expected: FAIL at `assertTrue(job.isCompleted)`. 옛 단언으로 바꾸면 PASS. 둘 다 되돌린다.

되돌린 뒤 `git diff -- '*/commonMain/*'` 비어 있음.

- [ ] **Step 5: `./gradlew ktlintFormat` 후 커밋**

```bash
git add -A plugins/network-interceptor/kmp
git commit -m "test: JSON 보간을 지역 val로 빼고 늘 참인 취소 단언을 isCompleted로 바꾼다 (#27)"
```

### Task 2: Necto 브리지 테스트 (#4, #5)

**Files:**
- Modify: `NECTO_T/RegistrationTest.kt` (`rejectedRulesSetInputAnswersInvalidInput`, `rejectedObserveInputAnswersInvalidInput`)
- Modify: `NECTO_T/NectoReportingTest.kt` (새 테스트 하나)

**Interfaces:** 없음(테스트만). 쓰는 것: `InterceptedCall`(public 필드), `NectoNetworkRecord`, `List<Header>.toHeaderMap()`(internal, `NectoReporting.kt`), 테스트 지원 `MemoryRuleStorage`, `FakeConnection`, `json`.

- [ ] **Step 1: cause 단언 추가**

두 테스트에서 `assertEquals(NectoBridgeErrorCode.INVALID_INPUT, error.code)` 다음 줄에 `assertIs<InvalidInputException>(error.cause)`를 더한다.

- [ ] **Step 2: 끝에서 끝 테스트 `recordCarriesEveryFieldOfTheInterceptedCall` 추가**

`configReporterAndNectoReportingBothGetReports`처럼 `NetworkInterceptorPlugin`을 만들고 config `reporter`로 `InterceptedCall`을 모은다. 규칙 두 개를 `rulesSet`으로 넣는다.
- 요청 modify: `setHeader X-Req: a`, `setHeader Content-Type: application/json`, `replaceBody {"encoding":"utf8","data":"{\"req\":1}"}`.
- mock: `status 201`, headers `[Content-Type: text/plain, X-Res: b]`, body `{"encoding":"utf8","data":"res"}`.

요청은 `method = "POST"`, `url = "https://api.example.com/orders"`, `body = BodyPresence.NONE`. `beginCall` 결과에 맞게(mock이면 응답 결정이 바로 나온다) 호출을 끝까지 돌리고 `endCall("c1", CallOutcome.COMPLETED)`.

단언(마지막 `InterceptedCall` = `call`, 마지막 record = `record`):

```kotlin
assertEquals(InterceptedCall.State.COMPLETED, call.state)
assertEquals(call.id, record.id)
assertEquals(call.method, record.method)
assertEquals(call.url, record.url)
assertEquals(call.startedAtMilliseconds.toDouble(), record.startedAtMilliseconds)
assertEquals(NectoNetworkRecord.State.COMPLETED, record.state)
assertEquals(call.status, record.statusCode)
assertEquals(call.durationMilliseconds?.toDouble(), record.durationMilliseconds)
assertEquals(call.responseBody?.byteCount, record.responseByteCount)
assertEquals(call.errorSummary, record.errorSummary)
assertEquals(call.requestHeaders.toHeaderMap(), record.requestHeaders)
assertEquals(call.responseHeaders.toHeaderMap(), record.responseHeaders)
assertEquals(call.requestBody?.bytes?.decodeToString(), record.requestBody?.text)
assertEquals(call.responseBody?.bytes?.decodeToString(), record.responseBody?.text)
// 입력이 서로 달라야 바꿔치기를 잡는다
assertEquals(201, record.statusCode)
assertEquals("a", record.requestHeaders["X-Req"])
assertEquals("b", record.responseHeaders["X-Res"])
assertEquals("""{"req":1}""", record.requestBody?.text)
assertEquals("res", record.responseBody?.text)
assertEquals("application/json", record.requestBody?.contentType)
assertEquals("text/plain", record.responseBody?.contentType)
```

`CapturedBody`의 바이트 필드 이름이 `bytes`가 아니면 실제 이름을 쓴다. 규칙이 계약상 다른 모양을 요구하면(예: mock 헤더 형식) `EngineTestSupport.kt`의 `mockRule`·`modifyRule` JSON을 참고해 맞춘다.

- [ ] **Step 3: 테스트 통과 확인**

Run: `./gradlew :necto:testDebugUnitTest --tests '*RegistrationTest' --tests '*NectoReportingTest'`
Expected: BUILD SUCCESSFUL

- [ ] **Step 4: 변이 확인 (커밋하지 않음)**

(a) `NECTO/OperationSink.kt:93`에서 `.apply { initCause(e) }`를 지운다. Run: `./gradlew :necto:testDebugUnitTest --tests '*RegistrationTest'` → `rejectedRulesSetInputAnswersInvalidInput`, `rejectedObserveInputAnswersInvalidInput`이 `assertIs<InvalidInputException>(error.cause)`에서 FAIL. 되돌린다.
(b) `NECTO/NectoReporting.kt` `toNectoRecord`에서 `requestHeaders`와 `responseHeaders` 인수를 바꿔 넘긴다(`headers = responseHeaders` / `headers = requestHeaders`) Run: `./gradlew :necto:testDebugUnitTest --tests '*NectoReportingTest.recordCarriesEveryFieldOfTheInterceptedCall'` → 헤더 단언에서 FAIL. 되돌린다.
Expected: 두 변이 모두 FAIL, 되돌린 뒤 `git diff -- '*/src/main/*'` 비어 있음.

- [ ] **Step 5: `./gradlew ktlintFormat` 후 커밋**

```bash
git commit -am "test: NectoBridgeError cause와 toNectoRecord 필드 연결을 테스트한다 (#27)"
```

### Task 3: 이름과 문서 (#2, #3, #6, #10)

**Files:**
- Modify: `CORE/internal/RuleActions.kt` (`of`)
- Modify: `CORE/internal/NonFatal.kt`, `KTOR/commonMain/kotlin/io/github/citytexi/necto/networkinterceptor/ktor/NonFatal.kt`
- Modify: `CORE/internal/BreakpointStage.kt:84-87` 주석
- Modify: `CORE/internal/CallClock.kt`, `CORE/internal/Engine.kt:56`

**Interfaces:**
- Produces: `RuleActions.of(call: CallState, actionType: String, actionTarget: Target?): List<StoredRule>`; `CallClock(wallClock: Clock, timeSource: TimeSource)`.

- [ ] **Step 1: `RuleActions.of` 매개변수 이름을 `actionType`, `actionTarget`으로 바꾼다.** 본문은 `type(it) == actionType && (actionTarget == null || target(it) == actionTarget)`. 호출부는 위치 인수라 그대로다.

- [ ] **Step 2: `runCatchingNonFatal` KDoc 두 곳에 같은 문장을 더한다.** 기존 두 줄 뒤에:

```
 * Parsing whose failure type is narrow (Base64, JSON, UTF-8 decoding, Ktor `ContentType`) uses it too: the caller
 * handles the type it expects and throws anything else again.
```

core 쪽은 `ContentType`을 쓰지 않지만 두 파일 문구를 같게 둔다(같은 함수의 복사본임을 유지).

- [ ] **Step 3: `BreakpointStage` 주석 보강.** `// Our own caller cancelled: rethrow. ...` 다음에 한 줄: `// coroutineScope would rethrow it too; ensureActive keeps that meaning here instead of relying on the scope.`

- [ ] **Step 4: `CallClock.clock`을 `wallClock`으로 바꾼다.** `Engine.kt:56`은 `clock.wallClock.nowEpochMilliseconds()`. `NetworkInterceptorCore.kt:53`은 위치 인수라 그대로다. KDoc 문구는 유지.

- [ ] **Step 5: 검증**

Run: `./gradlew ktlintFormat && ./gradlew :core:allTests :ktor:allTests apiCheck`
Expected: BUILD SUCCESSFUL, `git diff develop -- '*/api/*'` 비어 있음.

- [ ] **Step 6: 커밋**

```bash
git commit -am "refactor: 가리는 매개변수와 clock.clock 이름을 고치고 runCatchingNonFatal·ensureActive 설명을 보강한다 (#27)"
```

### Task 4: 상호 참조와 중복 상수 (#7, #8, #9)

**Files:**
- Modify: `CORE/internal/RuleFileWriter.kt`, `CORE/internal/RuleStore.kt:200-202`, `CORE_T/RuleStoreTest.kt:385`
- Create: `CORE/internal/BodyDecoder.kt`
- Modify: `CORE/internal/Validator.kt`, `OperationRules.kt:38`, `MockStage.kt:44`, `CallJson.kt:56`, `:65`, `RuleOperations.kt:98`, `CORE_T/ValidatorTest.kt` (`decodeBody` 호출 7곳)
- Modify: `CORE/internal/IdnHostSyntax.kt:13`, `HttpUrlSyntax.kt:12-13`, `:79`

**Interfaces:**
- Produces: `RuleFileWriter.SAVE_DEBOUNCE_MILLISECONDS: Long = 500L`(companion `const`); `internal object BodyDecoder { fun decode(body: JsonObject): ByteArray }`; `IdnHostSyntax.FIRST_NON_ASCII`(`internal const val`, 0x80).

- [ ] **Step 1: 저장 간격 상수 이동.** `RuleStore`의 companion에서 `SAVE_DEBOUNCE_MILLISECONDS`를 지우고(companion이 비면 companion도 지운다) `RuleFileWriter`에 `companion object { const val SAVE_DEBOUNCE_MILLISECONDS = 500L }`를 둔다. `RuleFileWriter`의 KDoc·`delay`는 `[SAVE_DEBOUNCE_MILLISECONDS]`를 쓴다. `RuleStoreTest.kt:385`은 `RuleFileWriter.SAVE_DEBOUNCE_MILLISECONDS`(import `...internal.RuleFileWriter`).

- [ ] **Step 2: `BodyDecoder` 만들기.** `Validator.decodeBody`의 본문과 KDoc, `@OptIn(ExperimentalEncodingApi::class)`를 그대로 `BodyDecoder.decode`로 옮긴다. 객체 KDoc: `/** Decodes a contract Body object (\`encoding\`, \`data\`) to bytes; shared by validation and the stages. */`. `Validator`에서 `decodeBody`와 이제 쓰지 않는 import(`Base64`, `ExperimentalEncodingApi`, `BODY_CAPTURE_LIMIT`)를 지운다. 호출부 7곳(`Validator` 2곳, `OperationRules`, `MockStage`, `CallJson` 2곳, `RuleOperations`)과 `ValidatorTest`의 `Validator.decodeBody`를 `BodyDecoder.decode`로 바꾼다. `ValidatorTest`에 `BodyDecoder` import를 더한다. `ValidatorTest.kt:137` 주석의 `decodeBody`도 `BodyDecoder.decode`로.

- [ ] **Step 3: `FIRST_NON_ASCII` 한 곳으로.** `IdnHostSyntax`의 것을 `internal const val`로 바꾼다. `HttpUrlSyntax`의 선언과 KDoc을 지우고 79행은 `IdnHostSyntax.FIRST_NON_ASCII`.

- [ ] **Step 4: 상호 참조가 없어졌는지 확인**

Run(저장소 루트): `grep -n "RuleStore" plugins/network-interceptor/kmp/core/src/commonMain/kotlin/io/github/citytexi/necto/networkinterceptor/internal/RuleFileWriter.kt; grep -n "Validator" plugins/network-interceptor/kmp/core/src/commonMain/kotlin/io/github/citytexi/necto/networkinterceptor/internal/{OperationRules,BodyDecoder}.kt; grep -rn "FIRST_NON_ASCII = " plugins/network-interceptor/kmp/core/src`
Expected: `RuleFileWriter.kt`에는 클래스 KDoc의 `[RuleStore]`만 남는다(설명 링크, 코드 참조 아님 — 남겨도 되는지는 아래 참고). `OperationRules`·`BodyDecoder`에 `Validator` 없음. `FIRST_NON_ASCII = `는 한 줄.

`RuleFileWriter` 클래스 KDoc "Writes the rule file for [RuleStore]"는 소유자를 설명하는 링크다. 컴파일 의존은 아니지만 지적의 취지(서로 참조)를 고려해 "Writes the rule file: right away for rule changes, debounced for hit counts."로 바꾼다.

- [ ] **Step 5: 검증**

Run: `./gradlew ktlintFormat && ./gradlew :core:allTests apiCheck`
Expected: BUILD SUCCESSFUL. `ValidatorTest`(IDN 케이스 포함), `RuleStoreTest`, `RuleOperationsTest`, `EngineBodyTest` 통과. `git diff develop -- '*/api/*'` 비어 있음.

- [ ] **Step 6: 커밋**

```bash
git add -A plugins/network-interceptor/kmp
git commit -m "refactor: RuleFileWriter·RuleStore와 Validator·OperationRules 상호 참조, FIRST_NON_ASCII 중복을 없앤다 (#27)"
```

### Task 5: 전체 검증

**Files:** 없음.

- [ ] **Step 1: 전체 검사**

Run: `./gradlew ktlintFormat && git status --short && ./gradlew check`
Expected: ktlintFormat 뒤 변경 없음, BUILD SUCCESSFUL.

- [ ] **Step 2: 덤프와 범위**

Run(저장소 루트): `git diff --stat develop -- '*/api/*'; git diff --name-only develop`
Expected: 첫 명령 출력 없음. 두 번째는 `docs/superpowers/`와 `core/`·`ktor/`·`necto/`의 `src/` 아래 파일뿐.

- [ ] **Step 3: 테스트 수 비교**

브랜치에서 `./gradlew check` 직후 `find . -path '*/build/test-results/*' -name 'TEST-*.xml' -exec grep -ho 'tests="[0-9]*"' {} + | tr -dc '0-9\n' | paste -sd+ - | bc`를 기록한다. `git worktree add <scratch>/dev dfb1681`로 develop을 따로 받아 같은 명령을 돌린다(끝나면 `git worktree remove`). 
Expected: 브랜치 값 > develop 값이고, 차이는 Task 2의 새 테스트 하나가 `:necto`의 실행 변형 수(debug·release)만큼 늘어난 것뿐이다.
