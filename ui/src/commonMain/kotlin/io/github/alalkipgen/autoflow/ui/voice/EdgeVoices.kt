package io.github.alalkipgen.autoflow.ui.voice

import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.alalkipgen.autoflow.ai.config.EdgeTtsConfig
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.media.audio.SongAudio
import io.github.alalkipgen.autoflow.ui.components.AfChip
import io.github.alalkipgen.autoflow.ui.components.GlassFilterChip
import io.github.alalkipgen.autoflow.ui.components.AfText
import io.github.alalkipgen.autoflow.ui.components.WrapRow
import io.github.alalkipgen.autoflow.ui.i18n.My
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.i18n.tr
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Edge "Read aloud" voices in the voice-lock pickers: free, no API key, next to the Gemini voices. */
object EdgeVoices {
    /** [VoiceLock.provider] of an Edge lock; its model is `tts.edge.model`. */
    const val PROVIDER = "edge"

    /** A voice job's pace: Edge's own `tts.edge.rpm` for an Edge lock, [OnDeviceVoices.RPM] on the device, else Gemini's [VoiceSpeakJob.RPM]. */
    fun rpm(lock: VoiceLock?, edgeRpm: Int): Int = when (lock?.provider) {
        PROVIDER -> edgeRpm.coerceAtLeast(1)
        OnDeviceVoices.PROVIDER -> if (OnDeviceVoices.isClone(lock)) OnDeviceVoices.CLONE_RPM else OnDeviceVoices.RPM
        else -> VoiceSpeakJob.RPM
    }

    /** Whole minutes [n] requests take at [rpm] (at least 1). */
    fun minutes(n: Int, rpm: Int): Int = maxOf(1, (n + rpm - 1) / rpm.coerceAtLeast(1))

    /** "Edge TTS" for an Edge lock, "Nara Mini" (or "VoxCPM2", My voice) on the device, else "Gemini TTS" — the name a Speak error starts with. */
    fun ttsName(lock: VoiceLock): String = when (lock.provider) {
        PROVIDER -> "Edge TTS"
        OnDeviceVoices.PROVIDER -> if (OnDeviceVoices.isClone(lock)) "VoxCPM2" else "Nara Mini"
        else -> "Gemini TTS"
    }

    /** The Gemini model a Gemini voice chip locks to: the current one, unless the lock is a free voice (Edge, on the device). */
    fun geminiModel(lock: VoiceLock?, models: List<String>): String? =
        lock?.takeIf { !freeVoice(it) }?.model?.takeIf { it.isNotBlank() } ?: models.firstOrNull()

    /** The Edge settings to offer: null unless `tts.edge` is set up in `config/models.json`. */
    fun offered(edge: EdgeTtsConfig?): EdgeTtsConfig? = edge?.takeIf { it.available }

    /** For the Koin modules. */
    fun offeredWith(config: ModelConfig?): () -> EdgeTtsConfig? = { offered(config?.tts?.edge) }
}

/**
 * Thiha / Nilar chips; a tap locks to that Edge voice ([tag] prefixes the test tags). [glass] (Dubbing and Voice &
 * Audio): the short label V3_EDGE_VOICES_SHORT with ⓘ (the full EDGE_VOICES caveat; [infoTag] on it) and glass
 * filter chips.
 */
@Composable
fun EdgeVoiceChips(edge: EdgeTtsConfig, lock: VoiceLock?, enabled: Boolean, tag: String, glass: Boolean = false, infoTag: String? = null,
    onPick: (VoiceLock) -> Unit) {
    if (glass) InfoLabel(tr(UiText.V3_EDGE_VOICES_SHORT), tr(UiText.EDGE_VOICES), infoTag)
    else AfText(My.breakSyllables(tr(UiText.EDGE_VOICES)), muted = true)
    WrapRow {
        edge.voicesFor("my").forEach { v ->
            val on = lock?.provider == EdgeVoices.PROVIDER && lock.voice == v.id
            val pick = { onPick(VoiceLock(EdgeVoices.PROVIDER, edge.model, v.id, "my")) }
            if (glass) GlassFilterChip(My.breakSyllables("${v.name} · Edge"), on, pick, Modifier.testTag("$tag-edge-${v.name}"), enabled = enabled)
            else AfChip(My.breakSyllables("${v.name} · Edge"), on, pick, Modifier.testTag("$tag-edge-${v.name}"), enabled = enabled)
        }
    }
}

/**
 * "Nilar · Edge" / "Shoon · Nara Mini" / "My voice · VoxCPM2" / "Charon · Gemini": a voice lock as people say it (not
 * the raw id and model), in [language] where a word is the app's own.
 */
fun voiceLabel(lock: VoiceLock, edge: EdgeTtsConfig?, language: UiLanguage = UiLanguage.ENGLISH): String = when (lock.provider) {
    EdgeVoices.PROVIDER -> "${edge?.voicesFor(lock.lang.ifBlank { "my" })?.firstOrNull { it.id == lock.voice }?.name ?: lock.voice} · Edge"
    OnDeviceVoices.PROVIDER -> OnDeviceVoices.label(lock, language)
    else -> "${lock.voice} · Gemini"
}

/**
 * Edge sends mp3; takes and joins need PCM WAV. ffmpeg decodes it through two fixed files in [dir] (one decode
 * at a time, overwritten each time, so nothing piles up). Null when ffmpeg or the folder is missing or it fails.
 */
class EdgeMp3Decoder(private val fs: FileSystem, private val dir: String?, private val media: () -> MediaTools?) {
    private val lock = Mutex()

    suspend fun wav(mp3: ByteArray): ByteArray? {
        val d = dir ?: return null
        val tools = media() ?: return null
        val runner = tools.runner ?: return null
        val ffmpeg = tools.ffmpeg() ?: return null
        return lock.withLock {
            try {
                fs.createDirectories(d)
                val input = joinPath(d, "edge.mp3")
                val output = joinPath(d, "edge.wav")
                fs.writeDurably(input, mp3)
                if (SongAudio.decodeMonoWav(runner, ffmpeg, input, output, d, RATE) == null) fs.read(output) else null
            } catch (e: CancellationException) {
                throw e // a cancel stops the caller; it is not a failed decode
            } catch (_: Exception) {
                null
            }
        }
    }

    companion object {
        /** Edge's own rate (`audio-24khz-…`), so nothing is resampled. */
        const val RATE = 24_000
        const val DIR = "edge-tts"
    }
}
