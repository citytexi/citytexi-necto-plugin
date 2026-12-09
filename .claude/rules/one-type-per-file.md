---
paths:
  - "plugins/**/src/main/**/*.kt"
  - "plugins/**/src/*Main/**/*.kt"
---

# 파일당 top-level 타입 하나

- 파일 하나에 `private`이 아닌 top-level `class`·`interface`·`object`를 하나만 둔다. 파일 이름은 그 선언 이름과 맞춘다.
- 예외: 중첩 선언(sealed 하위 타입, companion object), 그 파일 안에서만 쓰는 `private` 헬퍼.
- 타입을 다른 파일로 옮길 때 top-level 함수는 옮기지 않는다. 옮기면 JVM facade 클래스(`XxxKt`)가 바뀌어 배포된 바이너리 호환이 깨진다.
- 범위는 배포되는 소스셋(`main`, `commonMain`·`androidMain`·`iosMain` 같은 `*Main`)이다. 테스트 소스셋은 대상이 아니다.
- 기존 위반을 나누는 일은 #23에서 한다. 다른 작업에서 그 파일을 고치더라도 분할을 그 PR 범위로 끌어오지 않는다.
