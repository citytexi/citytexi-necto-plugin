package io.github.citytexi.necto.networkinterceptor.internal

/**
 * Contract section 5 glob: `*` any run, `?` one Unicode code point, `\` escapes the next code point.
 * A surrogate pair is one character everywhere. Linear-ish, no recursion.
 */
internal object Glob {
    fun isValid(pattern: String): Boolean {
        var i = 0
        while (i < pattern.length) {
            if (pattern[i] == '\\') {
                if (i + 1 >= pattern.length) return false
                i++
            }
            i += codePointLength(pattern, i)
        }
        return true
    }

    fun matches(
        pattern: String,
        text: String,
    ): Boolean {
        if (!isValid(pattern)) return false
        var p = 0
        var t = 0
        var starP = -1
        var starT = 0
        while (t < text.length) {
            if (p < pattern.length && pattern[p] == '*') {
                starP = ++p
                starT = t
                continue
            }
            val textLength = codePointLength(text, t)
            var matched = false
            var next = p
            if (p < pattern.length) {
                when (pattern[p]) {
                    '\\' -> {
                        val length = codePointLength(pattern, p + 1)
                        matched = sameCodePoint(pattern, p + 1, length, text, t, textLength)
                        next = p + 1 + length
                    }
                    '?' -> {
                        matched = true
                        next = p + 1
                    }
                    else -> {
                        val length = codePointLength(pattern, p)
                        matched = sameCodePoint(pattern, p, length, text, t, textLength)
                        next = p + length
                    }
                }
            }
            if (matched) {
                p = next
                t += textLength
            } else if (starP >= 0) {
                p = starP
                starT += codePointLength(text, starT)
                t = starT
            } else {
                return false
            }
        }
        while (p < pattern.length && pattern[p] == '*') p++
        return p == pattern.length
    }

    /** 2 for a surrogate pair starting at [i], else 1. A lone surrogate counts as one character. */
    private fun codePointLength(
        s: String,
        i: Int,
    ): Int = if (s[i].isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) 2 else 1

    private fun sameCodePoint(
        a: String,
        ai: Int,
        aLength: Int,
        b: String,
        bi: Int,
        bLength: Int,
    ): Boolean {
        if (aLength != bLength) return false
        for (k in 0 until aLength) if (a[ai + k] != b[bi + k]) return false
        return true
    }
}
