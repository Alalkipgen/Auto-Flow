package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSpeech
import io.github.alalkipgen.autoflow.core.quality.ReadBackCompare
import io.github.alalkipgen.autoflow.core.quality.ReadBackFinding
import io.github.alalkipgen.autoflow.core.text.WordTier
import io.github.alalkipgen.autoflow.core.text.WordTiming
import io.github.alalkipgen.autoflow.media.audio.PcmWav
import io.github.alalkipgen.autoflow.media.audio.TakeWords
import io.github.alalkipgen.autoflow.platform.OnDeviceAsrBenchTest.Companion.benchSpeech
import io.github.alalkipgen.autoflow.platform.OnDeviceAsrBenchTest.Companion.str
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * The uses of on-device Burmese speech after its gate, the on-device half and the verdict
 * (`docs/perf/on-device-asr-burmese.md`, Uses; bars fixed before the run). The takes and Gemini's readings come from
 * `:ai` AsrUsesLiveTest (AUTOFLOW_ASR_USES, default `../ai/build/asr-uses`); the speech model is AUTOFLOW_ASR_MODEL in
 * AUTOFLOW_ON_DEVICE_MODELS ([OnDeviceAsrBenchTest.benchSpeech]).
 * - **Offline Read back:** every take heard on the device and compared ([ReadBackCompare], the shipped thresholds) with
 *   its own text — a good take, flagged when the finding is not SAME — and with each other sentence's text — a
 *   mismatched pair, which should be flagged; Gemini's readings the same way. Pass: no more good takes flagged than
 *   Gemini (on the takes both read) and ≥ 90 % of mismatched pairs flagged. The fix round, scored on the same readings:
 *   Burmese syllables that sound alike count as the same ([ReadBackCompare] `soundAlike`), and a take whose text has a
 *   number is left to Gemini Read back (not judged on the device; the share is reported). Gemini is scored as shipped.
 * - **Word timing:** on the 1.00× takes, each syllable's start from the heard tokens ([WordTiming.fromHeard], from the
 *   voice's start to its end) and from the pauses (the same take without Edge's words, [TakeWords]) against Edge's own
 *   word times. Pass: the tokens' median distance below the pauses' on both voices.
 * Output `platform/build/asr-uses/` (`report.md`, `uses.json`). Skipped unless both folders are there.
 */
class OnDeviceAsrUsesBenchTest {
    @Test
    fun onDeviceAsrUses() {
        val dir = File(System.getenv("AUTOFLOW_ASR_USES") ?: "../ai/build/asr-uses").takeIf { File(it, "takes.json").isFile }
        val models = System.getenv("AUTOFLOW_ON_DEVICE_MODELS")?.let(::File)?.takeIf { it.isDirectory }
        if (dir == null || models == null) { println("OnDeviceAsrUsesBench skipped (needs AUTOFLOW_ASR_USES/takes.json and AUTOFLOW_ON_DEVICE_MODELS)"); return }
        val out = File("build/asr-uses").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val run = Json.parseToJsonElement(File(dir, "takes.json").readText()).jsonObject
        val takes = (run.getValue("takes") as JsonArray).map { it.jsonObject }
        val texts = takes.associate { it.int("sentence") to it.str("text") }
        val (speech, _, id) = benchSpeech(models)
        val compare = ReadBackCompare()
        val sound = ReadBackCompare(soundAlike = true)
        fun flagged(text: String, heard: String, c: ReadBackCompare = compare) = c.compare(text, heard).finding != ReadBackFinding.SAME
        fun numbered(text: String) = text.any(Char::isDigit)
        val rows = mutableListOf<Row>()
        val timing = linkedMapOf<String, Pair<MutableList<Long>, MutableList<Long>>>() // voice → (tokens, pauses) errors
        for (t in takes) {
            val text = t.str("text")
            val lines = runBlocking { speech.transcribe(SherpaSpeechTest.wav16k(File(File(dir, "takes"), t.str("file16"))), OnDeviceSpeech.RATE, "my") }
            val heard = lines.joinToString(" ") { it.text }
            val gemini = t["gemini"]?.jsonPrimitive?.content
            val others = texts.filterKeys { it != t.int("sentence") }.values
            val plain = others.filterNot(::numbered)
            rows += Row(t.str("file"), t.str("voice"), heard, gemini, compare.compare(text, heard).cer, flagged(text, heard),
                gemini?.let { flagged(text, it) }, others.count { flagged(it, heard) }, gemini?.let { g -> others.count { flagged(it, g) } }, others.size,
                numbered(text), flagged(text, heard, sound), plain.count { flagged(it, heard, sound) }, plain.size)
            if (t.double("speed") != 1.0) continue
            val wav = File(File(dir, "takes"), t.str("file")).readBytes()
            val edge = TakeWords.of(wav, text)?.spans?.takeIf { s -> s.isNotEmpty() && s.all { it.tier == WordTier.EDGE } } ?: continue
            val pcm = PcmWav.parse(wav) ?: continue
            val (lead, ms) = pcm.voicedMs() ?: continue
            val byTokens = WordTiming.fromHeard(text, lines.flatMap { it.tokens }, lead, lead + ms).associate { it.textFrom to it.startMs }
            val byPauses = TakeWords.of(PcmWav.encode(pcm.rate, pcm.samples), text)?.spans.orEmpty().associate { it.textFrom to it.startMs }
            val (tok, pau) = timing.getOrPut(t.str("voice")) { mutableListOf<Long>() to mutableListOf() }
            edge.forEach { s ->
                byTokens[s.textFrom]?.let { tok += abs(it - s.startMs) }
                byPauses[s.textFrom]?.let { pau += abs(it - s.startMs) }
            }
        }
        speech.close()
        val both = rows.filter { it.geminiFlagged != null }
        val mineFlagged = both.count { it.flagged }
        val geminiFlagged = both.count { it.geminiFlagged == true }
        val pairs = rows.sumOf { it.pairs }
        val caught = rows.sumOf { it.caught }
        val readBackPass = both.isNotEmpty() && mineFlagged <= geminiFlagged && caught >= 0.9 * pairs
        val judged = both.filterNot { it.numbered }
        val fixFlagged = judged.count { it.soundFlagged }
        val fixGemini = judged.count { it.geminiFlagged == true }
        val fixPairs = rows.sumOf { it.plainPairs }
        val fixCaught = rows.sumOf { it.soundCaught }
        val fixPass = judged.isNotEmpty() && fixFlagged <= fixGemini && fixCaught >= 0.9 * fixPairs
        val timed = timing.mapValues { (_, e) -> median(e.first) to median(e.second) }
        val timingPass = timed.size == 2 && timed.values.all { (tok, pau) -> tok != null && pau != null && tok < pau }
        val report = buildString {
            appendLine("# On-device Burmese speech: uses after the gate ($id)")
            appendLine()
            appendLine("Takes: ${rows.size} (${rows.map { it.voice }.distinct().joinToString(", ")}; the Voice Bench sentences at its speeds); Gemini read back ${both.size} " +
                "(${run.str("model")}, ${run.getValue("requests")} requests, ${run.getValue("tokens")} tokens).")
            appendLine()
            appendLine("| Read back | Good takes flagged (both read) | Mismatched pairs flagged |")
            appendLine("|---|---|---|")
            appendLine("| $id | $mineFlagged / ${both.size} | $caught / $pairs (${pct(caught, pairs)}) |")
            val gPairs = rows.filter { it.geminiCaught != null }
            appendLine("| Gemini | $geminiFlagged / ${both.size} | ${gPairs.sumOf { it.geminiCaught!! }} / ${gPairs.sumOf { it.pairs }} (${pct(gPairs.sumOf { it.geminiCaught!! }, gPairs.sumOf { it.pairs })}) |")
            appendLine("| Fix round: $id, sound-alike, numbers left to Gemini | $fixFlagged / ${judged.size} (Gemini $fixGemini) | $fixCaught / $fixPairs (${pct(fixCaught, fixPairs)}) |")
            appendLine()
            appendLine("Left to Gemini in the fix round (the text has a number): ${rows.count { it.numbered }} of ${rows.size} takes.")
            appendLine()
            appendLine("| Word timing (1.00× takes) | Syllables | Tokens median | Tokens 90th | Pauses median | Pauses 90th |")
            appendLine("|---|---|---|---|---|---|")
            timing.forEach { (voice, e) ->
                appendLine("| $voice | ${e.first.size} | ${median(e.first)} ms | ${p90(e.first)} ms | ${median(e.second)} ms | ${p90(e.second)} ms |")
            }
            appendLine()
            appendLine("- Offline Read back: ${if (readBackPass) "PASS" else "FAIL"} ($id flags $mineFlagged good takes, Gemini $geminiFlagged; $id flags ${pct(caught, pairs)} of mismatched pairs, bar 90 %)")
            appendLine("- Offline Read back, fix round: ${if (fixPass) "PASS" else "FAIL"} ($id flags $fixFlagged of ${judged.size} good takes, Gemini $fixGemini; ${pct(fixCaught, fixPairs)} of mismatched pairs; ${rows.count { it.numbered }} of ${rows.size} takes left to Gemini)")
            appendLine("- Word timing: ${if (timingPass) "PASS" else "FAIL"} (" + timed.entries.joinToString("; ") { (v, m) -> "$v tokens ${m.first} ms vs pauses ${m.second} ms" } + ")")
            appendLine()
            appendLine("| Take | $id heard | Syllable error | Flagged | Sound-alike flagged | Gemini flagged |")
            appendLine("|---|---|---|---|---|---|")
            rows.forEach { r -> appendLine("| ${r.file} | ${r.heard} | ${pct(r.cer)} | ${yes(r.flagged)} | ${yes(r.soundFlagged)} | ${r.geminiFlagged?.let(::yes) ?: "—"} |") }
        }
        File(out, "report.md").writeText(report)
        File(out, "uses.json").writeText(buildJsonObject {
            put("model", id); put("readBackPass", readBackPass); put("readBackFixPass", fixPass); put("timingPass", timingPass)
            putJsonArray("takes") {
                rows.forEach { r -> add(buildJsonObject { put("file", r.file); put("heard", r.heard); r.gemini?.let { put("gemini", it) }; put("cer", r.cer); put("flagged", r.flagged) }) }
            }
        }.toString())
        println(report)
        assertTrue(rows.isNotEmpty(), "no take was heard")
    }

    private class Row(val file: String, val voice: String, val heard: String, val gemini: String?, val cer: Double, val flagged: Boolean,
        val geminiFlagged: Boolean?, val caught: Int, val geminiCaught: Int?, val pairs: Int,
        val numbered: Boolean, val soundFlagged: Boolean, val soundCaught: Int, val plainPairs: Int)

    private fun JsonObject.int(k: String) = getValue(k).jsonPrimitive.int
    private fun JsonObject.double(k: String) = getValue(k).jsonPrimitive.double
    private fun median(e: List<Long>): Long? = e.sorted().getOrNull(e.size / 2)
    private fun p90(e: List<Long>): Long? = e.sorted().getOrNull(e.size * 9 / 10)
    private fun pct(n: Int, of: Int) = if (of == 0) "—" else "%.1f %%".format(100.0 * n / of)
    private fun pct(rate: Double) = "%.1f %%".format(rate * 100)
    private fun yes(b: Boolean) = if (b) "yes" else "no"
}
