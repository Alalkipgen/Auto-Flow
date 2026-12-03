package io.github.alalkipgen.autoflow.core.library

import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubSpeaker
import io.github.alalkipgen.autoflow.core.model.DubTake
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import io.github.alalkipgen.autoflow.core.model.VoiceTool
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.RecapRules
import io.github.alalkipgen.autoflow.core.recap.VoiceLock
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.voice.VoiceTakes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** F5 U-2 (D-222): character voice cards — save, use, replace, link, old files and take keys. */
class VoiceCardsTest {
    private val nilar = VoiceLock("edge", "edge-tts", "my-MM-NilarNeural", "my")
    private val kore = VoiceLock("gemini", "tts-a", "Kore", "my")

    @Test fun aSpeakerIsSavedAsACardAndAnotherSpeakerUsesIt() {
        val sp = DubSpeaker("S1", "Grandma", voice = nilar, tone = VoiceTakes.ELDER, speed = 0.9)
        val card = VoiceCards.fromSpeaker(Library(), " Grandma ", sp, DubbingTool(lock = kore, tone = "news"))!!
        assertEquals(SavedVoice("v1", "Grandma", nilar, VoiceTakes.ELDER, 0.9), card)
        val other = VoiceCards.apply(card, DubSpeaker("S2", "Old man", gender = io.github.alalkipgen.autoflow.core.model.CastGender.MALE))
        assertEquals(nilar, other.voice)
        assertEquals(VoiceTakes.ELDER, other.tone)
        assertEquals(0.9, other.speed)
        assertEquals("v1", other.card)
        assertEquals(io.github.alalkipgen.autoflow.core.model.CastGender.MALE, other.gender, "the gender stays the user's (D-162)")
    }

    @Test fun aSpeakerWithoutItsOwnVoiceTakesTheProjectsVoiceAndStyle() {
        val card = VoiceCards.fromSpeaker(Library(), "Narrator", DubSpeaker("S1"), DubbingTool(lock = kore, tone = "news"))!!
        assertEquals(SavedVoice("v1", "Narrator", kore, "news", 1.0), card)
        assertNull(VoiceCards.fromSpeaker(Library(), "Nobody", DubSpeaker("S1"), DubbingTool()), "no voice yet: no card")
        assertNull(VoiceCards.fromSpeaker(Library(), "  ", DubSpeaker("S1", voice = kore), null), "no name: no card")
    }

    @Test fun elderIsKeptOnlyWithAnEdgeVoiceAndOddSpeedsBecomeNormal() {
        val card = VoiceCards.fromVoice(Library(), "A", VoiceTool(lock = kore, tone = VoiceTakes.ELDER, speed = 1.37))!!
        assertNull(card.tone, "Gemini has no Elder")
        assertEquals(1.0, card.speed)
        val used = VoiceCards.apply(SavedVoice("v9", "B", kore, VoiceTakes.ELDER, 1.1), VoiceTool(text = "x"))
        assertEquals(kore, used.lock)
        assertNull(used.tone)
        assertEquals(1.1, used.speed)
        assertEquals("x", used.text)
    }

    @Test fun theSameNameReplacesThatCardANewNameAddsOne() {
        var lib = Library()
        val a = VoiceCards.fromVoice(lib, "Hero", VoiceTool(lock = kore))!!
        lib = VoiceCards.put(lib, a)
        val b = VoiceCards.fromVoice(lib, "Villain", VoiceTool(lock = nilar, tone = "calm"))!!
        lib = VoiceCards.put(lib, b)
        assertEquals(listOf("v1", "v2"), lib.voices.map { it.id })
        val hero2 = VoiceCards.fromVoice(lib, "hero", VoiceTool(lock = nilar, speed = 1.1))!!
        assertEquals("v1", hero2.id, "same name (any case) = the same card")
        lib = VoiceCards.put(lib, hero2)
        assertEquals(listOf("hero", "Villain"), lib.voices.map { it.name })
        assertEquals(1.1, lib.voices[0].speed)
        lib = VoiceCards.remove(lib, "v1")
        assertEquals(listOf("v2"), lib.voices.map { it.id })
        assertEquals("v3", VoiceCards.fromVoice(lib, "New", VoiceTool(lock = kore))!!.id, "a new id after the highest")
    }

    @Test fun aSpeakerStaysLinkedOnlyWhileItSoundsLikeItsCard() {
        val card = SavedVoice("v1", "Grandma", nilar, "calm", 0.9)
        val lib = Library(voices = listOf(card))
        val sp = VoiceCards.apply(card, DubSpeaker("S1"))
        assertEquals(card, VoiceCards.linked(lib, sp))
        assertNull(VoiceCards.linked(lib, sp.copy(speed = null)), "speed changed")
        assertNull(VoiceCards.linked(lib, sp.copy(tone = "news")), "style changed")
        assertNull(VoiceCards.linked(lib, sp.copy(voice = kore)), "voice changed")
        assertNull(VoiceCards.linked(Library(), sp), "card deleted")
    }

    @Test fun aLibraryWrittenBeforeCardsLoadsAndDefaultsAreNotWritten() {
        val fs = InMemoryFileSystem()
        fs.createDirectories("/library")
        fs.writeDurably("/library/library.json", """{"schemaVersion":1,"voices":[{"id":"v_01","name":"Charon","lock":{"provider":"gemini","model":"m","voice":"Charon","lang":"my"}}]}""".encodeToByteArray())
        val lib = LibraryStore(fs, "/library").load()
        assertEquals(SavedVoice("v_01", "Charon", VoiceLock("gemini", "m", "Charon", "my")), lib.voices.single())
        val json = CoreJson.encodeToString(SavedVoice.serializer(), lib.voices.single())
        assertFalse("tone" in json || "speed" in json, json)
        val full = SavedVoice("v2", "G", nilar, "calm", 0.9)
        assertEquals(full, CoreJson.decodeFromString(SavedVoice.serializer(), CoreJson.encodeToString(SavedVoice.serializer(), full)))
        val sp = CoreJson.encodeToString(DubSpeaker.serializer(), DubSpeaker("S1"))
        assertFalse("tone" in sp || "speed" in sp || "card" in sp, sp)
    }

    @Test fun takeKeysKeepTheirOldValueAtNormalSpeedAndFollowEachSpeakersStyleAndSpeed() {
        val old = RecapRules.textHash(listOf("hi", kore.provider, kore.model, kore.voice, kore.lang, "news").joinToString("\u0000"))
        assertEquals(old, VoiceTakes.key("hi", kore, "news"), "the key of before U-2")
        assertEquals(old, VoiceTakes.key("hi", kore, "news", 1.0), "normal speed = the same key")
        assertNotEquals(old, VoiceTakes.key("hi", kore, "news", 0.9))
        val cue = SubtitleCue("c1", 0, 1_000, "Hi", textMy = "ဟိုင်း", speaker = "S1")
        val plain = DubbingTool(lock = kore, tone = "news", speakers = listOf(DubSpeaker("S1")))
        val key = DubRules.takeKey(cue, Lexicon.EMPTY, kore, "news")
        val withTake = plain.copy(takes = mapOf("c1" to DubTake(ArtifactId("au_000000000001"), key, 900)))
        assertTrue(DubRules.currentTake(withTake, cue, Lexicon.EMPTY) != null, "a speaker with no style or speed keeps its takes")
        val slower = withTake.copy(speakers = listOf(DubSpeaker("S1", speed = 0.9)))
        assertNull(DubRules.currentTake(slower, cue, Lexicon.EMPTY), "a new speed needs a new take")
        assertEquals(0.9, DubRules.speedFor(slower, cue))
        val calm = withTake.copy(speakers = listOf(DubSpeaker("S1", tone = "calm")))
        assertEquals("calm", DubRules.toneFor(calm, cue))
        assertEquals("news", DubRules.toneFor(withTake, cue), "no style of its own: the project's")
        assertNull(DubRules.currentTake(calm, cue, Lexicon.EMPTY), "a new style needs a new take")
    }
}
