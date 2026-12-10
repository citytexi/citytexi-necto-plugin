@file:kotlin.jvm.JvmName("UrlNormalizerKt")

package io.github.citytexi.necto.networkinterceptor

/** Normalizes [url] to the contract's URL normal form (contract section 4). */
public fun normalizeUrl(url: String): String {
    val noFragment = url.substringBefore('#')
    val schemeEnd = noFragment.indexOf(SCHEME_SEPARATOR)
    if (schemeEnd <= 0) return noFragment
    val scheme = noFragment.substring(0, schemeEnd).lowercase()
    val rest = noFragment.substring(schemeEnd + SCHEME_SEPARATOR.length)
    val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' }.let { if (it < 0) rest.length else it }
    val authority = normalizeAuthority(scheme, rest.substring(0, authorityEnd))
    var tail = rest.substring(authorityEnd)
    if (!tail.startsWith('/')) tail = "/$tail"
    return "$scheme://$authority${normalizePercent(tail)}"
}

private fun normalizeAuthority(
    scheme: String,
    authority: String,
): String {
    val at = authority.lastIndexOf('@')
    val userInfo = if (at >= 0) authority.substring(0, at + 1) else ""
    val hostPort = authority.substring(at + 1)
    val portColon = hostPort.lastIndexOf(':')
    val hasPort = portColon >= 0 && !hostPort.substring(portColon).contains(']')
    val host = (if (hasPort) hostPort.substring(0, portColon) else hostPort).lowercase()
    val port = if (hasPort) hostPort.substring(portColon + 1) else ""
    val isDefault =
        port.isEmpty() ||
            (scheme == "http" && port == "80") ||
            (scheme == "https" && port == "443")
    return userInfo + host + if (isDefault) "" else ":$port"
}

private fun normalizePercent(s: String): String {
    if (!s.contains('%')) return s
    val out = StringBuilder(s.length)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        val hi = if (c == '%') hexValue(s.getOrNull(i + 1)) else -1
        val lo = if (hi >= 0) hexValue(s.getOrNull(i + 2)) else -1
        if (c == '%' && hi >= 0 && lo >= 0) {
            val ch = (hi * HEX_RADIX + lo).toChar()
            if (isUnreserved(ch)) out.append(ch) else out.append('%').append(HEX[hi]).append(HEX[lo])
            i += PERCENT_ESCAPE_LENGTH
        } else {
            out.append(c)
            i++
        }
    }
    return out.toString()
}

private const val HEX = "0123456789ABCDEF"

private const val SCHEME_SEPARATOR = "://"

private const val HEX_RADIX = 16

/** The value of hex digit `a` (or `A`). */
private const val HEX_LETTER_BASE = 10

/** `%` and two hex digits. */
private const val PERCENT_ESCAPE_LENGTH = 3

private fun hexValue(c: Char?): Int =
    when (c) {
        null -> -1
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + HEX_LETTER_BASE
        in 'A'..'F' -> c - 'A' + HEX_LETTER_BASE
        else -> -1
    }

private fun isUnreserved(c: Char): Boolean = c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '.' || c == '_' || c == '~'
