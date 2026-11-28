package io.github.alalkipgen.autoflow.core.dubbing

import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.core.model.DubbingTool
import kotlin.test.*

/** D-111 (specs/dubbing.md §2 Export, §6): Original · 1080p · 720p by the short side, never larger than the video. */
class DubSizeTest {
    @Test fun theShortSideIsTheChoiceAndTheAspectIsKept() {
        assertEquals(1280 to 720, DubSize.of(1920, 1080, 720))
        assertEquals(720 to 1280, DubSize.of(1080, 1920, 720), "portrait: the width is the short side")
        assertEquals(1920 to 1080, DubSize.of(3840, 2160, 1080))
        assertEquals(1278 to 720, DubSize.of(1918, 1080, 720), "both sides even")
        assertEquals(720 to 720, DubSize.of(1080, 1080, 720))
        assertEquals(1280 to 720, DubSize.of(1440, 810, 720))
    }

    @Test fun neverLargerAndOriginalIsTheVideosOwnSize() {
        assertNull(DubSize.of(1920, 1080, 1080), "1080p of a 1080p video = its own size")
        assertNull(DubSize.of(1280, 720, 1080), "never made larger")
        assertNull(DubSize.of(1920, 1080, DubSize.ORIGINAL))
        assertNull(DubSize.of(0, 0, 720), "an unknown size stays as it is")
        assertTrue(DubSize.smaller(1920, 1080, 720))
        assertFalse(DubSize.smaller(1920, 1080, 1080))
        assertEquals(listOf(0, 1080, 720), DubSize.CHOICES)
    }

    @Test fun theOriginalSizeIsNotWritten() {
        assertFalse("size" in CoreJson.encodeToString(DubbingTool.serializer(), DubbingTool()))
        val t = DubbingTool(size = 720)
        assertEquals(t, CoreJson.decodeFromString(DubbingTool.serializer(), CoreJson.encodeToString(DubbingTool.serializer(), t)))
    }
}
