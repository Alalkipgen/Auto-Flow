package io.github.alalkipgen.autoflow.desktop

import io.github.alalkipgen.autoflow.ai.meta.KtorWikiGet
import io.github.alalkipgen.autoflow.ai.meta.WikiPlot
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

/**
 * The Plot from Wikipedia gate (docs/specs/movie-recap.md, Plot from Wikipedia): every film in the list goes through
 * Find plot the way the app does it — the title and year searched on English Wikipedia, then the right article's plot
 * read — signed out, with the app's User-Agent. A film passes the search when its right article is among the
 * candidates (top 5), and the plot when that article gives a plot of [MIN_PLOT] characters or more. The report is a
 * Markdown table; the exit code is 0 when the run finished (the bar is read from the report), 2 on a usage error.
 */
object WikiGate {
    const val FLAG = "--wiki-gate"
    const val MIN_PLOT = 500
    /** The bars (of 20): the right article in the top 5, and a plot of [MIN_PLOT] characters or more. */
    const val SEARCH_BAR = 18
    const val PLOT_BAR = 16

    data class Film(val title: String, val year: Int?, val article: String, val from: String)

    data class Row(val film: Film, val rank: Int?, val candidates: List<String>, val plotChars: Int?, val heading: String?, val note: String) {
        val searchPass: Boolean get() = rank != null
        val plotPass: Boolean get() = (plotChars ?: 0) >= MIN_PLOT
    }

    fun run(args: List<String>): Int {
        val list = args.getOrNull(0)?.let(::File)?.takeIf { it.isFile } ?: return usage()
        val report = File(args.getOrNull(1) ?: "wiki-gate-report.md")
        val films = parse(list.readText())
        val wiki = WikiPlot(KtorWikiGet())
        val rows = runBlocking {
            films.map { f ->
                val row = one(wiki, f)
                println("${if (row.searchPass) "FOUND" else "MISSED"} ${f.title} (${f.year}) → ${row.rank?.let { "#$it" } ?: row.candidates.joinToString(" · ")}; " +
                    "plot ${row.plotChars ?: 0} chars ${row.note}")
                // One film a second: well under Wikimedia's limits for a named client.
                delay(1_000)
                row
            }
        }
        report.writeText(markdown(rows))
        println("Report: ${report.path}")
        return 0
    }

    /** `title | year | article | from` lines; `#` starts a comment. */
    fun parse(text: String): List<Film> = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { line ->
        val p = line.split('|').map { it.trim() }
        Film(p[0], p.getOrNull(1)?.toIntOrNull(), p.getOrNull(2).orEmpty().ifEmpty { p[0] }, p.getOrNull(3).orEmpty())
    }

    private suspend fun one(wiki: WikiPlot, f: Film): Row {
        val found = when (val r = wiki.search(f.title, f.year)) {
            is WikiPlot.Answer.Found -> r.value
            WikiPlot.Answer.None -> return Row(f, null, emptyList(), null, null, "no result")
            WikiPlot.Answer.Failed -> return Row(f, null, emptyList(), null, null, "no answer")
        }
        val titles = found.map { it.title }
        val at = titles.indexOfFirst { it.equals(f.article, ignoreCase = true) }
        if (at < 0) return Row(f, null, titles, null, null, "right article not offered")
        return when (val p = wiki.plot(titles[at])) {
            is WikiPlot.Answer.Found -> Row(f, at + 1, titles, p.value.text.length, p.value.heading, "")
            WikiPlot.Answer.None -> Row(f, at + 1, titles, 0, null, "no plot section")
            WikiPlot.Answer.Failed -> Row(f, at + 1, titles, null, null, "plot: no answer")
        }
    }

    fun markdown(rows: List<Row>): String = buildString {
        val search = rows.count { it.searchPass }
        val plot = rows.count { it.plotPass }
        val ok = search >= SEARCH_BAR && plot >= PLOT_BAR
        appendLine("# Plot from Wikipedia gate")
        appendLine()
        appendLine("Signed out, from ${System.getProperty("os.name")}, English Wikipedia's API with the app's User-Agent.")
        appendLine()
        appendLine("- Right article in the top 5: $search / ${rows.size} (bar $SEARCH_BAR)")
        appendLine("- Plot of $MIN_PLOT characters or more: $plot / ${rows.size} (bar $PLOT_BAR)")
        appendLine("- Gate: ${if (ok) "PASS" else "FAIL"}")
        appendLine()
        appendLine("| Film | Year | From | Right article | Rank | Section | Plot chars | Note |")
        appendLine("|---|---|---|---|---|---|---|---|")
        rows.forEach { r ->
            appendLine("| ${r.film.title} | ${r.film.year ?: ""} | ${r.film.from} | ${r.film.article} | ${r.rank?.let { "✅ $it" } ?: "❌"} | " +
                "${r.heading ?: ""} | ${r.plotChars?.let { "${if (r.plotPass) "✅" else "❌"} $it" } ?: "❌"} | " +
                (if (r.searchPass) r.note else (r.note + if (r.candidates.isEmpty()) "" else ": " + r.candidates.joinToString(" · "))).replace("|", "/") + " |")
        }
    }

    private fun usage(): Int {
        System.err.println("usage: $FLAG <titles.txt> [report.md]   (title | year | article | from per line; # starts a comment)")
        return 2
    }
}
