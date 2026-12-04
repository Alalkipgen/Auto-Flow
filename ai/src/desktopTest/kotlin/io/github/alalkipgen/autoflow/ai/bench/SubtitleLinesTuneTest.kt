package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.ondevice.OcrLine
import io.github.alalkipgen.autoflow.core.ondevice.PpOcr
import io.github.alalkipgen.autoflow.core.ondevice.SubtitleLines
import io.github.alalkipgen.autoflow.core.recap.Srt
import io.github.alalkipgen.autoflow.core.subtitles.OcrCues
import io.github.alalkipgen.autoflow.core.subtitles.OcrRead
import java.io.File
import kotlin.test.Test

/**
 * The OCR fix round's tuning (never Tears of Steel): scores `:platform` `OnDeviceOcrDevTest`'s lines (`platform/build/ocr-dev/<lang>/
 * lines.csv`, Sintel with its own lines and made-up film text) with no filter and with [SubtitleLines] at each tuning of
 * a small grid, as the on-device OCR gate scores (2 fps, [OcrCues], [OcrBench]). No request. Skipped unless the lines are there. Output
 * `ai/build/ocr-dev/tune.md`: the grid sorted by the worse language's precision among tunings that keep ≥ 98 % of the
 * unfiltered recall's subtitles — the operating point leaves room for the next film.
 */
class SubtitleLinesTuneTest {
    @Test
    fun tune() {
        val dev = File(System.getenv("AUTOFLOW_OCR_DEV_OUT") ?: "../platform/build/ocr-dev").absoluteFile
        val langs = listOf("en", "zh").filter { File(dev, "$it/lines.csv").isFile }
        if (langs.isEmpty()) { println("SubtitleLinesTuneTest skipped (no $dev/<lang>/lines.csv)"); return }
        val width = 1280
        val data = langs.associateWith { lang ->
            val truth = Srt.parse(File("../tools/ocr-dev/sintel-$lang-dense.srt").readText()).filter { it.startMs < DEV_MS }
                .map { it.copy(text = OcrBench.plain(it.text)) }
            truth to strips(File(dev, "$lang/lines.csv").readText())
        }
        fun score(lang: String, t: SubtitleLines.Tuning?): OcrBench.Score {
            val (truth, strips) = data.getValue(lang)
            val kept = if (t == null) strips else SubtitleLines.keep(strips, width, t)
            return OcrBench.score(truth, OcrCues.cues(kept.mapIndexed { n, l -> OcrRead(n * 500L, PpOcr.text(l)) }, 500))
        }
        val raw = langs.associateWith { score(it, null) }
        val grid = buildList {
            for (c in listOf(0.03, 0.04, 0.05, 0.06, 0.08)) for (lo in listOf(0.5, 0.6, 0.7)) for (hi in listOf(1.35, 1.6))
                for (l in listOf(2, 3)) for (conf in listOf(0.7f, 0.8f)) for (s in listOf(2, 3))
                    add(SubtitleLines.Tuning(c, lo, hi, l, conf, s))
        }
        val rows = (if (System.getenv("AUTOFLOW_OCR_DEV_SHOW") != null) emptyList() else grid).map { t -> t to langs.associateWith { score(it, t) } }
        val ok = rows.filter { (_, s) -> langs.all { s.getValue(it).pairs.size >= raw.getValue(it).pairs.size * 0.98 } }
        val md = buildString {
            append("# SubtitleLines tuning — Sintel dev set\n\n")
            langs.forEach { append("- $it unfiltered: ${line(raw.getValue(it))}\n") }
            append("- default ${SubtitleLines.Tuning()}: ").append(langs.joinToString(" · ") { "$it ${line(score(it, SubtitleLines.Tuning()))}" }).append("\n\n")
            append("| centre | size | letters | confidence | strips | ").append(langs.joinToString(" | ") { "$it found / cues / precision" }).append(" |\n")
            append("|---|---|---|---|---|").append(langs.joinToString("") { "---|" }).append("\n")
            ok.sortedByDescending { (_, s) -> langs.minOf { s.getValue(it).precision } }.take(40).forEach { (t, s) ->
                append("| ${t.centre} | ${t.minSize}–${t.maxSize} | ${t.minLetters} | ${t.confidence} | ${t.minStrips} | ")
                append(langs.joinToString(" | ") { val x = s.getValue(it); "${x.pairs.size} / ${x.cues} / ${OcrGate.pct(x.precision)}" }).append(" |\n")
            }
        }
        File("build/ocr-dev").apply { mkdirs() }.resolve("tune.md").writeText(md)
        println(md)
        val d = System.getenv("AUTOFLOW_OCR_DEV_SHOW")?.split(',')?.let { f -> SubtitleLines.Tuning(f[0].toDouble(), f[1].toDouble(), f[2].toDouble(), f[3].toInt(), f[4].toFloat(), f[5].toInt()) } ?: SubtitleLines.Tuning()
        println("extras and misses at $d")
        langs.forEach { lang -> val s = score(lang, d); s.extra.forEach { println("$lang extra ${Srt.stamp(it.startMs)} ${it.text.replace("\n", " / ")}") }; s.missed.forEach { println("$lang missed ${Srt.stamp(it.startMs)} ${it.text.replace("\n", " / ")}") } }
    }

    private fun line(s: OcrBench.Score) = "${s.pairs.size} / ${s.subtitles} found, ${s.cues} cues, recall ${OcrGate.pct(s.recall)}, precision ${OcrGate.pct(s.precision)}, CER ${"%.3f".format(s.meanCer)}"

    companion object {
        const val DEV_MS = 750_000L

        /** `lines.csv` → one list of lines a strip (500 ms apart), blank strips included. */
        fun strips(csv: String): List<List<OcrLine>> {
            val rows = csv.lines().drop(1).filter { it.isNotBlank() }.map { line ->
                val f = line.split(',', limit = 9)
                f[0].toLong() to OcrLine(f[8].removeSurrounding("\"").replace("\"\"", "\"").replace("\\n", "\n"), f[2].toInt(), f[3].toInt(), f[4].toInt(), f[5].toInt(), f[6].toInt(), f[7].toFloat(), f[1].toInt())
            }
            val n = (DEV_MS / 500).toInt()
            val by = rows.groupBy({ (it.first / 500).toInt() }, { it.second })
            return (0 until n).map { by[it].orEmpty() }
        }
    }
}
