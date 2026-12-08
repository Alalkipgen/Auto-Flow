package io.github.alalkipgen.autoflow.ui.e2e

import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.audio.AudioFinding
import io.github.alalkipgen.autoflow.core.audio.AudioFindingKind
import io.github.alalkipgen.autoflow.core.audio.AudioMetrics
import io.github.alalkipgen.autoflow.core.audio.AudioSubject
import io.github.alalkipgen.autoflow.core.config.AudioCheckConfig
import io.github.alalkipgen.autoflow.media.audio.AudioMeasure
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.ui.buildPath
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * The reference render of a flow and its AudioCheck report. Each end-to-end test hands
 * its finished file here: the app's own `AudioMeasure` (one ffmpeg pass + the PCM scan) and `AudioCheck` rules
 * for a MIX judge it — **no clipping** (CLIPPING), **no true peak above −1 dBTP** (PEAK), **the loudness target** ± 1 LU
 * when the render has one (QUIETER / LOUDER; without one the loudness is reported, not judged) — and **coverage**: every
 * span that must be heard (a voice line, a dub line, a sung shot, a placed sound) has sound above [floorDb]. The file,
 * `<flow>.json` and `<flow>.md` go to `build/reference-renders/` (`AUTOFLOW_REFERENCE_DIR` to change it), which CI
 * uploads from the Linux and Windows jobs. Nobody listens: the numbers are the evidence.
 */
object ReferenceRender {
    /** A stretch of the render that must be heard, [fromMs]–[toMs]. */
    data class Span(val label: String, val fromMs: Long, val toMs: Long)

    data class Report(val flow: String, val file: File, val streams: List<String>, val metrics: AudioMetrics, val targetLufs: Double?,
        val findings: List<AudioFinding>, val heard: List<Pair<Span, Double>>, val floorDb: Double) {
        val gaps: List<Span> get() = heard.filter { it.second <= floorDb }.map { it.first }
    }

    val dir: File get() = File(System.getenv("AUTOFLOW_REFERENCE_DIR") ?: buildPath("build/reference-renders"))

    /** Measures [file], judges it, writes the report and the copy, and fails the test on a finding or a silent span. */
    fun check(flow: String, file: File, targetLufs: Double?, spans: List<Span>, floorDb: Double = -45.0): Report {
        val config = AudioCheckConfig()
        val work = Files.createTempDirectory("af-reference").toFile()
        val metrics = try {
            val r = runBlocking { AudioMeasure(RealMedia.tools, RealMedia.ffmpeg!!, JvmFs()).measure(file.absolutePath, work.absolutePath, 300_000, config) }
            assertIs<AudioMeasure.Result.Measured>(r, "$flow: $r").metrics
        } finally { work.deleteRecursively() }
        val findings = AudioCheck.findings(metrics, config, AudioSubject.MIX, targetLufs = targetLufs ?: AudioCheck.DEFAULT_TARGET_LUFS)
            .filter { targetLufs != null || it.kind != AudioFindingKind.QUIETER && it.kind != AudioFindingKind.LOUDER }
        val heard = spans.map { it to RealMedia.volume(file, it.fromMs, it.toMs).second }
        val report = Report(flow, file, RealMedia.streams(file), metrics, targetLufs, findings, heard, floorDb)
        write(report)
        assertEquals(emptyList(), findings, "$flow: AudioCheck findings ${report.metrics}")
        assertTrue(report.gaps.isEmpty(), "$flow: nothing heard in ${report.gaps} ($heard)")
        assertTrue(spans.isNotEmpty(), "$flow: no span to cover")
        return report
    }

    private fun write(r: Report) {
        val out = dir.apply { mkdirs() }
        val ext = r.file.name.substringAfterLast('.', "bin")
        r.file.copyTo(File(out, "${r.flow}.$ext"), overwrite = true)
        val m = r.metrics
        fun n(v: Double?) = v?.let { "%.2f".format(java.util.Locale.ROOT, it) } ?: "null"
        fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        File(out, "${r.flow}.json").writeText(buildString {
            append("{\"flow\":${q(r.flow)},\"file\":${q("${r.flow}.$ext")},\"streams\":[${r.streams.joinToString(",") { q(it) }}],")
            append("\"durationSec\":${n(m.durationSec)},\"lufs\":${n(m.lufs)},\"truePeakDb\":${n(m.truePeakDb)},\"lra\":${n(m.lra)},")
            append("\"clippedRuns\":${m.clippedRuns},\"targetLufs\":${n(r.targetLufs)},")
            append("\"findings\":[${r.findings.joinToString(",") { q(it.kind.name + (it.value?.let { v -> " " + n(v) } ?: "")) }}],")
            append("\"coverage\":{\"spans\":${r.heard.size},\"heard\":${r.heard.size - r.gaps.size},\"floorDb\":${n(r.floorDb)},")
            append("\"lines\":[${r.heard.joinToString(",") { (s, db) -> "{\"label\":${q(s.label)},\"fromMs\":${s.fromMs},\"toMs\":${s.toMs},\"meanDb\":${n(db)}}" }}]}}")
            append('\n')
        })
        File(out, "${r.flow}.md").writeText(buildString {
            appendLine("## ${r.flow}")
            appendLine()
            appendLine("| File | Streams | Length | Loudness | Target | True peak | Clipped runs | Findings | Coverage |")
            appendLine("|---|---|---|---|---|---|---|---|---|")
            appendLine("| `${r.flow}.$ext` | ${r.streams.joinToString(" · ")} | ${n(m.durationSec)} s | ${n(m.lufs)} LUFS | " +
                "${r.targetLufs?.let { "${n(it)} ± 1 LU" } ?: "none (kept as made)"} | ${n(m.truePeakDb)} dBTP | ${m.clippedRuns} | " +
                "${r.findings.ifEmpty { null }?.joinToString { it.kind.name } ?: "none"} | ${r.heard.size - r.gaps.size} / ${r.heard.size} heard |")
            appendLine()
            r.heard.forEach { (s, db) -> appendLine("- ${s.label} (${s.fromMs}–${s.toMs} ms): ${n(db)} dB") }
        })
    }
}
