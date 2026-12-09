# 파일당 top-level 타입 하나 분할 (#23) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** network-interceptor KMP 배포 소스셋에서 비공개가 아닌 top-level 타입 37개를 각자 이름의 파일로 옮긴다. 그리고 Konsist 규칙으로 새 위반을 막는다.

**Architecture:** 이동만 한다. top-level 함수·프로퍼티는 원래 파일에 둔다(facade 유지). 각 분할 태스크가 끝날 때마다 고정 경로의 검증 스크립트로 확인한다. 스크립트는 줄 다중집합, 선언 위치, 타입 위치를 본다. 그다음 `./gradlew check`(apiCheck 포함)를 돌린다. 마지막 태스크에서 Konsist 판정 함수, 픽스처, 규칙 테스트를 더한다.

**Tech Stack:** Kotlin 2.0.21 KMP, Gradle, Konsist, ktlint, detekt 1.23.8, binary-compatibility-validator. 검증 스크립트는 Python 3.

**Spec:** `docs/superpowers/specs/2026-12-09-one-type-per-file-split-design.md`

## Global Constraints

- Gradle 명령은 `plugins/network-interceptor/kmp`에서 macOS로 실행한다.
- 기준 커밋은 develop `2956400`이다. 검증 스크립트의 `BASE`도 이 값이다.
- 동작, 가시성, 시그니처, 패키지는 바꾸지 않는다. `private`을 `internal`로 넓히지 않는다.
- top-level 함수·프로퍼티는 원래 파일에 남긴다. 가시성은 가리지 않는다.
- 덤프(`core/api/*`, `ktor/api/*`, `necto/api/*`) diff는 0이다. `apiDump`는 돌리지 않는다.
- `@Suppress`, baseline, 규칙 비활성화로 검사를 우회하지 않는다. Konsist 규칙을 약화하지 않는다.
- 새 파일은 원래 파일과 같은 디렉터리·패키지에 둔다. KDoc과 주석은 선언과 함께 옮긴다. 선언 본문은 그대로 둔다.
- import는 파일이 실제로 쓰는 것만 둔다.
- #27과 PR #32의 후속 후보는 고치지 않는다.
- 커밋은 Conventional Commits 형식으로 한다. 끝에 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`을 단다.
- 셸에서 경로 변수를 지울 때는 `"${T:?}"` 형태를 쓴다. 임시 파일은 `/private/tmp/claude-501/s/315219582690/scratchpad/` 아래 고정 경로에 둔다.

## Review Focus

- **private 헬퍼가 남는 함수와 옮기는 타입 양쪽에서 쓰이는 경우.** 기대 동작은 가시성을 넓히지 않고 멈추고 보고하는 것이다. 조사로는 이런 경우가 없다. 컴파일 실패로 드러나므로 각 분할 태스크의 `check` 단계가 잡는다.
- **private 멤버만 담은 새 파일이 만드는 새 facade.** `NetworkInterceptorConfigKt`가 그 예다. 기대 동작은 덤프에 나오지 않는 것이다. Task 2의 덤프 diff 0 단계가 잡는다.
- **sealed 상위 타입과 하위 타입이 다른 파일로 나뉘는 경우.** `RequestDecision : RequestStep`, `ResponseDecision : ResponseStep`이 그 예다. 기대 동작은 같은 모듈·패키지라서 컴파일이 되고 `when` 소진 검사도 그대로인 것이다. Task 2의 `check`가 잡는다.
- **플랫폼 접미사 파일과 `expect` 함수만 남은 파일의 이름 판정.** 기대 동작은 위반이 아닌 것이다. Task 5 픽스처 `Platformed.android.kt`, `NameExpectFun.kt`가 잡는다.
- **줄 이동 중 빠지거나 중복된 줄.** `}`처럼 반복되는 줄이 그 예다. 기대 동작은 다중집합 비교가 실패하는 것이다. Task 1 스크립트의 자체 확인 단계가 잡는다.

---

## 파일 구조

모든 경로의 접두는 `plugins/network-interceptor/kmp/`다. 표의 `…`는 `src/<소스셋>/kotlin/io/github/citytexi/necto/networkinterceptor`를 줄인 것이다.

| 원래 파일 | 새 파일(타입 이름 = 파일 이름) |
|---|---|
| `core/…/AdapterApi.kt` | `Header`, `RequestHead`, `ResponseHead`, `BodyPresence`, `CapturedBody`, `RequestStep`, `ResponseStep`, `RequestDecision`, `ResponseDecision`, `BodyChoice`, `CallOutcome`, `AbortReason` |
| `core/…/Platform.kt` | `ConnectionState`, `RuleStorage`, `CallReporter`, `InterceptedCall`, `InterceptorLogger`, `Clock`, `NetworkInterceptorConfig`(+ private `DEFAULT_STARTUP_WAIT_MILLISECONDS`, `DEFAULT_BREAKPOINT_TIMEOUT_MILLISECONDS`) |
| `core/…/NetworkInterceptorCore.kt` | `InterceptorHandlers` |
| `core/…/internal/Engine.kt` | `Target`, `Side`, `CallState`, `StageResult`, `Stage` |
| `core/…/internal/StorageFormat.kt` | `StoredRule`, `DecodedStorage` |
| `core/…/internal/RuleOperations.kt` | `BodyState`, `Message`, `OperationResult` |
| `core/…/internal/Validator.kt` | `PausedSnapshot` |
| `core/…/internal/RuleStore.kt` | `Reservation` |
| `core/…/internal/JsonPatch.kt` | `PatchFailure` |
| `core/…/internal/BreakpointQueue.kt` | `PauseResult` |
| `ktor/…/ktor/KtorBodies.kt` | `BodyMeta` |
| `necto/src/main/kotlin/…/necto/OperationSink.kt` | `RegistrarSink` |
| `necto/src/main/kotlin/…/necto/NetworkInterceptorPlugin.kt` | `AndroidLogger` |

core의 대상 파일은 모두 `commonMain`, ktor는 `commonMain`, necto는 `main`이다.

- Konsist 테스트: `konsist/src/test/kotlin/io/github/citytexi/necto/networkinterceptor/konsist/OneTypePerFileRulesTest.kt`
- Konsist 픽스처: `konsist/src/fixture/kotlin/onetypeperfile/` 아래 7개 파일(Task 5)
- 규칙 문서: `.claude/rules/one-type-per-file.md`(저장소 루트 기준)
- 검증 스크립트(커밋하지 않음): `/private/tmp/claude-501/s/315219582690/scratchpad/verify_split.py`

---

### Task 1: 검증 스크립트

**Files:**
- Create: `/private/tmp/claude-501/s/315219582690/scratchpad/verify_split.py`(저장소 밖, 커밋하지 않음)

**Interfaces:**
- Produces: `python3 /private/tmp/claude-501/s/315219582690/scratchpad/verify_split.py`
  - 저장소 루트에서 실행한다.
  - 통과하면 `OK` 한 줄을 찍고 exit 0으로 끝난다.
  - 실패하면 무엇이 어긋났는지 찍고 exit 1로 끝난다.
  - Task 2~4가 각 분할 뒤에 이 스크립트를 부른다.

- [ ] **Step 1: 스크립트를 쓴다**

상수:
- `BASE = "2956400"`
- `KMP = "plugins/network-interceptor/kmp"`
- `ORIGINALS`: 위 표 13개 원래 파일의 저장소 루트 기준 경로
- `MOVED`: 원래 파일 → 옮길 타입 이름 목록(위 표). 모두 37개다.

동작:
1. **줄 다중집합.**
   - before: `git show BASE:<원래 파일>` 13개의 줄을 모은다.
   - after: 현재 13개 원래 파일과 `MOVED`가 정하는 새 파일 37개의 줄을 모은다.
   - 양쪽에서 다음 줄은 뺀다: `strip()` 뒤 빈 줄, `package `로 시작하는 줄, `import `로 시작하는 줄.
   - 두 결과를 `collections.Counter`로 비교한다. 다르면 넘치는 줄과 모자라는 줄을 찍는다.
2. **선언 위치.**
   - 원래 파일마다 BASE와 현재의 top-level 함수·프로퍼티 이름 집합을 뽑는다. 둘이 같아야 한다.
   - BASE에서 뽑은 원래 파일별 이름 집합을 찍는다. 다음 5개 파일 중 하나라도 BASE 집합이 비면 실패로 끝낸다(정규식이 아무것도 못 맞추는 경우를 막는다): `AdapterApi.kt`, `Platform.kt`, `RuleOperations.kt`, `OperationSink.kt`, `NetworkInterceptorPlugin.kt`. `Platform.kt` 집합에는 `currentEpochMilliseconds`, `RuleOperations.kt` 집합에는 `needsBodyContent`가 있어야 한다.
   - 뽑을 때는 다음 정규식을 0열에서 맞춘다.
     ```
     ^(?:@\w+(?:\([^)]*\))?\s+)*(?:(?:public|internal|private|protected|expect|actual|inline|suspend|const|operator|infix)\s+)*(?:fun|val|var)\s+(?:<[^>]*>\s*)?(?:[\w.<>?, ]+\.)?(\w+)
     ```
3. **타입 위치.**
   - 0열에서 `class`·`interface`·`object` 선언 이름을 뽑는다. `private` 수식어가 붙은 것은 뺀다.
   - 원래 파일에는 BASE의 타입에서 `MOVED`를 뺀 것만 남아야 한다.
   - `MOVED`의 타입 `T`는 각각 원래 파일과 같은 디렉터리의 `T.kt`에 있어야 하고, 그 파일의 유일한 타입이어야 한다.

- [ ] **Step 2: 실패를 확인한다**

Run: `python3 /private/tmp/claude-501/s/315219582690/scratchpad/verify_split.py`(분할 전, 저장소 루트)
Expected: exit 1. 새 파일 37개가 없다는 타입 위치 실패가 찍힌다. 줄 비교와 선언 위치 비교에서는 실패가 없다. 새 파일이 없으면 after 줄로 세지 않기 때문이다.

- [ ] **Step 3: 다중집합 비교가 줄 중복을 잡는지 확인한다**

방법:
1. `core/…/internal/JsonPatch.kt`의 `PatchFailure` 블록을 `PatchFailure.kt`로 옮긴다.
2. 원래 파일에 그 블록의 `}` 한 줄을 남긴다.
3. 스크립트를 돌린다.

Expected: 줄 다중집합 실패. `}` 한 줄이 넘친다고 찍힌다.

확인한 뒤 `git checkout -- . && git clean -fd -- "plugins/network-interceptor/kmp"`로 되돌린다.

- [ ] **Step 4: 선언 위치 비교가 top-level 함수 이동을 잡는지 확인한다**

방법:
1. `core/…/internal/RuleOperations.kt`의 `internal fun needsBodyContent` 선언(KDoc 포함)을 같은 디렉터리의 `NeedsBody.kt`로 옮긴다.
2. 스크립트를 `MOVED`에 없는 새 파일도 줄 비교 after에 넣도록 이 확인 동안만 인자 `--extra core/…/internal/NeedsBody.kt`(전체 경로)를 받게 만든다. 인자 없이 돌리면 무시된다.
3. `--extra`를 주고 스크립트를 돌린다.

Expected: 선언 위치 실패. `RuleOperations.kt`에서 `needsBodyContent`가 빠졌다고 찍힌다.

확인한 뒤 Step 3과 같은 명령으로 되돌린다. 이 태스크는 커밋하지 않는다.

---

### Task 2: core 공개 패키지 분할 (`AdapterApi.kt`, `Platform.kt`, `NetworkInterceptorCore.kt`)

**Files:**
- Modify: `core/src/commonMain/kotlin/io/github/citytexi/necto/networkinterceptor/AdapterApi.kt`
  - 남는 것: package, 파일 설명 블록 주석, 빌더 함수 4개(`Header {}`, `RequestHead {}`, `ResponseHead {}`, `CapturedBody {}`)와 각 KDoc
- Modify: `core/…/Platform.kt`
  - 남는 것: `internal expect fun currentEpochMilliseconds(): Long`, `public fun NetworkInterceptorConfig(block)`과 각 KDoc
- Modify: `core/…/NetworkInterceptorCore.kt`
  - 남는 것: `NetworkInterceptorCore`
- Create: `core/src/commonMain/kotlin/io/github/citytexi/necto/networkinterceptor/` 아래 20개 파일. 위 표의 앞 세 줄에 해당한다.

**Interfaces:**
- Consumes: Task 1 스크립트
- Produces: 없음. 이동만 한다.

- [ ] **Step 1: 타입을 옮긴다**

- 각 타입 선언과 그 바로 위 KDoc을 `<타입>.kt`로 옮긴다.
- 새 파일에는 원래 파일의 package 선언을 두고, 그 파일이 쓰는 import만 둔다.
- `DEFAULT_*` 상수 2개와 그 위 주석(있으면)은 `NetworkInterceptorConfig.kt`로 옮긴다.
- `AdapterApi.kt` 맨 위의 `/* Adapter functions ... */` 설명 주석은 남긴다.

- [ ] **Step 2: 검증 스크립트를 돌린다**

Run: `python3 /private/tmp/claude-501/s/315219582690/scratchpad/verify_split.py`
Expected: 이 태스크의 20개 타입에 대해서는 실패가 없다. Task 3·4 대상 타입의 위치 실패만 남는다.

- [ ] **Step 3: 포맷과 전체 검사를 돌린다**

Run: `cd plugins/network-interceptor/kmp && ./gradlew ktlintFormat && ./gradlew check`
Expected: `BUILD SUCCESSFUL`

포맷 뒤 저장소 루트에서 검증 스크립트를 한 번 더 돌린다. Expected: Step 2와 같은 결과다. 다르면 `ktlintFormat`이 package·import·빈 줄이 아닌 줄을 바꾼 것이다. 이때는 바뀐 줄을 찍어 보고하고 멈춘다. 스크립트를 느슨하게 고치지 않는다.

- [ ] **Step 4: 덤프 diff가 0인지 확인한다**

Run: `git diff --exit-code 2956400 -- 'plugins/network-interceptor/kmp/*/api/'`
Expected: exit 0, 출력 없음

- [ ] **Step 5: 커밋한다**

```bash
git add plugins/network-interceptor/kmp/core
git commit -m "refactor: core 공개 타입을 파일당 하나로 나눈다 (#23)"
```

---

### Task 3: core internal 분할 (`Engine`, `StorageFormat`, `RuleOperations`, `Validator`, `RuleStore`, `JsonPatch`, `BreakpointQueue`)

**Files:**
- Modify: `core/src/commonMain/kotlin/io/github/citytexi/necto/networkinterceptor/internal/` 아래 원래 파일 7개
- Create: 같은 디렉터리에 14개 파일. 위 표의 해당 줄을 따른다.

**Interfaces:**
- Consumes: Task 1 스크립트
- Produces: 없음

- [ ] **Step 1: 타입을 옮긴다**

- 이동 방식은 Task 2와 같다.
- `RuleOperations.kt`에는 `needsBodyContent`, `applyOperations`와 그 private 헬퍼·상수를 남긴다.
- 남는 타입은 `Engine`, `StorageFormat`, `Validator`, `RuleStore`, `JsonPatch`, `BreakpointQueue`다. 이 타입들은 원래 파일에 그대로 둔다.

- [ ] **Step 2: 검증 스크립트를 돌린다**

Run: `python3 /private/tmp/claude-501/s/315219582690/scratchpad/verify_split.py`
Expected: Task 4 대상 타입(`BodyMeta`, `RegistrarSink`, `AndroidLogger`)의 위치 실패만 남는다.

- [ ] **Step 3: 포맷과 전체 검사를 돌린다**

Run: `cd plugins/network-interceptor/kmp && ./gradlew ktlintFormat && ./gradlew check`
Expected: `BUILD SUCCESSFUL`

포맷 뒤 저장소 루트에서 검증 스크립트를 한 번 더 돌린다. Expected: Step 2와 같은 결과다. 다르면 `ktlintFormat`이 package·import·빈 줄이 아닌 줄을 바꾼 것이다. 이때는 바뀐 줄을 찍어 보고하고 멈춘다. 스크립트를 느슨하게 고치지 않는다.

- [ ] **Step 4: 덤프 diff가 0인지 확인한다**

Run: `git diff --exit-code 2956400 -- 'plugins/network-interceptor/kmp/*/api/'`
Expected: exit 0

- [ ] **Step 5: 커밋한다**

```bash
git add plugins/network-interceptor/kmp/core
git commit -m "refactor: core internal 타입을 파일당 하나로 나눈다 (#23)"
```

---

### Task 4: ktor·necto 분할 (`KtorBodies.kt`, `OperationSink.kt`, `NetworkInterceptorPlugin.kt`)

**Files:**
- Modify: `ktor/src/commonMain/kotlin/io/github/citytexi/necto/networkinterceptor/ktor/KtorBodies.kt`
- Create: 같은 디렉터리의 `BodyMeta.kt`
- Modify: `necto/src/main/kotlin/io/github/citytexi/necto/networkinterceptor/necto/OperationSink.kt`
  - 남는 것: `OperationSink`, `registerOperations`, private 헬퍼 4개
- Create: 같은 디렉터리의 `RegistrarSink.kt`
- Modify: 같은 디렉터리의 `NetworkInterceptorPlugin.kt`
  - 남는 것: `PANEL_RESOURCE_ROOT`, `NetworkInterceptorPlugin`, `nectoConnection`
- Create: 같은 디렉터리의 `AndroidLogger.kt`

**Interfaces:**
- Consumes: Task 1 스크립트
- Produces: 없음

- [ ] **Step 1: 타입을 옮긴다**

이동 방식은 Task 2와 같다.

- [ ] **Step 2: 검증 스크립트를 돌린다**

Run: `python3 /private/tmp/claude-501/s/315219582690/scratchpad/verify_split.py`
Expected: `OK`, exit 0

- [ ] **Step 3: 포맷과 전체 검사를 돌린다**

Run: `cd plugins/network-interceptor/kmp && ./gradlew ktlintFormat && ./gradlew check && ./gradlew :ktor:testDebugUnitTest -PktorTestVersion=3.6.2`
Expected: 세 명령 모두 `BUILD SUCCESSFUL`

포맷 뒤 저장소 루트에서 검증 스크립트를 한 번 더 돌린다. Expected: `OK`. 다르면 Task 2 Step 3과 같이 보고하고 멈춘다.

- [ ] **Step 4: 덤프 diff가 0인지 확인한다**

Run: `git diff --exit-code 2956400 -- 'plugins/network-interceptor/kmp/*/api/'`
Expected: exit 0

- [ ] **Step 5: 남은 위반이 없는지 확인한다**

Run: 저장소 루트에서 아래 명령을 실행한다.
```sh
cd plugins/network-interceptor/kmp && for f in $(find . -path '*/src/*' -name '*.kt' | grep -E '/src/(main|[a-zA-Z]*Main)/'); do n=$(grep -E '^(@[A-Za-z]+ )*((public|internal|protected|expect|actual|data|sealed|enum|value|abstract|open|fun|annotation|inline) )*(class|interface|object) ' "$f" | grep -c .); [ "$n" -gt 1 ] && echo "$n $f"; done
```
Expected: 출력 없음

- [ ] **Step 6: 커밋한다**

```bash
git add plugins/network-interceptor/kmp/ktor plugins/network-interceptor/kmp/necto
git commit -m "refactor: ktor·necto 타입을 파일당 하나로 나눈다 (#23)"
```

---

### Task 5: Konsist 규칙 `OneTypePerFileRulesTest`와 규칙 문서

**Files:**
- Create: `konsist/src/test/kotlin/io/github/citytexi/necto/networkinterceptor/konsist/OneTypePerFileRulesTest.kt`
- Create: `konsist/src/fixture/kotlin/onetypeperfile/` 아래 아래 7개 파일. 모두 `package io.github.citytexi.necto.networkinterceptor.fixture`이고, 맨 위에 "Fixture for OneTypePerFileRulesTest. Not compiled." 주석을 둔다. 기존 `InternalVisibilityFixture.kt` 머리 주석과 같은 형식이다.
  - `CountFixture.kt`: `class Alpha { class Nested; companion object }`, `internal interface Beta`, `private object Gamma`
  - `NameNoCallables.kt`: `internal class Other1`
  - `NamePrivateOnly.kt`: `internal class Other2`, `private const val LIMIT = 1`
  - `NameInternalFun.kt`: `internal class Other3`, `internal fun helper(): Int = 1`
  - `NameExpectFun.kt`: `internal class Other4`, `internal expect fun platformValue(): Int`
  - `Matching.kt`: `internal class Matching`
  - `Platformed.android.kt`: `internal class Platformed`
- Modify: `.claude/rules/one-type-per-file.md`(저장소 루트)

**Interfaces:**
- Consumes: `productionFiles()`, `KoFileDeclaration`. 둘 다 기존 `ProjectScope.kt`에 있다.
- Produces: `OneTypePerFileRulesTest.kt` 안의 top-level internal 함수. 시그니처는 아래와 같다.
  - `internal fun topLevelTypes(file: KoFileDeclaration): List<String>`
  - `internal fun hasTopLevelCallables(file: KoFileDeclaration): Boolean`
  - `internal fun baseFileName(file: KoFileDeclaration): String`
  - `internal fun typeCountViolation(file: KoFileDeclaration): String?`
  - `internal fun fileNameViolation(file: KoFileDeclaration): String?`

- [ ] **Step 1: 픽스처 7개와 실패하는 단위 테스트를 쓴다**

`class OneTypePerFileRulesTest`에 넣는다. 픽스처는 `Konsist.scopeFromFile("konsist/src/fixture/kotlin/onetypeperfile/<이름>").files.single()`로 읽는다.

```kotlin
@Test fun countFixture() {
    val file = fixture("CountFixture.kt")
    assertEquals(listOf("Alpha", "Beta"), topLevelTypes(file).sorted())
    assertNotNull(typeCountViolation(file))
}

@Test fun nameFixtures() {
    assertNotNull(fileNameViolation(fixture("NameNoCallables.kt")))
    assertNotNull(fileNameViolation(fixture("NamePrivateOnly.kt")))
    assertNull(fileNameViolation(fixture("NameInternalFun.kt")))
    assertNull(fileNameViolation(fixture("NameExpectFun.kt")))
    assertNull(fileNameViolation(fixture("Matching.kt")))
    assertNull(fileNameViolation(fixture("Platformed.android.kt")))
    assertEquals("Platformed", baseFileName(fixture("Platformed.android.kt")))
    assertNull(typeCountViolation(fixture("Matching.kt")))
}
```

판정 함수는 아직 없으므로, 컴파일되도록 `TODO()` 본문으로 선언만 둔다.

- [ ] **Step 2: 실패를 확인한다**

Run: `cd plugins/network-interceptor/kmp && ./gradlew :konsist:test --tests '*OneTypePerFileRulesTest*'`
Expected: FAIL. `NotImplementedError`가 난다.

- [ ] **Step 3: 판정 함수를 구현한다**

- `topLevelTypes`: 다음 선언 중 `hasPrivateModifier`가 아닌 것의 `name`을 모은다.
  - `file.classes(includeNested = false)`
  - `file.interfaces(includeNested = false)`
  - `file.objects(includeNested = false)`
- `hasTopLevelCallables`: 다음 중 `hasPrivateModifier`가 아닌 것이 하나라도 있으면 참이다.
  - `file.functions(includeNested = false, includeLocal = false)`
  - `file.properties(includeNested = false)`
- `baseFileName`: `file.name.substringBefore('.')`. `file.name`은 확장자를 뺀 이름이다. Konsist 버전에서 확장자가 붙어 나오면 `.kt`를 먼저 뗀다.
- `typeCountViolation`: 타입이 2개 이상이면 `"${file.projectPath}: ${types.joinToString()}"`, 아니면 null.
- `fileNameViolation`: 다음 세 조건이 모두 맞으면 `"${file.projectPath}: file name ${base} != type ${type}"`, 아니면 null.
  - 타입이 정확히 하나다.
  - `!hasTopLevelCallables(file)`이다.
  - `base != type`이다.
- 클래스 KDoc에 쓸 내용:
  - 규칙 문서 경로 `.claude/rules/one-type-per-file.md`
  - 이름 예외가 `private`이 아닌 함수·프로퍼티(`internal`, `expect` 포함)를 센다는 것과 그 이유. 이유는 둘 다 facade 클래스를 만들기 때문이다.

- [ ] **Step 4: 규칙 테스트를 더한다**

```kotlin
@Test fun productionFilesHaveAtMostOneTopLevelType() {
    val files = productionFiles()
    assertTrue(files.isNotEmpty(), "no production sources found, scope is wrong")
    val violations = files.mapNotNull { typeCountViolation(it) }
    assertTrue(violations.isEmpty(), "one non-private top-level type per file:\n${violations.joinToString("\n")}")
}

@Test fun singleTypeFilesAreNamedAfterTheType() {
    val violations = productionFiles().mapNotNull { fileNameViolation(it) }
    assertTrue(violations.isEmpty(), "file name must match its only top-level type:\n${violations.joinToString("\n")}")
}
```

- [ ] **Step 5: 통과를 확인한다**

Run: `cd plugins/network-interceptor/kmp && ./gradlew :konsist:test`
Expected: `BUILD SUCCESSFUL`. 기존 Konsist 테스트와 새 테스트 4개가 모두 통과한다.

- [ ] **Step 6: 규칙이 실제 위반에서 실패하는지 확인한다(커밋하지 않음)**

1. `core/…/internal/JsonPatch.kt` 끝에 `internal class Extra`를 더한다.
2. `./gradlew :konsist:test`를 돌린다. Expected: `productionFilesHaveAtMostOneTopLevelType`이 `JsonPatch.kt: JsonPatch, Extra`로 실패한다.
3. 더한 줄을 지운다.
4. `core/…/internal/Misnamed.kt`를 만든다. 내용은 `package io.github.citytexi.necto.networkinterceptor.internal`와 `internal class Renamed`다.
5. 다시 돌린다. Expected: `singleTypeFilesAreNamedAfterTheType`가 실패한다.
6. 파일을 지운다: `T=plugins/network-interceptor/kmp/core/src/commonMain/kotlin/io/github/citytexi/necto/networkinterceptor/internal/Misnamed.kt; rm "${T:?}"`
7. `git status --short`에 core 변경이 없는지 확인한다.

- [ ] **Step 7: 규칙 문서에 한 줄을 더한다**

`.claude/rules/one-type-per-file.md`의 첫 항목 아래에 다음 줄을 더한다.

```
- Konsist `OneTypePerFileRulesTest`(`plugins/network-interceptor/kmp/konsist`)가 개수와 파일 이름을 빌드에서 확인한다. 이름 예외는 `private`이 아닌 top-level 함수·프로퍼티(`internal`, `expect` 포함)가 남은 파일에 준다. 둘 다 facade 클래스를 만들기 때문이다.
```

- [ ] **Step 8: 포맷과 전체 검사를 돌린다**

Run: `cd plugins/network-interceptor/kmp && ./gradlew ktlintFormat && ./gradlew check`
Expected: `BUILD SUCCESSFUL`. `git diff --exit-code 2956400 -- 'plugins/network-interceptor/kmp/*/api/'`의 exit은 0이다.

- [ ] **Step 9: 커밋한다**

```bash
git add plugins/network-interceptor/kmp/konsist .claude/rules/one-type-per-file.md
git commit -m "test: 파일당 top-level 타입 하나를 Konsist로 검사한다 (#23)"
```
