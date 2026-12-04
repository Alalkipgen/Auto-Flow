package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.media.audio.AudioMeasure
import io.github.alalkipgen.autoflow.media.render.Atempo
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Voice Bench decision rule, the report and the `.lrc` reader on made-up numbers (normal CI; no requests). */
class VoiceBenchReportTest {
    /** Five sentences per speed; [cer] by speed; [findingFrom] = the first speed whose first sentence gets FAST. */
    private fun voice(name: String, cer: (Double) -> Double, findingFrom: Double = 9.0) = VoiceBenchReport.SPEEDS.flatMap { s ->
        (1..5).map { i -> BenchTake(name, i, s, 4.0 / s, cer(s), if (i == 1 && s >= findingFrom) listOf("FAST") else emptyList()) }
    }

    @Test fun lowestCerAtNormalSpeedIsTheDefaultAndATieKeepsTheCurrentVoice() {
        val takes = voice("Kore", { 0.05 }) + voice("Puck", { 0.03 }) + voice("Thiha", { 0.03 })
        assertEquals("Puck", VoiceBenchReport.decide(takes, current = "Kore")!!.defaultVoice)
        assertEquals("Thiha", VoiceBenchReport.decide(takes, current = "Thiha")!!.defaultVoice)
    }

    @Test fun maxSpeedStopsAtTheCerMarginOrANewFindingAndTakesTheSlowestVoice() {
        val kore = voice("Kore", { s -> if (s < 1.14) 0.04 else 0.07 })          // 1.15× is 0.03 worse → stops at 1.10×
        val puck = voice("Puck", { 0.02 }, findingFrom = 1.20)                    // FAST from 1.20× → 1.15×
        val d = VoiceBenchReport.decide(kore + puck, current = "Kore")!!
        assertEquals(mapOf("Kore" to 1.10, "Puck" to 1.15), d.maxSpeedByVoice)
        assertEquals(1.10, d.maxVoiceSpeed)
        assertEquals(0.8, d.maxVideoSlow)
    }

    @Test fun aSteadyVoiceIsCappedAtTheTopSpeedAndAFindingAlreadyThereIsNotNew() {
        val takes = voice("Kore", { 0.01 }, findingFrom = 1.0)                    // FAST at every speed, not new
        assertEquals(VoiceBenchReport.MAX_VOICE_SPEED, VoiceBenchReport.decide(takes, "Kore")!!.maxVoiceSpeed)
    }

    @Test fun aTakeNotReadBackAtNormalSpeedGivesNoDecisionAndTheReportSaysTodaysValuesStay() {
        val takes = voice("Kore", { 0.01 }).map { if (it.speed == 1.0 && it.sentence == 2) it.copy(cer = null) else it }
        assertNull(VoiceBenchReport.decide(takes, "Kore"))
        val md = VoiceBenchReport.markdown(takes, null, "Kore", "2026-11-30", listOf("note"))
        assertTrue("| Kore | — | 0.010 |" in md && "today's values stay" in md && "- note" in md, md)
        val csv = VoiceBenchReport.csv(takes).lines()
        assertEquals("voice,sentence,speed,seconds,cer,findings", csv.first())
        assertEquals("Kore,2,1.00,4.00,,", csv[2])
    }

    @Test fun lrcLinesKeepTheirTimesInOrderAndSkipTags() {
        val lines = Lrc.parse("[ar:Someone]\n[00:12.5]ဒုတိယ\n[00:03.20] ပထမ\n[01:02]\n[01:05.123]တတိယ")
        assertEquals(listOf(LrcLine(3_200, "ပထမ"), LrcLine(12_500, "ဒုတိယ"), LrcLine(65_123, "တတိယ")), lines)
    }

    @Test fun theBenchToolsSpeedUpMeasureAndDrawATakeWithARealFfmpeg() {
        if (!BenchIo.ff("-version")) { println("theBenchTools… not executed: no ffmpeg"); return }
        val dir = kotlin.io.path.createTempDirectory("bench-tools").toFile()
        try {
            val take = File(dir, "t.wav")
            assertTrue(BenchIo.ff("-f", "lavfi", "-i", "aevalsrc='if(between(t,0.2,1.8),0.3*sin(2*PI*440*t),0)':s=24000:d=2", "-c:a", "pcm_s16le", take.path))
            val fast = File(dir, "t-1.25.wav")
            assertTrue(BenchIo.ff("-i", take.path, "-af", Atempo.chain(1.25f), "-c:a", "pcm_s16le", fast.path))
            val m = runBlocking { AudioMeasure(BenchIo.tools, BenchIo.ffmpeg, BenchIo.fs).measure(fast.path, dir.path, 60_000, syllables = 8) }
            assertEquals(1.6, assertIs<AudioMeasure.Result.Measured>(m, m.toString()).metrics.durationSec, 0.05)
            val png = File(dir, "v.png")
            BenchIo.waveforms(listOf(listOf(take, fast), listOf(take, null)), png)
            val img = ImageIO.read(png)
            assertEquals(440 to 128, img.width to img.height)
        } finally {
            dir.deleteRecursively()
        }
    }
}
