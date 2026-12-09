# network-interceptor 공개 API 덤프 상시 검사(binary-compatibility-validator) 설계

이슈: #26 (상위 #17). 대상: `plugins/network-interceptor/kmp` (독립 Gradle 프로젝트, 모듈 `core`·`ktor`·`necto`·`konsist`).

## 의도

배포한 라이브러리의 공개 API가 실수로 늘거나 바뀌면 소비자 앱의 업데이트가 깨진다. `explicitApi()`와 #21의 Konsist 규칙은 선언 형태만 막고, 공개 시그니처 변경 자체는 막지 못한다. 공개 API 덤프를 커밋해 두고 `./gradlew check`가 매번 비교하게 한다. 공개 API를 바꾸는 PR은 덤프 diff로 변경이 드러나고, 의도한 변경만 덤프를 갱신해 함께 커밋한다.

판단 기준은 확장성과 안정성이다(저장소 CLAUDE.md). 구현 난도와 작업량은 기준이 아니다.

- 안정성: 배포 산출물(AAR, klib, POM, Gradle module metadata)과 공개 API는 바뀌지 않는다(이슈 #26 영향 범위 "패키징 결과물: 없음"). 검사가 조용히 비거나 건너뛰지 않는다. 예외 하나는 아래 "설정"의 비 macOS 호스트 iOS 추론이다.
- 확장성: 나중에 배포 모듈을 더하면 설정을 고치지 않아도 검사 대상이 된다. 배포하지 않는 모듈만 제외 목록에 더한다.

## 현재 상태 (조사 결과)

- 빌드: Gradle 8.14.3, Kotlin(KGP) 2.0.21, AGP 8.7.3. `core`·`ktor`는 `kotlin.multiplatform` + `com.android.library`(androidTarget, iosArm64, iosSimulatorArm64). `necto`는 `kotlin.android` + `com.android.library`(Android 전용). `konsist`는 테스트 전용 `kotlin("jvm")` 모듈로 배포하지 않는다.
- 루트 `build.gradle.kts`에 `base`와 ktlint가 붙어 루트 `check`가 있다(#18). 모듈 공통 설정은 `subprojects {}`에 있다.
- CI(`.github/workflows/kmp.yml`)는 `macos-latest`에서 `./gradlew check`를 돈다. iOS 타깃 klib을 CI에서 만들 수 있다.

### #28에서 난 적용 실패의 원인 (재현과 확인)

- 재현: 루트 `plugins {}`에 `id("org.jetbrains.kotlinx.binary-compatibility-validator") version "0.16.3"`만 더하면 `./gradlew help`가 `Failed to apply plugin 'org.jetbrains.kotlin.android' > Future was not completed yet`로 실패한다.
- 스택: `BinaryCompatibilityValidatorPlugin.configureAndroidPluginForKotlinLibrary`가 `plugins.withId("kotlin-android")` 콜백 안에서 곧바로 `KotlinAndroidProjectExtension.getTarget()`을 부른다. KGP 2.x에서 `target`은 Future이고, Android Gradle 플러그인(`com.android.*`)이 적용된 뒤에야 완료된다. `necto/build.gradle.kts`는 `kotlin.android`를 `android.library`보다 먼저 적용하므로, 콜백 시점에 Future가 아직 비어 있다.
- 확인: 버전 문제가 아니다. BCV 0.16.3·0.17.0·0.18.1이 원래 순서에서 모두 같은 오류로 실패했다. `necto`의 플러그인 순서만 `android.library` → `kotlin.android`로 바꾸면 0.16.3·0.18.1·0.18.2 모두 적용되고 `apiDump`가 성공한다. `core`·`ktor`(KMP)는 이 경로를 타지 않는다.
- #28의 "init script로 붙이면 KGP 클래스를 찾지 못했다"는 init script 클래스로더에 KGP가 없어서다. 이 설계는 init script를 쓰지 않는다.

## 목표

- `core`·`ktor`·`necto`의 JVM 공개 API 덤프(`<모듈>/api/<모듈>.api`)와 `core`·`ktor`의 iOS klib ABI 덤프(`<모듈>/api/<모듈>.klib.api`)를 커밋한다.
- `apiCheck`가 루트 `./gradlew check`에서 돈다(모듈 `check`가 `apiCheck`에 의존하고, 루트 `check` 실행이 모든 모듈 `check`를 고른다).
- `:konsist`는 덤프·검사 대상에서 뺀다.
- `necto/build.gradle.kts`의 플러그인 순서를 `android.library` → `kotlin.android`로 바꾸고 이유를 주석으로 남긴다. 산출물은 바뀌지 않는다(검증 4).
- 첫 기준선 덤프가 #28 "공개 API 불변 확인"의 일회성 덤프(릴리스 AAR `classes.jar`의 `javap -public`, iosArm64 klib의 `klib dump-abi`)와 같은 공개 API를 담는지 대조하고, 방법과 결과를 PR에 적는다.
- 공개 선언 하나를 일부러 바꿔 `./gradlew check`가 실패하는 것을 JVM·klib 양쪽에서 확인하고 되돌린다(커밋하지 않는다).
- 공개 API를 바꿀 때 `./gradlew apiDump` 결과를 함께 커밋한다는 지침을 `plugins/network-interceptor/CLAUDE.md`의 KMP 절에 한 줄 더한다.

## 하지 않는 것

- Kotlin·AGP 버전 올리기. 공개 API 덤프와 무관하게 소비자 호환 범위와 산출물을 바꾼다.
- 공개 API 변경. 덤프는 지금의 API를 그대로 기록한다.
- detekt(#20), `.claude/rules`(#22) 범위의 파일.
- `@Suppress`, 검사 비활성화, 덤프에서 선언을 빼는 마커(`nonPublicMarkers`·`ignoredPackages`·`ignoredClasses`) 추가.

## 실패로 보는 것 (안티 목표)

- 어떤 배포 모듈이나 타깃(Android JVM, iOS)의 검사가 조용히 빠진 채 `check`가 통과하는 것. 예외: iOS 타깃을 컴파일할 수 없는 호스트(비 macOS)에서 klib 검사가 커밋된 덤프로 추론하는 것은 허용한다. BCV가 이때 경고를 로그에 남기고, macOS CI가 실제 klib으로 검사하는 것이 최종 기준이다.
- 덤프가 #28 기준선과 다른 공개 API를 담는 것(무엇이 빠지거나 더해짐).
- 적용을 위해 고친 플러그인 순서가 `necto`의 산출물이나 동작을 바꾸는 것.
- 나중에 배포 모듈을 더할 때 포함 목록을 고쳐야 하는 구조(빠뜨리면 조용히 검사 밖).

## 접근 (검토한 안)

### 적용 방식

- **A (채택): BCV 0.18.2를 루트에 적용하고, `necto`의 플러그인 순서를 `android.library` → `kotlin.android`로 바꾼다.** 원인을 직접 없앤다. 순서 변경은 Android 공식 문서가 쓰는 순서이고, 플러그인 적용 결과(태스크·산출물)는 같다. 루트 적용이라 새 모듈이 자동으로 대상이 된다(확장성). 같은 실수로 순서가 다시 뒤집히면 설정 단계에서 큰 소리로 실패하므로 조용히 깨지지 않는다(안정성). 순서가 필요한 이유는 `necto/build.gradle.kts`에 주석으로 남긴다.
- B: Kotlin 2.2 이상으로 올리고 KGP 내장 ABI validation을 쓴다. BCV의 후계라 장기적으로는 맞는 방향이지만 Kotlin을 올리면 소비자 호환 범위·산출물이 바뀌어 "의도"의 안정성 기준(산출물 불변)을 어긴다. Kotlin을 올리는 이슈에서 함께 옮긴다(덤프 형식이 같은 계열이라 옮길 때 덤프 diff로 확인할 수 있다).
- C: 모듈마다 BCV를 적용한다. 원인(`kotlin-android` 콜백 시점)은 그대로라 순서 변경이 여전히 필요하고, 새 모듈마다 적용을 잊으면 조용히 검사 밖이 된다. 버린다.

### BCV 버전

- **0.18.2 (채택)**: 현재 최신. Kotlin 2.0.21 빌드에서 JVM·klib 덤프가 성공함을 확인했다. 0.16.3도 동작하지만 klib 검사 개선을 받지 못한다.

### 플러그인 선언

- `gradle/libs.versions.toml`에 버전 `binary-compatibility-validator = "0.18.2"`과 플러그인 alias `kotlinx-binary-compatibility-validator`를 더하고, 루트 `plugins {}`에서 `alias(...)`로 적용한다. 기존 플러그인처럼 버전의 출처를 카탈로그 한 곳에 둔다. BCV는 KGP를 compileOnly로 쓰므로 #28에서 본 `already on the classpath with an unknown version` 충돌이 생기지 않는다(스파이크로 확인).

### 설정

```kotlin
apiValidation {
    // Test-only module, not published.
    ignoredProjects += "konsist"
    @OptIn(kotlinx.validation.ExperimentalBCVApi::class)
    klib { enabled = true }
}
```

- 제외 목록은 배포하지 않는 모듈만 담는다. 배포 모듈은 기본으로 포함되므로 새 배포 모듈은 설정 변경 없이 검사된다.
- klib 검사는 BCV에서 실험 기능이라 `@OptIn`이 필요하다. 검사를 끄는 것이 아니라 켜는 표시다.
- `klib.strictValidation`은 기본값(false)을 둔다. iOS 타깃을 컴파일할 수 없는 호스트(Linux)에서도 `check`가 돌게 하기 위해서다. 이때 iOS 부분은 커밋된 덤프에서 추론한다. CI와 개발 환경은 macOS라 실제 klib으로 검사한다. 이 판단은 builder의 몫이 아니라 이 설계의 결정이다. 비 macOS 경로는 이 PR에서 검증하지 않는다(검증 환경 없음).

## 검증

1. `./gradlew apiDump`로 덤프를 만들고, `./gradlew check`가 `:core:apiCheck`·`:ktor:apiCheck`(JVM, klib)·`:necto:apiCheck`를 실행해 통과한다. `:konsist:apiCheck`는 없다. `./gradlew check --dry-run`과 실제 실행 로그로 확인한다.
2. #28 기준선 대조:
   - JVM: `bundleReleaseAar`로 만든 `classes.jar`의 `javap -public` 결과와 `.api` 파일을 클래스·멤버(이름과 디스크립터) 단위로 맞춘다. 두 도구의 차이(Kotlin `internal` 선언은 바이트코드상 public이라 javap에는 나오고 BCV는 뺀다, javap `-public`은 protected 멤버를 보이지 않는다, 합성 멤버)는 비교 스크립트에서 이유별로 분류해 남는 차이가 없어야 한다.
   - iOS: `compileKotlinIosArm64`·`compileKotlinIosSimulatorArm64` klib 각각의 `klib dump-abi` 출력과 `.klib.api`의 선언 집합을 맞춘다(#28은 iosArm64만 덤프했으므로 시뮬레이터는 같은 방법으로 더한다).
   - 지금 브랜치의 공개 API는 develop(`a506cb6`)과 같다(덤프 외 소스 변경은 `necto` 플러그인 순서뿐). 그래서 대조 기준은 develop에서 만든 일회성 덤프다.
3. 일부러 위반: 배포 모듈마다 공개 선언 하나의 시그니처를 바꿔 `./gradlew check`가 실패하는지 확인한다. `core`·`ktor`는 `commonMain` 선언을 바꿔 `androidApiCheck`와 `klibApiCheck`가 모두 실패해야 하고, `necto`는 `:necto:apiCheck`가 실패해야 한다. 되돌린 뒤 다시 통과를 확인한다.
4. `necto` 순서 변경의 무영향: 순서 변경 전후로 `:necto:publishToMavenLocal`(서명 없음)을 실행해 나온 POM과 Gradle module metadata(`.module`)를 diff하고, AAR·sources jar는 항목별 내용 해시(타임스탬프 제외)를 비교한다. 남는 차이가 없어야 한다. `.module`의 빌드 식별자처럼 실행마다 바뀌는 값이 있으면 그 필드만 이유와 함께 제외한다.
5. `./gradlew ktlintFormat` 뒤 `./gradlew check` 통과.

## 다른 이슈와 겹치는 파일

- 루트 `plugins/network-interceptor/kmp/build.gradle.kts`, `gradle/libs.versions.toml`: #20(detekt)도 고칠 가능성이 크다. 둘 다 줄 추가라 충돌 해결은 기계적이다.
- `plugins/network-interceptor/CLAUDE.md`: #22(`.claude/rules`)가 고칠 수 있다.

## builder에게 남기는 것

- 대조 스크립트의 구체 구현(위치는 스크래치, 커밋하지 않는다).
- 일부러 바꿀 공개 선언의 선택.
