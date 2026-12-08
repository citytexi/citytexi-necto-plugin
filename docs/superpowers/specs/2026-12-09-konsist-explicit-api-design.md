# network-interceptor Konsist 구조 규칙과 explicitApi 설계

이슈: #21 (상위 #17). 대상: `plugins/network-interceptor/kmp` (독립 Gradle 프로젝트, 모듈 `core`·`ktor`·`necto`).

## 의도

이 저장소는 Maven Central로 배포하는 KMP 라이브러리다. 모듈 경계(`core`는 어댑터를 모른다)와 공개 API 범위를 사람이 리뷰에서 잡지 않고 빌드가 지키게 한다. 배포된 공개 API가 실수로 늘거나 바뀌면 소비자 업데이트가 깨진다.

판단 기준은 확장성과 안정성이다. 구현 난도와 작업량은 기준이 아니다.

모듈 구조, 소스셋 스코프, 공개 API 확인 방법은 아래 "접근"의 채택안으로 사용자가 확정했다(2026-12-09).

- 안정성: 규칙이 조용히 비거나(스코프가 비어 통과) 약화되지 않는다. 라이브러리 산출물(AAR, klib, POM 의존성)은 바뀌지 않는다.
- 확장성: 규칙·모듈·소스셋을 더할 때 기존 규칙의 뜻을 바꾸지 않고 파일이나 목록 항목만 더한다.

## 현재 상태 (조사 결과)

- `core`·`ktor`·`necto`의 `build.gradle.kts`에는 #14부터 `kotlin { explicitApi() }`가 이미 켜져 있고 컴파일이 통과한다. 그래서 explicitApi를 켜는 코드 변경과 가시성 명시 추가는 필요 없다. 이 PR은 켜져 있음을 확인만 한다.
- `core`에서 `...networkinterceptor.ktor`·`...networkinterceptor.necto`를 import하는 곳은 없다.
- `...networkinterceptor.internal` 패키지(코어 `commonMain`·`androidMain`·`iosMain`)의 top-level 선언은 모두 `internal` 또는 `private`이다.
- 로컬 함수는 배포 코드에서 `core/src/commonMain/.../internal/RuleOperations.kt`의 `fun unsupported()` 한 곳이 확인됐다. 테스트 코드의 위반 여부는 Konsist 규칙을 처음 돌릴 때 확정한다.
- 정적 분석 도구는 아직 없다. #18(ktlint)과 #19(Claude 지침)가 동시에 진행 중이다.

## 목표

- 테스트 전용 JVM 모듈 `:konsist`를 더하고 `./gradlew check`에서 돈다.
- Konsist 규칙 세 개:
  1. `core`는 `ktor`·`necto` 모듈 패키지를 import하지 않는다.
  2. `internal` 패키지의 선언은 공개(`public`)가 아니다.
  3. 함수 안에 이름 있는 `fun`을 선언하지 않는다(로컬 함수). 람다 값과 익명 함수(`fun(x) {}`)는 대상이 아니다.
     이 규칙은 경계·공개 API와는 다른 이유로 둔다. #21이 요구하고, #22의 Claude 규칙 `no-local-functions`와 같은 규칙이다(지침은 미리 알리고 Konsist는 빌드에서 막는다). 로컬 함수는 따로 테스트·재사용할 수 없고, 바깥 스코프에서 무엇을 읽는지 숨겨서 함수가 커진다. 매개변수를 받는 private 함수로 빼면 입력이 드러난다.
- `core`·`ktor`·`necto`에 `explicitApi()`가 켜져 있음을 확인한다. 이미 켜져 있으므로 빌드 스크립트는 바꾸지 않는다.
- 규칙마다 일부러 위반을 넣어 실패하는 것을 확인한다(위반은 커밋하지 않는다).
- 기존 위반을 고친다. 규칙을 약화하거나 `@Suppress`·제외 목록으로 통과시키지 않는다.
- 공개 API 집합이 변경 전과 같음을 확인하고 방법과 결과를 PR에 적는다.

## 하지 않는 것

- Pushlog의 앱 전용 Konsist 규칙(MVI, 디자인 토큰, Preview, 계층, 이름 규칙)은 들여오지 않는다.
- binary-compatibility-validator(apiDump 커밋, `apiCheck`를 `check`에 연결)를 이 PR에서 도입하지 않는다. 지속 가드로 가장 좋지만 루트 `build.gradle.kts`를 고쳐야 해서 #18과 같은 파일을 동시에 건드리고, #21 완료 조건은 일회성 확인을 요구한다. create-issue 스킬로 #17 하위 후속 이슈를 만든다(본문에 #18 머지 뒤 착수라고 적는다).
- ktlint·detekt 설정, `.editorconfig`, Claude 지침 파일(#18·#19·#20·#22 범위)은 건드리지 않는다.

## 실패로 보는 것 (안티 목표)

- 스코프가 비거나 일부 소스셋이 빠져서 규칙이 아무것도 검사하지 않고 통과하는 것.
- 소스가 바뀌었는데 Gradle이 `:konsist:test`를 up-to-date·캐시 적중으로 건너뛰는 것.
- `:konsist` 모듈이나 Konsist가 배포 모듈의 의존성·산출물에 섞이는 것.
- 위반 고치기가 공개 API를 바꾸는 것.

## 접근 (검토한 안)

### Konsist 모듈 구조

- **A (채택): 테스트 전용 JVM 모듈 `:konsist` 하나.** `kotlin("jvm")` 플러그인, `testImplementation`에 Konsist와 `kotlin("test")`. 규칙은 규칙 종류별 테스트 파일, 스코프 판정은 `ProjectScope.kt` 한 곳. 규칙을 더할 때 파일만 더하면 되고(확장성), 배포 모듈의 의존성·산출물에 아무것도 들어가지 않는다(안정성).
- B: 각 배포 모듈 test 소스셋에 규칙을 둔다. 규칙이 세 곳에 흩어지고, KMP 모듈에서는 Konsist(JVM 전용)를 `androidUnitTest`에만 둘 수 있어 어색하다. 배포 모듈의 테스트 의존성이 늘어난다. 버린다.

### KMP 소스셋 스코프

- **채택: 규칙별 스코프.**
  - 배포 코드 = 소스셋 이름이 `main`이거나 `Main`으로 끝나는 것(`commonMain`, `androidMain`, `iosMain`, Android 모듈 `main`). 규칙 1·2는 배포 코드만 본다. 테스트는 `internal` 패키지를 만들지 않고, `core` 테스트는 Gradle 의존성상 `ktor`·`necto`를 import할 수 없다.
  - 규칙 3은 Pushlog처럼 `build/`·숨김 디렉터리를 뺀 모든 `.kt`·`.kts`(테스트, 빌드 스크립트, `:konsist` 자신 포함)를 본다. 로컬 함수 금지는 코드 위치와 상관없는 작성 규칙이다.
  - 소스셋 이름 판정은 경로의 `src/<소스셋>/` 세그먼트로 한다. 새 KMP 타깃(`jvmMain`, `macosMain` 등)이 생겨도 규칙을 고치지 않고 들어온다.
- **스코프 가드 테스트**: 다음 소스셋 각각에서 배포 파일이 하나 이상 잡히는지 단정한다: `core`의 `commonMain`·`androidMain`·`iosMain`, `ktor`의 `commonMain`·`androidMain`·`iosMain`, `necto`의 `main`. 규칙 3 스코프에는 각 모듈 테스트 소스셋(`core`·`ktor`의 `commonTest`·`androidUnitTest`, `core`의 `iosTest`, `necto`의 `test`) 파일과 `.kts` 파일(`settings.gradle.kts`, 각 모듈 `build.gradle.kts`)이 들어 있는지도 단정한다. Konsist가 루트를 잘못 잡거나 경로 형식이 바뀌어 스코프가 비면 여기서 실패한다. 각 규칙 테스트도 자기 스코프가 비면 실패한다.
- 대안(모든 규칙을 테스트까지): 규칙 1·2에서는 실익이 없고, 테스트 픽스처가 규칙 2와 다투게 될 수 있어 버린다.

### 공개 API 불변 확인

- **채택: 일회성 비교.** 커밋하지 않는 Gradle init script로 binary-compatibility-validator(klib 덤프 포함)를 `core`·`ktor`·`necto`에 붙여, `origin/develop` 체크아웃과 이 브랜치에서 각각 `apiDump`를 만들고 diff한다. JVM(Android 릴리스) 공개 시그니처와 iOS klib ABI를 모두 본다. init script가 KMP+Android 조합에서 동작하지 않으면 대체로 릴리스 AAR `classes.jar`의 `javap -public` 출력과 Kotlin/Native `klib dump-abi` 출력을 비교한다. 결과(같음/다름과 다른 선언)와 재현 명령을 PR 본문에 적는다.
- 대안(이 PR에 BCV 상시 도입): 위 "하지 않는 것" 참고. 후속 이슈로 남긴다.

## 설계

### 파일

```
plugins/network-interceptor/kmp/
  settings.gradle.kts                 include에 ":konsist" 추가
  gradle/libs.versions.toml           konsist 버전·라이브러리, kotlin-jvm 플러그인 추가
  konsist/build.gradle.kts            JVM 테스트 전용 모듈
  konsist/src/test/kotlin/io/github/citytexi/necto/networkinterceptor/konsist/
    ProjectScope.kt                   스코프 판정(배포 코드, 모듈, 패키지)
    ScopeRulesTest.kt                 스코프 가드
    ModuleImportRulesTest.kt          규칙 1
    InternalVisibilityRulesTest.kt    규칙 2
    LocalFunctionRulesTest.kt         규칙 3
```

루트 `build.gradle.kts`는 고치지 않는다. `kotlin-jvm` 플러그인은 `:konsist`에서 버전 카탈로그 alias로 적용한다. 루트에 `apply false`로 이미 올라온 Kotlin 플러그인 버전과 같은 `kotlin` 버전을 쓰므로 클래스로더 충돌은 없다(구현에서 확인).

### `:konsist` 모듈

- 플러그인: `kotlin("jvm")`(카탈로그 alias `kotlin-jvm`, 버전 `kotlin`).
- 의존성: `testImplementation(libs.konsist)`, `testImplementation(kotlin("test"))`. Konsist 0.18.1(Pushlog와 같은 안정 버전).
- JVM 타깃 17(다른 모듈·CI JDK와 같게).
- 테스트 태스크 입력: 프로젝트의 `**/src/**/*.kt`와 `**/*.kts`를 `PathSensitivity.RELATIVE`로 선언한다. `build/`, `.gradle/`, `.kotlin/`은 뺀다. 모듈 `build` 디렉터리만 빼고 `build`라는 이름의 소스 패키지는 빼지 않도록 Pushlog처럼 깊이별 패턴(`build/**`, `*/build/**`, ...)을 쓴다. 이 입력 덕분에 다른 모듈 소스가 바뀌면 `:konsist:test`가 다시 돈다.
- `check`: JVM 모듈의 `check`는 `test`에 기본으로 의존하고, 루트에서 `./gradlew check`는 모든 프로젝트의 `check`를 돌린다. 따로 연결하지 않는다(구현에서 `./gradlew check --dry-run`으로 `:konsist:test` 포함 확인).
- `maven-publish`·vanniktech 플러그인을 적용하지 않는다. 배포 대상이 아니다.

### 스코프 판정 (`ProjectScope.kt`)

- `Konsist.scopeFromProject()`의 파일 중 `build/`·숨김 디렉터리 아래가 아닌 것.
- 모듈 = `projectPath`의 첫 세그먼트(`core`, `ktor`, `necto`, `konsist`).
- 소스셋 = `src` 바로 다음 세그먼트. 배포 코드 = 소스셋이 `main`이거나 `Main`으로 끝남.
- 패키지 판정 `isInPackage(name, pkg)`: `name == pkg || name.startsWith("$pkg.")`. `necto`가 `nectox` 같은 이름에 걸리지 않는다.
- 기준 패키지 상수 `io.github.citytexi.necto.networkinterceptor`.
- 경로·패키지 판정은 문자열을 받는 순수 함수로 두고 단위 테스트한다: `isInPackage`(`necto`가 `nectox`에 안 걸림, 와일드카드 import 이름), 소스셋 추출(`core/src/commonMain/...` → `commonMain`, `necto/src/main/...` → `main`, `src`가 없는 `.kts` → 없음), 배포 판정(`commonTest`·`androidUnitTest` 거짓), `build` 디렉터리 제외(`core/build/...` 제외, 패키지 `.../build/...` 포함).

### 규칙 1: 모듈 import 경계

- 표 형태의 금지 목록:
  - `core` → `io.github.citytexi.necto.networkinterceptor.ktor`, `io.github.citytexi.necto.networkinterceptor.necto`
  - `ktor` → `io.github.citytexi.necto.networkinterceptor.necto`
  - `necto` → `io.github.citytexi.necto.networkinterceptor.ktor`
  어댑터는 코어에만 붙고 서로 모른다(지금 Gradle 의존성도 각각 `:core`뿐이다). 그래야 한 어댑터만 쓰는 앱이 다른 어댑터를 끌고 오지 않는다. 모듈이 늘면 표에 항목만 더한다.
- 각 모듈 배포 파일의 import 중 금지 패키지 안에 있는 것(와일드카드 import 포함, `isInPackage`)을 위반으로 모은다. 메시지: `<경로>: <import>`.
- 표에 있는 모듈마다 대상 파일이 없으면 실패한다(스코프 오류).

### 규칙 2: internal 패키지 비공개

- 대상: 배포 파일 중 패키지가 기준 패키지 아래이고 세그먼트에 `internal`이 있는 것. 지금은 `core`의 `...networkinterceptor.internal`뿐이고, 나중에 `...ktor.internal`이 생겨도 규칙을 고치지 않고 적용된다.
- 검사: 파일의 top-level 선언(클래스, 인터페이스, 객체, 함수, 프로퍼티, 타입 별칭)은 `internal` 또는 `private`이어야 한다. 가시성 수정자가 없으면 위반이다(explicitApi가 컴파일에서 막지만 규칙은 그것에 기대지 않는다). `@PublishedApi`가 붙은 선언도 위반이다. `@PublishedApi internal`은 인라인 함수를 통해 소비자 바이너리에 박히는 사실상 공개 ABI라서다.
- 중첩 선언은 보지 않는다. 바깥 선언이 internal이면 실효 가시성이 internal이다.
- 대상 파일이 없으면 실패한다.
- 판정은 `KoFileDeclaration`을 받아 위반 목록을 돌려주는 함수로 두고, 픽스처 파일(임시 디렉터리에 쓴 `.kt`를 `Konsist.scopeFromFile`로 읽음)로 단위 테스트한다: `internal`·`private` 선언은 통과, 수정자 없는 선언·`public` 선언·`@PublishedApi internal` 선언은 위반, internal 클래스의 `public` 멤버는 통과.

### 규칙 3: 로컬 함수 금지

- Pushlog `LocalFunctionRulesTest.kt`를 옮긴다. Konsist `localFunctions`는 함수 본문에 바로 선언된 것만 보고 람다 안의 것을 놓치므로, 소스를 텍스트로도 훑는다: 주석·문자열(템플릿 포함)을 지운 뒤, 이름 있는 `fun`의 가장 안쪽 `{ }`가 클래스 본문이 아니면 로컬이다. Konsist가 top-level이나 멤버라고 보고한 함수는 위반에서 뺀다.
- 허용: 클래스·객체·companion·로컬 클래스·객체 식 멤버, 익명 함수, `fun interface`, `.kts`의 top-level 함수.
- 텍스트 스캐너 자체 테스트(픽스처 문자열로 기대 위반 목록 단정)를 같이 둔다.
- 메시지: `<경로>:<줄>: <이름>`과 고치는 법(매개변수를 받는 private top-level 또는 멤버 함수로 뺀다).

### 기존 위반 고치기

- `RuleOperations.kt`의 `unsupported()`는 `index`와 `name`을 받는 `private` top-level 함수로 뺀다. 동작은 같다(같은 오류 코드·메시지). internal 파일 안의 private이라 공개 API 영향은 없다. 회귀 보호로 `RuleOperationsTest`에 실패 메시지 전체(예: 두 번째 op가 잘못되면 `Unsupported or malformed operation at index 1: <op>`)를 단정하는 테스트를 먼저 더한다.
- 규칙 3을 처음 돌려 테스트 코드의 위반이 나오면 같은 방식으로 private 함수로 뺀다.

### 위반 실패 확인

규칙마다 위반 하나를 넣고 `./gradlew :konsist:test`가 그 규칙 테스트로 실패하는지 본다. 출력 요지를 PR에 적고, 되돌린 뒤 통과를 다시 확인한다. 위반은 커밋하지 않는다.

1. `core/src/commonMain/.../CoreHandlers.kt`에 `import io.github.citytexi.necto.networkinterceptor.ktor.*` 같은 import를 더한다. 컴파일이 실패해도 Konsist는 소스만 읽으므로 `:konsist:test`만 돌려 확인한다.
2. `core/src/commonMain/.../internal/Glob.kt`의 `internal object Glob`을 `public object Glob`으로 바꾼다.
3. 배포 함수 하나 안에 `fun local() = 1`을 넣고, 람다 안 로컬 함수 경우와 테스트 소스(`commonTest`) 안 로컬 함수 경우도 하나씩 넣는다.

### 브랜치·충돌

- 작업 브랜치 `feature/konsist-explicit-api`(git flow, `develop`에서 분기).
- #18과 충돌 가능 파일: `settings.gradle.kts`(include 줄), `gradle/libs.versions.toml`(버전·라이브러리·플러그인 줄 추가). 둘 다 줄 추가뿐이라 머지 충돌은 나도 해결이 기계적이다. #18이 ktlint를 루트나 `subprojects`에 적용하면 `:konsist`의 테스트 소스도 ktlint 대상이 되어, 먼저 머지되는 쪽에 따라 `:konsist` 코드 포맷 수정이 필요할 수 있다. 완료 보고와 PR에 적는다.

## 검증

- `./gradlew check` 통과(`:konsist:test` 포함, `--dry-run`으로 포함 확인).
- 규칙 3개 각각 위반 실패 확인.
- 캐시 무효화: `./gradlew :konsist:test --build-cache`를 한 번 돌린 뒤 `core/src/commonMain`의 파일 하나를 고치고 다시 돌려, `:konsist:test`가 `UP-TO-DATE`나 `FROM-CACHE`가 아니고 실제로 실행됨을 확인한다(고친 것은 되돌린다).
- explicitApi: `core`·`ktor`·`necto`의 `build.gradle.kts`에 `explicitApi()`가 있고(`grep`), `./gradlew check`의 컴파일이 통과함을 확인.
- `ProjectScope` 판정 함수와 규칙 2 판정, 규칙 3 스캐너의 픽스처 단위 테스트가 `:konsist:test`에 포함되어 통과.
- 공개 API 덤프 비교 결과 같음.

## 빌더에게 남긴 것

- Konsist 0.18.1과 Kotlin 2.0.21 조합에서 컴파일러 충돌이 나면 Konsist 버전만 조정한다(규칙 내용은 유지).
- 텍스트 스캐너의 세부 구현(Pushlog 코드 그대로 둘지 다듬을지).
- 테스트 이름과 실패 메시지 문구.
