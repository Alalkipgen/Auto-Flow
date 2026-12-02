package io.github.alalkipgen.autoflow.ai.bench

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.ReadClip
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.edge.EdgeTtsProvider
import io.github.alalkipgen.autoflow.ai.edge.KtorEdgeSocket
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTranscribeProvider
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTtsProvider
import io.github.alalkipgen.autoflow.ai.readback.ReadBackReader
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.quality.ReadBackCompare
import io.github.alalkipgen.autoflow.core.quality.ReadBackPick
import io.github.alalkipgen.autoflow.core.recap.Lexicon
import io.github.alalkipgen.autoflow.core.recap.RpmPacer
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import java.io.File
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * G-RB live run (C-2, D-196): `live-ai.yml` suite `voice-bench` with `part = readback` (this class matches the suite's
 * test filter; nothing runs for the other parts). Each line of `docs/perf/read-back/lines.tsv` is spoken by its voice
 * (Kore = Gemini TTS, Thiha / Nilar = Edge; a seed speaks its other text), every take is read back 10 clips a request,
 * then the smart pick ([ReadBackPick], the app's `config/tools.json` settings) is read back [SMART_BATCH] clips a
 * request; [ReadBackGate] scores it. Output: `ai/build/voice-bench/read-back/read-back-gate.md`. Gemini tokens are
 * counted against AUTOFLOW_BENCH_MAX_TOKENS (≈ 15 000 expected).
 */
class ReadBackVoiceBenchLiveTest {
    @Test
    fun readBackGate() {
        val key = System.getenv("GEMINI_API_KEY")
        if (System.getProperty("autoflow.liveAi") != "true" || key.isNullOrBlank()) {
            println("ReadBackVoiceBenchLiveTest skipped (run with -PliveAi=true and GEMINI_API_KEY)")
            return
        }
        if (System.getenv("AUTOFLOW_BENCH_PART")?.trim() != "readback") { println("Read-back gate: part = readback was not picked (AUTOFLOW_BENCH_PART)"); return }
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(File("../config/models.json").readText())).value
        val rb = ToolsConfig.parse(File("../config/tools.json").readText()).readBack
        val lines = ReadBackGate.parse(File("../docs/perf/read-back/lines.tsv").readText())
        val out = File("build/voice-bench/read-back").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val cap = System.getenv("AUTOFLOW_BENCH_MAX_TOKENS")?.toLongOrNull()?.coerceAtMost(300_000) ?: 250_000
        val notes = mutableListOf<String>()
        val http = HttpClient(CIO) { engine { requestTimeout = 0 }; install(HttpTimeout) { requestTimeoutMillis = 180_000 } }
        val edgeSocket = KtorEdgeSocket()
        val gemini = GeminiTtsProvider(http, { key }, config.tts.candidates)
        val edge = EdgeTtsProvider(config.tts.edge, edgeSocket, BenchIo::mp3ToWav)
        val edgeIds = config.tts.edge.voicesFor("my").associate { it.name to it.id }
        val transcribe = GeminiTranscribeProvider(http, { key }, config.text.candidates)
        val pacer = RpmPacer(System.getenv("AUTOFLOW_BENCH_RPM")?.toIntOrNull() ?: 4)
        val compare = ReadBackCompare(rb)
        val files = mutableMapOf<Int, File>()
        var spent = 0L
        val tokens = mutableMapOf("all" to 0L, "smart" to 0L)
        val requests = mutableMapOf("all" to 0, "smart" to 0)
        val heard = mutableMapOf("all" to mutableMapOf<Int, String>(), "smart" to mutableMapOf())
        val why = lines.associate { it.n to ReadBackPick.why(it.text, it.text, it.voice == "Kore", Lexicon.EMPTY, rb) }
        runBlocking(Dispatchers.IO) {
            for (l in lines) {
                val id = edgeIds[l.voice]
                if (id == null) pacer.pace()
                val r = if (id == null) gemini.speak(l.spoken, VoiceRef(l.voice), "my") else edge.speak(l.spoken, VoiceRef(id), "my")
                if (r !is AiResult.Ok) { notes += "Line ${l.n} (${l.voice}): no take ($r)."; continue }
                files[l.n] = File(out, "${l.n}-${l.voice}.wav").apply { writeBytes(r.value) }
            }
            val picked = ReadBackPick.pick(lines.filter { it.n in files }, { "rb-${it.n}" }, { why[it.n] }, rb.samplePercent).map { it.n }.toSet()
            for ((name, ns, batch) in listOf(Triple("all", files.keys.sorted(), ReadBackReader.DEFAULT_CLIPS_PER_REQUEST), Triple("smart", files.keys.sorted().filter { it in picked }, SMART_BATCH))) {
                val est = CostEstimate.readBack(ns.map { (files.getValue(it).length() - 44) * 1000 / 48_000 to files.getValue(it).length() }, batch, config.cost)
                if (spent + est.highTokens > cap) { notes += "Did not read back '$name': the token cap ($cap) was near ($spent used)."; continue }
                pacer.pace()
                val r = ReadBackReader(transcribe, batch).read(ns.mapIndexed { k, n -> ReadClip(k + 1, files.getValue(n).readBytes()) })
                if (r !is AiResult.Ok) { notes += "Read-back '$name' failed ($r)."; spent += est.highTokens; continue }
                val used = r.value.usage?.let { (it.promptTokens ?: 0).toLong() + (it.outputTokens ?: 0) + (it.thoughtTokens ?: 0) }?.takeIf { it > 0 } ?: est.highTokens
                spent += used; tokens[name] = used; requests[name] = r.value.requests
                r.value.texts.forEach { (k, text) -> heard.getValue(name)[ns[k - 1]] = text }
                if (r.value.unresolved.isNotEmpty()) notes += "'$name': clips ${r.value.unresolved.keys.sorted().map { ns[it - 1] }} not read (${r.value.unresolved.values.first()})."
            }
            val takes = lines.filter { it.n in files }.map { l ->
                val a = heard.getValue("all")[l.n]?.let { compare.compare(l.text, it) }
                val s = heard.getValue("smart")[l.n]?.let { compare.compare(l.text, it) }
                ReadBackGate.Take(l, if (l.n in picked) why[l.n] ?: ReadBackPick.Why.SAMPLE else null, a?.finding, s?.finding, a?.cer, s?.cer)
            }
            File(out, "heard.tsv").writeText("n\tall\tsmart\n" + takes.joinToString("") { t ->
                "${t.line.n}\t${heard.getValue("all")[t.line.n].orEmpty()}\t${heard.getValue("smart")[t.line.n].orEmpty()}\n" })
            notes += "Gemini tokens: $spent of the $cap cap (TTS not counted; read-back from the answers' usage)."
            val md = ReadBackGate.markdown(takes, tokens.getValue("all"), tokens.getValue("smart"), requests.getValue("all"), requests.getValue("smart"),
                SMART_BATCH, LocalDate.now().toString(), notes)
            File(out, "read-back-gate.md").writeText(md)
            println(md)
        }
        http.close(); edgeSocket.close()
        assertTrue(heard.getValue("all").isNotEmpty(), "nothing was read back: " + notes.joinToString(" "))
    }

    companion object {
        /** Clips a request for the smart pick: the batch C-2 would ship (`readBack.clipsPerRequest`) if G-RB passes. */
        const val SMART_BATCH = 30
    }
}
