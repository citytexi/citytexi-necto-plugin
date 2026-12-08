# ktlint와 .editorconfig 도입 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 루트 `.editorconfig`와 ktlint Gradle 플러그인을 붙여 `plugins/network-interceptor/kmp`의 `./gradlew check`가 포맷 위반을 막게 하고, 기존 코드를 한 번 포맷한다.

**Architecture:** 루트 `build.gradle.kts`가 자신(`base` + ktlint)과 `subprojects {}`의 모든 모듈에 ktlint를 적용한다. 규칙은 저장소 루트 `.editorconfig` 하나에 둔다. 모듈 build 파일에는 설정을 더하지 않는다.

**Tech Stack:** Gradle 8.14.3, Kotlin 2.0.21(KMP), AGP 8.7.3, `org.jlleitschuh.gradle.ktlint` 14.2.0.

**Spec:** `docs/superpowers/specs/2026-12-09-ktlint-editorconfig-design.md`

## Global Constraints

- `.editorconfig`: Pushlog 것에서 `ktlint_function_naming_ignore_when_annotated_with = Composable`만 뺀다. `ktlint_code_style = ktlint_official`, `max_line_length = 140`, `ktlint_ignore_back_ticked_identifier = true`.
- ktlint 규칙 비활성화, `@Suppress`, baseline 금지.
- 설정 커밋과 포맷 커밋을 나눈다. 포맷 커밋에 동작 변경을 섞지 않는다.
- 모듈별 `build.gradle.kts`에 설정을 손으로 더하지 않는다(자동 포맷 변경만 허용).
- `build-logic`을 만들지 않는다.
- 일부러 깬 포맷은 커밋하지 않는다.
- Conventional Commits. 커밋 끝에 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. 루트 `build.gradle.kts`·`settings.gradle.kts`의 위반이 `./gradlew check`에서 실패하는가(루트에는 원래 `check`가 없다) → Task 3 깨기 확인.
2. KMP 테스트 소스셋(`androidUnitTest`, `iosTest`)과 `necto` `test`가 실제로 검사되는가 → Task 3.
3. 손으로 고친 줄(줄 길이, 연속 KDoc)이 동작을 바꾸지 않는가 → Task 2 `check` + Ktor 3.6.2 테스트, diff 확인.
4. `ktlintFormat`이 테스트 문자열 리터럴(raw string 안 JSON)을 바꾸지 않는가 → Task 2 `check`가 잡는다.
5. 루트 `.editorconfig`만 바꾼 PR도 CI가 도는가 → Task 1 `kmp.yml` paths.

---

### Task 1: 설정 커밋 (.editorconfig, 버전 카탈로그, 루트 빌드, CI paths)

**Files:**
- Create: `.editorconfig`
- Modify: `plugins/network-interceptor/kmp/gradle/libs.versions.toml`
- Modify: `plugins/network-interceptor/kmp/build.gradle.kts` (plugins 블록, `subprojects {}` 앞)
- Modify: `.github/workflows/kmp.yml` (`paths` 두 곳)
- Add: 스펙과 이 플랜 문서(별도 `docs:` 커밋)

**Interfaces:**
- Produces: 루트·`core`·`ktor`·`necto`에 `ktlintCheck`/`ktlintFormat` 태스크, 루트 `check`가 `ktlintKotlinScriptCheck`에 의존.

- [ ] **Step 1:** `.editorconfig` 작성. 섹션: `[*]`(utf-8, lf, 4칸 space, final newline, trim), `[*.{kt,kts}]`(위 세 값), `[*.{yml,yaml,json,toml,mjs,js}]`(2칸), `[*.bat]`(crlf).
- [ ] **Step 2:** `libs.versions.toml`: `[versions] ktlint-gradle = "14.2.0"`, `[plugins] ktlint = { id = "org.jlleitschuh.gradle.ktlint", version.ref = "ktlint-gradle" }`.
- [ ] **Step 3:** 루트 `build.gradle.kts`: `plugins {}`에 `base`와 `alias(libs.plugins.ktlint)`. 블록 밖에 `val ktlintPluginId: String = libs.plugins.ktlint.get().pluginId`(`subprojects {}` 안의 `libs`는 하위 프로젝트 기준으로 풀려 실패한다). `subprojects {}` 맨 앞에 `apply(plugin = ktlintPluginId)`. 각 줄에 이유 주석.
- [ ] **Step 4:** `kmp.yml`: pull_request·push `paths`에 `".editorconfig"` 추가. 검증: `grep -c '".editorconfig"' .github/workflows/kmp.yml` → `2`. PR을 올린 뒤 KMP 워크플로가 돌았는지 확인한다.
- [ ] **Step 4a: 규칙 비활성화 없음 확인.** `grep -nE '^ktlint_' .editorconfig` → 정확히 `ktlint_code_style = ktlint_official`, `ktlint_ignore_back_ticked_identifier = true` 두 줄. `grep -n disabled .editorconfig` → 출력 없음.
- [ ] **Step 4b: 들여쓰기 샘플 확인.** `.mjs`(`tools/necto-contract`, `plugins/network-interceptor/contract`), `kmp.yml`, `manifest.json`, `libs.versions.toml`(들여쓰기 없음)의 선행 공백 폭이 2의 배수, `.kt`/`.kts`는 4의 배수인지 `grep -oE '^ +'`로 본다.
- [ ] **Step 5: 검증.** `cd plugins/network-interceptor/kmp && ./gradlew check --dry-run | grep -E 'ktlint.*Check|:check'`. Expected: `:ktlintKotlinScriptCheck`, `:core:`·`:ktor:`의 `CommonMain`·`CommonTest`·`AndroidMain`·`AndroidUnitTest`·`IosMain`·`IosTest` 소스셋 체크, `:necto:`의 `Main`·`Test` 소스셋 체크, 각 모듈 `ktlintKotlinScriptCheck`.
- [ ] **Step 6:** `./gradlew ktlintCheck` 실행. Expected: FAIL(기존 코드 위반). 이 상태로 커밋한다(포맷은 Task 2).
- [ ] **Step 7: 커밋 두 개.**
  - `docs: ktlint·.editorconfig 도입 스펙과 플랜` (spec, plan)
  - `chore: ktlint와 루트 .editorconfig를 도입한다` (`.editorconfig`, `libs.versions.toml`, `build.gradle.kts`, `kmp.yml`)

### Task 2: 포맷 커밋 (ktlintFormat + 자동 수정 불가 위반 손수 수정)

**Files:**
- Modify: `plugins/network-interceptor/kmp/**/*.kt`, `**/*.gradle.kts`, `settings.gradle.kts` (포맷만)

**Interfaces:**
- Consumes: Task 1의 `ktlintFormat`.

- [ ] **Step 1:** `./gradlew ktlintFormat`. 남는 위반이 있으면 한 번 더 돌린다.
- [ ] **Step 2:** 자동 수정 불가 위반(사전 조사 기준 7건)을 손으로 고친다. 동작은 바꾸지 않는다.
  - `Exceeded max line length (140)`: `RuleStore.kt`, `ValidatorTest.kt`, `NetworkInterceptorKtor.kt`, `RegistrationTest.kt`. 줄바꿈으로만 줄인다. 문자열 리터럴 내용은 바꾸지 않는다(필요하면 리터럴을 지역 `val`로 빼되 값은 동일).
  - `a KDoc may not be preceded by a KDoc`: `Validator.kt`. 연속된 KDoc을 하나로 합치거나 앞 것을 `//` 주석으로 바꾼다. 문구는 유지한다.
- [ ] **Step 3: 검증.** `./gradlew ktlintCheck` → BUILD SUCCESSFUL.
- [ ] **Step 4: 검증.** `./gradlew check` → BUILD SUCCESSFUL(기존 테스트 전부 통과).
- [ ] **Step 5: 검증.** `./gradlew :ktor:testDebugUnitTest -PktorTestVersion=3.6.2` → BUILD SUCCESSFUL.
- [ ] **Step 6: 검증.** `git diff origin/develop -- .editorconfig '*.kt' '*.kts' | grep -nE '^\+.*(@Suppress|ktlint-disable|baseline|= *disabled)'` → 출력 없음. `git diff --stat`에 `.kt`/`.kts` 외 파일 없음.
- [ ] **Step 7: 커밋.** `chore: ktlintFormat으로 기존 Kotlin 코드 포맷을 정리한다`. 본문에 손으로 고친 파일과 이유를 적는다.

### Task 3: 깨기 확인 (커밋 없음)

- [ ] **Step 1:** 스펙 `## 검증`의 위치마다 위반 하나를 넣는다: 기존 코드 줄 하나의 끝에 공백 두 칸(trailing whitespace)을 붙인다. 코드 내용은 바꾸지 않는다. 위치: `core` commonMain·commonTest·androidMain·androidUnitTest·iosMain·iosTest, `ktor` commonMain·commonTest·androidMain·androidUnitTest·iosMain, `necto` main·test, `core/ktor/necto/build.gradle.kts`, 루트 `build.gradle.kts`, `settings.gradle.kts`.
- [ ] **Step 2:** `./gradlew ktlintCheck --continue 2>&1 | grep -E '\.kts?:[0-9]+:[0-9]+' | sort -u`(14.2.0 콘솔 형식 `<경로>:<줄>:<열> <메시지>`, Task 1 Step 6에서 확인됨). Expected: FAIL, 깬 18개 파일이 모두 나온다.
- [ ] **Step 3:** `./gradlew check --continue` → FAIL, 실패 태스크에 `:ktlintKotlinScriptCheck`와 하위 모듈 소스셋 체크가 있다.
- [ ] **Step 4:** `git checkout -- .`로 되돌린다(Task 2 커밋 뒤라 작업 트리는 깨기 변경만 있다). `git status --short` → 비어 있음. `./gradlew ktlintCheck` → 성공.
