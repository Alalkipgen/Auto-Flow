package io.github.alalkipgen.autoflow.core.config

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * `config/speech.json` (P11-5, next-level §6.2): the words numbers-as-words needs. Data, not code; the app falls back to
 * these defaults when the file is missing or cannot be read.
 */
@Serializable
data class SpeechConfig(val schemaVersion: Int = SCHEMA_VERSION, val numbers: Numbers = Numbers()) {
    @Serializable
    data class Numbers(
        /** Unit and counter words that may follow a number; a space before one is dropped in speech. */
        val units: List<String> = listOf("ကျပ်", "ခုနှစ်", "နှစ်", "ရက်", "လ", "ပတ်", "ယောက်", "ဦး", "ခု", "ကောင်", "စီး", "လုံး",
            "မိနစ်", "စက္ကန့်", "နာရီ", "ကြိမ်", "ကီလို", "မိုင်", "ပေ", "လက်မ", "မီတာ", "ဒေါ်လာ", "သိန်း", "သန်း"),
        /** A currency symbol → the word said after the number (`$5` → ငါးဒေါ်လာ). */
        val currency: Map<String, String> = mapOf("$" to "ဒေါ်လာ", "€" to "ယူရို", "£" to "ပေါင်", "¥" to "ယန်း", "฿" to "ဘတ်"),
        /** Said after a number with `%`. */
        val percent: String = "ရာခိုင်နှုန်း",
    )

    companion object {
        const val SCHEMA_VERSION = 1
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** The shipped text, or the defaults when it is missing or cannot be read. */
        fun parse(text: String?): SpeechConfig =
            if (text.isNullOrBlank()) SpeechConfig()
            else try {
                json.decodeFromString(serializer(), text)
            } catch (e: IllegalArgumentException) { // includes SerializationException
                SpeechConfig()
            }
    }
}
