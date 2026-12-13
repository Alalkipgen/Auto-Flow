package io.github.alalkipgen.autoflow.ai.recap

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.VoiceRef
import io.github.alalkipgen.autoflow.ai.bench.BenchIo
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.ai.edge.EdgeTtsProvider
import io.github.alalkipgen.autoflow.ai.edge.KtorEdgeSocket
import io.github.alalkipgen.autoflow.ai.gemini.GeminiTextProvider
import io.github.alalkipgen.autoflow.ai.retry.ModelChain
import io.github.alalkipgen.autoflow.core.audio.AudioCheck
import io.github.alalkipgen.autoflow.core.recap.FitChoice
import io.github.alalkipgen.autoflow.core.recap.RecapFit
import io.github.alalkipgen.autoflow.core.recap.RecapRegister
import io.github.alalkipgen.autoflow.core.recap.SmartFitConfig
import io.github.alalkipgen.autoflow.core.text.BurmeseLint
import io.github.alalkipgen.autoflow.core.text.LintLine
import io.github.alalkipgen.autoflow.core.text.LintOptions
import io.github.alalkipgen.autoflow.core.text.ShortenTarget
import io.github.alalkipgen.autoflow.media.audio.PcmWav
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * ✨ Shorten for Recap blocks, the gate. Real requests: skipped unless `-PliveAi=true` and `GEMINI_API_KEY` is set; needs
 * ffmpeg. Each of the 10 fixture blocks is spoken by Edge's Nilar (Speak as, else the text) and measured (its speech,
 * lead cut); its scene is 55 % of that take, so no fit can hold it, and its target is `floor(S × room ÷ take × 0.95)`
 * syllables. Shorten runs once per register (one request each, plus at most one repair); a block passes when it comes
 * back within its target with no lint finding, and the gate needs 9 of 10, with every Written block keeping its
 * register. The new texts are spoken too, to show whether a fit now holds them (not part of the gate). Output:
 * `ai/build/recap-shorten/report.md`.
 */
class RecapShortenLiveTest {
    @Test fun fixturesAreWhatTheGateAsks() {
        assertEquals(10, FIXTURES.size)
        assertTrue(FIXTURES.count { it.register == RecapRegister.WRITTEN } >= 3)
        assertTrue(FIXTURES.count { it.speakMy != null } >= 2)
        val lint = BurmeseLint()
        for (f in FIXTURES) {
            assertEquals(emptyList(), lint.check(listOf(LintLine(f.id, f.textMy, f.said)), LintOptions(reportedSpeech = true)), f.id)
            assertEquals(null, RecapShortener.registerProblem(f.said, f.register), f.id)
            assertTrue(AudioCheck.syllables(f.said) >= 25, "${f.id} is long enough to shorten")
        }
    }

    @Test fun recapShorten() {
        val key = System.getenv("GEMINI_API_KEY")
        if (System.getProperty("autoflow.liveAi") != "true" || key.isNullOrBlank()) {
            println("RecapShortenLiveTest skipped (run with -PliveAi=true and GEMINI_API_KEY)")
            return
        }
        val config = assertIs<AiResult.Ok<ModelConfig>>(ModelConfig.parse(File("../config/models.json").readText())).value
        val out = File("build/recap-shorten").absoluteFile.apply { deleteRecursively(); mkdirs() }
        val http = HttpClient(CIO) { engine { requestTimeout = 0 }; install(HttpTimeout) { requestTimeoutMillis = 180_000 } }
        val shortener = RecapShortener(GeminiTextProvider(http, { key }, config.text.candidates, ModelChain(), thinking = config.text.thinkingByModel))
        val edge = EdgeTtsProvider(config.tts.edge, KtorEdgeSocket(), BenchIo::mp3ToWav)
        val fit = SmartFitConfig()
        val lint = BurmeseLint()
        val lines = mutableListOf<String>()
        var passed = 0
        var writtenKept = 0
        runBlocking(Dispatchers.IO) {
            suspend fun measure(text: String): Long? = (edge.speak(text, VoiceRef(VOICE), "my") as? AiResult.Ok)?.value
                ?.let { PcmWav.parse(it) }?.let { w -> w.voicedMs()?.second ?: w.durationMs }
            val asked = FIXTURES.map { f ->
                val units = AudioCheck.syllables(f.said)
                val take = measure(f.said) ?: (units * 270L).also { lines += "- ${f.id}: Edge gave no take; ${units} syllables × 270 ms is used." }
                val scene = take * 55 / 100 / 100 * 100
                check(RecapFit.recommend(scene, take, 1f, fit) == FitChoice.EXTEND) { "${f.id}: a fit holds it, so it is not a Shorten case" }
                val room = RecapFit.roomMs(scene, 1f, fit)
                Asked(f, take, scene, room, RecapShortenBlock(f.id, f.said, ShortenTarget.max(units, room, take)))
            }
            val answers = mutableMapOf<String, String>()
            val reasons = mutableMapOf<String, String>()
            var requests = 0
            for ((register, group) in asked.groupBy { it.f.register }) {
                val r = shortener.shorten(group.map { it.block }, register, NAMES)
                if (r is AiResult.Ok) { answers += r.value.texts; reasons += r.value.unresolved; requests += r.value.requests }
                else group.forEach { reasons[it.f.id] = "the request failed: $r" }
            }
            lines.add(0, "| Block | Register | Speak as | S | Take s | Scene s | Room s | Target | New S | Lint | Passes | New take s | Fit now |")
            lines.add(1, "|---|---|---|---|---|---|---|---|---|---|---|---|---|")
            val texts = mutableListOf<String>()
            for ((i, a) in asked.withIndex()) {
                val new = answers[a.f.id]
                val n = new?.let { AudioCheck.syllables(it) }
                val findings = new?.let { lint.check(listOf(LintLine(a.f.id, it)), LintOptions(reportedSpeech = true)) }.orEmpty()
                val registerOk = new != null && RecapShortener.registerProblem(new, a.f.register) == null
                val ok = new != null && n!! <= a.block.maxSyllables && findings.isEmpty() && registerOk
                if (ok) passed++
                if (a.f.register == RecapRegister.WRITTEN && registerOk) writtenKept++
                val newTake = new?.let { measure(it) }
                val fitNow = newTake?.let { RecapFit.recommend(a.scene, it, 1f, fit)?.name ?: "fits" } ?: "—"
                lines.add(2 + i, "| ${a.f.id} | ${a.f.register.name.lowercase()} | ${if (a.f.speakMy != null) "yes" else "no"} | ${AudioCheck.syllables(a.f.said)} | " +
                    "${sec(a.take)} | ${sec(a.scene)} | ${sec(a.room)} | ${a.block.maxSyllables} | ${n ?: "—"} | " +
                    "${if (findings.isEmpty()) "clean" else findings.joinToString(" ") { it.rule.code }} | ${if (ok) "yes" else "no"} | ${newTake?.let(::sec) ?: "—"} | $fitNow |")
                texts += "- ${a.f.id} before: ${a.f.said}"
                texts += "- ${a.f.id} after: ${new ?: "not shortened (${reasons[a.f.id] ?: "no answer"})"}"
            }
            val written = FIXTURES.count { it.register == RecapRegister.WRITTEN }
            val verdict = "- Gate: $passed/10 within target and lint-clean (needs 9); Written register kept $writtenKept/$written; " +
                "$requests requests; ${if (passed >= 9 && writtenKept == written) "PASS" else "FAIL"}"
            File(out, "report.md").writeText("# ✨ Shorten for Recap — gate run\n\n$verdict\n\n" + lines.joinToString("\n") + "\n\n" + texts.joinToString("\n") + "\n")
            println(verdict)
        }
        http.close()
        assertTrue(passed >= 9, "the gate needs 9 of 10 within target and lint-clean, got $passed")
        assertEquals(FIXTURES.count { it.register == RecapRegister.WRITTEN }, writtenKept, "every Written block keeps its register")
    }

    private class Asked(val f: Fixture, val take: Long, val scene: Long, val room: Long, val block: RecapShortenBlock)

    class Fixture(val id: String, val register: RecapRegister, val textMy: String, val speakMy: String? = null) {
        /** What the voice says. */
        val said: String get() = speakMy ?: textMy
    }

    private fun sec(ms: Long) = "%.1f".format(ms / 1000.0)

    companion object {
        const val VOICE = "my-MM-NilarNeural"
        val NAMES = listOf("ကိုအောင်", "မသီတာ", "ဇော်ဇော်", "ကိုမင်း", "ခင်မာ", "ဂျွန်", "ဦးထွန်း")
        val FIXTURES = listOf(
            Fixture("s1", RecapRegister.SPOKEN, "ညဘက် မိုးသည်းထန်နေချိန်မှာ ကိုအောင်ဟာ ဆေးရုံကနေ အိမ်ကို ပြန်လာခဲ့ပြီး သူ့သမီးလေး ပျောက်နေတာကို " +
                "သိလိုက်ရတဲ့အခါ အရမ်းကို ထိတ်လန့်သွားပါတယ်။"),
            Fixture("s2", RecapRegister.SPOKEN, "ရဲအရာရှိ မသီတာက အမှုတွဲတွေကို တစ်ခုချင်း ပြန်စစ်ကြည့်ရင်း လူသတ်သမားဟာ သူတို့နဲ့ အရမ်းနီးတဲ့ " +
                "နေရာမှာပဲ ရှိနေတယ်ဆိုတာကို နောက်ဆုံးမှာ သဘောပေါက်သွားတယ်။"),
            Fixture("s3", RecapRegister.SPOKEN, "ကိုအောင်က သူ့သူငယ်ချင်းဟောင်း ဇော်ဇော်ကို ဖုန်းဆက်ပြီး အကူအညီ တောင်းတယ်။ ဒါပေမဲ့ ဇော်ဇော်က " +
                "ဘာကြောင့် ဒီလောက် ကြာမှ ဆက်သွယ်တာလဲလို့ စိတ်ဆိုးဆိုးနဲ့ ပြန်မေးတယ်။"),
            Fixture("s4", RecapRegister.SPOKEN, "သူတို့နှစ်ယောက် မြို့စွန်က စက်ရုံဟောင်းကို ရောက်တဲ့အခါ အထဲမှာ မီးရောင် မှိန်မှိန်လေး ထွန်းထားတာကို " +
                "တွေ့ရပြီး ဘယ်သူမှ မရှိသလို တိတ်ဆိတ်နေတာကြောင့် ပိုပြီး ကြောက်လာကြတယ်။"),
            Fixture("s5", RecapRegister.SPOKEN, "နောက်ဆုံးမှာတော့ သမီးလေးကို ခေါ်သွားတာဟာ ကိုအောင်ရဲ့ ညီဖြစ်သူ ကိုမင်းပဲ ဖြစ်နေပြီး သူက " +
                "အကြွေးတွေကြောင့် ငွေတောင်းဖို့ ဒီလို လုပ်ခဲ့တာလို့ ဝန်ခံလိုက်ပါတယ်။"),
            Fixture("s6", RecapRegister.SPOKEN, "ဒေါက်တာ ခင်မာက လူနာရဲ့ သွေးနမူနာကို 3 ခါ စစ်ပြီးတဲ့နောက် ဒါဟာ ရိုးရိုး ဖျားနာတာ မဟုတ်ဘဲ " +
                "တစ်ယောက်ယောက်က တမင် အဆိပ်ခတ်ထားတာ ဖြစ်တယ်လို့ ကောက်ချက်ချတယ်။",
                speakMy = "ဒေါက်တာ ခင်မာက လူနာရဲ့ သွေးနမူနာကို သုံးခါ စစ်ပြီးတဲ့နောက် ဒါဟာ ရိုးရိုး ဖျားနာတာ မဟုတ်ဘဲ " +
                    "တစ်ယောက်ယောက်က တမင် အဆိပ်ခတ်ထားတာ ဖြစ်တယ်လို့ ကောက်ချက်ချတယ်။"),
            Fixture("s7", RecapRegister.SPOKEN, "ဂျွန်က လန်ဒန်ကနေ ရန်ကုန်ကို ပြန်ရောက်လာပြီး သူ့အဖေ ချန်ထားခဲ့တဲ့ စာအိတ်ဟောင်းကို " +
                "ဖွင့်ကြည့်လိုက်တော့ မိသားစုရဲ့ လျှို့ဝှက်ချက်တွေ အများကြီး ပါနေတာကို တွေ့လိုက်ရတယ်။",
                speakMy = "ဂျွန်းက လန်းဒန်ကနေ ရန်ကုန်ကို ပြန်ရောက်လာပြီး သူ့အဖေ ချန်ထားခဲ့တဲ့ စာအိတ်ဟောင်းကို " +
                    "ဖွင့်ကြည့်လိုက်တော့ မိသားစုရဲ့ လျှို့ဝှက်ချက်တွေ အများကြီး ပါနေတာကို တွေ့လိုက်ရတယ်။"),
            Fixture("w1", RecapRegister.WRITTEN, "ထိုညတွင် မင်းသားလေးသည် နန်းတော်မှ တိတ်တဆိတ် ထွက်ခွာခဲ့ပြီး မိခင်မိဖုရား၏ နောက်ဆုံးစကားကို " +
                "အမှတ်ရရင်း တောအုပ်ကြီးထဲသို့ တစ်ဦးတည်း ဝင်ရောက်သွားလေသည်။"),
            Fixture("w2", RecapRegister.WRITTEN, "စစ်သူကြီး ဦးထွန်းသည် ရန်သူတပ်များ မြို့တံခါးအနီးသို့ ရောက်ရှိနေကြောင်း သတင်းကို ကြားသိရသောအခါ " +
                "စစ်သည်များကို ချက်ချင်း စုရုံးစေပြီး ခံစစ်ပြင်ဆင်ရန် အမိန့်ပေးခဲ့သည်။"),
            Fixture("w3", RecapRegister.WRITTEN, "သို့သော် မင်းသမီးသည် ဖခင်ဘုရင်၏ ဆန္ဒကို မလိုက်လျောဘဲ မိမိချစ်သော လယ်သမားလေးနှင့်သာ " +
                "လက်ထပ်မည်ဟု ပြတ်ပြတ်သားသား ပြောကြားလိုက်သဖြင့် နန်းတွင်းတစ်ခုလုံး အုတ်အော်သောင်းနင်း ဖြစ်သွားလေသည်။"),
        )
    }
}
