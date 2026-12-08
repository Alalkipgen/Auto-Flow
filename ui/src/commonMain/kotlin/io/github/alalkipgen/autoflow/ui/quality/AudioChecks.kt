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
 * AudioCheck in the background: a take, dub line or export is measured once per project and
 * hash — the project's `.cache/audio-check/` first, else ffmpeg, one file at a time — and never changed. Findings are
 * worked out when shown ([findings]) because the speech text, slot and median take can change after the measurement.
 * The app shell provides it as [LocalAudioChecks]; without ffmpeg nothing is
 * measured and no pill shows.
 */
class AudioChecks(private val fs: FileSystem, private val media: MediaTools?, val config: AudioCheckConfig = AudioCheckConfig(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)) {
    data class Key(val projectDir: String, val hash: String)

    private val _measured = MutableStateFlow<Map<Key, AudioMetrics>>(emptyMap())
    val measured: StateFlow<Map<Key, AudioMetrics>> = _measured
    private val asked = MutableStateFlow<Set<Key>>(emptySet())
    private val mutex = Mutex()
    /** How many times ffmpeg could not measure a file (guarded by [mutex]); after [MAX_TRIES] it is not asked again. */
    private val failed = mutableMapOf<Key, Int>()

    /**
     * Measure [file] as [hash] of [projectDir] unless it was asked before; the result lands in [measured]. A file not
     * measured (ffmpeg not found yet, the file not written yet, or ffmpeg failed) is measured again by a request
     * [RETRY_MS] later — ffmpeg is tried [MAX_TRIES] times at most.
     */
    fun request(projectDir: String, hash: String, file: String) {
        val key = Key(projectDir, hash)
        var first = false
        asked.update { first = key !in it; it + key }
        if (!first) return
        scope.launch {
            when (val r = mutex.withLock { measure(key, file) }) {
                is Measure.Done -> _measured.update { it + (key to r.metrics) }
                Measure.NotYet -> retryLater(key)
                Measure.Failed -> if (mutex.withLock { (failed.getOrElse(key) { 0 } + 1).also { failed[key] = it } } < MAX_TRIES) retryLater(key)
            }
        }
    }

    private suspend fun retryLater(key: Key) {
        delay(RETRY_MS)
        asked.update { it - key }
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

    private sealed interface Measure {
        data class Done(val metrics: AudioMetrics) : Measure
        /** Nothing ran: no ffmpeg (yet) or no file (yet). */
        data object NotYet : Measure
        data object Failed : Measure
    }

    private suspend fun measure(key: Key, file: String): Measure = try {
        val cache = AudioCheckCache(fs, key.projectDir)
        cache.get(key.hash)?.metrics?.let { Measure.Done(it) } ?: run {
            val runner = media?.runner ?: return Measure.NotYet
            val ffmpeg = media.ffmpeg() ?: return Measure.NotYet
            if (!fs.exists(file)) return Measure.NotYet
            val work = joinPath(joinPath(key.projectDir, ".cache"), "audio-check")
            fs.createDirectories(work)
            val r = AudioMeasure(runner, ffmpeg, fs).measure(file, work, TIMEOUT_MS, config)
            (r as? AudioMeasure.Result.Measured)?.metrics?.let {
                cache.put(AudioCheckResult(key.hash, it, AudioCheck.findings(it, config)))
                Measure.Done(it)
            } ?: Measure.Failed
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Measure.Failed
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
        /** A file not measured is asked again no sooner than this (so a screen redrawn often does not run ffmpeg each time). */
        const val RETRY_MS = 30_000L
        const val MAX_TRIES = 3
        /** The hash prefix of an export's mix check. */
        const val MIX = "mix-"

        /** The AudioCheck hash of an export's mix: its [file] and a [stamp] of that render (exports are not artifacts). */
        fun mixHash(file: String, stamp: String): String = MIX + Sha256.hex("$file|$stamp".encodeToByteArray()).take(24)

        /** One finding in plain words. */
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

/** The app's [AudioChecks]; null = no AudioCheck pills. */
val LocalAudioChecks = staticCompositionLocalOf<AudioChecks?> { null }
