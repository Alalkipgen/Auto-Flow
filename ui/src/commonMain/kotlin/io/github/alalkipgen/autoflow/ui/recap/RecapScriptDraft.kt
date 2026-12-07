package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ai.recap.RecapBrief
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The finished parts of a ✨ Write script run (`.cache/script-draft.json`, safe to delete). [key] ties them to
 * exactly the request that wrote them (title, summary, style, register, names, hook, credit, scenes and their
 * dialogue): any change starts over. The Story itself only changes when every scene has a text. [timeouts] counts the
 * runs in a row that ended on a timeout: the next run asks the part that timed out in halves.
 */
@Serializable
internal data class RecapScriptDraft(val key: String = "", val texts: Map<Int, String> = emptyMap(), val timeouts: Int = 0)

internal object RecapScriptDrafts {
    const val FILE = "script-draft.json"
    private val json = Json { ignoreUnknownKeys = true }

    /** The prompt set is in the key, so a draft written by the deleted v1 prompts is never resumed. */
    fun key(brief: RecapBrief, v2: io.github.alalkipgen.autoflow.ai.prompts.PromptsV2 = io.github.alalkipgen.autoflow.ai.prompts.PromptsV2()): String =
        Sha256.hex((brief.toString() + "|$v2").encodeToByteArray())

    private fun path(dir: String) = joinPath(joinPath(dir, ProjectSession.CACHE_DIR), FILE)

    /** The kept texts by scene index for [key]; empty when there is none, it is for another request, or unreadable. */
    fun read(fs: FileSystem, dir: String, key: String): Map<Int, String> = draft(fs, dir, key).texts

    /** The draft for [key] (its texts and timeouts in a row); an empty one when there is none, it is for another request, or unreadable. */
    fun draft(fs: FileSystem, dir: String, key: String): RecapScriptDraft = try {
        val path = path(dir)
        if (!fs.exists(path)) RecapScriptDraft(key)
        else json.decodeFromString(RecapScriptDraft.serializer(), fs.read(path).decodeToString()).takeIf { it.key == key } ?: RecapScriptDraft(key)
    } catch (e: Exception) {
        RecapScriptDraft(key)
    }

    /** Best effort: a draft that cannot be written only means a later run starts over. A finished part ends a row of timeouts. */
    fun write(fs: FileSystem, dir: String, key: String, texts: Map<Int, String>, timeouts: Int = 0) {
        try {
            val path = path(dir)
            fs.createDirectories(joinPath(dir, ProjectSession.CACHE_DIR))
            fs.writeDurably("$path.tmp", json.encodeToString(RecapScriptDraft.serializer(), RecapScriptDraft(key, texts, timeouts)).encodeToByteArray())
            fs.atomicMove("$path.tmp", path)
        } catch (e: Exception) {
            // ignored on purpose (see above)
        }
    }

    /** A run for [key] ended on a timeout: its texts stay, and the next run halves the part that timed out once more. */
    fun timedOut(fs: FileSystem, dir: String, key: String) {
        val now = draft(fs, dir, key)
        write(fs, dir, key, now.texts, now.timeouts + 1)
    }

    /** After the Story is saved: the next ✨ Write script asks Gemini again instead of reusing old texts. */
    fun clear(fs: FileSystem, dir: String) {
        if (fs.exists(path(dir))) write(fs, dir, "", emptyMap())
    }
}
