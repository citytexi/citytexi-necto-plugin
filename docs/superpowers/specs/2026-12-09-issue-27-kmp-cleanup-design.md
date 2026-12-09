# #27 (C) KMP 코드·테스트 리뷰 지적 정리

상위 이슈: #17. 이슈: #27 코멘트 "#25에서 넘긴 것"(Kotlin 부분), "#32에서 넘긴 것". 기준: develop `dfb1681`(#33 머지 뒤).

## 의도

#25(ktlint)와 #32(detekt) 리뷰에서 고치지 않고 넘긴 Minor 지적을 KMP 코드와 테스트에서 정리한다. 테스트가 실제로 무언가를 단언하게 하고, 내부 코드의 상호 참조와 중복을 없애 다음 작업자가 읽고 고치기 쉽게 한다.

같은 이슈의 문서·설정(A, `citytexi/issue-27-docs`)과 `konsist/` 모듈(B, `citytexi/issue-27-konsist`)은 다른 브랜치에서 한다. #32의 "detekt type resolution" 판단도 A 몫이다.

## 목표

- 아래 표의 항목마다 고치거나, 고치지 않는 이유를 PR 본문에 적는다.
- 배포 코드 동작이 바뀌지 않는다. 바뀌는 배포 코드는 `internal` 선언의 이름·위치, KDoc과 주석, 9번의 가시성 하나(`private` → `internal`)뿐이다.
- 공개 API 덤프(`*/api/*.api`, `*/api/*.klib.api`) diff가 0이다. `apiDump`는 돌리지 않는다.
- 새 파일은 파일당 top-level 타입 하나, 파일 이름 = 타입 이름(`OneTypePerFileRulesTest`).
- `plugins/network-interceptor/kmp`에서 `./gradlew ktlintFormat` 뒤 `./gradlew check`가 통과한다.

## 하지 않는 것

- 공개(`public`·`@PublishedApi`) 선언, 계약, manifest를 바꾸지 않는다.
- `konsist/`, `.editorconfig`, `CLAUDE.md`, `.claude/rules/`, `build.gradle.kts`, `libs.versions.toml`, CI 설정을 고치지 않는다.
- `@Suppress`, baseline, 규칙 비활성화로 검사를 우회하지 않는다.

## 실패로 보는 경우

- 덤프 diff가 생기거나 테스트 수가 줄어든다.
- 리팩터링하며 `private`을 넓히거나, 새 상호 참조를 만든다. 예외는 9번 하나다: `FIRST_NON_ASCII`를 같은 모듈의 `internal object` 안에서 `internal`로 넓히고, 이미 있는 참조 방향(`HttpUrlSyntax`→`IdnHostSyntax`)으로만 쓴다. 중복을 없애는 데 다른 방법(새 top-level 상수 파일)은 facade 클래스를 하나 늘리기 때문이다.

## 항목별 설계

| # | 지적 | 위치 (develop) | 처리 |
|---|---|---|---|
| 1 | JSON raw string 안 보간이 여러 줄로 나뉨 | `EngineOrderTest.kt:145`, `:165`, `EngineBodyTest.kt:176`, `KtorPluginTest.kt:398` | 보간 값을 지역 `val id = pausedId(...)`로 빼고 raw string에서 `$id`로 쓴다. 값은 같다 |
| 2 | `RuleActions.of` 매개변수 `type`/`target`이 같은 이름의 함수를 가림 | `core/.../internal/RuleActions.kt` | 매개변수를 `actionType`, `actionTarget`으로 바꾼다. 호출부 3곳(`MockStage`, `ModifyStage`, `BreakpointStage`)은 위치 인수라 그대로다 |
| 3 | `runCatchingNonFatal` KDoc에 파싱 용도 없음 | `core/.../internal/NonFatal.kt`, `ktor/.../NonFatal.kt` | KDoc에 한 줄 더한다: 예외로 실패하는 파싱(Base64, JSON, UTF-8, Ktor `ContentType`)에도 쓰고, 거기서 난 실패는 잘못된 입력이며 [Error]와 취소는 그대로 전파된다(`getOrNull`로 받는 호출부도 있어 "기대한 타입만 처리"라고 쓰지 않는다) |
| 4 | `NectoBridgeError` cause 단언 없음 | `necto/.../OperationSink.kt:93`, `RegistrationTest.kt` | `RegistrationTest`의 INVALID_INPUT 테스트 두 개에 `assertIs<InvalidInputException>(error.cause)`를 더한다. Necto가 생성자에서 cause를 설정하게 바뀌면 `initCause`가 `IllegalStateException`을 던져 이 테스트가 깨진다 |
| 5 | `toNectoRecord` 필드 연결 끝에서 끝 테스트 없음 | `necto/.../NectoReporting.kt`, `NectoReportingTest.kt` | `NetworkInterceptorPlugin`(Ktor 엔진 없이 `core.beginCall`·`receiveResponse`·`endCall`을 직접 부름, 기존 `pluginReportsHitCallsToTheNetworkPanel`과 같은 방식)으로 호출을 한 번 돌려, config `reporter`가 받은 `InterceptedCall`과 Necto가 받은 `NectoNetworkRecord`를 필드마다 비교하는 테스트를 더한다. 요청 본문·응답 본문·상태·헤더가 모두 서로 다른 값이 되게 규칙(요청 `replaceBody`·`setHeader`, 응답 mock)을 둔다 |
| 6 | `BreakpointStage`의 `ensureActive()` 확인 테스트 없음 | `core/.../internal/BreakpointStage.kt:86` | 고치지 않는다(코드 유지, 주석 보강). 아래 "판단" 참고 |
| 7 | `RuleFileWriter`↔`RuleStore` 상호 참조 | `RuleFileWriter.kt:30`, `:43`, `RuleStore.kt:201` | `SAVE_DEBOUNCE_MILLISECONDS`를 `RuleFileWriter`의 companion으로 옮긴다. 쓰는 쪽이 정의를 갖고, `RuleStore`→`RuleFileWriter` 한 방향만 남는다. `RuleStoreTest`는 새 위치를 참조한다 |
| 8 | `Validator`↔`OperationRules` 상호 호출 | `Validator.kt:97`, `OperationRules.kt:38` | `Validator.decodeBody`를 새 `internal object BodyDecoder`(`BodyDecoder.kt`)의 `decode`로 옮긴다. `Validator`·`OperationRules`·`MockStage`·`CallJson`·`RuleOperations`가 `BodyDecoder`를 부른다. 참조는 `Validator`→{`OperationRules`, `BodyDecoder`}, `OperationRules`→`BodyDecoder`가 되고, `BodyDecoder`는 `JsonFields`와 `runCatchingNonFatal`에만 기댄다. 순환이 없다. `ValidatorTest`의 `decodeBody` 단언은 `BodyDecoder.decode`로 바꾼다 |
| 9 | `FIRST_NON_ASCII` 중복 | `HttpUrlSyntax.kt:13`, `IdnHostSyntax.kt:13` | `IdnHostSyntax`의 것을 `private`에서 `internal`로 바꾸고 `HttpUrlSyntax`는 `IdnHostSyntax.FIRST_NON_ASCII`를 쓴다. `HttpUrlSyntax`→`IdnHostSyntax` 참조는 이미 있어(`isIdnHost`) 새 방향이 생기지 않는다 |
| 10 | `clock.clock` | `CallClock.kt`, `Engine.kt:56` | `CallClock.clock`을 `wallClock`으로 바꾼다(`clock.wallClock.nowEpochMilliseconds()`) |
| 11 | 늘 참인 단언 | `EngineConditionsTest.kt:164` | `job.cancel()` 직후 `isCancelled`는 늘 참이다. `assertTrue(job.isCompleted)`로 바꿔, 취소가 실제로 끝까지 전파돼 job이 끝났는지 본다. 같은 꼴인 `BreakpointQueueTest.kt:372`도 같이 고친다 |

### 판단: 6번 `ensureActive()`

`pending.await()`가 `CancellationException`을 던졌을 때 두 경우가 있다.

- `endCall(CANCELLED)`가 pause를 끝냄: 호출자는 살아 있다. `null`을 돌려 `Fail` 결정이 된다.
- 호출자 자신이 취소됨: `ensureActive()`가 다시 던진다.

이 줄을 지워도 바깥의 `coroutineScope`가 끝날 때 부모 취소를 보고 `CancellationException`을 던지므로 동작이 같다(등가 변이). 그래서 이 줄만 잡는 테스트는 만들 수 없다. 동작 자체(호출자 취소가 `Fail`로 바뀌지 않음)는 `EngineConditionsTest`의 `assertFalse(returned)`와 11번에서 고치는 `isCompleted` 단언이 지킨다.

- **유지 (택함)**: 이 줄은 `coroutineScope`의 동작에 기대지 않고 뜻을 코드에 적는다. 나중에 `coroutineScope`를 다른 구조로 바꿔도 호출자 취소가 `Fail`로 바뀌지 않는다(안정성). 주석에 "`coroutineScope`도 다시 던지지만 그 구조에 기대지 않으려고 둔다"를 더한다.
- 삭제: 줄 하나가 줄지만, 취소 의미가 `coroutineScope`의 구현 성질에 숨는다. 구조를 바꿀 때 회귀를 테스트만으로 막아야 한다.

## 접근 방식

### 상호 참조(7, 8번)

- **A (택함)**: 정의를 쓰는 쪽(또는 공용 하위 객체)으로 옮긴다. 참조가 한 방향이 되고, 나중에 본문 디코딩이나 저장 간격을 바꿀 때 한 파일만 본다(확장성). 모두 `internal`이라 덤프에 나타나지 않는다.
- B: 값을 생성자 매개변수로 주입한다(`RuleFileWriter(debounceMilliseconds)`). 테스트에서 간격을 바꿀 수 있지만, 지금 필요한 곳이 없고 생성자 형태가 바뀐다.
- C: 그대로 두고 PR에 이유만 적는다. 지적이 남는다.

### `FIRST_NON_ASCII`(9번)

- **A (택함)**: 이미 참조하는 방향(`HttpUrlSyntax`→`IdnHostSyntax`)으로 한 곳에 둔다.
- B: 새 top-level 상수 파일. top-level 프로퍼티가 생겨 facade 클래스가 하나 늘고, 이름 규칙 예외 파일이 생긴다.

## 검증

- `./gradlew ktlintFormat`, `./gradlew check`(ktlint, detekt, Konsist, apiCheck, 모든 테스트).
- 새로 더한 단언이 배포 코드 회귀를 잡는지 배포 코드를 한 번씩 변이해 확인하고 되돌린다(커밋하지 않음).
  - 4번: `OperationSink.kt`에서 `.apply { initCause(e) }`를 지운다 → `RegistrationTest`의 cause 단언이 실패해야 한다.
  - 5번: `NectoReporting.kt` `toNectoRecord`에서 `requestHeaders`와 `responseHeaders`(또는 `method`·`url`)를 바꿔 넘긴다 → 새 테스트가 실패해야 한다.
  - 11번: `BreakpointStage.kt`의 `CancellationException` 처리에서 다시 던지기 전에 `withContext(NonCancellable) { delay(1_000) }`로 늦춘다 → `EngineConditionsTest`의 `isCompleted` 단언이 실패하고, 옛 `isCancelled` 단언은 통과해야 한다(새 단언이 더 잡는다는 증거). 영원히 매달리는 변이는 `runTest` 타임아웃으로 옛 단언에서도 실패해 증거가 되지 않는다. `BreakpointQueue.pause`의 취소 처리에 같은 변이를 넣어 `BreakpointQueueTest`도 확인한다.
- 테스트 수: develop `dfb1681`과 브랜치에서 각각 `./gradlew check` 뒤 `build/test-results/**/TEST-*.xml`의 `tests` 합계를 비교한다. 브랜치 값 ≥ develop 값이어야 한다.
- 7–10번(동작이 같은 리팩터링)은 아래 기존 테스트가 지킨다. 각 테스트는 `check`에 들어 있다.
  - 7번 저장 간격: `RuleStoreTest`(`advanceTimeBy(SAVE_DEBOUNCE_MILLISECONDS + 1)`의 저장 시점).
  - 8번 본문 디코딩: `ValidatorTest`(`decodeBody` 경계와 base64), `RuleOperationsTest`(`replaceBody`), `EngineBodyTest`(resume 본문 편집), `EngineOrderTest`·`EngineConditionsTest`의 mock 규칙.
  - 9번 비ASCII 판정: `ValidatorTest`의 IDN URL 케이스(`"\u00fc".repeat(57)` 등, `isAuthorityChar`의 `>= FIRST_NON_ASCII` 분기를 지난다).
  - 10번 시작 시각: `EngineConditionsTest`의 `startedAtMilliseconds == BASE_TIME` 단언.
- `git diff develop -- '*/api/*'`가 비어 있다.

## 다른 워커와 겹칠 수 있는 파일

없을 것으로 본다. 이 작업은 `core/`, `ktor/`, `necto/`의 `src/` 아래만 고친다.
