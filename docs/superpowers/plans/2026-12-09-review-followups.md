# 리뷰 지적 정리 (#27) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** #27의 29개 항목을 PR 3개(A 문서·설정, B Konsist, C KMP 코드)로 고치거나 판단을 남긴다.

**Scope (사용자 결정 2026-12-09):** 이 플랜을 실행하는 워커는 PR A(Task A1)만 한다. PR B·C 절은 처음 분류한 결과로 남긴 참고용이며, B·C는 다른 워커가 자기 스펙·플랜으로 진행한다.

**Architecture:** 브랜치 3개를 각각 `origin/develop`에서 만든다. 파일이 겹치지 않아 순서 의존이 없다. 스펙·플랜은 A 브랜치에만 커밋한다.

**Tech Stack:** Kotlin 2.0.21 KMP, Gradle 8.14.3, Konsist, ktlint(`ktlint_official`, 140자), detekt 1.23.8, BCV.

**Spec:** `docs/superpowers/specs/2026-12-09-review-followups-design.md` (항목 번호 A-n, B-n, C-n은 스펙 표를 따른다)

## Global Constraints

- Gradle 명령은 `plugins/network-interceptor/kmp`에서 돈다. Kotlin을 고친 task는 `./gradlew ktlintFormat` 뒤 `./gradlew check`.
- 공개 API 덤프(`*/api/*.api`, `*/api/*.klib.api`)가 바뀌지 않는다.
- 새 타입은 파일당 하나, 파일 이름 = 타입 이름. 함수 안 함수 금지.
- `@Suppress`, baseline, 규칙 비활성화 금지. Konsist 규칙 약화·삭제 금지.
- 일부러 넣은 위반은 되돌리고 커밋하지 않는다.
- 루트 `CLAUDE.md` Review team 블록(`<!-- team-plugin` … `<!-- /team-plugin -->`)은 건드리지 않는다.
- `panel/`, `manifest.json`은 고치지 않는다.
- 커밋: Conventional Commits, 끝에 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

- 여러 줄 class 헤더(`class Foo :\n    Bar {`, `class Foo<T>\n    where T : X {`, `val o =\n    object :\n        Painter() {`): B-1 뒤에도 class body로 봐야 한다. 오탐이면 프로젝트 전체 스캔이 실패한다. Task B2 테스트가 고정한다.
- 줄 앞 `.`으로 이어지는 람다(`list\n    .forEach { fun f() }`): 헤더가 앞 줄로 이어져도 local function으로 잡아야 한다. Task B2 테스트.
- 공백 든 백틱 이름과 중첩 제네릭이 겹친 경우(``fun <T : Comparable<T>> `a b`()``): 이름이 `` `a b` ``여야 member 필터(백틱 제거 비교)와 맞는다. Task B2 테스트.
- 호출자 취소와 `endCall(CANCELLED)` 구분: C-6 삭제 뒤에도 `endCall`로 끝난 pause는 `Fail`, 호출자 취소는 `CancellationException`. 기존 `cancelWhilePausedEndsCancelled`와 Task C1의 강화 테스트가 함께 고정한다.
- `BodyDecoder` 이동 뒤 오류 메시지 문구 유지(`body.data is not valid base64` 등): Task C3에서 옮긴 테스트가 문구를 그대로 단언한다.

---

## PR A: `citytexi/issue-27-docs` (이미 있음, 스펙 커밋 `40ffff5`)

### Task A1: 문서·설정 정리 (A-1 ~ A-13)

**Files:**
- Modify: `plugins/network-interceptor/CLAUDE.md` ("## 버전" 절) — A-1
- Modify: `CLAUDE.md` ("지침 배치" 표 스킬 행, "## 금지 사항" 첫 줄) — A-2, A-5
- Modify: `.editorconfig` — A-3
- Modify: `.claude/rules/kmp-library.md` — A-4, A-10
- Modify: `.claude/rules/one-type-per-file.md` — A-6, A-7, A-8

**Interfaces:** 없음.

- [ ] **Step 1: 문구 고치기.** 스펙 A 표 "처리" 열의 뜻대로 고친다. 정해진 값:
  - A-2: `그 전에는 \`name\`과 \`description\`만 읽힌다`
  - A-3: `[*.{yml,yaml,json,toml,mjs,js,html}]`
  - A-5: `- ktlint·detekt 정적 검사를 우회하지 않는다. \`@Suppress\`로 규칙을 끄는 것, detekt baseline, ktlint 규칙 비활성화가 모두 우회다.`
  - A-8: `one-type-per-file.md` 마지막 항목("이 규칙보다 먼저 있던 위반은…")을 지운다.
  - A-10: 공개 API 항목에 `./gradlew apiDump`(macOS)와 덤프 diff 커밋, [플러그인 `CLAUDE.md`](../../plugins/network-interceptor/CLAUDE.md) 링크.
  - `paths` 프론트매터는 그대로 둔다.
  - A-9, A-11, A-12, A-13은 파일을 고치지 않는다(PR 본문에 결론).
- [ ] **Step 2: 확인.** `git diff -- CLAUDE.md`에 `team-plugin` 블록 변경이 없다. `plugins/network-interceptor/kmp`에서 `./gradlew check` → `BUILD SUCCESSFUL`(`.editorconfig`가 ktlint 입력이다).
- [ ] **Step 3: Commit** `docs: #27 리뷰에서 넘긴 문서·설정 지적을 정리한다`

---

## PR B: `citytexi/issue-27-konsist` (`git switch -c citytexi/issue-27-konsist origin/develop`)

테스트 폴더: `plugins/network-interceptor/kmp/konsist/src/test/kotlin/io/github/citytexi/necto/networkinterceptor/konsist/` (아래 `T/`).

### Task B1: 경로 형식과 빈 스코프 (B-3, B-4)

**Files:**
- Modify: `T/ProjectScope.kt`, `T/ProjectScopeTest.kt`
- Modify: `T/InternalVisibilityRulesTest.kt`, `T/ModuleImportRulesTest.kt`, `T/OneTypePerFileRulesTest.kt`, `T/LocalFunctionRulesTest.kt`(메시지 경로)

**Interfaces:**
- Produces: `internal fun relativePath(projectPath: String): String`(앞 `/`를 모두 지움), `internal val KoFileDeclaration.relativePath: String get() = relativePath(projectPath)`, `internal fun rootOf(files: List<KoFileDeclaration>): File`(비면 `IllegalStateException`)

- [ ] **Step 1: 실패하는 테스트**

```kotlin
// ProjectScopeTest
@Test fun relativePathDropsLeadingSlash() {
    assertEquals("core/src/A.kt", relativePath("/core/src/A.kt"))
    assertEquals("core/src/A.kt", relativePath("core/src/A.kt"))
}

@Test fun emptyScopeNamesTheCause() {
    val e = assertFailsWith<IllegalStateException> { rootOf(emptyList()) }
    assertTrue("no Kotlin files" in e.message.orEmpty(), e.message)
}

// OneTypePerFileRulesTest.countFixture 에 추가
assertFalse(typeCountViolation(file)!!.startsWith("/"))
```

- [ ] **Step 2:** `./gradlew :konsist:test` → 컴파일 실패(`relativePath`, `rootOf` 없음).
- [ ] **Step 3: 구현.** `projectRoot()`는 `rootOf(projectFiles())`. 메시지 `"Konsist found no Kotlin files; the project scope is wrong"`. 네 규칙 메시지의 `${file.projectPath}`·`containingFile.projectPath.trimStart('/')`를 `relativePath`로 바꾼다.
- [ ] **Step 4:** `./gradlew :konsist:test` → PASS.
- [ ] **Step 5: Commit** `test: Konsist 위반 메시지 경로 형식을 맞추고 빈 스코프 원인을 알린다`

### Task B2: 스캐너 블록 헤더와 이름 (B-1, B-2)

**Files:** Modify `T/LocalFunctionRulesTest.kt`

**Interfaces:**
- Produces: `private fun functionName(group: String): String` — 백틱으로 끝나면 마지막 백틱 쌍 구간 전체, 아니면 끝의 식별자(`[A-Za-z0-9_]`).

- [ ] **Step 1: 실패하는 테스트.** `text scan flags local functions only`는 그대로 두고 새 테스트를 더한다.

```kotlin
@Test
fun `text scan stops a block header at a statement boundary`() {
    val source =
        """
        fun top(list: List<Int>) {
            data class P(val x: Int)
            list.forEach { fun afterDataClass() = 1 }
            list
                .map { fun chained() = 2 }
        }
        class Multi :
            Base() {
            fun member() = 1
        }
        class Bounded<T>
            where T : Any {
            fun member2() = 2
        }
        val o =
            object :
                Painter() {
                override fun member3() = 3
            }
        """.trimIndent()
    assertEquals(listOf("afterDataClass", "chained"), scanLocalFunctions("Fixture.kt", source).map { it.name })
}

@Test
fun `text scan names generic and backticked functions`() {
    val source =
        """
        fun top() {
            fun <T : Comparable<T>> nested(x: T) = x
            fun <K, V> Map<K, List<V>>.receiver() = 1
            fun <T : Comparable<T>> `a b`() = 2
        }
        """.trimIndent()
    assertEquals(listOf("nested", "receiver", "`a b`"), scanLocalFunctions("Fixture.kt", source).map { it.name })
}
```

- [ ] **Step 2:** `./gradlew :konsist:test --tests '*LocalFunctionRulesTest*'` → 두 테스트 FAIL(첫째는 `afterDataClass` 누락, 둘째는 `> nested` 등).
- [ ] **Step 3: 구현.** `blockHeader`: 거꾸로 읽다 깊이 0에서 `\n`을 만나면, 그 줄바꿈 앞 줄(trimEnd)이 `:` `,` `=` `.` `(` `->` 중 하나로 끝나거나 뒤 줄(trimStart)이 `:` `,` `.` `?.` `where` 중 하나로 시작할 때만 계속 읽고, 아니면 멈춘다. `scanLocalFunctions`의 이름은 `functionName(match.groupValues[1])`. KDoc의 "read back to the previous `{`, `}`, `;` or unmatched `(`"에 줄바꿈 규칙을 더한다.
- [ ] **Step 4:** `./gradlew :konsist:test` → PASS(프로젝트 전체 스캔 오탐 없음 포함).
- [ ] **Step 5: Commit** `test: local function 스캐너가 줄바꿈에서 블록 헤더를 끊고 중첩 제네릭 이름을 읽는다`

### Task B3: 타입 0개 경계와 규칙별 위반 확인 (B-5)

**Files:**
- Create: `plugins/network-interceptor/kmp/konsist/src/fixture/kotlin/onetypeperfile/NoTypes.kt` — top-level `fun noTypes() = 1`과 `private class Hidden`
- Modify: `T/OneTypePerFileRulesTest.kt`

- [ ] **Step 1: 테스트**

```kotlin
@Test
fun zeroTypeFixture() {
    val file = fixture("NoTypes.kt")
    assertEquals(emptyList(), topLevelTypes(file))
    assertNull(typeCountViolation(file))
    assertNull(fileNameViolation(file))
}
```

- [ ] **Step 2:** 픽스처 없이 `./gradlew :konsist:test` → FAIL(`NoTypes.kt` 없음). 픽스처를 더하고 → PASS.
- [ ] **Step 3: 규칙별 위반 확인(커밋하지 않음).** 하나씩 넣고 `./gradlew :konsist:test`가 그 규칙으로 실패하는지, 메시지 경로가 `/`로 시작하지 않는지 보고 되돌린다:
  1. `core/src/commonMain/.../internal/RuleActions.kt` 함수 본문에 `data class P(val x: Int)` 다음 줄 `listOf(1).forEach { fun f() = it }` → `LocalFunctionRulesTest`
  2. `internal/` 패키지 파일에 `public fun leak() = 1` → `InternalVisibilityRulesTest`
  3. `core` 파일에 `import io.github.citytexi.necto.networkinterceptor.ktor.NetworkInterceptorKtor` → `ModuleImportRulesTest`
  4. `internal/Target.kt`에 `internal class Extra` → `OneTypePerFileRulesTest` 개수
  5. `internal/CallClock.kt`를 `CallClock2.kt`로 이름 변경 → 파일 이름
  `git status --short`가 깨끗한지 확인.
- [ ] **Step 4:** `./gradlew ktlintFormat check` → `BUILD SUCCESSFUL`.
- [ ] **Step 5: Commit** `test: 파일당 타입 규칙의 타입 0개 경계 픽스처를 더한다`

---

## PR C: `citytexi/issue-27-code` (`git switch -c citytexi/issue-27-code origin/develop`)

`C/` = `plugins/network-interceptor/kmp/core/src/commonMain/kotlin/io/github/citytexi/necto/networkinterceptor/internal/`, `CT/` = `core/src/commonTest/kotlin/io/github/citytexi/necto/networkinterceptor/`.

### Task C1: 테스트 정리와 `ensureActive()` (C-1, C-11, C-6)

**Files:**
- Modify: `CT/EngineOrderTest.kt`(2곳), `CT/EngineBodyTest.kt`(1곳), `ktor/src/commonTest/.../ktor/KtorPluginTest.kt`(1곳) — `"${pausedId(` 줄바꿈 4곳
- Modify: `CT/EngineConditionsTest.kt` `callerCancelWhilePausedRethrows`
- Modify: `C/BreakpointStage.kt` (`currentCoroutineContext().ensureActive()` 줄, import, 주석)

- [ ] **Step 1: C-1.** 각 곳에서 `val id = pausedId(events[0])`(KtorPluginTest는 `events.single()`)를 호출 앞에 두고 문자열에 `$id`. `./gradlew ktlintFormat` 뒤 `grep -rnE '\$\{[A-Za-z.]*\($' --include='*.kt' core ktor necto` 결과 없음.
- [ ] **Step 2: C-11.** `assertTrue(job.isCancelled)`를 지우고, launch 안에서 `try { receiveResponse(...); returned = true } catch (e: CancellationException) { thrown = e; throw e }`로 잡아 `assertIs<CancellationException>(thrown)`. `assertFalse(returned)`는 둔다. `./gradlew :core:testDebugUnitTest --tests '*EngineConditionsTest*'` → PASS.
- [ ] **Step 3: 변이 확인(커밋하지 않음).** `BreakpointStage`의 `coroutineScope { … }` 식 전체를 `runCatching { coroutineScope { … } }.getOrNull()`로 감싸 호출자 취소가 `Fail`로 바뀌게 하면 Step 2 테스트가 FAIL하는지 본다. 되돌린다.
- [ ] **Step 4: C-6.** `ensureActive()` 줄과 쓰지 않게 된 import를 지우고, 주석을 "호출자 자신의 취소는 `coroutineScope`가 다시 던진다. 그 밖의 취소는 호출이 끝난 것이다(pause 중 `endCall(CANCELLED)`, 또는 pause 등록 전에 이미 끝난 호출)"로 바꾼다. `:core:testDebugUnitTest` → PASS(`cancelWhilePausedEndsCancelled`, `callerCancelWhilePausedRethrows` 포함).
- [ ] **Step 5: Commit** `test: 보간 줄바꿈을 정리하고 호출자 취소 전파를 단언한다` (C-6 포함)

### Task C2: necto 테스트 (C-4, C-5)

**Files:** Modify `necto/src/test/.../necto/RegistrationTest.kt`, `necto/src/test/.../necto/NectoReportingTest.kt`

**Interfaces:** Consumes `BASE_TIME`, `header()`, `json()`, `MemoryRuleStorage`, `FakeConnection` (`TestSupport.kt`), 공개 `NetworkInterceptorConfig { clock; timeSource }`.

- [ ] **Step 1: C-4.** `rejectedRulesSetInputAnswersInvalidInput`, `rejectedObserveInputAnswersInvalidInput`에 `assertIs<InvalidInputException>(error.cause)`. → PASS(현재 코드가 이미 맞다. 회귀 방지 단언).
- [ ] **Step 2: C-5 테스트** `pluginReportsEveryRecordFieldEndToEnd`.
  - config: `clock = object : Clock { override fun nowEpochMilliseconds() = BASE_TIME }`, `timeSource = TestTimeSource()`, `startupWaitMilliseconds = 0`, `scope = backgroundScope`.
  - 규칙(본문 캡처를 일으키되 값을 바꾸지 않는 `test` 패치 두 개, `rulesSet` 두 번):
    `{"rule":{"id":"rq","enabled":true,"match":{"url":{"type":"glob","value":"*"}},"action":{"type":"modify","target":"request","operations":[{"op":"patchJson","patch":[{"op":"test","path":"/n","value":1}]}]}}}`
    `{"rule":{"id":"rs","enabled":true,"match":{"url":{"type":"glob","value":"*"}},"action":{"type":"modify","target":"response","operations":[{"op":"patchJson","patch":[{"op":"test","path":"/ok","value":true}]}]}}}`
  - 순서(`EngineBodyTest`와 같은 API): `beginCall("c1", POST https://api.example.com/orders, 헤더 Content-Type: application/json, body = READABLE)` → `RequestStep.NeedBody` → `provideRequestBody("c1", {"n":1} 캡처)` → `RequestDecision.Proceed` → `timeSource += 42.milliseconds` → `receiveResponse("c1", 201, 헤더 content-type: application/json, READABLE)` → `ResponseStep.NeedBody` → `provideResponseBody("c1", {"ok":true} 캡처)` → `Deliver` → `endCall("c1", COMPLETED)`.
  - 단언: 기록 2개, id 둘 다 `c1`, state `PENDING`/`COMPLETED`, method `POST`, url, `startedAtMilliseconds == BASE_TIME.toDouble()`, 시작 기록 `durationMilliseconds == null`·`statusCode == null`, 끝 기록 `durationMilliseconds == 42.0`, `statusCode == 201`, `responseByteCount == 11L`, `requestHeaders == mapOf("Content-Type" to "application/json")`, `responseHeaders == mapOf("content-type" to "application/json")`, 요청 본문 text `{"n":1}`·contentType `application/json`, 응답 본문 text `{"ok":true}`·contentType `application/json`, `errorSummary == null`. 패치 적용으로 본문 바이트가 다시 인코딩돼 달라지면 그 값을 기대값으로 쓰지 말고 멈춰 보고한다(값을 바꾸지 않는 규칙이라는 전제가 깨진 것이다).
  - 실패 경로 테스트 `pluginReportsFailedCallSummary`: 위 config와 요청 규칙, `beginCall` → 본문 제공 → `endCall("c1", CallOutcome.FAILED)`. 끝 기록 `state == FAILED`, `errorSummary == "failed"`, `statusCode == null`, `responseBody == null`.
- [ ] **Step 3:** `./gradlew :necto:testDebugUnitTest` → PASS. `nectoRecord`의 필드 하나(예: `durationMilliseconds`)를 일부러 `null`로 바꿔 새 테스트가 FAIL하는지 보고 되돌린다.
- [ ] **Step 4: Commit** `test: Necto 보고 기록의 모든 필드와 오류 cause를 끝에서 끝까지 확인한다`

### Task C3: core 내부 정리 (C-2, C-3, C-7, C-8, C-9, C-10)

**Files:**
- Modify: `C/RuleActions.kt` — `of(call: CallState, actionType: String, actionTarget: Target?)`
- Modify: `C/NonFatal.kt`, `ktor/src/commonMain/.../ktor/NonFatal.kt` — KDoc 한 줄
- Modify: `C/RuleFileWriter.kt`(companion `const val SAVE_DEBOUNCE_MILLISECONDS = 500L`), `C/RuleStore.kt`(companion에서 제거), `CT/RuleStoreTest.kt`
- Create: `C/BodyDecoder.kt` — `internal object BodyDecoder { fun decodeBody(body: JsonObject): ByteArray }`(본문은 `Validator.decodeBody` 그대로. `JsonFields.str`·`fail`, `runCatchingNonFatal`, `BODY_CAPTURE_LIMIT`, `kotlin.io.encoding.Base64`를 쓰고 `@OptIn(ExperimentalEncodingApi::class)`도 함께 옮긴다)
- Modify: `C/Validator.kt`, `C/MockStage.kt`, `C/OperationRules.kt`, `C/CallJson.kt`, `C/RuleOperations.kt`
- Create: `CT/BodyDecoderTest.kt` — `ValidatorTest`의 `bodyBadBase64Message`, `bodyTooLarge`, `bodyBase64RequiresPadding`의 `decodeBody` 단언을 옮긴다(`badRule` 단언은 `ValidatorTest`에 둔다)
- Create: `C/AsciiCodes.kt` — `internal const val FIRST_NON_ASCII = 0x80`
- Modify: `C/HttpUrlSyntax.kt`, `C/IdnHostSyntax.kt` — `private const` 제거
- Modify: `C/CallClock.kt`(`val wall: Clock`), `C/Engine.kt`

- [ ] **Step 1: 리팩터.** 위 목록대로. 동작 변경 없음. KDoc(C-3) 추가 문장: "Also wraps library parsers (Base64, JSON, UTF-8, `ContentType`); the caller then handles only the exception type it expects and rethrows the rest."
- [ ] **Step 2: 순환 확인.** `grep -n 'Validator\.' C/OperationRules.kt` 결과 없음. `grep -rn 'RuleStore\.' C/RuleFileWriter.kt` 결과 없음. `grep -rn 'FIRST_NON_ASCII = ' core/src` 1건.
- [ ] **Step 3:** `./gradlew ktlintFormat check` → `BUILD SUCCESSFUL`. `git diff --stat origin/develop -- '*/api/*'` 빈 출력.
- [ ] **Step 4: Commit** `refactor: core 내부의 상호 참조·중복 상수·이름 가림을 정리한다`
