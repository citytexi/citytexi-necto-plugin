# network-interceptor Konsist 구조 규칙 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `plugins/network-interceptor/kmp`에 테스트 전용 `:konsist` 모듈과 규칙 세 개(모듈 import 경계, internal 패키지 비공개, 로컬 함수 금지)를 더해 `./gradlew check`에서 돌게 한다.

**Architecture:** JVM 테스트 전용 모듈 하나. 경로·패키지 판정은 `ProjectScope.kt`의 순수 함수, 규칙은 규칙별 테스트 파일. 판정 로직은 문자열·픽스처 파일로 단위 테스트하고, 규칙 테스트는 `Konsist.scopeFromProject()` 전체에 적용한다.

**Tech Stack:** Kotlin 2.0.21 (`kotlin("jvm")`), Konsist 0.18.1, `kotlin("test")` (JUnit), Gradle 버전 카탈로그.

**Spec:** `docs/superpowers/specs/2026-12-09-konsist-explicit-api-design.md`

## Global Constraints

- 모든 Gradle 명령은 `plugins/network-interceptor/kmp`에서 돌린다.
- 기준 패키지: `io.github.citytexi.necto.networkinterceptor`. 규칙 패키지: `io.github.citytexi.necto.networkinterceptor.konsist`.
- Konsist `0.18.1`. 플러그인 `kotlin-jvm`은 카탈로그 `kotlin` 버전(`2.0.21`). JVM 타깃 17.
- 루트 `build.gradle.kts`, ktlint·detekt·`.editorconfig`, Claude 지침 파일은 건드리지 않는다(#18·#19 범위).
- 규칙 약화, `@Suppress`, 제외 목록 금지. 기존 위반은 코드를 고쳐 없앤다.
- 일부러 넣은 위반은 확인 뒤 되돌리고 커밋하지 않는다.
- 배포 모듈(`core`·`ktor`·`necto`)의 공개 API를 바꾸지 않는다.
- 커밋은 Conventional Commits, 메시지 끝에 `(#21)`.

## Review Focus

1. Konsist가 프로젝트 루트를 `kmp/`가 아닌 저장소 루트나 `konsist/`로 잡는 경우: 스코프 가드가 실패해야 한다(Task 1 `ScopeRulesTest`).
2. `build`라는 이름의 소스 패키지(`.../build/Foo.kt`)가 build 디렉터리로 오인되어 빠지는 경우: 포함되어야 한다(Task 1 `isBuildOutput` 테스트).
3. 와일드카드 import(`import ...networkinterceptor.ktor.*`): Konsist import 이름이 `...ktor.*`여도 위반이어야 한다(Task 2 `forbiddenImports` 테스트).
4. 문자열 템플릿 안의 `{`·`fun`: 로컬 함수로 오인되지 않아야 한다(Task 4 스캐너 픽스처, Pushlog 픽스처 그대로).
5. `expect`/`actual` internal 선언(`secureRandomBytes`): 규칙 2에서 통과해야 한다(Task 3 픽스처에 `internal expect fun` 포함).

---

### Task 1: `:konsist` 모듈, 스코프 판정, 스코프 가드

**Files:**
- Modify: `plugins/network-interceptor/kmp/gradle/libs.versions.toml` (versions `konsist = "0.18.1"`, libraries `konsist = { module = "com.lemonappdev:konsist", version.ref = "konsist" }`, plugins `kotlin-jvm = { id = "org.jetbrains.kotlin.jvm", version.ref = "kotlin" }`)
- Modify: `plugins/network-interceptor/kmp/settings.gradle.kts` (`include(":core", ":ktor", ":necto", ":konsist")`)
- Create: `plugins/network-interceptor/kmp/konsist/build.gradle.kts`
- Create: `konsist/src/test/kotlin/io/github/citytexi/necto/networkinterceptor/konsist/ProjectScope.kt`
- Test: `konsist/src/test/kotlin/.../konsist/ProjectScopeTest.kt`, `konsist/src/test/kotlin/.../konsist/ScopeRulesTest.kt`

**Interfaces:**
- Produces (all `internal`, in `ProjectScope.kt`):
  - `const val BASE_PACKAGE = "io.github.citytexi.necto.networkinterceptor"`
  - `fun isInPackage(name: String, pkg: String): Boolean` — `name == pkg || name.startsWith("$pkg.")`; `name`이 `.*`로 끝나면 떼고 비교.
  - `fun isBuildOutput(projectPath: String): Boolean` — 파일 이름을 뺀 세그먼트 중 `src` 앞쪽(`src`가 없으면 전체)에 `build`나 `.`으로 시작하는 것이 있으면 true.
  - `fun moduleOf(projectPath: String): String` — 앞 `/`를 뗀 첫 세그먼트.
  - `fun sourceSetOf(projectPath: String): String?` — `src` 다음 세그먼트, 없으면 null.
  - `fun isProductionSourceSet(sourceSet: String?): Boolean` — `"main"`이거나 `Main`으로 끝남.
  - `fun projectFiles(): List<KoFileDeclaration>` — `Konsist.scopeFromProject().files`에서 `!isBuildOutput(projectPath)`.
  - `fun productionFiles(): List<KoFileDeclaration>` — `projectFiles()` 중 `isProductionSourceSet(sourceSetOf(projectPath))`.

- [ ] **Step 1: 카탈로그·settings·`konsist/build.gradle.kts` 작성**

`konsist/build.gradle.kts`: `alias(libs.plugins.kotlin.jvm)`; `kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }`, `java { sourceCompatibility/targetCompatibility = 17 }`; `testImplementation(kotlin("test"))`, `testImplementation(libs.konsist)`; `tasks.withType<Test>().configureEach` 안에서 Pushlog와 같은 `inputs.files(rootProject 트리 include("**/src/**/*.kt", "**/*.kts"), exclude("build/**", "*/build/**", "*/*/build/**", "*/*/*/build/**", "**/.gradle/**", "**/.kotlin/**")).withPathSensitivity(RELATIVE).withPropertyName("projectSources")`. publish 플러그인 없음.

- [ ] **Step 2: `ProjectScopeTest` 작성 (실패 확인용)**

```kotlin
@Test fun isInPackageMatchesSelfChildrenAndWildcard() {
    assertTrue(isInPackage("a.b.necto", "a.b.necto"))
    assertTrue(isInPackage("a.b.necto.X", "a.b.necto"))
    assertTrue(isInPackage("a.b.necto.*", "a.b.necto"))
    assertFalse(isInPackage("a.b.nectox.X", "a.b.necto"))
}
@Test fun sourceSetIsTheSegmentAfterSrc() {
    assertEquals("commonMain", sourceSetOf("/core/src/commonMain/kotlin/A.kt"))
    assertEquals("main", sourceSetOf("/necto/src/main/kotlin/A.kt"))
    assertNull(sourceSetOf("/settings.gradle.kts"))
}
@Test fun productionSourceSets() {
    listOf("main", "commonMain", "androidMain", "iosMain").forEach { assertTrue(isProductionSourceSet(it), it) }
    listOf("commonTest", "androidUnitTest", "iosTest", "test", null).forEach { assertFalse(isProductionSourceSet(it), "$it") }
}
@Test fun buildOutputExcludesModuleBuildDirsOnly() {
    assertTrue(isBuildOutput("/core/build/generated/A.kt"))
    assertTrue(isBuildOutput("/.gradle/x/A.kts"))
    assertFalse(isBuildOutput("/core/src/commonMain/kotlin/io/x/build/A.kt"))
    assertFalse(isBuildOutput("/core/build.gradle.kts"))
}
@Test fun moduleIsFirstSegment() { assertEquals("core", moduleOf("/core/src/commonMain/kotlin/A.kt")) }
```

- [ ] **Step 3: `./gradlew :konsist:test` → 컴파일 실패(미정의) 확인**
- [ ] **Step 4: `ProjectScope.kt` 구현 → `./gradlew :konsist:test --tests '*ProjectScopeTest'` PASS**
- [ ] **Step 5: `ScopeRulesTest` 작성**

```kotlin
@Test fun productionScopeCoversEveryShippedSourceSet() {
    val found = productionFiles().map { moduleOf(it.projectPath) to sourceSetOf(it.projectPath) }.toSet()
    val expected = setOf("core" to "commonMain", "core" to "androidMain", "core" to "iosMain",
        "ktor" to "commonMain", "ktor" to "androidMain", "ktor" to "iosMain", "necto" to "main")
    assertTrue(found.containsAll(expected), "missing: ${expected - found}")
}
@Test fun projectScopeCoversTestSourceSetsAndScripts() {
    val paths = projectFiles().map { it.projectPath.trimStart('/') }
    val expected = listOf("core" to "commonTest", "core" to "androidUnitTest", "core" to "iosTest",
        "ktor" to "commonTest", "ktor" to "androidUnitTest", "necto" to "test")
    expected.forEach { (m, s) -> assertTrue(paths.any { it.startsWith("$m/src/$s/") }, "no $m/$s files") }
    listOf("settings.gradle.kts", "core/build.gradle.kts", "ktor/build.gradle.kts", "necto/build.gradle.kts")
        .forEach { assertTrue(it in paths, "no $it") }
}
```

`.kts`가 `scopeFromProject()`에 안 잡히면 Task 4의 텍스트 스캐너가 쓰는 `projectSources(root)` 목록으로 두 번째 테스트를 단정한다(규칙 3이 실제로 보는 목록이 기준).

- [ ] **Step 6: `./gradlew :konsist:test` PASS, `./gradlew check --dry-run | grep :konsist:test` 한 줄 나옴**
- [ ] **Step 7: 커밋** `chore: Konsist 테스트 모듈과 스코프 가드를 추가한다 (#21)`

### Task 2: 규칙 1 — 모듈 import 경계

**Files:**
- Test: `konsist/src/test/kotlin/.../konsist/ModuleImportRulesTest.kt`

**Interfaces:**
- Consumes: `productionFiles`, `moduleOf`, `isInPackage`, `BASE_PACKAGE`.
- Produces (`internal` in the same file): `val FORBIDDEN_IMPORTS: Map<String, List<String>>` = `core` → [`$BASE_PACKAGE.ktor`, `$BASE_PACKAGE.necto`], `ktor` → [`$BASE_PACKAGE.necto`], `necto` → [`$BASE_PACKAGE.ktor`]; `fun forbiddenImports(module: String, imports: List<String>): List<String>`; `val MODULE_PACKAGES: Map<String, String>` = `core` → `$BASE_PACKAGE`, `ktor` → `$BASE_PACKAGE.ktor`, `necto` → `$BASE_PACKAGE.necto`; `fun declaresOwnModulePackage(module: String, pkg: String): Boolean` — `pkg`가 자기 모듈 패키지 아래이고, 다른 모듈 패키지 중 더 긴(더 구체적인) 것 아래가 아님(`core`가 `.ktor`·`.necto` 아래 패키지를 선언하면 false).

- [ ] **Step 1: 테스트 작성**

```kotlin
@Test fun forbiddenImportsFlagsChildAndWildcardOnly() {
    assertEquals(listOf("$BASE_PACKAGE.ktor.KtorX", "$BASE_PACKAGE.necto.*"),
        forbiddenImports("core", listOf("$BASE_PACKAGE.ktor.KtorX", "$BASE_PACKAGE.necto.*", "$BASE_PACKAGE.internal.Engine", "$BASE_PACKAGE.nectox.Y")))
    assertEquals(emptyList(), forbiddenImports("ktor", listOf("$BASE_PACKAGE.Core")))
}
@Test fun modulePackageOwnership() {
    assertTrue(declaresOwnModulePackage("core", "$BASE_PACKAGE.internal"))
    assertFalse(declaresOwnModulePackage("core", "$BASE_PACKAGE.ktor"))
    assertTrue(declaresOwnModulePackage("ktor", "$BASE_PACKAGE.ktor"))
    assertFalse(declaresOwnModulePackage("ktor", "$BASE_PACKAGE.necto.x"))
}
@Test fun filesDeclareTheirOwnModulePackage() {
    // MODULE_PACKAGES의 각 모듈 productionFiles 패키지가 declaresOwnModulePackage를 만족해야 함.
    // 규칙 1은 패키지 = 모듈을 전제하므로 이 단정이 그 전제를 지킨다.
}
@Test fun modulesDoNotImportForbiddenModules() {
    // FORBIDDEN_IMPORTS 각 모듈의 productionFiles가 비면 실패("no <m> sources found, scope is wrong")
    // 위반: "<projectPath>: <import>" 목록이 비어야 함
}
```

- [ ] **Step 2: FAIL 확인(지금 코드에 위반이 없으므로 기대 실패는 미정의 함수로 인한 컴파일 실패) → 구현 → `./gradlew :konsist:test --tests '*ModuleImportRulesTest'` PASS. 규칙 테스트가 위반으로 실패하는 것은 Task 5 Step 1 항목 1에서 확인한다.**
- [ ] **Step 3: 커밋** `test: core·어댑터 모듈 import 경계 Konsist 규칙을 추가한다 (#21)`

### Task 3: 규칙 2 — internal 패키지 비공개

**Files:**
- Test: `konsist/src/test/kotlin/.../konsist/InternalVisibilityRulesTest.kt`

**Interfaces:**
- Consumes: `productionFiles`, `BASE_PACKAGE`, `isInPackage`.
- Produces (`internal`): `fun isInternalPackage(pkg: String): Boolean` (기준 패키지 아래이고 그 뒤 세그먼트에 `internal`); `fun publicTopLevelDeclarations(file: KoFileDeclaration): List<String>` — top-level 클래스·인터페이스·객체·함수·프로퍼티·타입 별칭(includeNested=false, includeLocal=false) 중 `internal`·`private` 수정자가 없거나 `@PublishedApi`가 붙은 것의 `"<name>"`.

- [ ] **Step 1: 테스트 작성** — 픽스처는 `createTempDirectory()`에 `.kt` 파일을 쓰고 `Konsist.scopeFromFile(path).files.single()`로 읽는다.

```kotlin
@Test fun internalPackageDetection() {
    assertTrue(isInternalPackage("$BASE_PACKAGE.internal"))
    assertTrue(isInternalPackage("$BASE_PACKAGE.ktor.internal.x"))
    assertFalse(isInternalPackage("$BASE_PACKAGE.internalx"))
    assertFalse(isInternalPackage("other.internal"))
}
@Test fun publicTopLevelDeclarationsFixture() {
    // 픽스처 본문:
    // package io.github.citytexi.necto.networkinterceptor.internal
    // internal class A { public fun member() = 1 }
    // private fun b() = 1
    // internal expect fun c(): Int
    // class D
    // public object E
    // @PublishedApi internal fun f() = 1
    // public val g = 1
    // public typealias H = Int
    assertEquals(listOf("D", "E", "f", "g", "H").sorted(), publicTopLevelDeclarations(file).sorted())
}
@Test fun internalPackageDeclarationsAreNotPublic() {
    // productionFiles 중 isInternalPackage인 파일이 비면 실패; 위반 "<projectPath>: <name>" 비어야 함
}
```

- [ ] **Step 2: FAIL(컴파일 실패가 기대 결과) → 구현 → `--tests '*InternalVisibilityRulesTest'` PASS. 위반으로 실패하는 것은 Task 5 Step 1 항목 2에서 확인한다.**
- [ ] **Step 3: 커밋** `test: internal 패키지 비공개 Konsist 규칙을 추가한다 (#21)`

### Task 4: 규칙 3 — 로컬 함수 금지와 기존 위반 수정

**Files:**
- Test: `core/src/commonTest/kotlin/io/github/citytexi/necto/networkinterceptor/RuleOperationsTest.kt` (메시지 회귀 테스트 추가)
- Modify: `core/src/commonMain/kotlin/io/github/citytexi/necto/networkinterceptor/internal/RuleOperations.kt:42-48`
- Create: `konsist/src/test/kotlin/.../konsist/LocalFunctionRulesTest.kt`
- Modify: 규칙이 처음 실행에서 보고하는 테스트 소스 파일(있으면)

**Interfaces:**
- Consumes: `projectFiles`, `isBuildOutput`.

- [ ] **Step 1: `RuleOperationsTest`에 메시지 회귀 테스트 추가** — 첫 op는 유효한 `setStatus`, 두 번째 op는 `{"op":"setHeader"}`(필드 누락)일 때 `OperationResult.Failed`의 메시지가 정확히 `"Unsupported or malformed operation at index 1: setHeader"`이고 reason이 `"unsupportedOperation"`. 같은 테스트 파일에 두 경우를 더한다: 두 번째 op가 `{}`(op 필드 없음)일 때와 두 번째 op가 `1`(객체 아님)일 때 메시지가 정확히 `"Unsupported or malformed operation at index 1: ?"`, reason `"unsupportedOperation"`. `./gradlew :core:testDebugUnitTest --tests '*RuleOperationsTest'` PASS(현 코드 기준).
- [ ] **Step 2: `unsupported`를 `private fun unsupported(index: Int, name: String?): OperationResult`(같은 파일 top-level)로 빼고 호출부를 `unsupported(i, name)`으로 바꾼다. Step 1 테스트 PASS.**
- [ ] **Step 3: 커밋** `refactor: RuleOperations의 로컬 함수를 private 함수로 뺀다 (#21)`
- [ ] **Step 4: `LocalFunctionRulesTest` 작성** — Pushlog `konsist/src/test/kotlin/com/citytexi/pushlog/konsist/LocalFunctionRulesTest.kt`를 옮긴다: 테스트 `no function declares a local function`, `text scan flags local functions only`(같은 픽스처, 기대값 `listOf("inBody", "inLambda", "inObjectMember")`). 파일 필터는 `projectFiles()`, 텍스트 스캔 루트 산출과 `projectSources`·스캐너 함수는 그대로. 패키지만 바꾼다.
- [ ] **Step 5: `./gradlew :konsist:test --tests '*LocalFunctionRulesTest'`** — 보고된 위반마다 매개변수를 받는 private 함수(테스트면 같은 클래스의 private 멤버)로 뺀다. 해당 모듈 테스트(`:core:allTests` 또는 `:ktor:allTests`, `:necto:testDebugUnitTest`)와 규칙이 PASS.
- [ ] **Step 6: 커밋** `test: 로컬 함수 금지 Konsist 규칙을 추가한다 (#21)` (테스트 소스 수정이 있으면 같은 커밋 또는 `refactor:` 별도 커밋)

### Task 5: 검증 (커밋 없음)

- [ ] **Step 1: 위반 실패 확인** — 각각 넣고 `./gradlew :konsist:test`가 해당 테스트로 FAIL, 출력 요지 기록, `git checkout -- <file>`로 되돌림:
  1. `core/.../CoreHandlers.kt`에 `import io.github.citytexi.necto.networkinterceptor.ktor.NetworkInterceptorAbortedException` → `modulesDoNotImportForbiddenModules` FAIL.
  2. `core/.../internal/Glob.kt` `internal object Glob` → `public object Glob` → `internalPackageDeclarationsAreNotPublic` FAIL.
  3. `core/.../Limits.kt`의 함수 하나에 `fun local() = 1`, 람다 안 `run { fun inLambda() = 2 }`, `core/src/commonTest/.../LimitsTest.kt` 함수에 `fun inTest() = 3` → `no function declares a local function` FAIL, 세 위반 모두 보고.
  되돌린 뒤 `git status --short` 깨끗함.
- [ ] **Step 2: 캐시 무효화** — `./gradlew :konsist:test --build-cache` 후 `core/.../Limits.kt`에 빈 줄 추가 → `./gradlew :konsist:test --build-cache --console=plain | grep ':konsist:test'`가 `UP-TO-DATE`/`FROM-CACHE` 아님. 되돌림.
- [ ] **Step 3: explicitApi 확인** — `grep -n 'explicitApi()' core/build.gradle.kts ktor/build.gradle.kts necto/build.gradle.kts` 세 줄.
- [ ] **Step 4: 공개 API 비교** — scratchpad에 init script `bcv.init.gradle.kts`: `initscript`에 `org.jetbrains.kotlinx:binary-compatibility-validator:0.16.3`, `rootProject { apply(plugin = "org.jetbrains.kotlinx.binary-compatibility-validator"); configure<ApiValidationExtension> { ignoredProjects += "konsist"; klib { enabled = true } } }`. `git worktree add <scratchpad>/develop origin/develop`(다른 워크트리와 stash 공유 주의, stash 쓰지 않음). 두 곳에서 `./gradlew -I <init> apiDump` → `diff -r develop/.../core/api core/api` 등 세 모듈. 같아야 함. init script가 안 되면 `assembleRelease` 후 각 AAR `classes.jar`를 `javap -public -cp` 클래스 목록으로 덤프해 비교, iOS는 `~/.konan/kotlin-native-prebuilt-macos-aarch64-2.0.21/bin/klib dump-abi`로 비교. 생성된 `api/` 디렉터리는 지우고 커밋하지 않음. 비교 끝나면 `git worktree remove`.
- [ ] **Step 5: `./gradlew check`** 통과, 소요·결과 기록.

### Task 6: 후속 이슈와 PR

- [ ] **Step 1:** `create-issue` 스킬로 #17 하위 이슈 생성: binary-compatibility-validator 상시 도입(apiDump 커밋, `apiCheck`를 `check`에 연결, klib 포함). 본문에 "#18 머지 뒤 착수"와 이유(루트 빌드 스크립트 충돌) 명시.
- [ ] **Step 2:** `git push -u origin feature/konsist-explicit-api`, `gh pr create --base develop --title "feat: Konsist 구조 규칙 도입과 explicitApi 확인 (#21)"`. 본문: 규칙 3개와 스코프, 위반 실패 출력 요지, explicitApi는 이미 켜져 있음, 공개 API 비교 방법·결과, 바뀐 선언 없음, #18 충돌 가능 파일, 후속 이슈 링크, `Closes #21`.
