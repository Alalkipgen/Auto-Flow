package io.github.alalkipgen.autoflow.desktop

import io.github.alalkipgen.autoflow.core.link.LinkUrls
import io.github.alalkipgen.autoflow.platform.AppDirs
import io.github.alalkipgen.autoflow.platform.DesktopToolLocator
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.platform.JvmModelFiles
import io.github.alalkipgen.autoflow.platform.desktop
import io.github.alalkipgen.autoflow.platform.link.QjsProgram
import io.github.alalkipgen.autoflow.platform.link.RangedDownloader
import io.github.alalkipgen.autoflow.platform.link.SiteLinkLookup
import io.github.alalkipgen.autoflow.ui.link.LinkImport
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import java.io.File
import kotlinx.coroutines.runBlocking

/**
 * The link import gate (docs/specs/link-import.md, Gate): every link in the list goes through link import the way the
 * app does it — looked up signed out, downloaded, merged, probed — then the file is deleted. The report is a Markdown
 * table with the pass count per site; the exit code is 0 when the run finished (the bar is read from the report), 2 on
 * a usage error. `AUTOFLOW_QJS` may name a `qjs` to use instead of the fetched one.
 */
object LinkGate {
    const val FLAG = "--link-gate"

    fun run(args: List<String>): Int {
        val list = args.getOrNull(0)?.let(::File)?.takeIf { it.isFile } ?: return usage()
        val report = File(args.getOrNull(1) ?: "link-gate-report.md")
        val qjs = System.getenv("AUTOFLOW_QJS")?.let(::File)
        val root = AppDirs.desktop().root
        val work = File(System.getProperty("java.io.tmpdir"), "autoflow-link-gate").apply { mkdirs() }
        val fs = JvmFs()
        val lookup = SiteLinkLookup(qjs = { qjs ?: QjsProgram.desktop(root, JvmModelFiles()) }, workDir = work)
        val media = MediaTools(SettingsStore(fs, File(work, "settings.json").path), DesktopToolLocator(fs), DesktopToolRunner())
        if (media.ffmpeg() == null) System.err.println("no ffmpeg on PATH: split picture and sound cannot be merged")
        val import = LinkImport(lookup, RangedDownloader(), fs, media, File(work, "downloads").path)
        val rows = list.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { line ->
            val url = line.substringBefore(' ')
            val note = line.substringAfter(' ', "").trim()
            val row = runBlocking { one(import, url, note) }
            println("${if (row.pass) "PASS" else "FAIL"} ${row.site} ${row.url} — ${row.result}")
            row
        }
        report.writeText(markdown(rows))
        println("Report: ${report.path}")
        return 0
    }

    /** One link the app's way: look up (at most 20 s), download, merge, probe; then the file is deleted. */
    private suspend fun one(import: LinkImport, url: String, note: String): Row {
        val started = System.currentTimeMillis()
        val look = import.look(url)
        val lookMs = System.currentTimeMillis() - started
        val site = LinkUrls.classify(url)?.site?.name ?: "-"
        if (look !is LinkImport.Look.Found) {
            val f = look as LinkImport.Look.Failed
            return Row(url, note, site, false, "${f.reason} ${f.detail}".trim(), lookMs)
        }
        val c = look.found.choice
        val what = "${c.offer.height?.let { "${it}p" } ?: "?"} ${c.offer.videoCodec ?: "?"}" + (c.offer.sound?.let { " + ${c.offer.audioCodec ?: "?"}" } ?: "") +
            " → .${c.container}, " + (c.bytes?.let { "%.1f MB".format(it / 1e6) } ?: "size ?") + (look.found.durationMs?.let { ", %d s".format(it / 1000) } ?: "")
        val t = System.currentTimeMillis()
        val got = import.download(look) { _, _ -> }
        val ms = System.currentTimeMillis() - t
        return when (got) {
            is LinkImport.Fetched.Failed -> Row(url, note, site, false, "$what; download: ${got.reason} ${got.detail}".trim(), lookMs, ms)
            is LinkImport.Fetched.Ok -> {
                val bytes = File(got.path).length()
                File(got.path).delete()
                val speed = if (ms > 0) bytes * 1000 / ms else Long.MAX_VALUE
                val slow = bytes > 50_000_000 && speed < 500_000
                val late = lookMs > 20_000
                val why = listOfNotNull("lookup over 20 s".takeIf { late }, "under 500 KB/s".takeIf { slow }).joinToString(", ")
                Row(url, note, site, !slow && !late, "$what; %.1f MB at %d KB/s%s".format(bytes / 1e6, speed / 1000, if (why.isEmpty()) "" else " — $why"), lookMs, ms)
            }
        }
    }

    data class Row(val url: String, val note: String, val site: String, val pass: Boolean, val result: String, val lookMs: Long, val downloadMs: Long = 0)

    fun markdown(rows: List<Row>): String = buildString {
        appendLine("# Link import gate")
        appendLine()
        appendLine("Signed out, from ${System.getProperty("os.name")} · qjs ${QjsProgram.VERSION}.")
        appendLine()
        appendLine("| Site | Passed |")
        appendLine("|---|---|")
        rows.groupBy { it.site }.forEach { (site, r) -> appendLine("| $site | ${r.count { it.pass }} / ${r.size} |") }
        appendLine()
        appendLine("| Site | Link | Note | Result | Lookup | Download |")
        appendLine("|---|---|---|---|---|---|")
        rows.forEach { r ->
            appendLine("| ${r.site} | ${r.url} | ${r.note} | ${if (r.pass) "✅" else "❌"} ${r.result.replace("|", "/")} | ${"%.1f".format(r.lookMs / 1000.0)} s | ${"%.1f".format(r.downloadMs / 1000.0)} s |")
        }
    }

    private fun usage(): Int {
        System.err.println("usage: $FLAG <links.txt> [report.md]   (one link per line, an optional note after a space; # starts a comment)")
        return 2
    }
}
