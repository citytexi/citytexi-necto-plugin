# 리뷰에서 넘긴 지적 정리 설계 (#27)

상위 이슈: #17(마지막 하위 이슈). 선행: #22(`d6c756b`), #23(`dfb1681`) 머지됨. 기준: `develop` `dfb1681`.

**나누기 결정(사용자 결정, 코디네이터 경유 2026-12-09)**: 항목 29개(A 13, B 5, C 11)를 PR 3개로 나누고 워커 3개가 동시에 진행한다. 이 문서를 쓴 워커는 A만 맡는다. B·C 절은 처음 분류한 결과로 남겨 두며, B·C 워커는 각자 스펙을 따로 쓴다(이 절은 참고용이다).

| PR | 브랜치 | 범위 | 이슈 연결 |
|---|---|---|---|
| A 문서·설정 | `citytexi/issue-27-docs` | `CLAUDE.md`, `.claude/rules/`, `.editorconfig`, "판단만" 항목의 결론 | `Refs #27` |
| B Konsist | `citytexi/issue-27-konsist` | `plugins/network-interceptor/kmp/konsist/` | `Refs #27` |
| C KMP 코드 | `citytexi/issue-27-code` | `core`·`necto`·`ktor`의 `src/` | `Closes #27` |

나누는 이유(안정성·확장성): C는 배포되는 `core`·`necto` 내부를 고치고 공개 API 덤프가 그대로여야 한다. 문서·검사 도구 변경과 섞지 않아야 리뷰가 동작 보존에 집중한다. B는 다른 모든 코드를 재는 스캐너를 바꾸므로 규칙별 위반 확인을 따로 검증받는다. 세 PR은 파일이 겹치지 않아 순서 의존이 없다. 스펙과 플랜은 하나로 두고(A PR에 커밋), 코드 리뷰(`/team:review-code`)는 PR마다 돈다.

이슈 닫기: 사용자 결정에 따라 C PR이 `Closes #27`을 단다. A·B는 `Refs #27`이다. C가 A·B보다 먼저 머지되면 #27이 남은 항목을 둔 채 닫힐 수 있으므로, A PR 본문에 이 점을 적어 머지 순서(C를 마지막에)를 알린다.

후속 이슈: 고치지 않고 미룬 항목(A-9 detekt type resolution, A-12 `@file:JvmName`)은 PR A 본문 "후속 후보"에 적는다. 이슈를 실제로 만들지는 사용자가 정한다(이슈 생성은 다른 사람에게 보이는 일이라 이 작업 범위 밖이다). 완료 보고에도 같은 목록을 적는다.

## 의도

#24, #25, #28, #29, #30, #32, #33 리뷰에서 넘긴 지적을 하나씩 고치거나, 고치지 않을 이유를 정해 남긴다. 상위 이슈 #17을 닫을 수 있게 한다.

## 목표

- 항목마다 "고침" 또는 "고치지 않음 + 근거"가 PR 본문에 있다. "판단만" 항목은 결론과 근거가 있다.
- `plugins/network-interceptor/kmp`에서 `./gradlew check`가 세 브랜치 모두 통과한다.
- 공개 API 덤프(`*/api/*.api`, `*.klib.api`)가 바뀌지 않는다. 고치는 선언은 모두 `internal`·`private`이거나 테스트 코드다.

## 비목표

- 새 정적 검사 도입(detekt type resolution 포함. 아래 A-9 판단).
- 플러그인 파일(`panel/`, `manifest.json`) 변경. 고치지 않으므로 `version`을 올리지 않는다.
- 루트 `CLAUDE.md` Review team 블록의 형식 변경.

## 반목표

- Konsist 규칙을 약화하거나 지우는 것. 스캐너 수정은 놓치던 위반을 더 잡거나 메시지를 고치는 방향만 허용한다.
- `@Suppress`, baseline, 규칙 비활성화로 통과시키는 것.
- 동작 변경. C의 리팩터 뒤에도 기존 테스트가 그대로 통과해야 한다.
- 일부러 넣은 위반이 커밋에 남는 것.

## 제약

- 새 타입은 파일당 하나, 파일 이름 = 타입 이름(`OneTypePerFileRulesTest`).
- 함수 안 함수 금지(`LocalFunctionRulesTest`).
- Kotlin을 고치면 `./gradlew ktlintFormat` 뒤 `./gradlew check`.
- 다른 워커와 겹칠 수 있는 파일: 루트 `CLAUDE.md`(A). `kmp/build.gradle.kts`, `libs.versions.toml`, `.github/workflows/kmp.yml`은 고치지 않는다.

## 접근 방식

| 안 | 내용 | 판단 |
|---|---|---|
| 1 | PR 3개(A 문서, B Konsist, C 코드) | **선택**. 위 나누기 이유 |
| 2 | PR 1개, 영역별 커밋 | 배포 코드 변경과 검사 도구 변경이 한 리뷰에 섞인다 |
| 3 | 영역 대신 원래 리뷰(#24, #25, ...)별 PR 7개 | 같은 파일(예: `kmp-library.md`)을 여러 PR이 고쳐 충돌하고, 영역 기준 검증(스캐너 위반 확인, apiCheck)이 흩어진다 |

## A. 문서·설정 (`citytexi/issue-27-docs`)

| # | 출처 | 항목 | 처리 |
|---|---|---|---|
| A-1 | #24 | 하위 `CLAUDE.md` "버전" 문장 | 고침. 문장을 나눈다: "버전을 올릴 때는 `contract/schemas.mjs`의 `buildManifest()`에서 값을 고치고 manifest를 다시 만든다", "`panel/manifest.json`은 생성 결과이고 손으로 고치지 않는다", "다른 곳(KMP Maven 버전)은 생성된 `panel/manifest.json`의 `version`을 읽는다". 고치는 곳과 읽는 곳이 문장으로 갈린다 |
| A-2 | #24 | 배치 표의 스킬 설명 | 고침. "그 전에는 `name`과 `description`만 읽힌다" |
| A-3 | #25 | `.editorconfig` 2칸 그룹에 `html` 없음 | 고침. `[*.{yml,yaml,json,toml,mjs,js,html}]`. 저장소의 HTML은 `kmp/necto/src/main/panel-placeholder/index.html` 하나이고 2칸이다. `css`는 파일이 없어 넣지 않는다(생기면 그때 더한다) |
| A-4 | #29 | `kmp-library.md` "라이브러리 모듈" | 고침. "배포하는 라이브러리 모듈(`:core`, `:ktor`, `:necto`. 테스트 전용 `:konsist`는 빼고)"처럼 명시 |
| A-5 | #29 | 금지 사항 첫 줄 | 고침. 두 문장으로: "ktlint·detekt 정적 검사를 우회하지 않는다. `@Suppress`로 규칙을 끄는 것, detekt baseline, ktlint 규칙 비활성화가 모두 우회다." Review team 블록은 건드리지 않는다 |
| A-6 | #29 | `one-type-per-file`의 "공개" 표현 | 고침. 첫 항목의 이름 예외 조건을 Konsist 구현과 같은 "`private`이 아닌 top-level 함수·프로퍼티(`internal`, `expect` 포함)"로 바꾼다. 바이너리 호환을 다루는 "옮길 때" 항목만 "`public`·`@PublishedApi`"를 쓴다. 두 말의 쓰임을 갈라 섞지 않는다 |
| A-7 | #29 | 타입이 0개 남은 파일 | 고침. 한 줄 더한다: "타입을 모두 옮겨 top-level 함수·프로퍼티만 남은 파일은 이름을 그대로 둔다. 개수·이름 검사 대상이 아니다." (B-5 테스트가 이 경우를 잡는다) |
| A-8 | #33 | 마지막 줄("먼저 있던 위반은…") | 고침. 지운다. #33으로 위반이 0이고 Konsist가 막는다 |
| A-9 | #32 | detekt type resolution | **판단: 도입하지 않음.** 근거: detekt 1.23.8에서 type resolution 태스크(`detektMain`, `detektAndroid*`)는 EXPERIMENTAL 표시이고, KMP에서는 타깃·소스셋별(`detektMetadataCommonMain`, `detektIosArm64Main`, ...)로 나뉘어 `check`에 붙이면 iOS 컴파일 의존이 생긴다. 새 검사라 기존 지적을 baseline 없이 고쳐야 한다. 측정(2026-12-09, `dfb1681`): `core`·`ktor`의 `detektMetadataCommonMain`·`ktor:detektAndroidRelease`는 0건, `core:detektAndroidRelease` 3건(`FileRuleStorage`의 `Dispatchers.IO`, `InjectDispatcher`), `necto:detektMain` 2건(`NetworkInterceptorPlugin`의 `Dispatchers.Default`와 `!!`). iOS 태스크(`core:detektIosSimulatorArm64Main`, `core:detektIosArm64Main`, `ktor:detektIosSimulatorArm64Main`, `core`·`ktor`의 `detektMetadataIosMain`)는 0건. `InjectDispatcher`를 고치는 방법에 따라 공개 클래스 `FileRuleStorage`의 생성자가 바뀔 수 있어 별도 판단이 필요하다(iOS 쪽은 `internal val dispatcher`로 두어 생성자를 바꾸지 않았다). 새 검사 도입과 그 지적 수정은 이 정리 이슈 범위 밖이라 PR 본문에 후속 이슈 후보로 측정 결과와 함께 적는다 |
| A-10 | #30 | `kmp-library.md`에 `apiDump` 언급 없음 | 고침. 공개 API 항목에 "`./gradlew apiDump`(macOS)로 덤프를 갱신하고 덤프 diff를 같은 PR에 커밋한다. 방법: [플러그인 `CLAUDE.md`](…)" 링크 |
| A-11 | #30 | 비 macOS 호스트 klib 덤프 추론 | **판단: 더 고치지 않음.** 플러그인 `CLAUDE.md` "KMP 라이브러리"에 macOS 전제와 이유가 이미 있고(#30), A-10 링크가 그곳을 가리킨다. CI는 macOS에서 `apiCheck`를 돌려 추론 덤프의 누락을 잡는다 |
| A-12 | #33 | `@file:JvmName` 파일 | **판단: 지금 고치지 않음.** 그런 파일이 없다. 생기면 facade 이름이 파일 이름과 떨어지므로 이름 예외를 줄 이유가 없어진다(예외가 필요보다 넓어지지만 검사가 덜 잡을 뿐 잘못 막지는 않는다). 생길 때 `OneTypePerFileRulesTest`에서 `@file:JvmName`이 있으면 이름 예외를 주지 않게 고친다 |
| A-13 | #28 | 규칙 1(모듈 import)의 범위 | **판단: 고치지 않음.** import 없이 정규화된 이름으로 다른 모듈을 참조하려면 그 모듈이 컴파일 classpath에 있어야 한다. `core`는 프로젝트 의존이 없고, `ktor`·`necto`는 `:core`만 의존한다(각 `build.gradle.kts`). 그래서 Gradle 의존이 컴파일 단계에서 먼저 막는다. Konsist 규칙은 의존이 잘못 더해질 때의 두 번째 방어선이고, 그때는 import가 대부분 함께 생긴다 |

## B. Konsist (`citytexi/issue-27-konsist`)

파일: `kmp/konsist/src/test/kotlin/.../konsist/`.

| # | 출처 | 항목 | 처리 |
|---|---|---|---|
| B-1 | #28 | 블록 헤더 탐색이 줄바꿈에서 멈추지 않음 | 고침. `blockHeader`가 괄호 깊이 0에서 줄바꿈을 만나면 헤더 끝으로 본다. 단, 줄이 이어지는 경우는 넘어간다: 줄바꿈 앞 줄이 `:` `,` `=` `.` `(` `->`로 끝나거나, 줄바꿈 뒤 줄이 `:` `,` `.` `?.` `where`로 시작할 때. 이렇게 하면 `class Foo :\n    Bar {`, `class Foo<T>\n    where T : X {` 같은 여러 줄 헤더를 그대로 class body로 본다 |
| B-2 | #28 | 중첩 제네릭 이름(`> foo`) | 고침. 매치한 이름 그룹에서 마지막 식별자(백틱 이름이면 백틱 구간 전체)를 함수 이름으로 쓴다. `fun <T : Comparable<T>> foo(`는 `foo`, `fun <K, V> Map<K, List<V>>.bar(`는 `bar`가 된다 |
| B-3 | #28 | 위반 메시지 경로 형식 | 고침. `ProjectScope.kt`에 앞 `/` 없는 경로 함수(`relativePath`)를 두고 네 규칙 메시지가 모두 쓴다. `LocalFunctionRulesTest`와 `projectSourceFiles()`가 이미 앞 `/` 없는 형식이다. `ProjectScopeTest`에 `relativePath`가 앞 `/`를 지우는 단언을, `OneTypePerFileRulesTest`에 `CountFixture.kt`의 `typeCountViolation` 메시지가 `/`로 시작하지 않는 단언을 더한다 |
| B-4 | #28 | 빈 스코프에서 원인 없는 `NoSuchElementException` | 고침. 파일 목록에서 루트를 구하는 순수 함수(예: `rootOf(files: List<KoFileDeclaration>)`)를 두고 `projectRoot()`가 그것을 부른다. 목록이 비면 "Konsist found no Kotlin files; the project scope is wrong" 같은 원인을 담은 `IllegalStateException`을 던진다. `ProjectScopeTest`에서 빈 목록을 넣어 예외 타입과 메시지를 단언한다 |
| B-5 | #33 | 개수 검사 타입 0개 경계 테스트 | 고침. 픽스처 `onetypeperfile/NoTypes.kt`(top-level 함수 하나와 `private` 클래스 하나)를 더하고 `topLevelTypes`가 빈 목록, `typeCountViolation`·`fileNameViolation`이 null인지 확인한다 |

스캐너 단위 테스트(`text scan flags local functions only`)에 B-1의 예(`data class P(...)` 뒤 `list.forEach { fun f() }`), 여러 줄 class 헤더(위반 아님), B-2의 중첩 제네릭 이름과 공백 든 백틱 이름(``fun <T : Comparable<T>> `a b`()``)을 더한다. 먼저 새 단언이 실패하는 것을 본 뒤 고친다.

규칙별 위반 확인: 고친 뒤 규칙마다 배포 소스에 위반을 하나씩 일부러 넣어 `./gradlew :konsist:test`가 그 규칙으로 실패하는지 본다(local function, internal 패키지 public 선언, 금지 모듈 import, 파일당 타입 2개, 파일 이름 불일치). B-1 예와 같은 모양의 local function도 넣어 본다. 위반은 되돌리고 커밋하지 않는다. 실패 메시지의 경로가 앞 `/` 없는 형식인지도 이때 본다.

## C. KMP 코드 (`citytexi/issue-27-code`)

모든 변경은 `internal`·`private` 선언이나 테스트다. 끝에 `./gradlew apiCheck`가 덤프 변경 없이 통과해야 한다.

| # | 출처 | 항목 | 처리 |
|---|---|---|---|
| C-1 | #25 | JSON raw string 안 보간 줄바꿈 | 고침. `EngineOrderTest`(2곳), `EngineBodyTest`(1곳), `KtorPluginTest`(1곳)에서 `val id = pausedId(...)`를 먼저 두고 문자열 안에서 `$id`를 쓴다. ktlint가 다시 나누지 않는지 `ktlintFormat` 뒤 확인한다 |
| C-2 | #32 | `RuleActions.of` 매개변수가 같은 이름 함수(`type`, `target`)를 가림 | 고침. 매개변수를 `actionType`, `actionTarget`으로 바꾼다. 호출부는 위치 인자라 그대로다 |
| C-3 | #32 | `runCatchingNonFatal` KDoc | 고침. `core`·`ktor`의 두 `NonFatal.kt`에 한 줄 더한다: 라이브러리 파서(Base64, JSON, UTF-8, `ContentType`)를 부를 때도 쓰고, 그때 호출부는 기대한 예외 타입만 처리하고 나머지는 다시 던진다 |
| C-4 | #32 | `NectoBridgeError` cause 단언 테스트 없음 | 고침. `necto` 테스트에서 잘못된 입력으로 once 연산과 stream 연산을 불러 던져진 `NectoBridgeError`의 `cause`가 `InvalidInputException`인지 단언한다. Necto가 생성자에서 cause를 정하게 바뀌면 `initCause`가 `IllegalStateException`을 던지므로 이 테스트가 실패해 알린다 |
| C-5 | #32 | `toNectoRecord` 끝에서 끝까지 테스트 없음 | 고침. `NetworkInterceptorPlugin`을 거친 호출(요청·응답 본문과 헤더 있음)에서 `NectoNetworkRecord`의 모든 필드(id, method, url, startedAt, state, statusCode, duration, responseByteCount, errorSummary, 요청·응답 헤더, 요청·응답 본문)를 정확한 값으로 단언하는 테스트를 더한다. `NetworkInterceptorConfig`의 공개 `clock`을 고정 시각(`BASE_TIME`)으로, `timeSource`를 `TestTimeSource`로 두고 정한 만큼만 진행시켜 `startedAt`과 `duration`을 정확히 단언한다. 실패한 호출의 `errorSummary`도 같은 경로로 본다 |
| C-6 | #32 | `BreakpointStage`의 `ensureActive()` 확인 테스트 없음(등가 변이) | 고침: 줄을 지운다. 그 줄은 `coroutineScope { }` 안에 있다. 호출자가 취소되면 범위 코루틴도 취소 상태라 블록이 `null`을 돌려줘도 `coroutineScope`가 `CancellationException`을 던진다. 그래서 줄이 있든 없든 동작이 같다. 동작은 C-11이 고정한다. 주석을 "호출자 자신의 취소는 `coroutineScope`가 다시 던진다"로 고친다 |
| C-7 | #32 | `RuleFileWriter` → `RuleStore.SAVE_DEBOUNCE_MILLISECONDS` 상호 참조 | 고침. 상수를 쓰는 쪽인 `RuleFileWriter`의 companion으로 옮긴다. `RuleStoreTest`는 `RuleFileWriter.SAVE_DEBOUNCE_MILLISECONDS`를 쓴다 |
| C-8 | #32 | `Validator` ↔ `OperationRules` 상호 호출 | 고침. `Validator.decodeBody`를 새 `internal object BodyDecoder`(`BodyDecoder.kt`)로 옮긴다. 호출부(`Validator` 자신, `MockStage`, `OperationRules`, `CallJson`, `RuleOperations`)는 `BodyDecoder.decodeBody`를 쓴다. 의존은 `Validator` → `OperationRules`, `Validator`·`OperationRules` → `BodyDecoder`로 순환이 없다. `BodyDecoder`는 `JsonFields`와 `BODY_CAPTURE_LIMIT`만 쓴다. `ValidatorTest`의 `decodeBody` 단위 테스트는 `BodyDecoderTest`로 옮긴다(테스트가 대상 타입을 따라간다). `Validator`를 거쳐 본문이 검사되는 테스트는 `ValidatorTest`에 둔다 |
| C-9 | #32 | `FIRST_NON_ASCII` 중복 | 고침. `HttpUrlSyntax`·`IdnHostSyntax`의 `private const`를 지우고 `internal const val FIRST_NON_ASCII = 0x80`을 새 파일 `AsciiCodes.kt`(top-level 상수만, 타입 없음)에 둔다. `HttpUrlSyntax`가 `IdnHostSyntax`를 부르므로 한쪽에 두면 반대 방향 참조가 생긴다 |
| C-10 | #32 | `clock.clock` | 고침. `CallClock.clock`을 `wall`로 바꾼다(`clock.wall.nowEpochMilliseconds()`). `CallClock`은 `internal`이다 |
| C-11 | #32 | 늘 참인 단언(`EngineConditionsTest` `callerCancelWhilePausedRethrows`의 `assertTrue(job.isCancelled)`) | 고침. 실행 코루틴 안에서 `receiveResponse`가 던진 예외를 잡아 두고, 그것이 `CancellationException`인지 단언한다. `returned == false` 단언은 둔다. 이 테스트가 "호출자 취소는 `Fail` 결정이 아니라 취소로 전파된다"를 고정한다 |

순서: C-11을 먼저 고쳐 현재 코드에서 통과하는 것을 보고, C-6을 지운 뒤에도 통과하는 것을 본다. C-6 대신 `coroutineScope` 밖으로 대기를 옮기는 변이를 일부러 넣으면 C-11이 실패하는지 확인하고 되돌린다.

## 검증

- 각 브랜치: `plugins/network-interceptor/kmp`에서 `./gradlew ktlintFormat`(Kotlin을 고친 B·C) 뒤 `./gradlew check`.
- C: `git diff --stat develop -- '*/api/*'`가 비어 있다.
- B: 위 규칙별 위반 확인.
- A: 문서만이므로 `./gradlew check`는 CI 조건(`plugins/network-interceptor/` 아래 변경)과 상관없이 로컬에서 한 번 돌린다(`.editorconfig`가 ktlint 입력이다).

## 빌더에게 남기는 것

- A 문구의 정확한 표현(위 처리의 뜻을 지키는 범위에서).
- B-1의 이어짐 토큰 목록은 프로젝트 전체 스캔이 오탐 없이 통과하는 선에서 조정해도 된다. 줄이면 안 되는 것은 위반 예(`data class P(...)` 뒤 local function)를 잡는 것이다.
