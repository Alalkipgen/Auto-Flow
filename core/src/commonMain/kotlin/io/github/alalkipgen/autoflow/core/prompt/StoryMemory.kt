package io.github.alalkipgen.autoflow.core.prompt

import io.github.alalkipgen.autoflow.core.model.CastAge
import io.github.alalkipgen.autoflow.core.model.CastGender
import io.github.alalkipgen.autoflow.core.model.Character
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One prompt line per character: [confirmed] = locked facts, [suggested] = unconfirmed hints (P11-11, D-157). */
@Serializable
@SerialName("StoryFacts")
@OptIn(ExperimentalSerializationApi::class)
data class StoryFacts(
    @EncodeDefault(EncodeDefault.Mode.NEVER) val confirmed: List<String> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val suggested: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = confirmed.isEmpty() && suggested.isEmpty()
}

/**
 * Story memory (P11-11, next-level §6.8, D-157): the project's characters as read-only context for every Recap script
 * part and every Dubbing translation chunk. Confirmed entries are locked facts — the name written exactly so;
 * suggested entries (the AI made them, the owner has not confirmed them) go as hints marked unconfirmed. Nothing here
 * changes a character; pure.
 */
object StoryMemory {
    /** The locked names of before (5B-7): every confirmed character with a Burmese name, `nameMy (TOKEN)`. */
    fun lockedNames(characters: List<Character>): List<String> =
        characters.filter { it.confirmed && it.nameMy.isNotBlank() }.map { "${it.nameMy.trim()} (${it.token})" }

    /**
     * The facts beyond [lockedNames]: a confirmed character only when it has a cast id, gender, age or relations (or
     * any name, [withNames] — for a prompt without the names list); every suggested character with a name. Empty when
     * the bible holds names only, so older prompts stay word for word.
     */
    fun facts(characters: List<Character>, withNames: Boolean = false): StoryFacts = StoryFacts(
        confirmed = characters.filter { it.confirmed && (withNames || hasFacts(it)) }.mapNotNull(::line),
        suggested = characters.filter { !it.confirmed }.mapNotNull(::line),
    )

    /** The facts as prompt text (English, like the rest of the prompt); empty when there are none. */
    fun promptLines(facts: StoryFacts): List<String> = buildList {
        if (facts.confirmed.isNotEmpty()) {
            add("Story memory — confirmed (locked facts: keep them, write these names exactly so):")
            facts.confirmed.forEach { add("- $it") }
        }
        if (facts.suggested.isNotEmpty()) {
            add("Story memory — suggested, NOT confirmed (hints only: they may be wrong, never state them as fact):")
            facts.suggested.forEach { add("- $it") }
        }
    }

    private fun hasFacts(c: Character) = !c.castId.isNullOrBlank() || (c.gender ?: CastGender.UNKNOWN) != CastGender.UNKNOWN ||
        (c.ageGroup ?: CastAge.UNKNOWN) != CastAge.UNKNOWN || !c.relationsMy.isNullOrBlank()

    /** `P001 ဂျွန် (JOHN): male, adult; relations: …`; null without a name or a token. */
    fun line(c: Character): String? {
        val name = listOf(c.nameMy.trim(), c.token.trim().takeIf { it.isNotEmpty() }?.let { if (c.nameMy.isBlank()) it else "($it)" })
            .filterNot { it.isNullOrEmpty() }.joinToString(" ").ifEmpty { return null }
        val who = listOfNotNull(
            when (c.gender) { CastGender.MALE -> "male"; CastGender.FEMALE -> "female"; else -> null },
            when (c.ageGroup) { CastAge.CHILD -> "child"; CastAge.ADULT -> "adult"; CastAge.ELDER -> "elder"; else -> null },
        )
        val relations = c.relationsMy?.trim()?.takeIf { it.isNotEmpty() }?.let { "relations: $it" }
        val details = listOfNotNull(who.joinToString(", ").ifEmpty { null }, relations).joinToString("; ")
        return listOfNotNull(c.castId?.trim()?.takeIf { it.isNotEmpty() }, name).joinToString(" ") + if (details.isEmpty()) "" else ": $details"
    }
}
