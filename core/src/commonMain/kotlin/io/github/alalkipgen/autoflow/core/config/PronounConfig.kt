package io.github.alalkipgen.autoflow.core.config

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One speaker gender's words for "I" and "you" (next-level §6.8 table), polite and close. The first word of each list
 * is the table's word (what prompts and suggestions give); the others are spellings and forms lint also counts
 * (ကျနော်, the possessive ငါ့ …).
 */
@Serializable
data class PronounWords(
    val iPolite: List<String> = emptyList(),
    val iClose: List<String> = emptyList(),
    val youPolite: List<String> = emptyList(),
    val youClose: List<String> = emptyList(),
)

/**
 * `config/pronouns.json` (P12-4, next-level §6.8): the Burmese pronoun table by the speaker's gender, the words that
 * only look like a pronoun, and how near another speaker's line must be to be the listener. Data, not code; the app
 * falls back to these defaults when the file is missing or cannot be read. Our own starting lists — the owner may
 * add or remove words. A speaker of unknown gender has no row: no "I" / "you" word, the name or the role instead.
 */
@Serializable
data class PronounConfig(
    val schemaVersion: Int = SCHEMA_VERSION,
    val male: PronounWords = PronounWords(
        iPolite = listOf("ကျွန်တော်", "ကျနော်", "ကျွန်တော့်", "ကျနော့်", "ကျွန်ုပ်"),
        iClose = listOf("ငါ", "ငါ့"),
        youPolite = listOf("ခင်ဗျား"),
        youClose = listOf("မင်း"),
    ),
    val female: PronounWords = PronounWords(
        iPolite = listOf("ကျွန်မ", "ကျမ", "ကျွန်ုပ်"),
        iClose = listOf("ငါ", "ငါ့"),
        youPolite = listOf("ရှင်", "ရှင့်"),
        youClose = listOf("နင်", "နင့်", "ညည်း"),
    ),
    /** Words with a pronoun inside that are not one (ရုပ်ရှင် "film", မင်းသား "prince" …): never counted. */
    val notPronouns: List<String> = listOf(
        "ရုပ်ရှင်", "ရှင်သန်", "အသက်ရှင်", "ရှင်ပြန်", "ရှင်ပြု", "ရှင်ဘုရင်", "အရှင်", "မင်းသား", "မင်းသမီး", "မင်းကြီး", "ဘုရင်မင်း"),
    /** The listener of a line = the other speaker of the nearest line at most this many ms away; farther = nobody. */
    val listenerGapMs: Long = 8_000,
) {
    companion object {
        const val SCHEMA_VERSION = 1
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** The shipped text, or the defaults when it is missing or cannot be read. */
        fun parse(text: String?): PronounConfig =
            if (text.isNullOrBlank()) PronounConfig()
            else try {
                json.decodeFromString(serializer(), text)
            } catch (e: IllegalArgumentException) { // includes SerializationException
                PronounConfig()
            }
    }
}
