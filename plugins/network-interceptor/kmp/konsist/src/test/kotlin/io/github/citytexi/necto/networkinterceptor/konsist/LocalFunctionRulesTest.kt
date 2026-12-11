package io.github.citytexi.necto.networkinterceptor.konsist

import com.lemonappdev.konsist.api.declaration.KoClassDeclaration
import com.lemonappdev.konsist.api.declaration.KoCompanionObjectDeclaration
import com.lemonappdev.konsist.api.declaration.KoEnumConstantDeclaration
import com.lemonappdev.konsist.api.declaration.KoFileDeclaration
import com.lemonappdev.konsist.api.declaration.KoFunctionDeclaration
import com.lemonappdev.konsist.api.declaration.KoInterfaceDeclaration
import com.lemonappdev.konsist.api.declaration.KoObjectDeclaration
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * No local functions: a named `fun` declared inside a function body, an `init` block, an accessor
 * or a lambda (a Ktor plugin `on(...) { }` block, a coroutine builder, a Gradle `subprojects { }`
 * block). A local function cannot be tested or reused on its own, and it hides what it reads from
 * the enclosing scope, which makes the enclosing function grow. Extract a `private` top-level or
 * member function that takes what it needs as parameters.
 *
 * Konsist's `localFunctions` sees only functions declared directly in a function body and misses
 * the ones inside lambdas, so the sources are also scanned as text: a `fun` whose innermost
 * enclosing `{ }` is not a class body is local. A function Konsist reports as top-level or as a
 * class member is never flagged. Scope: every `.kt` and `.kts` file of the project, production and
 * test source sets and build scripts included, `build/` and hidden directories excluded.
 *
 * Still allowed: members of class bodies, including companion objects, local classes and object
 * expressions (`object : Painter() { override fun ... }`), since those implement a type; anonymous
 * functions (`fun(x: Int) { }`), which are expressions like lambdas; and top-level functions of a
 * `.kts` script.
 */
class LocalFunctionRulesTest {
    @Test
    fun `no function declares a local function`() {
        val konsistFiles = projectFiles()
        assertTrue(konsistFiles.isNotEmpty(), "no Kotlin sources found, scope is wrong")
        val konsistFunctions = konsistFiles.flatMap { it.functions(includeNested = true, includeLocal = true) }
        val members =
            konsistFunctions
                .filter { it.isTopLevelOrMember() }
                .map { it.declarationSite() }
                .toSet()
        assertTrue(members.isNotEmpty(), "no functions found, scope is wrong")

        val root = projectRoot()
        val sources = projectSourceFiles()
        assertTrue(sources.any { it.endsWith(".kts") }, "no build scripts found, scope is wrong")
        val scanned =
            withoutMembers(
                sources.flatMap { path -> scanLocalFunctions(path, File(root, path).readText().replace("\r\n", "\n")) },
                members,
            )
        val viaKonsist = konsistFunctions.flatMap { fn -> fn.localFunctions.map { it.declarationSite() } }
        val violations =
            (scanned + viaKonsist)
                .distinctBy { it.key() }
                .sortedWith(compareBy({ it.path }, { it.line }))
                .map { "${it.path}:${it.line}: ${it.name}" }
        assertTrue(
            violations.isEmpty(),
            "Local functions are not allowed; extract a private top-level or member function " +
                "with explicit parameters:\n${violations.joinToString("\n")}",
        )
    }

    @Test
    fun `member filter keeps a local function on the member's line`() {
        val scanned =
            listOf(
                FunctionSite("A.kt", 1, "m"),
                FunctionSite("A.kt", 1, "oneLine"),
                FunctionSite("A.kt", 2, "`with space`"),
            )
        val members = setOf(FunctionSite("A.kt", 1, "m"), FunctionSite("A.kt", 2, "with space"))
        assertEquals(listOf("oneLine"), withoutMembers(scanned, members).map { it.name })
    }

    @Test
    fun `text scan flags local functions only`() {
        val source =
            """
            fun top() {
                fun inBody() = 1
                Layout { m, c -> fun inLambda() = 2 }
                val o = object : Painter() {
                    override fun member() { fun inObjectMember() = 3 }
                }
                class Local(val x: Int) { fun localMember() = "fun fake() {" }
                val anon = fun(x: Int) = x // fun inComment()
                val s = "${'$'}{ listOf("}").size } fun inString()"
            }
            fun interface Callback { fun call() }
            class Member { fun member() = 1 }
            fun `doesn't hide`() { run { fun afterQuote() = 4 } }
            fun generic() { run { fun <T : Comparable<T>> nested(x: T) = x } }
            """.trimIndent()
        val names = scanLocalFunctions("Fixture.kt", source).map { it.name }
        assertEquals(listOf("inBody", "inLambda", "inObjectMember", "afterQuote", "nested"), names, "unexpected scan result")
    }

    @Test
    fun `text scan stops block headers at statement ends`() {
        val source =
            """
            fun top() {
                data class P(val x: Int)
                list.forEach { fun afterDataClass() = 1 }
                val o = object : Painter(),
                    Other {
                    override fun member() = 1
                }
                class C<T>
                    where T : Any {
                    fun whereMember() = 2
                }
                class D(val x: Int)
                {
                    fun nextLineBraceMember() = 3
                }
                class E(
                    val x: Int,
                ) : Base(),
                    Other {
                    fun superListMember() = 4
                }
                val p =
                    object : X() { override fun afterEquals() = 5 }
                foo()
                run { fun afterCall() = 6 }
                data class Q(val y: Int)
                where.forEach { fun afterWhereIdentifier() = 7 }
            }
            """.trimIndent()
        assertEquals(
            listOf("afterDataClass", "afterCall", "afterWhereIdentifier"),
            scanLocalFunctions("Fixture.kt", source).map { it.name },
        )
    }

    @Test
    fun `name parser reads nested generics and receivers`() {
        val code =
            """
            fun <T : Comparable<T>> foo(x: T) = x
            fun <K, V> Map<K, List<V>>.bar() = 1
            fun Int.baz() = 2
            fun interface Callback { fun call() }
            val anon = fun(x: Int) = x
            fun `with space`() = 3
            fun <T : (Int) -> Unit> qux(x: T) = x
            """.trimIndent()
        assertEquals(listOf("foo", "bar", "baz", "call", "`with space`", "qux"), namedFunctions(code).map { it.name })
    }

    @Test
    fun `text scan reads more multi-line class headers`() {
        val source =
            """
            fun top() {
                class C<T>
                    where
                        T : Any {
                    fun whereOnlyLineMember() = 1
                }
                class D(d: Base) : Base
                    by d {
                    fun delegationMember() = 2
                }
                class F : Base by primary
                    ?: fallback {
                    fun elvisMember() = 3
                }
                class E :
                    Base(),

                    // the second supertype
                    Other {
                    fun blankLineMember() = 4
                }
                data class P(val x: Int)

                list.forEach { fun afterBlankLine() = 5 }
                data class Q(val y: Int)
                by.forEach { fun afterByIdentifier() = 6 }
                data class R(val z: Int)
                val w = where
                run { fun afterWhereAtLineEnd() = 7 }
            }
            """.trimIndent()
        assertEquals(
            listOf("afterBlankLine", "afterByIdentifier", "afterWhereAtLineEnd"),
            scanLocalFunctions("Fixture.kt", source).map { it.name },
        )
    }

    @Test
    fun `name parser reads star projection and function type receivers`() {
        val code =
            """
            fun List<*>.star() = 1
            fun (() -> Unit).call() = 2
            fun ((Int) -> Unit)?.nullableCall() = 3
            fun Map<String, (Int) -> Unit>.handlers() = 4
            fun <T> (suspend () -> T).suspending() = 5
            val anon = fun(x: Int) = x
            val anonWithSpace = fun (x: Int) = x
            val anonWithReceiver = fun Int.(other: Int) = this + other
            """.trimIndent()
        assertEquals(
            listOf("star", "call", "nullableCall", "handlers", "suspending"),
            namedFunctions(code).map { it.name },
        )
    }

    @Test
    fun `text scan flags local functions with star projection and function type receivers`() {
        val source = "fun top() {\n    run { fun List<*>.star() = 1 }\n    run { fun (() -> Unit).call() = 2 }\n}"
        assertEquals(listOf("star", "call"), scanLocalFunctions("Fixture.kt", source).map { it.name })
    }

    @Test
    fun `name parser reads annotated receivers`() {
        val code =
            """
            fun @receiver:Ann String.targeted() = 1
            fun @Composable (() -> Unit).composable() = 2
            fun @Ann("x") String.stringArgument() = 3
            fun @Ann(a = 1) String.namedArgument() = 4
            fun @A @B(1) @receiver:C String.several() = 5
            fun @receiver:[A B(2)] String.useSiteGroup() = 6
            fun @a.b.Ann String.qualified() = 7
            fun @a.b.Ann(1) String.qualifiedWithArgument() = 8
            fun foo(@Ann x: Int) = 9
            """.trimIndent()
        assertEquals(
            listOf(
                "targeted",
                "composable",
                "stringArgument",
                "namedArgument",
                "several",
                "useSiteGroup",
                "qualified",
                "qualifiedWithArgument",
                "foo",
            ),
            namedFunctions(code).map { it.name },
        )
    }

    @Test
    fun `text scan flags local functions with annotated receivers`() {
        val source =
            """
            fun top() {
                run { fun @receiver:Ann String.targeted() = 1 }
                run { fun @Composable (() -> Unit).composable() = 2 }
                run { fun @Ann("x") @B(a = 1) String.withArguments() = 3 }
            }
            """.trimIndent()
        assertEquals(
            listOf("targeted", "composable", "withArguments"),
            scanLocalFunctions("Fixture.kt", source).map { it.name },
        )
    }

    @Test
    fun `name parser ignores fun inside a backticked name`() {
        val code = "fun `fun in a name`() = 1\nfun `ends with fun`() = 2"
        assertEquals(listOf("`fun in a name`", "`ends with fun`"), namedFunctions(code).map { it.name })
    }

    @Test
    fun `text scan reports a backticked local function once`() {
        val source = "fun top() {\n    run { fun `has fun inside`() = 1 }\n}"
        assertEquals(listOf("`has fun inside`"), scanLocalFunctions("Fixture.kt", source).map { it.name })
    }

    @Test
    fun `name parser skips a fun whose type parameters never close`() {
        assertEquals(emptyList(), namedFunctions("fun <T foo(x: T) = x"))
    }

    @Test
    fun `name parser offset is the fun keyword across lines`() {
        val code = "val a = 1\nfun <T>\n    foo(x: T) = x"
        val found = namedFunctions(code).single()
        assertEquals("foo", found.name)
        assertEquals(code.indexOf("fun"), found.offset)
    }
}

/** Where a `fun` keyword sits. [path] is relative to the project root, without a leading slash. */
private data class FunctionSite(
    val path: String,
    val line: Int,
    val name: String,
)

/**
 * [scanned] sites that are not top-level or member functions. A site matches a member by path, line and
 * name, so a local function written on the same line as a member (`fun m() = run { fun x() = 1 }`) is kept.
 * Backticks are ignored: the scan keeps them, Konsist drops them.
 */
private fun withoutMembers(
    scanned: List<FunctionSite>,
    members: Set<FunctionSite>,
): List<FunctionSite> {
    val memberKeys = members.map { it.key() }.toSet()
    return scanned.filterNot { it.key() in memberKeys }
}

private fun FunctionSite.key(): Triple<String, Int, String> = Triple(path, line, name.removeSurrounding("`"))

private val CLASS_HEADER = Regex("""(?<![\w:])(class|object|interface)\b""")

/** A named `fun`: [offset] is the `fun` keyword, [name] has the receiver removed and keeps backticks. */
private data class NamedFun(
    val offset: Int,
    val name: String,
)

private val FUN_KEYWORD = Regex("""\bfun\b""")

private val FUN_INTERFACE = Regex("""interface\b""")

/**
 * Every named `fun` in [code], which has comments and strings blanked. Anonymous functions (`fun(`,
 * `fun Int.(`) are skipped, and so is the word `fun` inside a backticked name.
 */
private fun namedFunctions(code: String): List<NamedFun> {
    val backticked = backtickedNames(code)
    return FUN_KEYWORD
        .findAll(code)
        .filterNot { keyword -> backticked.any { keyword.range.first in it } }
        .mapNotNull { keyword ->
            val start = skipTypeParameters(code, skipSpaces(code, keyword.range.last + 1))
            functionName(code, start)?.let { NamedFun(keyword.range.first, it) }
        }.toList()
}

/** Ranges of the backticked names in [code]; an unclosed backtick opens none. */
private fun backtickedNames(code: String): List<IntRange> {
    val ranges = mutableListOf<IntRange>()
    var i = 0
    while (i < code.length) {
        val end = if (code[i] == '`') backtickEnd(code, i) else i + 1
        if (end > i + 1) ranges += i until end
        i = end
    }
    return ranges
}

/**
 * Name of the function whose receiver and name start at [start], read up to the `(` of its parameters.
 * The receiver may hold `<...>` (star projections included), parenthesized function types and annotations
 * (`@receiver:Ann`, `@Ann("x")`, `@[A B]`); the name is the part after the last `.` or annotation outside them,
 * backticks kept. A `(` with no name before it in the current segment opens a parenthesized type and is skipped
 * whole. Null for `fun interface`, and when a character that no receiver or name holds outside an annotation
 * (`=`, `{`, `:`) comes before the parameter list, as in an anonymous function.
 */
private fun functionName(
    code: String,
    start: Int,
): String? {
    if (FUN_INTERFACE.matchesAt(code, start)) return null
    var segment = start
    var i: Int? = start
    while (i != null && i < code.length && !opensParameters(code, segment, i)) {
        val next = receiverStep(code, i)
        if (code[i] == '.' || code[i] == '@') segment = next ?: segment
        i = next
    }
    return if (i != null && i < code.length) code.substring(segment, i).trim() else null
}

/** True when [i] is a `(` after a name, that is, the parameter list of the function. */
private fun opensParameters(
    code: String,
    segment: Int,
    i: Int,
): Boolean = code[i] == '(' && code.substring(segment, i).isNotBlank()

/** Index after the receiver or name part at [i], or null when [i] holds a character neither has. */
private fun receiverStep(
    code: String,
    i: Int,
): Int? {
    val char = code[i]
    return when {
        char == '`' -> backtickEnd(code, i)
        char == '<' -> angleEnd(code, i)
        char == '(' -> groupEnd(code, i, ')')
        char == '@' -> annotationEnd(code, i)
        char in ".?_" || char.isLetterOrDigit() || char.isWhitespace() -> i + 1
        else -> null
    }
}

private fun skipSpaces(
    code: String,
    from: Int,
): Int = (from until code.length).firstOrNull { !code[it].isWhitespace() } ?: code.length

/**
 * Index after the `<...>` that starts at [from], nesting counted, plus following spaces; [from] if none,
 * the end of [code] if it never closes.
 */
private fun skipTypeParameters(
    code: String,
    from: Int,
): Int =
    if (code.getOrNull(from) != '<') {
        from
    } else {
        angleEnd(code, from)?.let { skipSpaces(code, it) } ?: code.length
    }

/** Index after the `>` closing the `<` at [from], nesting counted and `->` skipped; null if it never closes. */
private fun angleEnd(
    code: String,
    from: Int,
): Int? {
    var depth = 0
    for (i in from until code.length) {
        when {
            code[i] == '<' -> depth++
            code[i] == '>' && code.getOrNull(i - 1) != '-' -> depth--
        }
        if (depth == 0) return i + 1
    }
    return null
}

/**
 * Index after the annotation whose `@` is at [at]: a name (dots and a use-site target such as `receiver:`
 * included), then an optional `[...]` group; null if the group never closes. Arguments `(...)` that follow are skipped by
 * [functionName] as a parenthesized part, since no name precedes them in the segment.
 */
private fun annotationEnd(
    code: String,
    at: Int,
): Int? {
    var i = at + 1
    while (i < code.length && (code[i].isLetterOrDigit() || code[i] in "_.:")) i++
    return if (code.getOrNull(i) == '[') groupEnd(code, i, ']') else i
}

/** Index after the [close] matching the opening bracket at [from], nesting counted; null if it never closes. */
private fun groupEnd(
    code: String,
    from: Int,
    close: Char,
): Int? {
    val open = code[from]
    var depth = 0
    for (i in from until code.length) {
        when (code[i]) {
            open -> depth++
            close -> depth--
        }
        if (depth == 0) return i + 1
    }
    return null
}

private fun KoFunctionDeclaration.isTopLevelOrMember(): Boolean =
    when (containingDeclaration) {
        is KoFileDeclaration,
        is KoClassDeclaration,
        is KoObjectDeclaration,
        is KoInterfaceDeclaration,
        is KoCompanionObjectDeclaration,
        is KoEnumConstantDeclaration,
        -> true
        else -> false
    }

/** Site of the `fun` keyword; [location] points at the declaration start, which may be a KDoc or annotation. */
private fun KoFunctionDeclaration.declarationSite(): FunctionSite {
    val startLine = location.substringBeforeLast(':').substringAfterLast(':').toInt()
    val code = stripCommentsAndStrings(text)
    val keyword = namedFunctions(code).firstOrNull()?.offset ?: 0
    return FunctionSite(containingFile.relativePath, startLine + code.lineAt(keyword) - 1, name)
}

/**
 * Named functions whose innermost enclosing `{ }` is a code block (function body, lambda, `init`,
 * accessor) rather than a class body. A block is a class body when its header, read back to the
 * previous `{`, `}`, `;` or unmatched `(`, contains `class`, `object` or `interface` (not `::class`).
 * A newline that ends a statement ends the header too, unless the next line continues it
 * (the last non-blank line ends with `,` `=` `:` `where` etc., or the next line starts with `:`, `,`, `.`,
 * `?:`, `by`, `where`, or is a lone `{`).
 */
private fun scanLocalFunctions(
    path: String,
    source: String,
): List<FunctionSite> {
    val code = stripCommentsAndStrings(source)
    val funStarts = namedFunctions(code).associateBy { it.offset }
    val classBodies = ArrayDeque<Boolean>()
    val found = mutableListOf<FunctionSite>()
    code.forEachIndexed { index, char ->
        when (char) {
            '{' -> classBodies.addLast(CLASS_HEADER.containsMatchIn(blockHeader(code, index)))
            '}' -> classBodies.removeLastOrNull()
        }
        val match = funStarts[index]
        if (match != null && classBodies.lastOrNull() == false) {
            found += FunctionSite(path, code.lineAt(index), match.name)
        }
    }
    return found
}

private fun blockHeader(
    code: String,
    brace: Int,
): String {
    var depth = 0
    var start = brace - 1
    while (start >= 0 && !(depth == 0 && code[start] in "([{};")) {
        if (depth == 0 && code[start] == '\n') {
            val before = lastNonBlankLine(code, start)
            if (!continuesStatement(before, code.substring(start + 1, brace))) break
        }
        depth += nestingStep(code[start])
        start--
    }
    return code.substring(start + 1, brace)
}

/**
 * The line that ends at the newline [newline], or the nearest non-blank line before it. A blank line, or a
 * comment line once comments are blanked, does not end a statement.
 */
private fun lastNonBlankLine(
    code: String,
    newline: Int,
): String {
    var end = newline
    while (true) {
        val lineStart = code.lastIndexOf('\n', end - 1) + 1
        val line = code.substring(lineStart, end)
        if (line.isNotBlank() || lineStart == 0) return line
        end = lineStart - 1
    }
}

private val CONTINUING_END = listOf(",", ":", "=", ".", "<", "->", "&&", "||")
private val ENDS_WITH_WHERE = Regex("""(^|\s)where$""")
private val CONTINUING_START = Regex("""^(:|,|\.|\?\.|\?:|by\s|where\s+\w+\s*:)""")

/**
 * True when a newline between [before] (the last non-blank line before it) and [after] (the header read so
 * far) does not end the statement.
 */
private fun continuesStatement(
    before: String,
    after: String,
): Boolean {
    val line = before.trimEnd()
    val next = after.trim()
    return CONTINUING_END.any { line.endsWith(it) } ||
        ENDS_WITH_WHERE.containsMatchIn(line) ||
        next.isEmpty() ||
        CONTINUING_START.containsMatchIn(next)
}

/** Reading backwards, a closing bracket opens a nesting level and an opening one closes it. */
private fun nestingStep(char: Char): Int =
    when (char) {
        ')', ']' -> 1
        '(', '[' -> -1
        else -> 0
    }

/** 1-based line of [offset]. */
private fun String.lineAt(offset: Int): Int = 1 + (0 until offset).count { this[it] == '\n' }

/**
 * Blanks comments and string and char literals (templates included) with spaces, keeping newlines
 * so offsets and lines stay put.
 */
private fun stripCommentsAndStrings(source: String): String {
    val out = StringBuilder(source)
    var i = 0
    while (i < source.length) {
        val end = literalEnd(source, i)
        if (source[i] == '`') {
            // A backticked name is kept as is; a quote inside it (`doesn't`) must not open a char literal.
            i = backtickEnd(source, i)
        } else if (end < 0) {
            i++
        } else {
            for (j in i until end) if (out[j] != '\n') out[j] = ' '
            i = end
        }
    }
    return out.toString()
}

/** End (exclusive) of the backticked name starting at [start]; a name never spans lines. */
private fun backtickEnd(
    source: String,
    start: Int,
): Int {
    val close = source.indexOf('`', start + 1)
    val newline = source.indexOf('\n', start + 1).let { if (it < 0) source.length else it }
    return if (close in 0 until newline) close + 1 else start + 1
}

/** End (exclusive) of the comment or literal starting at [start], or -1 when none starts there. */
private fun literalEnd(
    source: String,
    start: Int,
): Int =
    when {
        source.startsWith("//", start) -> source.indexOf('\n', start).let { if (it < 0) source.length else it }
        source.startsWith("/*", start) -> blockCommentEnd(source, start)
        source.startsWith("\"\"\"", start) -> stringEnd(source, start, raw = true)
        source[start] == '"' || source[start] == '\'' -> stringEnd(source, start, raw = false)
        else -> -1
    }

/** End (exclusive) of the block comment at [start]; Kotlin block comments nest. */
private fun blockCommentEnd(
    source: String,
    start: Int,
): Int {
    var depth = 0
    var i = start
    while (i < source.length) {
        when {
            source.startsWith("/*", i) -> depth++.also { i += 2 }
            source.startsWith("*/", i) -> depth--.also { i += 2 }
            else -> i++
        }
        if (depth == 0) return i
    }
    return source.length
}

/**
 * End (exclusive) of the string or char literal at [start]. A `${ }` template is skipped as a
 * whole, so braces and quotes inside it neither close the literal nor reach the block scan.
 */
private fun stringEnd(
    source: String,
    start: Int,
    raw: Boolean,
): Int {
    val quote = if (raw) "\"\"\"" else source[start].toString()
    var i = start + quote.length
    while (i < source.length) {
        when {
            !raw && source[i] == '\\' -> i += 2
            source.startsWith("\${", i) -> i = templateEnd(source, i + 2)
            source.startsWith(quote, i) -> return quoteEnd(source, i, quote, raw)
            else -> i++
        }
    }
    return source.length
}

/** End (exclusive) of a `${ }` template whose body starts at [start]. */
private fun templateEnd(
    source: String,
    start: Int,
): Int {
    var depth = 1
    var i = start
    while (i < source.length && depth > 0) {
        val literal = literalEnd(source, i)
        when {
            literal >= 0 -> i = literal
            source[i] == '{' -> depth++.also { i++ }
            source[i] == '}' -> depth--.also { i++ }
            else -> i++
        }
    }
    return i
}

/** End (exclusive) of the string literal whose closing [quote] starts at [at]. */
private fun quoteEnd(
    source: String,
    at: Int,
    quote: String,
    raw: Boolean,
): Int = (at + quote.length).let { end -> if (raw) rawTail(source, end) else end }

/** A raw string may end with extra quotes (`""""`); they belong to the string. */
private fun rawTail(
    source: String,
    end: Int,
): Int {
    var i = end
    while (i < source.length && source[i] == '"') i++
    return i
}
