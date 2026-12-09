# network-interceptor 공개 API 덤프 상시 검사(BCV) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `core`·`ktor`·`necto`의 공개 API 덤프(JVM·iOS klib)를 커밋하고 `./gradlew check`가 `apiCheck`로 매번 비교하게 한다.

**Architecture:** binary-compatibility-validator(BCV) 0.18.2를 루트 프로젝트에 적용해 모든 서브프로젝트에 퍼뜨리고, 배포하지 않는 `:konsist`만 `ignoredProjects`로 뺀다. BCV의 `kotlin-android` 콜백이 Android 플러그인보다 먼저 돌아 실패하던 원인은 `necto`의 플러그인 순서를 `android.library` → `kotlin.android`로 바꿔 없앤다.

**Tech Stack:** Gradle 8.14.3, Kotlin 2.0.21(KGP), AGP 8.7.3, BCV 0.18.2, ktlint-gradle 14.2.0, vanniktech maven publish 0.30.0.

**Spec:** `docs/superpowers/specs/2026-12-09-api-dump-bcv-design.md`

모든 Gradle 명령은 `plugins/network-interceptor/kmp`에서 실행한다. 스크래치 경로 `$S`는 저장소 밖 임시 디렉터리다(예: `S=$(mktemp -d)`). 스크래치 결과물은 커밋하지 않는다.

## Global Constraints

- BCV 버전 `0.18.2`. 카탈로그 버전 키 `binary-compatibility-validator`, 플러그인 alias `kotlinx-binary-compatibility-validator`, 플러그인 id `org.jetbrains.kotlinx.binary-compatibility-validator`.
- Kotlin·AGP 버전은 바꾸지 않는다. 공개 API를 바꾸지 않는다.
- 배포 산출물(AAR, klib, POM, Gradle module metadata)은 바뀌지 않는다.
- `ignoredProjects`에는 배포하지 않는 모듈(`konsist`)만 넣는다. `nonPublicMarkers`·`ignoredPackages`·`ignoredClasses`, `@Suppress`, 검사 비활성화를 쓰지 않는다.
- klib 검사 켬(`klib { enabled = true }`, `@OptIn(kotlinx.validation.ExperimentalBCVApi::class)`), `strictValidation`은 기본값(false) 유지.
- 일부러 넣은 위반은 커밋하지 않는다.
- Kotlin·`.kts`를 고친 뒤 `./gradlew ktlintFormat`, 마지막에 `./gradlew check` 통과.
- 커밋은 Conventional Commits(허용 타입: feat·fix·docs·chore·refactor·test), 메시지 끝에 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

- 덤프에서 어떤 배포 모듈·타깃(Android JVM, iosArm64, iosSimulatorArm64)이 빠진 채 `check`가 통과하는 경우 → Task 2 Step 4가 `--dry-run`과 실제 실행 로그에서 Step 4에 적은 검사 태스크 7개(검사 5개, 집계 2개)를 단정한다.
- 덤프가 develop 공개 API와 다른 선언을 담는 경우(빠짐·더해짐) → Task 3 대조.
- `ktor` 등 한 모듈의 검사가 존재하지만 위반을 잡지 못하는 경우 → Task 4가 세 모듈 모두에서 실패를 확인.
- 플러그인 순서 변경이 `necto` POM·`.module`·AAR을 바꾸는 경우 → Task 1.
- 공개 API 변경 PR에서 개발자가 덤프 갱신 방법을 모르는 경우 → Task 5 지침 한 줄과 `apiCheck` 실패 메시지(BCV가 `apiDump` 실행을 안내).

---

### Task 1: `necto` 플러그인 순서 변경과 산출물 무영향 확인

**Files:**
- Modify: `plugins/network-interceptor/kmp/necto/build.gradle.kts:1-5`

**Interfaces:**
- Produces: `necto`가 `com.android.library`를 `org.jetbrains.kotlin.android`보다 먼저 적용한다. Task 2의 BCV 적용이 이 순서에 기댄다.

- [ ] **Step 1: 변경 전 산출물 기준선**

Run: `./gradlew :necto:publishToMavenLocal -Dmaven.repo.local=$S/before`
Expected: BUILD SUCCESSFUL. `$S/before/io/github/citytexi/network-interceptor-necto/<version>/`에 `.pom`, `.module`, `.aar`, `-sources.jar`가 있다.

- [ ] **Step 2: 순서 변경**

`plugins {}`를 `alias(libs.plugins.android.library)` → `alias(libs.plugins.kotlin.android)` → `alias(libs.plugins.vanniktech.publish)` 순으로 바꾸고, 첫 줄 위에 이유 주석을 단다. 주석 내용(영문, 기존 빌드 스크립트 주석 언어와 맞춤): BCV는 `kotlin-android`가 적용되는 순간 `kotlin.target`을 읽는데, KGP 2.x에서 이 값은 Android 플러그인이 적용된 뒤에야 준비되므로 Android 플러그인을 먼저 적용해야 한다.

- [ ] **Step 3: 변경 후 산출물과 비교**

Run: `./gradlew :necto:publishToMavenLocal -Dmaven.repo.local=$S/after` 뒤 `.pom`·`.module`을 `diff`, `.aar`·`-sources.jar`는 `unzip -Z1`로 항목 목록을 비교하고 항목별 내용 해시(`unzip -p <jar> <entry> | shasum`)를 비교한다. AAR 안의 `classes.jar`는 한 번 더 풀어 항목별 해시를 비교한다.
Expected: 차이 없음. `.module`에 실행마다 바뀌는 필드가 있으면 그 필드만 이유를 적고 제외한다. 결과를 `$S/task1-artifacts.txt`에 남긴다(PR 본문에 옮긴다).

- [ ] **Step 4: 기존 검사 통과**

Run: `./gradlew :necto:check`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 5: Commit**

```bash
git add plugins/network-interceptor/kmp/necto/build.gradle.kts
git commit -m "chore: necto에서 Android 플러그인을 Kotlin Android 플러그인보다 먼저 적용한다 (#26)"
```

### Task 2: BCV 적용과 첫 기준선 덤프

**Files:**
- Modify: `plugins/network-interceptor/kmp/gradle/libs.versions.toml` (`[versions]`, `[plugins]`에 줄 추가)
- Modify: `plugins/network-interceptor/kmp/build.gradle.kts` (루트 `plugins {}`에 alias, 파일 끝에 `apiValidation {}`)
- Create: `plugins/network-interceptor/kmp/core/api/core.api`, `core/api/core.klib.api`, `ktor/api/ktor.api`, `ktor/api/ktor.klib.api`, `necto/api/necto.api` (모두 `apiDump` 생성물)

**Interfaces:**
- Consumes: Task 1의 플러그인 순서.
- Produces: 태스크 `:core:apiCheck`, `:ktor:apiCheck`, `:necto:apiCheck`, `apiDump`. 덤프 파일 5개. Task 3·4가 쓴다.

- [ ] **Step 1: 실패 확인(덤프 없음)**

카탈로그에 버전·alias를 더하고 루트 `plugins {}`에 `alias(libs.plugins.kotlinx.binary.compatibility.validator)`를 ktlint 다음 줄에 더한다. 파일 끝에 스펙 "설정"의 `apiValidation {}` 블록을 그대로 둔다(주석 `// Test-only module, not published.` 포함).
Run: `./gradlew check`
Expected: FAIL. `:core:androidApiCheck`(또는 `apiCheck`)가 덤프 파일이 없다는 이유로 실패한다(`Expected file with API declarations ... does not exist` 류). 이로써 `check`가 `apiCheck`를 실행함을 확인한다.

- [ ] **Step 2: 덤프 생성**

Run: `./gradlew apiDump`
Expected: BUILD SUCCESSFUL. 위 5개 파일만 생기고 `konsist/api`는 없다. `.klib.api` 헤더 `// Targets: [iosArm64, iosSimulatorArm64]`.

- [ ] **Step 3: 포맷**

Run: `./gradlew ktlintFormat`
Expected: BUILD SUCCESSFUL. 덤프 파일은 ktlint 대상이 아니다.

- [ ] **Step 4: 통과와 실행 확인**

단정할 태스크 7개: 검사 5개 `:core:androidApiCheck`, `:core:klibApiCheck`, `:ktor:androidApiCheck`, `:ktor:klibApiCheck`, `:necto:apiCheck`와 집계 2개 `:core:apiCheck`, `:ktor:apiCheck`.
Run: `./gradlew check --dry-run --console=plain | grep -E ':(core|ktor|necto|konsist):.*[aA]piCheck'`
Expected: 7개가 모두 나오고 `:konsist:`로 시작하는 줄은 없다.
Run: `./gradlew check --rerun-tasks --console=plain 2>&1 | tee $S/check.log`
Expected: BUILD SUCCESSFUL. 7개 태스크 줄이 모두 나오고, 검사 5개 줄 끝이 `SKIPPED`·`NO-SOURCE`·`UP-TO-DATE`·`FROM-CACHE`가 아니다(실제 실행). `:konsist:apiCheck` 줄은 없다.

- [ ] **Step 5: Commit**

```bash
git add plugins/network-interceptor/kmp/gradle/libs.versions.toml plugins/network-interceptor/kmp/build.gradle.kts plugins/network-interceptor/kmp/*/api
git commit -m "chore: binary-compatibility-validator로 공개 API 덤프를 커밋하고 check에서 검사한다 (#26)"
```

### Task 3: 기준선 덤프와 #28 일회성 덤프 대조 (커밋 없음)

**Files:** 없음(스크래치만). 결과는 `$S/task3-baseline.txt`에 남겨 PR 본문에 옮긴다.

**Interfaces:**
- Consumes: Task 2의 덤프 파일 5개.

- [ ] **Step 1: develop 기준 덤프 만들기**

`git worktree add $S/develop a506cb6`(develop)에서:
- `./gradlew :core:bundleReleaseAar :ktor:bundleReleaseAar :necto:bundleReleaseAar :core:compileKotlinIosArm64 :ktor:compileKotlinIosArm64 :core:compileKotlinIosSimulatorArm64 :ktor:compileKotlinIosSimulatorArm64`
- 모듈마다 릴리스 AAR의 `classes.jar`를 풀어 모든 클래스를 `javap -public -s`로 덤프.
- 각 klib을 `~/.konan/kotlin-native-prebuilt-macos-aarch64-2.0.21/bin/klib dump-abi <klib>`로 덤프.
Expected: 3개 JVM 덤프, 4개 klib 덤프(core·ktor × iosArm64·iosSimulatorArm64).

- [ ] **Step 2: JVM 대조**

스크립트(파이썬, 스크래치)로 `javap` 출력과 `.api`를 (클래스, 멤버 이름, JVM 디스크립터) 키 집합으로 바꿔 비교한다. 차이는 아래 칸에 넣되, 칸마다 확인이 성립할 때만 넣고 나머지는 모두 "분류 안 됨"으로 센다.
- internal(javap에만 있음): 멤버 이름에 `$<모듈 이름>` 맹글링이 붙었거나, 클래스의 Kotlin 메타데이터 가시성이 internal임을 `kotlinx-metadata`/`kotlinp` 출력이나 소스의 `internal` 선언으로 확인한 경우.
- 합성(javap에만 있음): `javap -p -v`에서 그 멤버에 `ACC_SYNTHETIC` 플래그가 있는 경우.
- protected(`.api`에만 있음): `javap -protected` 출력에 같은 키로 있고 `protected` 수식어인 경우.
- 수식어 표기: 키(클래스, 멤버, 디스크립터)가 양쪽에 같고 수식어 문자열만 다른 경우(이 칸은 집합 차이가 아니라 키 일치 뒤 비교에서 나온다).
Expected: 분류 안 됨 0건. 칸별 건수와 예시를 남긴다.

- [ ] **Step 3: klib 대조**

`klib dump-abi` 출력과 `.klib.api`에서 선언 줄의 서명 부분(`// ` 뒤 IR 시그니처)을 집합으로 뽑아 타깃별로 비교한다. `.klib.api`의 타깃 전용 블록(`// Targets: [...]`)은 해당 타깃에만 넣는다.
Expected: iosArm64·iosSimulatorArm64 모두 차이 0건.

- [ ] **Step 4: 정리**

Run: `git worktree remove $S/develop`
Expected: 워크트리 제거, 저장소 변경 없음(`git status` 깨끗).

### Task 4: 일부러 위반해 `check` 실패 확인 (커밋 없음)

**Files:** 임시 수정만. 끝에 `git status`가 깨끗해야 한다.

**Interfaces:**
- Consumes: Task 2의 `apiCheck` 태스크.

- [ ] **Step 1: `core` 위반**

두 가지를 차례로 확인한다. (a) 바꾸기: `core/src/commonMain`의 기존 공개 함수 하나의 매개변수 타입이나 반환 타입을 바꾼다(호출부가 깨지면 같이 맞춘다). (b) 더하기: 공개 파일에 `public fun bcvProbe(): Int = 0`을 더한다. 각각:
Run: `./gradlew check --continue --console=plain 2>&1 | tee $S/violation-core-<a|b>.log`
Expected: FAIL. `:core:androidApiCheck`와 `:core:klibApiCheck`가 모두 실패하고 두 메시지에 바꾼 선언 이름(b는 `bcvProbe`)이 나온다. 매번 되돌린다.

- [ ] **Step 2: `ktor` 위반**

`ktor/src/commonMain`의 기존 공개 선언 하나의 시그니처를 바꾼다.
Run: `./gradlew check --continue --console=plain 2>&1 | tee $S/violation-ktor.log`
Expected: FAIL. `:ktor:androidApiCheck`와 `:ktor:klibApiCheck`가 모두 실패하고 메시지에 바꾼 선언 이름이 나온다. 되돌린다.

- [ ] **Step 3: `necto` 위반**

`necto/src/main`의 기존 공개 선언 하나의 시그니처를 바꾼다.
Run: `./gradlew check --continue --console=plain 2>&1 | tee $S/violation-necto.log`
Expected: FAIL. `:necto:apiCheck`가 실패하고 메시지에 바꾼 선언 이름이 나온다. 되돌린다.

- [ ] **Step 4: 복구 확인**

Run: `git status --short && ./gradlew check`
Expected: 변경 없음, BUILD SUCCESSFUL. 실패 메시지 요지를 `$S/task4-violations.txt`에 남긴다.

### Task 5: 지침 한 줄과 최종 검증

**Files:**
- Modify: `plugins/network-interceptor/CLAUDE.md` ("KMP 라이브러리" 절의 "검증:" 줄 다음)

- [ ] **Step 1: 지침 추가**

한 줄 추가: 공개 API 덤프(`<모듈>/api/*.api`, iOS는 `*.klib.api`)를 `./gradlew check`의 `apiCheck`가 비교한다. 공개 API를 바꾸면 `./gradlew apiDump`를 돌려 덤프 diff를 같은 PR에 커밋한다. 배포하지 않는 모듈을 더하면 루트 `build.gradle.kts`의 `apiValidation.ignoredProjects`에 넣는다.

- [ ] **Step 2: 최종 검증**

Run: `./gradlew ktlintFormat && ./gradlew check`
Expected: BUILD SUCCESSFUL, `git status`에 지침 외 변경 없음.

- [ ] **Step 3: Commit**

```bash
git add plugins/network-interceptor/CLAUDE.md
git commit -m "docs: 공개 API 덤프 갱신 방법을 network-interceptor 지침에 더한다 (#26)"
```
