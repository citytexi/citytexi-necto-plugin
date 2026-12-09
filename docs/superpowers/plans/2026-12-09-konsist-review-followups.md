# Konsist 테스트 리뷰 후속 정리 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 규칙 3 텍스트 스캐너의 두 놓침 버그를 고치고, 위반 메시지 경로 형식·빈 스코프 예외·타입 0개 경계 테스트를 정리한다.

**Architecture:** `plugins/network-interceptor/kmp/konsist/` 테스트 모듈만 바꾼다. 공용 경로·스코프 도우미는 `ProjectScope.kt`, 스캐너는 `LocalFunctionRulesTest.kt` 안의 private 함수다. 모든 변경은 TDD(실패 테스트 → 수정)로 한다.

**Tech Stack:** Kotlin 2.0.21 (JVM 17), Konsist 0.18.1, kotlin-test, Gradle (`plugins/network-interceptor/kmp` 독립 프로젝트).

**Spec:** `docs/superpowers/specs/2026-12-09-konsist-review-followups-design.md`

## Global Constraints

- `konsist/` 모듈만 고친다. `.claude/rules/`, `CLAUDE.md`, 빌드 설정, `core`·`ktor`·`necto` 코드는 건드리지 않는다.
- Konsist 규칙을 약화하거나 지우지 않는다. `@Suppress`·baseline·규칙 비활성화 금지.
- 픽스처(`konsist/src/fixture/`)도 `projectFiles()` 스코프에 들어가 규칙 3 검사를 받는다. 픽스처에 로컬 함수를 넣지 않는다.
- 위반 메시지 경로 형식: 앞 `/` 없는 kmp 프로젝트 상대 경로(`core/src/...`).
- Gradle 명령은 `plugins/network-interceptor/kmp`에서 실행. Kotlin을 고쳤으면 `./gradlew ktlintFormat` 뒤 `./gradlew check` 통과.
- 커밋은 Conventional Commits(`test:`/`fix:`/`refactor:`), 메시지 끝에 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. 여러 줄 클래스 헤더(ktlint 상위 타입 목록 `) : Base(),\n    Other {`, `where` 절, 다음 줄 `{`)가 코드 블록으로 잘못 판정되어 object 식 멤버가 위반이 되는 것 — Task 3 테스트가 고정.
2. 줄바꿈 판정 변경으로 기존 사례(`inBody`, `inLambda`, `inObjectMember`, `afterQuote`)가 빠지는 것 — Task 3에서 기존 단정 유지.
3. 제네릭 리시버(`fun <K, V> Map<K, List<V>>.foo(`)와 `fun interface`·`fun(` 제외가 새 파서에서 깨지는 것 — Task 2 테스트가 고정.
4. 실제 프로젝트 소스에서 새 판정이 거짓 위반을 내는 것 — 각 Task의 `:konsist:test` 전체 실행과 Task 5.
5. 경로 형식이 한 규칙에만 적용되고 다른 규칙에 남는 것 — Task 1에서 세 규칙 파일 모두 `violation()`으로 바꾸고 Task 5에서 임시 위반으로 확인.

---

### Task 1: 위반 경로 형식 통일과 빈 스코프 가드

**Files:**
- Modify: `plugins/network-interceptor/kmp/konsist/src/test/kotlin/io/github/citytexi/necto/networkinterceptor/konsist/ProjectScope.kt`
- Modify: `.../konsist/InternalVisibilityRulesTest.kt:41`, `.../konsist/ModuleImportRulesTest.kt:54,66`, `.../konsist/OneTypePerFileRulesTest.kt:75,84`
- Modify (`trimStart('/')` 대신 `relativePath` 사용): `.../konsist/LocalFunctionRulesTest.kt:146`
- Test: `.../konsist/ProjectScopeTest.kt`, `.../konsist/OneTypePerFileRulesTest.kt`

**Interfaces:**
- Produces (ProjectScope.kt):
  - `internal fun relativePath(projectPath: String): String` — `projectPath.trimStart('/')`
  - `internal val KoFileDeclaration.relativePath: String` — `relativePath(projectPath)`
  - `internal fun violation(file: KoFileDeclaration, detail: String): String` — `"${file.relativePath}: $detail"`
  - `internal fun projectRoot(files: List<KoFileDeclaration> = projectFiles()): File` — 비면 `error("Konsist found no Kotlin files under the project, scope is wrong")`

- [ ] **Step 1: 실패 테스트**

`ProjectScopeTest`에:

```kotlin
@Test
fun relativePathDropsLeadingSlash() {
    assertEquals("core/src/commonMain/kotlin/A.kt", relativePath("/core/src/commonMain/kotlin/A.kt"))
    assertEquals("core/src/commonMain/kotlin/A.kt", relativePath("core/src/commonMain/kotlin/A.kt"))
}

@Test
fun projectRootFailsWithCauseWhenScopeIsEmpty() {
    val e = assertFailsWith<IllegalStateException> { projectRoot(emptyList()) }
    assertEquals("Konsist found no Kotlin files under the project, scope is wrong", e.message)
}
```

```kotlin
@Test
fun violationPrefixesRelativePath() {
    val file = Konsist.scopeFromFile("konsist/src/fixture/kotlin/onetypeperfile/Matching.kt").files.single()
    assertEquals("konsist/src/fixture/kotlin/onetypeperfile/Matching.kt: detail", violation(file, "detail"))
}
```

`OneTypePerFileRulesTest.countFixture`와 `nameFixtures`에 추가:

```kotlin
assertTrue(typeCountViolation(file)!!.startsWith("konsist/src/fixture/kotlin/onetypeperfile/CountFixture.kt: "))
assertTrue(fileNameViolation(fixture("NameNoCallables.kt"))!!.startsWith("konsist/src/fixture/kotlin/onetypeperfile/NameNoCallables.kt: "))
```

(`!!`가 detekt에 걸리면 `assertNotNull(...)` 반환값을 쓴다.)

- [ ] **Step 2: 실패 확인**

Run: `./gradlew :konsist:test --tests '*ProjectScopeTest*' --tests '*OneTypePerFileRulesTest*'`
Expected: 컴파일 실패(`relativePath`, `projectRoot(List)` 없음). 컴파일만 되게 시그니처를 먼저 두면 경로 단정과 예외 타입 단정이 FAIL.

- [ ] **Step 3: 구현**

ProjectScope.kt에 위 Interfaces 넷을 둔다. 세 규칙 파일의 `"${file.projectPath}: ..."` / `"${it.projectPath}: ..."`를 모두 `violation(file, ...)`로 바꾼다. `LocalFunctionRulesTest.declarationSite`의 `containingFile.projectPath.trimStart('/')`를 `containingFile.relativePath`로 바꾼다. `projectRoot`의 `projectFiles().first()`를 가드로 바꾼다.

- [ ] **Step 4: 통과 확인**

Run: `./gradlew :konsist:test`
Expected: BUILD SUCCESSFUL. `grep -rn 'projectPath}' konsist/src/test` 출력 없음, 종료 코드 1.

- [ ] **Step 5: Commit**

`fix: Konsist 위반 메시지 경로를 한 형식으로 맞추고 빈 스코프에 원인을 적는다 (#27)`

---

### Task 2: 함수 이름 파서 (중첩 제네릭)

**Files:**
- Modify: `.../konsist/LocalFunctionRulesTest.kt` (`NAMED_FUN` 사용처 124-171행 부근)

**Interfaces:**
- Produces (LocalFunctionRulesTest.kt, private):
  - `private data class NamedFun(val offset: Int, val name: String)` — `offset`은 `fun` 키워드 위치, `name`은 리시버를 뺀 이름(마지막 `.` 뒤, trim, 백틱 유지)
  - `private fun namedFunctions(code: String): List<NamedFun>` — 주석·문자열을 지운 코드에서 이름 있는 `fun` 전부
- `scanLocalFunctions`와 `declarationSite`가 `NAMED_FUN` 대신 이것을 쓴다. `NAMED_FUN` 정규식은 지운다.

- [ ] **Step 1: 실패 테스트**

```kotlin
@Test
fun `name parser reads nested generics and receivers`() {
    val code =
        """
        fun <T : Comparable<T>> foo(x: T) = x
        fun <K, V> Map<K, List<V>>.bar() = 1
        fun Int.baz() = 2
        fun interface Callback { fun call() }
        val anon = fun(x: Int) = x
        fun `with space`() = 3
        """.trimIndent()
    assertEquals(listOf("foo", "bar", "baz", "call", "`with space`"), namedFunctions(code).map { it.name })
}

@Test
fun `name parser offset is the fun keyword across lines`() {
    val code = "val a = 1\nfun <T>\n    foo(x: T) = x"
    val found = namedFunctions(code).single()
    assertEquals("foo", found.name)
    assertEquals(code.indexOf("fun"), found.offset)
}
```

`text scan flags local functions only`의 소스에 `run { fun <T : Comparable<T>> nested(x: T) = x }`를 `top()` 안에 더하고 기대 목록의 알맞은 위치에 `"nested"`를 넣는다.

- [ ] **Step 2: 실패 확인**

Run: `./gradlew :konsist:test --tests '*LocalFunctionRulesTest*'`
Expected: 새 테스트 컴파일 실패 또는 `> foo`/`> nested`로 FAIL.

- [ ] **Step 3: 구현**

`\bfun\b`를 찾고(`Regex("""\bfun\b""")`), 공백을 건너뛰어 `<`이면 깊이를 세어 짝 `>`까지 건너뛴 뒤, 그 위치에 `(?!interface\b)([\w.`<>?, ]+?)\s*\(` 정규식을 고정해 맞춘다(`find(code, at)`의 `range.first == at` 확인 또는 `matchAt`). 안 맞으면(`fun(`, `fun interface`) 건너뛴다. 이름은 그룹 1의 `substringAfterLast('.').trim()`.

- [ ] **Step 4: 통과 확인**

Run: `./gradlew :konsist:test`
Expected: BUILD SUCCESSFUL (프로젝트 전체 규칙 포함).

- [ ] **Step 5: Commit**

`fix: 로컬 함수 스캐너가 중첩 제네릭 함수 이름을 바르게 읽는다 (#27)`

---

### Task 3: 블록 헤더가 문장 경계(줄바꿈)에서 멈춘다

**Files:**
- Modify: `.../konsist/LocalFunctionRulesTest.kt` (`blockHeader` 176-187행, KDoc 149-153행)

**Interfaces:**
- Consumes: Task 2의 `namedFunctions`.
- Produces: `private fun blockHeader(code: String, brace: Int): String` 시그니처 그대로, 동작만 바뀐다. 보조 `private fun continuesStatement(before: String, after: String): Boolean`.

- [ ] **Step 1: 실패 테스트**

```kotlin
@Test
fun `text scan stops block headers at statement ends`() {
    val source =
        """
        fun top() {
            data class P(val x: Int)
            list.forEach { fun afterDataClass() = 1 }
            val o = object : Painter(),
                Other {
                override fun member() = 1
            }
            class C<T>
                where T : Any {
                fun whereMember() = 2
            }
            class D(val x: Int)
            {
                fun nextLineBraceMember() = 3
            }
            class E(
                val x: Int,
            ) : Base(),
                Other {
                fun superListMember() = 4
            }
            val p =
                object : X() { override fun afterEquals() = 5 }
            foo()
            run { fun afterCall() = 6 }
        }
        """.trimIndent()
    assertEquals(listOf("afterDataClass", "afterCall"), scanLocalFunctions("Fixture.kt", source).map { it.name })
}
```

- [ ] **Step 2: 실패 확인**

Run: `./gradlew :konsist:test --tests '*LocalFunctionRulesTest*'`
Expected: FAIL — 결과에 `afterDataClass`가 없다.

- [ ] **Step 3: 구현**

`blockHeader`가 거꾸로 읽다 깊이 0에서 `\n`을 만나면 `continuesStatement(before, after)`가 참일 때만 계속, 아니면 거기서 멈춘다. `before` = 그 줄바꿈 앞 줄(앞 줄바꿈부터 이 줄바꿈까지), `after` = 이 줄바꿈 뒤부터 `brace`까지(지금까지 읽은 헤더).
- 참: `before.trimEnd()`가 `,` `:` `=` `.` `<` `->` `&&` `||` 중 하나로 끝남, 또는 `after.trim()`이 비었거나 `:` `,` `.` `?.` `where`(단어 경계)로 시작.
KDoc(149-153행)에 "줄바꿈이 문장을 끝내면 헤더도 끝난다"를 더한다.

- [ ] **Step 4: 통과 확인**

Run: `./gradlew :konsist:test`
Expected: BUILD SUCCESSFUL. 기존 `text scan flags local functions only` 단정도 그대로 통과. 실제 소스에서 거짓 위반이 나오면 스펙 "빌더 몫"대로 연속 조건에 더한다(놓치는 쪽으로 넓히지 않는다).

- [ ] **Step 5: Commit**

`fix: 로컬 함수 스캐너가 블록 헤더를 문장 끝에서 멈춰 읽는다 (#27)`

---

### Task 4: 타입 0개 경계 픽스처

**Files:**
- Create: `plugins/network-interceptor/kmp/konsist/src/fixture/kotlin/onetypeperfile/NoTypes.kt`
- Modify: `.../konsist/OneTypePerFileRulesTest.kt`

- [ ] **Step 1: 픽스처**

```kotlin
// Fixture for OneTypePerFileRulesTest: a file left with no non-private top-level type. Not compiled.
package io.github.citytexi.necto.networkinterceptor.fixture

private class Hidden

internal fun helper(): Int = 1

internal val constant: Int = 2
```

- [ ] **Step 2: 테스트**

```kotlin
@Test
fun zeroTypeFixture() {
    val file = fixture("NoTypes.kt")
    assertEquals(emptyList(), topLevelTypes(file))
    assertNull(typeCountViolation(file))
    assertNull(fileNameViolation(file))
}
```

- [ ] **Step 3: 통과 확인**

Run: `./gradlew :konsist:test`
Expected: PASS (경계 회귀 테스트라 처음부터 통과한다. `>= 2`를 `>= 0`으로 임시로 바꾸면 FAIL하는지 확인하고 되돌린다).

- [ ] **Step 4: Commit**

`test: 파일당 타입 하나 규칙의 타입 0개 경계 테스트를 더한다 (#27)`

---

### Task 5: 규칙별 위반 재확인과 전체 검사 (커밋 없음)

- [ ] **Step 1:** `core/src/commonMain/.../` 아무 파일 함수 안에 아래를 임시로 넣고 `./gradlew :konsist:test` → `LocalFunctionRulesTest` FAIL, 메시지에 `core/src/...:<줄>: f`와 `nested`.

```kotlin
data class P(val x: Int)
listOf(1).forEach { fun f() = it }
run { fun <T : Comparable<T>> nested(x: T) = x }
```

- [ ] **Step 2:** 되돌린 뒤, `core` `internal` 패키지 파일에 `public fun leak() = 1`(규칙 2), `core` 파일에 `import io.github.citytexi.necto.networkinterceptor.ktor.*`(규칙 1), 배포 파일 하나에 두 번째 top-level `class Extra`(파일당 타입) — 각각 FAIL과 메시지 경로가 `/`로 시작하지 않음을 확인하고 되돌린다.
- [ ] **Step 3:** `git status`가 깨끗한지(임시 위반 없음) 확인.
- [ ] **Step 4:** `./gradlew ktlintFormat` 뒤 `./gradlew check` → BUILD SUCCESSFUL. 포맷 변경이 있으면 `style:` 아닌 `chore: ktlintFormat 적용 (#27)`로 커밋.
