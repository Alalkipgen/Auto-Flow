package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.ai.recap.RecapPrompts
import io.github.alalkipgen.autoflow.ai.recap.SceneBrief
import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.joinPath
import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.RecapBlock
import io.github.alalkipgen.autoflow.core.recap.RecapClip
import io.github.alalkipgen.autoflow.core.recap.RecapFit
import io.github.alalkipgen.autoflow.core.recap.RecapRulesV2
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.recap.SpokenText
import io.github.alalkipgen.autoflow.core.recap.migratedBlockId
import io.github.alalkipgen.autoflow.core.watch.StoryOutline
import io.github.alalkipgen.autoflow.core.watch.StoryUnit
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The story outline of a Watch Mode script (`.cache/watch-outline.json`, safe to delete), kept by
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

/** Watch Mode's units ↔ the script prompt's scenes and the Story's blocks. */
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

    /**
     * Every block that names beats gets the one film range [ClipMatcher] chose for the clip it needs (its lead, its voice
     * and the pause after it): the voice of its own current take in [recap] when it has one, else its syllables at [pace].
     * A block the matcher finds no room for (or without beats) keeps its clips, and so does a film moment: the owner chose
     * its film, and no other block is placed over it. [cuts] = the scene detection's cuts.
     */
    fun match(blocks: List<RecapBlock>, beats: List<io.github.alalkipgen.autoflow.core.watch.Beat>, cuts: List<Long>, durationMs: Long,
        pace: Double, recap: RecapV2? = null, lexicon: Lexicon = Lexicon.EMPTY): Matched {
        val inputs = blocks.filter { it.beatIds.isNotEmpty() && !it.film }.map {
            io.github.alalkipgen.autoflow.core.watch.MatchInput(it.id, it.beatIds, AudioCheck.syllables(SpokenText.of(it, lexicon)), it.repeat,
                takeMs = recap?.let { r -> RecapRulesV2.currentTake(r, it, lexicon) }?.spokenMs,
                padMs = RecapFit.needMs(0, recap?.blockLead(it.id) ?: RecapFit.LEAD_MS))
        }
        val film = blocks.filter { it.film }.flatMap { b -> b.clips.map { it.inMs until it.outMs } }
        val matches = io.github.alalkipgen.autoflow.core.watch.ClipMatcher.match(inputs, beats, cuts, durationMs, pace, film).associateBy { it.blockId }
        val out = blocks.map { b ->
            val m = matches[b.id]
            val a = m?.inMs
            val z = m?.outMs
            if (a != null && z != null) b.copy(clips = listOf(RecapClip(a, z))) else b
        }
        return Matched(out, matches.values.count { it.matched },
            matches.values.count { io.github.alalkipgen.autoflow.core.watch.MatchNote.SNAPPED in it.notes }, matches.size)
    }

    /** The blocks after [match], how many got a range, how many of those touch a shot cut, and how many named beats. */
    data class Matched(val blocks: List<RecapBlock>, val matched: Int, val snapped: Int, val asked: Int)

    /** Shot cuts from the recap's scene detection (every scene's edges inside the film). */
    fun cuts(scenes: List<io.github.alalkipgen.autoflow.core.recap.RecapScene>): List<Long> =
        scenes.flatMap { listOf(it.startMs, it.endMs) }.distinct().sorted()

    /**
     * The measured pace: syllables ÷ voice length over the current take of each of [story]'s blocks (chosen, else newest,
     * and never stale: older and unchosen takes and takes of another text are left out), the take's lead cut; without
     * any, [measured] (the locked voice's Voice pace), else the default.
     */
    fun pace(recap: RecapV2?, story: io.github.alalkipgen.autoflow.core.recap.RecapStory?, lexicon: Lexicon = Lexicon.EMPTY,
             measured: Double? = null): Double =
        io.github.alalkipgen.autoflow.core.watch.ClipMatcher.pace(if (recap == null) emptyList() else story?.blocks.orEmpty().mapNotNull { b ->
            RecapRulesV2.currentTake(recap, b, lexicon)?.let { t -> AudioCheck.syllables(SpokenText.of(b, lexicon)) to t.spokenMs }
        }, measured ?: io.github.alalkipgen.autoflow.core.watch.ClipMatcher.DEFAULT_PACE)

    /** One block per unit: the beats' ranges as clips (the matcher, then picks one range) and the beats it tells. */
    fun blocks(units: List<StoryUnit>, texts: List<String>): List<RecapBlock> = units.zip(texts).mapIndexed { i, (u, text) ->
        RecapBlock(migratedBlockId(i, u.startMs, u.endMs), u.ranges.map { RecapClip(it.first, it.second) }, textMy = text, beatIds = u.ids)
    }
}
