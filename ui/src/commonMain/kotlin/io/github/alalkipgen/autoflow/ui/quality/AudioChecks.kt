package io.github.alalkipgen.autoflow.ui.quality

import io.github.alalkipgen.autoflow.core.audio.*
import io.github.alalkipgen.autoflow.core.config.AudioCheckConfig
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.store.ArtifactStore
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.media.audio.AudioMeasure
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * AudioCheck in the background (P11-2b, next-level §6.4): a take, dub line or export is measured once per project and
 * hash — the project's `.cache/audio-check/` first, else ffmpeg, one file at a time — and never changed. Findings are
 * worked out when shown ([findings]) because the speech text, slot and median take can change after the measurement.
 * The app shell provides it as [LocalAudioChecks] only while flag `quality.audioCheck` is on; without ffmpeg nothing is
 * measured and no pill shows.
 */
class AudioChecks(private val fs: FileSystem, private val media: MediaTools?, val config: AudioCheckConfig = AudioCheckConfig(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)) {
    data class Key(val projectDir: String, val hash: String)

    private val _measured = MutableStateFlow<Map<Key, AudioMetrics>>(emptyMap())
    val measured: StateFlow<Map<Key, AudioMetrics>> = _measured
    private val asked = MutableStateFlow<Set<Key>>(emptySet())
    private val mutex = Mutex()

    /** Measure [file] as [hash] of [projectDir] unless it was asked before; the result lands in [measured]. */
    fun request(projectDir: String, hash: String, file: String) {
        val key = Key(projectDir, hash)
        var first = false
        asked.update { first = key !in it; it + key }
        if (!first) return
        scope.launch { mutex.withLock { measure(key, file) }?.let { m -> _measured.update { it + (key to m) } } }
    }

    /** [request] each artifact of [projectDir] (e.g. every selected take, for the project's median take). */
    fun requestArtifacts(projectDir: String, ids: Collection<ArtifactId>) {
        if (ids.all { Key(projectDir, it.value) in asked.value }) return
        scope.launch {
            val store = ArtifactStore(fs, projectDir)
            ids.forEach { id ->
                (store.get(id) as? CoreResult.Ok)?.value?.file?.let { request(projectDir, id.value, joinPath(joinPath(projectDir, ArtifactStore.ARTIFACTS_DIR), it)) }
            }
        }
    }

    /** The middle loudness of these takes of [projectDir] that are measured (null for none). */
    fun medianLufs(projectDir: String, hashes: Collection<String>): Double? =
        AudioCheck.median(hashes.mapNotNull { _measured.value[Key(projectDir, it)]?.lufs })

    /** The middle loudness of every measured take of [projectDir] (export mixes, `mix-…`, are not takes). */
    fun medianLufs(projectDir: String): Double? =
        AudioCheck.median(_measured.value.filterKeys { it.projectDir == projectDir && !it.hash.startsWith(MIX) }.values.mapNotNull { it.lufs })

    private suspend fun measure(key: Key, file: String): AudioMetrics? = try {
        val cache = AudioCheckCache(fs, key.projectDir)
        cache.get(key.hash)?.metrics ?: run {
            val runner = media?.runner ?: return null
            val ffmpeg = media.ffmpeg() ?: return null
            if (!fs.exists(file)) return null
            val work = joinPath(joinPath(key.projectDir, ".cache"), "audio-check")
            fs.createDirectories(work)
            val r = AudioMeasure(runner, ffmpeg, fs).measure(file, work, TIMEOUT_MS, config)
            (r as? AudioMeasure.Result.Measured)?.metrics?.also { cache.put(AudioCheckResult(key.hash, it, AudioCheck.findings(it, config))) }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /**
     * What to show for [m]: speech ([spoken] gives the rate; [medianLufs] the project's middle take) or a [mix] against
     * [targetLufs]. [overSec] = how much longer than its slot by today's fit check (Smart Fit / DubFit), so NO_FIT says
     * the same as the fit chip.
     */
    fun findings(m: AudioMetrics, spoken: String? = null, medianLufs: Double? = null, overSec: Double? = null,
        mix: Boolean = false, targetLufs: Double = AudioCheck.DEFAULT_TARGET_LUFS): List<AudioFinding> {
        val subject = if (mix) AudioSubject.MIX else AudioSubject.SPEECH
        val found = AudioCheck.findings(m.copy(syllables = spoken?.let(AudioCheck::syllables), slotSec = null), config, subject, medianLufs, targetLufs)
        return found + listOfNotNull(overSec?.takeIf { it > 0 && !mix }?.let { AudioFinding(AudioFindingKind.NO_FIT, kotlin.math.round(it * 10) / 10) })
    }

    companion object {
        const val TIMEOUT_MS = 10 * 60_000L
        /** The hash prefix of an export's mix check. */
        const val MIX = "mix-"

        /** The AudioCheck hash of an export's mix: its [file] and a [stamp] of that render (exports are not artifacts). */
        fun mixHash(file: String, stamp: String): String = MIX + Sha256.hex("$file|$stamp".encodeToByteArray()).take(24)

        /** One finding in plain words (next-level Appendix A). */
        fun text(f: AudioFinding, language: UiLanguage, mix: Boolean = false): String {
            val v = f.value
            return when (f.kind) {
                AudioFindingKind.QUIETER -> (if (mix) UiText.AUDIO_MIX_QUIETER else UiText.AUDIO_QUIETER).text(language)
                AudioFindingKind.LOUDER -> (if (mix) UiText.AUDIO_MIX_LOUDER else UiText.AUDIO_LOUDER).text(language)
                AudioFindingKind.PEAK -> UiText.AUDIO_PEAK.text(language, "db" to v)
                AudioFindingKind.CLIPPING -> UiText.AUDIO_CLIP.text(language)
                AudioFindingKind.LONG_PAUSE -> UiText.AUDIO_PAUSE.text(language, "s" to v)
                AudioFindingKind.LEAD -> UiText.AUDIO_LEAD.text(language, "s" to v)
                AudioFindingKind.TAIL -> UiText.AUDIO_TAIL.text(language, "s" to v)
                AudioFindingKind.CUT_OFF -> UiText.AUDIO_CUT.text(language)
                AudioFindingKind.FAST -> UiText.AUDIO_FAST.text(language, "r" to v)
                AudioFindingKind.SLOW -> UiText.AUDIO_SLOW.text(language)
                AudioFindingKind.NO_FIT -> UiText.AUDIO_NOFIT.text(language, "s" to v)
            }
        }
    }
}

/** The app's [AudioChecks] while flag `quality.audioCheck` is on; null = no AudioCheck pills. */
val LocalAudioChecks = staticCompositionLocalOf<AudioChecks?> { null }
