package io.github.alalkipgen.autoflow.ui.quality

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.ReadClip
import io.github.alalkipgen.autoflow.ai.TranscribeProvider
import io.github.alalkipgen.autoflow.ai.Transcript
import io.github.alalkipgen.autoflow.ai.fake.FakeTranscribeProvider
import io.github.alalkipgen.autoflow.ai.usage.CostEstimate
import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.quality.ReadBackCache
import io.github.alalkipgen.autoflow.core.quality.ReadBackCompare
import io.github.alalkipgen.autoflow.core.quality.ReadBackFinding
import io.github.alalkipgen.autoflow.core.quality.ReadBackOp
import io.github.alalkipgen.autoflow.core.quality.ReadBackOp.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Nothing is sent before a confirmed start; what was heard is kept by hash and compared when shown. */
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

    @Test fun aClipNotReadBackYetIsLookedUpAgainNextTime() = runTest {
        val shown = readBacks()
        shown.load("/P", listOf("au_a"))
        assertNull(shown.result("/P", a))
        assertTrue(readBacks().start("/P", listOf(a)))
        shown.load("/P", listOf("au_a"))
        assertEquals(ReadBackFinding.SAME, shown.result("/P", a)?.finding, "read from the cache the other run wrote")
        assertEquals(1, fake.calls)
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

    /** Records every whole-file read; the rest goes to [base]. */
    private class Counting(val base: FileSystem) : FileSystem by base {
        val reads = mutableListOf<String>()
        override fun read(path: String): ByteArray { reads += path; return base.read(path) }
    }

    /** A long dub: each request reads only its own clips and keeps what was heard; a later failure keeps the earlier batches. */
    @Test fun eachBatchReadsOnlyItsClipsAndIsKeptBeforeTheNext() {
        val counting = Counting(fs)
        val clips = (1..5).map { k ->
            fs.writeDurably("/P/artifacts/c$k.wav", ByteArray(100 + k))
            ReadBacks.Clip("au_c$k", "/P/artifacts/c$k.wav", "စာကြောင်း $k")
        }
        val readAtAsk = mutableListOf<Int>()
        val third = object : TranscribeProvider {
            override suspend fun transcribe(audio: ByteArray, lang: String, mime: String, lines: List<String>): AiResult<Transcript> = error("unused")
            override suspend fun readClips(clips: List<ReadClip>, lang: String, note: String?): AiResult<JsonElement> {
                readAtAsk += counting.reads.count { it.endsWith(".wav") }
                if (readAtAsk.size == 3) return AiResult.Failed("http_503", "busy")
                return AiResult.Ok(Json.parseToJsonElement(clips.joinToString(",", "{\"clips\":[", "]}") { "{\"n\":${it.n},\"text\":\"စာကြောင်း ${it.audio.size - 100}\"}" }))
            }
        }
        val rb = ReadBacks(counting, third, ToolsConfig.ReadBack(clipsPerRequest = 2), scope = CoroutineScope(Dispatchers.Unconfined))
        assertTrue(rb.start("/P", clips))
        assertEquals(listOf(2, 4, 5), readAtAsk, "only the clips of the batch sent are read")
        assertEquals(ReadBacks.Run("/P", total = 3, done = 2, active = false, read = 4, unread = 1, error = "busy"), rb.run.value)
        assertEquals(ReadBackFinding.SAME, rb.result("/P", clips[3])?.finding)
        assertTrue((1..4).all { fs.exists("/P/.cache/read-back/au_c$it.json") }, "each answered batch is kept at once")
        assertFalse(fs.exists("/P/.cache/read-back/au_c5.json"))
        assertEquals(listOf(clips[4]), rb.pending("/P", clips), "a new run asks only the failed batch")
    }

    /** Burmese speech on the device that hears [said] in every file. */
    private class Device(val isReady: Boolean = true, val said: (String) -> String?) : ReadBacks.Listener {
        val files = mutableListOf<String>()
        override fun ready() = isReady
        override suspend fun hear(file: String, workDir: String): String? { files += file; return said(file) }
    }

    /** A take without a number is heard on the device, free and with no card, and compared sound for sound; numbers go to Gemini. */
    @Test fun takesWithoutNumbersAreHeardOnTheDeviceAndNumbersGoToGemini() = runTest {
        val teacher = ReadBacks.Clip("au_t", "/P/artifacts/b.wav", "ဆရာ သွားမယ်")
        val year = ReadBacks.Clip("au_y", "/P/artifacts/a.wav", "၂၀၂၅ ခုနှစ်")
        val device = Device { "စရာ သွားမယ်" }
        val rb = ReadBacks(fs, fake, scope = CoroutineScope(Dispatchers.Unconfined), device = device)
        assertTrue(rb.onDevice(teacher))
        assertFalse(rb.onDevice(year), "numbers are left to Gemini")
        assertEquals(listOf(year), rb.paid("/P", listOf(teacher, year)))
        assertEquals(0, rb.estimate("/P", listOf(teacher)).requests, "nothing to pay for")
        assertTrue(rb.start("/P", listOf(teacher, year), withGemini = false))
        assertEquals(0, fake.calls)
        assertEquals(listOf("/P/artifacts/b.wav"), device.files)
        assertEquals(ReadBacks.Run("/P", total = 1, done = 1, active = false, read = 1), rb.run.value)
        assertEquals(ReadBackFinding.SAME, rb.result("/P", teacher)?.finding, "ဆ and စ sound alike")
        assertTrue(ReadBackCompare(ToolsConfig.ReadBack()).compare(teacher.intended, "စရာ သွားမယ်").finding != ReadBackFinding.SAME, "by spelling they differ")
        assertEquals(ReadBacks.ON_DEVICE, ReadBackCache(fs, "/P").get("au_t")?.model)
        val shown = ReadBacks(fs, fake, scope = CoroutineScope(Dispatchers.Unconfined))
        shown.load("/P", listOf("au_t"))
        assertEquals(ReadBackFinding.SAME, shown.result("/P", teacher)?.finding, "the cache says it was heard on the device")
        assertTrue(rb.start("/P", listOf(teacher, year)))
        assertEquals(1, fake.calls, "only the number line is sent")
        assertEquals(1, device.files.size)
        assertFalse(ReadBacks(fs, fake, device = Device(isReady = false) { null }).onDevice(teacher), "no model, no device")
    }

    @Test fun aTakeTheDeviceCannotHearStaysUnread() {
        val rb = ReadBacks(fs, null, scope = CoroutineScope(Dispatchers.Unconfined), device = Device { null })
        assertTrue(rb.start("/P", listOf(a)))
        assertEquals(ReadBacks.Run("/P", total = 1, done = 0, active = false, read = 0, unread = 1, error = "not heard on this device"), rb.run.value)
        assertNull(rb.result("/P", a))
    }

    @Test fun theEstimateReadsOnlyTheWavHeader() = runTest {
        val wav = ByteArray(44 + 16_000).also { b ->
            "RIFF".encodeToByteArray().copyInto(b, 0); "WAVE".encodeToByteArray().copyInto(b, 8)
            byteArrayOf(0x80.toByte(), 0x3E, 0, 0).copyInto(b, 28) // 16,000 bytes a second
        }
        fs.writeDurably("/P/artifacts/w.wav", wav)
        val counting = Counting(fs)
        val e = ReadBacks(counting, fake, scope = CoroutineScope(Dispatchers.Unconfined)).estimate("/P", listOf(ReadBacks.Clip("au_w", "/P/artifacts/w.wav", "က")))
        assertEquals(CostEstimate.readBack(listOf(1_000L to 16_044L), 10), e, "one second from the header")
        assertTrue(counting.reads.isEmpty(), "no whole clip is read for the estimate")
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
