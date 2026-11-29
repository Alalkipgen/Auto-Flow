package io.github.alalkipgen.autoflow.core.lyrics

import io.github.alalkipgen.autoflow.core.model.SceneLang

/**
 * P10-1 (D-113): the original lyrics are the source of truth. The storyboard model is shown the lyrics as numbered lines
 * and answers with line numbers; [text] puts the original lines back, so a lyric is never rewritten or translated.
 */
object LyricsLanguage {
    /** The lyric lines the model sees, numbered from 1: non-blank, trimmed, in order. */
    fun lines(lyrics: String): List<String> = lyrics.lines().map { it.trim() }.filter { it.isNotEmpty() }

    /** `1: first line` … — what the prompts show. */
    fun numbered(lyrics: String): String = lines(lyrics).mapIndexed { i, l -> "${i + 1}: $l" }.joinToString("\n")

    /** The original lines for [numbers] (1-based), in song order, each once; numbers outside the lyrics are dropped. */
    fun text(lyrics: String, numbers: List<Int>): String {
        val all = lines(lyrics)
        return numbers.filter { it in 1..all.size }.distinct().sorted().joinToString("\n") { all[it - 1] }
    }

    /**
     * P10-6: for each sung line ([LyricSync.lines], no section markers) its 1-based number in [numbered] (which counts
     * every non-empty line), so synced line k can be named to a model.
     */
    fun numbers(lyrics: String): List<Int> {
        val all = lines(lyrics)
        var at = 0
        return LyricSync.lines(lyrics).map { line ->
            val i = (at until all.size).firstOrNull { all[it] == line } ?: at
            at = i + 1
            i + 1
        }
    }

    /** The lyrics' language by letters: English when Latin letters outnumber Myanmar ones, else Burmese (also empty). */
    fun detect(lyrics: String): SceneLang {
        val myanmar = lyrics.count { it in '\u1000'..'\u109F' }
        val latin = lyrics.count { it in 'a'..'z' || it in 'A'..'Z' }
        return if (latin > myanmar) SceneLang.ENGLISH else SceneLang.BURMESE
    }

    /**
     * The scene language for new lyrics (P10-2, D-114): Burmese-only lyrics → Burmese; English or mixed lyrics → Both
     * (mixed = the smaller script has at least 15 % of the letters).
     */
    fun defaultScene(lyrics: String): SceneLang {
        val myanmar = lyrics.count { it in '\u1000'..'\u109F' }
        val latin = lyrics.count { it in 'a'..'z' || it in 'A'..'Z' }
        return if (myanmar > 0 && latin * 100 < (myanmar + latin) * 15) SceneLang.BURMESE
            else if (myanmar == 0 && latin == 0) SceneLang.BURMESE else SceneLang.BOTH
    }

    /** The scene language in use: the chosen one, else Burmese with a storyboard already made, else by the lyrics. */
    fun sceneLang(chosen: SceneLang?, hasStoryboard: Boolean, lyrics: String): SceneLang =
        chosen ?: if (hasStoryboard) SceneLang.BURMESE else defaultScene(lyrics)

    /** The language written in `sceneMy` for [setting]: one language = itself; Both = the lyrics' language. */
    fun mainScene(setting: SceneLang, lyrics: String): SceneLang = if (setting == SceneLang.BOTH) detect(lyrics) else setting
}
