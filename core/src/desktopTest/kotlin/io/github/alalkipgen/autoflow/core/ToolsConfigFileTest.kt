package io.github.alalkipgen.autoflow.core

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The shipped `config/tools.json` reads, and equals the built-in defaults the app falls back to. */
class ToolsConfigFileTest {
    @Test
    fun theShippedFileEqualsTheDefaults() {
        assertEquals(ToolsConfig(), ToolsConfig.parse(File("../config/tools.json").readText()))
    }

    @Test
    fun missingBrokenOrNewerFilesNeverBreakStartUp() {
        assertEquals(ToolsConfig(), ToolsConfig.parse(null))
        assertEquals(ToolsConfig(), ToolsConfig.parse("{ not json"))
        val newer = ToolsConfig.parse("""{ "schemaVersion": 2, "subtitles": { "minCueMs": 500, "future": true }, "karaoke": {} }""")
        assertEquals(ToolsConfig.Subtitles(minCueMs = 500), newer.subtitles)
        assertEquals(ToolsConfig().transcribe, newer.transcribe)
    }

    @Test
    fun theSilenceModeShipsFixedAndAdaptiveIsOptIn() {
        val shipped = ToolsConfig.parse(File("../config/tools.json").readText()).silence
        assertEquals(ToolsConfig.Silence.FIXED, shipped.mode)
        assertTrue(!shipped.adaptive)
        assertEquals(listOf(20.0, 2.5, -37.0, -27.0, 650.0, 450.0, 50.0), with(shipped) {
            listOf(percentile.toDouble(), marginDb, floorMinDb, floorMaxDb, minPauseMs.toDouble(), minSpeechMs.toDouble(), frameMs.toDouble())
        }, "the spec's floor: p20 + 2.5 dB within −37 … −27 dB, pauses ≥ 0.65 s, speech ≥ 0.45 s")
        assertTrue(ToolsConfig.parse("""{ "silence": { "mode": "adaptive" } }""").silence.adaptive)
        assertTrue(!ToolsConfig.parse("""{ "silence": { "mode": "loud" } }""").silence.adaptive, "an unknown mode is fixed")
    }

    @Test
    fun everyToneChipHasAStyleAndNoToneHasNone() {
        val tts = ToolsConfig.parse(File("../config/tools.json").readText()).tts
        val elder = io.github.alalkipgen.autoflow.core.voice.VoiceTakes.ELDER
        for (tone in io.github.alalkipgen.autoflow.core.voice.VoiceTakes.TONES - elder) assertTrue(!tts.style(tone).isNullOrBlank(), tone)
        assertNull(tts.style(elder), "Elder is made after TTS (ffmpeg), never with style text")
        assertNull(tts.style(null)); assertNull(tts.style("shouting"))
        assertNull(ToolsConfig.parse("""{ "tts": { "tones": { "calm": 3, "news": "" } } }""").tts.style("calm"))
    }

    @Test
    fun voiceSpeedLimitsShipPerVoiceAndSmartFitReadsTheSameMap() {
        val shipped = ToolsConfig.parse(File("../config/tools.json").readText())
        assertEquals(mapOf("Kore" to 1.05, "Puck" to 1.05, "Thiha" to 1.05, "Nilar" to 1.15, "Charon" to 1.0), shipped.voiceSpeedLimits)
        assertEquals(shipped.voiceSpeedLimits, shipped.smartFit.voiceSpeedLimits)
        assertEquals(io.github.alalkipgen.autoflow.core.recap.SmartFitConfig.Recommend(minVideoSlow = 0.8f, maxFreezeMs = 1_500), shipped.smartFit.recommend)
        val edited = ToolsConfig.parse("""{ "voiceSpeedLimits": { "Kore": 1.1 } }""")
        assertEquals(1.1f, edited.smartFit.limitFor("Kore"))
        assertEquals(1.0f, edited.smartFit.limitFor("Nilar"), "a voice left out of the file gets maxVoiceSpeed")
    }

    @Test
    fun watchModeShipsTheSpecProxy() {
        val watch = ToolsConfig.parse(File("../config/tools.json").readText()).watch
        assertEquals(ToolsConfig.Watch(proxyShortSide = 360, fps = 1.0, slowFps = 0.5, audioRate = 16_000), watch,
            "watch proxy: ≤ 360p, 1 fps (0.5 option), mono 16 kHz")
    }
}
