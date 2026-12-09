# network-interceptor KMP 코드를 파일당 top-level 타입 하나로 분할 (#23)

상위 이슈: #17. 규칙 문서: `.claude/rules/one-type-per-file.md`(#22).

## 의도

`plugins/network-interceptor/kmp`의 배포 소스셋(`main`, `*Main`)에는 `private`이 아닌 top-level 타입을 여러 개 담은 파일이 남아 있다. #22에서 정한 `one-type-per-file` 규칙에 어긋난다. 이 작업은 그런 타입을 각자 이름과 같은 파일로 옮긴다. 그리고 새 위반이 다시 쌓이지 않게 Konsist 규칙으로 빌드에서 막는다.

이렇게 하면 파일 이름으로 타입을 찾을 수 있고, 리뷰 diff가 타입 단위로 나뉜다.

## 목표

- 배포 소스셋의 모든 파일에 `private`이 아닌 top-level `class`·`interface`·`object`가 하나 이하만 있다.
- top-level 함수와 프로퍼티는 원래 파일에 그대로 있다. 그래서 JVM facade 클래스(`XxxKt`) 이름이 바뀌지 않는다.
- 공개 API 덤프(`core/api/*`, `ktor/api/*`, `necto/api/*`) diff가 0이다. `apiDump`는 돌리지 않는다.
- Konsist 규칙이 개수 위반과 파일 이름 불일치를 막는다.
- `./gradlew check`가 통과한다. 여기에는 ktlint, detekt, Konsist, apiCheck, 테스트가 들어 있다.

## 하지 않는 것

- 동작, 가시성, 시그니처, 패키지를 바꾸지 않는다. 이 작업은 이동만 한다.
- #27(리뷰 지적 정리)과 PR #32의 "후속 후보"는 고치지 않는다. 예: `RuleFileWriter`↔`RuleStore` 상호 참조, `FIRST_NON_ASCII` 중복.
- 테스트 소스셋은 규칙 대상이 아니므로 나누지 않는다.
- 타입이 하나인 파일은 이미 이름이 모두 타입과 맞으므로 손대지 않는다.

## 이 작업을 실패로 보는 경우

- 덤프 diff가 생긴다. 이는 facade나 공개 선언이 바뀌었다는 뜻이다.
- 이동하면서 `private`을 `internal`로 넓힌다.
- 검사를 `@Suppress`, baseline, 규칙 비활성화로 우회한다.

## 현황 (develop `2956400` 기준)

이슈 본문의 목록은 #32(detekt) 이전 것이라 낡았다. 그래서 develop 기준으로 다시 셌다. 해당 파일은 13개이고, 그 안의 비공개가 아닌 타입은 47개다. 그중 10개는 원래 파일에 남고 37개를 옮긴다.

| 파일 (모듈/소스셋) | 남는 타입 | 옮길 타입 → 새 파일 이름 = 타입 이름 | 남는 top-level 함수·프로퍼티 |
|---|---|---|---|
| core `AdapterApi.kt` | 없음 | `Header`, `RequestHead`, `ResponseHead`, `BodyPresence`, `CapturedBody`, `RequestStep`, `ResponseStep`, `RequestDecision`, `ResponseDecision`, `BodyChoice`, `CallOutcome`, `AbortReason` | `Header {}`, `RequestHead {}`, `ResponseHead {}`, `CapturedBody {}` 빌더 함수와 파일 설명 주석 |
| core `Platform.kt` | 없음 | `ConnectionState`, `RuleStorage`, `CallReporter`, `InterceptedCall`, `InterceptorLogger`, `Clock`, `NetworkInterceptorConfig` (+ private `DEFAULT_STARTUP_WAIT_MILLISECONDS`, `DEFAULT_BREAKPOINT_TIMEOUT_MILLISECONDS`) | `internal expect fun currentEpochMilliseconds()`, `NetworkInterceptorConfig {}` |
| core `NetworkInterceptorCore.kt` | `NetworkInterceptorCore` | `InterceptorHandlers` | 없음 |
| core `internal/Engine.kt` | `Engine` | `Target`, `Side`, `CallState`, `StageResult`, `Stage` | 없음 |
| core `internal/StorageFormat.kt` | `StorageFormat` | `StoredRule`, `DecodedStorage` | 없음 |
| core `internal/RuleOperations.kt` | 없음 | `BodyState`, `Message`, `OperationResult` | `needsBodyContent`, `applyOperations`와 private 헬퍼(이 함수들만 씀) |
| core `internal/Validator.kt` | `Validator` | `PausedSnapshot` | 없음 |
| core `internal/RuleStore.kt` | `RuleStore` | `Reservation` | 없음 |
| core `internal/JsonPatch.kt` | `JsonPatch` | `PatchFailure` | 없음 |
| core `internal/BreakpointQueue.kt` | `BreakpointQueue` | `PauseResult` | 없음 |
| ktor `KtorBodies.kt` | `KtorBodies` | `BodyMeta` | 없음 |
| necto `OperationSink.kt` | `OperationSink` | `RegistrarSink` | `registerOperations`와 private 헬퍼(`DEVICE_PREFIX`, `answeringInvalidInput`, `string`, `objectAt`: 이 함수만 씀) |
| necto `NetworkInterceptorPlugin.kt` | `NetworkInterceptorPlugin` | `AndroidLogger` | `PANEL_RESOURCE_ROOT`, `nectoConnection` |

나머지 파일은 타입이 하나 이하이고, 타입이 하나인 파일은 모두 이름이 타입과 맞는다.

## 접근 방식

### 질문 1: 이름이 같은 타입이 없는 파일 (`AdapterApi.kt`, `Platform.kt`, `RuleOperations.kt`)

- **A (택함)**: 타입을 모두 이름별 파일로 옮긴다. 원래 파일에는 top-level 함수·프로퍼티와 파일 설명 주석만 남긴다. facade(`AdapterApiKt`, `PlatformKt`, `RuleOperationsKt`)는 그대로다.
  - 모든 타입을 파일 이름으로 찾을 수 있다.
  - 질문 2의 이름 규칙에 예외가 생기지 않는다(확장성).
- B: 타입 하나를 원래 파일에 남긴다. 규칙상 허용되지만 어떤 타입을 남길지 기준이 없다. 그리고 파일 이름으로 찾을 수 없는 타입이 생긴다.

### 질문 2: 빌드에서 막는 Konsist 규칙

- **A (택함)**: 개수 검사와 이름 검사를 둘 다 둔다(아래 "Konsist 규칙").
  - 리뷰 대신 빌드가 새 위반을 막는다.
  - 새 모듈이나 소스셋도 `productionFiles()` 범위에 자동으로 들어온다(안정성·확장성).
- B: 개수 검사만 둔다. 이름 불일치는 리뷰가 잡아야 한다.
- C: 문서 규칙만 둔다. 규칙이 지켜지는지는 사람에게 달린다.

두 질문 모두 사용자가 A를 골랐다(코디네이터 경유). 규칙 문서에 새 테스트를 가리키는 한 줄을 더하는 것도 이 PR 범위로 허용받았다.

## 이동 규칙

- 패키지 선언은 원래 파일과 같다. 새 파일은 원래 파일과 같은 디렉터리에 둔다.
- KDoc과 주석은 선언과 함께 옮긴다. 선언 본문은 바이트 단위로 그대로 둔다. ktlint 포맷 결과로 생기는 차이만 허용한다.
- import는 각 파일이 실제로 쓰는 것만 둔다. 남는 import는 지운다. ktlint의 no-unused-imports가 이를 확인한다.
- private 헬퍼는 그것을 쓰는 쪽과 같은 파일에 둔다.
  - 옮기는 타입만 쓰면 타입과 함께 옮긴다. 예: `Platform.kt`의 `DEFAULT_*` 상수 2개는 `NetworkInterceptorConfig.kt`로 간다.
  - 남는 함수와 옮기는 타입이 같이 쓰는 private 헬퍼가 나오면 가시성을 넓히지 않는다. 그때는 멈추고 보고한다. 현재 조사로는 이런 경우가 없다.
- sealed 상위 타입과 하위 타입이 다른 파일로 나뉘는 경우가 있다. 예: `RequestDecision : RequestStep`. Kotlin 1.5부터 같은 모듈의 같은 패키지면 허용된다.
- private 멤버만 담은 새 파일은 private facade를 만든다. 예: `NetworkInterceptorConfig.kt`의 private const 때문에 `NetworkInterceptorConfigKt`가 생긴다. 이는 공개 API가 아니므로 덤프에 나오지 않아야 한다. `apiCheck`가 이를 확인한다.

## Konsist 규칙

파일: `konsist/src/test/kotlin/.../konsist/OneTypePerFileRulesTest.kt`. 기존 `InternalVisibilityRulesTest`와 같은 구조를 따른다.

- 판정 함수(internal, 테스트 파일 아래 top-level):
  - `topLevelTypes(file)`: 다음 선언의 이름 목록이다.
    - `file.classes(includeNested = false, includeLocal = false)`(enum·sealed·data 포함. top-level 함수 안의 로컬 클래스는 세지 않는다)
    - `interfaces(includeNested = false)`
    - `objects(includeNested = false)`
    - 이 중 `private` 수식어가 없는 것만 넣는다.
  - `hasTopLevelCallables(file)`: `private`이 아닌 top-level 함수나 프로퍼티가 있는지 본다. `functions(includeNested = false, includeLocal = false)`, `properties(includeNested = false)`가 대상이다. `internal`과 `expect`도 포함한다. 모두 facade를 이루기 때문이다.
  - `baseFileName(file)`: 파일 이름에서 첫 `.` 앞부분이다. `ContentDecoding.android` → `ContentDecoding`.
  - `typeCountViolation(file): String?`: 타입이 2개 이상이면 위반 메시지, 아니면 null.
  - `fileNameViolation(file): String?`: 타입이 정확히 하나이고 `!hasTopLevelCallables(file)`이며 `baseFileName(file) != 타입 이름`이면 위반 메시지, 아니면 null. 규칙 2의 조합 판정은 이 함수에만 둔다.
- 규칙 테스트:
  1. `productionFiles()`의 모든 파일에서 `typeCountViolation`이 null이어야 한다. 메시지에 경로와 타입 이름을 담는다.
  2. `productionFiles()`의 모든 파일에서 `fileNameViolation`이 null이어야 한다.
  3. 범위 확인으로 대상 파일이 비어 있지 않음을 단언한다. 기존 `ScopeRulesTest`가 소스셋 범위를 이미 지킨다.
- 픽스처: `konsist/src/fixture/kotlin/` 아래에 둔다. 기존 픽스처처럼 소스셋이 아니어서 컴파일·detekt·규칙 대상에서 빠진다. 커밋해 둔다. Konsist는 첫 스캔 때 있던 파일만 본다.
  - 개수 픽스처: 공개·internal 타입 2개, private 타입, 중첩 타입, companion을 둔다. `topLevelTypes`가 공개·internal 2개만 내는지 단언한다.
  - 이름 픽스처(`fileNameViolation` 기대값을 단언):
    - 타입 하나, 이름 다름, top-level 함수·프로퍼티 없음 → 위반.
    - 타입 하나, 이름 다름, private top-level 선언만 있음 → 위반. 분할 뒤 `NetworkInterceptorConfig.kt`와 같은 경계다.
    - 타입 하나, 이름 다름, internal 함수가 있음 → 허용.
    - 타입 하나, 이름 다름, `internal expect fun`이 있음 → 허용.
    - 타입 하나, 이름 같음 → 허용.
    - `Name.android.kt` 형태로 이름이 맞음 → 허용.
  - 판정 함수 단위 테스트로 위 결과와 개수 픽스처 결과(`typeCountViolation`)를 단언한다.
- 검사 확인:
  - 일부러 `productionFiles()` 대상 파일에 두 번째 internal 타입을 넣는다. 규칙 1이 실패하는지 확인한다.
  - 이름이 다른 단일 타입 파일을 넣는다. 규칙 2가 실패하는지 확인한다.
  - 확인한 뒤 되돌리고 커밋하지 않는다.
- 규칙 문서 `.claude/rules/one-type-per-file.md`에 Konsist가 이 규칙을 확인한다는 한 줄을 더한다.
  - 그 줄에 이름 예외의 판정 기준을 함께 적는다. 규칙 문서는 "공개 top-level 함수·프로퍼티가 남은 파일"이라고 쓰지만 Konsist는 `private`이 아닌 것(`internal`, `expect` 포함)을 센다. 두 가시성 모두 facade 클래스를 만들기 때문이다. 현재 이 차이에 걸리는 파일은 없다(`RuleOperations.kt`는 분할 뒤 타입이 0개라 이름 검사 대상이 아니다).

## 검증

- 순서: 분할 커밋을 먼저 하고 Konsist 규칙 커밋을 그 뒤에 둔다.
- 분할 전 기준선: develop에서 `./gradlew check`가 BUILD SUCCESSFUL이다(확인함).
- 분할 후 기대 결과: `./gradlew check`가 BUILD SUCCESSFUL이다. 기존 테스트가 모두 통과하고 새 Konsist 테스트도 통과한다.
- `./gradlew check`는 macOS에서 돌린다. iOS klib 덤프(`*.klib.api`) 비교가 실제 빌드 기준이 되려면 macOS가 필요하다. 그래야 private facade(`NetworkInterceptorConfigKt`)가 덤프에 나오지 않는다는 판단도 믿을 수 있다.
- 분할 후 `git diff develop -- '*/api/'`가 비어 있어야 한다.
- 모든 파일에 `./gradlew ktlintFormat`을 돌린다. 그 뒤 `./gradlew check`가 통과해야 한다.
- 이동만 했음을 스크립트로 확인한다. 비교는 `ktlintFormat` 전 상태에서 한다.
  - 줄 비교: 원래 파일에서 지운 줄과 새 파일에 더한 줄을 다중집합(줄별 개수)으로 비교한다. 같아야 한다. package·import·빈 줄은 뺀다.
  - 선언 위치 비교: 원래 13개 파일 각각에 대해 top-level 함수·프로퍼티 이름 집합을 분할 전후로 비교한다. 같아야 한다. 가시성은 가리지 않는다. 그래서 `internal expect fun currentEpochMilliseconds()`나 `needsBodyContent`가 새 파일로 옮겨지면 걸린다.
  - 타입 위치 비교: 옮긴 37개 타입이 각자 이름과 같은 새 파일에 있는지 확인한다. 남는 10개 타입은 원래 파일에 있어야 한다.
- Ktor 하한 버전 테스트를 돌린다: `:ktor:testDebugUnitTest -PktorTestVersion=3.6.2`. CI가 돌리는 것과 같다.

## 빌더에게 남긴 것

- 커밋 단위(모듈별, 파일별)
- 줄 비교 스크립트의 구체 형태
- 픽스처 파일 이름

## 다른 작업과 겹칠 수 있는 파일

- `.claude/rules/one-type-per-file.md`에 한 줄을 더한다.
- 루트 `build.gradle.kts`, `libs.versions.toml`, CLAUDE.md, `.github/workflows/kmp.yml`은 바꾸지 않을 예정이다.
