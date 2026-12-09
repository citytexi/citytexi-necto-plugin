package io.github.citytexi.necto.networkinterceptor.internal

/** The IDN host name part of [HttpUrlSyntax.isAbsoluteHttpUrl]: percent-decoding, labels, nameprep prohibitions. */
internal object IdnHostSyntax {
    /** RFC 1035 / RFC 5890: a label is at most 63 octets and a name at most 253 in ASCII form. */
    private const val MAX_LABEL_LENGTH = 63
    private const val MAX_HOST_LENGTH = 253

    /** RFC 3490 ACE prefix of a punycode label. */
    private const val ACE_PREFIX = "xn--"

    /** First code point that is not ASCII. */
    internal const val FIRST_NON_ASCII = 0x80

    /** Hex digits (`%HH` escapes, RFC 3454 tables); a `%HH` escape is 3 characters. */
    private const val HEX_RADIX = 16
    private const val PERCENT_ESCAPE_LENGTH = 3

    /** UTF-16 surrogate pair decoding. */
    private const val FIRST_SUPPLEMENTARY = 0x10000
    private const val HIGH_SURROGATE_START = 0xD800
    private const val LOW_SURROGATE_START = 0xDC00
    private const val SURROGATE_BITS = 10

    // RFC 3491 (nameprep) prohibited output: RFC 3454 tables C.1.2 to C.9, written as in the RFC (hex code points,
    // `-` for a range). ASCII (tables C.1.1 and C.2.1) is checked separately by isRegNameAscii.

    /** RFC 3454 table C.1.2: non-ASCII space characters. */
    private const val TABLE_C_1_2 = "00A0 1680 2000-200B 202F 205F 3000"

    /** RFC 3454 table C.2.2: non-ASCII control characters. */
    private const val TABLE_C_2_2 = "0080-009F 06DD 070F 180E 200C-200D 2028-2029 2060-2063 206A-206F FEFF FFF9-FFFC 1D173-1D17A"

    /** RFC 3454 table C.3: private use. */
    private const val TABLE_C_3 = "E000-F8FF F0000-FFFFD 100000-10FFFD"

    /** RFC 3454 table C.4: non-character code points. */
    private const val TABLE_C_4 =
        "FDD0-FDEF FFFE-FFFF 1FFFE-1FFFF 2FFFE-2FFFF 3FFFE-3FFFF 4FFFE-4FFFF 5FFFE-5FFFF 6FFFE-6FFFF 7FFFE-7FFFF " +
            "8FFFE-8FFFF 9FFFE-9FFFF AFFFE-AFFFF BFFFE-BFFFF CFFFE-CFFFF DFFFE-DFFFF EFFFE-EFFFF FFFFE-FFFFF 10FFFE-10FFFF"

    /** RFC 3454 table C.5: surrogate codes. A lone one is left after decoding pairs. */
    private const val TABLE_C_5 = "D800-DFFF"

    /** RFC 3454 table C.6: inappropriate for plain text. */
    private const val TABLE_C_6 = "FFF9-FFFD"

    /** RFC 3454 table C.7: inappropriate for canonical representation. */
    private const val TABLE_C_7 = "2FF0-2FFB"

    /** RFC 3454 table C.8: change display properties or deprecated. */
    private const val TABLE_C_8 = "0340-0341 200E-200F 202A-202E 206A-206F"

    /** RFC 3454 table C.9: tagging characters. */
    private const val TABLE_C_9 = "E0001 E0020-E007F"

    private val PROHIBITED: List<IntRange> =
        listOf(TABLE_C_1_2, TABLE_C_2_2, TABLE_C_3, TABLE_C_4, TABLE_C_5, TABLE_C_6, TABLE_C_7, TABLE_C_8, TABLE_C_9)
            .flatMap { table -> table.split(' ') }
            .map { entry -> entry.substringBefore('-').toInt(HEX_RADIX)..entry.substringAfter('-').toInt(HEX_RADIX) }

    /** See [HttpUrlSyntax.isAbsoluteHttpUrl]: a reg-name host, percent-decoded, checked as an IDN host name. */
    fun isIdnHost(raw: String): Boolean {
        val total = percentDecodeUtf8(raw)?.let { hostAsciiLength(it) }
        return total != null && total <= MAX_HOST_LENGTH
    }

    /** The code points of [text]; a lone surrogate stays as its own code. */
    fun codePoints(text: String): List<Int> {
        val codes = ArrayList<Int>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
                codes.add(
                    FIRST_SUPPLEMENTARY + ((c.code - HIGH_SURROGATE_START) shl SURROGATE_BITS) + (text[i + 1].code - LOW_SURROGATE_START),
                )
                i += 2
            } else {
                codes.add(c.code)
                i++
            }
        }
        return codes
    }

    /** The number of code points in [text], or `null` as soon as it is more than [max]. */
    fun codePointCountAtMost(
        text: String,
        max: Int,
    ): Int? {
        var count = 0
        var i = 0
        while (i < text.length) {
            i += if (text[i].isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) 2 else 1
            if (++count > max) return null
        }
        return count
    }

    /**
     * The ASCII length of the whole host name (labels plus the dots between them), or `null` when a label is not
     * allowed.
     */
    private fun hostAsciiLength(host: String): Int? {
        // IDNA separators: full stop and the ideographic, fullwidth and halfwidth full stops.
        val labels = host.split('.', '。', '．', '｡').let { if (it.size > 1 && it.last().isEmpty()) it.dropLast(1) else it }
        var total = labels.size - 1
        for (label in labels) total += labelAsciiLength(label) ?: return null
        return total
    }

    /** The length of [label] in ASCII form (punycode with [ACE_PREFIX] when not ASCII), or `null` when it is not allowed. */
    private fun labelAsciiLength(label: String): Int? {
        val codes = codePoints(label)
        val allowed =
            label.isNotEmpty() &&
                codes.all { if (it < FIRST_NON_ASCII) isRegNameAscii(it.toChar()) else !isNameprepProhibited(it) }
        val length =
            when {
                !allowed -> null
                codes.all { it < FIRST_NON_ASCII } -> label.length
                label.startsWith(ACE_PREFIX, ignoreCase = true) -> null
                else -> Punycode.encodedLength(label.lowercase(), limit = MAX_LABEL_LENGTH - ACE_PREFIX.length)?.plus(ACE_PREFIX.length)
            }
        return length?.takeIf { it <= MAX_LABEL_LENGTH }
    }

    private fun isRegNameAscii(c: Char): Boolean = c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "-._~!$&'()*+,;="

    /** `%HH` escapes decoded as UTF-8; null when an escape is malformed or the bytes are not UTF-8. */
    private fun percentDecodeUtf8(text: String): String? =
        if ('%' !in text) {
            text
        } else {
            percentDecodeBytes(text)?.let { bytes ->
                runCatchingNonFatal { bytes.decodeToString(throwOnInvalidSequence = true) }
                    .getOrElse { e -> if (e is CharacterCodingException) null else throw e }
            }
        }

    /** The bytes of [text] with every `%HH` escape decoded, or null when an escape is malformed. */
    private fun percentDecodeBytes(text: String): ByteArray? {
        val bytes = ArrayList<Byte>()
        var valid = true
        var i = 0
        while (valid && i < text.length) {
            if (text[i] == '%') {
                val escaped = escapedByteAt(text, i + 1)
                if (escaped == null) valid = false else bytes.add(escaped)
                i += PERCENT_ESCAPE_LENGTH
            } else {
                bytes.addAll(text.substring(i, i + 1).encodeToByteArray().toList())
                i++
            }
        }
        return if (valid) bytes.toByteArray() else null
    }

    /** The byte of the two hex digits at [start], or null when they are missing or not hex. */
    private fun escapedByteAt(
        text: String,
        start: Int,
    ): Byte? {
        val hex = if (start + 1 < text.length) text.substring(start, start + 2) else ""
        // Explicit ASCII check: toIntOrNull(16) alone also takes a sign and, on the JVM, non-ASCII digits.
        val isHex = hex.isNotEmpty() && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        return if (isHex) hex.toInt(HEX_RADIX).toByte() else null
    }

    private fun isNameprepProhibited(code: Int): Boolean = PROHIBITED.any { code in it }
}
