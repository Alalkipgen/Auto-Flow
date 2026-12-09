package io.github.alalkipgen.autoflow.core.lyrics

import io.github.alalkipgen.autoflow.core.model.Shot
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One lyric line's Burmese, kept by its original [line] (a changed line has none until translated). */
@Serializable
@SerialName("LyricTranslation")
data class LyricTranslation(val line: String, val textMy: String)

/** The languages the Music Video captions show. */
@Serializable
enum class CaptionLangs {
    @SerialName("original") ORIGINAL,
    @SerialName("both") BOTH,
    @SerialName("translation") TRANSLATION,
}

/**
 * Lyric translations for the captions. The original lyrics stay the source of truth; a
 * translation belongs to the exact original line it was made from, so after a lyric change only the new or changed
 * lines need translating, and a line without one is shown in its original.
 */
object LyricTranslations {
    fun key(line: String): String = line.trim()

    /** Every sung line once, in song order: the synced lyric lines (no section markers), then the shots' own lines. */
    fun lines(lyrics: String, shots: List<Shot>): List<String> =
        (LyricSync.lines(lyrics) + shots.sortedBy { it.number }.flatMap { LyricsLanguage.lines(it.lyricsMy) })
            .map(::key).filter { it.isNotEmpty() }.distinct()

    /** The lines with no translation yet ("only new or changed lines"). */
    fun missing(lyrics: String, shots: List<Shot>, have: List<LyricTranslation>): List<String> {
        // By [key], like [lines], [merge] and the captions: a stored line with spaces around it is still done.
        val done = have.filter { it.textMy.isNotBlank() }.map { key(it.line) }.toSet()
        return lines(lyrics, shots).filter { it !in done }
    }

    /** [old] with [new] added (a new translation of a line replaces the old one), in [new]'s order last. */
    fun merge(old: List<LyricTranslation>, new: List<LyricTranslation>): List<LyricTranslation> {
        val fresh = new.associateBy { key(it.line) }
        return old.filter { key(it.line) !in fresh } + fresh.values
    }

    /**
     * A caption's text in [langs]: each line as it is (ORIGINAL), with its translation under it (BOTH) or replaced by it
     * (TRANSLATION). A line with no translation stays in its original.
     */
    fun caption(text: String, langs: CaptionLangs, translations: Map<String, String>): String {
        if (langs == CaptionLangs.ORIGINAL) return text
        return text.lines().joinToString("\n") { l ->
            val t = translations[key(l)]?.trim()?.takeIf { it.isNotEmpty() && l.isNotBlank() }
            when {
                t == null -> l
                langs == CaptionLangs.BOTH -> "$l\n$t"
                else -> t
            }
        }
    }

    fun map(have: List<LyricTranslation>): Map<String, String> = have.associate { key(it.line) to it.textMy }
}
