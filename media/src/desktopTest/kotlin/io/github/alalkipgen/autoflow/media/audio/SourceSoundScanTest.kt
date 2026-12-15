package io.github.alalkipgen.autoflow.media.audio

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Source sound alignment is one rule for every command that decodes a source video's sound: each such builder uses
 * `SourceSound` (its input shift and its align filter). This scans the app's sources: the known builders must use
 * it, and any other file that decodes sound (`-vn`) is either one of them or listed below as never reading a source
 * video — so a new command that reads a video's sound fails here until it is aligned or listed.
 */
class SourceSoundScanTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }

    /** File → the functions in it that decode a source video's sound (or keep its picture on that timeline). */
    private val builders = mapOf(
        "media/src/commonMain/kotlin/io/github/alalkipgen/autoflow/media/audio/DubMixer.kt" to listOf("audioArgs", "pictureArgs", "pieceArgs"),
        "media/src/commonMain/kotlin/io/github/alalkipgen/autoflow/media/audio/VideoSound.kt" to listOf("soundOnlyArgs", "replaceArgs", "addArgs"),
        "media/src/commonMain/kotlin/io/github/alalkipgen/autoflow/media/audio/SpanPcm.kt" to listOf("args"),
        "media/src/commonMain/kotlin/io/github/alalkipgen/autoflow/media/audio/SceneAudio.kt" to listOf("args"),
        "media/src/commonMain/kotlin/io/github/alalkipgen/autoflow/media/audio/CleanAudio.kt" to listOf("analyzeArgs", "beforeArgs", "args"),
        "media/src/commonMain/kotlin/io/github/alalkipgen/autoflow/media/render/RenderCompiler.kt" to listOf("compile"),
        "platform/src/jvmSharedMain/kotlin/io/github/alalkipgen/autoflow/platform/VoiceRemovalRun.kt" to listOf("window"),
    )

    /**
     * Files that decode sound but never a source video's: voice takes, songs and the files made from them, the
     * phone's self-test of its own generated clips, and the clip My voice copies (a voice sample, never on a video's
     * timeline).
     */
    private val notSourceVideo = setOf(
        "AudioFilters.kt", "AudioMeasure.kt", "SongAudio.kt", "VoiceJoin.kt", "VoiceSpeed.kt", "VoiceStyle.kt", "RecapTakeWaveforms.kt",
        "SelfTestRunner.kt", "MyVoice.kt",
    )

    @Test
    fun everyBuilderThatDecodesAVideosSoundAlignsIt() {
        val missing = builders.flatMap { (path, funs) ->
            val text = File(root, path).readText()
            funs.mapNotNull { name -> body(text, name).let { b -> if (b == null) "$path: no fun $name" else if ("SourceSound." !in b) "$path: $name" else null } }
        }
        assertTrue(missing.isEmpty(), "these decode a source video's sound without SourceSound:\n" + missing.joinToString("\n"))
    }

    @Test
    fun noOtherFileDecodesSoundUnlisted() {
        // SourceSound.kt is the rule itself (Sound in package reads the video with it).
        val known = builders.keys.map { File(it).name }.toSet() + "SourceSound.kt"
        val unlisted = root.listFiles().orEmpty().filter { File(it, "src").isDirectory }.flatMap { module ->
            File(module, "src").listFiles().orEmpty().filter { it.isDirectory && !it.name.endsWith("Test") }
                .flatMap { set -> set.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
        }.filter { "\"-vn\"" in it.readText() && it.name !in known && it.name !in notSourceVideo }.map { it.relativeTo(root).path }
        assertTrue(unlisted.isEmpty(), "align these with SourceSound, or list them as never reading a source video:\n" + unlisted.joinToString("\n"))
    }

    /** The text of `fun [name](` in [text] up to the next declaration at its depth or less; null when there is none. */
    private fun body(text: String, name: String): String? {
        val at = Regex("(?m)^( *)(?:(?:private|internal|suspend|override) )*fun $name\\(").find(text) ?: return null
        val indent = at.groupValues[1].length
        val next = Regex("(?m)^ {0,$indent}(?:(?:private|internal|suspend|override|const) )*(?:fun|val|class|object|/\\*\\*) ").findAll(text, at.range.last)
            .firstOrNull()?.range?.first ?: text.length
        return text.substring(at.range.first, next)
    }
}
