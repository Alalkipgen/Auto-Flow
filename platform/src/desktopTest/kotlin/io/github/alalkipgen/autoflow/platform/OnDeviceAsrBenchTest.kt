package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.ondevice.AsrScore
import io.github.alalkipgen.autoflow.core.ondevice.HeardLine
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSpeech
import io.github.alalkipgen.autoflow.core.ondevice.VadTuning
import io.github.alalkipgen.autoflow.core.recap.Srt
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The on-device speech gate, the on-device half (criteria in `docs/perf/on-device-asr.md`, fixed before the run). No key, no
 * request. Skipped unless AUTOFLOW_ASR_CLIPS (from `tools/asr-bench-clips.py`) and AUTOFLOW_ON_DEVICE_MODELS are set;
 * the live workflow's `asr-bench` suite sets them, then `:ai` `AsrBenchLiveTest` adds Gemini and judges. Per clip:
 * the text and whether a line starts within ±300 ms of the clip's speech start (`onsetMs`, by loudness). With
 * AUTOFLOW_WATCH_FILM + AUTOFLOW_WATCH_SRT (Tears of Steel): the 10-min speed, six passes (60 min of sound) with one
 * engine for the crash / memory check, and — information only — the film's 0.5 s-timed cues. With AUTOFLOW_ASR_MUSIC
 * (a music file without singing): 2 min of silence then 2 min of it (looped when shorter); any text heard is a fault. Output:
 * `platform/build/asr-bench/`.
 */
class OnDeviceAsrBenchTest {
    @Test
    fun onDeviceAsrBench() {
        val clips = System.getenv("AUTOFLOW_ASR_CLIPS")?.let(::File)?.takeIf { it.isDirectory }
        val models = System.getenv("AUTOFLOW_ON_DEVICE_MODELS")?.let(::File)?.takeIf { it.isDirectory }
        if (clips == null || models == null) { println("OnDeviceAsrBench skipped (set AUTOFLOW_ASR_CLIPS and AUTOFLOW_ON_DEVICE_MODELS)"); return }
        val out = File("build/asr-bench").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val (speech, kind, id) = benchSpeech(models)
        // AUTOFLOW_ASR_LANGS (e.g. "en"): the languages run.
        val only = System.getenv("AUTOFLOW_ASR_LANGS")?.split(',')?.map(String::trim)?.toSet()
        val refs = Json.parseToJsonElement(File(clips, "refs.json").readText()).let { it as kotlinx.serialization.json.JsonArray }.map { it.jsonObject }
            .filter { only == null || it.str("lang") in only }
        val report = buildJsonObject {
            put("engine", "sherpa-onnx ${SherpaSpeech.engineVersion()}")
            put("model", id)
            put("threads", SherpaSpeech.defaultThreads())
            put("cores", Runtime.getRuntime().availableProcessors())
            put("tuning", VadTuning().forKind(kind).toString())
            val counts = linkedMapOf<String, Pair<AsrScore.Count, AsrScore.Count>>()
            val timed = linkedMapOf<String, Pair<Int, Int>>() // lang → (hits, clips with a speech start)
            putJsonArray("clips") {
                for (r in refs) {
                    val lang = r.str("lang")
                    val samples = SherpaSpeechTest.wav16k(File(clips, r.str("file")))
                    val t0 = System.nanoTime()
                    val lines = runBlocking { speech.transcribe(samples, OnDeviceSpeech.RATE, lang) }
                    val ms = (System.nanoTime() - t0) / 1_000_000
                    val hyp = lines.joinToString(" ") { it.text }
                    val raw = AsrScore.count(r.str("text"), hyp, lang)
                    val free = AsrScore.count(r.str("text"), hyp, lang, numberFree = true)
                    counts[lang] = (counts[lang]?.let { it.first + raw to it.second + free }) ?: (raw to free)
                    val onset = r["onsetMs"]?.jsonPrimitive?.longOrNull
                    val hit = onset?.let { AsrScore.cueHits(listOf(it), lines.map(HeardLine::startMs), TOLERANCE_MS) == 1 }
                    if (hit != null) timed[lang] = (timed[lang] ?: (0 to 0)).let { (h, n) -> (h + if (hit) 1 else 0) to n + 1 }
                    add(buildJsonObject {
                        put("lang", lang); put("id", r.str("id")); put("file", r.str("file")); put("ref", r.str("text")); put("hyp", hyp)
                        put("heard", lines.mapNotNull { it.lang }.distinct().joinToString(",")); put("audioMs", samples.size / 16L); put("ms", ms)
                        putJsonArray("startsMs") { lines.forEach { add(it.startMs) } }
                        onset?.let { put("onsetMs", it) }; hit?.let { put("timingHit", it) }
                    })
                }
            }
            putJsonObject("langs") {
                counts.forEach { (lang, c) ->
                    val (h, n) = timed[lang] ?: (0 to 0)
                    putJsonObject(lang) {
                        put("edits", c.first.edits); put("length", c.first.length); put("numberFreeEdits", c.second.edits); put("numberFreeLength", c.second.length)
                        put("timingHits", h); put("timingClips", n)
                    }
                    println("on-device $lang: ${pct(c.first)} raw, ${pct(c.second)} number-free; timing $h / $n within ±$TOLERANCE_MS ms")
                }
            }
            System.getenv("AUTOFLOW_ASR_MUSIC")?.let(::File)?.takeIf { it.isFile }?.let { music ->
                val tune = pcm16k(music, out, QUIET_MS).let { m -> if (m.isEmpty()) m else ShortArray(QUIET_MS.toInt() * 16) { m[it % m.size] } }
                val sound = ShortArray(QUIET_MS.toInt() * 16) + tune
                val lines = runBlocking { speech.transcribe(sound, OnDeviceSpeech.RATE, only?.singleOrNull()) }
                putJsonObject("quiet") {
                    put("audioMs", sound.size / 16L); put("lines", lines.size)
                    putJsonArray("heard") { lines.forEach { add("${it.startMs}: ${it.text}") } }
                }
                println("on-device silence + music: ${lines.size} lines${lines.joinToString("") { "\n  ${it.startMs}: ${it.text}" }}")
            }
            val film = System.getenv("AUTOFLOW_WATCH_FILM")?.let(::File)?.takeIf { it.isFile }
            val srt = System.getenv("AUTOFLOW_WATCH_SRT")?.let(::File)?.takeIf { it.isFile }
            if (film != null && srt != null) {
                val pcm = pcm16k(film, out, TIMING_MS)
                val t0 = System.nanoTime()
                val lines = runBlocking { speech.transcribe(pcm, OnDeviceSpeech.RATE, "en") }
                val wall = (System.nanoTime() - t0) / 1_000_000
                File(out, "tos-on-device.srt").writeText(Srt.write(lines.map { SrtCue(it.startMs, it.endMs, it.text) }))
                val cues = Srt.parse(srt.readText()).filter { it.startMs < TIMING_MS }
                val hits = AsrScore.cueHits(cues.map { it.startMs }, lines.map(HeardLine::startMs), TOLERANCE_MS)
                putJsonObject("film") {
                    put("audioMs", pcm.size / 16L); put("wallMs", wall); put("lines", lines.size)
                    put("refCues", cues.size); put("hits", hits); put("toleranceMs", TOLERANCE_MS)
                }
                println("on-device film (information): $hits / ${cues.size} cue starts within ±$TOLERANCE_MS ms; 10 min in $wall ms")
                val passes = (1 until PASSES).map {
                    val t = System.nanoTime()
                    runBlocking { speech.transcribe(pcm, OnDeviceSpeech.RATE, "en") }
                    (System.nanoTime() - t) / 1_000_000
                }
                putJsonObject("stability") {
                    put("passes", PASSES); put("audioMs", PASSES * (pcm.size / 16L))
                    putJsonArray("wallMs") { add(wall); passes.forEach { add(it) } }
                    peakRssKb()?.let { put("peakRssKb", it) }
                    put("maxHeapMb", Runtime.getRuntime().maxMemory() / 1_000_000)
                }
            }
        }
        speech.close()
        File(out, "on-device.json").writeText(Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), report))
        assertTrue(refs.isNotEmpty() && "langs" in report)
    }

    internal companion object {
        const val TIMING_MS = 600_000L
        const val TOLERANCE_MS = 300L
        const val PASSES = 6
        const val QUIET_MS = 120_000L

        fun JsonObject.str(k: String) = getValue(k).jsonPrimitive.content

        /** A bench's speech engine from [models]: its family (kind) and model id. */
        data class BenchSpeech(val speech: SherpaSpeech, val kind: String, val id: String)

        /**
         * AUTOFLOW_ASR_MODEL (an id in config/models.json) picks the speech model and its file names; else AUTOFLOW_ASR_KIND
         * the family of the folder's one model (SenseVoice when unset).
         */
        fun benchSpeech(models: File): BenchSpeech {
            val pinned = System.getenv("AUTOFLOW_ASR_MODEL")?.let { id ->
                (Json.parseToJsonElement(File("../config/models.json").readText()).jsonObject.getValue("onDevice").jsonObject.getValue("models") as kotlinx.serialization.json.JsonArray)
                    .map { it.jsonObject }.first { it.str("id") == id }
            }
            val kind = pinned?.get("kind")?.jsonPrimitive?.content ?: System.getenv("AUTOFLOW_ASR_KIND").orEmpty()
            val names = pinned?.let { m -> (m.getValue("files") as kotlinx.serialization.json.JsonArray).map { it.jsonObject.str("name") } }
                ?: if (kind.isEmpty()) listOf("model.int8.onnx", "tokens.txt") else models.list().orEmpty().filter { it != "silero_vad.onnx" }.sorted()
            val f = SherpaSpeech.modelFiles(kind, names)!!.map { if (it.isEmpty()) "" else File(models, it).path }
            val speech = SherpaSpeech(f[0], f[1], File(models, "silero_vad.onnx").path, VadTuning().forKind(kind), kind = kind, decoder = f[2], joiner = f[3])
            return BenchSpeech(speech, kind, pinned?.str("id") ?: kind.ifEmpty { "sense-voice" })
        }
        fun pct(c: AsrScore.Count) = "%.1f %%".format(c.rate * 100)

        /** The first [ms] of [film]'s sound as 16 kHz mono PCM (ffmpeg on PATH or AUTOFLOW_FFMPEG). */
        fun pcm16k(film: File, dir: File, ms: Long): ShortArray {
            val raw = File(dir, "tos.pcm")
            val p = ProcessBuilder(System.getenv("AUTOFLOW_FFMPEG") ?: "ffmpeg", "-hide_banner", "-nostdin", "-y", "-i", film.path,
                "-t", (ms / 1000).toString(), "-vn", "-ac", "1", "-ar", "16000", "-f", "s16le", raw.path).redirectErrorStream(true).start()
            p.inputStream.readBytes()
            check(p.waitFor(10, TimeUnit.MINUTES) && p.exitValue() == 0) { "ffmpeg could not read $film" }
            val b = raw.readBytes().also { raw.delete() }
            return ShortArray(b.size / 2) { i -> ((b[2 * i].toInt() and 0xFF) or (b[2 * i + 1].toInt() shl 8)).toShort() }
        }

        /** Linux: the process's peak resident memory (VmHWM), native engine included; null elsewhere. */
        fun peakRssKb(): Long? = runCatching {
            File("/proc/self/status").readLines().first { it.startsWith("VmHWM:") }.filter(Char::isDigit).toLong()
        }.getOrNull()
    }
}
