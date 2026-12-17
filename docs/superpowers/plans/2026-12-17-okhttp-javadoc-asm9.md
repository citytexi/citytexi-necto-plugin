# javadoc 배선 공통화와 `:okhttp` ASM9 수정 구현 계획 (#57)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Android 단일 variant 배포 모듈(`:necto`, `:okhttp`, 앞으로 더할 모듈)이 루트 한 곳에서 빈 javadoc jar 설정을 받고, 배포하는 모든 모듈의 `check`가 javadoc 배선을 검증하게 한다.

**Architecture:** 루트 `kmp/build.gradle.kts`의 `subprojects {}`에서 `com.vanniktech.maven.publish` + `org.jetbrains.kotlin.android` + `com.android.library`가 모두 적용된 모듈에 `AndroidSingleVariantLibrary(publishJavadocJar = false)`와 `emptyJavadocJar`를 배선한다. vanniktech를 쓰는 모든 모듈에 `verifyJavadocPublication`을 등록해 `check`에 묶는다. `:necto`의 #31 블록은 지운다.

**Tech Stack:** Gradle 8.14.3, AGP 8.7.3, Kotlin 2.0.21, vanniktech 0.30.0.

**Spec:** `docs/superpowers/specs/2026-12-17-okhttp-javadoc-asm9-design.md`

## Global Constraints

- 고치는 파일: `plugins/network-interceptor/kmp/build.gradle.kts`, `plugins/network-interceptor/kmp/necto/build.gradle.kts`. `:okhttp`·`:core`·`:ktor` 빌드 스크립트와 `settings.gradle.kts`는 건드리지 않는다.
- 좌표, pom, aar, sources jar, `*.api`·`*.klib.api` 덤프가 바뀌지 않는다.
- ktlint·detekt 우회 금지.
- Gradle 명령은 `plugins/network-interceptor/kmp`에서 실행한다. 기준선은 scratchpad의 `baseline/`에 둔다.

## Review Focus

- KMP 모듈(`:core`, `:ktor`)이 `AndroidSingleVariantLibrary`로 설정되지 않는가(조건에 `kotlin.android`가 있어야 한다).
- `configure(...)`가 vanniktech 자동 설정보다 먼저 도는가. 늦으면 "value is final" 류 오류로 설정 단계에서 실패한다.
- 검증이 두 단언을 모두 갖는가. `:okhttp`의 지금 상태는 javadoc artifact 단언을 통과하므로 AGP 태스크 단언만이 잡는다.

---

### Task 1: 수정 전 기준선

- [ ] **Step 1:** `rm -rf ~/.m2/repository/io/github/citytexi/network-interceptor-*` 뒤 `./gradlew :core:publishToMavenLocal :ktor:publishToMavenLocal :necto:publishToMavenLocal`. 결과 디렉터리를 `baseline/m2/`로 복사한다.
- [ ] **Step 2:** `./gradlew :okhttp:generatePomFileForMavenPublication :okhttp:bundleReleaseAar :okhttp:sourceReleaseJar`. `okhttp/build/publications/maven/pom-default.xml`, `okhttp/build/outputs/aar/okhttp-release.aar`, `okhttp/build/intermediates/source_jar/release/release-sources.jar`를 `baseline/okhttp/`로 복사한다.

### Task 2: 검증 태스크를 루트로 옮기고 실패를 확인한다

**Files:** Modify `kmp/build.gradle.kts`, `kmp/necto/build.gradle.kts`

- [ ] **Step 1:** 루트 `subprojects {}`의 `plugins.withId("com.vanniktech.maven.publish")` 블록 안에 `verifyJavadocPublication`(group `verification`)을 등록하고 `check`에 묶는다. 단언 두 개:
  - 모든 `MavenPublication`에 classifier `javadoc` artifact가 있다. 없는 publication 이름을 메시지에 넣는다.
  - `tasks.names` 중 `javaDoc`으로 시작하고 `Generation`으로 끝나는 것이 없다. 있으면 이름과 #31·#57을 메시지에 넣는다.
  - 값은 `provider {}`로 감싸 `doLast`에서 읽는다.
- [ ] **Step 2:** `:necto/build.gradle.kts`에서 `verifyJavadocPublication`과 `check` 배선만 지운다(이름 충돌 방지).
- [ ] **Step 3:** `./gradlew verifyJavadocPublication --continue` → `:okhttp`만 AGP javadoc 태스크 단언(`javaDocReleaseGeneration`, #57이 든 메시지)으로 FAIL, 나머지 세 모듈은 성공.

### Task 3: 플랫폼 설정과 빈 jar를 루트로 옮긴다

- [ ] **Step 1:** 루트 `subprojects {}`에 `plugins.withId("com.vanniktech.maven.publish") { plugins.withId("org.jetbrains.kotlin.android") { plugins.withId("com.android.library") { ... } } }`를 두고 안에서:
  - `extensions.configure<MavenPublishBaseExtension> { configure(AndroidSingleVariantLibrary(variant = "release", sourcesJar = true, publishJavadocJar = false)) }`
  - `tasks.register<com.vanniktech.maven.publish.tasks.JavadocJar>("emptyJavadocJar") { archiveBaseName.set("${project.name}-emptyJavadocJar") }`
  - `extensions.configure<PublishingExtension> { publications.withType<MavenPublication>().configureEach { artifact(emptyJavadocJar) } }`
  - 주석: 이유(AGP Dokka 1.4.32, #31·#57), `kotlin.android` 조건의 이유(KMP 제외), #48에서 걷어낸다.
- [ ] **Step 2:** `:necto/build.gradle.kts`에서 `configure(...)` 줄과 주석, `emptyJavadocJar`, `publishing...artifact` 줄, `import com.vanniktech.maven.publish.AndroidSingleVariantLibrary`를 지운다.
- [ ] **Step 3:** `./gradlew verifyJavadocPublication --continue` → 네 모듈 PASS. `./gradlew :necto:tasks --all :okhttp:tasks --all | grep javaDoc` → 없음.
- [ ] **Step 4:** `./gradlew check -x klibApiCheck --dry-run | grep verifyJavadocPublication` → `:core`·`:ktor`·`:necto`·`:okhttp` 네 줄(CI 진입점의 `check` 그래프에 묶였는지 확인).
- [ ] **Step 5:** `git diff > <scratchpad>/task3.patch`로 Task 3 결과를 저장한다.

### Task 4: 산출물 확인

- [ ] **Step 1:** `rm -rf ~/.m2/repository/io/github/citytexi/network-interceptor-*` 뒤 `./gradlew publishToMavenLocal` → 성공.
- [ ] **Step 2:** `:core`·`:ktor`·`:necto`: `diff -r baseline/m2/<모듈> ~/.m2/...`에서 파일 목록, pom, `.module` 차이 없음. 바이너리(aar, jar, klib)는 `unzip -v`의 이름·CRC 비교.
- [ ] **Step 3:** `:okhttp`: pom `diff` 없음. aar·sources jar `unzip -v` 이름·CRC 같음. javadoc jar 엔트리가 `META-INF/`와 `META-INF/MANIFEST.MF`뿐. `:necto`도 같다.

### Task 5: 회귀 뮤테이션 (각각 되돌린다)

- [ ] M1: 루트의 `artifact(emptyJavadocJar)` 제거. `./gradlew :necto:check :okhttp:check -x klibApiCheck --continue`(CI와 같은 진입점) → 두 모듈 FAIL, 메시지 `publications [maven] have no javadoc artifact`.
- [ ] M2: `publishJavadocJar = true`. `./gradlew verifyJavadocPublication --continue` → 두 모듈 FAIL, 메시지 `AGP javadoc generation is enabled ([javaDocReleaseGeneration])`.
- [ ] M3: 플랫폼 설정 블록이 걸리지 않게 함(`kotlin.android` 조건을 없는 id로 바꿈). 같은 명령 → 두 모듈 FAIL, M2와 같은 메시지.
- [ ] M4: `:core`에 `configure(KotlinMultiplatform(javadocJar = JavadocJar.None()))`. `./gradlew :core:verifyJavadocPublication` → FAIL, 메시지에 `androidRelease, iosArm64, iosSimulatorArm64, kotlinMultiplatform`.
- [ ] M5: `:okhttp`에 `mavenPublishing { configure(AndroidSingleVariantLibrary(...)) }`. `./gradlew :okhttp:help` → 설정 단계에서 `The value for this property is final` FAIL.
- [ ] 되돌린 뒤 `git diff | diff - <scratchpad>/task3.patch`가 빈 결과인지 확인한다.

### Task 6: 전체 검증과 커밋

- [ ] `./gradlew check` 통과. `git status --short -- '*.api'` 비어 있음.
- [ ] 커밋: `fix: javadoc 배선을 루트로 모아 okhttp ASM9 실패를 없앤다 (#57)`.
