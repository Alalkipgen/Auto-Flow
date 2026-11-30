package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.text.BurmeseSyllables
import io.github.alalkipgen.autoflow.core.text.NumberSpeech
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Pronunciation fixes applied before TTS (5B-7, D-39): each [LexiconEntry.written] in the text is spoken as
 * [LexiconEntry.spoken]. Captions always show the written text. Matching follows next-level §6.1 (P11-1, D-138).
 */
@Serializable
@SerialName("Lexicon")
data class Lexicon(
    val entries: List<LexiconEntry> = emptyList(),
    /**
     * P11-5b (D-146): set while the open project reads numbers as words — after the entries, SAFE numbers become
     * Burmese words ([NumberSpeech.speak]). Never saved; part of the speech text, so its hash and stale takes follow.
     */
    @Transient val numbers: NumberSpeech? = null,
) {
    /**
     * [text] with every entry replaced, scanning left to right; at one position the longest matching entry wins, and
     * replaced text is not scanned again (so `A → AB` cannot loop). Blank entries are ignored. An entry matches only
     * as a whole word ([LexiconEntry.inside] `false` or `null`): a Latin edge (A–Z, a–z, 0–9) must not touch another
     * Latin letter or digit, and a Myanmar edge must lie on a syllable boundary ([BurmeseSyllables]); `inside = true`
     * matches anywhere, as before P11-1. Case handling is unchanged (exact). A [LexiconEntry.suggested] entry is never
     * used until the user confirms it (P11-7, R7).
     */
    fun apply(text: String): String = entries(text).let { numbers?.speak(it) ?: it }

    private fun entries(text: String): String {
        val usable = entries.filter { it.written.isNotEmpty() && it.suggested != true }.sortedByDescending { it.written.length }
        if (usable.isEmpty() || text.isEmpty()) return text
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val hit = usable.firstOrNull { text.startsWith(it.written, i) && LexiconMatch.fits(it, text, i) }
            if (hit == null) {
                out.append(text[i]); i++
            } else {
                out.append(hit.spoken); i += hit.written.length
            }
        }
        return out.toString()
    }

    /**
     * Indices of entries saved before P11-1 (`inside == null`) whose matches in [texts] differ from the old
     * anywhere-match — the "Matches changed" mark (§6.1). Computed at read time, never stored.
     */
    fun matchesChanged(texts: List<String>): Set<Int> = entries.indices.filter { i ->
        val entry = entries[i]
        if (entry.inside != null || entry.written.isEmpty() || entry.suggested == true) return@filter false
        val anywhere = copy(entries = entries.toMutableList().also { it[i] = entry.copy(inside = true) })
        texts.any { it.contains(entry.written) && anywhere.apply(it) != apply(it) }
    }.toSet()

    companion object {
        val EMPTY = Lexicon()
    }

    /** The entries TTS uses: not [LexiconEntry.suggested]. */
    val confirmed: List<LexiconEntry> get() = entries.filter { it.suggested != true }
}

/**
 * One pronunciation fix. [inside] (P11-1, optional, no migration): `true` = also replaced inside words (the old
 * anywhere-match); `false` = whole words only; `null` = saved before P11-1 and not reviewed yet — matched like `false`.
 * [suggested] (P11-7, optional): `true` = made by ✨ Suggest pronunciations or the starter list and not confirmed yet —
 * shown in the Library, never spoken; `null` / `false` = the user's own or confirmed entry.
 */
@Serializable
@SerialName("LexiconEntry")
data class LexiconEntry(val written: String, val spoken: String, val inside: Boolean? = null, val suggested: Boolean? = null)

/** The §6.1 edge rules. */
internal object LexiconMatch {
    fun isLatin(c: Char): Boolean = c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9'

    /** [entry] found at [start] of [text] is a whole-word match (or the entry may match inside words). */
    fun fits(entry: LexiconEntry, text: String, start: Int): Boolean {
        if (entry.inside == true) return true
        val end = start + entry.written.length
        return edgeFits(entry.written.first(), text, start, start - 1) && edgeFits(entry.written.last(), text, end, end)
    }

    /**
     * The edge at [at] (between `text[at - 1]` and `text[at]`) next to the entry's [edge] character; [outside] is the
     * index of the text character just outside the match.
     */
    private fun edgeFits(edge: Char, text: String, at: Int, outside: Int): Boolean = when {
        isLatin(edge) -> outside !in text.indices || !isLatin(text[outside])
        BurmeseSyllables.isBurmese(edge) -> syllableBoundary(text, at)
        else -> true
    }

    /** A syllable boundary at [at] (shared with numbers-as-words: [BurmeseSyllables.isBoundary]). */
    fun syllableBoundary(text: CharSequence, at: Int): Boolean = BurmeseSyllables.isBoundary(text, at)
}

/** What TTS speaks for a block, and the hash that marks its takes stale (studio-v2 §2). */
object SpokenText {
    /** `lexicon(speakMy ?: textMy)`, trimmed; a blank [RecapBlock.speakMy] counts as unset. */
    fun of(block: RecapBlock, lexicon: Lexicon = Lexicon.EMPTY): String =
        lexicon.apply(block.speakMy?.takeIf { it.isNotBlank() } ?: block.textMy).trim()

    /** First 12 hex of SHA-256 of [of]; the same function as v1's [RecapRules.textHash], so migrated takes stay current. */
    fun hash(block: RecapBlock, lexicon: Lexicon = Lexicon.EMPTY): String = RecapRules.textHash(of(block, lexicon))

    fun isStale(take: BlockTake, block: RecapBlock, lexicon: Lexicon = Lexicon.EMPTY): Boolean =
        take.spokenHash != hash(block, lexicon)

}
