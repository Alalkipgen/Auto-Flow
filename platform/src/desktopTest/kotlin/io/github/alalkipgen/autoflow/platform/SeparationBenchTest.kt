package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.ondevice.HeardLine
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSeparation
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSpeech
import io.github.alalkipgen.autoflow.core.ondevice.SeparationWindows
import io.github.alalkipgen.autoflow.core.recap.Srt
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * G-SEP (Phase 15 F3d-2; criteria in `docs/perf/separation.md`, fixed before the run). No key, no request. Skipped unless
 * AUTOFLOW_ON_DEVICE_MODELS (Spleeter + SenseVoice), AUTOFLOW_WATCH_FILM and AUTOFLOW_WATCH_SRT (Tears of Steel) are set;
 * the live workflow's `sep-bench` suite sets them. The film's first 600 s, decoded as the app decodes it, go through
 * `SherpaSeparation` window by window (2 threads); then words left, loudness where nobody speaks, clipping, the runner's
 * time, and 45 min (the 10 min looped) in one run. Output `platform/build/sep-bench/`: `sep-bench.md`, `run.json`, both
 * transcripts and three 60 s listening samples. The verdict is the report's; the test fails only if the bench cannot run.
 */
class SeparationBenchTest {
    @Test
    fun separationBench() {
        val env = listOf("AUTOFLOW_ON_DEVICE_MODELS", "AUTOFLOW_WATCH_FILM", "AUTOFLOW_WATCH_SRT").associateWith { System.getenv(it)?.let(::File) }
        if (env.values.any { it?.exists() != true }) { println("SeparationBench skipped (set ${env.keys.joinToString()})"); return }
        val models = env.getValue("AUTOFLOW_ON_DEVICE_MODELS")!!
        val out = File("build/sep-bench").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val original = File(out, "original.f32")
        ff("-nostdin", "-y", "-i", env.getValue("AUTOFLOW_WATCH_FILM")!!.path, "-t", "$SECONDS", "-vn", "-ac", "2", "-ar", "$RATE", "-f", "f32le", original.path)
        val music = File(out, "music.f32")
        val voice = File(out, "voice.f32")
        val sep = SherpaSeparation.open(File(models, "vocals.int8.onnx"), File(models, "accompaniment.int8.onnx"), threads = 2)
        val report = Raw(original).use { src ->
            var t0 = System.nanoTime()
            var bad = 0L
            music.outputStream().buffered(1 shl 20).use { m -> voice.outputStream().buffered(1 shl 20).use { v ->
                runBlocking {
                    SeparationWindows.run(sep, src.frames, src::read, { s ->
                        bad += (s.musicLeft.asSequence() + s.musicRight.asSequence()).count { !it.isFinite() }
                        writeStereo(m, s.musicLeft, s.musicRight); writeStereo(v, s.voiceLeft, s.voiceRight)
                    })
                }
            } }
            val wall10 = (System.nanoTime() - t0) / 1_000_000
            val rss10 = OnDeviceAsrBenchTest.peakRssKb()
            // 5: 45 min in one run, read round the 10 min; the stems are counted, not kept.
            val long = 45L * 60 * RATE
            var got = 0L
            t0 = System.nanoTime()
            runBlocking { SeparationWindows.run(sep, long, src::loop, { s -> got += s.size }) }
            val wall45 = (System.nanoTime() - t0) / 1_000_000
            sep.close()
            // 1: words left.
            val speech = SherpaSpeech(File(models, "model.int8.onnx").path, File(models, "tokens.txt").path, File(models, "silero_vad.onnx").path)
            val heard = listOf(original, music).associateWith { f -> runBlocking { speech.transcribe(pcm16k(f), OnDeviceSpeech.RATE, "en") } }
            speech.close()
            heard.forEach { (f, lines) -> File(out, f.nameWithoutExtension + "-heard.txt").writeText(lines.joinToString("\n") { "%.1f\t%s".format(it.startMs / 1000.0, it.text) }) }
            val wordsOrig = heard.getValue(original).sumOf(::words)
            val wordsMusic = heard.getValue(music).sumOf(::words)
            // 2: loudness where nobody speaks (cues ±0.5 s; stretches ≥ 1 s).
            val totalMs = src.frames * 1000 / RATE
            val busy = Srt.parse(env.getValue("AUTOFLOW_WATCH_SRT")!!.readText()).filter { it.startMs < totalMs }.map { maxOf(0L, it.startMs - 500) to minOf(totalMs, it.endMs + 500) }.sortedBy { it.first }
            val quiet = mutableListOf<Pair<Long, Long>>()
            var at = 0L
            for ((a, b) in busy + (totalMs to totalMs)) { if (a - at >= 1000) quiet += at to a; at = maxOf(at, b) }
            val lufs = listOf(original, music).associateWith { f -> loudness(Raw(f).use { it.select(quiet, File(out, "quiet.f32")) }) }
            // 3: clipping.
            val clipsOrig = Raw(original).use(Raw::clips)
            val clipsMusic = Raw(music).use(Raw::clips)
            samples(out, original, music, voice)
            val lu = Math.round((lufs.getValue(music) - lufs.getValue(original)) * 10) / 10.0
            val pass = mapOf(
                "1" to (wordsMusic * 100 <= wordsOrig * 5), "2" to (abs(lu) <= 1.0), "3" to (clipsMusic <= clipsOrig),
                "5" to (got == long && bad == 0L),
            )
            buildJsonObject {
                put("engine", "sherpa-onnx ${SherpaSpeech.engineVersion()} C API, Spleeter 2-stem int8, 2 threads")
                put("cores", Runtime.getRuntime().availableProcessors()); put("frames", src.frames)
                putJsonObject("words") { put("original", wordsOrig); put("music", wordsMusic); put("pass", pass.getValue("1")) }
                putJsonObject("loudness") {
                    put("stretches", quiet.size); put("quietMs", quiet.sumOf { it.second - it.first })
                    put("originalLufs", lufs.getValue(original)); put("musicLufs", lufs.getValue(music)); put("lu", lu); put("pass", pass.getValue("2"))
                }
                putJsonObject("clipping") { put("original", clipsOrig); put("music", clipsMusic); put("nonFiniteMusic", bad); put("pass", pass.getValue("3")) }
                putJsonObject("speed") { put("audioMs", totalMs); put("wallMs", wall10); put("phone", "PHONE_PENDING") }
                putJsonObject("length") {
                    put("audioMs", long * 1000 / RATE); put("frames", got); put("wallMs", wall45); put("pass", pass.getValue("5"))
                    rss10?.let { put("peakRssKbAfter10Min", it) }; OnDeviceAsrBenchTest.peakRssKb()?.let { put("peakRssKbAfter45Min", it) }
                    put("maxHeapMb", Runtime.getRuntime().maxMemory() / 1_000_000)
                }
                put("verdict", if (pass.values.all { it }) "PASS (4 PHONE_PENDING)" else "FAIL")
            }
        }
        File(out, "run.json").writeText(Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), report))
        File(out, "sep-bench.md").writeText(markdown(report))
        listOf(original, music, voice, File(out, "quiet.f32")).forEach(File::delete)
        println("SeparationBench: " + File(out, "sep-bench.md").readText())
        assertTrue("verdict" in report)
    }

    /** Interleaved stereo float (f32le) on disk, read a window at a time. */
    private class Raw(file: File) : AutoCloseable {
        private val ch = RandomAccessFile(file, "r").channel
        val frames = ch.size() / 8

        fun read(from: Long, count: Int): Pair<FloatArray, FloatArray> {
            val b = ByteBuffer.allocate(count * 8).order(ByteOrder.LITTLE_ENDIAN)
            while (b.hasRemaining()) check(ch.read(b, from * 8 + b.position()) > 0) { "short read at $from" }
            b.flip()
            val l = FloatArray(count)
            val r = FloatArray(count)
            for (i in 0 until count) { l[i] = b.float; r[i] = b.float }
            return l to r
        }

        /** As [read], round and round the file. */
        fun loop(from: Long, count: Int): Pair<FloatArray, FloatArray> {
            val l = FloatArray(count)
            val r = FloatArray(count)
            var done = 0
            while (done < count) {
                val f = (from + done) % frames
                val n = minOf((count - done).toLong(), frames - f).toInt()
                val (a, c) = read(f, n)
                a.copyInto(l, done); c.copyInto(r, done); done += n
            }
            return l to r
        }

        /** The stretches ([ms] from … to) one after another into [to]. */
        fun select(ms: List<Pair<Long, Long>>, to: File): File {
            to.outputStream().buffered(1 shl 20).use { o -> for ((a, b) in ms) chunks(a * RATE / 1000, b * RATE / 1000) { l, r -> writeStereo(o, l, r) } }
            return to
        }

        fun clips(): Long { var n = 0L; chunks(0, frames) { l, r -> n += l.count { abs(it) >= 1f } + r.count { abs(it) >= 1f } }; return n }

        private fun chunks(from: Long, to: Long, f: (FloatArray, FloatArray) -> Unit) {
            var at = from
            while (at < to) { val n = minOf(to - at, 1L shl 20).toInt(); val (l, r) = read(at, n); f(l, r); at += n }
        }

        override fun close() = ch.close()
    }

    private companion object {
        const val SECONDS = 600
        const val RATE = OnDeviceSeparation.SAMPLE_RATE
        val LATIN = Regex("[\\p{IsLatin}\\p{Nd}][\\p{IsLatin}\\p{Nd}']*")
        val CJK = Regex("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]")

        /** Latin words and numbers, plus one per CJK, kana or Hangul character (criterion 1). */
        fun words(line: HeardLine) = LATIN.findAll(line.text).count() + CJK.findAll(line.text).count()

        fun writeStereo(o: OutputStream, l: FloatArray, r: FloatArray) {
            val b = ByteBuffer.allocate(l.size * 8).order(ByteOrder.LITTLE_ENDIAN)
            for (i in l.indices) { b.putFloat(l[i]); b.putFloat(r[i]) }
            o.write(b.array())
        }

        fun ff(vararg args: String): String {
            val p = ProcessBuilder(listOf(OnDeviceOcrBenchTest.ffmpeg, "-hide_banner") + args).redirectErrorStream(true).start()
            val text = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0) { "ffmpeg failed: ${text.takeLast(1500)}" }
            return text
        }

        fun raw(f: File) = arrayOf("-f", "f32le", "-ar", "$RATE", "-ac", "2", "-i", f.path)

        /** A stem mixed down to 16 kHz mono as the app mixes a film down for speech. */
        fun pcm16k(f: File): ShortArray {
            val pcm = File(f.path + ".pcm")
            ff("-nostdin", "-y", *raw(f), "-ac", "1", "-ar", "${OnDeviceSpeech.RATE}", "-f", "s16le", pcm.path)
            val b = ByteBuffer.wrap(pcm.readBytes().also { pcm.delete() }).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            return ShortArray(b.remaining()).also { b.get(it) }
        }

        /** EBU R128 integrated loudness (LUFS) by ffmpeg's `ebur128`. */
        fun loudness(f: File): Double = ff("-nostdin", *raw(f), "-af", "ebur128", "-f", "null", "-")
            .let { t -> Regex("""I:\s+(-?[\d.]+|-inf) LUFS""").findAll(t).last().groupValues[1] }.toDoubleOrNull() ?: Double.NEGATIVE_INFINITY

        /** 60 s (0:20 – 1:20, music and speech) of each, for listening. */
        fun samples(out: File, vararg fs: File) = fs.forEach { f ->
            runCatching { ff("-nostdin", "-y", "-ss", "20", "-t", "60", *raw(f), "-c:a", "aac", "-b:a", "160k", File(out, f.nameWithoutExtension + "-0m20.m4a").path) }
        }

        fun markdown(r: JsonObject): String {
            fun o(k: String) = r.getValue(k) as JsonObject
            fun JsonObject.v(k: String) = getValue(k).toString().trim('"')
            fun ok(o: JsonObject) = if (o.v("pass") == "true") "PASS" else "FAIL"
            val w = o("words"); val l = o("loudness"); val c = o("clipping"); val s = o("speed"); val n = o("length")
            return """
                |# G-SEP run — ${r.v("engine")}, ${r.v("cores")} cores
                |
                || # | Criterion | Measured | Verdict |
                ||---|---|---|---|
                || 1 | words left ≤ 5 % | music ${w.v("music")} / original ${w.v("original")} | ${ok(w)} |
                || 2 | loudness ±1 LU (${l.v("stretches")} stretches, ${l.v("quietMs")} ms) | music ${l.v("musicLufs")} vs original ${l.v("originalLufs")} LUFS (${l.v("lu")} LU) | ${ok(l)} |
                || 3 | no clipping | music ${c.v("music")} vs original ${c.v("original")} (non-finite ${c.v("nonFiniteMusic")}) | ${ok(c)} |
                || 4 | 10 min ≤ 10 min on the phone | runner ${s.v("wallMs")} ms for ${s.v("audioMs")} ms | PHONE_PENDING |
                || 5 | 45 min, one run | ${n.v("frames")} frames in ${n.v("wallMs")} ms; peak RSS ${n["peakRssKbAfter10Min"]} → ${n["peakRssKbAfter45Min"]} kB | ${ok(n)} |
                |
                |Verdict: **${r.v("verdict")}**
                |""".trimMargin()
        }
    }
}
