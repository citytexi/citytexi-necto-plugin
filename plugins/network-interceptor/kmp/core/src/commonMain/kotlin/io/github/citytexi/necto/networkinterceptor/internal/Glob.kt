package io.github.citytexi.necto.networkinterceptor.internal

/** Contract section 5 glob: `*` any run, `?` one char, `\` escapes the next char. Linear-ish, no recursion. */
internal object Glob {
    fun isValid(pattern: String): Boolean {
        var i = 0
        while (i < pattern.length) {
            if (pattern[i] == '\\') {
                if (i + 1 >= pattern.length) return false
                i++
            }
            i++
        }
        return true
    }

    fun matches(pattern: String, text: String): Boolean {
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
            var literal = false
            var pc = '\u0000'
            var next = p
            if (p < pattern.length) {
                if (pattern[p] == '\\') {
                    pc = pattern[p + 1]
                    literal = true
                    next = p + 2
                } else {
                    pc = pattern[p]
                    literal = pc != '?'
                    next = p + 1
                }
            }
            if (p < pattern.length && (!literal || pc == text[t])) {
                p = next
                t++
            } else if (starP >= 0) {
                p = starP
                t = ++starT
            } else {
                return false
            }
        }
        while (p < pattern.length && pattern[p] == '*') p++
        return p == pattern.length
    }
}
