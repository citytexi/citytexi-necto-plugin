# `:necto` javadoc 생성 실패 수정 설계 (#31)

상위 이슈: #2. 이 이슈가 막는 것: #16(Maven Central 배포).

**결정(이하 "결정 B")**: `:necto`도 `:core`·`:ktor`처럼 빈 javadoc jar를 배포한다. 코디네이터가 2026-12-17에 선택했다. 비교한 선택지와 이유는 아래 "수정안 비교"에 있다.

## 원인

재현: `plugins/network-interceptor/kmp`에서 `./gradlew :necto:javaDocReleaseGeneration`을 돌리면 다음처럼 실패한다.

```
Could not read class: VirtualFile: .../necto-core-0.3.2.jar!/im/toss/necto/model/NectoJsonValue.class
Caused by: java.lang.UnsupportedOperationException: PermittedSubclasses requires ASM9
```

실패는 다음 순서로 이어진다.

1. `:necto`는 `com.android.library`와 `kotlin.android`를 쓴다. 그래서 vanniktech 0.30.0의 자동 설정이 `AndroidSingleVariantLibrary(publishJavadocJar = true)`를 고른다.
2. `AndroidSingleVariantLibrary`는 AGP의 `singleVariant("release") { withJavadocJar() }`를 쓴다. AGP는 이 설정에서 `javaDocReleaseGeneration`(`JavaDocGenerationTask`) 태스크를 만든다.
3. `JavaDocGenerationTask`는 Dokka `org.jetbrains.dokka:dokka-core:1.4.32`, `dokka-base:1.4.32`, `javadoc-plugin:1.4.32`를 쓴다. 이 좌표는 AGP jar에 박혀 있다. AGP 8.7.3, 8.13.0, 9.0.0 jar의 `JavaDocGenerationTask` 클래스에서 모두 같은 좌표를 확인했다.
4. Dokka 1.4.32는 Kotlin 1.4.32 컴파일러로 분석한다. 이 컴파일러의 ASM은 ASM9 API로 동작하지 않아 `PermittedSubclasses` 속성을 읽지 못한다.
5. 의존성 `com.github.toss.necto:necto-core:0.3.2`의 `NectoJsonValue.class`는 class file major 61(Java 17)이다. 이 클래스는 sealed 클래스여서 `PermittedSubclasses`(`Array`, `Bool`, `Null`, `Number`, `Object`, `Str`)를 가진다. Dokka는 classpath의 이 클래스를 읽다가 실패한다.

그래서 AGP를 올려도 해결되지 않는다. 우리 코드를 바꿔도 해결되지 않는다. 실패는 의존성의 클래스 파일에서 난다.

## 수정안 비교

| 안 | 내용 | 정확성 | 안정성 | 확장성 |
|---|---|---|---|---|
| A | `:necto`에 Dokka 2.0.0(`org.jetbrains.dokka-javadoc`)을 적용한다. 그 결과로 javadoc jar를 만들어 publication에 붙인다 | 실제 API 문서를 배포한다. 프로토타입에서 412KB jar가 생성됐다 | 새 빌드 도구가 하나 늘어난다. vanniktech 밖에서 따로 배선한다 | vanniktech 0.36+로 올리면 이 배선을 걷어내야 한다 |
| **B (채택)** | `:necto`도 빈 javadoc jar를 배포한다 | 문서가 없다. Central은 placeholder jar를 허용한다 | 새 도구가 없다. 세 모듈이 같은 jar를 낸다 | 나중에 세 모듈에 Dokka를 한꺼번에 들인다(후속 이슈) |
| C | AGP가 쓰는 Dokka classpath를 강제로 바꾼다 | 바꾼 Dokka와 AGP 리플렉션 API가 맞는지 보장할 수 없다 | AGP를 업데이트할 때마다 깨질 수 있다 | 없다 |

- vanniktech에서 Android 모듈의 Dokka javadoc은 0.36.0부터 지원된다. 0.36.0은 Gradle 9.0.0 이상이 필요하다. 지금 프로젝트는 Gradle 8.14.3을 쓴다.
- Maven Central 요건([Supply Javadoc and Sources](https://central.sonatype.org/publish/requirements/#supply-javadoc-and-sources)): "If you cannot provide sources or documentation, we allow uploading placeholder `.jar` files in order to pass validation."

## 결정 B의 구현 방식

vanniktech 0.30.0의 `AndroidSingleVariantLibrary`는 javadoc을 boolean(`publishJavadocJar`)으로만 받는다. 이 boolean으로는 빈 jar를 고를 수 없다. `getJavadocJar()`는 `UnsupportedOperationException`을 던진다. 그래서 다음처럼 구현한다.

- `configure(AndroidSingleVariantLibrary(variant = "release", sourcesJar = true, publishJavadocJar = false))`로 AGP javadoc 생성을 끈다. 자동 설정과 다른 값은 `publishJavadocJar` 하나뿐이다.
- vanniktech의 공개 태스크 타입 `com.vanniktech.maven.publish.tasks.JavadocJar`로 빈 jar 태스크를 등록한다. 이 타입은 `Jar`를 상속하고 `archiveClassifier = "javadoc"`을 정한다. vanniktech가 `:core`·`:ktor`의 `*EmptyJavadocJar`를 만들 때도 이 타입을 쓴다.
- 그 태스크를 `MavenPublication`에 `artifact(...)`로 붙인다. vanniktech도 KMP publication에 빈 jar를 같은 방식으로 붙인다. 그래서 `:core`·`:ktor`의 `.module`에도 javadoc variant가 없다(로컬 배포본에서 확인). `:necto`도 javadoc jar는 pom 쪽에만 있고 `.module`에는 없게 된다. 세 모듈이 같아진다.

## 목표

- `./gradlew :necto:publishToMavenLocal`이 성공한다. 결과에 `network-interceptor-necto-<버전>-javadoc.jar`가 있다.
- `:necto:javaDocReleaseGeneration` 태스크가 더 만들어지지 않는다.
- 회귀 방지: `:necto`에 검증 태스크 `verifyJavadocPublication`을 두고 `check`에 묶는다. CI(`.github/workflows/kmp.yml`)는 publish 없이 `check`만 돌리므로, 배선이 빠지면 `check`가 실패해야 한다. 이 태스크는 다음 둘을 단언한다.
  - `maven` publication의 artifacts에 classifier가 `javadoc`인 artifact가 있다.
  - `javaDocReleaseGeneration` 태스크가 없다. `publishJavadocJar`가 다시 `true`가 되면 이 단언이 실패한다.
- `./gradlew check`가 통과한다. 공개 API 덤프(`necto/api/necto.api`)가 바뀌지 않는다.
- 좌표(`io.github.citytexi:network-interceptor-necto`), aar, sources jar, pom 내용이 바뀌지 않는다.

## 비목표

- 실제 API 문서(Dokka) 도입. Gradle 9와 vanniktech 0.36+로 올린 뒤 세 모듈에 `JavadocJar.Dokka`로 함께 들인다. 후속 이슈 초안으로 보고에 넣는다.
- 빈 jar에 README 넣기. Central 문서는 권장만 하고 요구하지 않는다. `:core`·`:ktor`와 같게 둔다.
- `settings.gradle.kts`, `:core`·`:ktor` 빌드 스크립트 변경.

## 반목표 (통과해도 실패인 것)

- javadoc jar 없이 배포되는 것(Central 검증 실패).
- ktlint·detekt 우회.
- 이 수정으로 aar·sources jar·pom이 바뀌는 것.

## 검증

1. 수정 전 재현: `./gradlew :necto:publishToMavenLocal`이 `PermittedSubclasses requires ASM9`로 실패한다. 확인했다.
2. 수정 전 기준선. `publishToMavenLocal`이 실패하고, javadoc 태스크를 `-x`로 빼도 `generateMetadataFileForMavenPublication`이 AGP javadoc jar를 찾다 실패한다. 그래서 javadoc 없이 만들 수 있는 산출물을 태스크별로 만들어 둔다.
   - `./gradlew :necto:generatePomFileForMavenPublication :necto:bundleReleaseAar :necto:sourceReleaseJar`
   - 결과 `necto/build/publications/maven/pom-default.xml`, `necto/build/outputs/aar/necto-release.aar`, `necto/build/intermediates/source_jar/release/release-sources.jar`를 작업 밖에 복사해 둔다.
3. 수정 후 다음을 확인한다.
   - `./gradlew :necto:publishToMavenLocal`이 성공한다.
   - `~/.m2/repository/io/github/citytexi/network-interceptor-necto/<버전>/network-interceptor-necto-<버전>-javadoc.jar`가 생긴다. jar 엔트리는 `META-INF/MANIFEST.MF`뿐이다. `:core`의 `network-interceptor-core-android-<버전>-javadoc.jar`와 같은 모양이다.
   - pom은 기준선과 `diff`해서 차이가 없다. aar와 sources jar는 기준선과 `unzip -l` 엔트리 목록을 비교해서 차이가 없다.
   - `.module`에는 javadoc variant가 없다(`grep -c javadoc`이 0). `:core`·`:ktor`의 `.module`과 같다.
   - `./gradlew :necto:tasks --all`에 `javaDocReleaseGeneration`이 없다.
   - 회귀 확인: `artifact(...)` 줄을 잠시 지우면 `./gradlew :necto:verifyJavadocPublication`이 실패한다. `publishJavadocJar = true`로 잠시 바꿔도 실패한다. 확인 뒤 되돌린다.
   - `./gradlew check`(apiCheck, ktlint, detekt 포함)가 통과한다. `necto/api/necto.api`에 diff가 없다.
4. 수동·후속 확인: Central 검증 통과는 이 이슈에서 자동으로 확인할 수 없다. #16의 첫 배포 때 Central Portal 검증 결과로 확인한다.
5. 후속 이슈(Gradle 9와 vanniktech 0.36+로 올린 뒤 세 모듈에 `JavadocJar.Dokka` 도입)는 초안만 완료 보고에 넣는다. 이슈를 만들지는 코디네이터가 정한다.
