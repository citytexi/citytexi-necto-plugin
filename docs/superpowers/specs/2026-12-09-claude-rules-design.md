# Kotlin·KMP용 Claude 규칙(`.claude/rules`) 설계

이슈: #22 (상위 #17, #19 구조 위에 규칙 내용을 더한다. #23 파일 분할을 막고 있다)

## 의도

빌드가 막기 전에 Claude가 규칙을 알고 Kotlin 코드를 쓰게 한다. 규칙은 `paths`가 맞는 파일을 다룰 때만 붙어 다른 작업의 문맥을 늘리지 않는다(#19 배치 표). 검사를 우회하지 말라는 금지 사항은 모든 작업에 걸리므로 루트 `CLAUDE.md`에 둔다.

## 목표

- `.claude/rules/`에 `no-local-functions.md`, `one-type-per-file.md`, `kmp-library.md`를 두고 셋 다 `paths` 프론트매터를 갖는다.
- `one-type-per-file.md`에 "타입을 옮길 때 공개 top-level 함수·프로퍼티는 옮기지 않는다(JVM facade 클래스 유지)" 줄이 있다.
- 루트 `CLAUDE.md`에 금지 사항 절이 있다: `@Suppress`(ktlint·detekt 규칙), detekt baseline, ktlint 비활성화로 검사를 우회하지 않는다. Konsist 규칙을 약화하거나 지우지 않는다. 규칙이 막으면 구조를 고친다. 컴파일러 경고 억제는 좁게 두고 이유를 적는다(기존 `EngineInspection.android.kt`의 `@Suppress("UNCHECKED_CAST")`와 충돌하지 않게, 최종 리뷰 반영).
- 루트 라우팅 표에서 규칙 폴더를 찾을 수 있다.

## 비목표

- 기존 코드를 규칙에 맞게 고치기(파일 분할): #23.
- detekt(#20), 공개 API 덤프(#26) 도입과 그 안내. 아직 develop에 없으므로 규칙 문서에 그 태스크 이름을 적지 않는다. 금지 사항의 "detekt baseline"은 도구가 들어오기 전에도 뜻이 같아 그대로 둔다.
- 앱 전제 규칙: Pushlog `layer-boundaries.md`·`design-system-components.md`·`docs-and-wiki.md`, TEAMYG-Android `no-dto-serialization-test.md`·`repository-package.md`·`source-package.md`는 들여오지 않는다.

## 안티 목표

- `paths` 없는 rule 파일(세션 시작 때 읽혀 lazy loading이 깨진다). README 같은 보조 `.md`도 `.claude/rules/`에 두지 않는다.
- 루트 `CLAUDE.md`의 `@import`, Review team 블록 형식 변경.
- 규칙 문서가 빌드 검사와 다른 말을 하는 것(규칙과 테스트가 어긋나면 Claude가 통과 못 할 코드를 쓴다).
- `.editorconfig` 포맷 규칙을 옮겨 적는 것. 파일을 가리킨다.
- `kmp-library.md`가 `plugins/network-interceptor/CLAUDE.md`와 같은 내용을 반복하는 것.

## 제약

- `paths`는 Claude Code의 glob이다. 목록으로 여러 패턴을 줄 수 있다([memory#path-specific-rules](https://code.claude.com/docs/en/memory#path-specific-rules)).
- 배포 코드 판정 기준은 Konsist `ProjectScope.kt`의 `isProductionSourceSet`: 소스셋 이름이 `main`이거나 `Main`으로 끝난다. 현재 `:necto`는 `src/main`, `:core`·`:ktor`는 `src/commonMain`·`androidMain`·`iosMain`이다.
- `no-local-functions`는 `:konsist`의 `LocalFunctionRulesTest`가 막는다. 범위는 프로젝트의 `.kt`와 `.kts` 전부(배포·테스트 포함).
- 모듈 경계와 internal 패키지 비공개는 `ModuleImportRulesTest`·`InternalVisibilityRulesTest`가 막는다.
- `konsist/src/fixture/`는 일부러 위반을 담은 픽스처다. `paths`가 잡아도 고치지 않는다.
- 가정: KMP 라이브러리는 `plugins/<이름>/kmp/` 아래 독립 Gradle 프로젝트로 둔다(지금 `network-interceptor`가 그렇다). `kmp-library.md`의 `paths`가 이 관례에 기대므로 규칙 문서에 이 관례를 적는다.

## 접근안

- **A (선택)**: 이슈가 정한 세 파일 + 루트 금지 사항 절 + 라우팅 표 한 줄. `paths`는 빌드 검사의 범위와 맞춘다. 규칙이 검사와 같은 범위에 붙으므로 Claude가 아는 것과 빌드가 막는 것이 어긋나지 않는다(안정성). 플러그인이나 KMP 모듈이 늘어도 `plugins/**` 패턴이 그대로 잡아 파일을 고치지 않아도 된다(확장성).
- B: 이슈 본문 패턴 그대로(`plugins/**/src/*Main/**/*.kt`, `plugins/**/*.kt`). `:necto`의 `src/main`과 `.kts` 빌드 스크립트를 놓쳐, 빌드는 막는데 규칙은 안 붙는 파일이 생긴다.
- C: 규칙을 `plugins/network-interceptor/CLAUDE.md`에 넣는다. 다음 KMP 플러그인에서 규칙을 다시 적어야 하고, 플러그인 폴더의 모든 파일(JS 계약, manifest)을 다룰 때도 붙는다.

이슈 본문과 코디네이터 지시(`main` 소스셋을 잡는 패턴)로 A가 정해져 있다.

## 설계

### `.claude/rules/no-local-functions.md`

- `paths`: `plugins/**/*.kt`, `plugins/**/*.kts`. `.kts`는 이슈 본문에 없지만 `LocalFunctionRulesTest`가 `.kts`도 막으므로 더한다(내 판단).
- 내용: 함수 본문·`init`·접근자·람다 안에 이름 있는 `fun`을 선언하지 않는다. 파일 레벨 `private fun`이나 클래스의 `private` 멤버 함수로 빼고 캡처하던 값은 파라미터로 넘긴다. 특정 타입을 리시버로 쓰면 그 타입의 `private` 확장 함수로 둔다. 람다 값(`val f = { }`)과 클래스 본문의 멤버(로컬 클래스·object 식의 멤버 포함)는 대상이 아니다. 이유: 긴 본문 속에 숨어 읽기 어렵고, 무엇을 캡처하는지가 시그니처에 드러나지 않는다. network-interceptor KMP 프로젝트에서는 빌드에서 `LocalFunctionRulesTest`가 막는다(경로 링크). 익명 함수와 `.kts` top-level 함수도 예외다.

### `.claude/rules/one-type-per-file.md`

- `paths`: `plugins/**/src/main/**/*.kt`, `plugins/**/src/*Main/**/*.kt`. 배포 소스셋 판정(`isProductionSourceSet`)과 같은 범위.
- 내용: 파일 하나에 `private`이 아닌 top-level `class`·`interface`·`object`는 하나. 파일 이름은 그 선언 이름과 맞춘다. 예외: 중첩 선언(sealed 하위 타입, companion object), 그 파일 안에서만 쓰는 `private` 헬퍼. 타입을 다른 파일로 옮길 때 `public`·`@PublishedApi` top-level 함수와 프로퍼티는 원래 파일에 둔다. 옮기면 JVM facade 클래스(`XxxKt`)가 바뀌어 배포된 바이너리 호환이 깨진다. 옮기는 타입만 쓰는 `private` 헬퍼는 함께 옮긴다. 공개 top-level 함수·프로퍼티가 남은 파일은 이름을 바꾸지 않는다(파일 이름이 남은 타입 이름과 달라도 된다).
- 기존 위반은 따로 나누는 작업에서 고친다는 줄을 둔다. 이슈 번호는 적지 않는다(머지 뒤 낡지 않게). 기존 파일을 고칠 때 그 파일의 분할을 이 PR 범위로 끌어오지 않는다.

TEAMYG의 매퍼·DTO 분리 줄은 앱 데이터 계층 전제라 들여오지 않는다.

### `.claude/rules/kmp-library.md`

- `paths`: `plugins/**/kmp/**`.
- 내용:
  - `commonMain`에 플랫폼 전용 API와 라이브러리(예: `java.*`, `android.*`, `platform.*`)를 쓰지 않는다. 플랫폼 차이는 `expect`/`actual`로 둔다.
  - 공개 API(시그니처, 이름, 가시성)를 바꾸면 하위 호환을 확인하고 PR 본문에 적는다. 라이브러리 모듈에는 `explicitApi()`를 켜고 공개 선언은 가시성을 적는다.
  - network-interceptor KMP 프로젝트에서는 모듈 경계와 internal 패키지 비공개를 `ModuleImportRulesTest`·`InternalVisibilityRulesTest`가 막는다. 새 KMP 프로젝트는 같은 Konsist 검사(`:konsist`)를 갖춘다. 경계가 무엇인지는 그 플러그인의 `CLAUDE.md` 모듈 표를 본다(반복하지 않는다).
  - 끝내기 전에 그 KMP 프로젝트 폴더에서 `./gradlew check`를 돌린다. 포맷 오류는 `./gradlew ktlintFormat`. 포맷 기준은 저장소 루트 `.editorconfig`.
  - KMP 라이브러리는 `plugins/<이름>/kmp/` 아래 독립 Gradle 프로젝트로 둔다.
  - `konsist/src/fixture/`는 일부러 위반을 담은 픽스처라 고치지 않는다.

### 루트 `CLAUDE.md`

- "설계 판단 기준"과 "커밋" 사이에 "## 금지 사항" 절을 더한다(검사 우회 금지 두 줄 + "규칙이 막으면 구조를 고친다").
- 라우팅 표에 한 줄: Kotlin·KMP 코드 규칙 → [`.claude/rules/`](.claude/rules/), `paths`에 맞는 파일을 다룰 때 자동으로 붙는다.
- Review team 블록, 다른 절은 바꾸지 않는다.

## 검증

정적 검사:

1. `.claude/rules/*.md` 세 파일 모두 첫 줄이 `---`이고 `paths:` 목록이 있다. 그 밖의 파일이 `.claude/rules/`에 없다.
2. 각 `paths` 패턴을 `git ls-files`에 같은 glob으로 적용해 범위를 본다.
   - `one-type-per-file`: `necto/src/main`과 `core/src/commonMain`·`androidMain`·`iosMain`을 잡고, `src/test`·`commonTest`·`androidUnitTest`·`iosTest`·`konsist/src/test`는 잡지 않는다. 잡히는 집합이 `isProductionSourceSet`이 참인 `.kt` 집합과 같다.
   - `no-local-functions`: `plugins/` 아래 `.kt` 전부(테스트 포함)와 `.kts` 6개(`kmp/*/build.gradle.kts`, `settings.gradle.kts`)를 잡는다.
   - `kmp-library`: `plugins/network-interceptor/kmp/` 안의 파일만 잡고 `contract.md`·`panel/`·`contract/`는 잡지 않는다.
3. 루트 `CLAUDE.md`에 `@` import가 없다. Review team 블록이 `origin/develop`과 같다. `##` 헤딩 순서에서 "금지 사항"이 "설계 판단 기준"과 "커밋" 사이에 있고, 우회 금지 문구(`@Suppress`, baseline, ktlint 비활성화, Konsist)가 grep으로 나온다.
4. `one-type-per-file.md`에 facade(`XxxKt`) 줄이 grep으로 나온다.
5. 규칙 문서와 루트의 상대 링크가 실제 파일을 가리킨다. 테스트 이름이 `konsist/src/test`에 실제로 있다.
6. 들여오지 않는 규칙 파일 이름이 저장소에 없다.
7. 수동 대조: `no-local-functions.md`의 대상·예외를 `LocalFunctionRulesTest`의 판정 조건(KDoc과 코드)과 한 줄씩 비교한다. `one-type-per-file.md`의 범위를 `isProductionSourceSet`과 비교한다. 결과를 PR 본문에 적는다.

명령 실행:

8. `plugins/network-interceptor/kmp`: `./gradlew check` 통과(Kotlin을 고치지 않으므로 회귀 확인용).

로딩 관찰(`InstructionsLoaded` 훅의 `load_reason`, #24 How to Test 4번 방식). 모델이 프롬프트와 달리 파일을 읽을 수 있으므로 9번은 `session_start` 줄만 본다.

9. 파일을 읽지 않는 프롬프트: `session_start` 줄에 세 rule이 없다.
10. `necto/src/main/.../*.kt`를 Read: 세 rule 모두 `path_glob_match`로 붙는다.
11. `core/src/commonTest/.../*.kt`를 Read: `no-local-functions`·`kmp-library`는 붙고 `one-type-per-file`은 붙지 않는다.
12. `kmp/core/build.gradle.kts`를 Read: `no-local-functions`·`kmp-library`가 붙는다.
13. `plugins/network-interceptor/contract.md`를 Read: 세 rule 모두 붙지 않는다.

## 빌더에게 남기는 것

- 문장 다듬기. 규칙 의미와 `paths`는 바꾸지 않는다.
