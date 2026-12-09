# detekt 도입 설계 (#20)

상위 이슈: #17. 선행: #18(ktlint, `a2304d5`), #21(Konsist, `a506cb6`).

**사용자 결정(이하 "결정 A")**: detekt 기본값을 유지하고, 기존 지적은 baseline·`@Suppress`·규칙 옵션 조정 없이 전부 코드로 고친다. `detekt.yml`에는 `.editorconfig`와 맞추는 값 같은 저장소 규칙만 둔다. 이 PR에서 큰 파일을 여러 `internal` 타입·파일로 나눠도 된다(코디네이터 경유 사용자 답, 2026-12-09).

## 의도

복잡도, 잠재 버그, 네이밍처럼 포맷 밖의 문제를 리뷰가 아니라 빌드가 막게 한다. `plugins/network-interceptor/kmp`의 `./gradlew check`에 detekt를 붙이고, 기존 코드의 지적은 코드를 고쳐 없앤다.

## 목표

- 저장소 루트 `config/detekt/detekt.yml`. `buildUponDefaultConfig = true`로 detekt 기본값 위에 저장소 규칙과 맞추는 값만 적는다. 지금은 `style.MaxLineLength.maxLineLength: 140`(`.editorconfig`의 `max_line_length`) 하나다.
- kmp의 모든 모듈(`core`, `ktor`, `necto`, `konsist`, 이후 추가 모듈)이 detekt 검사를 받고, 각 모듈 `check`가 detekt를 돈다.
- 분석 대상은 각 모듈의 Kotlin 소스셋 전부다: `commonMain`, `commonTest`, `androidMain`, `androidUnitTest`, `iosMain`, `iosTest`(KMP), `main`, `test`(Android·JVM).
- 기존 코드의 지적 258건(지연 소스셋 수집으로 다시 잰 스파이크 값. 첫 스파이크의 241건은 소스셋을 즉시 읽어 `androidMain`·`iosMain`·`necto`를 빠뜨린 값이다)을 코드 수정으로 0건으로 만든다. 아래 표의 건수는 첫 스파이크 기준이며, 추가 17건은 같은 규칙들(SwallowedException 7, LongParameterList 2, UseCheckOrError 2, MagicNumber 2, NestedBlockDepth 1, ReturnCount 1, TooGenericExceptionCaught 1, MatchingDeclarationName 1)이다.
- 공개 API(이름, 시그니처, JVM 바이너리)가 바뀌지 않는다.

## 비목표

- type resolution이 필요한 규칙(`detektMain`, `detektMetadataMain` 등 classpath 기반 태스크). 기본 `detekt` 태스크만 `check`에 붙는다. 붙이면 KMP 타깃별 태스크와 iOS 컴파일 의존이 생겨 별도 판단이 필요하다. 후속 이슈 후보로 보고에 적는다.
- `detekt-formatting`(ktlint 래퍼). 포맷은 #18의 ktlint가 맡는다.
- 루트 `build.gradle.kts`·`settings.gradle.kts` 같은 Gradle 스크립트 분석. ktlint가 포맷을 본다.
- 이 PR에서 바꾸지 않는 파일을 #23 방식으로 나누는 것. #23 범위다.

## 반목표 (통과해도 실패인 것)

- baseline 파일, `@Suppress`, 규칙 비활성화(`active: false`), 임계값·무시 목록 조정으로 통과시키는 것(결정 A).
- 규칙 자체 옵션의 이름 규약을 쓰는 우회도 하지 않는다. 예: `SwallowedException`·`TooGenericExceptionCaught`의 `allowedExceptionNameRegex`(`_|(ignore|expected).*`)에 맞춰 예외 변수 이름만 `ignored`로 바꾸는 것.
- 동작 변경. 지적을 고치다 동작이 달라지면 실패다. 기존 테스트가 그대로 통과해야 한다.
- 공개 선언의 이름·시그니처·JVM facade 클래스 이름 변경.
- 일부러 넣은 위반이 커밋에 남는 것.
- `konsist/src/fixture/`(일부러 위반을 담은 비소스셋 파일)가 detekt 입력에 들어가는 것.

## 제약

- Gradle 8.14.3, Kotlin 2.0.21, AGP 8.7.3, ktlint Gradle 14.2.0(`ktlint_official`, 140자).
- 루트가 `alias(... ) apply false`로 KGP를 classpath에 올린다. 하위 모듈에서 버전 있는 alias로 다시 적용하면 `already on the classpath with an unknown version`이 난다. detekt도 ktlint처럼 루트에서 `apply false`로 classpath에 올리고 `subprojects {}`에서 id로 적용한다.
- Konsist 규칙: 함수 안의 local function 금지, `internal` 패키지 선언은 public 금지, 모듈 간 import 경계(`core`는 `ktor`·`necto`를 모른다). 리팩터에서 지킨다.
- 동시 진행 워커: #22(`.claude/rules`), #26(BCV). 같은 파일(`kmp/build.gradle.kts`, `gradle/libs.versions.toml`, `.github/workflows/kmp.yml`, CLAUDE.md)을 고칠 수 있다. 나중에 머지되는 쪽이 rebase로 푼다.

## 접근 (검토한 것과 고른 것)

기준은 확장성과 안정성이다.

### 1. detekt 버전

| 후보 | Kotlin | KMP 소스셋 | 판단 |
|---|---|---|---|
| **`io.gitlab.arturbosch.detekt` 1.23.8 (고름)** | 2.0.21로 빌드됨(`detekt-core` POM의 `kotlin-stdlib`). 저장소 Kotlin과 같다 | 기본 `detekt` 태스크의 `source`가 `src/main/kotlin` 등 JVM 경로라 `commonMain`을 못 본다. `source`를 Kotlin 소스셋으로 지정하면 된다(아래 2) | 안정판, 컴파일러 버전 일치(안정성). 설정 키가 고정됨 |
| `dev.detekt` 2.0.0-alpha.4~7 | alpha.4가 2.4.0, alpha.7이 2.4.x로 빌드됨 | 소스셋 지원이 개선됐지만 알파 | 저장소 Kotlin보다 두 단계 위 컴파일러를 싣는다. 알파라 설정 키·태스크가 바뀔 수 있어, 올릴 때마다 `detekt.yml` 뜻이 바뀔 수 있다(확장성·안정성 모두 불리) |

Pushlog(https://github.com/citytexi/Pushlog, 같은 작성자의 Android 앱 저장소로 #17이 정적 분석 설정을 들여오는 출처)는 `2.0.0-alpha.4`를 쓰지만, Pushlog의 Kotlin이 더 높다. 이 저장소는 Kotlin 2.0.21이므로 1.23.8이 맞다. Kotlin을 올릴 때 2.0 정식판으로 옮기는 것을 같이 검토한다(PR 본문에 적는다).

### 2. 분석 대상 소스

- **고름: 각 모듈의 Kotlin 확장(`KotlinProjectExtension`)의 모든 소스셋 `kotlin.sourceDirectories`를 지연(provider)으로 `detekt.source`에 넣는다.** 컴파일러가 보는 소스와 detekt가 보는 소스가 같다. 소스셋·타깃이 늘면 자동으로 따라간다(확장성). `konsist/src/fixture`는 소스셋이 아니라 예외 규칙 없이 빠진다. 지연이어야 `plugins {}` 뒤에 선언되는 타깃의 소스셋(`androidMain`, `iosMain` 등)까지 잡힌다.
- 버림: `source.setFrom("src")` + `exclude("**/fixture/**")`. 소스셋이 아닌 폴더를 이름으로 골라내야 하고, 새 비소스셋 폴더가 생길 때마다 제외 목록을 고쳐야 한다.
- 버림: detekt 기본 `source`. KMP의 `commonMain`·`iosMain`을 보지 않는다.

### 3. 적용 위치

- **고름: 루트 `build.gradle.kts`의 `subprojects {}`에서 `apply(plugin = detekt id)`와 확장 설정.** ktlint와 같은 자리. 새 모듈이 빠지지 않는다(확장성). 모듈 build 파일을 건드리지 않는다.
- detekt 플러그인은 `base`/`java`의 `check`에 `detekt` 태스크를 스스로 건다. 모든 하위 모듈이 `check`를 가지므로(KMP·Android·JVM) 루트 `./gradlew check`가 모든 모듈의 detekt를 돈다.

### 4. 버전 카탈로그 키

- `[versions] detekt-gradle = "1.23.8"`, `[plugins] detekt = { id = "io.gitlab.arturbosch.detekt", version.ref = "detekt-gradle" }`. ktlint와 같은 규약: 엔진(`detekt-cli`) 버전을 따로 고정할 때를 위해 `detekt` 버전 키를 비워 둔다. 엔진 버전은 지금 플러그인 기본값(같은 1.23.8)을 쓴다.

### 5. 기존 지적 수정 방식

코드로 고친다(결정 A). 규칙별 방식:

| 규칙 | 건수 | 방식 |
|---|---|---|
| MagicNumber | 154 | 이름 있는 `const val`로 뽑는다. 값이 같아도 뜻이 다르면 따로 둔다(예: HTTP 상태 하한 100과 퍼센트 100). object·class 안에서는 `private const val`(companion 또는 object 본문), 파일 단위 함수 옆에서는 파일 `private const val` |
| ReturnCount (최대 2) | 20 | `when` 식 한 개로 합치거나, 검사 단계를 이름 있는 private 함수로 나눈다. local function은 Konsist가 막으므로 쓰지 않는다 |
| CyclomaticComplexMethod (15) | 9 | 단계별 private 함수로 나눈다 |
| TooManyFunctions (11/타입) | 6 | 응집된 묶음을 새 `internal` 타입(파일당 하나)으로 옮긴다. 예: `Validator` → URL/호스트 검사, IDN·punycode, 본문 검사 등. `Engine` → 단계 실행, 응답 생성 등 협력 객체. 이름은 계획에서 정한다 |
| LongParameterList (함수 6, 생성자 7) | 7 | 함께 다니는 값을 `internal` 값 클래스로 묶는다. `InterceptedCall`의 생성자는 `internal`이라 공개 API가 아니다. 공개 프로퍼티(이름·타입·getter)는 그대로 두고 생성자 인자만 묶는다 |
| SwallowedException / TooGenericExceptionCaught | 9 / 7 | 실제로 던져지는 구체 예외만 잡는다(예: `SerializationException`, `IllegalArgumentException`). 잡은 예외를 버리지 않고 원인으로 넘기거나 로그에 쓴다. 사용자 코드(콜백·저장소) 경계에서 `Exception`을 잡아야 하는 곳은 동작을 유지할 방법을 계획에서 정하고, `CancellationException` 재던짐을 유지한다 |
| ThrowsCount (2) | 6 | 실패 생성을 한 곳(private 함수)으로 모으거나 `require`/`check`로 바꾼다. 던지는 예외 타입과 메시지는 그대로 |
| MaxLineLength (140) | 5 | 긴 문자열을 `+`로 나눈다. 결과 문자열은 같다 |
| UseCheckOrError / UseRequire | 4 / 1 | `error()`/`check()`/`require()`로 바꾼다. 같은 예외 타입·메시지 |
| ComplexCondition (4) | 4 | 조건을 이름 있는 `val`·private 함수로 나눈다 |
| NestedBlockDepth (4) | 3 | 안쪽 블록을 private 함수로 뺀다 |
| EmptyFunctionBlock | 3 | 테스트의 빈 구현에 왜 비었는지 주석을 단다(규칙이 허용하는 형태) 또는 `Unit` 반환 식으로 바꾼다 |
| LoopWithTooManyJumpStatements | 2 | 반복 조건을 `while` 조건·`takeWhile` 등으로 옮겨 jump를 하나로 줄인다 |
| MatchingDeclarationName | 1 | `NetworkInterceptorKtor.kt`의 `NetworkInterceptorKtorConfig` 클래스를 `NetworkInterceptorKtorConfig.kt`로 옮긴다. top-level `val NetworkInterceptorKtor`는 그 파일에 남겨 JVM facade `NetworkInterceptorKtorKt`를 유지한다 |

새 타입은 원래 타입과 같은 모듈·같은 소스셋·같은 패키지에 둔다(`internal` 패키지의 것은 `internal` 패키지에). 모듈 경계를 넘는 이동은 없다. 공개 패키지에 새 타입이 생기면 `internal`이고, 공개 API 덤프에 나타나지 않아야 한다.

예외 처리 수정의 우선순위: 동작 보존이 규칙 통과보다 먼저다. 잡는 예외 범위·전파 여부·`CancellationException` 재던짐·실패 사유가 그대로여야 한다. 위 반목표를 지키면서 동작을 보존하는 방법이 없는 지점이 나오면 구현을 멈추고 코디네이터(사용자)에게 결정을 받는다. 새로 쓰는 로그 메시지에는 가로챈 요청·응답의 내용(헤더 값, 본문)을 넣지 않는다. 기존 로그 메시지와 같은 수준(규칙 id, 예외 메시지)만 쓴다.

새로 만드는 파일은 #23의 원칙(파일당 top-level 타입 하나)을 미리 따른다. top-level 함수·프로퍼티는 facade 클래스를 바꾸지 않도록 다른 파일로 옮기지 않는다(`internal`·`private`도 같은 원칙으로 같은 파일에 둔다, 단 새 타입으로 옮겨지는 멤버는 예외).

## 설계

- `config/detekt/detekt.yml`:
  ```yaml
  # detekt 1.23.8 기본 설정 위에 덮어쓴다(buildUponDefaultConfig = true). 저장소 규칙과 맞추는 값만 둔다.
  style:
    MaxLineLength:
      # 저장소 루트 .editorconfig의 max_line_length와 같아야 한다.
      maxLineLength: 140
  ```
- `libs.versions.toml`: 위 4.
- 루트 `build.gradle.kts`: `plugins {}`에 `alias(libs.plugins.detekt) apply false`. 블록 밖에서 플러그인 id를 읽고(ktlint와 같은 이유), `subprojects {}`에서
  - `apply(plugin = detektPluginId)`
  - `DetektExtension`: `buildUponDefaultConfig = true`, `config.setFrom(<repo>/config/detekt/detekt.yml)`, `source.setFrom(provider { Kotlin 소스셋 디렉터리 })`(Kotlin 플러그인이 붙은 모듈에서).
  - `parallel` 등 기타 옵션은 기본값.
- `.github/workflows/kmp.yml`: `pull_request`·`push`의 `paths`에 `config/detekt/**`를 더한다. 다른 단계는 그대로.
- 코드 수정: 위 5. 모듈별로 커밋을 나눈다(빌드 설정, core, ktor, konsist·테스트). 각 커밋 뒤 해당 모듈 테스트가 통과한다.

## 검증 (완료 조건)

- 예외 범위 특성 테스트: catch 범위나 형태를 바꾸는 지점마다(스파이크 기준 `Engine.kt` reporter 호출, `RuleOperations.kt`, `RuleStore.kt` 4곳, `StorageFormat.kt`, `Validator.kt` 2곳, `ktor` `NetworkInterceptorKtor.kt` 2곳) 수정 전에 범위 밖 예외(예: 사용자 콜백이 던지는 `RuntimeException`)와 `CancellationException`의 처리를 고정하는 테스트를 먼저 넣고 수정 전 코드에서 통과시킨다. 이미 그 경로를 고정하는 기존 테스트가 있으면 계획에 그 테스트 이름을 적고 새로 넣지 않는다. 수정 뒤에도 같은 테스트가 통과한다.
- `./gradlew check`(kmp)가 detekt를 포함해 통과한다. `./gradlew ktlintFormat` 후 차이가 없다.
- CI 두 번째 단계 `./gradlew :ktor:testDebugUnitTest -PktorTestVersion=3.6.2`도 통과한다.
- `./gradlew check --dry-run`에 `:core:detekt`, `:ktor:detekt`, `:necto:detekt`, `:konsist:detekt`가 있다.
- 일부러 위반(예: `fun f(): Int = 12345` 같은 MagicNumber, 또는 150자 줄)을 넣으면 detekt가 실패하고 그 파일을 가리킨다. 넣는 위치: `core`의 `commonMain`·`commonTest`(테스트 경로에서도 잡히는 규칙 사용, 예: MaxLineLength)·`androidMain`·`androidUnitTest`·`iosMain`·`iosTest`, `ktor`의 `commonMain`·`commonTest`·`androidMain`·`androidUnitTest`·`iosMain`, `necto`의 `main`·`test`, `konsist`의 `test`. 같은 상태에서 `./gradlew check`도 실패한다(하나로 확인). 모두 되돌리고 다시 통과한다.
- `konsist/src/fixture/`의 파일이 detekt 입력에 없다: fixture 파일에 임시로 150자 줄을 넣고 `./gradlew :konsist:detekt`가 통과하는 것을 본 뒤 되돌린다(같은 상태에서 `konsist/src/test`에 넣은 150자 줄은 실패해야 한다).
- 공개 API 불변: 수정 전후 `core`·`ktor`·`necto`의 공개 API를 같은 방법으로 덤프해 비교한다(커밋하지 않는 임시 binary-compatibility-validator 적용 또는 릴리스 클래스 `javap`). 차이가 없어야 한다.
- baseline 파일이 없고, `@Suppress`·`active: false`·임계값 변경이 diff에 없다.
- 나눈 파일 목록을 완료 보고에 적어 #23이 이어받게 한다.

## 빌더에게 남긴 것

- 새 internal 타입의 이름과 경계(응집 단위)는 계획에서 파일별로 정한다.
- 사용자 콜백 경계에서 넓게 잡아야 하는 예외를 규칙에 맞게 고치는 구체적 방법(동작 보존이 우선).
