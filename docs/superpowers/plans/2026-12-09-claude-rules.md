# Kotlin·KMP용 Claude 규칙 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `.claude/rules/`에 Kotlin·KMP 규칙 세 개를 `paths`로 lazy하게 두고, 루트 `CLAUDE.md`에 검사 우회 금지와 규칙 폴더 라우팅 한 줄을 더한다.

**Architecture:** 규칙 파일은 빌드 검사(Konsist 테스트, `isProductionSourceSet`)와 같은 범위의 `paths`를 갖는다. 루트는 모든 작업에 걸리는 금지 사항만 더한다. 코드 변경은 없다.

**Tech Stack:** Markdown, Claude Code `paths` 프론트매터, `git ls-files` glob pathspec, `InstructionsLoaded` 훅.

**Spec:** `docs/superpowers/specs/2026-12-09-claude-rules-design.md`

## Global Constraints

- 규칙 파일은 반드시 `paths` 프론트매터를 둔다. `.claude/rules/`에 다른 파일을 두지 않는다.
- 루트 `CLAUDE.md`에 `@` import를 쓰지 않는다. Review team 블록(`<!-- team-plugin v1.1.0 -->` ~ `<!-- /team-plugin -->`)은 바이트 그대로.
- `paths` 값(스펙 그대로):
  - `no-local-functions.md`: `plugins/**/*.kt`, `plugins/**/*.kts`
  - `one-type-per-file.md`: `plugins/**/src/main/**/*.kt`, `plugins/**/src/*Main/**/*.kt`
  - `kmp-library.md`: `plugins/**/kmp/**`
- 포맷 규칙은 옮겨 적지 않고 루트 `.editorconfig`를 가리킨다. `kmp-library.md`는 `plugins/network-interceptor/CLAUDE.md`의 모듈 표를 반복하지 않는다.
- detekt(#20)·BCV(#26) 태스크 이름은 적지 않는다.
- 커밋은 Conventional Commits(`docs:`), 끝에 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. `necto`의 `src/main` 파일을 다룰 때 `one-type-per-file`이 붙지 않으면 배포 코드인데 규칙이 빠진다 → Task 2 범위 검사와 Task 3 로딩 관찰 10번.
2. `.kts` 빌드 스크립트에 로컬 함수를 쓰면 빌드는 막는데 규칙이 안 붙는다 → Task 2 범위 검사(`.kts` 6개), Task 3 관찰 12번.
3. 테스트 소스셋 파일에 `one-type-per-file`이 붙어 테스트 헬퍼 분할을 요구하게 되는 것 → Task 2 범위 검사(테스트 소스셋 0개).
4. 계약 JS·manifest 작업에 KMP 규칙이 붙어 문맥을 늘리는 것 → Task 2 `kmp-library` 범위, Task 3 관찰 13번.
5. 규칙 문서의 예외(람다 값, 클래스 본문 멤버)가 `LocalFunctionRulesTest`와 어긋나 Claude가 빌드를 못 통과하는 코드를 쓰는 것 → Task 2 수동 대조.

---

### Task 1: 루트 `CLAUDE.md` 금지 사항과 라우팅

**Files:**
- Modify: `CLAUDE.md` ("설계 판단 기준" 절 끝과 "## 커밋" 사이, "작업별 진입점" 표 끝)

**Interfaces:**
- Produces: 라우팅 표에서 `.claude/rules/`로 가는 링크 `[`.claude/rules/`](.claude/rules/)`. Task 2가 그 폴더를 채운다.

- [ ] **Step 1: "## 금지 사항" 절을 "## 커밋" 바로 앞에 더한다.** 내용 세 줄:
  - `@Suppress`, detekt baseline, ktlint 규칙 비활성화로 검사를 우회하지 않는다.
  - Konsist 규칙(테스트)을 약화하거나 지우지 않는다.
  - 규칙이 막으면 코드 구조를 고친다. 규칙이 틀렸다고 보면 우회하지 말고 이슈로 올린다.
- [ ] **Step 2: 라우팅 표 끝에 한 줄을 더한다:** `| Kotlin·KMP 코드 규칙 | [`.claude/rules/`](.claude/rules/). `paths`에 맞는 파일을 다룰 때 자동으로 붙으므로 따로 읽지 않아도 된다 |`
- [ ] **Step 3: 확인.**
  - `grep -nE '(^|[[:space:]])@[A-Za-z0-9_./~-]' CLAUDE.md` → `@Suppress` 줄만 나와야 한다(백틱 안). 백틱 밖 `@경로`가 없는지 눈으로 본다.
  - `diff <(sed -n '/<!-- team-plugin/,/<!-- \/team-plugin -->/p' CLAUDE.md) <(git show origin/develop:CLAUDE.md | sed -n '/<!-- team-plugin/,/<!-- \/team-plugin -->/p')` → 출력 없음.
  - `grep -n '^## ' CLAUDE.md` → 순서에 `설계 판단 기준`, `금지 사항`, `커밋`이 연달아 있다.
  - `sed -n '/^## 금지 사항/,/^## 커밋/p' CLAUDE.md | grep -cE 'Suppress|baseline|ktlint|Konsist'` → 2 이상이고, 네 단어가 모두 나온다.
  - `test -e .claude/rules` (Task 2 뒤) — 라우팅 표 링크 대상. Task 2 Step 3에서 함께 확인한다.
- [ ] **Step 4: Commit** `docs: 루트 CLAUDE.md에 검사 우회 금지와 규칙 폴더 라우팅을 더한다 (#22)`

### Task 2: 규칙 파일 세 개

**Files:**
- Create: `.claude/rules/no-local-functions.md`, `.claude/rules/one-type-per-file.md`, `.claude/rules/kmp-library.md`

**Interfaces:**
- Consumes: 테스트 `plugins/network-interceptor/kmp/konsist/src/test/kotlin/io/github/citytexi/necto/networkinterceptor/konsist/{LocalFunctionRulesTest,ModuleImportRulesTest,InternalVisibilityRulesTest,ProjectScope}.kt`. 링크는 저장소 루트 기준 상대 경로로 `.claude/rules/`에서 `../../plugins/...`.

- [ ] **Step 1: 범위 검사 스크립트를 scratchpad에 둔다(커밋하지 않음).** 각 패턴을 `git ls-files ':(glob)<패턴>'`으로 돌린다. `kmp-library`는 `plugins/**/kmp/**`. 기대값:
  - `one-type-per-file` 결과 == `git ls-files 'plugins/**/*.kt'` 중 `src/` 다음 디렉터리가 `main`이거나 `Main`으로 끝나는 것. 결과에 `Test`·`/test/`가 들어간 경로 0개. `necto/src/main` 1개 이상, `core/src/commonMain` 1개 이상.
  - `no-local-functions` 결과에 `.kts` 6개, `commonTest` `.kt` 1개 이상.
  - `kmp-library` 결과가 모두 `plugins/network-interceptor/kmp/`로 시작한다.
- [ ] **Step 2: 세 파일을 쓴다.** 내용은 스펙 "설계"의 각 절 그대로. 제목 `# ...` 하나, 불릿 위주, 각 규칙에 이유 한 줄. 필수 문구:
  - `no-local-functions.md`: 빌드에서 `LocalFunctionRulesTest`가 막는다(링크). 대상 4종: 함수 본문, `init` 블록, 접근자(getter/setter), 람다(Ktor `on(...) { }`, 코루틴 빌더, Gradle `subprojects { }` 같은 블록) 안의 이름 있는 `fun`. 예외 4종: 클래스 본문 멤버(companion, 로컬 클래스, object 식 포함), 익명 함수(`fun(x: Int) { }`), 람다 값(`val f = { }`), `.kts` 스크립트의 top-level 함수.
  - `one-type-per-file.md`: "타입을 다른 파일로 옮길 때 top-level 함수는 옮기지 않는다. 옮기면 JVM facade 클래스(`XxxKt`)가 바뀌어 배포된 바이너리 호환이 깨진다." 기존 위반 분할은 #23 몫이라 다른 작업 PR로 끌어오지 않는다.
  - `kmp-library.md`: `commonMain` 플랫폼 API 금지·`expect`/`actual`, 공개 API 변경 시 하위 호환 확인·PR 기재, `explicitApi()`, `ModuleImportRulesTest`·`InternalVisibilityRulesTest`(링크) + 경계는 플러그인 `CLAUDE.md` 모듈 표, `plugins/<이름>/kmp/` 관례, `./gradlew check`·`./gradlew ktlintFormat`·`.editorconfig`(링크), `konsist/src/fixture/` 고치지 않음.
- [ ] **Step 3: 확인.**
  - Step 1 스크립트 → 기대값 모두 충족.
  - `for f in .claude/rules/*.md; do head -1 "$f"; grep -c '^paths:' "$f"; done` → 각 `---`, `1`. `ls .claude/rules` → 세 파일만.
  - `grep -n 'XxxKt' .claude/rules/one-type-per-file.md` → 1줄.
  - 링크 검사: `.claude/rules/*.md`와 루트 `CLAUDE.md`의 `](...)` 상대 경로가 모두 존재한다(파일 위치 기준으로 `test -e`, 스크립트).
  - 테스트 이름: `grep -rlE 'class (LocalFunctionRulesTest|ModuleImportRulesTest|InternalVisibilityRulesTest)' plugins/network-interceptor/kmp/konsist/src/test` → 3개 파일.
  - 들여오지 않는 규칙: `git ls-files | grep -E 'layer-boundaries|design-system-components|docs-and-wiki|no-dto-serialization-test|repository-package|source-package'` → 없음.
  - 수동 대조 1: `no-local-functions.md`의 대상 4종·예외 4종을 `LocalFunctionRulesTest` KDoc(줄 15–32)과 판정 코드(`scanLocalFunctions`, `isTopLevelOrMember`)와 비교. 람다 값은 `fun` 선언이 아니라 스캔 대상이 아님을 확인한다. 다르면 문서를 테스트에 맞춘다.
  - 수동 대조 2: `one-type-per-file`의 두 패턴을 `ProjectScope.kt`의 `sourceSetOf`(`src` 바로 다음 디렉터리)·`isProductionSourceSet`(`main` 또는 `Main`으로 끝남)과 비교한다. Step 1 결과 집합이 이 두 함수로 거른 집합과 같은지로 확인한다.
  - 두 대조 결과를 PR 본문용으로 적어 둔다.
- [ ] **Step 4: Commit** `docs: Kotlin·KMP용 Claude 규칙 세 개를 더한다 (#22)`

### Task 3: 빌드와 로딩 관찰

**Files:** 없음(검증만). 관찰 로그는 scratchpad.

- [ ] **Step 1:** `cd plugins/network-interceptor/kmp && ./gradlew check` → `BUILD SUCCESSFUL`.
- [ ] **Step 2: 훅 설정을 scratchpad에 둔다:** `{"hooks":{"InstructionsLoaded":[{"hooks":[{"type":"command","command":"jq -r '[.load_reason,.file_path]|@tsv' >> \"$LOG\""}]}]}}`
- [ ] **Step 3: 저장소 루트에서 다섯 번 돌린다.** 공통: `H=<scratchpad>/hooks.json`, 매번 새 `LOG=<scratchpad>/load-N.log`, 명령 `LOG=$LOG claude -p --settings $H --allowedTools Read -- "<프롬프트>"`. (9)만 `--allowedTools` 없이 돌린다. 판정은 `.claude/rules/` 줄만 본다.
  - (9) `"Reply OK. Do not use tools."` → `session_start` 줄에 `.claude/rules/` 없음.
  - (10) `"Read plugins/network-interceptor/kmp/necto/src/main/kotlin/io/github/citytexi/necto/networkinterceptor/necto/JsonBridge.kt and reply OK."` → `path_glob_match` 줄에 세 rule.
  - (11) `"Read plugins/network-interceptor/kmp/core/src/commonTest/kotlin/io/github/citytexi/necto/networkinterceptor/AdapterApiTest.kt and reply OK."` → `no-local-functions`·`kmp-library`만.
  - (12) `"Read plugins/network-interceptor/kmp/core/build.gradle.kts and reply OK."` → `no-local-functions`·`kmp-library`만.
  - (13) `"Read plugins/network-interceptor/contract.md and reply OK."` → rule 줄 없음.
  - 기대와 다르면 `paths` glob 해석 차이를 확인하고 Task 2 패턴을 고친 뒤 다시 돈다.
- [ ] **Step 4:** 관찰 결과 표를 PR 본문에 쓸 수 있게 정리한다. 커밋 없음.
