@file:kotlin.jvm.JvmName("LimitsKt")

package io.github.citytexi.necto.networkinterceptor

public const val PLUGIN_ID: String = "com.citytexi.network-interceptor"
public const val BODY_CAPTURE_LIMIT: Int = 524_288
public const val INPUT_BYTE_LIMIT: Int = 57_344
public const val PASS_THROUGH_HEADER: String = "X-Necto-Interceptor-Pass"
