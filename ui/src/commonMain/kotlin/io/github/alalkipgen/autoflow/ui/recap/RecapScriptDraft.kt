package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ai.recap.RecapBrief
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * D-133: the finished parts of a ✨ Write script run (`.cache/script-draft.json`, safe to delete). [key] ties them to
 * exactly the request that wrote them (title, summary, style, register, names, hook, credit, scenes and their
 * dialogue): any change starts over. The Story itself only changes when every scene has a text.
 */
@Serializable
internal data class RecapScriptDraft(val key: String = "", val texts: Map<Int, String> = emptyMap())

internal object RecapScriptDrafts {
    const val FILE = "script-draft.json"
    private val json = Json { ignoreUnknownKeys = true }

    /** P11-8a: the prompt set is in the key, so a draft written by the deleted v1 prompts (C-6, D-201) is never resumed. */
    fun key(brief: RecapBrief, v2: io.github.alalkipgen.autoflow.ai.prompts.PromptsV2 = io.github.alalkipgen.autoflow.ai.prompts.PromptsV2()): String =
        Sha256.hex((brief.toString() + "|$v2").encodeToByteArray())

    private fun path(dir: String) = joinPath(joinPath(dir, ProjectSession.CACHE_DIR), FILE)

    /** The kept texts by scene index for [key]; empty when there is none, it is for another request, or unreadable. */
    fun read(fs: FileSystem, dir: String, key: String): Map<Int, String> = try {
        val path = path(dir)
        if (!fs.exists(path)) emptyMap()
        else json.decodeFromString(RecapScriptDraft.serializer(), fs.read(path).decodeToString()).takeIf { it.key == key }?.texts.orEmpty()
    } catch (e: Exception) {
        emptyMap()
    }

    /** Best effort: a draft that cannot be written only means a later run starts over. */
    fun write(fs: FileSystem, dir: String, key: String, texts: Map<Int, String>) {
        try {
            val path = path(dir)
            fs.createDirectories(joinPath(dir, ProjectSession.CACHE_DIR))
            fs.writeDurably("$path.tmp", json.encodeToString(RecapScriptDraft.serializer(), RecapScriptDraft(key, texts)).encodeToByteArray())
            fs.atomicMove("$path.tmp", path)
        } catch (e: Exception) {
            // ignored on purpose (see above)
        }
    }

    /** After the Story is saved: the next ✨ Write script asks Gemini again instead of reusing old texts. */
    fun clear(fs: FileSystem, dir: String) {
        if (fs.exists(path(dir))) write(fs, dir, "", emptyMap())
    }
}
