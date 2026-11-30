package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.dubbing.DubRules
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.ProjectSettings
import io.github.alalkipgen.autoflow.core.subtitles.SubtitleCue
import io.github.alalkipgen.autoflow.core.text.NumberSpeech
import io.github.alalkipgen.autoflow.core.voice.VoiceTakes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** P11-5b (next-level §6.2): numbers as words in the speech text — after the Lexicon, in every tool's hash, never in captions. */
class LexiconNumbersTest {
    private val entries = listOf(LexiconEntry("AF", "Auto Flow", inside = false), LexiconEntry("2025", "twenty twenty-five", inside = false))
    private val off = Lexicon(entries)
    private val on = off.copy(numbers = NumberSpeech())

    @Test fun safeNumbersBecomeWordsAfterTheEntriesAndAnEntryWins() {
        assertEquals("Auto Flow နှစ်ထောင့်နှစ်ဆယ့်ငါးခုနှစ်", on.apply("AF ၂၀၂၅ ခုနှစ်"))
        assertEquals("Auto Flow ၂၀၂၅ ခုနှစ်", off.apply("AF ၂၀၂၅ ခုနှစ်"))
        assertEquals("twenty twenty-five", on.apply("2025"), "the user's own entry is kept as written")
        assertEquals("ဖုန်း 0912345678 · v1.2.3 · 10:30", on.apply("ဖုန်း 0912345678 · v1.2.3 · 10:30"), "SKIP and AMBIGUOUS stay")
        assertEquals("ငါးရာကျပ်", Lexicon(numbers = NumberSpeech()).apply("၅၀၀ ကျပ်"), "with no entries too")
    }

    @Test fun theSpokenTextAndItsHashFollowTheSwitchSoTakesGoStaleWhileCaptionsKeepTheDigits() {
        val block = RecapBlock("b1", emptyList(), textMy = "ကျပ် ၅၀၀ ပေးတယ်။")
        assertEquals("ကျပ် ငါးရာ ပေးတယ်။", SpokenText.of(block, on))
        assertNotEquals(SpokenText.hash(block, off), SpokenText.hash(block, on))
        assertEquals("ကျပ် ၅၀၀ ပေးတယ်။", block.textMy, "captions use the written text")
        val override = block.copy(speakMy = "ကျပ် ငါးရာ တိတိ ပေးတယ်။")
        assertEquals(SpokenText.of(override, off), SpokenText.of(override, on), "a speak-as text with no digits is spoken as typed")
        val cue = SubtitleCue("c1", 0, 2_000, "10 people", textMy = "၁၀ ယောက်")
        assertEquals("ဆယ်ယောက်", DubRules.sayText(cue, on))
        assertNotEquals(DubRules.takeKey(cue, off, null, null), DubRules.takeKey(cue, on, null, null))
        assertNotEquals(VoiceTakes.key(VoiceTakes.spoken("၃ နာရီ", off), null, null), VoiceTakes.key(VoiceTakes.spoken("၃ နာရီ", on), null, null))
    }

    @Test fun matchesChangedIgnoresTheNumbers() {
        val old = Lexicon(listOf(LexiconEntry("Ann", "အန်")), numbers = NumberSpeech())
        assertEquals(setOf(0), old.matchesChanged(listOf("Anna ၂ ယောက်")))
        assertTrue(old.matchesChanged(listOf("Ann ၂ ယောက်")).isEmpty())
    }

    @Test fun theProjectSwitchIsOffByDefaultAndNeverWrittenWhileOff() {
        assertFalse(ProjectSettings().numbersAsWords)
        assertFalse("numbersAsWords" in CoreJson.encodeToString(ProjectSettings.serializer(), ProjectSettings()))
        assertTrue(CoreJson.decodeFromString(ProjectSettings.serializer(), """{"numbersAsWords":true}""").numbersAsWords)
    }
}
