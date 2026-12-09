package io.github.alalkipgen.autoflow.ui.theme

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * DESIGN.md rule 6: app colours live in the theme; a colour literal elsewhere only on the allow-list below. A literal
 * is `Color(0x…)` (any spacing or case) or `Color(` with plain numbers (`Color(0.2f, 0.4f, 0.6f)`, `Color(red = 51, …)`).
 */
class ColourLiteralScanTest {
    private val literal = Regex("""\bColor\s*\(\s*(0[xX][0-9a-fA-F]|(red\s*=\s*)?[0-9.]+f?\s*,)""")

    /** These turn a user's `#RRGGBB` caption/layer/Brand Kit colour into a Color; they hold no app colour. */
    private val allowed = setOf(
        "ui/src/commonMain/kotlin/io/github/alalkipgen/autoflow/ui/library/LibraryScreen.kt",
        "ui/src/commonMain/kotlin/io/github/alalkipgen/autoflow/ui/recap/NativeFramePainter.kt",
        "ui/src/commonMain/kotlin/io/github/alalkipgen/autoflow/ui/recap/RecapPictureControls.kt",
        "ui/src/commonMain/kotlin/io/github/alalkipgen/autoflow/ui/subtitles/BurnedCaption.kt",
    )

    @Test fun colourLiteralsLiveOnlyInTheTheme() {
        // Gradle names the repository; a run outside it (an IDE's own runner) looks for it upward from the working folder.
        val root = System.getProperty("autoflow.repoRoot")?.let(::File)
            ?: generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val hits = listOf("ui", "app-android", "app-desktop").flatMap { module ->
            val src = File(root, "$module/src")
            src.listFiles().orEmpty().filter { it.name == "main" || it.name.endsWith("Main") }.flatMap { set ->
                set.walkTopDown().filter { it.isFile && it.extension == "kt" && literal.containsMatchIn(it.readText()) }
                    .map { it.relativeTo(root).invariantSeparatorsPath }.toList()
            }
        }.filterNot { "/theme/" in it || it in allowed }
        assertEquals(emptyList(), hits.sorted())
    }
}
