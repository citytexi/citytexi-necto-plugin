package io.github.citytexi.necto.networkinterceptor.internal

/** The length of an RFC 3492 punycode encoding, for the label length limit of [IdnHostSyntax]. */
internal object Punycode {
    // RFC 3492 section 5 parameter values for punycode.
    private const val BASE = 36
    private const val TMIN = 1
    private const val TMAX = 26
    private const val SKEW = 38
    private const val DAMP = 700
    private const val INITIAL_BIAS = 72
    private const val INITIAL_N = 128

    /** Code points below this are basic (ASCII) and copied as they are. */
    private const val FIRST_NON_BASIC = 0x80

    /**
     * Length of the RFC 3492 punycode encoding of [label] (without the `xn--` prefix), or `null` when it is longer
     * than [limit] or overflows. Stops in the round the length passes [limit]: a full encoding costs distinct code points
     * x label length, and a label from the panel can hold thousands of code points.
     */
    fun encodedLength(
        label: String,
        limit: Int,
    ): Int? {
        // Every code point adds at least one output character, so a label with more code points cannot fit.
        if (IdnHostSyntax.codePointCountAtMost(label, limit) == null) return null
        val input = IdnHostSyntax.codePoints(label)
        val basic = input.count { it < FIRST_NON_BASIC }
        return deltasLength(input, basic, if (basic > 0) basic + 1 else 0, limit)
    }

    private fun adapt(
        deltaIn: Long,
        numPoints: Int,
        first: Boolean,
    ): Int {
        var delta = if (first) deltaIn / DAMP else deltaIn / 2
        delta += delta / numPoints
        var k = 0
        while (delta > ((BASE - TMIN) * TMAX) / 2) {
            delta /= BASE - TMIN
            k += BASE
        }
        return (k + ((BASE - TMIN + 1) * delta) / (delta + SKEW)).toInt()
    }

    /**
     * [start] (the basic code points and their delimiter) plus the length of the encoded deltas of the non-basic code
     * points, or `null` when it passes [limit] or a delta overflows. Stops after the round in which the length
     * passes [limit].
     */
    private fun deltasLength(
        input: List<Int>,
        basic: Int,
        start: Int,
        limit: Int,
    ): Int? {
        var length = start
        var n = INITIAL_N
        var delta = 0L
        var bias = INITIAL_BIAS
        var handled = basic
        while (handled < input.size && length <= limit) {
            val m = input.filter { it >= n }.min()
            delta += (m - n).toLong() * (handled + 1)
            if (delta > Int.MAX_VALUE) return null
            n = m
            for (code in input) {
                if (code < n) delta++
                if (code == n) {
                    length += deltaDigits(delta, bias)
                    bias = adapt(delta, handled + 1, handled == basic)
                    delta = 0
                    handled++
                }
            }
            delta++
            n++
        }
        return length.takeIf { it <= limit }
    }

    /** The number of base-36 digits RFC 3492 writes for [delta] with [bias]. */
    private fun deltaDigits(
        delta: Long,
        bias: Int,
    ): Int {
        var digits = 1
        var q = delta
        var k = BASE
        var t = threshold(k, bias)
        while (q >= t) {
            digits++
            q = (q - t) / (BASE - t)
            k += BASE
            t = threshold(k, bias)
        }
        return digits
    }

    private fun threshold(
        k: Int,
        bias: Int,
    ): Int = (k - bias).coerceIn(TMIN, TMAX)
}
