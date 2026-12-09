package io.github.citytexi.necto.networkinterceptor.internal

/** The absolute http·https URL check of contract section 9; IDN host names are checked by [IdnHostSyntax]. */
internal object HttpUrlSyntax {
    private const val SCHEME_SEPARATOR = "://"
    private val HTTP_SCHEMES = setOf("http", "https")

    /** C0 controls end below this code; DEL is the one control after them. */
    private const val FIRST_PRINTABLE = 0x20
    private const val DEL = 0x7f

    /** First code point that is not ASCII. */
    private const val FIRST_NON_ASCII = 0x80

    private const val MAX_PORT = 65535

    /** Decimal digits of [MAX_PORT]; a longer port (after leading zeros) is out of range. */
    private const val MAX_PORT_DIGITS = 5

    /** RFC 4291 section 2.2: 8 groups of 16 bits, 1 to 4 hex digits each. */
    private const val IPV6_GROUPS = 8
    private const val MAX_HEX_GROUP_DIGITS = 4

    /** An IPv4 tail stands for the last 2 groups of an IPv6 address. */
    private const val IPV4_TAIL_GROUPS = 2

    private const val IPV4_OCTETS = 4
    private const val MAX_OCTET_DIGITS = 3
    private const val MAX_OCTET = 255

    /**
     * An absolute http or https URL whose authority the HTTP client adapters parse the same way (contract section 9
     * "파싱되는 절대 http·https URL"). Checked:
     * - RFC 3986 authority characters only (non-ASCII allowed for IDN hosts), at most one `@`, no `[`/`]` in userinfo.
     * - A port that is empty or a number from 1 to 65535. Port 0 is refused because Ktor reads it as "not set" and
     *   would send the call to the scheme's default port instead.
     * - A bracketed host must be an IPv6 address in RFC 4291 text form (no zone ID, no IPvFuture).
     * - Any other host is percent-decoded first (every `%` must start a `%HH` escape and the bytes must be UTF-8),
     *   and the result must be an IDN host name: only unreserved, sub-delims or non-ASCII characters, no empty label
     *   (one trailing dot is allowed), each label at most 63 characters in its ASCII form (punycode for non-ASCII
     *   labels), the whole name at most 253, no code points that IDNA nameprep prohibits, and no `xn--` prefix on a
     *   non-ASCII label.
     *
     * Not checked, because pure common Kotlin has no Unicode tables for it: the full nameprep mapping and
     * normalization, unassigned code points, and the IDNA bidi rule. A client may still refuse such a host; the
     * adapter has to turn that into a call failure.
     */
    fun isAbsoluteHttpUrl(url: String): Boolean {
        val schemeEnd = url.indexOf(SCHEME_SEPARATOR)
        return schemeEnd >= 0 &&
            url.substring(0, schemeEnd).lowercase() in HTTP_SCHEMES &&
            url.none { it.isWhitespace() || it.code < FIRST_PRINTABLE || it.code == DEL } &&
            isValidAuthority(url.substring(schemeEnd + SCHEME_SEPARATOR.length).takeWhile { it != '/' && it != '?' && it != '#' })
    }

    /** RFC 4291 section 2.2 text form: up to 8 groups of 1-4 hex digits, one `::`, an optional dotted IPv4 tail. */
    private fun isIpv6Literal(text: String): Boolean {
        val doubleColon = text.indexOf("::")
        val compressed = doubleColon >= 0
        val head = if (compressed) text.substring(0, doubleColon) else text
        val tail = if (compressed) text.substring(doubleColon + 2) else ""
        val groups = (if (head.isEmpty()) emptyList() else head.split(':')) + (if (tail.isEmpty()) emptyList() else tail.split(':'))
        val widths = groups.mapIndexed { i, group -> ipv6GroupWidth(group, last = i == groups.lastIndex) }.filterNotNull()
        val count = widths.sum()
        return (!compressed || text.indexOf("::", doubleColon + 1) < 0) &&
            widths.size == groups.size &&
            // `::` stands for at least one group.
            if (compressed) count < IPV6_GROUPS else count == IPV6_GROUPS
    }

    private fun isIpv4(text: String): Boolean {
        val parts = text.split('.')
        return parts.size == IPV4_OCTETS &&
            parts.all { p -> p.length in 1..MAX_OCTET_DIGITS && p.all { it in '0'..'9' } && p.toInt() <= MAX_OCTET }
    }

    /** RFC 3986 authority characters: unreserved, pct-encoded, sub-delims, `:`, `@`, `[`, `]`; non-ASCII host names pass. */
    private fun isAuthorityChar(c: Char): Boolean =
        c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "-._~%!$&'()*+,;=:@[]" || c.code >= FIRST_NON_ASCII

    private fun isValidAuthority(authority: String): Boolean {
        val at = authority.indexOf('@')
        val userInfo = if (at >= 0) authority.substring(0, at) else ""
        val hostPort = authority.substring(at + 1)
        return authority.all { isAuthorityChar(it) } &&
            at == authority.lastIndexOf('@') &&
            '[' !in userInfo &&
            ']' !in userInfo &&
            if (hostPort.startsWith('[')) isValidBracketedHostPort(hostPort) else isValidRegNameHostPort(hostPort)
    }

    /** `[host]` with an optional `:port` after it. */
    private fun isValidBracketedHostPort(hostPort: String): Boolean {
        val close = hostPort.indexOf(']')
        val after = if (close < 0) "" else hostPort.substring(close + 1)
        return close >= 0 &&
            (after.isEmpty() || after.startsWith(':')) &&
            isValidHost(hostPort.substring(1, close), bracketed = true) &&
            isValidPort(after.removePrefix(":"))
    }

    /** `host` with an optional `:port` after it. */
    private fun isValidRegNameHostPort(hostPort: String): Boolean {
        val colon = hostPort.indexOf(':')
        val host = if (colon >= 0) hostPort.substring(0, colon) else hostPort
        val port = if (colon >= 0) hostPort.substring(colon + 1) else ""
        return '[' !in hostPort && ']' !in hostPort && isValidHost(host, bracketed = false) && isValidPort(port)
    }

    private fun isValidHost(
        host: String,
        bracketed: Boolean,
    ): Boolean =
        host.isNotEmpty() &&
            '[' !in host &&
            ']' !in host &&
            if (bracketed) isIpv6Literal(host) else IdnHostSyntax.isIdnHost(host)

    /** RFC 3986 section 3.2.3: an empty port means the scheme's default port. Otherwise a number from 1 to 65535. */
    private fun isValidPort(port: String): Boolean {
        val significant = port.trimStart('0')
        return port.isEmpty() ||
            (
                port.all { it in '0'..'9' } &&
                    significant.length <= MAX_PORT_DIGITS &&
                    (significant.toIntOrNull() ?: 0) in 1..MAX_PORT
            )
    }

    /** How many of the 8 groups [group] stands for, or `null` when it is not a valid group. */
    private fun ipv6GroupWidth(
        group: String,
        last: Boolean,
    ): Int? =
        when {
            last && '.' in group -> if (isIpv4(group)) IPV4_TAIL_GROUPS else null
            group.length in 1..MAX_HEX_GROUP_DIGITS && group.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } -> 1
            else -> null
        }
}
