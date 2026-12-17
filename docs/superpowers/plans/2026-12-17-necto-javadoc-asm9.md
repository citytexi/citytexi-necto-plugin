# `:necto` 빈 javadoc jar 전환 구현 계획 (#31)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `:necto`가 AGP javadoc 생성(Dokka 1.4.32) 대신 빈 javadoc jar를 배포해 `publishToMavenLocal`이 성공하게 한다.

**Architecture:** vanniktech 자동 설정 대신 `AndroidSingleVariantLibrary(publishJavadocJar = false)`를 명시하고, vanniktech 공개 태스크 타입 `com.vanniktech.maven.publish.tasks.JavadocJar`로 만든 빈 jar를 `maven` publication에 붙인다. 검증 태스크 `verifyJavadocPublication`을 `check`에 묶어 CI가 배선 회귀를 잡게 한다.

**Tech Stack:** Gradle 8.14.3, AGP 8.7.3, Kotlin 2.0.21, vanniktech gradle-maven-publish-plugin 0.30.0.

**Spec:** `docs/superpowers/specs/2026-12-17-necto-javadoc-asm9-design.md`

## Global Constraints

- 고치는 파일은 `plugins/network-interceptor/kmp/necto/build.gradle.kts` 하나다. `settings.gradle.kts`, `:core`·`:ktor` 빌드 스크립트는 건드리지 않는다.
- 좌표 `io.github.citytexi:network-interceptor-necto`, aar, sources jar, pom이 바뀌지 않는다. `necto/api/necto.api`도 바뀌지 않는다.
- ktlint·detekt 우회 금지(`@Suppress`, baseline, 규칙 비활성화).
- Gradle 명령은 `plugins/network-interceptor/kmp`에서 실행한다.

## Review Focus

- `publishJavadocJar`가 다시 `true`가 되는 경우. 이때는 `verifyJavadocPublication`이 `javaDocReleaseGeneration` 존재로 실패해야 한다(Task 1 Step 6).
- `artifact(...)` 배선이 빠지는 경우. 이때는 `verifyJavadocPublication`이 javadoc classifier 없음으로 실패해야 한다(Task 1 Step 6).
- 서명 배포(`-PsignRelease`). `signAllPublications()`는 publication의 모든 artifact를 서명하므로 붙인 jar도 `.asc`가 생겨야 한다. 이 동작은 서명 키가 필요해 이 계획에서 실행하지 않는다. #16에서 확인한다.
- javadoc jar 파일 이름. 로컬 배포 경로는 `network-interceptor-necto-<버전>-javadoc.jar`여야 한다(Task 1 Step 5).

---

### Task 1: `:necto` 빈 javadoc jar와 검증 태스크

**Files:**
- Modify: `plugins/network-interceptor/kmp/necto/build.gradle.kts`

**Interfaces:**
- Produces: 태스크 `:necto:emptyJavadocJar`(`com.vanniktech.maven.publish.tasks.JavadocJar`), 태스크 `:necto:verifyJavadocPublication`(`check`가 의존).

- [ ] **Step 1: 실패하는 검증 태스크를 쓴다**

`necto/build.gradle.kts` 끝에 `verifyJavadocPublication`을 등록하고 `tasks.named("check") { dependsOn(it) }`로 묶는다. 실행 시 다음 둘을 확인하고, 어긋나면 `GradleException`을 던진다.
- `publishing.publications`의 `MavenPublication` `maven`의 `artifacts` 중 `classifier == "javadoc"`인 것이 있다. 없으면 메시지: `":necto: the maven publication has no javadoc artifact (Maven Central requires one)"`.
- `tasks.names`에 `javaDocReleaseGeneration`이 없다. 있으면 메시지: `":necto: AGP javadoc generation is enabled; it runs Dokka 1.4.32, which cannot read necto-core's sealed classes (#31)"`.

두 값은 `provider { ... }`로 감싸 `doLast`에서 읽는다. 설정 단계에서 바로 읽으면 vanniktech·AGP가 아직 publication을 다 만들지 않았을 수 있다.

- [ ] **Step 2: 실패를 확인한다**

Run: `./gradlew :necto:verifyJavadocPublication`
Expected: FAIL. 메시지에 `has no javadoc artifact`가 있다. AGP javadoc은 publication artifacts가 아니라 컴포넌트 variant로 들어가기 때문이다.

- [ ] **Step 3: 빈 javadoc jar로 바꾼다**

- `mavenPublishing {}`에 `configure(com.vanniktech.maven.publish.AndroidSingleVariantLibrary(variant = "release", sourcesJar = true, publishJavadocJar = false))`를 넣는다. 이유를 한 줄 주석으로 남긴다(AGP javadoc의 Dokka 1.4.32, #31).
- `tasks.register<com.vanniktech.maven.publish.tasks.JavadocJar>("emptyJavadocJar")`를 등록한다. `archiveBaseName`은 vanniktech의 빈 jar와 같게 `"${project.name}-emptyJavadocJar"`로 둔다. 내용은 넣지 않는다.
- `publishing.publications.withType<MavenPublication>().configureEach { artifact(emptyJavadocJar) }`로 붙인다. 주석으로 `:core`·`:ktor`가 vanniktech에서 같은 방식으로 빈 jar를 받는다고 적는다.

- [ ] **Step 4: 검증 태스크가 통과하는지 확인한다**

Run: `./gradlew :necto:verifyJavadocPublication`
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 5: 배포 산출물을 기준선과 비교한다**

기준선은 스펙 "검증" 2항대로 `/private/tmp/claude-501/s/219539694810/scratchpad/base/`에 있다(`pom-default.xml`, `necto-release.aar`, `release-sources.jar`).

Run: `./gradlew :necto:publishToMavenLocal`
Expected:
- `BUILD SUCCESSFUL`
- `~/.m2/repository/io/github/citytexi/network-interceptor-necto/0.1.0/network-interceptor-necto-0.1.0-javadoc.jar`가 있고, `unzip -l` 엔트리가 `META-INF/MANIFEST.MF`뿐이다.
- `diff` pom 기준선 → 차이 없음.
- aar·sources jar의 `unzip -l` 엔트리 목록(이름만) → 기준선과 같다.
- `.module`에 `javadoc` 문자열이 없다.
- `./gradlew :necto:tasks --all`에 `javaDocReleaseGeneration`이 없다.

- [ ] **Step 6: 회귀 단언을 확인하고 되돌린다**

- `artifact(emptyJavadocJar)` 줄을 잠시 지우고 `./gradlew :necto:verifyJavadocPublication`을 돌린다. Expected: FAIL, `has no javadoc artifact`.
- 되돌린 뒤 `publishJavadocJar = true`로 잠시 바꾸고 다시 돌린다. Expected: FAIL, `AGP javadoc generation is enabled`.
- 원래대로 되돌린다. `git diff`로 Step 3 상태인지 확인한다.

- [ ] **Step 7: 전체 검증**

Run: `./gradlew check`
Expected: `BUILD SUCCESSFUL`. `git status`에 `necto/api/necto.api` 변경이 없다. `./gradlew :necto:check --dry-run` 출력에 `:necto:verifyJavadocPublication`이 있다.

- [ ] **Step 8: Commit**

```bash
git add plugins/network-interceptor/kmp/necto/build.gradle.kts
git commit -m "fix: necto javadoc jar를 빈 jar로 바꿔 ASM9 실패를 없앤다 (#31)"
```

### Task 2: PR 본문 초안과 후속 이슈 초안

**Files:**
- Create: `/private/tmp/claude-501/s/219539694810/scratchpad/pr-body.md`(저장소 밖, 커밋하지 않음)

- [ ] **Step 1: PR 본문 초안을 쓴다**

내용: 원인 사슬(vanniktech 0.30 → AGP `withJavadocJar()` → AGP 하드코딩 Dokka 1.4.32(8.7.3/8.13.0/9.0.0 확인) → ASM9 미만 → `necto-core-0.3.2.jar`의 `NectoJsonValue` sealed class `PermittedSubclasses`, major 61), 선택지 비교와 결정 B, Central placeholder 근거 링크 `https://central.sonatype.org/publish/requirements/#supply-javadoc-and-sources`, Task 1 검증 결과, `Closes #31`.

- [ ] **Step 2: 후속 이슈 초안을 완료 보고에 넣는다**

제목: Gradle 9와 vanniktech 0.36+로 올리고 세 모듈에 `JavadocJar.Dokka` 도입. 근거: vanniktech 0.36.0 CHANGELOG(Android Dokka 지원, Gradle 9.0.0 이상 필요, Dokka v2 모드 필수), Dokka 2.0.0(`org.jetbrains.dokka-javadoc`) 프로토타입에서 `:necto` javadoc 생성 성공(412KB, `NetworkInterceptorPlugin.html` 포함). 이슈는 만들지 않는다.
