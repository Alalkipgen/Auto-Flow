package io.github.alalkipgen.autoflow.ui.jobs

import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobExecutor
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.voice.EdgeVoices
import io.github.alalkipgen.autoflow.ui.voice.VoiceSpeakJob
import kotlin.test.*

/** The Speak job's English errors are said in the UI language on the Speak card and the Jobs card. */
class JobErrorsTest {
    private val nilar = VoiceLock(EdgeVoices.PROVIDER, "edge-tts", "my-MM-NilarNeural", "my")
    private val kore = VoiceLock("gemini", "tts-a", "Kore", "my")

    @Test fun ttsBusyNamesTheTts() = UiLanguage.entries.forEach { l ->
        val edge = UiText.V3_VOICE_BUSY_RESUME.text(l, "name" to "Edge TTS")
        val gemini = UiText.V3_VOICE_BUSY_RESUME.text(l, "name" to "Gemini TTS")
        assertEquals(edge, jobErrorText("Edge TTS is busy (rate limited). Resume to go on.", l, nilar))
        assertEquals(gemini, jobErrorText("tts-a is busy (429 Resource exhausted). Resume to go on.", l, kore))
        // Without the job's voice (Jobs card): the name the job wrote.
        assertEquals(edge, jobErrorText("Edge TTS is busy (x). Resume to go on.", l))
        assertEquals(gemini, jobErrorText("gemini-3.8-flash-tts is busy (x). Resume to go on.", l))
        assertFalse("{name}" in gemini)
    }

    /** Gemini keys: every key at its daily limit says when they reset; a Watch job moving to another key says which and how big. */
    @Test fun keyLimitsAreSaidInTheUiLanguage() = UiLanguage.entries.forEach { l ->
        // The time left is counted from now, not from when the job paused: the text is the one for a moment
        // between just before and just after it was made (a minute, or midnight, may turn meanwhile).
        fun limitAt(ms: Long) = UiText.GEMINI_KEYS_ALL_AT_LIMIT.text(l, "left" to io.github.alalkipgen.autoflow.ai.retry.GeminiKeys.left(
            io.github.alalkipgen.autoflow.ai.retry.GeminiKeys.msToReset(ms)))
        fun now() = kotlin.time.Clock.System.now().toEpochMilliseconds()
        fun assertLimitText(error: String, lock: VoiceLock? = null) {
            val before = now(); val said = jobErrorText(error, l, lock); val after = now()
            assertTrue(said == limitAt(before) || said == limitAt(after), "$said")
        }
        assertLimitText("Gemini is busy (All keys at their daily limit; they reset at midnight Pacific, in 3 h 0 min). Resume to go on.")
        assertLimitText("tts-a is busy (All keys at their daily limit; they reset at midnight Pacific, in 1 h 0 min). Resume to go on.", kore)
        val switch = io.github.alalkipgen.autoflow.ui.recap.WatchLedgerJob.keySwitch(1, 2, 38)
        assertEquals(UiText.WATCH_KEY_SWITCH.text(l, "from" to 1, "to" to 2, "mb" to 38L), jobErrorText(switch, l))
        val refused = io.github.alalkipgen.autoflow.ui.recap.WatchLedgerJob.keySwitch(1, 3, 38, io.github.alalkipgen.autoflow.ui.recap.KeySwitchReason.REFUSED)
        assertEquals("Gemini did not accept key 1. Resume uploads the video again with key 3 (38 MB) and goes on there.", refused)
        assertEquals(UiText.WATCH_KEY_SWITCH_REFUSED.text(l, "from" to 1, "to" to 3, "mb" to 38L), jobErrorText(refused, l))
        val denied = io.github.alalkipgen.autoflow.ui.recap.WatchLedgerJob.keySwitch(2, 1, 5, io.github.alalkipgen.autoflow.ui.recap.KeySwitchReason.DENIED)
        assertEquals("Gemini key 2 may not do this work. Resume uploads the video again with key 1 (5 MB) and goes on there.", denied)
        assertEquals(UiText.WATCH_KEY_SWITCH_DENIED.text(l, "from" to 2, "to" to 1, "mb" to 5L), jobErrorText(denied, l))
        assertEquals(UiText.WATCH_KEY_SWITCH.text(l, "from" to 1, "to" to 2, "mb" to 38L), jobErrorText(switch, l), "the daily limit text is unchanged")
    }

    /** The network failed: the job pauses with the service's name, the card says to reconnect, in the UI language. */
    @Test fun noConnectionSaysToReconnectThenResume() = UiLanguage.entries.forEach { l ->
        val offline = io.github.alalkipgen.autoflow.ai.AiResult.Failed("network", "Cannot reach the Gemini API: Connection refused")
        assertEquals("No connection to Gemini (Cannot reach the Gemini API: Connection refused). Resume to go on.", offline.pauseText("Gemini"))
        assertEquals(UiText.AI_NO_CONNECTION_RESUME.text(l), jobErrorText(offline.pauseText("Gemini"), l))
        assertEquals(UiText.AI_NO_CONNECTION_RESUME.text(l), jobErrorText(offline.pauseText("Edge TTS"), l, nilar))
        val busy = io.github.alalkipgen.autoflow.ai.AiResult.Failed("http_503", "overloaded")
        assertEquals("Gemini is busy (overloaded). Check again to go on.", busy.pauseText("Gemini", "Check again to go on."))
        assertEquals(UiText.V3_GEMINI_BUSY_RESUME.text(l), jobErrorText(busy.pauseText("Gemini"), l))
    }

    /** Chatbox AI answering text or Transcribe is named as itself, and its own texts are not prefixed twice. */
    @Test fun chatboxIsNamedAsItself() = UiLanguage.entries.forEach { l ->
        val busy = io.github.alalkipgen.autoflow.ai.AiResult.Failed("http_503", "Chatbox AI: overloaded").pauseText("Chatbox AI")
        assertEquals("Chatbox AI is busy (Chatbox AI: overloaded). Resume to go on.", busy)
        assertEquals(UiText.V3_VOICE_BUSY_RESUME.text(l, "name" to "Chatbox AI"), jobErrorText(busy, l))
        val limited = io.github.alalkipgen.autoflow.ai.AiResult.RateLimited(null, "").pauseText("Chatbox AI")
        assertEquals("Chatbox AI is busy (rate limited). Resume to go on.", limited)
        assertEquals(UiText.V3_GEMINI_BUSY_RESUME.text(l), jobErrorText("Gemini is busy (429). Resume to go on.", l), "old jobs still read")
    }

    @Test fun aDetailSaysWhoAnsweredOnce() {
        assertEquals("Chatbox AI: The license key you entered does not exist.", aiDetail("Chatbox AI", "Chatbox AI: The license key you entered does not exist."))
        assertEquals("Chatbox AI: gpt-6-luna gave no answer within 180 s", aiDetail("Chatbox AI", "gpt-6-luna gave no answer within 180 s"))
        assertEquals("Gemini: API key not valid", aiDetail("Gemini", "API key not valid"))
        assertEquals("Gemini: Answer blocked: SAFETY", aiDetail("Answer blocked: SAFETY"))
        assertEquals("Chatbox AI: no points left", aiDetail("Chatbox AI: no points left"))
    }

    @Test fun noTtsKeyHasItsOwnString() = UiLanguage.entries.forEach { l ->
        assertEquals(UiText.V3_VA_NO_TTS.text(l), jobErrorText(VoiceSpeakJob.NO_TTS, l))
    }

    /** Android would not start the job in the background: the Jobs card says so in the UI language, with Resume. */
    @Test fun aJobRefusedInTheBackgroundSaysToResume() = UiLanguage.entries.forEach { l ->
        assertEquals(UiText.AI_JOB_BACKGROUND_REFUSED.text(l), jobErrorText(AiJobExecutor.BACKGROUND_REFUSED, l))
        val paused = AiJob("j", AiJobKind.DUB_TTS, "/p/D.autoflow", items = listOf("l1", "l2"), state = AiJobState.PAUSED,
            error = AiJobExecutor.BACKGROUND_REFUSED)
        val row = jobRows(null, null, null, listOf(paused), l).single()
        assertEquals(UiText.AI_JOB_BACKGROUND_REFUSED.text(l), row.reason)
        assertEquals(2, row.resumeCount, "Resume runs the two lines left")
    }

    /** Android's 6-hour background limit paused the job: the Jobs card says it continues when the app opens. */
    @Test fun aJobPausedAtTheSixHourLimitSaysSo() = UiLanguage.entries.forEach { l ->
        assertEquals(UiText.FGS_LIMIT_PAUSED.text(l), jobErrorText(AiJobExecutor.FGS_LIMIT, l))
        assertTrue(AiJobExecutor.waitsForTheApp(AiJob("j", AiJobKind.DUB_TTS, "/p", state = AiJobState.PAUSED, error = AiJobExecutor.FGS_LIMIT)))
        assertFalse(AiJobExecutor.waitsForTheApp(AiJob("j", AiJobKind.DUB_TTS, "/p", state = AiJobState.FAILED, error = AiJobExecutor.FGS_LIMIT)))
    }

    /** Movie Recap's voice errors read in the UI language on the voice card and the Jobs card. */
    @Test fun recapVoiceErrorsAreSaidInTheUiLanguage() = UiLanguage.entries.forEach { l ->
        assertEquals(UiText.TTS_UNAVAILABLE.text(l), jobErrorText(io.github.alalkipgen.autoflow.ui.recap.RecapModel.TTS_OFF, l))
        assertEquals(UiText.TTS_AUDIO_UNREADABLE.text(l), jobErrorText(SPEECH_UNREADABLE, l))
        assertEquals(UiText.TTS_FAILED.text(l, "detail" to "API key not valid"), jobErrorText("Gemini TTS: API key not valid", l))
    }

    /** A model on the device that cannot run is said plainly: a step's offers AI (Gemini) on its card, a voice's another voice. */
    @Test fun anOnDeviceFailureIsSaidPlainlyWithAnOnlineEngineOffered() = UiLanguage.entries.forEach { l ->
        val prefix = io.github.alalkipgen.autoflow.core.ondevice.OnDeviceFailure.PREFIX
        assertEquals(UiText.OD_STEP_FAILED.text(l, "detail" to "not enough memory"), jobErrorText(prefix + "not enough memory", l))
        val voice = jobErrorText("Nara Mini: ${prefix}graph failed", l, VoiceLock("on-device", "nara-mini", "nara-mini", "my"))
        assertEquals(UiText.OD_VOICE_FAILED.text(l, "name" to "Nara Mini", "detail" to "graph failed"), voice)
        assertFalse(prefix in voice!! || "{" in voice)
    }

    @Test fun anyOtherErrorStaysAsTheDetail() {
        assertEquals("Edge: socket closed", jobErrorText("Edge: socket closed", UiLanguage.BURMESE, nilar))
        assertNull(jobErrorText(null, UiLanguage.BURMESE, kore))
    }

    @Test fun aJobWithNoItemsYetSaysItsStateNotZeroOfZero() {
        assertEquals("Starting…", emptyJobText(AiJobState.RUNNING, null, UiLanguage.ENGLISH))
        assertEquals("Paused Edge: socket closed", emptyJobText(AiJobState.PAUSED, "Edge: socket closed", UiLanguage.ENGLISH))
        assertEquals("Stopped: Edge: socket closed", emptyJobText(AiJobState.FAILED, "Edge: socket closed", UiLanguage.ENGLISH))
        assertEquals("ရပ်သွားတယ်:", emptyJobText(AiJobState.FAILED, null, UiLanguage.BURMESE))
    }
}
