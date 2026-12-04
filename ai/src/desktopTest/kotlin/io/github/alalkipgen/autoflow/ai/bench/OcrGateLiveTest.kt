package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.core.recap.Srt
import io.github.alalkipgen.autoflow.core.subtitles.OcrCues
import java.io.File
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The on-device OCR gate's verdict (`docs/perf/ocr-on-device.md`). No request: it scores what the live `ocr-bench` suite's
 * two halves wrote — `:platform` `OnDeviceOcrBenchTest` (`platform/build/ocr-bench/<lang>/`) and, for zh, the Gemini pass
 * of `OcrSubtitlesLiveTest` on the same burn (`ai/build/ocr-subtitles/`; the fix round's suite `ocr-fix` has none and reuses
 * [OcrGate.GEMINI_ZH_RECALL]) — with [OcrCues] (2 fps) and [OcrBench], and
 * judges each language by [OcrGate]. Skipped unless both on-device halves and AUTOFLOW_WATCH_SRT / AUTOFLOW_OCR_ZH_SRT
 * are there. Output: `ai/build/ocr-gate/` (the report and the on-device `.srt` files).
 */
class OcrGateLiveTest {
    @Test
    fun ocrGate() {
        val onDevice = File(System.getenv("AUTOFLOW_OCR_ON_DEVICE") ?: "../platform/build/ocr-bench").absoluteFile
        val srts = mapOf("en" to System.getenv("AUTOFLOW_WATCH_SRT"), "zh" to System.getenv("AUTOFLOW_OCR_ZH_SRT")).mapValues { (_, v) -> v?.let(::File) }
        if (srts.any { (lang, f) -> f?.isFile != true || !File(onDevice, "$lang/reads.csv").isFile }) {
            println("OcrGateLiveTest skipped (needs $onDevice/{en,zh}/reads.csv, AUTOFLOW_WATCH_SRT and AUTOFLOW_OCR_ZH_SRT)")
            return
        }
        val out = File("build/ocr-gate").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val gemini = File("build/ocr-subtitles").absoluteFile
        val stepMs = 500L
        val rows = StringBuilder()
        val verdicts = linkedMapOf<String, List<String>>()
        val notes = mutableListOf<String>()
        for ((lang, srt) in srts) {
            val run = json(File(onDevice, "$lang/run.json"))
            val durationMs = run.getValue("durationMs").jsonPrimitive.content.toLong()
            val truth = Srt.parse(srt!!.readText()).filter { it.startMs < durationMs }
                .map { it.copy(endMs = minOf(it.endMs, durationMs), text = OcrBench.plain(it.text)) }.filter { it.text.isNotBlank() }
            val cues = OcrCues.cues(OcrGate.reads(File(onDevice, "$lang/reads.csv").readText()), stepMs)
            File(out, "on-device-$lang.srt").writeText(Srt.write(cues))
            val score = OcrBench.score(truth, cues)
            val (geminiRecall, bar) = if (lang == "en") OcrGate.GEMINI_EN_RECALL to OcrGate.minRecall(OcrGate.GEMINI_EN_RECALL) else {
                val g = File(gemini, "reads.csv").takeIf { it.isFile }?.let { OcrBench.score(truth, OcrCues.cues(OcrGate.reads(it.readText()), stepMs)) }
                val gr = File(gemini, "run.json").takeIf { it.isFile }?.let(::json)
                g?.let { rows.append(row(lang, "Gemini (this run)", it, null)) }
                gr?.let { notes += "Gemini zh pass: $it." }
                fun n(k: String) = gr?.get(k)?.jsonPrimitive?.content
                if (g == null) {
                    // The fix round's re-run (live suite `ocr-fix`): no Gemini pass; the one on the same burn in run 47072783133 counts.
                    notes += "zh bar from Gemini's pass on the same burn in the on-device OCR gate run 47072783133 (${OcrGate.pct(OcrGate.GEMINI_ZH_RECALL)}), reused — no request."
                    OcrGate.GEMINI_ZH_RECALL to OcrGate.minRecall(OcrGate.GEMINI_ZH_RECALL)
                } else {
                    val bar = OcrGate.minRecall(g.recall, n("sheets")?.toInt() ?: 0, n("noAnswer")?.toInt() ?: 0, n("stopped") == "true")
                    if (bar == OcrGate.FALLBACK_RECALL) notes += "zh judged against the burned-in subtitle bench's recall floor (95 %): the Gemini pass did not count."
                    g.recall to bar
                }
            }
            val failures = OcrGate.failures(score, bar)
            verdicts[lang] = failures
            if (lang == "en") rows.append("| en | Gemini (changed-strips run 46947522097) | 76 | 76 | 76 | 100.0 % | 100.0 % | 0.000 | 100.0 % | 100.0 % | baseline |\n")
            rows.append(row(lang, "on-device", score, failures))
            notes += "$lang on-device: $run; bar recall ≥ ${OcrGate.pct(bar)}" + (geminiRecall?.let { " (Gemini ${OcrGate.pct(it)} − 3 points)" } ?: "") + "."
            score.missed.forEach { notes += "$lang missed ${Srt.stamp(it.startMs)} ${it.text.replace("\n", " / ")}" }
            score.extra.forEach { notes += "$lang extra cue ${Srt.stamp(it.startMs)} ${it.text.replace("\n", " / ")}" }
            score.pairs.filter { it.cer > 0 }.forEach { notes += "$lang read ${Srt.stamp(it.truth.startMs)} \"${it.ocr.text.replace("\n", " / ")}\" for \"${it.truth.text.replace("\n", " / ")}\" (CER ${"%.3f".format(it.cer)})" }
        }
        val md = buildString {
            append("# On-device OCR gate — ").append(LocalDate.now()).append("\n\n")
            append("Criteria fixed before the run (`docs/perf/ocr-on-device.md`). Tears of Steel, the subtitles burned in by `SubtitleBurn`; 2 fps, changed-strips scan, `OcrCues`, `OcrBench`.\n\n")
            append("| lang | engine | subtitles | cues | found | recall | precision | text CER | starts ±250 ms | ends ±250 ms | verdict |\n|---|---|---|---|---|---|---|---|---|---|---|\n")
            append(rows).append('\n')
            verdicts.forEach { (lang, f) -> append("- **").append(lang).append(": ").append(if (f.isEmpty()) "PASS" else "FAIL").append("**").append(if (f.isEmpty()) "" else " — " + f.joinToString("; ")).append('\n') }
            append("\n## Notes\n\n"); notes.forEach { append("- ").append(it).append('\n') }
        }
        File(out, "ocr-gate.md").writeText(md)
        println(md)
        assertTrue(verdicts.size == 2)
    }

    private fun json(f: File): JsonObject = Json.parseToJsonElement(f.readText()).jsonObject

    private fun row(lang: String, engine: String, s: OcrBench.Score, failures: List<String>?): String =
        "| $lang | $engine | ${s.subtitles} | ${s.cues} | ${s.pairs.size} | ${OcrGate.pct(s.recall)} | ${OcrGate.pct(s.precision)} | ${"%.3f".format(s.meanCer)} | " +
            "${OcrGate.pct(OcrGate.edgeShare(s, end = false))} | ${OcrGate.pct(OcrGate.edgeShare(s, end = true))} | " +
            "${failures?.let { if (it.isEmpty()) "**pass**" else "fail" } ?: "—"} |\n"
}
