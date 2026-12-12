package io.github.alalkipgen.autoflow.android.selftest

import android.content.Context
import android.os.Build
import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.android.selftest.SelfTestState.Status
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.PhoneClone
import io.github.alalkipgen.autoflow.media.audio.PcmWav
import io.github.alalkipgen.autoflow.media.selftest.SelfTestReport.Companion.mb
import io.github.alalkipgen.autoflow.media.selftest.SelfTestReport.Section
import io.github.alalkipgen.autoflow.platform.AndroidToolLocator
import io.github.alalkipgen.autoflow.platform.ClonedVoice
import io.github.alalkipgen.autoflow.platform.ProcessRunner
import io.github.alalkipgen.autoflow.ui.settings.LoadedModelConfig
import java.io.File
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext

/**
 * Self-test "My voice: 10 minutes", the phone run the clone model's `phone` figures come from (docs/perf/voice-clone.md,
 * "Android opt-in"): on a phone that [PhoneClone.fits], it downloads the clone model unless it is here, takes the model's
 * own example as the reference clip and speaks the gate's lines with the APK's program and the short settings, one take
 * at a time, until 10 minutes of speech are made or three takes failed. Each take is timed, and the program's peak
 * memory (VmHWM) is read while it runs. The report ends with the `phone` line for config/models.json.
 */
class CloneTenMinutes(private val context: Context, private val onProgress: (String, Int?) -> Unit) {
    @Volatile private var cancelRequested = false
    @Volatile private var active: Job? = null
    private val work = File(context.cacheDir, "selftest-clone")

    /** The report and the first take, kept after the run (Android/data/<app>/files/selftest-clone). */
    private val publicDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "selftest-clone")

    fun cancel() {
        cancelRequested = true
        active?.cancel()
    }

    /** Runs the whole check and returns the report (also saved as `clone-10min.md`). */
    suspend fun run(): String = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        val startedAt = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z", Locale.ROOT))
        val checks = mutableListOf<Pair<String, String>>()
        val takes = mutableListOf<CloneTake>()
        val notes = mutableListOf("At the start: battery ${DeviceInfo.battery(context)}, thermal ${DeviceInfo.thermal(context)}")
        work.deleteRecursively()
        work.mkdirs()
        publicDir.mkdirs()
        val stop = prepare(checks) ?: speakAll(checks, takes)
        if (cancelRequested) notes += "Cancelled by the user"
        notes += "At the end: battery ${DeviceInfo.battery(context)}, thermal ${DeviceInfo.thermal(context)}"
        val result = CloneRun("${Build.MANUFACTURER} ${Build.MODEL}", startedAt, System.currentTimeMillis() - t0,
            listOf(DeviceInfo.device(context), DeviceInfo.app(context)), checks, takes, stop, notes)
        val md = result.markdown()
        runCatching { File(publicDir, REPORT).writeText(md) }
        work.deleteRecursively()
        md
    }

    private var voice: ClonedVoice? = null

    /** Checks the phone, the program and the model, and makes the voice; the reason it cannot run, or null. */
    private suspend fun prepare(checks: MutableList<Pair<String, String>>): String? {
        fun mark(label: String, ok: Boolean, detail: String): String? {
            checks += label to (if (ok) "yes — " else "NO — ") + detail
            SelfTestState.step(label, if (ok) Status.OK else Status.FAILED, detail)
            return if (ok) null else "$label: $detail"
        }
        val meminfo = runCatching { File("/proc/meminfo").readText() }.getOrDefault("")
        val cpuinfo = runCatching { File("/proc/cpuinfo").readText() }.getOrDefault("")
        val memMb = Regex("""MemTotal:\s+(\d+)""").find(meminfo)?.groupValues?.get(1)?.toLong()?.div(1024)
        val cores = cpuinfo.lineSequence().filter { it.trimStart().startsWith("Features") }.toList()
        mark("Phone fits", PhoneClone.fits(meminfo, cpuinfo),
            "MemTotal ${memMb ?: "?"} MB (needs ${PhoneClone.MIN_RAM_MB}), dot product on ${cores.count { "asimddp" in it }} of ${cores.size} cores")?.let { return it }
        val program = File(context.applicationInfo.nativeLibraryDir, PhoneClone.PROGRAM)
        mark("Program", program.isFile, if (program.isFile) "${program.name}, ${mb(program.length())}" else "${program.name} is not in this APK")?.let { return it }
        val koin = GlobalContext.getOrNull()
        val clone = koin?.getOrNull<LoadedModelConfig>()?.text?.let { (ModelConfig.parse(it) as? AiResult.Ok)?.value }?.onDevice?.forTask(OnDeviceModel.CLONE)
        val store = koin?.getOrNull<OnDeviceModelStore>()
        if (clone == null || store == null) return mark("Clone model", false, "not in the model config, or the app's wiring failed")
        mark("Clone model", true, "${clone.name}, ${mb(clone.bytes)}")
        if (!store.ready(listOf(clone))) {
            SelfTestState.step("Download", Status.RUNNING)
            val t = System.currentTimeMillis()
            val r = cancellable {
                store.fetch(clone) { done, total -> onProgress("Downloading ${clone.name}: ${done shr 20} of ${total shr 20} MB", (done * 100 / total.coerceAtLeast(1)).toInt()) }
            } ?: return "Cancelled during the download"
            mark("Download", r == ModelFetch.Done, if (r == ModelFetch.Done) "took ${minutes(System.currentTimeMillis() - t)}" else "$r")?.let { return it }
        }
        val sample = cancellable { store.sample(clone) } ?: return if (cancelRequested) "Cancelled" else mark("Reference clip", false, "the model's example could not be fetched")
        mark("Reference clip", true, "the model's example, ${clipSec(File(sample))}")
        val clip = File(work, "example.wav")
        val ffmpeg = AndroidToolLocator(context.applicationInfo.nativeLibraryDir).findFfmpeg()
        val made = ffmpeg != null && (ProcessRunner.run(listOf(ffmpeg, "-nostdin", "-loglevel", "error", "-y", "-i", sample, "-ac", "1", "-ar", "16000",
            "-c:a", "pcm_s16le", clip.path), work, 60_000L) as? ProcessRunner.Exec.Done)?.exitCode == 0 && clip.isFile
        if (!made) File(sample).copyTo(clip, overwrite = true)
        voice = ClonedVoice.forPhone(store, clone, program, clip)
        return mark("Voice", voice != null, if (made) "16 kHz mono, as My voice keeps it" else "the example as it is (ffmpeg could not convert it)")
    }

    /** Speaks the gate's [lines] in turn until [TARGET_SEC] of speech or [MAX_FAILED] failed takes; the reason it stopped early, or null. */
    private suspend fun speakAll(checks: MutableList<Pair<String, String>>, takes: MutableList<CloneTake>): String? {
        val v = voice ?: return "no voice"
        val lines = lines(context.assets)
        checks += "Lines" to "${lines.size} (the gate's: Voice Bench sentences + TTS lines)"
        SelfTestState.step("Speak 10 minutes", Status.RUNNING)
        var i = 0
        while (takes.sumOf { if (it.problem == null) it.speechSec else 0.0 } < TARGET_SEC && takes.count { it.problem != null } < MAX_FAILED) {
            val text = lines[i++ % lines.size]
            var peak: Int? = null
            val t = System.nanoTime()
            val audio = cancellable {
                coroutineScope {
                    val watch = launch { while (isActive) { programPeakMb()?.let { peak = maxOf(peak ?: 0, it) }; delay(POLL_MS) } }
                    try {
                        Result.success(v.speak(text, 1.0))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    } finally {
                        watch.cancel()
                    }
                }
            } ?: return "Cancelled after ${takes.size} takes"
            val took = (System.nanoTime() - t) / 1e9
            val take = audio.fold({ CloneTake(text.length, it.samples.size.toDouble() / it.rate, took, peak) }, { CloneTake(text.length, 0.0, took, peak, it.message ?: "${it::class.simpleName}") })
            if (takes.isEmpty()) audio.getOrNull()?.let { a -> runCatching { File(publicDir, FIRST_TAKE).writeBytes(PcmWav.encode(a.rate, a.samples)) } }
            takes += take
            val made = takes.sumOf { if (it.problem == null) it.speechSec else 0.0 }
            onProgress("My voice: ${"%.1f".format(Locale.ROOT, made / 60)} of 10 min, take ${takes.size}", (made * 100 / TARGET_SEC).toInt().coerceAtMost(100))
            SelfTestState.step("Speak 10 minutes", Status.RUNNING, "${takes.size} takes, ${"%.0f".format(Locale.ROOT, made)} s")
        }
        SelfTestState.step("Speak 10 minutes", if (takes.all { it.problem == null }) Status.OK else Status.FAILED, "${takes.size} takes")
        return null
    }

    /** Runs [block] as a child job that [cancel] can stop; null when cancelled. */
    private suspend fun <T> cancellable(block: suspend () -> T): T? = coroutineScope {
        if (cancelRequested) return@coroutineScope null
        val job = async { block() }
        active = job
        try {
            job.await()
        } catch (e: CancellationException) {
            if (!cancelRequested) throw e
            null
        } finally {
            active = null
        }
    }

    companion object {
        const val REPORT = "clone-10min.md"
        const val FIRST_TAKE = "first-take.wav"
        const val TARGET_SEC = 600.0
        const val MAX_FAILED = 3
        private const val POLL_MS = 250L

        /** The gate's lines (tools/voice-clone-takes.py), from the APK's assets `voice-bench/`. */
        fun lines(assets: android.content.res.AssetManager): List<String> =
            listOf("sentences.my.txt", "tts-lines.my.txt").flatMap { name -> lines(runCatching { assets.open("voice-bench/$name").bufferedReader().readText() }.getOrDefault("")) }
                .ifEmpty { listOf(FALLBACK) }

        internal fun lines(text: String): List<String> = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }

        private const val FALLBACK = "ဦးအောင်ကျော်မိုးက မနက်ဖြန် ရန်ကုန်ကို ပြန်လာမယ်လို့ ပြောပါတယ်။"

        /** The highest VmHWM of the app's running [PhoneClone.PROGRAM] processes, in MB; null when none runs. */
        private fun programPeakMb(): Int? = File("/proc").listFiles { f -> f.name.all(Char::isDigit) }.orEmpty().mapNotNull { p ->
            val cmd = runCatching { File(p, "cmdline").readText() }.getOrNull()
            if (cmd == null || PhoneClone.PROGRAM !in cmd) null else runCatching { vmHwmMb(File(p, "status").readText()) }.getOrNull()
        }.maxOrNull()

        /** `VmHWM:  4021340 kB` of a `/proc/<pid>/status` → 3927 (MB). */
        internal fun vmHwmMb(status: String): Int? = Regex("""VmHWM:\s+(\d+)\s*kB""").find(status)?.groupValues?.get(1)?.toLongOrNull()?.let { (it / 1024).toInt() }

        private fun clipSec(f: File): String = PcmWav.parse(f.readBytes())?.let { "%.1f s at %d Hz".format(Locale.ROOT, it.samples.size.toDouble() / it.rate, it.rate) } ?: "unreadable"

        internal fun minutes(ms: Long): String = (ms / 60_000).let { m -> if (m >= 60) "${m / 60} h ${m % 60} min" else if (m > 0) "$m min" else "${ms / 1000} s" }
    }
}

/** One take: its letters, the speech it made, the time it took and the program's peak memory while it ran. */
data class CloneTake(val letters: Int, val speechSec: Double, val tookSec: Double, val peakMb: Int?, val problem: String? = null)

/** The 10-minute run's outcome and its report; [stop] is why it ended before the takes, or early. */
internal data class CloneRun(
    val device: String,
    val startedAt: String,
    val totalMs: Long,
    val sections: List<Section>,
    val checks: List<Pair<String, String>>,
    val takes: List<CloneTake>,
    val stop: String?,
    val notes: List<String>,
) {
    val speechSec: Double get() = takes.filter { it.problem == null }.sumOf { it.speechSec }
    val failed: Int get() = takes.count { it.problem != null }

    /** As the gate counts it: every take's time over the speech made, × 10. */
    val minutesPer10Min: Double? get() = if (speechSec > 0) Math.round(takes.sumOf { it.tookSec } / speechSec * 100) / 10.0 else null
    val peakMb: Int? get() = takes.mapNotNull { it.peakMb }.maxOrNull()
    val passed: Boolean get() = stop == null && failed == 0 && speechSec >= CloneTenMinutes.TARGET_SEC && peakMb != null

    fun verdict(): String = when {
        passed -> "PASSED"
        failed > 0 -> "FAILED ($failed take${if (failed == 1) "" else "s"} failed)"
        takes.isEmpty() -> "NOT RUN (${stop ?: "no takes"})"
        else -> "INCOMPLETE (${stop ?: "no peak memory read"})"
    }

    /** The clone model's `phone` figures for config/models.json, once the run passed. */
    fun phoneLine(): String? = if (!passed) null else
        """"phone": { "device": "${device.replace("\"", "'")}", "minutesPer10Min": $minutesPer10Min, "peakRamMb": $peakMb }"""

    fun markdown(): String = buildString {
        appendLine("# Auto Flow self-test, My voice 10 minutes: ${verdict()}")
        appendLine("Started $startedAt, took ${CloneTenMinutes.minutes(totalMs)}.")
        for (s in sections + Section("Checks", checks)) {
            appendLine()
            appendLine("## ${s.title}")
            for ((k, v) in s.rows) appendLine("- $k: $v")
        }
        appendLine()
        appendLine("## Result")
        appendLine("- Speech made: ${"%.1f".format(Locale.ROOT, speechSec)} s of ${CloneTenMinutes.TARGET_SEC.toInt()} s")
        appendLine("- Takes: ${takes.size}, failed $failed")
        appendLine("- Minutes per 10 minutes of speech: ${minutesPer10Min ?: "—"}")
        appendLine("- Program peak memory (VmHWM): ${peakMb?.let { "$it MB" } ?: "—"}")
        phoneLine()?.let {
            appendLine()
            appendLine("## For config/models.json (the clone model)")
            appendLine("```json")
            appendLine(it)
            appendLine("```")
        }
        if (takes.isNotEmpty()) {
            appendLine()
            appendLine("## Takes")
            appendLine("| # | Letters | Speech | Took | Peak | Problem |")
            appendLine("|---|---|---|---|---|---|")
            takes.forEachIndexed { i, t ->
                appendLine("| ${i + 1} | ${t.letters} | ${"%.1f".format(Locale.ROOT, t.speechSec)} s | ${"%.0f".format(Locale.ROOT, t.tookSec)} s | " +
                    "${t.peakMb?.let { "$it MB" } ?: "—"} | ${t.problem?.replace("|", "/")?.take(160) ?: ""} |")
            }
        }
        appendLine()
        appendLine("## Notes")
        notes.forEach { appendLine("- $it") }
    }
}
