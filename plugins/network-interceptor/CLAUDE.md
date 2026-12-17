# network-interceptor

앱의 HTTP 호출을 Necto 패널에서 목킹하고, 값을 바꾸고, 중단점으로 멈추는 device 플러그인이다. 이 폴더의 파일을 읽거나 고칠 때 이 지침이 붙는다.

- 플러그인 `id`: `com.citytexi.network-interceptor`. 바꾸지 않는다. 바꾸면 업데이트가 아니라 다른 플러그인이 되어 설치한 사용자의 권한 승인이 이어지지 않는다.
- 사용법(앱에 붙이는 방법, Ktor 플러그인의 알려진 한계): 저장소 루트 [`README.md`](../../README.md)

## 계약

| 무엇 | 어디 |
|---|---|
| 동작과 입출력의 기준 문서 | [`contract.md`](contract.md) |
| 입출력 스키마와 manifest 내용의 원본 | [`contract/schemas.mjs`](contract/schemas.mjs) |
| 생성된 패널 manifest | [`panel/manifest.json`](panel/manifest.json) |
| 설계 배경 | [`docs/superpowers/specs/2026-12-08-network-interceptor-contract-design.md`](../../docs/superpowers/specs/2026-12-08-network-interceptor-contract-design.md) |

- `panel/manifest.json`은 손으로 고치지 않는다. `contract/schemas.mjs`를 고친 뒤 저장소 루트에서 `node plugins/network-interceptor/contract/build-manifest.mjs`로 다시 만든다. `--check`를 붙이면 쓰지 않고 차이만 본다.
- 계약은 배포 뒤 기존 필드의 이름·타입·뜻을 바꾸지 않고 더하기만 한다. 허용되는 추가 방법은 `contract.md` 1절 "더하기만 한다"에 있다.
- 계약 테스트는 저장소 루트에서 `npm test`로 돌린다.

## 버전

버전을 읽는 쪽의 단일 출처는 `panel/manifest.json`의 `version`이다. 값의 원본은 `contract/schemas.mjs`다. 버전을 올릴 때는 `contract/schemas.mjs`의 `buildManifest()`에서 값을 고치고 manifest를 다시 만든다. `panel/manifest.json`은 생성 결과이고 손으로 고치지 않는다. 다른 곳은 값을 읽기만 한다. KMP 라이브러리(`kmp/build.gradle.kts`)는 생성된 `panel/manifest.json`의 `version`을 읽어 Maven 버전으로 쓰므로 Gradle 쪽에 버전을 따로 적지 않는다.

## KMP 라이브러리

[`kmp/`](kmp/)는 저장소 루트와 별개인 독립 Gradle 프로젝트다. Gradle 명령은 `plugins/network-interceptor/kmp`에서 실행한다.

| 모듈 | 좌표 | 내용 |
|---|---|---|
| `:core` | `io.github.citytexi:network-interceptor-core` | 규칙 엔진. `ktor`·`necto`를 모른다 |
| `:ktor` | `io.github.citytexi:network-interceptor-ktor` | Ktor `HttpClient` 플러그인 |
| `:necto` | `io.github.citytexi:network-interceptor-necto` | Necto 등록과 패널. Android 전용 |
| `:okhttp` | `io.github.citytexi:network-interceptor-okhttp` | OkHttp application `Interceptor`. Android 전용 |

- 검증: `./gradlew check`. CI(`.github/workflows/kmp.yml`)는 `plugins/network-interceptor/` 아래가 바뀐 PR과 `develop`·`main` 푸시에서 같은 `check`와 Ktor 하한 버전 테스트를 돌린다. 계약 문서나 이 파일만 고쳐도 돈다.
- 공개 API 덤프(JVM은 `<모듈>/api/<모듈>.api`, iOS는 `<모듈>/api/<모듈>.klib.api`)를 `./gradlew check`의 `apiCheck`가 비교한다. 공개 API를 바꾸면 `./gradlew apiDump`를 돌려 덤프 diff를 같은 PR에 커밋한다. 배포하지 않는 모듈을 더하면 `kmp/build.gradle.kts`의 `apiValidation.ignoredProjects`에 넣는다.
- `./gradlew apiDump`는 macOS에서 돌린다. iOS klib을 빌드할 수 없는 호스트에서는 klib 덤프를 추론해 만들기 때문에 바뀐 부분을 놓칠 수 있고, 그러면 CI(macOS)의 `apiCheck`가 실패한다.
- Android 전용 모듈은 `android.library`를 `kotlin.android`보다 먼저 적용한다. 순서가 바뀌면 BCV가 설정 단계에서 `Future was not completed yet`로 실패한다. 예시는 `kmp/necto/build.gradle.kts`다.
- 설계 배경: [`docs/superpowers/specs/2026-12-08-network-interceptor-kmp-core-design.md`](../../docs/superpowers/specs/2026-12-08-network-interceptor-kmp-core-design.md)
