# Konsist 테스트 리뷰 후속 정리 설계

이슈: #27의 (B) Konsist 영역 (상위 #17). 대상: `plugins/network-interceptor/kmp/konsist/`만. 문서·설정(`citytexi/issue-27-docs`)과 core·ktor·necto 코드(`citytexi/issue-27-code`)는 다른 PR이 맡는다.

## 의도

#28과 #33 리뷰에서 넘긴 Konsist 테스트 지적을 고친다. 두 건은 규칙 3(로컬 함수 금지) 텍스트 스캐너가 위반을 **조용히 놓치는** 버그다. 나머지는 메시지 일관성, 빈 스코프의 원인 없는 예외, 경계 테스트 누락이다.

판단 기준은 안정성과 확장성이다.

- 안정성: 규칙이 실제 위반을 놓치지 않는다. 고친 뒤에도 기존에 잡던 위반은 계속 잡는다. 규칙을 약화하거나 지우지 않는다.
- 확장성: 규칙을 더할 때 같은 경로 형식·같은 스코프 가드를 그대로 쓰면 된다.

## 현재 상태

`LocalFunctionRulesTest.kt`의 텍스트 스캐너는 `{`마다 `blockHeader`로 헤더를 거꾸로 읽어 `class`·`object`·`interface`가 있으면 클래스 본문으로 본다.

1. **헤더가 줄바꿈을 넘는다.** `blockHeader`는 깊이 0의 `(`·`[`·`{`·`}`·`;`에서만 멈춘다. 그래서

   ```kotlin
   fun top() {
       data class P(val x: Int)
       list.forEach { fun f() = 1 }
   }
   ```

   에서 `forEach {`의 헤더가 앞줄 `data class P(...)`까지 올라가 클래스 본문으로 판정되고 `f`를 놓친다.
2. **중첩 제네릭 이름.** `NAMED_FUN`의 타입 매개변수 부분 `<[^>]*>`가 첫 `>`에서 끝나, `fun <T : Comparable<T>> foo(`의 이름을 `> foo`로 읽는다. 이름이 틀리면 Konsist 멤버 목록과 맞춰 걸러내는 `withoutMembers`가 멤버를 못 지워 거짓 위반이 되거나, 로컬 함수 보고 이름이 틀린다.
3. **경로 형식이 규칙마다 다르다.** 규칙 3은 `core/src/...`(앞 `/` 없음), 나머지(`InternalVisibilityRulesTest`, `ModuleImportRulesTest`, `OneTypePerFileRulesTest`)는 Konsist `projectPath` 그대로 `/core/src/...`.
4. **빈 스코프.** `projectRoot()`가 `projectFiles().first()`라 스코프가 비면 원인 없는 `NoSuchElementException`이 난다(테스트는 실패하므로 조용히 통과하지는 않는다).
5. **타입 0개 경계.** `OneTypePerFileRulesTest`의 개수 검사(`>= 2`)와 이름 검사에 top-level 타입이 하나도 없는 파일의 테스트가 없다.

## 목표

- 1·2를 재현하는 테스트를 먼저 쓰고(실패 확인) 스캐너를 고친다.
- 위반 메시지 경로를 모든 규칙에서 하나의 형식으로 맞춘다.
- 스코프가 비면 원인을 적은 예외로 실패한다.
- 타입 0개 픽스처와 테스트를 더한다.
- 규칙별로 일부러 위반을 넣어 실패하는 것을 다시 확인한다(위반은 커밋하지 않는다).

## 하지 않는 것

- 규칙 1의 범위(import 없이 정규화된 이름 참조) 판단. 문서·설정 PR(`citytexi/issue-27-docs`) 몫이다.
- `.claude/rules/`, `CLAUDE.md`, 빌드 설정, core·ktor·necto 코드.
- `@file:JvmName` 예외 판단(#33에서 "판단만"으로 넘긴 것, 지금 해당 파일 없음). 이번 범위 밖으로 둔다.

## 실패로 보는 것

- 고친 스캐너가 기존 테스트의 위반(`inBody`, `inLambda`, `inObjectMember`, `afterQuote`)이나 멤버 제외를 깨는 것.
- 여러 줄 클래스 헤더(ktlint 형식의 `) : Base(),\n    Other {`, `where` 절, 다음 줄 `{`)를 코드 블록으로 잘못 봐 멤버를 위반으로 보고하는 것.

## 접근

### 1. 블록 헤더의 줄바꿈

- **안 1 (채택): 깊이 0 줄바꿈에서 멈추되, 이어지는 줄이면 넘어간다.** 거꾸로 읽다 깊이 0에서 `\n`을 만나면 다음 중 하나일 때만 계속 읽는다.
  - 앞줄(공백을 뺀 끝)이 식을 끝낼 수 없는 기호로 끝난다: `,` `:` `=` `.` `<` `->` `&&` `||`
  - 줄바꿈 뒤부터 `{` 앞까지의 텍스트가 비었거나(`{`가 다음 줄에 있음) `:` `,` `.` `?.` `where`로 시작한다.

  Kotlin 문법에서 괄호 밖 줄바꿈은 문장을 끝내고, 위 경우만 문장이 이어진다. 잘못 판정할 때의 방향도 안전하다. 클래스 본문을 코드 블록으로 잘못 보면 그 안의 함수는 Konsist가 멤버로 알고 있어 `withoutMembers`가 지우거나, 지우지 못하면 빌드가 **실패**한다(드러난다). 반대로 코드 블록을 클래스 본문으로 보면 조용히 놓친다. 안 1은 놓치는 쪽을 줄인다.
- 안 2: 클래스 본문을 Konsist 선언의 텍스트 범위로 정한다. 정확하지만 Konsist는 object 식(`object : Painter() { }`)을 선언으로 주지 않아, object 식 멤버를 위반으로 보게 된다. 텍스트 판정이 어차피 필요하므로 버린다.
- 안 3: 줄바꿈에서 무조건 멈춘다. 여러 줄 클래스 헤더(`) : Base(),\n    Other {`)를 코드 블록으로 봐서, object 식이면 거짓 위반으로 빌드가 깨진다. 버린다.

### 2. 중첩 제네릭 이름

- **채택: 정규식 대신 `fun` 뒤를 직접 읽는다.** `\bfun\b`를 찾은 뒤 공백을 건너뛰고, `<`이면 짝이 맞는 `>`까지(깊이 셈) 건너뛴 다음, 기존 이름 패턴(`interface` 제외, 리시버 포함 `[\w.`<>?, ]+?\s*\(`)을 그 위치에 고정해 맞춘다. 이름은 지금처럼 마지막 `.` 뒤다. 중첩 깊이에 제한이 없다.
- 버린 안: 정규식에 2~3단 중첩을 펼쳐 넣는다. 깊이 제한이 남고 읽기 어렵다.
- 스캔(`scanLocalFunctions`)과 Konsist 선언 위치(`declarationSite`)가 같은 함수를 쓴다.

### 3. 경로 형식

- **채택: 앞 `/` 없는 프로젝트 상대 경로(`core/src/...`).** `ProjectScope.kt`에 `KoFileDeclaration.relativePath`(= `projectPath.trimStart('/')`)를 두고 모든 위반 메시지가 쓴다. `projectSourceFiles()`와 규칙 3이 이미 이 형식이고, kmp 프로젝트 루트에서 그대로 열 수 있다. 새 규칙도 이 속성만 쓰면 된다. 위반 한 줄은 `violation(file, detail)` = `"${file.relativePath}: $detail"` 한 함수로 만들고, 모든 규칙(`InternalVisibilityRulesTest`, `ModuleImportRulesTest`, `OneTypePerFileRulesTest`)이 이 함수를 쓴다. 규칙 3은 Konsist 파일이 아닌 텍스트 경로를 쓰므로 이미 같은 형식이다.

### 4. 빈 스코프

- **채택:** `projectRoot(files: List<KoFileDeclaration> = projectFiles())`로 바꾸고 비었으면 `error("Konsist found no Kotlin files under the project, scope is wrong")`. 빈 목록 테스트로 메시지를 확인한다.

### 5. 타입 0개 경계

- **채택:** 픽스처 `konsist/src/fixture/kotlin/onetypeperfile/NoTypes.kt`(top-level 함수·속성만, private 타입 하나)를 더하고 `topLevelTypes`가 비고 `typeCountViolation`·`fileNameViolation`이 null임을 확인한다.

## 검증

- 1·2·4의 새 테스트는 고치기 전에 실패하고 고친 뒤 통과한다. 5(타입 0개)는 지금 코드도 통과하는 경계 회귀 테스트다(`>= 2`, `singleOrNull()`).
- 규칙 3 인라인 소스 테스트(`text scan flags local functions only`)에 형태별 사례를 더한다.
  - 계속 잡혀야 하는 것: 앞줄이 본문 없는 `data class P(val x: Int)`인 `list.forEach { fun f() = 1 }`의 `f`, 중첩 제네릭 로컬 함수 `fun <T : Comparable<T>> nested(` (이름 `nested`).
  - 잡히면 안 되는 것(클래스 본문으로 판정): object 식 `object : Painter(),\n    Other {`, `class C<T>\n    where T : Any {`, `{`가 다음 줄에 있는 `class D(val x: Int)\n{`, 위 각 본문의 `fun`.
- 2의 이름 파서는 스캔과 `declarationSite`가 같이 쓰므로 파서 함수 단위 테스트로 고정한다(중첩 제네릭, 제네릭 리시버 `Map<K, List<V>>.foo`, `fun interface`·`fun(` 제외). 멤버 거짓 위반 경로(스캔이 코드 블록에서 잡은 `fun`을 Konsist 멤버 이름과 맞추는 것)는 Konsist가 멤버로 아는 함수가 스캔에서 코드 블록에 놓일 때만 생기고, 두 쪽 이름이 이 파서 하나에서 나오지 않으므로(Konsist는 자기 `name`) 파서가 `foo`를 돌려주는 것으로 막힌다.
- 경로 형식: `violation()` 단위 테스트, 그리고 픽스처 결과 `typeCountViolation(fixture("CountFixture.kt"))`, `fileNameViolation(fixture("NameNoCallables.kt"))`가 `konsist/src/fixture/`로 시작함을 단정한다.
- 빈 스코프: `projectRoot(emptyList())`가 원인 메시지를 담은 `IllegalStateException`을 던짐을 단정한다.
- 프로젝트 소스에 1·2 형태의 로컬 함수를 임시로 넣어 `:konsist:test`가 실패하는지 보고, 다른 규칙에도 임시 위반을 넣어 메시지 경로가 `core/...` 형식인지 본 뒤 되돌린다(커밋하지 않는다).
- `plugins/network-interceptor/kmp`에서 `./gradlew ktlintFormat`, `./gradlew check` 통과.

## 빌더 몫

- 위 연속 기호 목록은 최소 집합이다. 구현 중 실제 소스에서 거짓 위반이 나오면 목록에 더한다(놓치는 쪽으로 넓히지 않는다).
