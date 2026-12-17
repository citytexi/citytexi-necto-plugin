---
paths:
  - "plugins/**/kmp/**"
---

# KMP 라이브러리 규칙

- KMP 라이브러리는 `plugins/<이름>/kmp/` 아래 독립 Gradle 프로젝트로 둔다. 이 규칙의 `paths`가 이 폴더 관례에 기댄다.
- `commonMain`에 플랫폼 전용 API와 라이브러리(예: `java.*`, `android.*`, `platform.*`)를 쓰지 않는다. 플랫폼 차이는 `expect`/`actual`로 둔다. 이유: `commonMain`은 모든 타깃이 공유한다.
- 공개 API(시그니처, 이름, 가시성)를 바꾸면 하위 호환을 확인하고 PR 본문에 적는다. 이유: 배포된 라이브러리를 쓰는 앱이 깨진다. `./gradlew apiDump`(macOS)로 덤프를 갱신하고 덤프 diff를 같은 PR에 커밋한다. 방법은 [플러그인 `CLAUDE.md`](../../plugins/network-interceptor/CLAUDE.md)를 본다.
- 배포하는 라이브러리 모듈(`:core`, `:ktor`, `:necto`, `:okhttp`. 테스트 전용 `:konsist`는 빼고)에는 `explicitApi()`를 켜고, 공개 선언은 가시성을 적는다.
- network-interceptor KMP 프로젝트에서는 모듈 경계와 internal 패키지 비공개를 빌드에서 `ModuleImportRulesTest`·`InternalVisibilityRulesTest`가 막는다(둘 다 [konsist 테스트 폴더](../../plugins/network-interceptor/kmp/konsist/src/test/kotlin/io/github/citytexi/necto/networkinterceptor/konsist/)). 경계가 무엇인지는 [플러그인 `CLAUDE.md`](../../plugins/network-interceptor/CLAUDE.md)의 모듈 표를 본다.
- 새 KMP 프로젝트를 더하면 같은 Konsist 검사(`:konsist` 모듈)를 갖춘다.
- 끝내기 전에 그 KMP 프로젝트 폴더에서 `./gradlew check`를 돌린다. 포맷 오류는 `./gradlew ktlintFormat`으로 고친다. 포맷 기준은 [`.editorconfig`](../../.editorconfig)다.
- `konsist/src/fixture/`는 일부러 위반을 담은 픽스처다. 고치지 않는다.
