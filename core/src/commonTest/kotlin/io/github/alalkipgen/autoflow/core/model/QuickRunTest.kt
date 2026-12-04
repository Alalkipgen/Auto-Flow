package io.github.alalkipgen.autoflow.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** F5 U-5 (D-223): the Quick run's order and how it is stored. */
class QuickRunTest {
    @Test fun subtitlesEndOnTheApprovalAndDubGoesOnToTheVoicesAndTheVideo() {
        assertEquals(listOf(QuickStage.CONFIRM, QuickStage.TRANSCRIBE, QuickStage.TRANSLATE, QuickStage.REVIEW), QuickRuns.stages(QuickTool.SUBTITLES))
        assertEquals(QuickStage.TRANSCRIBE, QuickRuns.next(QuickTool.SUBTITLES, QuickStage.CONFIRM))
        assertNull(QuickRuns.next(QuickTool.SUBTITLES, QuickStage.REVIEW), "Quick Subtitles ends on its approval (Export opens)")
        assertNull(QuickRuns.next(QuickTool.SUBTITLES, QuickStage.SPEAK), "not a Subtitles stage")
        assertEquals(QuickStage.SPEAK, QuickRuns.next(QuickTool.DUB, QuickStage.REVIEW))
        assertEquals(QuickStage.EXPORT, QuickRuns.next(QuickTool.DUB, QuickStage.SPEAK))
        assertNull(QuickRuns.next(QuickTool.DUB, QuickStage.EXPORT))
        assertEquals(1 to 3, QuickRuns.place(QuickTool.SUBTITLES, QuickStage.TRANSCRIBE))
        assertEquals(3 to 5, QuickRuns.place(QuickTool.DUB, QuickStage.REVIEW))
        assertEquals(5 to 5, QuickRuns.place(QuickTool.DUB, QuickStage.EXPORT))
        // Only the confirm card and the approval wait on the user.
        assertEquals(listOf(QuickStage.TRANSCRIBE, QuickStage.TRANSLATE, QuickStage.SPEAK, QuickStage.EXPORT), QuickStage.entries.filter(QuickRuns::automatic))
        assertFalse(QuickRuns.automatic(QuickStage.REVIEW))
    }

    @Test fun aProjectWithoutAQuickRunIsWrittenAsBeforeAndARunRoundTrips() {
        val plain = SubtitlesTool(video = SourceVideo("source/a.mp4", 1, 60_000))
        val text = CoreJson.encodeToString(SubtitlesTool.serializer(), plain)
        assertFalse("quick" in text, "null is not written: old files stay byte-for-byte the same")
        assertEquals(plain, CoreJson.decodeFromString(SubtitlesTool.serializer(), """{"schemaVersion":1,"video":{"file":"source/a.mp4","sizeBytes":1,"durationMs":60000},"current":null}"""))
        val run = plain.copy(quick = QuickRun(QuickTool.DUB, QuickStage.SPEAK, lang = "zh", engine = "on-device"))
        val json = CoreJson.encodeToString(SubtitlesTool.serializer(), run)
        val flat = json.filterNot(Char::isWhitespace)
        assertTrue("\"tool\":\"dub\"" in flat && "\"stage\":\"speak\"" in flat, json)
        assertEquals(run, CoreJson.decodeFromString(SubtitlesTool.serializer(), json))
    }
}
