# `:okhttp` javadoc 생성 실패 수정 설계 (#57)

상위 이슈: #2. 이 이슈가 막는 것: #16(Maven Central 배포). 같은 원인의 앞선 수정: #31(PR #49), 설계 [`2026-12-17-necto-javadoc-asm9-design.md`](2026-12-17-necto-javadoc-asm9-design.md).

## 원인

재현: develop(`a172793`)의 `plugins/network-interceptor/kmp`에서 `./gradlew :okhttp:publishToMavenLocal`을 돌리면 다음처럼 실패한다. 확인했다.

```
Execution failed for task ':okhttp:javaDocReleaseGeneration'.
java.lang.UnsupportedOperationException: PermittedSubclasses requires ASM9
```

원인 사슬은 #31과 같다. `:okhttp`는 `com.android.library`와 `kotlin.android`를 쓰고 `mavenPublishing {}`에서 플랫폼을 정하지 않는다. 그래서 vanniktech 0.30.0의 자동 설정이 `AndroidSingleVariantLibrary(publishJavadocJar = true)`를 고른다. AGP `withJavadocJar()`가 만드는 `javaDocReleaseGeneration`은 AGP jar에 박힌 Dokka 1.4.32를 쓰고, 이 Dokka의 ASM은 classpath에 있는 sealed 클래스(`PermittedSubclasses`, 예: `:core`가 `api`로 끌어오는 necto-core 0.3.2)를 읽지 못한다.

#31의 수정(빈 javadoc jar, AGP javadoc 끔, `verifyJavadocPublication`)은 `:necto/build.gradle.kts`에만 있다. #54(#5)가 같은 때 `:okhttp`를 더해 이 배선을 받지 못했다. CI는 publish를 돌리지 않고, 회귀 검사도 `:necto`에만 묶여 있어 잡지 못했다.

즉 근본 원인은 "배선이 모듈마다 손으로 붙여야 하는 것"이다. 새 Android 단일 variant 모듈은 아무것도 안 하면 다시 같은 실패를 낸다.

## 수정안 비교

배포 방식(빈 javadoc jar)은 #31의 결정 B를 그대로 따른다. 여기서 정할 것은 배선의 위치다.

| 안 | 내용 | 정확성 | 안정성 | 확장성 |
|---|---|---|---|---|
| A | `:necto`의 블록을 `:okhttp`에 복사한다 | 두 모듈은 고쳐진다 | 두 사본이 따로 바뀔 수 있다 | 새 모듈은 다시 손으로 복사해야 한다. 잊으면 이번처럼 publish에서만 터지고 CI는 못 잡는다. #48에서 걷을 곳이 모듈 수만큼 늘어난다 |
| **B (채택)** | 루트 `kmp/build.gradle.kts`의 `subprojects {}`에 둔다. Android 단일 variant 모듈(`com.android.library` + `kotlin.android` + vanniktech)이면 플랫폼을 빈 javadoc 방식으로 정하고, vanniktech를 쓰는 모든 모듈의 `check`에 검증을 묶는다 | 조건에 맞는 모듈은 빠짐없이 같은 설정을 받는다 | 한 곳만 있다. 모듈이 플랫폼을 따로 `configure`하면 vanniktech가 값을 final로 막아 설정 단계에서 바로 실패하므로 두 설정이 조용히 섞이지 않는다 | 새 모듈은 플러그인만 적용하면 된다. 검증은 KMP 모듈까지 덮는다. #48에서 블록 하나를 지운다 |
| C | `build-logic` 포함 빌드에 convention plugin을 만든다 | B와 같다 | B와 같다 | 새 모듈이 convention plugin id를 적용해야 받는다. 잊으면 A와 같은 구멍이 남는다. 지금 ktlint·detekt·publish 공통 설정은 모두 루트 `subprojects {}`에 있어 한 곳만 build-logic로 옮기면 공통 설정이 두 곳에 나뉜다 |

B를 고른다. 이 프로젝트의 공통 빌드 설정(ktlint, detekt, detekt type resolution, vanniktech pom·Central·서명)은 이미 루트 `subprojects {}`에 "present and future module" 규칙으로 모여 있다. 같은 자리에 두면 새 모듈이 따로 무엇을 적용하지 않아도 받는다(C와 다른 점). 나중에 공통 설정을 convention plugin으로 옮길 때는 이 블록도 함께 옮기면 된다.

## 설계

루트 `kmp/build.gradle.kts`의 `subprojects {}` 안, 기존 `plugins.withId("com.vanniktech.maven.publish")` 블록 옆에 다음을 둔다. 주석에 #31·#57과 "#48에서 걷어낸다"를 적는다.

1. **플랫폼 설정**: `plugins.withId("com.vanniktech.maven.publish")` → `plugins.withId("org.jetbrains.kotlin.android")` → `plugins.withId("com.android.library")` 안에서 `configure(AndroidSingleVariantLibrary(variant = "release", sourcesJar = true, publishJavadocJar = false))`를 부른다.
   - `kotlin.android`를 조건에 넣는 이유: `:core`·`:ktor`는 `kotlin.multiplatform`과 `com.android.library`를 함께 쓴다. vanniktech는 이 조합을 `KotlinMultiplatform`으로 설정해야 한다. `kotlin.android`는 `kotlin.multiplatform`과 함께 쓸 수 없으므로, 셋이 다 있으면 Android 단일 variant 모듈이다.
   - `withId`는 적용 순서와 상관없이 셋이 모두 적용된 순간 한 번 돈다. 이 시점은 `plugins {}` 적용 중이라, vanniktech의 자동 설정(AGP `finalizeDsl`·`afterEvaluate`, 플랫폼이 이미 있으면 건너뜀)보다 앞선다.
   - `variant`(`ANDROID_VARIANT_TO_PUBLISH` 속성, 없으면 `"release"`), `sourcesJar = true`는 vanniktech 자동 설정의 값과 같다. 바뀌는 값은 `publishJavadocJar` 하나다.
2. **빈 javadoc jar**: 같은 조건 안에서 `com.vanniktech.maven.publish.tasks.JavadocJar` 태스크 `emptyJavadocJar`(`archiveBaseName = "<project.name>-emptyJavadocJar"`)를 등록하고 `MavenPublication`마다 `artifact(...)`로 붙인다. #31과 같은 방식이다.
3. **검증 태스크**: `plugins.withId("com.vanniktech.maven.publish")` 안에서(즉 배포하는 모든 모듈) `verifyJavadocPublication`을 등록하고 `check`에 묶는다. 실행 때 다음을 단언한다.
   - 모든 `MavenPublication`의 artifacts에 classifier `javadoc`이 있다. 없으면 그 publication 이름을 메시지에 넣어 실패한다.
   - 이름이 `javaDoc`으로 시작하고 `Generation`으로 끝나는 태스크(AGP `JavaDocGenerationTask`)가 없다. 있으면 실패한다.
   - 값은 `provider {}`로 감싸 `doLast`에서 읽는다. publication과 AGP 태스크가 다 만들어진 뒤에 읽기 위해서다.
   - 두 단언이 모두 필요하다. develop에서 init 스크립트로 확인한 결과, AGP javadoc을 쓰는 지금의 `:okhttp`도 `maven` publication artifacts에 classifier `javadoc`이 있다. 그래서 `:okhttp`의 회귀는 두 번째 단언(AGP 태스크)만 잡는다. 반대로 `:necto`에서 `artifact(...)`만 빠지는 회귀는 첫 번째 단언만 잡는다.
   - KMP 모듈(`:core`, `:ktor`)은 그대로 통과한다. 같은 init 스크립트로 develop에서 확인했다. `androidRelease`, `iosArm64`, `iosSimulatorArm64`, `kotlinMultiplatform` publication 모두 javadoc artifact가 있고(vanniktech 자동 설정의 빈 jar), `javaDoc*` 태스크가 없다.
4. `:necto/build.gradle.kts`에서 #31 블록(`configure(...)`, `emptyJavadocJar`, `verifyJavadocPublication`, `check` 배선)과 쓰지 않게 되는 `import`를 지운다. `coordinates`·`pom`은 남긴다. `:okhttp/build.gradle.kts`는 바꾸지 않는다.

## 목표

- `./gradlew publishToMavenLocal`(`:core`, `:ktor`, `:necto`, `:okhttp`)이 성공한다. `:necto`·`:okhttp` 로컬 배포본에 `-javadoc.jar`가 있고, 엔트리는 `META-INF/`와 `META-INF/MANIFEST.MF`뿐이다.
- `:necto`·`:okhttp`에 `javaDocReleaseGeneration` 태스크가 없다.
- 배포하는 네 모듈의 `check`에 `verifyJavadocPublication`이 묶인다. CI는 `check`만 돌리므로 배선이 빠지면 CI가 실패한다.
- `./gradlew check`가 통과한다. `*/api/*.api`, `*.klib.api` 덤프에 diff가 없다.
- `:necto`의 pom·aar·sources jar가 수정 전과 같다(설정이 루트로 옮겨졌을 뿐이다). `:okhttp`의 pom·aar·sources jar도 javadoc을 뺀 수정 전 산출물과 같다.

## 비목표

- 실제 API 문서(Dokka). #48(Gradle 9, vanniktech 0.36+)에서 `JavadocJar.Dokka`로 들인다. 그때 이 블록을 지운다.
- convention plugin(`build-logic`) 도입. 공통 설정 전체를 옮길 때 함께 한다.
- `com.android.kotlin.multiplatform.library` 대응. 루트가 이미 이 플러그인을 막고 있다.

## 반목표 (통과해도 실패인 것)

- 새 Android 단일 variant 모듈이 모듈 스크립트에 무엇을 더해야만 javadoc 설정이나 검증을 받는 구조.
- KMP 모듈이 `AndroidSingleVariantLibrary`로 설정되는 것(`:core`·`:ktor` 좌표·publication이 바뀐다).
- ktlint·detekt 우회.

## 검증

1. 수정 전 재현: `./gradlew :okhttp:publishToMavenLocal`이 `PermittedSubclasses requires ASM9`로 실패한다. 확인했다.
2. 수정 전 기준선: `:core`·`:ktor`·`:necto`는 `publishToMavenLocal` 결과(`~/.m2`의 파일 목록, pom, `.module`, aar·klib·jar)를, `:okhttp`는 `generatePomFileForMavenPublication`, `bundleReleaseAar`, `sourceReleaseJar` 결과를 작업 밖에 복사해 둔다.
3. 수정 후:
   - `./gradlew publishToMavenLocal`이 성공한다. 네 모듈의 javadoc jar가 `~/.m2`에 있다. `:necto`·`:okhttp` javadoc jar는 `unzip -l` 엔트리가 `META-INF/`와 `META-INF/MANIFEST.MF`뿐이다.
   - `:core`·`:ktor`: `~/.m2`의 파일 목록, pom, `.module`이 기준선과 `diff`가 없다. KMP 모듈이 단일 variant로 잘못 설정되면 여기서 드러난다(`verifyJavadocPublication`은 이 경우를 잡지 못한다).
   - `:necto`·`:okhttp` pom은 기준선과 `diff`가 없다. aar·sources jar는 `unzip -v`의 엔트리 이름과 CRC가 같다. `:necto`는 `.module`도 `diff`가 없다.
   - `./gradlew :necto:tasks --all`, `:okhttp:tasks --all`에 `javaDocReleaseGeneration`이 없다.
   - `./gradlew check` 통과, `git diff --stat -- '*.api'` 비어 있음.
4. 회귀 뮤테이션. 일회성 수동 확인이다(각각 확인 뒤 되돌린다). 지속되는 보호는 `check`에 묶인 `verifyJavadocPublication`뿐이고, CI(`.github/workflows/kmp.yml`)의 `./gradlew check -x klibApiCheck`가 네 모듈에서 이 태스크를 돌린다.
   - 루트에서 `artifact(emptyJavadocJar)` 줄을 지우면 `:necto`·`:okhttp`의 `verifyJavadocPublication`이 실패한다.
   - `publishJavadocJar = true`로 바꾸면 두 모듈의 검증이 AGP javadoc 태스크로 실패한다.
   - 플랫폼 설정 블록 전체를 지우면(지금 `:okhttp` 상태) `:okhttp:verifyJavadocPublication`이 실패한다.
   - `:core/build.gradle.kts`의 플랫폼을 `KotlinMultiplatform(javadocJar = JavadocJar.None())`로 바꾸면 `:core:verifyJavadocPublication`이 실패한다.
5. Central 검증 통과는 #16의 첫 배포에서 확인한다.
