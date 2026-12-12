package io.github.alalkipgen.autoflow.ui.jobs

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.registry.Engine
import io.github.alalkipgen.autoflow.ai.retry.GeminiKeys
import io.github.alalkipgen.autoflow.ai.retry.NetworkFailure
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceFailure
import io.github.alalkipgen.autoflow.core.recap.AiJobExecutor
import io.github.alalkipgen.autoflow.core.recap.AiJobState
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.quality.grouped
import io.github.alalkipgen.autoflow.ui.recap.KeySwitchReason
import io.github.alalkipgen.autoflow.ui.recap.RecapModel
import io.github.alalkipgen.autoflow.ui.recap.WatchLedgerJob
import io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranslateJob
import io.github.alalkipgen.autoflow.ui.subtitles.VideoOcr
import io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber
import io.github.alalkipgen.autoflow.ui.voice.EdgeVoices
import io.github.alalkipgen.autoflow.ui.voice.VoiceSpeakJob

/**
 * What a Subtitles job card says while its job has no items yet, instead of "0 of 0": paused (and why), stopped with the
 * reason, or starting. [error] is the [jobErrorText] already in [language].
 */
internal fun emptyJobText(state: AiJobState, error: String?, language: UiLanguage): String = when (state) {
    AiJobState.PAUSED -> UiText.JOB_PAUSED.text(language) + (error?.let { " $it" } ?: "")
    AiJobState.FAILED -> UiText.JOB_STOPPED_DETAIL.text(language, "detail" to (error ?: "")).trim()
    else -> UiText.NOTIFY_STARTING.text(language)
}

/**
 * An AI job's `error` as the job card says it in [language] (shared by the Subtitles panels,
 * Voice & Audio's Speak card and the Jobs card). The engines keep their English texts (and the jobs file its old ones, so
 * old jobs still read); the known ones get the UI's words: the pause request says nothing (the card already says Paused),
 * "Gemini is busy (…)" / "Chatbox AI is busy (…)" drop the raw API detail, "No connection to … (…)" says to reconnect, a TTS model's "… is busy (…). Resume to go on." names the TTS
 * ([EdgeVoices.ttsName] of [lock] when known), no Gemini / no TTS / no sound / no ffmpeg / video changed and a job Android
 * would not start in the background get their own strings, every key at its daily limit says when they reset (from now) and
 * a Watch job that moves to another key says why (daily limit, key not accepted, not allowed), which and how big the upload is,
 * a job paused at its run budget ([AiJobExecutor.budgetPaused]) says where; anything else stays as it is (the detail).
 */
internal fun jobErrorText(error: String?, language: UiLanguage = UiLanguage.ENGLISH, lock: VoiceLock? = null): String? = when {
    error == null || error == VideoTranscriber.PAUSED || error == VideoOcr.PAUSED -> null
    GeminiKeys.ALL_AT_LIMIT in error -> UiText.GEMINI_KEYS_ALL_AT_LIMIT.text(language, "left" to GeminiKeys.left(GeminiKeys.msToReset(nowMs())))
    WatchLedgerJob.keySwitchOf(error) != null -> WatchLedgerJob.keySwitchOf(error)!!.let { (from, to, mb, why) ->
        when (why) {
            KeySwitchReason.DAILY_LIMIT -> UiText.WATCH_KEY_SWITCH
            KeySwitchReason.REFUSED -> UiText.WATCH_KEY_SWITCH_REFUSED
            KeySwitchReason.DENIED -> UiText.WATCH_KEY_SWITCH_DENIED
        }.text(language, "from" to from, "to" to to, "mb" to mb)
    }
    error.startsWith(NO_CONNECTION) -> UiText.AI_NO_CONNECTION_RESUME.text(language)
    error.startsWith(GEMINI_BUSY) -> UiText.V3_GEMINI_BUSY_RESUME.text(language)
    error.startsWith(CHATBOX_BUSY) -> UiText.V3_VOICE_BUSY_RESUME.text(language, "name" to Engine.CHATBOX.label)
    BUDGET_PAUSED.matchEntire(error) != null -> BUDGET_PAUSED.matchEntire(error)!!.groupValues.let { (_, limit, used, next) ->
        UiText.RUN_BUDGET_PAUSED.text(language, "limit" to grouped(limit.toLong()), "used" to grouped(used.toLong()), "next" to grouped(next.toLong()))
    }
    error == AiJobExecutor.BACKGROUND_REFUSED -> UiText.AI_JOB_BACKGROUND_REFUSED.text(language)
    error == AiJobExecutor.FGS_LIMIT -> UiText.FGS_LIMIT_PAUSED.text(language)
    error == VideoTranscriber.NO_GEMINI || error == SubtitleTranslateJob.NO_GEMINI || error == VideoOcr.NO_GEMINI -> UiText.V3_SUB_NO_GEMINI.text(language)
    error == VoiceSpeakJob.NO_TTS -> UiText.V3_VA_NO_TTS.text(language)
    error == RecapModel.TTS_OFF -> UiText.TTS_UNAVAILABLE.text(language)
    error == SPEECH_UNREADABLE -> UiText.TTS_AUDIO_UNREADABLE.text(language)
    OnDeviceFailure.PREFIX in error -> onDeviceFailureText(error, language)
    error.startsWith(TTS_FAILED) -> UiText.TTS_FAILED.text(language, "detail" to error.removePrefix(TTS_FAILED))
    error == VideoTranscriber.NO_ON_DEVICE || error == VideoOcr.NO_ON_DEVICE -> UiText.OD_MODELS_MISSING.text(language)
    error == VideoTranscriber.NO_SOUND -> UiText.MOVIE_NO_SOUND_TO_TRANSCRIBE.text(language)
    error == VideoTranscriber.NO_FFMPEG -> UiText.V3_SUB_NO_FFMPEG.text(language)
    error == VideoTranscriber.VIDEO_CHANGED -> UiText.V3_SUB_VIDEO_CHANGED.text(language)
    error == VideoOcr.NO_FFMPEG -> UiText.V3_OCR_NO_FFMPEG.text(language)
    error == VideoOcr.VIDEO_CHANGED -> UiText.V3_OCR_VIDEO_CHANGED.text(language)
    error == VideoOcr.OLD_JOB -> UiText.V3_OCR_OLD_JOB.text(language)
    else -> TTS_BUSY.matchEntire(error)?.let { m ->
        UiText.V3_VOICE_BUSY_RESUME.text(language, "name" to (lock?.let(EdgeVoices::ttsName) ?: ttsNameOf(m.groupValues[1])))
    } ?: error
}

/**
 * The pause of an AI job whose request [isBusy][io.github.alalkipgen.autoflow.ai.retry.isBusy] says to wait: "<service> is
 * busy (<detail>). <then>", or "No connection to <service> (<detail>). <then>" when the network failed. [jobErrorText] says
 * both in the UI language.
 */
internal fun AiResult.Failed.pauseText(service: String, then: String = "Resume to go on."): String =
    if (code == NetworkFailure.NETWORK) "$NO_CONNECTION to $service ($msg). $then" else "$service is busy ($msg). $then"

/** [pauseText] for a 429 the call could not wait out. */
internal fun AiResult.RateLimited.pauseText(service: String): String = "$service is busy (${message.ifBlank { "rate limited" }}). Resume to go on."

/** A failed call's detail with who answered in front, once: Chatbox AI's own texts already start with its name. */
internal fun aiDetail(service: String, msg: String): String = if (msg.startsWith(service)) msg else "$service: $msg"

/** [aiDetail] of a detail that does not say who answered: Chatbox AI's own texts start with its name, others are Gemini's. */
internal fun aiDetail(msg: String): String =
    aiDetail(if (msg.startsWith(Engine.CHATBOX.label)) Engine.CHATBOX.label else Engine.GEMINI.label, msg)

/**
 * [OnDeviceFailure]'s text in the UI language: a step's model ("<prefix><detail>") offers AI (Gemini) on its card; a
 * voice ("<voice name>: <prefix><detail>") offers an Edge or Gemini voice. Neither is switched to by itself.
 */
private fun onDeviceFailureText(error: String, language: UiLanguage): String {
    val name = error.substringBefore(OnDeviceFailure.PREFIX).trim().removeSuffix(":").trim()
    val detail = error.substringAfter(OnDeviceFailure.PREFIX)
    return if (name.isEmpty()) UiText.OD_STEP_FAILED.text(language, "detail" to detail)
    else UiText.OD_VOICE_FAILED.text(language, "name" to name, "detail" to detail)
}

/** A TTS answer whose audio is not a WAV it can read (Movie Recap, Dubbing and Text to voice say the same). */
internal const val SPEECH_UNREADABLE = "The speech audio cannot be read"

/** How a Gemini TTS failure's detail starts ([aiDetail] of `Gemini TTS`). */
private const val TTS_FAILED = "Gemini TTS: "

/** How a job whose request found no network starts its pause ([pauseText]). */
private const val NO_CONNECTION = "No connection"

/** How [VideoTranscriber] starts its busy pause ("Gemini is busy (429 …). Resume to go on."). */
private const val GEMINI_BUSY = "Gemini is busy"

/** The same pause when Chatbox AI answers Transcribe or text. */
private val CHATBOX_BUSY = "${Engine.CHATBOX.label} is busy"

/** [VoiceSpeakJob]'s busy pause: "<model or TTS name> is busy (<detail>). Resume to go on." */
private val TTS_BUSY = Regex("""^(.+?) is busy \(.*\)\. Resume to go on\.$""", RegexOption.DOT_MATCHES_ALL)

/** Without the job's voice: the name the job wrote (a model id or "Edge TTS" / "Gemini TTS") said as the TTS it is. */
private fun ttsNameOf(name: String): String = if (name.startsWith("Edge", ignoreCase = true)) "Edge TTS" else "Gemini TTS"

private fun nowMs(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()

/** [AiJobExecutor.budgetPaused]: the cap, the tokens counted so far and the next item's high end. */
private val BUDGET_PAUSED = Regex(Regex.escape(AiJobExecutor.BUDGET_PAUSED) + """ (\d+) tokens: (\d+) used, up to (\d+) more\. .*""")
