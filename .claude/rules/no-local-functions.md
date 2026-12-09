---
paths:
  - "plugins/**/*.kt"
  - "plugins/**/*.kts"
---

# 함수 안에 함수를 선언하지 않는다

- 이름 있는 `fun`을 다음 안에 선언하지 않는다(Kotlin local function).
  - 함수 본문
  - `init` 블록
  - 접근자(getter/setter)
  - 람다: Ktor `on(...) { }`, 코루틴 빌더, Gradle `subprojects { }` 같은 블록
- 파일 레벨 `private fun`이나 클래스의 `private` 멤버 함수로 빼고, 캡처하던 값은 파라미터로 넘긴다. 특정 타입을 리시버로 쓰면 그 타입의 `private` 확장 함수로 둔다.
- 이유: 긴 본문 속에 숨어 읽기 어렵고, 무엇을 캡처하는지가 시그니처에 드러나지 않는다. 따로 테스트하거나 재사용할 수도 없다.
- network-interceptor KMP 프로젝트에서는 빌드에서 [`LocalFunctionRulesTest`](../../plugins/network-interceptor/kmp/konsist/src/test/kotlin/io/github/citytexi/necto/networkinterceptor/konsist/LocalFunctionRulesTest.kt)가 막는다. 범위는 `.kt`와 `.kts` 전부(배포·테스트·빌드 스크립트 포함, `build/`와 숨은 폴더 제외)다.
- 대상이 아닌 것:
  - 클래스 본문의 멤버. companion, 로컬 클래스, object 식(`object : Painter() { override fun ... }`)의 멤버도 포함한다. 타입을 구현하는 선언이기 때문이다.
  - 익명 함수 `fun(x: Int) { }`. 람다처럼 식이다.
  - 람다 값 `val f = { }`. `fun` 선언이 아니다.
  - `.kts` 스크립트의 top-level 함수.
