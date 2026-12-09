package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.BODY_CAPTURE_LIMIT
import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.fail
import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.str
import kotlinx.serialization.json.JsonObject
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Decodes a contract Body object (`encoding`, `data`) to bytes; shared by validation and the stages. */
internal object BodyDecoder {
    /** Decodes a Body object to its bytes; enforces encoding match and the 524288 byte cap. */
    @OptIn(ExperimentalEncodingApi::class)
    fun decode(body: JsonObject): ByteArray {
        val encoding = str(body["encoding"], "body.encoding")
        val data = str(body["data"], "body.data")
        val bytes =
            when (encoding) {
                "utf8" -> data.encodeToByteArray()
                "base64" ->
                    runCatchingNonFatal { Base64.Default.decode(data) }
                        .getOrElse { e -> if (e is IllegalArgumentException) fail("body.data is not valid base64") else throw e }
                else -> fail("body.encoding must be utf8 or base64")
            }
        if (bytes.size > BODY_CAPTURE_LIMIT) fail("body is ${bytes.size} bytes after decoding, over the $BODY_CAPTURE_LIMIT byte limit")
        return bytes
    }
}
