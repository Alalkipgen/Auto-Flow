package io.github.alalkipgen.autoflow.ui.quality

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.ReadClip
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.Transcript
import io.github.alalkipgen.autoflow.ai.fake.FakeTranscribeProvider
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.quality.ReadBackFinding
import io.github.alalkipgen.autoflow.core.quality.ReadBackOp
import io.github.alalkipgen.autoflow.core.quality.ReadBackOp.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** P11-3b: nothing is sent before a confirmed start; what was heard is kept by hash and compared when shown. */
class ReadBacksTest {
    private val fs = InMemoryFileSystem().apply {
        createDirectories("/P/artifacts")
        writeDurably("/P/artifacts/a.wav", ByteArray(32_000)); writeDurably("/P/artifacts/b.wav", ByteArray(16_000))
    }
    private val a = ReadBacks.Clip("au_a", "/P/artifacts/a.wav", "ကျွန်တော် သွားမယ်")
    private val b = ReadBacks.Clip("au_b", "/P/artifacts/b.wav", "ကျွန်တော် သွားမယ်")
    private val fake = FakeTranscribeProvider(readBack = { if (it.audio.size == 32_000) "ကျွန်တော်သွားမယ်။" else "ကျွန်တော် သွားဘူး" })

    private fun readBacks(provider: TranscribeProvider = fake) = ReadBacks(fs, provider, scope = CoroutineScope(Dispatchers.Unconfined))

    @Test fun nothingIsSentUntilStartAndTheAnswerIsKeptByHash() = runTest {
        val rb = readBacks()
        rb.load("/P", listOf("au_a", "au_b"))
        assertEquals(listOf(a, b), rb.pending("/P", listOf(a, b, a)))
        val e = rb.estimate("/P", listOf(a, b))
        assertEquals(1, e.requests)
        assertEquals(48_000, e.uploadBytes)
        assertEquals(0, fake.calls, "an estimate sends nothing")
        assertTrue(rb.start("/P", listOf(a, b)))
        assertEquals(1, fake.calls, "two clips, one request")
        assertEquals(ReadBackFinding.SAME, rb.result("/P", a)?.finding)
        assertEquals(ReadBackFinding.DIFF, rb.result("/P", b)?.finding)
        assertEquals(ReadBacks.Run("/P", total = 1, done = 1, active = false, read = 2), rb.run.value)
        assertTrue(fs.exists("/P/.cache/read-back/au_a.json"))
        assertFalse(rb.start("/P", listOf(a, b)), "nothing left to read back")
        val again = readBacks()
        again.load("/P", listOf("au_b"))
        assertEquals(25, again.result("/P", b)?.percent, "read from the project's cache")
        assertEquals(1, fake.calls)
    }

    /** C-2 (D-196): the risky takes and a sample of the rest, chosen from every take so the sample stays as takes are read. */
    @Test fun smartPicksTheRiskyTakesAndASampleThatStays() = runTest {
        val rb = readBacks()
        val plain = (1..30).map { ReadBacks.Clip("au_p$it", "/P/artifacts/a.wav", "ဟုတ်ကဲ့") }
        val risky = ReadBacks.Clip("au_n", "/P/artifacts/b.wav", "၃ ယောက်", io.github.alalkipgen.autoflow.core.quality.ReadBackPick.Why.NUMBER)
        val all = plain + risky
        val smart = rb.smart("/P", all)
        assertEquals(1 + 2, smart.size, "the number line and 30 × 5 % = 1.5 → 2 plain takes")
        assertTrue(risky in smart)
        assertTrue(rb.start("/P", smart.take(2)))
        assertEquals(smart.drop(2), rb.smart("/P", all), "what was read is not asked again; the same sample stays")
        assertEquals(all.size - 2, rb.pending("/P", all).size, "All still offers every take not read")
    }

    @Test fun aFailedRunKeepsNothingAndSaysWhy() {
        val failing = object : TranscribeProvider {
            override suspend fun transcribe(audio: ByteArray, lang: String, mime: String, lines: List<String>): AiResult<Transcript> = error("unused")
            override suspend fun readClips(clips: List<ReadClip>, lang: String, note: String?): AiResult<JsonElement> = AiResult.Failed("no_api_key", "Add a Gemini API key in Settings")
        }
        val rb = readBacks(failing)
        assertTrue(rb.start("/P", listOf(a)))
        assertEquals("Add a Gemini API key in Settings", rb.run.value?.error)
        assertEquals(1, rb.run.value?.unread)
        assertNull(rb.result("/P", a))
        assertFalse(fs.exists("/P/.cache/read-back/au_a.json"))
        rb.dismiss()
        assertNull(rb.run.value)
        assertFalse(ReadBacks(fs, null).start("/P", listOf(a)), "no transcription provider, no run")
    }

    @Test fun theDiffIsShownAsRunsAndTokensAreGrouped() {
        val ops = listOf(ReadBackOp(Kind.SAME, "က", "က"), ReadBackOp(Kind.CHANGED, "ခ", "ဂ"), ReadBackOp(Kind.MISSING, "ဃ"),
            ReadBackOp(Kind.SAME, "င", "င"), ReadBackOp(Kind.EXTRA, heard = "စ"))
        assertEquals(listOf(Kind.SAME to "က", Kind.MISSING to "ခဃ", Kind.EXTRA to "ဂ", Kind.SAME to "င", Kind.EXTRA to "စ"), runs(ops))
        assertEquals("1,234,567", grouped(1_234_567))
        assertEquals("310", grouped(310))
        assertEquals("audio/mpeg", ReadBacks.mime("x.MP3"))
        assertEquals("audio/wav", ReadBacks.mime("x.wav"))
    }
}
