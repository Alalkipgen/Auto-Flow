package io.github.alalkipgen.autoflow.ai.recap

import io.github.alalkipgen.autoflow.ai.config.RecapScriptChunking
import io.github.alalkipgen.autoflow.ai.fake.FakeTextProvider
import io.github.alalkipgen.autoflow.core.io.FileSystem
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * D-135: how fast ✨ Write script answers with this key, learned from real answers, so a long recap is cut into parts
 * that fit [RecapScriptChunking.targetSeconds] instead of a fixed guess. One request is modelled as
 * [FIXED_MS] + msPerSecond × seconds of picked scenes; msPerSecond = Σ(latency − [FIXED_MS]) / Σ seconds over the last
 * [USE] timed answers of the model that answered last (another key, provider or model learns its own pace).
 *
 * Advisory like `UsageCounter`: kept at [path] (`~/.autoflow/script-pace.json`) when given, else in memory only.
 * A missing or broken file only means "not measured yet"; I/O errors never fail a script.
 */
class ScriptPace(private val fs: FileSystem? = null, private val path: String? = null) {
    private val mutex = Mutex()
    private var cache: PaceFile? = null

    /**
     * One successful answer: [seconds] of picked scenes written by [model] in [latencyMs] (the answering attempt).
     * Fake answers, untimed answers and spans under [MIN_SAMPLE_SECONDS] (mostly fixed cost) teach nothing.
     */
    suspend fun record(model: String, seconds: Long, latencyMs: Long) {
        if (model == FakeTextProvider.MODEL || latencyMs <= 0 || seconds < MIN_SAMPLE_SECONDS) return
        mutex.withLock {
            val next = PaceFile((load().samples + PaceSample(model, seconds, latencyMs)).takeLast(KEEP))
            cache = next
            save(next)
        }
    }

    /** Measured request milliseconds per second of picked scenes, or null before the first timed answer. */
    suspend fun msPerSecond(): Double? = mutex.withLock {
        val all = load().samples.filter { it.seconds >= MIN_SAMPLE_SECONDS && it.ms > 0 }
        val model = all.lastOrNull()?.model ?: return@withLock null
        val use = all.filter { it.model == model }.takeLast(USE)
        (use.sumOf { (it.ms - FIXED_MS).coerceAtLeast(0) }.toDouble() / use.sumOf { it.seconds }).coerceAtLeast(MIN_MS_PER_SECOND)
    }

    private fun load(): PaceFile = cache ?: try {
        if (fs != null && path != null && fs.exists(path)) JSON.decodeFromString<PaceFile>(fs.read(path).decodeToString()) else PaceFile()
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
            // Advisory: keep the pace in memory.
        }
    }

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true; prettyPrint = true }

        /** Paid once per request: Gemini 3.5 Flash time to first answer token, 10.86 s (Artificial Analysis). */
        const val FIXED_MS = 11_000L
        const val MIN_SAMPLE_SECONDS = 60L
        const val USE = 8
        const val KEEP = 24
        private const val MIN_MS_PER_SECOND = 1.0

        /** A measured part stays within these seconds of scenes: never a request per scene, never a 9k-token answer. */
        const val MIN_PART_SECONDS = 120
        const val MAX_PART_SECONDS = 900

        /** A whole recap is one request only while it is predicted to finish within this many targets. */
        const val SINGLE_FACTOR = 1.5

        /** Predicted wall time of one request for [seconds] of picked scenes. */
        fun predictMs(seconds: Long, msPerSecond: Double): Long = FIXED_MS + (msPerSecond * seconds).toLong()

        /** Seconds of scenes per part: [RecapScriptChunking.chunkSeconds] until measured, then what fits the target. */
        fun partSeconds(chunking: RecapScriptChunking, msPerSecond: Double?): Int =
            if (msPerSecond == null) chunking.chunkSeconds
            else ((chunking.targetSeconds * 1_000L - FIXED_MS) / msPerSecond).toInt().coerceIn(MIN_PART_SECONDS, MAX_PART_SECONDS)

        /** One request for a recap of [seconds]: within the single limit and, once measured, predicted to be quick enough. */
        fun single(chunking: RecapScriptChunking, seconds: Long, msPerSecond: Double?): Boolean =
            seconds <= chunking.singleMaxSeconds &&
                (msPerSecond == null || predictMs(seconds, msPerSecond) <= chunking.targetSeconds * 1_000L * SINGLE_FACTOR)
    }
}

@Serializable
internal data class PaceSample(val model: String, val seconds: Long, val ms: Long)

@Serializable
internal data class PaceFile(val samples: List<PaceSample> = emptyList())
