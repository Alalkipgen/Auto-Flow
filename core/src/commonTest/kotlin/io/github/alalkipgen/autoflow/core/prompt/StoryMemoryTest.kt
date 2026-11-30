package io.github.alalkipgen.autoflow.core.prompt

import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.model.Character
import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.Project
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** P11-11 (next-level §6.8, D-157): confirmed facts are locked context, suggested ones are hints; old projects load unchanged. */
class StoryMemoryTest {
    private val john = Character("JOHN", "ဂျွန်", castId = "P001", gender = CastGender.MALE, ageGroup = CastAge.ADULT, relationsMy = "မေရီ၏ အစ်ကို")
    private val mary = Character("MARY", "မေရီ")
    private val guess = Character("BOSS", "ဘော့စ်", gender = CastGender.FEMALE, ageGroup = CastAge.ELDER, confirmed = false)

    @Test fun confirmedNamesStayTheLockedListAndSuggestedOnesNeverJoinIt() {
        assertEquals(listOf("ဂျွန် (JOHN)", "မေရီ (MARY)"), StoryMemory.lockedNames(listOf(john, mary, guess, Character("X"))))
    }

    @Test fun confirmedFactsAreLockedAndSuggestedFactsAreHints() {
        val facts = StoryMemory.facts(listOf(john, mary, guess))
        assertEquals(listOf("P001 ဂျွန် (JOHN): male, adult; relations: မေရီ၏ အစ်ကို"), facts.confirmed, "a names-only entry is already in the names list")
        assertEquals(listOf("ဘော့စ် (BOSS): female, elder"), facts.suggested)
        val lines = StoryMemory.promptLines(facts)
        assertEquals(4, lines.size)
        assertTrue("confirmed (locked facts" in lines[0] && lines[1] == "- " + facts.confirmed[0], lines.toString())
        assertTrue("NOT confirmed" in lines[2] && "never state them as fact" in lines[2] && lines[3] == "- " + facts.suggested[0], lines.toString())
        assertEquals(listOf("P001 ဂျွန် (JOHN): male, adult; relations: မေရီ၏ အစ်ကို", "မေရီ (MARY)"),
            StoryMemory.facts(listOf(john, mary), withNames = true).confirmed, "a prompt without a names list gets every confirmed name")
    }

    @Test fun aBibleOfNamesOnlyAddsNoMemorySoOlderPromptsStayTheSame() {
        assertTrue(StoryMemory.facts(listOf(mary, Character("HERO", "ဟီးရိုး", descriptionEn = "a tall man"))).isEmpty)
        assertEquals(emptyList(), StoryMemory.promptLines(StoryFacts()))
        assertEquals(null, StoryMemory.line(Character("", "")))
        assertEquals("NO_NAME: child", StoryMemory.line(Character("NO_NAME", ageGroup = CastAge.CHILD, gender = CastGender.UNKNOWN)))
    }

    @Test fun oldCharactersLoadUnchangedAndNewFieldsAreWrittenOnlyWhenSet() {
        val old = """{"token":"HERO","nameMy":"ဟီးရိုး","descriptionEn":"a tall man","refImages":[]}"""
        val read = CoreJson.decodeFromString(Character.serializer(), old)
        assertTrue(read.confirmed, "everything the owner typed before is confirmed")
        assertEquals(old.filterNot { it.isWhitespace() }, CoreJson.encodeToString(Character.serializer(), read).filterNot { it.isWhitespace() })
        val text = CoreJson.encodeToString(Character.serializer(), guess)
        assertTrue("\"confirmed\":false" in text.filterNot { it == ' ' } && "\"gender\":\"FEMALE\"" in text.filterNot { it == ' ' }, text)
        assertFalse("castId" in text || "relationsMy" in text, text)
        assertEquals(guess, CoreJson.decodeFromString(Character.serializer(), text))
        val project = """{"schemaVersion":2,"id":"p","name":"P","mode":"MOVIE_RECAP","createdAt":"2026-01-01T00:00:00Z",""" +
            """"updatedAt":"2026-01-01T00:00:00Z","characters":[$old]}"""
        assertEquals(listOf(read), CoreJson.decodeFromString(Project.serializer(), project).characters)
    }
}
