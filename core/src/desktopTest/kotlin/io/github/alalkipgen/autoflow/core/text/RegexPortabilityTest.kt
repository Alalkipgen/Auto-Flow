package io.github.alalkipgen.autoflow.core.text

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Android compiles regexes with ICU, which rejects a bare `{` or `}` that is not a `{n}` / `{n,m}` quantifier; the
 * JVM (and so every desktop test) accepts it. A `Regex("\\{\\{[^}]*}}")` therefore passed CI and crashed the app on
 * Android (P10-8 RepeatCheck). This scans every app source's regex literals so a bare brace fails here instead.
 */
class RegexPortabilityTest {
    @Test
    fun noRegexInTheAppHasABareBrace() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val bad = root.listFiles().orEmpty().filter { File(it, "src").isDirectory }.flatMap { module ->
            File(module, "src").listFiles().orEmpty().filter { it.isDirectory && !it.name.endsWith("Test") }
                .flatMap { set -> set.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
        }.flatMap { file ->
            val text = file.readText()
            regexLiterals(text).mapNotNull { (at, pattern) ->
                bareBrace(pattern)?.let { "${file.relativeTo(root)}:${text.take(at).count { it == '\n' } + 1}: $it in $pattern" }
            }
        }
        assertTrue(bad.isEmpty(), "escape these braces (\\{ \\}) — Android's regex rejects them:\n" + bad.joinToString("\n"))
        assertTrue(bareBrace("\\{\\{[^}]*}}") != null && bareBrace("\\{\\{[^}]*\\}\\}") == null && bareBrace("[0-9a-f]{12}") == null)
    }

    /** Every string literal passed to `Regex(` / `Pattern.compile(` or followed by `.toRegex(`: its offset and pattern. */
    private fun regexLiterals(text: String): List<Pair<Int, String>> {
        val out = mutableListOf<Pair<Int, String>>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                text.startsWith("//", i) -> i = text.indexOf('\n', i).let { if (it < 0) text.length else it }
                text.startsWith("/*", i) -> i = text.indexOf("*/", i + 2).let { if (it < 0) text.length else it + 2 }
                c == '\'' -> i = skipChar(text, i)
                c == '"' -> {
                    val raw = text.startsWith("\"\"\"", i)
                    val end = if (raw) text.indexOf("\"\"\"", i + 3).let { e -> var x = e; while (x + 3 < text.length && text[x + 3] == '"') x++; x }
                        else closing(text, i)
                    if (end < 0) return out
                    val body = if (raw) text.substring(i + 3, end) else unescape(text.substring(i + 1, end))
                    val next = if (raw) end + 3 else end + 1
                    val before = text.substring(maxOf(0, i - 40), i).trimEnd()
                    val after = text.substring(next, minOf(text.length, next + 20)).trimStart()
                    if (before.endsWith("Regex(") || before.endsWith("Pattern.compile(") || after.startsWith(".toRegex(")) out += i to body
                    i = next
                }
                else -> i++
            }
        }
        return out
    }

    /** The index of the `"` closing the plain string opened at [open] (a `${…}` template may hold its own strings). */
    private fun closing(text: String, open: Int): Int {
        var i = open + 1
        while (i < text.length) {
            when (text[i]) {
                '\\' -> i += 2
                '"' -> return i
                '\n' -> return -1
                else -> i++
            }
        }
        return -1
    }

    private fun skipChar(text: String, open: Int): Int {
        var i = open + 1
        while (i < text.length && text[i] != '\'') i += if (text[i] == '\\') 2 else 1
        return i + 1
    }

    /** A Kotlin "…" string's escapes (enough for a regex: `\\` → `\`, `\"` → `"`, `\$` → `$`). */
    private fun unescape(s: String): String = buildString {
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                when (val c = s[i + 1]) { '\\', '"', '$' -> append(c); 'n' -> append('\n'); 't' -> append('\t'); else -> append('\\').append(c) }
                i += 2
            } else append(s[i++])
        }
    }

    /** The first bare `{` / `}` outside a character class that is not a quantifier (`{3}`, `{2,}`, `{$N}`), or null. */
    private fun bareBrace(p: String): String? {
        var i = 0
        var inClass = false
        while (i < p.length) {
            val c = p[i]
            when {
                c == '\\' -> { i += 2; continue }
                inClass -> if (c == ']') inClass = false
                c == '[' -> {
                    inClass = true
                    if (p.getOrNull(i + 1) == '^') i++
                    if (p.getOrNull(i + 1) == ']') i++
                }
                c == '{' -> {
                    val q = Regex("\\{(\\d+(,\\d*)?|\\$[A-Za-z_]\\w*|\\$\\{[^}]*\\})\\}").matchAt(p, i)
                    if (q != null) { i += q.value.length; continue }
                    return "bare { at $i"
                }
                c == '}' -> return "bare } at $i"
            }
            i++
        }
        return null
    }
}
