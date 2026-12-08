package io.github.alalkipgen.autoflow.ui.i18n

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Android app's own text (crash screen, toasts, notifications and their channels) comes from [UiText], so it
 * follows the language the owner chose: no English-only literal is left in those calls in `app-android`.
 */
class AndroidTextScanTest {
    private val call = Regex(
        """\b(?:Af(?:Button|Chip|Card|H3|Text)\(|setContentTitle\(|setContentText\(|bigText\(|setTicker\(|""" +
            """Toast\.makeText\([^,]*,|NotificationChannel\([^,]*,|Action\.Builder\([^,]*,)\s*"((?:[^"\\]|\\.)*)"""",
    )

    /** Report values, not app text: the Self-test's build line. */
    private val reportValues = setOf("Auto Flow \$X (\$X) · signing \$X")

    @Test
    fun androidTextOutsideTheScreensHasNoEnglishOnlyLiteral() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "app-android/src/main").isDirectory }
        val sources = File(root, "app-android/src/main/kotlin").walkTopDown().filter { it.extension == "kt" }.toList()
        assertTrue(sources.size > 20, "the Android sources were found")
        val bad = sources.flatMap { f ->
            call.findAll(withoutTemplates(f.readText())).map { it.groupValues[1] }
                .filter { it !in reportValues && englishOnly(it) }.map { "${f.name}: \"$it\"" }.toList()
        }
        assertEquals(emptyList(), bad)
    }

    @Test
    fun theScanFindsALiteralInEachCall() {
        val samples = listOf(
            """AfText("Auto Flow stopped last time", size = 18.sp)""", """Toast.makeText(context, "Copied", Toast.LENGTH_SHORT)""",
            """NotificationChannel(CHANNEL, "Renders", NotificationManager.IMPORTANCE_LOW)""", """.setContentTitle("Rendering ${'$'}title")""",
            """Notification.Action.Builder(null, "Cancel", cancel)""",
        )
        assertEquals(samples.size, samples.count { s -> call.findAll(withoutTemplates(s)).any { englishOnly(it.groupValues[1]) } })
        assertEquals(false, englishOnly("\$X \$X"))
    }

    private fun englishOnly(s: String): Boolean {
        val words = s.replace(Regex("""\$\{[^}]*}|\$\w+"""), " ")
        return words.none { it in '\u1000'..'\u109F' } && Regex("[A-Za-z]{2,}").containsMatchIn(words)
    }

    /** Source with every `${...}` template (which may hold quotes of its own) replaced by `$X`. */
    private fun withoutTemplates(src: String): String = buildString {
        var i = 0
        while (i < src.length) {
            if (src.startsWith("\${", i)) {
                var depth = 0
                var j = i + 1
                while (j < src.length) { if (src[j] == '{') depth++ else if (src[j] == '}' && --depth == 0) break; j++ }
                append("\$X"); i = j + 1
            } else { append(src[i]); i++ }
        }
    }
}
