package io.github.alalkipgen.autoflow.core.voice.nara

/**
 * Latin words for Nara Mini without eSpeak: the word's sounds from an English lexicon in the model's phoneme set
 * ([lexicon], keys lower case), else spelled letter by letter. The Pronunciation entries are applied before (to the
 * text, for every voice).
 */
class NaraLatin(private val lexicon: Map<String, String> = emptyMap()) : (String) -> String? {
    override fun invoke(run: String): String? {
        val words = run.split(' ', '-', '.').map { it.trim('\'') }.filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        return words.joinToString(" ") { w -> lexicon[w.lowercase()] ?: spell(w) }
    }

    companion object {
        /** US letter names in the model's (misaki) phoneme set. */
        private val LETTERS = mapOf(
            'a' to "\u02C8A", 'b' to "b\u02C8i", 'c' to "s\u02C8i", 'd' to "d\u02C8i", 'e' to "\u02C8i", 'f' to "\u02C8\u025Bf",
            'g' to "\u02A4\u02C8i", 'h' to "\u02C8A\u02A7", 'i' to "\u02C8I", 'j' to "\u02A4\u02C8A", 'k' to "k\u02C8A", 'l' to "\u02C8\u025Bl",
            'm' to "\u02C8\u025Bm", 'n' to "\u02C8\u025Bn", 'o' to "\u02C8O", 'p' to "p\u02C8i", 'q' to "kj\u02C8u", 'r' to "\u02C8\u0251\u0279",
            's' to "\u02C8\u025Bs", 't' to "t\u02C8i", 'u' to "j\u02C8u", 'v' to "v\u02C8i", 'w' to "d\u02C8\u028Cb\u1D4Alju", 'x' to "\u02C8\u025Bks",
            'y' to "w\u02C8I", 'z' to "z\u02C8i",
        )

        /** [word] letter by letter (other characters are left out). */
        fun spell(word: String): String = word.lowercase().mapNotNull { LETTERS[it] }.joinToString(" ")
    }
}
