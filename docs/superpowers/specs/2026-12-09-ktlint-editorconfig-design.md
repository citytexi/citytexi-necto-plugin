# ktlint와 .editorconfig 도입 설계 (#18)

상위 이슈: #17. 이 문서는 짧은 설계다(작은 변경).

## 의도

포맷 지적을 리뷰가 아니라 빌드가 막게 한다. 이후 detekt(#20)·파일 분할(#23) PR의 diff가 포맷 변경과 섞이지 않도록 기존 Kotlin 코드를 먼저 한 번에 정리한다.

## 목표

- 저장소 루트에 `.editorconfig`를 둔다. 앞으로 생길 다른 Gradle 프로젝트도 같은 규칙을 쓴다.
- 루트 `.editorconfig`는 Kotlin뿐 아니라 저장소 전체의 편집기 기본값(문자셋, 줄끝, 들여쓰기)도 정한다. 그래서 저장소의 기존 파일 들여쓰기와 맞아야 한다.
- `plugins/network-interceptor/kmp`의 모든 모듈(`core`, `ktor`, `necto`, 이후 추가 모듈)과 루트 스크립트를 ktlint가 검사하고, `./gradlew check`가 그 검사를 돈다.
- 기존 코드를 `ktlintFormat`으로 정리한다.

## 비목표

- `build-logic`(convention plugin)을 만들지 않는다. Gradle 프로젝트가 하나뿐이다.
- detekt(#20), Konsist·`explicitApi`(#21), Claude 지침(#19, #22), 파일 분할(#23)은 다루지 않는다.
- 모듈별 `build.gradle.kts`에 설정을 손으로 더하지 않는다(#21과 병합 충돌을 피한다). 단, 이 파일들도 ktlint 검사 대상이라 포맷 커밋에서 `ktlintFormat`의 자동 포맷 변경은 들어갈 수 있다.

## 반목표 (기술적으로 통과해도 실패인 것)

- ktlint 규칙 비활성화, `@Suppress`, baseline으로 통과시키는 것.
- 포맷 커밋에 동작 변경이 섞이는 것.
- 일부러 깬 포맷 검증용 변경이 커밋에 남는 것.

## 제약

- Gradle 8.14.3, Kotlin 2.0.21, AGP 8.7.3. CI(`.github/workflows/kmp.yml`)는 이미 `./gradlew check`를 돈다.
- 설정 커밋과 포맷 커밋을 나눈다. Conventional Commits.
- #21(Konsist + `explicitApi`)이 같은 시기에 kmp 빌드를 바꾸고 kmp 아래 새 `:konsist` 모듈을 더한다. `subprojects {}` 일괄 적용이라 `:konsist`도 별도 설정 없이 ktlint 대상이 된다. 두 PR 중 나중에 머지되는 쪽이 최신 `develop`을 받아 충돌을 풀고 `./gradlew ktlintFormat`과 `./gradlew check`를 다시 돌린다.

## 접근 (검토한 것과 고른 것)

코디네이터에게 물었으나 답이 없어 추천안으로 정했다. 기준은 확장성과 안정성이다.

1. 모듈에 ktlint를 붙이는 위치
   - **고름: 루트 `build.gradle.kts`의 기존 `subprojects {}`에서 `apply(plugin = ktlint id)`.** 새 모듈도 빠짐없이 검사된다(확장성). 모듈 build 파일을 건드리지 않아 #21과 충돌하지 않는다(안정성).
   - 버림: 각 모듈 `plugins {}`에 `alias(libs.plugins.ktlint)`. 새 모듈마다 잊지 않고 넣어야 하고 #21과 같은 파일을 고친다.
2. 루트 스크립트(`build.gradle.kts`, `settings.gradle.kts`)를 `check`에 넣는 방법
   - 루트에도 ktlint를 적용해야 이 두 파일이 검사된다. 루트에는 `check` 태스크가 없어서 그대로는 `./gradlew check`가 루트 `ktlintKotlinScriptCheck`를 돌리지 않는다.
   - **고름: 루트 `plugins {}`에 Gradle 기본 `base` 플러그인.** 표준 `check` 수명주기가 생기고 ktlint 플러그인이 스스로 연결한다. detekt 등도 같은 `check`에 붙기만 하면 된다(확장성).
   - 버림: `tasks.register("check") { dependsOn("ktlintCheck") }`. 도구를 더할 때마다 연결을 손으로 써야 한다.
3. ktlint Gradle 플러그인 버전
   - **고름: `14.2.0`.** Pushlog에서 같은 방식으로 검증된 버전(안정성). `15.0.0`은 2026-12-07 출시로 이틀 됐다. 올릴 때는 별도 PR로 포맷 변경과 함께 올린다.

## 설계

- 루트 `.editorconfig`: Pushlog의 것에서 `ktlint_function_naming_ignore_when_annotated_with = Composable`만 뺀다. 시작값 `ktlint_code_style = ktlint_official`, `max_line_length = 140`, `ktlint_ignore_back_ticked_identifier = true`.
  - 내 판단: 저장소의 `.mjs`(`tools/necto-contract`, `plugins/network-interceptor/contract`)는 2칸 들여쓰기다. 루트 `[*]`의 4칸이 편집기에서 이 파일들에 적용되지 않게 2칸 그룹에 `mjs`, `js`를 더한다(목표의 "저장소 기존 파일과 맞춘다"). ktlint 결과에는 영향이 없다.
- `.github/workflows/kmp.yml`: `paths` 필터(pull_request, push 둘 다)에 `.editorconfig`를 더한다. 루트 `.editorconfig`만 바꾼 PR도 ktlint 검사를 거친다. 다른 단계는 바꾸지 않는다.
- `gradle/libs.versions.toml`: `[versions] ktlint-gradle = "14.2.0"`, `[plugins] ktlint = { id = "org.jlleitschuh.gradle.ktlint", version.ref = "ktlint-gradle" }`.
  - 내 판단: 버전 키를 `ktlint-gradle`로 둔다. 나중에 ktlint 엔진 버전을 따로 고정할 때 `ktlint` 키를 엔진용으로 쓸 수 있다. 엔진 버전은 지금 고정하지 않는다(플러그인 버전이 정한다).
- 루트 `build.gradle.kts`: `plugins {}`에 `base`와 `alias(libs.plugins.ktlint)`. `subprojects {}` 맨 앞에서 ktlint 적용. `libs` 접근자는 `subprojects {}` 안에서 하위 프로젝트 기준으로 풀려 실패하므로, 플러그인 id를 블록 밖에서 미리 읽는다.
- 포맷: `./gradlew ktlintFormat`으로 일괄 정리. 자동으로 못 고치는 위반은 코드를 손으로 고치되 동작을 바꾸지 않는다(이름·의미 유지, 줄바꿈·배치만).

## 검증 (완료 조건)

- `./gradlew ktlintCheck`와 `./gradlew check`가 통과한다(기존 테스트 포함).
- CI 두 번째 단계 `./gradlew :ktor:testDebugUnitTest -PktorTestVersion=3.6.2`도 통과한다(포맷 커밋이 `ktor` 코드를 바꾸므로).
- `check --dry-run`에 루트·`core`·`ktor`·`necto`의 ktlint 태스크가 모두 있다.
- 일부러 포맷을 깨면 `ktlintCheck`가 실패하고, 그 실패가 위반 파일을 가리킨다. 깨는 위치(각 하나씩):
  - `core`: `commonMain`, `commonTest`, `androidMain`, `androidUnitTest`, `iosMain`, `iosTest`
  - `ktor`: `commonMain`, `commonTest`, `androidMain`, `androidUnitTest`, `iosMain`
  - `necto`: `main`, `test`
  - 스크립트: `core/build.gradle.kts`, `ktor/build.gradle.kts`, `necto/build.gradle.kts`, 루트 `build.gradle.kts`, 루트 `settings.gradle.kts`
- 같은 깨진 상태에서 `./gradlew check`도 실패한다(CI가 실제로 부르는 명령). 루트 스크립트 하나와 하위 모듈 소스 하나로 확인한다.
- 깨기 확인 뒤 모두 되돌리고, 되돌린 상태에서 `./gradlew ktlintCheck`가 다시 통과하는 것을 본다.
- `@Suppress`·규칙 비활성화·baseline이 추가되지 않았다(`git diff`로 확인).

## 빌더에게 남긴 것

- 수동으로 고쳐야 하는 위반이 나오면 어떻게 고칠지(동작을 바꾸지 않는 범위에서).
