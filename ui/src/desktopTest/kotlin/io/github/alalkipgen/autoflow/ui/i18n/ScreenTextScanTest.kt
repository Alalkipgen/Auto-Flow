package io.github.alalkipgen.autoflow.ui.i18n

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Text the shared screens show comes from [UiText], so it follows the chosen language: no English-only literal is left
 * in a text, button, chip or card call under `ui/src/commonMain`. The few literals kept are names that stay the same
 * in Burmese text (a shot number, Flow's Fast and Quality modes, the app's name) and plain figures.
 */
class ScreenTextScanTest {
    private val call = Regex("""\bAf(?:Button|Chip|Card|H3|Text)\(\s*"((?:[^"\\]|\\.)*)"""")

    /** Kept on purpose: the same words appear in the Burmese [UiText] entries ("Shot {n}", "Draft (Fast)"). */
    private val kept = setOf("Shot \$X", "\$X (Fast)", "\$X (Quality)", "exports/\$X", "Shot \$X · \$X\$X", "\$X / \$X ms · \$X", "Auto Flow \$X")

    @Test
    fun sharedScreensHaveNoEnglishOnlyLiteral() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "ui/src/commonMain").isDirectory }
        val sources = File(root, "ui/src/commonMain/kotlin").walkTopDown()
            .filter { it.extension == "kt" && "i18n" !in it.path.split(File.separatorChar) }.toList()
        assertTrue(sources.size > 100, "the shared UI sources were found")
        val bad = sources.flatMap { f ->
            call.findAll(withoutTemplates(f.readText())).map { it.groupValues[1] }
                .filter { it !in kept && englishOnly(it) }.map { "${f.name}: \"$it\"" }.toList()
        }
        assertEquals(emptyList(), bad)
    }

    @Test
    fun theScanFindsALiteralAndKeepsTheNames() {
        val samples = listOf("""AfCard("Movie Recap", Modifier)""", """AfText("✓ Prompt")""", """AfButton("Save ${'$'}{n} files", {})""")
        assertEquals(samples.size, samples.count { s -> call.findAll(withoutTemplates(s)).any { englishOnly(it.groupValues[1]) } })
        assertTrue(call.findAll(withoutTemplates("""AfText("Shot ${'$'}{row.number}")""")).all { it.groupValues[1] in kept })
    }

    private fun englishOnly(s: String): Boolean {
        val words = s.replace(Regex("""\$\{[^}]*}|\$\w+"""), " ")
        return words.none { it in '\u1000'..'\u109F' } && Regex("[A-Za-z]{2,}").containsMatchIn(words)
    }

    /** Source with every `${...}` template (which may hold quotes of its own) and `$name` replaced by `$X`. */
    private fun withoutTemplates(src: String): String = buildString {
        var i = 0
        while (i < src.length) {
            if (src.startsWith("\${", i)) {
                var depth = 0
                var j = i + 1
                while (j < src.length) { if (src[j] == '{') depth++ else if (src[j] == '}' && --depth == 0) break; j++ }
                append("\$X"); i = j + 1
            } else if (src[i] == '$' && i + 1 < src.length && (src[i + 1].isLetter() || src[i + 1] == '_')) {
                var j = i + 1
                while (j < src.length && (src[j].isLetterOrDigit() || src[j] == '_')) j++
                append("\$X"); i = j
            } else { append(src[i]); i++ }
        }
    }
}
