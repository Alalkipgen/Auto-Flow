package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.edge.EdgeTtsProvider
import io.github.alalkipgen.autoflow.ai.edge.KtorEdgeSocket
import io.github.alalkipgen.autoflow.core.audio.WavWords
import io.github.alalkipgen.autoflow.core.text.WordTier
import io.github.alalkipgen.autoflow.media.audio.PcmWav
import io.github.alalkipgen.autoflow.media.audio.TakeWords
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Word timing bench (docs/perf/voice-bench.md, Word timing): the Voice Bench sentences spoken by Thiha and Nilar on Edge;
 * each syllable's start from Edge's own word boundaries against the start pause anchoring gives the same take without
 * them. Skipped unless `-PliveAi=true`; needs `ffmpeg` on PATH.
 */
class WordTimingLiveTest {
    @Test
    fun pauseAnchoringAgainstEdgeWordBoundaries() {
        if (System.getProperty("autoflow.liveAi") != "true") {
            println("WordTimingLiveTest skipped (run with -PliveAi=true)")
            return
        }
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(File("../config/models.json").readText())).value.tts.edge
        val sentences = File("../docs/perf/voice-bench/sentences.my.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val socket = KtorEdgeSocket()
        val provider = EdgeTtsProvider(config, socket, ::ffmpegWav)
        val report = StringBuilder("| Voice | Sentences | Edge words | Median error | 90th percentile |\n|---|---|---|---|---|\n")
        for (voice in listOf("my-MM-ThihaNeural", "my-MM-NilarNeural")) {
            val errors = mutableListOf<Long>()
            var words = 0
            for (text in sentences) {
                val wav = assertIs<AiResult.Ok<ByteArray>>(runBlocking { provider.speak(text, VoiceRef(voice), "my") }, voice).value
                words += WavWords.read(wav).orEmpty().size
                val edge = TakeWords.of(wav, text) ?: continue
                assertTrue(edge.spans.all { it.tier == WordTier.EDGE }, "$voice sends word boundaries")
                val pcm = PcmWav.parse(wav)!!
                val anchored = TakeWords.of(PcmWav.encode(pcm.rate, pcm.samples), text) ?: continue
                val starts = anchored.spans.associate { it.textFrom to it.startMs }
                edge.spans.forEach { s -> starts[s.textFrom]?.let { errors += abs(it - s.startMs) } }
            }
            errors.sort()
            val median = errors.getOrElse(errors.size / 2) { -1 }
            val p90 = errors.getOrElse(errors.size * 9 / 10) { -1 }
            report.append("| ${voice.removePrefix("my-MM-").removeSuffix("Neural")} | ${sentences.size} | $words | $median ms | $p90 ms |\n")
            assertTrue(words > 0, "$voice sends word boundaries")
        }
        socket.close()
        println("WordTimingLiveTest\n$report")
        File("build/word-timing-bench.md").writeText(report.toString())
    }

    private fun ffmpegWav(mp3: ByteArray): ByteArray? {
        val dir = kotlin.io.path.createTempDirectory("edge").toFile()
        val input = File(dir, "a.mp3").apply { writeBytes(mp3) }
        val out = File(dir, "a.wav")
        val p = ProcessBuilder("ffmpeg", "-hide_banner", "-nostdin", "-y", "-i", input.path, "-ac", "1", "-c:a", "pcm_s16le", out.path).redirectErrorStream(true).start()
        p.inputStream.readBytes()
        return if (p.waitFor() == 0) out.readBytes().also { dir.deleteRecursively() } else null
    }
}
