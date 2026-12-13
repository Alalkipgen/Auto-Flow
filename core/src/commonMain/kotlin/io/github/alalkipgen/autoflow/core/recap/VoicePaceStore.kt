package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.io.FileSystem
import kotlin.jvm.Synchronized
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Voice pace per voice at [path] (`voice-pace.json` in the app files; in memory only without one). Advisory: a missing,
 * corrupt or unknown file starts clean, and a failed write keeps the paces in memory. Writes go to a temporary file
 * first and replace the old one in one move.
 */
class VoicePaceStore(private val fs: FileSystem? = null, private val path: String? = null) {
    private var cache: PaceFile? = null

    /** A measured voice: its pace and the rate budgets use. */
    data class Pace(val voice: String, val pace: Double, val samples: Int) {
        val rate: Double get() = VoicePace.budgetRate(pace)
    }

    /**
     * The measured pace of [lock]'s voice, null before its first sample. A lock with no model yet (a voice chip before
     * any take) takes the voice most recently measured with that provider and voice.
     */
    @Synchronized
    fun paceFor(lock: VoiceLock?): Pace? {
        lock ?: return null
        val voices = load().voices
        val key = VoicePace.key(lock.provider, lock.model, lock.voice) ?: return null
        val entry = voices[key]?.let { key to it }
            ?: if (lock.model.isBlank()) voices.entries.filter { (k, _) -> k.startsWith("${lock.provider}/") && k.endsWith("/${lock.voice}") }
                .maxByOrNull { it.value.at }?.toPair() else null
        return entry?.let { (_, v) -> Pace(lock.voice, v.pace, v.samples) }
    }

    /** Counts [measured] (one sample per voice), each once: the same takes measured again teach nothing. */
    @Synchronized
    fun record(measured: List<VoicePace.Measured>) {
        if (measured.isEmpty()) return
        val file = load()
        var clock = file.voices.values.maxOfOrNull { it.at } ?: 0L
        var changed = false
        val voices = file.voices.toMutableMap()
        for (m in measured) {
            val old = voices[m.key]
            if (old != null && m.print in old.seen) continue
            clock += 1
            voices[m.key] = VoiceEntry(VoicePace.update(old?.pace, m.sample), (old?.samples ?: 0) + 1, clock,
                ((old?.seen ?: emptyList()) + m.print).takeLast(KEEP_PRINTS))
            changed = true
        }
        if (!changed) return
        val next = PaceFile(VERSION, voices)
        cache = next
        save(next)
    }

    private fun load(): PaceFile = cache ?: try {
        if (fs != null && path != null && fs.exists(path)) JSON.decodeFromString<PaceFile>(fs.read(path).decodeToString())
            .takeIf { it.version == VERSION }?.let { f -> f.copy(voices = f.voices.filterValues { it.pace in VoicePace.MIN_PACE..VoicePace.MAX_PACE }) }
            ?: PaceFile()
        else PaceFile()
    } catch (e: Exception) {
        PaceFile()
    }.also { cache = it }

    private fun save(file: PaceFile) {
        if (fs == null || path == null) return
        try {
            path.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.let(fs::createDirectories)
            val tmp = "$path.tmp"
            fs.writeDurably(tmp, JSON.encodeToString(PaceFile.serializer(), file).encodeToByteArray())
            fs.atomicMove(tmp, path)
        } catch (e: Exception) {
            // Advisory: the paces stay in memory for this session.
        }
    }

    /** One voice: its pace, how many samples made it, when it last changed (a counter) and the prints already counted. */
    @Serializable
    private data class VoiceEntry(val pace: Double, val samples: Int = 1, val at: Long = 0, val seen: List<String> = emptyList())

    @Serializable
    private data class PaceFile(val version: Int = VERSION, val voices: Map<String, VoiceEntry> = emptyMap())

    private companion object {
        const val VERSION = 1
        const val KEEP_PRINTS = 20
        val JSON = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    }
}
