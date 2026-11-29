package io.github.alalkipgen.autoflow.ai.storyboard

import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.core.lyrics.LyricsLanguage
import io.github.alalkipgen.autoflow.core.model.SceneLang
import io.github.alalkipgen.autoflow.core.model.Section
import io.github.alalkipgen.autoflow.core.model.Shot
import io.github.alalkipgen.autoflow.core.model.StoryboardMode
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Prompts and structured-output schemas for the two storyboard stages (specs/prompt-compiler.md §1, spike S1). */
object StoryboardPrompts {
    /** S1 notes: ask for colloquial Burmese, and keep character tokens out of prose. Burmese scenes (the default). */
    const val SYSTEM = "You are a music-video director writing storyboards for AI video tools (Google Flow / Veo). " +
        "Fields ending in My are read by a Burmese user: write natural, colloquial Myanmar Unicode Burmese, the " +
        "everyday spoken register, not literary style. Fields ending in En are sent to image and video models: " +
        "concise, concrete, visual English. Never put Burmese in En fields. Lyrics are never copied or translated: " +
        "answer with lyric line numbers. Return only JSON that matches the schema."

    /** English scenes (P10-1, D-113): `My` fields are the user's text in English. */
    const val SYSTEM_ENGLISH = "You are a music-video director writing storyboards for AI video tools (Google Flow / Veo). " +
        "Fields ending in My are read by the user: write natural, simple, everyday English. Fields ending in En are sent " +
        "to image and video models: concise, concrete, visual English. Lyrics are never copied or translated: answer " +
        "with lyric line numbers. Return only JSON that matches the schema."

    /** Both (P10-2, D-114): `sceneMy` in [main], `sceneAltMy` the same scene in the other language. */
    fun systemBoth(main: SceneLang): String = "You are a music-video director writing storyboards for AI video tools (Google Flow / Veo). " +
        "Fields ending in My are read by the user. sceneMy is written in ${name(main)} and sceneAltMy is the same scene " +
        "in ${name(other(main))}; every other My field is in ${name(main)}. Burmese means natural, colloquial Myanmar Unicode " +
        "Burmese, the everyday spoken register; English means simple, everyday English. Fields ending in En are sent to " +
        "image and video models: concise, concrete, visual English. Lyrics are never copied or translated: answer with " +
        "lyric line numbers. Return only JSON that matches the schema."

    /** The system prompt for the brief's scene language. */
    fun system(brief: StoryboardBrief): String = when {
        brief.sceneLang == SceneLang.BOTH -> systemBoth(brief.mainScene)
        brief.mainScene == SceneLang.ENGLISH -> SYSTEM_ENGLISH
        else -> SYSTEM
    }

    private fun name(lang: SceneLang) = if (lang == SceneLang.ENGLISH) "English" else "Burmese"
    private fun other(lang: SceneLang) = if (lang == SceneLang.ENGLISH) SceneLang.BURMESE else SceneLang.ENGLISH

    private fun language(lang: SceneLang) = if (lang == SceneLang.ENGLISH) "English" else "colloquial Burmese"

    val analysisSchema: JsonSchema = JsonSchema(
        obj(
            "themeMy" to str(), "arcMy" to str(),
            "sections" to arr(
                obj(
                    "type" to buildJsonObject {
                        put("type", "string")
                        putJsonArray("enum") { Section.entries.forEach { add(it.name) } }
                    },
                    "startMs" to int(), "endMs" to int(), "lines" to arr(int()),
                ),
            ),
            "motifsEn" to arr(str()), "paletteEn" to str(), "charactersMy" to arr(str()), "outlineMy" to arr(str()),
        ),
    )

    /** An object with exactly [count] shots: models follow object roots more reliably than bare arrays. */
    fun storyboardSchema(count: Int, both: Boolean = false): JsonSchema = JsonSchema(
        obj(
            "shots" to arr(
                obj(
                    "shot" to int(), "sceneMy" to str(), *(if (both) arrayOf("sceneAltMy" to str()) else emptyArray()), "lines" to arr(int()),
                    "subjectEn" to str(), "actionEn" to str(), "settingEn" to str(), "cameraEn" to str(),
                    "moodEn" to str(), "lightingEn" to str(), "characters" to arr(str()), "motifEn" to str(),
                    "transitionEn" to str(),
                ),
                min = count, max = count,
            ),
        ),
    )

    /**
     * The lyrics go as numbered lines ([LyricsLanguage.numbered]) and come back as line numbers (`lines`): the app puts
     * the original lines into `lyricsMy`, in any language (P10-1, D-113).
     */
    fun analysisPrompt(brief: StoryboardBrief): String = with(brief.settings) {
        // Lyrics are appended after trimIndent: their lines have no indent and would stop it from trimming.
        """
        Analyse these song lyrics for a ${ratio.label} AI music video.
        Song length: ${timecode(durationMs)} ($durationMs ms). Shots are about ${clipMs / 1000} s each.
        STYLE
        Split the lyrics into sections (${Section.entries.joinToString { it.name }}) whose startMs/endMs run in order
        from 0 to $durationMs; estimate the timings from the number of lines if needed. lines: the numbers of the lyric
        lines in each section.
        themeMy, arcMy: LANGUAGE. motifsEn: 3 to 6 recurring visual motifs. paletteEn: one line. charactersMy: short
        LANGUAGE descriptions of the people in the story (empty for a pure performance or abstract video).
        outlineMy: the story outline, one short LANGUAGE line per section in the same order: what that part is for, where
        it happens and its motif. The story moves on in every section; a returning chorus keeps its motif but changes
        the action, the situation or the meaning.
        Lyrics (numbered lines):
        """.trimIndent().replace("STYLE", styleLines(brief)).replace("LANGUAGE", language(brief.mainScene)) + "\n" +
            LyricsLanguage.numbered(brief.lyricsMy)
    }

    /**
     * [notes]: the user's own `sceneMy` per shot number, to keep when regenerating. [others] (P10-7, D-118): the rest
     * of the storyboard (shot number → its scene) when only some shots are rewritten; the asked shots' neighbours are marked.
     */
    fun storyboardPrompt(brief: StoryboardBrief, analysisJson: String, shots: List<Shot>, notes: Map<Int, String>,
        sung: Map<Int, List<Int>>? = null, others: Map<Int, String> = emptyMap(), outline: Boolean = false): String {
        // P10-6 (D-117): with synced lyrics the app knows each shot's lines and says so.
        val list = shots.joinToString("\n") { s ->
            "shot ${s.number}: ${timecode(s.startMs)}-${timecode(s.startMs + s.durationMs)}" + (s.section?.let { " $it" } ?: "") +
                (sung?.let { m -> m[s.number].orEmpty().let { if (it.isEmpty()) " instrumental" else " lines ${it.joinToString(", ")}" } } ?: "")
        }
        val characters = if (brief.characters.isEmpty()) {
            "There are no named characters: describe people directly in the En fields and leave characters empty."
        } else {
            "Characters (token = who): " + brief.characters.joinToString("; ") { "${it.token} = ${it.nameMy} (${it.descriptionEn})" } +
                ". In En fields write a character only as {{TOKEN}}, e.g. {{${brief.characters.first().token}}}, and list " +
                "the tokens used in characters."
        }
        val g = brief.globalStyle
        val style = listOf(g.visual, g.palette, g.lighting, g.camera).filter { it.isNotBlank() }.joinToString("; ").ifEmpty { "not set" }
        val noteLines = notes.entries.sortedBy { it.key }.joinToString("\n") { "shot ${it.key}: ${it.value}" }
        return buildString {
            appendLine("Write one ShotSpec per shot for a ${brief.settings.ratio.label} music video: ${shots.size} shot(s), in this order:")
            appendLine(list)
            appendLine(styleLines(brief))
            appendLine("Rules:")
            appendLine("- shot is the number above. lines: the numbers of the lyric lines sung during that shot ([] if instrumental).")
            if (sung != null) appendLine("- The lines of each shot above come from synced timings: use exactly those lines.")
            appendLine("- sceneMy: one or two ${language(brief.mainScene)} sentences describing what we see.")
            if (brief.sceneLang == SceneLang.BOTH) appendLine("- sceneAltMy: the same scene in one or two ${language(other(brief.mainScene))} sentences.")
            appendLine("- subjectEn, actionEn, settingEn, cameraEn, moodEn, lightingEn: short English phrases for a video model.")
            appendLine("- motifEn: one motif from the analysis or \"\". transitionEn: cut, dissolve, match cut, whip pan…")
            appendLine("- $characters")
            // P10-7 (D-118): story rules.
            appendLine("- Every shot moves the story on: never the same action in the same place twice.")
            appendLine("- A returning chorus keeps its motif but changes the action, the situation or the meaning.")
            appendLine("- The characters and the global style stay the same in every shot.")
            if (outline) appendLine("- Follow the story outline (outlineMy in the analysis): the shots of each section tell its line.")
            appendLine("Global style (the app adds it to every prompt; do not repeat it): $style.")
            if (others.isNotEmpty()) {
                val asked = shots.map { it.number }.toSet()
                appendLine("The rest of the storyboard (fit between the neighbours and do not repeat another shot):")
                others.entries.sortedBy { it.key }.forEach { (n, scene) ->
                    val near = (n - 1 in asked || n + 1 in asked) && n !in asked
                    appendLine("shot $n" + (if (near) " (neighbour)" else "") + ": " + scene.replace('\n', ' ').trim())
                }
            }
            if (noteLines.isNotEmpty()) {
                appendLine("The director already wrote these scenes. Keep their sceneMy and meaning, and write En fields that match:")
                appendLine(noteLines)
            }
            appendLine("Lyrics (numbered lines):")
            appendLine(LyricsLanguage.numbered(brief.lyricsMy))
            appendLine("Analysis:")
            append(analysisJson)
        }
    }

    /** "✨ Re-sync" / "✨ Add … scenes" (P10-2, D-114): one scene per shot, written in [to]; on the user's press only. */
    fun scenesSchema(count: Int): JsonSchema = JsonSchema(obj("scenes" to arr(obj("shot" to int(), "sceneMy" to str()), min = count, max = count)))

    fun scenesPrompt(scenes: List<Pair<Int, String>>, to: SceneLang): String = buildString {
        appendLine("Write each storyboard scene below in ${language(to)} for the user to read: one or two sentences with the same")
        appendLine("meaning, the same order and the same shot numbers. Keep {{TOKENS}} exactly as they are.")
        scenes.forEach { (n, text) -> appendLine("shot $n: ${text.replace('\n', ' ').trim()}") }
    }.trimEnd()

    private fun styleLines(brief: StoryboardBrief): String = with(brief.settings) {
        "Song style: ${songStyle.ifBlank { "not given" }}. Video style: ${videoStyle.ifBlank { "not given" }}. " +
            "Mood/colour: ${mood.ifBlank { "not given" }}. Storyboard mode: $storyboardMode (${describe(storyboardMode)})." +
            // P10-7 (D-118): the user's optional idea and what to avoid.
            mvIdea.takeIf { it.isNotBlank() }?.let { " MV idea from the director: ${it.trim()}." }.orEmpty() +
            avoid.takeIf { it.isNotBlank() }?.let { " Avoid: ${it.trim()}." }.orEmpty()
    }

    private fun describe(mode: StoryboardMode) = when (mode) {
        StoryboardMode.NARRATIVE -> "a story with characters"
        StoryboardMode.PERFORMANCE -> "the singer performing the song"
        StoryboardMode.ABSTRACT -> "visual metaphors, no plot"
        StoryboardMode.MIXED -> "a story intercut with performance"
    }

    /** `m:ss.t`, e.g. `1:04.5`. */
    fun timecode(ms: Long): String {
        val tenths = ms / 100
        return "${tenths / 600}:${((tenths / 10) % 60).toString().padStart(2, '0')}.${tenths % 10}"
    }

    private fun str() = buildJsonObject { put("type", "string") }
    private fun int() = buildJsonObject { put("type", "integer") }
    private fun arr(items: JsonObject, min: Int? = null, max: Int? = null) = buildJsonObject {
        put("type", "array")
        put("items", items)
        min?.let { put("minItems", it) }
        max?.let { put("maxItems", it) }
    }
    private fun obj(vararg props: Pair<String, JsonObject>) = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { props.forEach { (k, v) -> put(k, v) } }
        putJsonArray("required") { props.forEach { add(it.first) } }
    }
}
