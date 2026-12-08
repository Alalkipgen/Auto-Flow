package io.github.alalkipgen.autoflow.ui.theme

import io.github.alalkipgen.autoflow.ui.repositoryRoot
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * DESIGN.md rule 6: app colours live in the theme; a colour literal elsewhere only on the allow-list below. A literal is
 * `Color(` with a hex or decimal number or named components (`Color(0xFF…)`, `Color( 0X…)`, `Color(255, …)`,
 * `Color(red = …)`); a Color made from a variable (`Color(v)`) is not one.
 */
class ColourLiteralScanTest {
    /** These turn a user's `#RRGGBB` caption/layer/Brand Kit colour into a Color; they hold no app colour. */
    private val allowed = setOf(
        "ui/src/commonMain/kotlin/io/github/alalkipgen/autoflow/ui/library/LibraryScreen.kt",
        "ui/src/commonMain/kotlin/io/github/alalkipgen/autoflow/ui/recap/NativeFramePainter.kt",
        "ui/src/commonMain/kotlin/io/github/alalkipgen/autoflow/ui/recap/RecapPictureControls.kt",
        "ui/src/commonMain/kotlin/io/github/alalkipgen/autoflow/ui/subtitles/BurnedCaption.kt",
    )

    @Test fun colourLiteralsLiveOnlyInTheTheme() {
        val root = repositoryRoot()
        val hits = listOf("ui", "app-android", "app-desktop").flatMap { module ->
            val src = File(root, "$module/src")
            src.listFiles().orEmpty().filter { it.name == "main" || it.name.endsWith("Main") }.flatMap { set ->
                set.walkTopDown().filter { it.isFile && it.extension == "kt" && literal.containsMatchIn(it.readText()) }
                    .map { it.relativeTo(root).invariantSeparatorsPath }.toList()
            }
        }.filterNot { "/theme/" in it || it in allowed }
        assertEquals(emptyList(), hits.sorted())
    }

    @Test fun thePatternFindsEveryLiteralForm() {
        listOf("Color(0xFF112233)", "Color( 0X112233)", "Color(255, 0, 0)", "Color(0.5f, 0.5f, 0.5f)", "Color(red = 1f, green = 0f, blue = 0f)")
            .forEach { assertTrue(literal.containsMatchIn(it), it) }
        listOf("Color(v)", "Color(value = v)", "MyColor(0x1)", "Color.Red")
            .forEach { assertFalse(literal.containsMatchIn(it), it) }
    }

    private val literal = Regex("""(?<![A-Za-z0-9_])Color\(\s*(0[xX]|[0-9]|(red|green|blue|alpha)\s*=)""")
}
