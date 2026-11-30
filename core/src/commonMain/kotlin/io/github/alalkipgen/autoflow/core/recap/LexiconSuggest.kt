package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.config.LexiconStarter
import io.github.alalkipgen.autoflow.core.text.LATIN_WORD

/** A word ✨ Suggest pronunciations asks about: [word] as written and the line it was found in ([context], shortened). */
data class LexiconWord(val word: String, val context: String)

/**
 * ✨ Suggest pronunciations (P11-7, next-level §6.1, R7): which words to ask about and how the answers join the
 * Library. Pure; the request itself is `:ai`'s LexiconSuggester. Every new entry is `suggested` — shown in the Library,
 * never spoken ([Lexicon.apply] skips it) until the user confirms it.
 */
object LexiconSuggest {
    /** Words per request (one request, R5). */
    const val MAX_WORDS = 40
    /** Characters of context per word. */
    const val CONTEXT = 80

    /**
     * The Latin words TTS would still meet: L1 hits in [speech] after [lexicon] (confirmed entries already replaced),
     * then names in [transcript] ([names]); each word once (exact case, like the Lexicon), none the Lexicon already has
     * as an entry (suggested ones too), at most [max].
     */
    fun words(speech: List<String>, transcript: List<String>, lexicon: Lexicon, max: Int = MAX_WORDS): List<LexiconWord> {
        val known = lexicon.entries.map { it.written }.toSet()
        val out = LinkedHashMap<String, LexiconWord>()
        fun add(word: String, line: String) {
            if (word !in known && word !in out && out.size < max) out[word] = LexiconWord(word, context(line, word))
        }
        speech.forEach { t -> val s = lexicon.apply(t); LATIN_WORD.findAll(s).forEach { add(it.value, s) } }
        transcript.forEach { t -> names(t).forEach { add(it, t) } }
        return out.values.toList()
    }

    /** Names in a transcript line: capitalised Latin words (Anna, NASA) that do not start a sentence and are not `I'm`. */
    fun names(text: String): List<String> = LATIN_WORD.findAll(text).filter { m ->
        val w = m.value
        w.length >= 2 && w.first().isUpperCase() && !w.startsWith("I'") && !w.startsWith("I’") && !sentenceStart(text, m.range.first)
    }.map { it.value }.toList()

    /** [words] split into entries the [starter] list has (no request needed) and the words left for the AI. */
    fun fromStarter(words: List<LexiconWord>, starter: LexiconStarter): Pair<List<LexiconEntry>, List<LexiconWord>> {
        val found = words.associateWith { starter.find(it.word) }
        return found.mapNotNull { (w, e) -> e?.let { entry(w.word, it.spoken) } } to found.filterValues { it == null }.keys.toList()
    }

    /** A new suggestion: whole words only (P11-1), not spoken until confirmed. */
    fun entry(written: String, spoken: String) = LexiconEntry(written, spoken.trim(), inside = false, suggested = true)

    /** [entries] with [added] at the end; a written form the list already has keeps its own entry (never overwritten). */
    fun merge(entries: List<LexiconEntry>, added: List<LexiconEntry>): List<LexiconEntry> {
        val known = entries.map { it.written }.toMutableSet()
        return entries + added.filter { it.written.isNotEmpty() && it.spoken.isNotBlank() && known.add(it.written) }
    }

    /** The suggested entry at [index] confirmed: from now on TTS uses it. Null when there is no such entry. */
    fun confirm(entries: List<LexiconEntry>, index: Int): List<LexiconEntry>? =
        entries.getOrNull(index)?.let { e -> entries.toMutableList().also { it[index] = e.copy(suggested = null) } }

    /** The entry at [index] removed (Reject). Null when there is no such entry. */
    fun reject(entries: List<LexiconEntry>, index: Int): List<LexiconEntry>? =
        if (index in entries.indices) entries.filterIndexed { i, _ -> i != index } else null

    /** The entry at [index] with the user's [spoken] form; a suggestion stays suggested until Confirm. Null when blank or missing. */
    fun edit(entries: List<LexiconEntry>, index: Int, spoken: String): List<LexiconEntry>? {
        val s = spoken.trim().takeIf { it.isNotEmpty() } ?: return null
        return entries.getOrNull(index)?.let { e -> entries.toMutableList().also { it[index] = e.copy(spoken = s) } }
    }

    private fun sentenceStart(text: String, at: Int): Boolean {
        var i = at - 1
        while (i >= 0 && (text[i].isWhitespace() || text[i] in "\"“”'‘’([-–—")) i--
        return i < 0 || text[i] in ".!?…:။"
    }

    private fun context(line: String, word: String): String {
        val t = line.replace(Regex("\\s+"), " ").trim()
        if (t.length <= CONTEXT) return t
        val from = (t.indexOf(word).coerceAtLeast(0) - (CONTEXT - word.length) / 2).coerceIn(0, t.length - CONTEXT)
        return t.substring(from, from + CONTEXT)
    }
}
