package io.github.alalkipgen.autoflow.ai.storyboard

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.Usage
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.ai.usage.CostRates
import io.github.alalkipgen.autoflow.core.model.Character
import io.github.alalkipgen.autoflow.core.model.GlobalStyle
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.core.model.Shot
import io.github.alalkipgen.autoflow.core.model.ShotSpec
import io.github.alalkipgen.autoflow.core.model.SongAnalysis
import io.github.alalkipgen.autoflow.core.lyrics.LyricsLanguage
import io.github.alalkipgen.autoflow.core.model.SceneLang
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray

/** What both stages need from the project. Lyrics live in `source/lyrics.txt`, not in project.json. */
data class StoryboardBrief(
    val lyricsMy: String,
    val settings: ProjectSettings,
    val globalStyle: GlobalStyle = GlobalStyle(),
    val characters: List<Character> = emptyList(),
    /** The language of the `My` fields or Both; the lyrics stay as written whatever it is. */
    val sceneLang: SceneLang = SceneLang.BURMESE,
) {
    /** The language of `sceneMy` and the analysis' `My` fields: one language = itself, Both = the lyrics' language. */
    val mainScene: SceneLang get() = LyricsLanguage.mainScene(sceneLang, lyricsMy)
}

/**
 * Stage A (analysis) and Stage B (one [ShotSpec] per shot) on any [TextProvider].
 * Output that does not decode, or has the wrong number of shots, is retried once with the error appended; a second
 * failure is `Failed("invalid_output")`, so a partial storyboard is never returned. Other results pass through.
 */
class StoryboardGenerator(private val text: TextProvider) {
    suspend fun analyze(brief: StoryboardBrief): AiResult<SongAnalysis> =
        call(StoryboardPrompts.analysisPrompt(brief), StoryboardPrompts.analysisSchema, brief) { json ->
            val sections = (json as JsonObject)["sections"]?.jsonArray?.map { withLyrics(it, brief.lyricsMy) }
            val a = lenient.decodeFromJsonElement(SongAnalysis.serializer(), if (sections == null) json else JsonObject(json + ("sections" to JsonArray(sections))))
            val end = brief.settings.durationMs
            // Timings are estimates: keep sections inside the song, in order.
            a.copy(
                sections = a.sections.filter { it.startMs in 0 until end && it.endMs > it.startMs }
                    .map { it.copy(endMs = minOf(it.endMs, end)) }
                    .sortedBy { it.startMs },
            )
        }

    /** Specs for [shots], in the same order, with `shot` set to each shot's number. [notes]: sceneMy to keep. */
    suspend fun storyboard(
        brief: StoryboardBrief,
        analysis: SongAnalysis,
        shots: List<Shot>,
        notes: Map<Int, String> = emptyMap(),
        /** Each shot's lyric line numbers (1-based, as numbered in the prompt) from synced timings, or null. */
        sung: Map<Int, List<Int>>? = null,
        /** The rest of the storyboard (shot number → scene) when rewriting only some shots. */
        others: Map<Int, String> = emptyMap(),
    ): AiResult<List<ShotSpec>> {
        val analysisJson = lenient.encodeToString(SongAnalysis.serializer(), analysis)
        val prompt = StoryboardPrompts.storyboardPrompt(brief, analysisJson, shots, notes, sung, others - shots.map { it.number }.toSet(),
            outline = analysis.outlineMy.any { it.isNotBlank() })
        return call(prompt, StoryboardPrompts.storyboardSchema(shots.size, brief.sceneLang == SceneLang.BOTH), brief) { json ->
            val items = (json as JsonObject)["shots"]?.jsonArray ?: error("missing \"shots\"")
            require(items.size == shots.size) { "expected ${shots.size} shots, got ${items.size}" }
            val specs = items.map { lenient.decodeFromJsonElement(ShotSpec.serializer(), withLyrics(it, brief.lyricsMy)) }
            val byNumber = specs.associateBy { it.shot }
            // Use the model's numbering when it is exactly the asked set; otherwise trust the order we asked for.
            val numbered = byNumber.size == shots.size && byNumber.keys == shots.map { it.number }.toSet()
            // sceneLang = the language of sceneMy (null = Burmese, as before); sceneAltMy only with Both.
            val stamp = brief.mainScene.takeIf { it == SceneLang.ENGLISH }
            shots.mapIndexed { i, shot ->
                (if (numbered) byNumber.getValue(shot.number) else specs[i]).let { s ->
                    s.copy(shot = shot.number, sceneLang = stamp, sceneAltMy = if (brief.sceneLang == SceneLang.BOTH) s.sceneAltMy else "",
                        sceneOutOfDate = null)
                }
            }
        }
    }

    /**
     * The model's `lines` (lyric line numbers) → `lyricsMy` = those original lines. A `lyricsMy` the
     * model wrote itself is never used: without `lines` the lyric stays empty.
     */
    private fun withLyrics(item: JsonElement, lyrics: String): JsonElement {
        val obj = item as? JsonObject ?: return item
        val numbers = (obj["lines"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.intOrNull }
        return JsonObject(obj - "lines" - "lyricsMy" + ("lyricsMy" to JsonPrimitive(LyricsLanguage.text(lyrics, numbers))))
    }

    /**
     * "✨ Re-sync" / "✨ Add … scenes": [scenes] (shot number → scene) written in [to], in the same
     * order. Only on the user's press, and only scene texts — the English model fields are untouched.
     */
    suspend fun scenes(brief: StoryboardBrief, scenes: List<Pair<Int, String>>, to: SceneLang): AiResult<Map<Int, String>> =
        call(StoryboardPrompts.scenesPrompt(scenes, to), StoryboardPrompts.scenesSchema(scenes.size), brief) { json ->
            val items = (json as JsonObject)["scenes"]?.jsonArray ?: error("missing \"scenes\"")
            require(items.size == scenes.size) { "expected ${scenes.size} scenes, got ${items.size}" }
            val texts = items.map { (it as JsonObject)["sceneMy"]?.let { v -> (v as JsonPrimitive).content }.orEmpty().trim() }
            require(texts.none { it.isEmpty() }) { "an empty scene" }
            scenes.mapIndexed { i, (n, _) -> n to texts[i] }.toMap()
        }

    private suspend fun <T> call(prompt: String, schema: JsonSchema, brief: StoryboardBrief, decode: (JsonElement) -> T): AiResult<T> {
        var p = prompt
        var usage: Usage? = null
        repeat(2) { attempt ->
            when (val r = text.json(p, schema, StoryboardPrompts.system(brief))) {
                is AiResult.Ok -> {
                    usage = r.usage
                    val problem = try {
                        return AiResult.Ok(decode(r.value), usage)
                    } catch (e: Exception) { // SerializationException, IllegalArgumentException, ClassCastException
                        e.message ?: e::class.simpleName ?: "invalid output"
                    }
                    if (attempt == 1) return AiResult.Failed(INVALID_OUTPUT, "The model returned an unusable storyboard twice: $problem")
                    p = "$prompt\n\nYour previous output was invalid: $problem. Return only valid JSON that matches the schema."
                }
                is AiResult.RateLimited -> return r
                is AiResult.Failed -> return r
                is AiResult.Deferred -> return r
            }
        }
        return AiResult.Failed(INVALID_OUTPUT, "unreachable")
    }

    companion object {
        const val INVALID_OUTPUT = "invalid_output"

        /**
         * ≈ what a storyboard costs before it runs. With [analysis] null the analysis request comes first (its prompt,
         * about the lyrics' length back, which the storyboard request then also sends); then the storyboard request
         * for [shots] (its prompt with [others], about `shotSpecChars` back per shot). Repairs are not included.
         */
        fun estimate(brief: StoryboardBrief, analysis: SongAnalysis?, shots: List<Shot>, others: Map<Int, String> = emptyMap(),
            rates: CostRates = CostRates()): CostEstimate {
            if (shots.isEmpty()) return CostEstimate(0, 0, 0, 0, 0)
            val system = StoryboardPrompts.system(brief).length.toLong()
            val lyrics = brief.lyricsMy.length.toLong()
            val first = if (analysis != null) CostEstimate(0, 0, 0, 0, 0)
                else CostEstimate.textRun(StoryboardPrompts.analysisPrompt(brief).length + system, lyrics, 1, rates)
            val json = lenient.encodeToString(SongAnalysis.serializer(), analysis ?: SongAnalysis())
            val prompt = StoryboardPrompts.storyboardPrompt(brief, json, shots, emptyMap(), null, others - shots.map { it.number }.toSet(),
                outline = analysis?.outlineMy?.any { it.isNotBlank() } == true).length + system + (if (analysis == null) lyrics else 0)
            return first + CostEstimate.textRun(prompt, shots.size.toLong() * rates.shotSpecChars, 1, rates)
        }
        private val lenient = Json { ignoreUnknownKeys = true; coerceInputValues = true; encodeDefaults = false }
    }
}
