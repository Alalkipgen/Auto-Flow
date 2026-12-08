package io.github.alalkipgen.autoflow.ai.storyboard

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.JsonSchema
import io.github.alalkipgen.autoflow.ai.TextProvider
import io.github.alalkipgen.autoflow.ai.fake.FakeTextProvider
import io.github.alalkipgen.autoflow.core.model.Character
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.core.model.Section
import io.github.alalkipgen.autoflow.core.model.Shot
import io.github.alalkipgen.autoflow.core.model.SongAnalysis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** Answers with [replies] in order and records the prompts. */
private class ScriptedText(vararg replies: AiResult<String>) : TextProvider {
    private val queue = ArrayDeque(replies.toList())
    val prompts = mutableListOf<String>()

    override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
        prompts += prompt
        return when (val r = queue.removeFirst()) {
            is AiResult.Ok -> AiResult.Ok(Json.parseToJsonElement(r.value))
            is AiResult.RateLimited -> r
            is AiResult.Failed -> r
            is AiResult.Deferred -> r
        }
    }
}

class StoryboardGeneratorTest {
    private val brief = StoryboardBrief(
        lyricsMy = "မိုးတွေရွာနေတယ်\nမင်းကိုသတိရတယ်",
        settings = ProjectSettings(durationMs = 24_000, clipMs = 8_000, songStyle = "ballad"),
    )
    private val shots = listOf(Shot(1, 0, 8_000), Shot(2, 8_000, 8_000, section = Section.CHORUS), Shot(3, 16_000, 8_000))

    private fun spec(n: Int) = """{"shot":$n,"sceneMy":"မိုး","lyricsMy":"","subjectEn":"a woman","actionEn":"walks",
        "settingEn":"street","cameraEn":"wide","moodEn":"sad","lightingEn":"blue","characters":[],"motifEn":"","transitionEn":"cut"}"""

    @Test
    fun theEstimateIsThePromptsItWouldSendAndTheShotsBack() = runTest {
        val rates = io.github.alalkipgen.autoflow.ai.usage.CostRates()
        // A new version: the analysis request, then the storyboard request.
        val full = StoryboardGenerator.estimate(brief, null, shots, rates = rates)
        assertEquals(2, full.requests)
        // From a saved analysis (Write shots from the outline, a new take): the storyboard request only.
        val text = ScriptedText(AiResult.Ok("""{"shots":[${spec(3)}]}"""))
        StoryboardGenerator(text).storyboard(brief, SongAnalysis(), listOf(shots[2]))
        val one = StoryboardGenerator.estimate(brief, SongAnalysis(), listOf(shots[2]), rates = rates)
        assertEquals(1, one.requests)
        // What it sends is the prompt the request really sends, plus its system text; about shotSpecChars come back.
        val sent = text.prompts.single().length + StoryboardPrompts.system(brief).length
        assertEquals(io.github.alalkipgen.autoflow.ai.usage.CostEstimate.textRun(sent.toLong(), rates.shotSpecChars.toLong(), 1, rates), one)
        assertTrue(full.highTokens > one.highTokens)
        assertEquals(0, StoryboardGenerator.estimate(brief, null, emptyList(), rates = rates).requests)
    }

    @Test
    fun fakeProviderGivesAFullStoryboardOffline() = runTest {
        val gen = StoryboardGenerator(FakeTextProvider())
        val analysis = assertIs<AiResult.Ok<SongAnalysis>>(gen.analyze(brief)).value
        assertTrue(analysis.sections.all { it.startMs < 24_000 && it.endMs <= 24_000 })
        val specs = assertIs<AiResult.Ok<List<io.github.alalkipgen.autoflow.core.model.ShotSpec>>>(gen.storyboard(brief, analysis, shots)).value
        assertEquals(listOf(1, 2, 3), specs.map { it.shot })
        assertTrue(specs.all { it.sceneMy.isNotBlank() && it.subjectEn.isNotBlank() })

        // Regenerating one shot keeps its number even though the fake counts from 1.
        val one = assertIs<AiResult.Ok<List<io.github.alalkipgen.autoflow.core.model.ShotSpec>>>(gen.storyboard(brief, analysis, listOf(shots[2]))).value
        assertEquals(3, one.single().shot)
    }

    @Test
    fun wrongShotCountIsRetriedOnceWithTheError() = runTest {
        val text = ScriptedText(AiResult.Ok("""{"shots":[${spec(1)}]}"""), AiResult.Ok("""{"shots":[${spec(3)},${spec(2)},${spec(1)}]}"""))
        val specs = assertIs<AiResult.Ok<List<io.github.alalkipgen.autoflow.core.model.ShotSpec>>>(
            StoryboardGenerator(text).storyboard(brief, SongAnalysis(), shots),
        ).value
        assertEquals(listOf(1, 2, 3), specs.map { it.shot }, "model numbering used when it is the asked set")
        assertEquals(2, text.prompts.size)
        assertTrue("expected 3 shots, got 1" in text.prompts[1])
    }

    @Test
    fun secondInvalidAnswerFailsAndOtherResultsPassThrough() = runTest {
        val bad = ScriptedText(AiResult.Ok("""{"shots":"no"}"""), AiResult.Ok("""{"nothing":1}"""))
        val failed = assertIs<AiResult.Failed>(StoryboardGenerator(bad).storyboard(brief, SongAnalysis(), shots))
        assertEquals(StoryboardGenerator.INVALID_OUTPUT, failed.code)

        val limited = ScriptedText(AiResult.RateLimited(30_000))
        assertIs<AiResult.RateLimited>(StoryboardGenerator(limited).analyze(brief))
        assertEquals(1, limited.prompts.size)
    }

    @Test
    fun promptsCarryTheBriefTimingsCharactersAndNotes() = runTest {
        val withHero = brief.copy(characters = listOf(Character("HERO", nameMy = "ကို", descriptionEn = "young man, 25")))
        val a = StoryboardPrompts.analysisPrompt(withHero)
        assertTrue(a.startsWith("Analyse these song lyrics for a 9:16"), "language-neutral")
        assertTrue(a.endsWith("Lyrics (numbered lines):\n1: မိုးတွေရွာနေတယ်\n2: မင်းကိုသတိရတယ်"))
        assertTrue("colloquial Burmese descriptions of the" in a)
        assertTrue("Song style: ballad." in a)
        assertFalse(a.lines().any { it.startsWith(" ") }, "template is not indented")

        val b = StoryboardPrompts.storyboardPrompt(withHero, "{}", shots, notes = mapOf(2 to "ကော်ဖီဆိုင်ထဲမှာ"))
        assertTrue("shot 2: 0:08.0-0:16.0 CHORUS" in b)
        assertTrue("{{HERO}}" in b && "HERO = ကို (young man, 25)" in b)
        assertTrue("shot 2: ကော်ဖီဆိုင်ထဲမှာ" in b)
        assertTrue("no named characters" in StoryboardPrompts.storyboardPrompt(brief, "{}", shots, emptyMap()))
        assertEquals("1:04.5", StoryboardPrompts.timecode(64_500))
        assertTrue("lines: the numbers of the lyric lines" in b && "1: မိုးတွေရွာနေတယ်" in b)
        assertTrue("one or two colloquial Burmese sentences" in b)
    }

    /** English lyrics → English scenes and the original English lines as each shot's lyrics. */
    @Test
    fun englishLyricsComeBackAsTheOriginalLinesByNumber() = runTest {
        val english = StoryboardBrief("Rain falls on the city\n\n  I still remember you  \nSo I sing", ProjectSettings(durationMs = 24_000),
            sceneLang = io.github.alalkipgen.autoflow.core.model.SceneLang.ENGLISH)
        val analysisJson = """{"themeMy":"loss","arcMy":"a","sections":[{"type":"VERSE","startMs":0,"endMs":16000,"lines":[1,2]},
            {"type":"CHORUS","startMs":16000,"endMs":24000,"lines":[3],"lyricsMy":"မိုးတွေ"}],"motifsEn":[],"paletteEn":"","charactersMy":[]}"""
        fun shot(n: Int, lines: String) = """{"shot":$n,"sceneMy":"She walks","lines":$lines,"lyricsMy":"မိုးတွေရွာနေတယ်","subjectEn":"a woman",
            "actionEn":"walks","settingEn":"street","cameraEn":"wide","moodEn":"sad","lightingEn":"blue","characters":[],"motifEn":"","transitionEn":"cut"}"""
        val text = RecordingText(analysisJson, """{"shots":[${shot(1, "[2,1,1]")},${shot(2, "[9]")},${shot(3, "[3]")}]}""")
        val gen = StoryboardGenerator(text)
        val analysis = assertIs<AiResult.Ok<SongAnalysis>>(gen.analyze(english)).value
        assertEquals(listOf("Rain falls on the city\nI still remember you", "So I sing"), analysis.sections.map { it.lyricsMy },
            "the model's own lyricsMy is never used")
        val specs = assertIs<AiResult.Ok<List<io.github.alalkipgen.autoflow.core.model.ShotSpec>>>(gen.storyboard(english, analysis, shots)).value
        assertEquals(listOf("Rain falls on the city\nI still remember you", "", "So I sing"), specs.map { it.lyricsMy })
        assertTrue(specs.none { s -> s.lyricsMy.any { it in '\u1000'..'\u109F' } }, "English lyrics → English captions only")
        assertEquals(StoryboardPrompts.SYSTEM_ENGLISH, text.systems.first())
        assertTrue("Analyse these song lyrics" in text.prompts.first() && "Burmese" !in text.prompts.first())
        assertTrue("one or two English sentences" in text.prompts[1])
    }

    /** Burmese lyrics come back byte-identical, whatever the model would have written. */
    @Test
    fun burmeseLyricsStayByteIdentical() = runTest {
        val lyrics = "မိုးတွေ ရွာနေတယ်\nမင်းကို သတိရတယ် ။"
        val b = brief.copy(lyricsMy = lyrics)
        val specs = assertIs<AiResult.Ok<List<io.github.alalkipgen.autoflow.core.model.ShotSpec>>>(
            StoryboardGenerator(FakeTextProvider()).storyboard(b, SongAnalysis(), shots)).value
        val lines = lyrics.lines()
        assertTrue(specs.all { s -> s.lyricsMy.isEmpty() || s.lyricsMy.split('\n').all { it in lines } }, specs.map { it.lyricsMy }.toString())
        assertTrue(specs.any { it.lyricsMy == lines[0] })
    }
    /** The outline comes from the same analysis request; the story rules, idea and neighbours reach the prompt. */
    @Test
    fun outlineIdeaAndNeighboursReachThePrompts() = runTest {
        val idea = brief.copy(settings = brief.settings.copy(mvIdea = "a girl waits for a bus", avoid = "crying"))
        val analysisJson = """{"themeMy":"a","arcMy":"b","sections":[{"type":"VERSE","startMs":0,"endMs":24000,"lines":[1,2]}],
            "motifsEn":[],"paletteEn":"","charactersMy":[],"outlineMy":["ဘတ်စ်ကားမှတ်တိုင်မှာ စောင့်တယ်"]}"""
        val text = RecordingText(analysisJson, """{"shots":[${spec(2)}]}""")
        val gen = StoryboardGenerator(text)
        val analysis = assertIs<AiResult.Ok<SongAnalysis>>(gen.analyze(idea)).value
        assertEquals(listOf("ဘတ်စ်ကားမှတ်တိုင်မှာ စောင့်တယ်"), analysis.outlineMy)
        assertTrue("outlineMy" in StoryboardPrompts.analysisSchema.json.toString() && "outlineMy: the story outline" in text.prompts[0])
        assertTrue("MV idea from the director: a girl waits for a bus. Avoid: crying." in text.prompts[0])
        gen.storyboard(idea, analysis, listOf(shots[1]), others = mapOf(1 to "မှတ်တိုင်", 2 to "old", 3 to "ကားလာ", 7 to "ပြန်"))
        val b = text.prompts[1]
        assertTrue("shot 1 (neighbour): မှတ်တိုင်" in b && "shot 3 (neighbour): ကားလာ" in b && "shot 7: ပြန်" in b)
        assertFalse("shot 2: old" in b, "the asked shot is not listed as another")
        assertTrue("Every shot moves the story on" in b && "returning chorus keeps its motif" in b && "Follow the story outline" in b)
        assertTrue("Avoid: crying." in b)
        assertFalse("Follow the story outline" in StoryboardPrompts.storyboardPrompt(brief, "{}", shots, emptyMap()))
        assertFalse("MV idea" in StoryboardPrompts.analysisPrompt(brief), "blank idea → no line")
    }

    /** The user's own words that match a placeholder name reach the prompt as written. */
    @Test
    fun placeholderWordsInTheUsersTextStayAsWritten() {
        val idea = brief.copy(settings = brief.settings.copy(mvIdea = "a LANGUAGE school in the STYLE of old films"))
        val prompt = StoryboardPrompts.analysisPrompt(idea)
        assertTrue("MV idea from the director: a LANGUAGE school in the STYLE of old films." in prompt, prompt)
        assertFalse("LANGUAGE descriptions" in prompt, "the template's own placeholders are filled")
    }
}

/** Both in one request, and the scene-only request behind "✨ Re-sync" / "✨ Add … scenes". */
class StoryboardBothTest {
    private val both = StoryboardBrief("Rain falls on the city\nI still remember you", ProjectSettings(durationMs = 16_000),
        sceneLang = io.github.alalkipgen.autoflow.core.model.SceneLang.BOTH)
    private val shots = listOf(Shot(1, 0, 8_000), Shot(2, 8_000, 8_000))

    @Test
    fun bothScenesComeInOneRequestWithTheLyricsLanguageFirst() = runTest {
        fun shot(n: Int) = """{"shot":$n,"sceneMy":"She walks","sceneAltMy":"သူမ လမ်းလျှောက်","lines":[$n],"subjectEn":"a woman",
            "actionEn":"walks","settingEn":"street","cameraEn":"wide","moodEn":"sad","lightingEn":"blue","characters":[],"motifEn":"","transitionEn":"cut"}"""
        val text = RecordingText("""{"shots":[${shot(1)},${shot(2)}]}""")
        val specs = assertIs<AiResult.Ok<List<io.github.alalkipgen.autoflow.core.model.ShotSpec>>>(
            StoryboardGenerator(text).storyboard(both, SongAnalysis(), shots)).value
        assertEquals(1, text.prompts.size, "no extra request")
        assertTrue(specs.all { it.sceneLang == io.github.alalkipgen.autoflow.core.model.SceneLang.ENGLISH && it.sceneAltMy == "သူမ လမ်းလျှောက်" })
        assertEquals(listOf("Rain falls on the city", "I still remember you"), specs.map { it.lyricsMy })
        assertTrue("- sceneAltMy: the same scene in one or two colloquial Burmese sentences." in text.prompts.single())
        assertTrue("sceneMy is written in English and sceneAltMy is the same scene in Burmese" in text.systems.single()!!)
        val schema = StoryboardPrompts.storyboardSchema(2, both = true).json.toString()
        assertTrue("sceneAltMy" in schema && "sceneAltMy" !in StoryboardPrompts.storyboardSchema(2).json.toString())
    }

    @Test
    fun aOneLanguageAnswerNeverKeepsASecondScene() = runTest {
        val specs = assertIs<AiResult.Ok<List<io.github.alalkipgen.autoflow.core.model.ShotSpec>>>(
            StoryboardGenerator(FakeTextProvider()).storyboard(both.copy(sceneLang = io.github.alalkipgen.autoflow.core.model.SceneLang.BURMESE),
                SongAnalysis(), shots)).value
        assertTrue(specs.all { it.sceneAltMy.isEmpty() && it.sceneLang == null })
    }

    @Test
    fun scenesAreWrittenInTheOtherLanguageByShotNumber() = runTest {
        val text = RecordingText("""{"scenes":[{"shot":1,"sceneMy":"သူမ လမ်းလျှောက်"},{"shot":2,"sceneMy":"မိုးရွာ"}]}""")
        val r = StoryboardGenerator(text).scenes(both, listOf(3 to "She walks", 5 to "Rain\nfalls"), io.github.alalkipgen.autoflow.core.model.SceneLang.BURMESE)
        assertEquals(mapOf(3 to "သူမ လမ်းလျှောက်", 5 to "မိုးရွာ"), assertIs<AiResult.Ok<Map<Int, String>>>(r).value)
        assertTrue(text.prompts.single().startsWith("Write each storyboard scene below in colloquial Burmese"))
        assertTrue("shot 5: Rain falls" in text.prompts.single())
        val fake = StoryboardGenerator(FakeTextProvider()).scenes(both, listOf(1 to "x", 2 to "y"), io.github.alalkipgen.autoflow.core.model.SceneLang.BURMESE)
        assertEquals(setOf(1, 2), assertIs<AiResult.Ok<Map<Int, String>>>(fake).value.keys)
    }

}

/** Answers each call with the next reply and records prompts and system prompts. */
private class RecordingText(vararg replies: String) : TextProvider {
    private val queue = ArrayDeque(replies.toList())
    val prompts = mutableListOf<String>()
    val systems = mutableListOf<String?>()

    override suspend fun json(prompt: String, schema: JsonSchema, system: String?): AiResult<JsonElement> {
        prompts += prompt; systems += system
        return AiResult.Ok(Json.parseToJsonElement(queue.removeFirst()))
    }
}
