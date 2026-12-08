package io.github.citytexi.necto.networkinterceptor

import kotlin.test.Test
import kotlin.test.assertEquals

class LimitsTest {
    @Test
    fun limitsMatchContract() {
        assertEquals("com.citytexi.network-interceptor", PLUGIN_ID)
        assertEquals(524_288, BODY_CAPTURE_LIMIT)
        assertEquals(57_344, INPUT_BYTE_LIMIT)
        assertEquals("X-Necto-Interceptor-Pass", PASS_THROUGH_HEADER)
    }
}
