package io.github.alalkipgen.autoflow.core.recap

import io.github.alalkipgen.autoflow.core.text.BurmeseSyllables
import io.github.alalkipgen.autoflow.core.text.NumberSpeech
import io.github.alalkipgen.autoflow.core.text.SpokenMap
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Pronunciation fixes applied before TTS: each [LexiconEntry.written] in the text is spoken as
 * [LexiconEntry.spoken]. Captions always show the written text. Matching follows docs/specs/burmese-quality.md.
 */
@Serializable
@SerialName("Lexicon")
data class Lexicon(
    val entries: List<LexiconEntry> = emptyList(),
    /**
     * Set while the open project reads numbers as words — after the entries, SAFE numbers become
     * Burmese words ([NumberSpeech.speak]). Never saved; part of the speech text, so its hash and stale takes follow.
     */
    @Transient val numbers: NumberSpeech? = null,
) {
    /**
     * [text] with every entry replaced, scanning left to right; at one position the longest matching entry wins, and
     * replaced text is not scanned again (so `A → AB` cannot loop). Blank entries are ignored. An entry matches only
     * as a whole word ([LexiconEntry.inside] `false` or `null`): a Latin edge (A–Z, a–z, 0–9) must not touch another
     * Latin letter or digit, and a Myanmar edge must lie on a syllable boundary ([BurmeseSyllables]); `inside = true`
     * matches anywhere, as before Lexicon matching. Case handling is unchanged (exact). A [LexiconEntry.suggested] entry is never
     * used until the user confirms it.
     */
    fun apply(text: String): String = applyMapped(text).spoken

    /** [apply], with where each replaced stretch came from (Word timing maps spoken times back onto [text]). */
    fun applyMapped(text: String): SpokenMap = entries(text).let { e -> numbers?.let { e.then(it.speakMapped(e.spoken)) } ?: e }

    private fun entries(text: String): SpokenMap {
        val usable = entries.filter { it.written.isNotEmpty() && it.suggested != true }.sortedByDescending { it.written.length }
        if (usable.isEmpty() || text.isEmpty()) return SpokenMap.same(text)
        val out = StringBuilder(text.length)
        val pieces = mutableListOf<SpokenMap.Piece>()
        var i = 0
        while (i < text.length) {
            val hit = usable.firstOrNull { text.startsWith(it.written, i) && LexiconMatch.fits(it, text, i) }
            if (hit == null) {
                out.append(text[i]); i++
            } else {
                pieces += SpokenMap.Piece(i, i + hit.written.length, out.length, out.length + hit.spoken.length)
                out.append(hit.spoken); i += hit.written.length
            }
        }
        return SpokenMap(text, out.toString(), pieces)
    }

    /**
     * Indices of entries saved before Lexicon matching (`inside == null`) whose matches in [texts] differ from the old
     * anywhere-match — the "Matches changed" mark. Computed at read time, never stored.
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
 * One pronunciation fix. [inside] (optional, no migration): `true` = also replaced inside words (the old
 * anywhere-match); `false` = whole words only; `null` = saved before Lexicon matching and not reviewed yet — matched like `false`.
 * [suggested] (optional): `true` = made by ✨ Suggest pronunciations or the starter list and not confirmed yet —
 * shown in the Library, never spoken; `null` / `false` = the user's own or confirmed entry.
 */
@Serializable
@SerialName("LexiconEntry")
data class LexiconEntry(val written: String, val spoken: String, val inside: Boolean? = null, val suggested: Boolean? = null)

/** The Lexicon matching edge rules. */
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

/** What TTS speaks for a block, and the hash that marks its takes stale. */
object SpokenText {
    /** `lexicon(speakMy ?: textMy)`, trimmed; a blank [RecapBlock.speakMy] counts as unset. */
    fun of(block: RecapBlock, lexicon: Lexicon = Lexicon.EMPTY): String =
        lexicon.apply(block.speakMy?.takeIf { it.isNotBlank() } ?: block.textMy).trim()

    /** First 12 hex of SHA-256 of [of]; the same function as v1's [RecapRules.textHash], so migrated takes stay current. */
    fun hash(block: RecapBlock, lexicon: Lexicon = Lexicon.EMPTY): String = RecapRules.textHash(of(block, lexicon))

    fun isStale(take: BlockTake, block: RecapBlock, lexicon: Lexicon = Lexicon.EMPTY): Boolean =
        take.spokenHash != hash(block, lexicon)

}
