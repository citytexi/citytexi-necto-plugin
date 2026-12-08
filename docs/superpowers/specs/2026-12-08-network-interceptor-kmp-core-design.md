# network-interceptor KMP 코어와 Ktor 어댑터 설계

이슈: #7 (상위 #2). 계약: `plugins/network-interceptor/contract.md` (#3에서 머지). 동작의 원본은 계약이다. 이 문서는 계약을 Kotlin으로 어떻게 구현하고 배포할지, 그리고 계약이 #7에 넘긴 것(한 호출 한 번 표식)을 정한다.

## 의도

앱의 HTTP 호출을 Necto 패널에서 목킹하고, 값을 바꾸고, 중단점으로 멈추는 device 플러그인(#2)의 Kotlin 쪽 토대를 만든다.

- 계약 8절대로 Kotlin 코어는 앱에 하나이고, Android의 모든 어댑터(OkHttp #5, Ktor)와 KMP iOS(#8)가 이 코어에 붙는다. 그래서 #7의 코어 API는 #5, #6(KMP iOS 앱에서 Kotlin 코어에 붙는 경우), #8의 토대다.
- Ktor 어댑터는 commonMain에서 엔진에 상관없이 동작한다. Necto 기본 `KtorCapture`는 `java.util`을 써서 Android 전용이고 관찰만 한다.

판단 기준은 정확성, 안정성, 확장성이다. 구현 난도와 작업량은 기준이 아니다.

## 목표

- 계약 2–9절을 구현한 Kotlin 코어(commonMain): 규칙 저장, 적용 조건(연결, 시작 대기, 구독자), 매칭, 적용 순서, 적중과 `remaining` 예약, 중단점 대기열과 타임아웃, `rules.*`·`intercepts.*` 핸들러 로직, 입력 검사(9절)
- 계약 8절 어댑터↔코어 인터페이스의 Kotlin 형태
- core androidMain: 디스크 저장(Necto 의존 없음)
- `-necto` 모듈(Android): Necto Android SDK 등록(`NectoPlugin`), 연결 판정, 패널 리소스, `NectoNetworkReporting` 보고. 앱은 `debugImplementation`으로 넣는다
- Ktor 클라이언트 플러그인(commonMain)과 Android에서의 Ktor 연동
- 한 호출 한 번 표식 방법을 정해 계약 6절에 더함
- Maven Central 배포를 위한 좌표·POM 설정(실제 배포는 별도 이슈)
- 저장소 `LICENSE`(MIT)와 README의 비공식 고지

## 하지 않는 것

- OkHttp 어댑터(#5), URLSession 어댑터(#6), Swift export와 Swift 쪽 Necto 등록(#8), 패널 UI(#4)
- Darwin 엔진의 표식 감지(엔진 설정 검사): #8에서 iosMain에 구현한다. #7은 iosMain에 "감지 안 됨"을 돌려주는 구현만 둔다. #6이 배포되기 전에는 Darwin 엔진 안쪽에 어댑터가 있을 수 없으므로 이 사이에 두 번 적용되는 일은 없다.
- 실패 주입(#11), 지연 주입(#12). 다만 엔진의 단계 처리는 `action.type`이 늘어도 기존 단계를 바꾸지 않고 단계를 더할 수 있게 짠다(아래 "엔진").
- Maven Central 실제 배포, Sonatype 계정·GPG 키·CI secret 설정: 별도 Deploy 이슈로 만든다.

## 실패로 보는 것 (안티 목표)

- 계약과 다르게 동작하는 것. 특히 Necto 미연결 중 규칙 적용, 한 호출에 규칙 두 번 적용, 중단점 무한 대기, 잘린 미리보기 바디를 원래 바디 대신 넘기는 것.
- 표식 헤더가 서버로 나가는 것.
- 규칙이 없거나 Necto가 연결되지 않은 호출에서 바디를 버퍼링하거나 스트리밍을 막는 것. 디버그 도구가 앱 동작을 바꾼다.
- 저장 파일의 모르는 필드를 지우는 것(새 버전이 쓴 규칙을 옛 버전이 망가뜨림).
- 배포 뒤 Maven 좌표, 패키지 이름, 공개 API의 뜻이 바뀌는 것.

## 제약

### Necto Android SDK (2026-12 기준 `toss/necto` main)

- 배포: JitPack(`jitpack.yml`). 앱은 JitPack 저장소를 이미 쓴다.
- 빌드 기준: Kotlin 2.0.21, AGP 8.7.3, Gradle 8.14.3, JDK 17, `compileSdk` 35, `minSdk` 26, coroutines 1.9.0. `necto-core`는 Kotlin JVM 라이브러리, `necto-android`는 Android 라이브러리.
- 등록: `NectoPlugin { val id; val panel: NectoPluginPanel; fun register(necto: NectoRegistrar) }`. `NectoRegistrar.handle(name, version, inputSchema, outputSchema, body: suspend (NectoJsonValue) -> NectoJsonValue)`, `stream(name, version, inputSchema, outputSchema, body: suspend (NectoJsonValue, NectoOut) -> Unit)`. `name`은 `necto.device.` 뒤의 상대 이름이다. stream은 호출자가 구독을 끊으면 body 코루틴이 취소된다.
- 패널: `NectoPluginPanel.resources(root, classLoader)`. Java 리소스 `root/files.txt` 인덱스가 필요하다. Necto의 `NectoPanelResources` Gradle 태스크는 공개되지 않으므로 같은 일을 하는 태스크를 직접 둔다.
- 연결: `NectoSDK.host: NectoHost?`, `NectoSDK.status: StateFlow<Status>`.
- 에러: `NectoBridgeError(NectoBridgeErrorCode.INVALID_INPUT, message)`를 던지면 그 에러로 답한다.
- 보고: `NectoNetworkReporting.report(NectoNetworkRecord)`(`necto-network-plugin`). 레코드는 시작과 끝에 같은 `id`로 두 번 보낸다.
- 같은 플러그인 `id`는 앱에 하나만 등록된다(`NectoSDK.register`가 `false`).

### Ktor (조사 결과)

- Ktor OkHttp 엔진은 `HttpRequestData`를 OkHttp `Request`로 옮길 때 URL, 헤더, 메서드, 바디만 옮긴다(`convertToOkHttpRequest`). OkHttp tag 같은 다른 통로가 없다. Darwin 엔진도 같다. 그래서 바깥 Ktor 어댑터가 안쪽 어댑터에 알릴 수 있는 통로는 헤더뿐이다.
- Ktor OkHttp 엔진의 `OkHttpConfig`는 `preconfigured: OkHttpClient?`와 `config: OkHttpClient.Builder.() -> Unit`을 공개한다. Darwin 엔진의 `DarwinClientEngineConfig`는 `sessionConfig`, `preconfiguredSession`을 공개한다.
- Ktor 리다이렉트(`HttpRedirect`)와 재시도(`HttpRequestRetry`)는 `HttpSend` 인터셉터로 동작한다. 엔진(OkHttp 포함)의 자체 리다이렉트는 Ktor가 끈다.
- Ktor `ContentEncoding` 플러그인은 응답 압축을 receive 파이프라인에서 푼다. receive 파이프라인은 `HttpSend` 안에서 돌기 때문에 우리 플러그인 단계(`HttpSend` 바깥) 안쪽이다. `ContentEncoding`이 설치되어 있으면 어댑터는 이미 디코딩된 바이트를 보고 `Content-Encoding` 헤더는 지워져 있다. 설치되어 있지 않으면 압축된 바이트와 헤더가 그대로 보인다.
- Necto `KtorCapture`는 "가장 오래된 Ktor 3 릴리스(3.0.3)로 컴파일하고, 새 Ktor 3에서도 남는 공개 API만 쓴다"를 원칙으로 하고 `-Pnecto.ktorTestVersion`으로 새 버전에서 테스트한다.

## 접근 방식

### 배포 모듈 구성 (결정: A)

| 안 | 내용 | 결과 |
|---|---|---|
| A | `network-interceptor-core`(KMP 코어 + Android 등록 + 패널 리소스)와 `network-interceptor-ktor`를 따로 냄. 이후 `-okhttp`도 따로 | OkHttp만 쓰는 앱에 Ktor가 딸려 오지 않음. 어댑터를 늘려도 기존 좌표가 바뀌지 않음 |
| B | 코어와 Ktor를 한 모듈 | 나중에 나누면 좌표가 바뀌어 사용자 의존성 선언이 깨짐 |

사용자가 A를 골랐다.

### 릴리스 빌드에 들어가는 것 (결정: B)

Necto README는 Necto 의존을 `debugImplementation`으로만 두고 릴리스 빌드는 Necto 없이 컴파일하라고 한다. 그런데 앱의 `HttpClient`는 보통 main 소스셋이나 KMP commonMain에 있어서 Ktor 플러그인은 `implementation`이 된다.

| 안 | 내용 | 결과 |
|---|---|---|
| A | `:ktor` → `:core` → Necto SDK | 릴리스 APK에 Necto SDK, 패널, 코어가 들어감. Necto의 릴리스 원칙 위반 |
| B | `-core`(순수 KMP, Necto 없음), `-ktor`(core만 의존), `-necto`(Android Necto 등록·패널·연결·보고, `debugImplementation`) | 릴리스에는 core와 ktor만 들어가고 코어를 만들지 않아 통과. JitPack 의존은 `-necto` 하나. OkHttp(#5)·iOS(#8)도 core에만 붙음 |
| C | 릴리스용 `-ktor-no-op` | 릴리스에 엔진 코드도 없음. 대신 두 아티팩트의 API를 계속 맞춰야 하고 어긋나면 릴리스 빌드만 깨짐 |

사용자가 B를 골랐다.

### 한 호출 한 번 표식 (결정: A)

| 안 | 내용 | 결과 |
|---|---|---|
| A | Ktor 플러그인이 엔진 설정을 검사해, 안쪽 어댑터가 그 엔진 체인에 실제로 있을 때만 일회용 토큰 헤더를 붙임. 안쪽 어댑터는 코어에 토큰을 확인하고 헤더를 지움 | 헤더가 서버로 새지 않음. 위조 헤더로 규칙을 건너뛸 수 없음. 새 엔진은 검사 코드만 더함 |
| B | 안쪽 어댑터가 하나라도 등록돼 있으면 헤더를 붙임 | 다른 클라이언트에 붙은 어댑터만 있으면 헤더가 서버로 나감. 계약 6절 위반 |
| C | 헤더 없이 코어 메모리에서 요청 지문으로 맞춤 | 다른 클라이언트의 같은 요청이 동시에 오면 규칙 없이 통과. 조용한 오동작 |

사용자가 A를 골랐다.

### 배포 채널 (결정: A)

| 안 | 내용 | 결과 |
|---|---|---|
| A | Maven Central, group `io.github.citytexi` | 좌표가 저장소 이름·빌드 서비스에 묶이지 않음. macOS runner에서 Android와 iOS를 한 좌표로 올림. 공개 저장소라 무료 |
| B | JitPack | 좌표가 저장소 이름에 묶임. Linux 빌드라 Kotlin/Native iOS 타깃을 못 만들어 #8에서 채널과 좌표가 바뀜 |
| C | GitHub Packages | 공개 패키지도 받는 쪽에 토큰이 필요 |

사용자가 A를 골랐다. Necto의 "GitHub에서 설치"는 desktop 플러그인 전용이다(Necto `docs/publishing.md`: "Device plugins are not published this way").

## 설계

### 저장소 배치와 빌드

`plugins/network-interceptor/kmp/`에 독립 Gradle 프로젝트를 둔다(내 판단: 플러그인별 디렉터리 안에 두어 패널·계약과 같이 버전 관리).

```
plugins/network-interceptor/kmp/
  settings.gradle.kts        // include(":core", ":ktor", ":necto")
  build.gradle.kts
  gradle/libs.versions.toml
  gradlew, gradle/wrapper/   // Gradle 8.14.3
  core/
    src/commonMain, commonTest, androidMain, androidUnitTest, iosMain
  ktor/
    src/commonMain, commonTest, androidMain, androidUnitTest, iosMain
  necto/                     // Android 라이브러리만(iOS의 Necto 등록은 #8의 Swift 쪽)
    src/main, test
```

| 항목 | 값 | 근거 |
|---|---|---|
| Kotlin | 2.0.21 | Necto와 같게. 더 새 Kotlin으로 컴파일하면 Necto와 같은 Kotlin을 쓰는 앱이 메타데이터를 못 읽을 수 있음 |
| AGP | 8.7.3, `com.android.library` + `kotlin("multiplatform")` `androidTarget()` | Necto와 같게 |
| JVM | 17 | Necto와 같게 |
| `compileSdk` / `minSdk` | 35 / 26 | Necto와 같게 |
| coroutines | 1.9.0 | Necto `necto-core`와 같게 |
| kotlinx-serialization-json | Kotlin 2.0.21과 맞는 1.7.x | |
| Ktor | 3.0.3으로 컴파일, 새 3.x는 JVM 런타임에서만 테스트 | Necto `KtorCapture`와 같은 원칙. Ktor 3.0.3은 Kotlin 2.0.21로 빌드돼 iOS까지 컴파일된다. 3.1.0부터는 더 새 Kotlin(3.1.0: 2.1.10)으로 빌드돼, 그 iOS klib은 2.0.21 컴파일러가 읽지 못한다(내 판단: JVM에서만 새 버전 확인) |
| iOS 타깃 | `iosArm64`, `iosSimulatorArm64` | #7은 컴파일만 확인. commonMain이 Native에서도 빌드되도록 지킴 |
| 공개 API | `explicitApi()` | 공개 범위를 실수로 넓히지 않음 |

좌표와 패키지(배포 뒤 바꾸지 않음):

| 모듈 | Maven 좌표 | Kotlin 패키지 |
|---|---|---|
| `:core` | `io.github.citytexi:network-interceptor-core` | `io.github.citytexi.necto.networkinterceptor` |
| `:necto` | `io.github.citytexi:network-interceptor-necto` | `io.github.citytexi.necto.networkinterceptor.necto` |
| `:ktor` | `io.github.citytexi:network-interceptor-ktor` | `io.github.citytexi.necto.networkinterceptor.ktor` |
| (#5) | `io.github.citytexi:network-interceptor-okhttp` | `io.github.citytexi.necto.networkinterceptor.okhttp` |

- 아티팩트 버전은 `panel/manifest.json`의 `version`과 같게 둔다(지금 `0.1.0`). 한 앱 안에서 패널과 앱 구현의 버전이 같다는 Necto 전제와 맞춘다. 빌드가 두 값이 다르면 실패한다.
- POM(이름, 설명, URL, 라이선스 MIT, 개발자, SCM)과 서명 설정을 둔다. Maven Central 업로드 태스크와 CI 배포는 별도 이슈다.
- `-necto`의 POM은 JitPack에만 있는 Necto(`com.github.toss.necto:*`)를 일반 의존으로 갖는다. Sonatype은 Central 밖 의존을 금지하지 않고 권장하지 않는다. `compileOnly`로 빼면 POM은 깨끗해지지만 앱의 Necto와 버전이 어긋날 때 런타임 오류(`NoSuchMethodError`)가 조용히 난다. 일반 의존이면 Gradle이 높은 버전으로 맞춘다(내 판단: 안정성). POM에 `<repositories>`는 넣지 않고, README에 JitPack 저장소 설정을 적는다. 앱은 Necto 때문에 이미 JitPack을 쓴다.

### 라이선스와 비공식 고지

- 이 저장소는 MIT(사용자 결정). 루트에 `LICENSE`를 둔다. Necto와 같은 조건이다.
- Necto(MIT), Ktor·OkHttp·kotlinx(Apache-2.0)는 의존성으로만 쓴다. Necto 코드를 복사해 오면 그 파일에 Necto의 MIT 저작권 고지를 남긴다. 패널 리소스 태스크는 직접 작성한다.
- README에 "Toss/Viva Republica와 관계없는 비공식 플러그인"이라고 적는다.
- CI: `.github/workflows/`에 macOS runner로 `./gradlew check`(Android 단위 테스트, iOS 컴파일, commonTest의 JVM·iOS 시뮬레이터 실행)를 돌리는 워크플로를 더한다. 기존 `node --test`와 별개의 job이다.

### 모듈 의존

```
:ktor  ──api──▶ :core ──api──▶ kotlinx-coroutines, kotlinx-serialization-json
:necto ──api──▶ :core
   └──────api──▶ necto-android, necto-network-plugin (JitPack)
  └─api─▶ ktor-client-core 3.0.3
  └─compileOnly (androidMain)─▶ ktor-client-okhttp 3.0.3, okhttp 4.12.0
```

- Necto Android SDK(JitPack `com.github.toss.necto:…`)는 `:necto`만 의존한다. `:core`와 `:ktor`는 Necto를 모른다. 그래서 릴리스 빌드에 Necto가 들어가지 않는다.
- `:ktor`는 OkHttp 엔진을 `compileOnly`로만 본다. 앱이 OkHttp 엔진을 쓰지 않으면 클래스가 없고, 엔진 검사는 클래스 이름 비교 뒤에만 OkHttp 타입에 손댄다.

### 코어 구조 (commonMain)

```
NetworkInterceptorCore          // 앱에 하나. 아래를 묶고 어댑터·핸들러 API를 공개
├─ RuleStore                    // 규칙 목록(순서), 출력 전용 필드, remaining 예약, 저장
├─ Validator                    // 계약 9절 입력 검사, 57344바이트 상한
├─ Matcher                      // method, exact, glob(계약 5절)
├─ UrlNormalizer                // 계약 4절 정규형
├─ Engine                       // 호출별 상태 기계(적용 순서 1–5단계)
├─ Operations                   // setStatus, setHeader, removeHeader, replaceBody, patchJson(RFC 6902)
├─ BreakpointQueue              // 대기 중 중단점, 타임아웃, resume, observe 이벤트
├─ Gate                         // 연결 상태, 구독자 수, 시작 대기 창
├─ PassThroughTokens            // 한 호출 한 번 표식 토큰
└─ Handlers                     // rules.list/set/remove, intercepts.observe/resume (JsonElement 입출력)
```

플랫폼이 넣어 주는 것(생성자 인자, 테스트에서 가짜로 바꿈):

```kotlin
public interface ConnectionState { public val isConnected: StateFlow<Boolean> }
public interface RuleStorage { public suspend fun read(): ByteArray?; public suspend fun write(bytes: ByteArray) }
public interface CallReporter { public fun report(call: InterceptedCall) }     // Android: NectoNetworkReporting으로 변환
public interface InterceptorLogger { public fun log(level: Level, message: String) }
public interface Clock { public fun nowEpochMilliseconds(): Long }            // 시각 표시용. 대기는 코루틴 시간
public class InterceptedCall internal constructor(/* id, state, method, url, ... */)   // 코어만 만든다
public class NetworkInterceptorConfig private constructor(builder: Builder) {
    public val startupWaitMilliseconds: Long        // 기본 3_000, 0 이상(아니면 build()가 IllegalArgumentException)
    public val breakpointTimeoutMilliseconds: Long  // 기본 30_000, 1 이상. Long.MAX_VALUE까지 허용(마감 시각은 포화)
    public val reporter: CallReporter?              // 기본 null
    public val logger: InterceptorLogger?           // 기본 null(플랫폼 기본: 코어는 없음, :necto는 Logcat)
    public val clock: Clock                         // 기본 Clock.System. 절대 시각(시작·멈춤·마감 시각)에만 쓴다
    public val timeSource: TimeSource               // 기본 TimeSource.Monotonic. 걸린 시간·남은 시간에 쓴다
    public val scope: CoroutineScope?               // 기본 null(코어가 SupervisorJob + Dispatchers.Default로 만듦)
    public fun toBuilder(): Builder
    public class Builder() { /* 같은 이름의 var들 */ public fun build(): NetworkInterceptorConfig }
    public companion object { public val Default: NetworkInterceptorConfig }
}
public fun NetworkInterceptorConfig(block: NetworkInterceptorConfig.Builder.() -> Unit): NetworkInterceptorConfig
public class NetworkInterceptorCore(storage: RuleStorage, connection: ConnectionState, config: NetworkInterceptorConfig) {
    public constructor(storage: RuleStorage, connection: ConnectionState)  // NetworkInterceptorConfig.Default
    public val logger: InterceptorLogger   // config.logger, 없으면 InterceptorLogger.None. 어댑터도 이것으로 로그를 남긴다
    override fun close()   // AutoCloseable: 코어가 직접 만든 scope만 취소한다. 넘긴 scope는 그대로. 여러 번 불러도 된다
}
```

- 선택 협력자(reporter, logger, clock, scope)와 설정은 모두 `NetworkInterceptorConfig`에 둔다. 새 옵션은 빌더 속성으로만 더하므로 기존 생성자·함수의 JVM 시그니처가 바뀌지 않는다. Kotlin 기본 인자 생성자는 인자를 더하면 합성 `$default` 시그니처가 바뀌어 이미 컴파일된 앱이 깨지므로 공개 생성자에 기본 인자를 쓰지 않는다(내 판단).
- 모든 모듈의 JVM/Android 컴파일은 `-Xjvm-default=all`로 해서, 앱이 구현하는 공개 인터페이스(`RuleStorage`, `CallReporter`, `ConnectionState`, `Clock`, `InterceptorLogger`)에 기본 구현이 있는 메서드를 더해도 바이너리 호환이 유지된다.
- `scope`가 취소되면(코어 생성 전이어도) 호출은 기다리지 않고 진행하고, 저장 규칙을 아직 읽지 못했으면 그 세션에는 저장 파일을 쓰지 않는다.
- 코어와 `NetworkInterceptorPlugin`은 앱 수명 동안 하나만 만든다. scope를 넘기지 않아 스스로 만든 경우, 도중에 버리는 인스턴스는 `close()`(AutoCloseable)로 그 scope를 취소해 연결 구독·`stateIn` 수집이 남지 않게 한다. `close()` 뒤의 동작은 scope가 취소된 경우와 같다. 넘긴 scope는 호출한 쪽 것이라 취소하지 않는다.

- 대기(시작 대기, 중단점 타임아웃)는 코루틴 `delay`·`withTimeout`으로 해서 `kotlinx-coroutines-test` 가상 시간으로 시험한다. 걸린 시간(`durationMilliseconds`)과 남은 시간(`remainingMilliseconds`)은 단조 시계 `timeSource`로 재서, 기기 시계를 바꿔도 실제 타임아웃과 어긋나지 않는다(테스트는 `testScheduler.timeSource`를 넣는다). `Clock`에서는 계약이 Unix epoch로 정한 절대 시각만 읽는다: 시작 시각, `pausedAtMilliseconds`, 그리고 `deadlineAtMilliseconds`(= 보낼 때의 벽시계 + 단조 시계로 잰 남은 시간, `Long.MAX_VALUE`에서 포화).
- 코어는 자체 `CoroutineScope`(SupervisorJob)를 가진다. 연결 상태 구독, 저장 쓰기, 타임아웃이 여기서 돈다.

### 어댑터↔코어 인터페이스 (Kotlin 형태)

계약 8절의 의사 시그니처를 그대로 옮긴다. 이름과 뜻을 바꾸지 않는다.

```kotlin
public class NetworkInterceptorCore {
    public suspend fun beginCall(callId: String, head: RequestHead): RequestStep
    public suspend fun provideRequestBody(callId: String, body: CapturedBody): RequestDecision
    public suspend fun receiveResponse(callId: String, head: ResponseHead): ResponseStep
    public suspend fun provideResponseBody(callId: String, body: CapturedBody): ResponseDecision
    public suspend fun provideResponseBodyUnavailable(callId: String, presence: BodyPresence): ResponseDecision  // needBody 뒤 바디를 볼 수 없을 때. 계약 8절대로 NOT_READABLE만 받는다(그 밖은 IllegalStateException)
    public fun endCall(callId: String, outcome: CallOutcome)

    public fun issuePassThroughToken(callId: String): String     // 바깥 어댑터
    public fun isPassThrough(token: String): Boolean             // 안쪽 어댑터
}

// 어댑터가 만드는 값: private 생성자 + Builder + 같은 이름의 빌더 함수(NetworkInterceptorConfig와 같은 모양)
public class Header private constructor(builder: Builder) { public val name: String; public val value: String /* toBuilder(), Builder */ }
public class RequestHead private constructor(builder: Builder) { public val method: String; public val url: String; public val headers: List<Header>; public val body: BodyPresence }
public class ResponseHead private constructor(builder: Builder) { public val status: Int; public val headers: List<Header>; public val body: BodyPresence }
public enum class BodyPresence { NONE, READABLE, STREAMING, NOT_READABLE }
public class CapturedBody private constructor(builder: Builder) { public val bytes: ByteArray; public val byteCount: Long; public val isTruncated: Boolean }
public fun Header(block: Header.Builder.() -> Unit): Header            // RequestHead { }, ResponseHead { }, CapturedBody { }도 같다

public sealed interface RequestStep { public data object NeedBody : RequestStep }
public sealed interface ResponseStep { public data object NeedBody : ResponseStep }
public sealed interface RequestDecision : RequestStep {
    public class Proceed internal constructor(public val head: RequestHead, public val body: BodyChoice) : RequestDecision
    public class Respond internal constructor(public val status: Int, public val headers: List<Header>, public val bytes: ByteArray?) : RequestDecision
    public class Fail internal constructor(public val reason: AbortReason) : RequestDecision
}
public sealed interface ResponseDecision : ResponseStep {
    public class Deliver internal constructor(public val head: ResponseHead, public val body: BodyChoice) : ResponseDecision
    public class Fail internal constructor(public val reason: AbortReason) : ResponseDecision
}
public sealed interface BodyChoice {
    public data object Unchanged : BodyChoice
    public class Replaced internal constructor(public val bytes: ByteArray) : BodyChoice
    public data object None : BodyChoice
}
public enum class CallOutcome { COMPLETED, FAILED, CANCELLED }
public class AbortReason internal constructor(public val message: String)
```

- 진화 규칙(내 판단, 기준은 안정성·확장성): 어댑터가 만드는 값(`Header`, `RequestHead`, `ResponseHead`, `CapturedBody`)은 공개 생성자 없이 빌더로만 만든다. 필드를 더할 때는 기본값이 있는 빌더 속성을 더하므로, 이미 컴파일된 어댑터(#8 URLSession, 제3자)가 쓰는 생성자·메서드 시그니처가 바뀌지 않는다. 필수 필드(`method`, `url`, `body`, `status`, `bytes`, `Header.name`/`value`)를 빠뜨리면 `build()`가 `IllegalStateException`을 던진다. 코어만 만드는 값(결정들, `BodyChoice.Replaced`, `AbortReason`)은 `internal` 생성자라 필드를 더해도 getter만 는다. 어느 것도 data class가 아니다(`componentN`·`copy`가 필드마다 바뀐다).

- `url`은 어댑터가 정규형으로 넘긴다. 정규화 함수 `normalizeUrl(String): String`은 코어가 공개해 모든 어댑터가 같은 구현을 쓴다(#5, #8도 이 함수를 쓴다).
- 바디 상한 524288은 코어 상수 `BODY_CAPTURE_LIMIT`로 공개한다.
- sealed 계층에 새 결정(예: #12의 지연)을 더하면 어댑터의 `when`이 컴파일 경고를 낸다. 결정을 더하는 것은 계약 변경과 함께 어댑터를 같이 고치는 일이라 이것이 맞다. 데이터 클래스 대신 일반 클래스를 쓴 것은 필드를 더해도 `copy`·`componentN` 바이너리 호환이 깨지지 않게 하려는 것이다(내 판단).
- 취소: 어댑터는 suspend 중인 호출이 취소되면 `endCall(callId, CANCELLED)`을 부른다. 코어 함수 자체도 취소에 협조한다(대기 중 취소되면 그 호출의 중단점을 `ended`/`cancelled`로 끝냄).

### 엔진

호출마다 상태 객체를 둔다(`callId` → `CallState`). 상태에는 원래 요청 헤드(매칭 기준, 계약 6절 "매칭은 원래 값으로"), 현재 요청 값, 단계, 예약한 `remaining`이 있다.

- 요청 단계(`beginCall`): 연결 판정 → 미연결이면 시작 대기 대상인지 본다(맞는 `enabled` 규칙이 있고 창이 열려 있음) → 대상이 아니면 즉시 `Proceed(원래, Unchanged)`. 대상이면 창이 닫히거나 연결될 때까지 suspend. 창이 닫히면 로그를 남기고 규칙 없이 진행.
- 1단계 요청 `modify` → 2단계 요청 `breakpoint` → 3단계 `mock`을 계약 6절 순서대로 처리한다. 맞는 규칙 중 바디 내용이 필요한 것(`patchJson`, 실제로 멈출 중단점)이 있고 `BodyPresence.READABLE`이면 `NeedBody`를 돌려주고, `provideRequestBody`에서 이어서 처리한다.
- 응답 단계(`receiveResponse`): 연결을 따로 판정한다(대기하지 않음). 4단계 응답 `modify` → 5단계 응답 `breakpoint`.
- 단계 처리는 "단계 목록"으로 짜서, 새 `action.type`(지연, 실패 주입)은 목록에 단계를 끼워 넣어 더한다. 기존 단계의 코드를 바꾸지 않는다.
- 원자성: 한 규칙의 operation은 사본에 적용하고, 모두 성공하면 바꾼다. 실패하면 사본을 버리고 예약을 풀고 `lastError`를 남긴다.
- `remaining` 예약은 `RuleStore`가 한 잠금 아래서 한다. 같은 규칙에 동시에 맞은 호출 중 하나만 예약을 얻는다.
- 바디: 코어는 이벤트 Body(계약 4절, `encoding` 선택, 잘린 UTF-8 꼬리 처리, `byteCount`)를 만든다. 어댑터는 바이트만 넘긴다.
- 적중 갱신(`hitCount`, `lastHitAtMilliseconds`, `remaining`, `enabled`)과 `lastError`는 저장에 반영한다. 쓰기는 모아서(짧은 디바운스) 하되, 앱 종료 위험을 줄이려 `rules.set`·`rules.remove`는 바로 쓴다(내 판단).

### 연결과 구독자 (Gate)

- `isConnected`가 `false`로 바뀌면 대기 중 중단점을 모두 멈춘 시점의 원래 값으로 진행시키고 `ended`/`disconnected`를 낸다.
- 구독자 수는 `intercepts.observe` stream 수다. stream이 취소되면 줄인다.
- 시작 대기 창은 코어 생성 시각에 열린다. 창 안에서는 중단점이 연결과 구독자를 함께 기다린다.

### 중단점 대기열

- `CompletableDeferred`로 resume을 기다리고 타임아웃은 `withTimeout`. 끝나는 경로(resume, abort, timeout, cancelled, disconnected)는 원자적으로 하나만 이긴다. 진 경로의 resume은 `alreadyEnded`.
- `observe`: 구독 직후 대기 중인 중단점을 `remainingMilliseconds`를 다시 재서 `paused`로 보낸 뒤 실시간 이벤트를 보낸다. 구독 시작과 스냅샷 사이에 이벤트가 빠지거나 겹치지 않게 같은 잠금 아래서 등록한다.
- resume 검사(계약 9절)를 통과하지 못하면 `InvalidInputException`을 던지고 중단점은 계속 기다린다.

### 핸들러와 JSON

- 핸들러는 `suspend (JsonElement) -> JsonElement`, observe는 `Flow<JsonElement>`로 commonMain에 둔다. 플랫폼 등록은 이것을 Necto 타입으로 옮기기만 한다.
- 규칙은 받은 `JsonObject`를 그대로 보관하고, 코어가 쓰는 필드만 읽는다. 그래서 모르는 필드(새 버전 패널이 보낸 필드는 입력 스키마가 막지만, 새 버전 앱이 저장한 필드)는 보존된다.
- 직렬화 크기 검사(57344바이트)는 계약 3절 정의(공백 없음, 비ASCII와 `/` 이스케이프 없음)로 잰다. kotlinx-serialization 기본 출력이 이 정의와 같은지 테스트로 고정한다.
- 입력 거부는 commonMain `InvalidInputException(message)`. `:necto`가 `NectoBridgeError(INVALID_INPUT, message)`로 바꾼다.

### 저장 형식

```json
{ "formatVersion": 1, "rules": [ { "rule": { ...Rule... }, "hitCount": 0, "lastHitAtMilliseconds": 0, "lastError": { } } ] }
```

- 파일의 모르는 최상위 필드와 각 항목의 모르는 필드를 보존해 다시 쓴다.
- 쓰기는 임시 파일에 쓰고 이름을 바꿔 원자적으로 한다.
- 읽을 수 없는 파일: 로그를 남기고 빈 목록으로 시작한다. 원본은 `rules.json.corrupt-<epochMs>`로 옮겨 덮어쓰지 않는다(내 판단).
- `formatVersion`이 아는 값보다 크면: 읽을 수 있는 만큼 읽어 쓰되, 그 세션에는 파일을 다시 쓰지 않는다(읽기 전용). 이 버전이 모르는 형식으로 쓴 데이터를 옛 형식으로 덮어쓰면 새 버전 앱으로 돌아갔을 때 잃기 때문이다. 읽을 수 없으면 빈 목록으로 시작하고, 손상 파일로 보지 않아 옮기지도 덮어쓰지도 않는다(내 판단). 같은 버전 안의 모르는 필드는 보존 규칙대로 다시 쓴다(계약 8절 "저장 형식").
- Android 위치: `context.noBackupFilesDir/necto-network-interceptor/rules.json`(내 판단: 디버그 도구 데이터가 클라우드 백업에 섞이지 않게).
- iOS(iosMain): #7은 `NSFileManager`로 Application Support 아래에 같은 형식을 쓰는 구현을 둔다. 실제 연결은 #8에서 검증한다.

### Android 등록 (`:necto`)

```kotlin
public class NetworkInterceptorPlugin : NectoPlugin, AutoCloseable {   // close(): 플러그인이 만든 scope만 취소
    public constructor(context: Context)
    public constructor(context: Context, config: NetworkInterceptorConfig)
    public constructor(context: Context, reporting: NectoNetworkReporting?)
    public constructor(context: Context, config: NetworkInterceptorConfig, reporting: NectoNetworkReporting?)
    public val core: NetworkInterceptorCore
    override val id: String = "com.citytexi.network-interceptor"
    override val panel: NectoPluginPanel = NectoPluginPanel.resources("necto-panels/com.citytexi.network-interceptor", …)
    override fun register(necto: NectoRegistrar)
}
// 앱(debug 소스셋): NectoAndroid.start(app, listOf(NetworkInterceptorPlugin(app, networkPlugin)))
```

- `register`는 manifest의 operation 5개를 `handle`/`stream`으로 등록한다. 각 operation의 `inputSchema`·`outputSchema`는 패키지된 `manifest.json`에서 읽어 넘긴다(내 판단: 스키마 원본을 하나로 유지해 드리프트를 막음).
- 연결: `NectoSDK.status`를 구독해 `NectoSDK.host != null`을 `ConnectionState`로 바꾼다.
- 등록 실패(`NectoSDK.register`가 `false`)는 로그로 남긴다(계약 8절).
- 패널 리소스: Gradle 태스크가 `plugins/network-interceptor/panel/`의 빌드 출력을 Java 리소스 `necto-panels/com.citytexi.network-interceptor/`로 복사하고 `files.txt`를 쓴다. 패널(#4)이 아직 없으므로 #7에서는 manifest와 "패널 준비 중" 자리표시 `index.html`을 넣는다. #4가 머지되면 빌드 출력으로 바뀐다. 패키지된 manifest가 저장소의 `panel/manifest.json`과 다르면 빌드가 실패한다.
- 이 때문에 #5 본문의 "Gradle 모듈로 배포하고 패널 리소스를 포함한다"를 "core에 의존한다(패널 리소스와 Necto 등록은 `-necto`에 있다)"로 고친다. 등록과 패널은 같이 다녀야 하고, 등록은 앱에 하나여야 하기 때문이다.
- 디스크 저장 구현(`noBackupFilesDir`)은 Necto와 무관하므로 core androidMain에 둔다. `NetworkInterceptorPlugin`은 그것을 써서 코어를 만든다.

### Network 패널 보고

- 보고 대상은 규칙이 실제로 효과를 낸(`hitCount`가 오른) 호출이다(내 판단). 규칙이 없는 호출까지 보고하면 앱이 이미 쓰는 `OkHttpCapture`·`KtorCapture`와 겹쳐 같은 요청이 두 번 보인다. 바뀐 호출은 Necto 캡처가 앱이 받은 값과 다른 값(목은 아예 없음)을 보여 주므로 우리가 최종 값을 보고할 이유가 있다.
- 값은 계약 8절대로 앱이 실제로 받은 최종 값이다. 시작 레코드는 요청 단계가 끝날 때, 끝 레코드는 `endCall`에서 보낸다. 적중이 응답 단계에만 있는 호출은 시작 레코드를 응답 단계가 끝날 때(또는 `endCall`) 보낸다. 적중한 호출은 어느 경우든 레코드를 정확히 2건 보낸다.
- commonMain `CallReporter`가 플랫폼 중립 레코드를 받고, `:necto`가 `NectoNetworkRecord`로 바꾼다.

### Ktor 플러그인 (ktor commonMain)

```kotlin
public class NetworkInterceptorKtorConfig { public var core: NetworkInterceptorCore? = null }
public val NetworkInterceptorKtor: ClientPlugin<NetworkInterceptorKtorConfig>
// HttpClient(engine) { install(NetworkInterceptorKtor) { core = plugin.core } }
```

- `core`가 `null`이면 아무것도 하지 않는다. 릴리스 빌드에서는 코어를 만들지 않으면 된다.
- 앱 연결 방법: `NetworkInterceptorPlugin`(`-necto`)은 debug 소스셋에서만 만든다. main/commonMain의 `HttpClient` 설정은 `NetworkInterceptorCore?`만 받는다(debug에서 넣고 release에서 `null`). `:ktor`와 `:core`는 Necto 타입을 공개 API에 쓰지 않으므로 release에서도 컴파일된다. README에 Android 앱과 KMP 앱의 연결 예를 둔다.
- 위치: `HttpRequestPipeline.Send` 바로 앞에 끼운 requestPipeline 단계. `on(Send)`는 쓰지 않는다. Ktor는 `HttpRedirect`를 사용자 플러그인보다 먼저 설치하므로 `on(Send)` 훅은 리다이렉트 루프 안쪽이 되기 때문이다. 이 단계는 `HttpSend` 인터셉터(`HttpRedirect`, `HttpRequestRetry`) 전부의 바깥이라 설치 순서와 관계없이 앱 코드가 만든 요청으로 한 번 매칭하고 최종 응답에 규칙을 적용한다(계약 6절 "호출 단위"). 필요한 설치 순서는 없다.
- `expectSuccess`: 안쪽 체인은 `expectSuccess = false`로 돌려 서버의 오류 응답도 응답 규칙을 거치게 한다. 앱 요청이 `expectSuccess`이고 앱이 받는 최종 응답의 상태가 300 이상이면 플러그인이 그 상태에 맞는 Ktor 자체 응답 예외를 던진다.
- 요청: `HttpRequestBuilder`의 메서드, URL(정규화), 앱이 설정한 헤더로 `RequestHead`를 만든다. `BodyPresence`는 `OutgoingContent` 종류로 정한다(`NoContent` → NONE, `ProtocolUpgrade` → STREAMING, 그 밖 → READABLE).
- 바뀐 요청 헤드의 `Content-Type`: Ktor `ContentType`으로 파싱되면 바디의 content type으로 쓴다. 파싱되지 않는 값(`json`처럼 코어의 헤더 검사는 통과하지만 미디어 타입 형식이 아닌 값)은 버리지 않고 바디의 content 헤더로 그대로 보내고(엔진은 파싱된 content type이 없으면 이 헤더를 쓴다) `logger`에 WARN을 남긴다. 바이트 바디는 래퍼가 아니라 새 바이트 바디로 감싼다. OkHttp 엔진은 래퍼를 벗겨 원래 바디의 미디어 타입을 쓰므로, 래퍼로 두면 수정한 `Content-Type`이 원래 값으로 덮인다.
- `NeedBody`일 때만 요청 바디를 524288 + 1바이트까지 읽고, `Unchanged`면 읽은 앞부분과 나머지를 이어 원래 바디 전체를 보낸다.
- `Respond`(목): 서버로 보내지 않고 응답을 만든 뒤 그 헤드로 `receiveResponse`를 부른다.
- 응답: `NeedBody`일 때만 응답 바디를 읽는다. `Unchanged`면 앞부분과 나머지 채널을 이어 넘긴다. 바디 내용이 필요 없으면 스트리밍을 건드리지 않는다.
- 압축: 응답에 `Content-Encoding`이 있으면 Ktor가 디코더를 제공하는 인코딩(gzip, deflate)은 풀어서 코어에 넘긴다(계약 4절 "디코딩된 바이트"). 디코더가 없는 인코딩은 `NOT_READABLE`로 넘긴다. 디코더는 있지만 상한 안에서 다 읽은 바디가 풀리지 않으면(`gzip`이라 적고 평문을 보냄) 잘림이 아니라 볼 수 없는 바디다: `provideResponseBody` 대신 `provideResponseBodyUnavailable(callId, NOT_READABLE)`을 불러 `bodyNotReadable`로 실패시키고, 원래 바이트를 그대로 앱에 넘긴다. 상한을 넘는 압축 바디는 앞부분으로 풀 수 없으므로 지금처럼 빈 잘린 미리보기(`bodyTooLarge`)다. 디코더 유무는 내부 `expect` 함수 `supportsContentEncoding`이 정한다(Android는 gzip·deflate, iOS는 없음). `Replaced`면 `Content-Encoding`을 지우고 `Content-Length`를 맞춘다.
- `Fail`: `NetworkInterceptorAbortedException`(kotlinx-io `IOException` 하위, 메시지에 network-interceptor가 중단했다고 적음)을 던진다.
- 클라이언트가 바뀐 요청을 거부할 때: 코어의 URL 검사(계약 9절)는 모든 클라이언트의 규칙을 다 보지 못한다(전체 IDNA 매핑, 미할당 코드 포인트, bidi 규칙). 규칙이나 중단점 수정으로 바뀐 요청을 Ktor 파서나 엔진이 `IllegalArgumentException`으로 거부하면, 그 예외를 `cause`로 단 `NetworkInterceptorAbortedException`으로 호출을 실패시킨다. 앱이 만든 그대로인 요청에서 난 예외는 바꾸지 않는다(플러그인이 없을 때와 같다).
- `endCall`: 성공·실패·취소 모든 경로에서 정확히 한 번(`try/finally`, 취소는 `CancellationException`으로 구분).
- Ktor 내부 API(`@InternalAPI`) 사용은 최소화한다. 목 응답과 바뀐 응답을 만들 공개 API가 부족하면 쓰되, 쓰는 곳을 한 파일에 모으고 Ktor 버전 매트릭스 테스트로 지킨다(아래 "테스트").

### 한 호출 한 번 표식 (계약 6절에 더할 내용)

- 헤더 이름: `X-Necto-Interceptor-Pass`. 값: 코어가 만든 일회용 토큰(암호학적 난수 128비트, 소문자 16진 32자).
- 바깥 Ktor 어댑터는 플러그인 설치 때 엔진 설정을 검사해 "안쪽 어댑터 있음"을 한 번 정한다. 있으면 호출마다 `issuePassThroughToken(callId)`로 토큰을 받아 엔진에 넘기는 요청에 헤더로 붙인다. 없으면 붙이지 않는다.
  - OkHttp 엔진(androidMain): `OkHttpConfig.preconfigured?.interceptors`와, 새 `OkHttpClient.Builder()`에 `OkHttpConfig.config`를 적용한 결과의 `interceptors()` 중에 `NetworkInterceptorInnerAdapter`를 구현한 interceptor가 있으면 있음.
  - Darwin 엔진(iosMain): #8에서 정한다. #7은 "없음".
  - 그 밖의 엔진: 없음.
- 안쪽 어댑터(OkHttp #5, URLSession #6)는 요청에 이 헤더가 있으면 언제나 지운다. 지운 값이 `isPassThrough(token)`에서 `true`면 코어를 거치지 않고 통과시키고, `false`면(위조, 만료) 헤더를 지운 요청으로 보통 호출처럼 코어를 거친다.
- 토큰은 바깥 호출의 `endCall`까지 유효하고 여러 번 확인할 수 있다. 바깥 호출 안에서 Ktor가 엔진 요청을 여러 번 내도(리다이렉트, 재시도) 모두 통과해야 하기 때문이다.
- 표식 인터페이스 `NetworkInterceptorInnerAdapter`(core commonMain, 멤버 없는 marker interface)는 안쪽 어댑터 구현이 붙인다. 새 안쪽 어댑터는 이것만 구현하면 감지된다.
- 결과: 헤더는 안쪽 어댑터가 있는 체인에만 붙고, 안쪽 어댑터가 늘 지우므로 서버로 나가지 않는다. 위조 헤더는 토큰 확인에서 걸려 규칙을 건너뛸 수 없다.

계약 문서 변경: 6절 "한 호출에 한 번"의 "표식 방법은 Ktor 어댑터(#7)에서 정해 이 문서에 더한다"를 위 규칙(헤더 이름·토큰·유효 기간·안쪽 어댑터의 의무·바깥 어댑터의 감지 규칙)으로 바꾼다. 7절 `abort` 표의 Ktor 행을 `NetworkInterceptorAbortedException`(`IOException` 하위)으로 구체화한다. 둘 다 정해 두지 않았던 것을 정하는 것이라 기존 뜻을 바꾸지 않는다.

### 테스트

- core commonTest(JVM과 iOS 시뮬레이터에서 실행): URL 정규형 표, glob, 매칭, 9절 검사 전부, RFC 6902, 적용 순서 1–5단계, 원자성, `remaining` 예약 동시성, 시작 대기 창(가상 시간: 2900ms에 온 요청이 100ms 기다림 등), 구독자 없음 통과, 연결 끊김 해제, 중단점 타임아웃·resume 경쟁·`alreadyEnded`, observe 스냅샷, 바디 잘림과 `encoding` 선택, 저장 형식(모르는 필드 보존, 손상 파일, 높은 `formatVersion`).
- 계약 적합성: 핸들러 출력을 `panel/manifest.json`의 출력 스키마로 검사한다. 계약 문서의 예시 입력을 핸들러에 넣어 통과·거부를 확인한다.
- core androidUnitTest: 파일 저장(원자적 쓰기, 손상 파일).
- ktor commonTest: `MockEngine`으로 목, 요청·응답 `modify`, 중단점, 바디 버퍼링 조건(규칙 없으면 바디를 안 읽음), `Unchanged`에서 원래 바디 전체 전달, 취소 시 `endCall(CANCELLED)`, `abort` 예외.
- ktor androidUnitTest: OkHttp 엔진 + `MockWebServer`로 리다이렉트를 따라간 최종 응답에만 응답 규칙 적용, 원래 요청으로 한 번 매칭, `HttpRequestRetry`와의 순서, gzip 응답의 디코딩·재인코딩, 표식(가짜 안쪽 어댑터 interceptor가 토큰을 받고 헤더가 서버에 닿지 않음; 안쪽 어댑터가 없으면 헤더를 안 붙임).
- Ktor 버전 매트릭스: `-PktorTestVersion=<최신 3.x>`로 JVM 테스트(commonTest의 JVM 실행, androidUnitTest)를 새 Ktor 런타임에서 돌린다(Necto와 같은 방식). 컴파일은 3.0.3. iOS는 3.0.3만. CI에서 3.0.3과 최신 3.x 둘 다.
- `:necto` 단위 테스트: 가짜 `NectoRegistrar`로 operation 5개, 스키마, 에러 변환, 연결 연동, 패널 리소스 인덱스.
- 릴리스 구성 확인: `:ktor`의 런타임 의존 그래프에 Necto 아티팩트가 없음을 검사하는 테스트(또는 Gradle 검사)를 둔다.

## 빌더에게 남긴 것

- Ktor `Send` 훅에서 목 응답·바뀐 응답을 만드는 구체 방법(공개 API 우선, 내부 API는 한 파일에 격리).
- `NectoNetworkRecord` 필드 매핑의 세부(헤더 맵 병합 등).
- 저장 디바운스 시간, 로그 문구.
- Necto JitPack 의존의 정확한 태그(작업 시점의 최신 릴리스).
- 패널 리소스 Gradle 태스크의 구현.

## 함께 고칠 것

- 계약 문서 6절·7절(위 "계약 문서 변경").
- #5 본문: 패널 리소스와 Necto 등록은 `-necto`에 있고, OkHttp 어댑터는 core에만 의존한다.
- #8 본문: Swift 쪽 Necto 등록이 `-necto`와 같은 역할이다.
- Maven Central 배포 이슈를 Deploy 템플릿으로 새로 만든다(#7 머지 뒤).
