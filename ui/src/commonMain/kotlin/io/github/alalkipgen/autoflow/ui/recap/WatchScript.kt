package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ai.recap.RecapPrompts
import io.github.alalkipgen.autoflow.ai.recap.SceneBrief
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.recap.RecapBlock
import io.github.alalkipgen.autoflow.core.recap.RecapClip
import io.github.alalkipgen.autoflow.core.recap.migratedBlockId
import io.github.alalkipgen.autoflow.core.watch.StoryOutline
import io.github.alalkipgen.autoflow.core.watch.StoryUnit
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * P13-4 (D-176): the story outline of a Watch Mode script (`.cache/watch-outline.json`, safe to delete), kept by
 * [key] = ledger, target, title and owner summary — a resumed or repeated ✨ Write script never asks for it again; any
 * change (a new ledger after an edit, another target or summary) asks once more.
 */
internal object WatchOutlines {
    const val FILE = "watch-outline.json"
    private const val VERSION = "outline-v1"
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Cached(val key: String = "", val outline: StoryOutline = StoryOutline())

    fun key(ledger: String, targetMs: Long, title: String, summary: String): String =
        Sha256.hex(listOf(VERSION, ledger, targetMs.toString(), title, summary).joinToString("\u0000").encodeToByteArray())

    private fun path(dir: String) = joinPath(joinPath(dir, ProjectSession.CACHE_DIR), FILE)

    fun read(fs: FileSystem, dir: String, key: String): StoryOutline? = try {
        val path = path(dir)
        if (!fs.exists(path)) null
        else json.decodeFromString(Cached.serializer(), fs.read(path).decodeToString()).takeIf { it.key == key }?.outline
    } catch (e: Exception) {
        null
    }

    /** Best effort: an outline that cannot be kept is only asked for again next time. */
    fun write(fs: FileSystem, dir: String, key: String, outline: StoryOutline) {
        try {
            val path = path(dir)
            fs.createDirectories(joinPath(dir, ProjectSession.CACHE_DIR))
            fs.writeDurably("$path.tmp", json.encodeToString(Cached.serializer(), Cached(key, outline)).encodeToByteArray())
            fs.atomicMove("$path.tmp", path)
        } catch (e: Exception) {
            // ignored on purpose (see above)
        }
    }
}

/** P13-4 (D-176): Watch Mode's units ↔ the script prompt's scenes and the Story's blocks. */
internal object WatchScript {
    /** One prompt scene per unit: its time, the beats' words, what they show and the outline's notes for its anchors. */
    fun scenes(units: List<StoryUnit>, outline: StoryOutline): List<SceneBrief> {
        val notes = outline.anchors.associate { it.beat to it.note.trim() }
        return units.map { u ->
            SceneBrief(
                u.startMs, u.endMs,
                dialogue = u.beats.map { it.dialogue.trim() }.filter { it.isNotEmpty() }.joinToString(" ").take(RecapPrompts.DIALOGUE_CHARS),
                seen = u.beats.map { it.visualMy.trim() }.filter { it.isNotEmpty() }.joinToString(" ").take(RecapPrompts.DIALOGUE_CHARS),
                note = u.ids.mapNotNull { notes[it]?.takeIf { n -> n.isNotEmpty() } }.joinToString(" "),
            )
        }
    }

    /** One block per unit: the beats' ranges as clips (the matcher, P13-5, refines them) and the beats it tells. */
    fun blocks(units: List<StoryUnit>, texts: List<String>): List<RecapBlock> = units.zip(texts).mapIndexed { i, (u, text) ->
        RecapBlock(migratedBlockId(i, u.startMs, u.endMs), u.ranges.map { RecapClip(it.first, it.second) }, textMy = text, beatIds = u.ids)
    }
}
