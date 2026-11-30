package io.github.alalkipgen.autoflow.core.config

import io.github.alalkipgen.autoflow.core.recap.LexiconEntry
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * `config/lexicon-starter.json` (P11-7, next-level §6.1): our own starter list of common loanwords, brands and letter
 * words with their Burmese sound. Data, not code. ✨ Suggest pronunciations takes a word from here before it asks the
 * AI; like the AI's answers the entry is only `suggested` until the user confirms it. Missing or broken file = empty.
 */
@Serializable
data class LexiconStarter(
    val schemaVersion: Int = SCHEMA_VERSION,
    val entries: List<LexiconEntry> = emptyList(),
) {
    /** The entry for [word], ignoring case (`facebook` finds `Facebook`); null when the list has none. */
    fun find(word: String): LexiconEntry? = entries.firstOrNull { it.written.equals(word, ignoreCase = true) && it.spoken.isNotBlank() }

    companion object {
        const val SCHEMA_VERSION = 1
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun parse(text: String?): LexiconStarter =
            if (text.isNullOrBlank()) LexiconStarter()
            else try {
                json.decodeFromString(serializer(), text)
            } catch (e: IllegalArgumentException) { // includes SerializationException
                LexiconStarter()
            }
    }
}
