package io.github.alalkipgen.autoflow.ai.retry

import io.github.alalkipgen.autoflow.core.io.FileSystem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Saved Gemini marks (GLOSSARY) at [path] (`gemini-marks.json` in the app files): the day's daily limits, `limit: 0`
 * answers, refused keys and spent days of [GeminiKeys], each slot with the [KeySlot.print] of its key — never the key.
 * Advisory like [io.github.alalkipgen.autoflow.ai.usage.UsageCounter]: a missing, corrupt or unknown file starts clean, a
 * failed write keeps the marks in memory. Writes go to a temporary file first and replace the old one in one move.
 */
class GeminiMarksStore(private val fs: FileSystem, private val path: String) {
    private val writing = MutableStateFlow(false)
    private val dirty = MutableStateFlow(false)

    /** The saved marks, or null when there are none to trust. */
    fun load(): GeminiKeys.Marks? = try {
        if (!fs.exists(path)) null
        else JSON.decodeFromString<MarksFile>(fs.read(path).decodeToString()).takeIf { it.version == VERSION }?.marks()
    } catch (e: Exception) {
        null
    }

    /**
     * Writes what [marks] says when it is called. Calls at the same time never write together: a call that finds a write
     * going on leaves it to that writer, which writes once more with the latest marks.
     */
    fun save(marks: () -> GeminiKeys.Marks) {
        dirty.value = true
        while (dirty.value && writing.compareAndSet(expect = false, update = true)) {
            try {
                dirty.value = false
                write(MarksFile.of(marks()))
            } finally {
                writing.value = false
            }
        }
    }

    private fun write(file: MarksFile) {
        try {
            path.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.let(fs::createDirectories)
            val tmp = "$path.tmp"
            fs.writeDurably(tmp, JSON.encodeToString(MarksFile.serializer(), file).encodeToByteArray())
            fs.atomicMove(tmp, path)
        } catch (e: Exception) {
            // Advisory: the marks stay in memory for this session.
        }
    }

    @Serializable
    private data class MarksFile(
        val version: Int = 0,
        val prints: Map<Int, String> = emptyMap(),
        val daily: Map<String, String> = emptyMap(),
        val noFree: Map<String, String> = emptyMap(),
        val refused: Set<Int> = emptySet(),
        val spent: Map<Int, String> = emptyMap(),
    ) {
        fun marks() = GeminiKeys.Marks(prints = prints.filterValues(::isPrint), daily = daily, noFree = noFree, refused = refused, spent = spent)

        companion object {
            fun of(m: GeminiKeys.Marks) = MarksFile(VERSION, m.prints, m.daily, m.noFree, m.refused, m.spent)
        }
    }

    private companion object {
        const val VERSION = 1
        val JSON = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

        fun isPrint(s: String) = s.length == 16 && s.all { it in '0'..'9' || it in 'a'..'f' }
    }
}
