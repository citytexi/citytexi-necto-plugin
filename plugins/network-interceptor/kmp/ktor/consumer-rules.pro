# R8 rules for apps that use network-interceptor-ktor. Shipped in the AAR; AGP applies them to the app.
# Ktor's OkHttp engine ships no rules of its own. Keep this file narrow: every rule below is for one thing the
# library's code does (EngineInspection.android.kt), and ConsumerRulesTest checks that the two stay in step.

# engineHasInnerAdapter reads Ktor's internal OkHttpConfig.config (the `config { }` block) by reflection: its JVM
# getter getConfig$<module>, else its backing field. Keep both names when the class is in the app.
-keepclassmembers class io.ktor.client.engine.okhttp.OkHttpConfig {
    *** getConfig$*();
    *** config;
}

# The OkHttp engine is optional (compileOnly). An app on another engine has none of these classes; the code that
# names them runs only after it found an OkHttp engine. Without these, R8 fails such an app on missing classes.
-dontwarn io.ktor.client.engine.okhttp.OkHttpConfig
-dontwarn io.ktor.client.engine.okhttp.OkHttpEngine
-dontwarn okhttp3.Interceptor
-dontwarn okhttp3.OkHttpClient
-dontwarn okhttp3.OkHttpClient$Builder
