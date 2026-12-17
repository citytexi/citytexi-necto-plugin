# citytexi-necto-plugin

[Necto](https://github.com/toss/necto)에 설치해 쓰는 개인 커스텀 플러그인 모음이다.

Toss/Viva Republica와 관계없는 비공식 플러그인이다.

## 라이선스

MIT. [LICENSE](LICENSE)를 본다.

## network-interceptor

앱의 HTTP 호출에 규칙(헤더·바디 수정, 목 응답, 중단점)을 적용하는 Necto 플러그인이다. 규칙 형식과 동작은 [계약 문서](plugins/network-interceptor/contract.md)를 따른다. 앱에 붙이는 Kotlin Multiplatform 라이브러리는 [`plugins/network-interceptor/kmp`](plugins/network-interceptor/kmp)에 있다.

| 모듈 | 좌표 | 내용 |
|---|---|---|
| `:core` | `io.github.citytexi:network-interceptor-core` | 규칙 엔진. Necto에 의존하지 않는다 |
| `:ktor` | `io.github.citytexi:network-interceptor-ktor` | Ktor `HttpClient` 플러그인 |
| `:necto` | `io.github.citytexi:network-interceptor-necto` | Necto 등록과 패널. Android 전용 |

### 저장소

```kotlin
repositories {
    mavenCentral()
    maven("https://jitpack.io") // com.github.toss.necto (Necto SDK)
}
```

### Android 앱

Necto 연결은 debug에서만 만든다. main의 `HttpClient` 설정은 `NetworkInterceptorCore?`만 받고, release에서는 `null`이면 된다.

```kotlin
// app/build.gradle.kts
dependencies {
    debugImplementation("io.github.citytexi:network-interceptor-necto:0.1.0")
    implementation("io.github.citytexi:network-interceptor-ktor:0.1.0")
}
```

```kotlin
// debug 소스셋: Necto에 플러그인을 등록하고 코어를 넘긴다
val plugin = NetworkInterceptorPlugin(app)
NectoAndroid.start(app, listOf(plugin))
val debugCoreOrNull: NetworkInterceptorCore? = plugin.core

// main 소스셋: release에서는 null
val client = HttpClient(OkHttp) {
    install(NetworkInterceptorKtor) { core = debugCoreOrNull }
}
```

플러그인과 코어는 앱 수명 동안 하나만 만든다(`Application.onCreate` 같은 곳). `config.scope`를 넘기지 않으면 플러그인이 자기 scope를 만들어 연결 추적과 타이머를 돌린다. 도중에 버리는 플러그인·코어는 `close()`를 불러 그 scope를 끝낸다. 넘긴 scope는 호출한 쪽 것이라 `close()`가 취소하지 않는다.

### KMP 앱

`commonMain`의 `HttpClient` 설정은 `NetworkInterceptorCore?`만 받는다. `:ktor`와 `:core`는 Necto 타입을 공개 API에 쓰지 않아 release에서도 컴파일된다. Necto 연결(`:necto`)은 Android debug에서만 만들어 코어를 넘긴다.

```kotlin
// commonMain
fun createClient(core: NetworkInterceptorCore?): HttpClient = HttpClient {
    install(NetworkInterceptorKtor) { this.core = core }
}
```

### Ktor 플러그인

설치 순서는 상관없다. 플러그인은 `HttpRequestPipeline.Send` 앞 단계에서 일해서, 리다이렉트와 재시도는 어느 쪽이든 한 호출 안의 일이다.

알려진 한계:

- 직접 만든 `HttpResponseValidator { validateResponse { ... } }`는 규칙이 적용되기 전의 서버 응답을 본다.
- 목 응답으로 만든 3xx는 따라가지 않는다.
- 중단점에서 멈춘 시간은 `HttpTimeout`이 세지 않는다.
- `expectSuccess`일 때 실패 응답 예외(`ResponseException`)는 플러그인이 체인 밖에서 던지므로 `HttpRequestRetry`의 `retryOnException`은 이 예외를 보지 않는다. `retryOnServerErrors`는 영향이 없다.
- 목 응답이나 바꾼 응답은 `receivePipeline`을 보는 관찰자(예: `Logging`의 응답 훅)에 보이지 않는다.
- iOS에서는 `Content-Encoding`이 있는 응답을 당분간 읽을 수 없는 바디로 보고한다(Darwin 후속 작업 #8).

### OkHttp 어댑터

`io.github.citytexi:network-interceptor-okhttp`는 OkHttp application `Interceptor`다. `network-interceptor-core`에만 의존하고, OkHttp 4.12.0 이상이 필요하다(4.12.x에서 검증). Ktor와 마찬가지로 Necto 연결은 debug에서만 만들고, release에서는 `null`을 넘긴다. `null`이면 아무 규칙도 적용하지 않는다.

```kotlin
// app/build.gradle.kts
dependencies {
    debugImplementation("io.github.citytexi:network-interceptor-necto:0.1.0")
    implementation("io.github.citytexi:network-interceptor-okhttp:0.1.0")
}
```

```kotlin
// debug 소스셋: NetworkInterceptorPlugin(app).core / release: null
val client = OkHttpClient.Builder()
    // 앱의 다른 application interceptor 뒤에 둔다. 앱이 실제로 보내는 요청을 본다
    .addInterceptor(NetworkInterceptorOkHttp(debugCoreOrNull))
    .build()
```

- `addInterceptor`로 붙인다. `addNetworkInterceptor`로 붙이면 리다이렉트마다 다시 매칭되므로 규칙을 적용하지 않고 경고 로그만 남긴다.
- 리다이렉트, 재시도, 인증 재요청은 한 호출 안의 일이다. 요청은 한 번 매칭하고, 응답 규칙은 최종 응답에 적용한다.
- 중단점에서 기다리는 동안 OkHttp 스레드가 막힌다. `Call.cancel()`이나 `callTimeout`으로 취소하면 50ms 안에 풀리고 `IOException("Canceled")`로 끝난다.
- `abort`는 `NetworkInterceptorAbortedException`(`IOException` 하위)으로 끝난다. `enqueue` 호출에서는 `onFailure`로 간다.
- Ktor OkHttp 엔진에 이 인터셉터를 붙이면 Ktor 플러그인이 규칙을 한 번만 적용하고, 이 인터셉터는 그 호출을 그대로 통과시킨다.
- 앱이 `Accept-Encoding`을 직접 단 응답은 gzip·deflate만 풀어서 규칙에 넘긴다. 그 밖의 인코딩(`br` 등)은 바디를 읽을 수 없는 것으로 본다.
