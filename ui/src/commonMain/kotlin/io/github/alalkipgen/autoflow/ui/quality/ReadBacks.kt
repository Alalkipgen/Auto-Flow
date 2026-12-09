package io.github.alalkipgen.autoflow.ui.quality

import androidx.compose.runtime.staticCompositionLocalOf
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.ReadClip
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.readback.ReadBackReader
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.usage.CostRates
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.quality.ReadBackCache
import io.github.alalkipgen.autoflow.core.quality.ReadBackCompare
import io.github.alalkipgen.autoflow.core.quality.ReadBackHeard
import io.github.alalkipgen.autoflow.core.quality.ReadBackResult
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * ✨ Read back: never automatic — the UI shows [estimate] in an approval card and only a
 * confirmed [start] sends audio. What was heard is kept by artifact hash in the project's `.cache/read-back/`, so a take
 * is paid for once; [result] compares it with the take's text each time it is shown. The app shell provides it as
 * [LocalReadBacks].
 */
class ReadBacks(
    private val fs: FileSystem,
    private val transcribe: TranscribeProvider?,
    val config: ToolsConfig.ReadBack = ToolsConfig.ReadBack(),
    private val rates: CostRates = CostRates(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    data class Key(val projectDir: String, val hash: String)

    /** One take or dub line: its artifact hash, audio file and the text the voice was given (Lexicon applied). */
    data class Clip(val hash: String, val file: String, val intended: String)

    /** The run of [projectDir]: [done] of [total] requests; when finished, how many clips were [read] / left [unread] and why. */
    data class Run(val projectDir: String, val total: Int, val done: Int = 0, val active: Boolean = true, val read: Int = 0,
        val unread: Int = 0, val error: String? = null)

    private val compare = ReadBackCompare(config)
    private val _heard = MutableStateFlow<Map<Key, String>>(emptyMap())
    val heard: StateFlow<Map<Key, String>> = _heard
    private val _run = MutableStateFlow<Run?>(null)
    val run: StateFlow<Run?> = _run
    private val loaded = MutableStateFlow<Set<Key>>(emptySet())

    /** Reads what is already cached for [hashes] of [projectDir] (no AI call). */
    fun load(projectDir: String, hashes: Collection<String>) {
        val keys = hashes.map { Key(projectDir, it) }.filter { it !in loaded.value && it !in _heard.value }
        if (keys.isEmpty()) return
        loaded.update { it + keys }
        scope.launch {
            val cache = ReadBackCache(fs, projectDir)
            val found = keys.mapNotNull { k -> runCatching { cache.get(k.hash) }.getOrNull()?.let { k to it.heard } }
            if (found.isNotEmpty()) _heard.update { it + found }
            // [loaded] only stops a second read while this one runs: a clip not found (not read back yet, or its cache
            // file could not be read just now) is looked up again next time, so it is not paid for twice.
            loaded.update { it - keys.toSet() }
        }
    }

    /** The text compared with what was heard, or null when [clip] was not read back yet. */
    fun result(projectDir: String, clip: Clip): ReadBackResult? = _heard.value[Key(projectDir, clip.hash)]?.let { compare.compare(clip.intended, it) }

    /** The clips of [clips] that still need a request (not heard yet, file present). */
    fun pending(projectDir: String, clips: List<Clip>): List<Clip> =
        clips.distinctBy { it.hash }.filter { Key(projectDir, it.hash) !in _heard.value && it.intended.isNotBlank() }

    /** The cost range of reading back [clips] that are [pending] (durations from the WAV header, else ~128 kb/s; only the header is read). */
    suspend fun estimate(projectDir: String, clips: List<Clip>): CostEstimate = withContext(Dispatchers.Default) {
        val sizes = pending(projectDir, clips).mapNotNull { c ->
            runCatching { if (!fs.exists(c.file)) null else fs.size(c.file).let { n -> durationMs(fs.readRange(c.file, 0, 44), n) to n } }.getOrNull()
        }
        CostEstimate.readBack(sizes, config.clipsPerRequest, rates)
    }

    /**
     * Starts reading back the [pending] [clips] of [projectDir] unless a run is active; false when nothing starts. The
     * clips go [ToolsConfig.ReadBack.clipsPerRequest] at a time: only those files are read, and what was heard is kept at
     * once, so a long dub's earlier answers survive a later failure or a stop. A failed batch ends the run with its reason.
     */
    fun start(projectDir: String, clips: List<Clip>): Boolean {
        val provider = transcribe ?: return false
        val todo = pending(projectDir, clips)
        if (todo.isEmpty() || _run.value?.active == true) return false
        val reader = ReadBackReader(provider, config.clipsPerRequest)
        val per = config.clipsPerRequest.coerceAtLeast(1)
        val chunks = todo.withIndex().chunked(per)
        _run.value = Run(projectDir, chunks.size)
        scope.launch {
            val cache = ReadBackCache(fs, projectDir)
            var read = 0
            var error: String? = null
            for ((i, chunk) in chunks.withIndex()) {
                val audio = chunk.mapNotNull { (k, c) ->
                    runCatching { fs.read(c.file) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { ReadClip(k + 1, it, mime(c.file)) }
                }
                val r: AiResult<ReadBackReader.Outcome> = if (audio.isEmpty()) AiResult.Ok(ReadBackReader.Outcome(emptyMap(), emptyMap(), null, 0)) else try {
                    reader.read(audio, "my")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    AiResult.Failed("read_back", e.message ?: "read back failed")
                }
                when (r) {
                    is AiResult.Ok -> {
                        val heard = r.value.texts.map { (n, text) -> Key(projectDir, todo[n - 1].hash) to text }
                        heard.forEach { (k, text) -> runCatching { cache.put(ReadBackHeard(k.hash, text, r.usage?.model)) } }
                        _heard.update { it + heard }
                        read += heard.size
                        if (error == null) error = r.value.unresolved.values.firstOrNull()
                    }
                    is AiResult.Failed -> error = r.msg.ifBlank { r.code }
                    is AiResult.RateLimited -> error = r.message.ifBlank { "rate limited" }
                    is AiResult.Deferred -> error = r.instruction
                }
                if (r !is AiResult.Ok) break
                _run.update { it?.copy(done = i + 1) }
            }
            val unread = todo.size - read
            _run.update { it?.copy(active = false, read = read, unread = unread,
                error = error ?: if (unread > 0) "audio file missing" else null) }
        }
        return true
    }

    /** Clears a finished run's summary. */
    fun dismiss() = _run.update { if (it?.active == true) it else null }

    companion object {
        /** A plain WAV's length from its [header] byte rate and its [size]; anything else as ~128 kb/s. */
        private fun durationMs(header: ByteArray, size: Long): Long {
            fun le32(at: Int) = (0..3).fold(0L) { acc, k -> acc or ((header[at + k].toLong() and 0xFF) shl (8 * k)) }
            val wav = header.size >= 44 && size > 44 && header.decodeToString(0, 4) == "RIFF" && header.decodeToString(8, 12) == "WAVE"
            val rate = if (wav) le32(28) else 0L
            return if (rate > 0) (size - 44) * 1000L / rate else size / 16L
        }

        fun mime(file: String): String = when (file.substringAfterLast('.', "").lowercase()) {
            "mp3" -> "audio/mpeg"
            "m4a", "mp4", "aac" -> "audio/mp4"
            "ogg", "opus" -> "audio/ogg"
            "flac" -> "audio/flac"
            else -> "audio/wav"
        }
    }
}

/** Read-back for the screens below the app shell; null = none. */
val LocalReadBacks = staticCompositionLocalOf<ReadBacks?> { null }
