---
paths:
  - "plugins/**/src/main/**/*.kt"
  - "plugins/**/src/*Main/**/*.kt"
---

# 파일당 top-level 타입 하나

- 파일 하나에 `private`이 아닌 top-level `class`·`interface`·`object`를 하나만 둔다. 파일 이름은 그 선언 이름과 맞춘다. 단, `private`이 아닌 top-level 함수·프로퍼티(`internal`, `expect` 포함)가 남은 파일은 이름을 바꾸지 않는다(facade 이름이 파일 이름에서 나온다). 이때는 파일 이름이 남은 타입 이름과 달라도 된다.
- Konsist `OneTypePerFileRulesTest`(`plugins/network-interceptor/kmp/konsist`)가 개수와 파일 이름을 빌드에서 확인한다. 이름 예외는 `private`이 아닌 top-level 함수·프로퍼티(`internal`, `expect` 포함)가 남은 파일에 준다. 둘 다 facade 클래스를 만들기 때문이다.
- 예외: 중첩 선언(sealed 하위 타입, companion object), 그 파일 안에서만 쓰는 `private` 헬퍼.
- 타입을 다른 파일로 옮길 때 `public`·`@PublishedApi` top-level 함수와 프로퍼티는 원래 파일에 둔다. 옮기면 JVM facade 클래스(`XxxKt`)가 바뀌어 배포된 바이너리 호환이 깨진다. 옮기는 타입만 쓰는 `private` 헬퍼는 타입과 함께 옮긴다.
- 타입을 모두 옮겨 top-level 함수·프로퍼티만 남은 파일은 이름을 그대로 둔다. 개수·이름 검사 대상이 아니다.
- 공개 top-level 함수·프로퍼티(`@PublishedApi internal` 포함)가 있는 파일은 `@file:JvmName("<파일 이름>Kt")`로 JVM facade 이름을 고정한다. 값은 컴파일러 기본 이름과 같게 둔다(`Foo.kt`는 `FooKt`, `Foo.ios.kt`는 `Foo_iosKt`). `commonMain`에서는 `@file:kotlin.jvm.JvmName`으로 쓴다. 이유: 파일을 옮기거나 이름을 바꿔도 Java·바이너리 호출자가 쓰는 facade가 그대로다. 값을 기본 이름과 같게 두는 것은 Kotlin/Native가 Swift 클래스 이름을 파일 이름(`FooKt`)에서 만들어, 두 플랫폼 이름을 맞추기 위해서다. 이 어노테이션은 iOS 이름을 고정하지 않으므로 위의 "파일 이름을 바꾸지 않는다"는 그대로 지킨다. Konsist `FacadeNameRulesTest`가 빌드에서 확인한다.
- 범위는 배포되는 소스셋(`main`, `commonMain`·`androidMain`·`iosMain` 같은 `*Main`)이다. 테스트 소스셋은 대상이 아니다.
