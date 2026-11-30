package io.github.alalkipgen.autoflow.core.config

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * `config/lint.json` (P11-6a, next-level §6.3): the word lists and limits of Burmese lint. Data, not code; the app
 * falls back to these defaults when the file is missing or cannot be read. Our own starting lists — the owner may
 * add or remove words.
 */
@Serializable
data class LintConfig(
    val schemaVersion: Int = SCHEMA_VERSION,
    /** L6: more syllables per second of the line's slot than this is too long to say in time. */
    val maxSyllablesPerSecond: Double = 4.0,
    /** L4: this many lines in a row with the same ending get a warning. */
    val sameEndingRun: Int = 3,
    /** L4: sentence endings; the longest one a line ends with counts (ခဲ့ပါတယ် before ပါတယ် before တယ်). */
    val endings: List<String> = listOf(
        "ခဲ့ပါတယ်", "ခဲ့တယ်", "ပါတယ်", "တယ်", "ခဲ့ပါသည်", "ခဲ့သည်", "ပါသည်", "သည်", "ပါမယ်", "မယ်", "ပါပြီ", "ပြီ",
        "ပါတော့တယ်", "တော့တယ်", "လိုက်တယ်", "ပါလား", "လား"),
    /** L5: phrases that talk about the video instead of telling the story. */
    val metaTalk: List<String> = listOf(
        "ပြထားပါတယ်", "ပြထားတယ်", "မြင်ရပါတယ်", "မြင်ရတယ်", "ဗီဒီယိုထဲမှာ", "ဒီဗီဒီယိုမှာ", "ဒီဗီဒီယိုက", "ဒီကလစ်မှာ", "ဒီကလစ်ထဲမှာ"),
    /** L9: direct-quote marks (only checked when the project narrates in reported speech). */
    val quoteMarks: List<String> = listOf("\"", "“", "”", "„", "「", "」", "『", "』", "«", "»"),
    /** L10: Markdown or stray symbols removed by the deterministic fix. */
    val formatting: List<String> = listOf("*", "#", "_", "[", "]"),
) {
    companion object {
        const val SCHEMA_VERSION = 1
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** The shipped text, or the defaults when it is missing or cannot be read. */
        fun parse(text: String?): LintConfig =
            if (text.isNullOrBlank()) LintConfig()
            else try {
                json.decodeFromString(serializer(), text)
            } catch (e: IllegalArgumentException) { // includes SerializationException
                LintConfig()
            }
    }
}
