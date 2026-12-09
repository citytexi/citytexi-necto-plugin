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
    ): Boolean = isValid(pattern) && validPatternMatches(pattern, text)

    /** [matches] for a [pattern] that [isValid]. */
    private fun validPatternMatches(
        pattern: String,
        text: String,
    ): Boolean {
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
                        matched =
                            sameCodePoint(CodePointCursor(pattern, p + 1, length), CodePointCursor(text, t, textLength))
                        next = p + 1 + length
                    }
                    '?' -> {
                        matched = true
                        next = p + 1
                    }
                    else -> {
                        val length = codePointLength(pattern, p)
                        matched = sameCodePoint(CodePointCursor(pattern, p, length), CodePointCursor(text, t, textLength))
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
        a: CodePointCursor,
        b: CodePointCursor,
    ): Boolean = a.length == b.length && (0 until a.length).all { k -> a.text[a.index + k] == b.text[b.index + k] }
}
