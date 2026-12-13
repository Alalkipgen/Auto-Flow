package io.github.alalkipgen.autoflow.media.link

import io.github.alalkipgen.autoflow.media.probe.MediaInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinkMergeTest {
    @Test
    fun theMergeCopiesOnePictureAndOneSound() {
        assertEquals(
            listOf("-hide_banner", "-nostdin", "-y", "-i", "v.part", "-i", "a.part", "-map", "0:v:0", "-map", "1:a:0", "-c", "copy",
                "-movflags", "+faststart", "out.mp4"),
            LinkMerge.args("v.part", "a.part", "out.mp4"),
        )
        assertEquals("out.mkv", LinkMerge.args("v", "a", "out.mkv").last())
        assertFalse("-movflags" in LinkMerge.args("v", "a", "out.mkv"))
    }

    @Test
    fun theCheckWantsAPictureASoundAndTheStatedLength() {
        val ok = MediaInfo(60_400, 1920, 1080, 30.0, "h264", "aac")
        assertTrue(LinkMerge.check(ok, 60_000))
        assertTrue(LinkMerge.check(ok, null))
        assertFalse(LinkMerge.check(ok, 58_000), "2 s short")
        assertFalse(LinkMerge.check(ok.copy(audioCodec = null), 60_000), "no sound")
        assertFalse(LinkMerge.check(ok.copy(videoCodec = null), 60_000), "no picture")
        assertTrue(LinkMerge.check(ok.copy(audioCodec = null), null, needsSound = false), "a direct file may be silent")
        assertFalse(LinkMerge.check(ok.copy(videoCodec = null), null, needsSound = false), "but never without a picture")
    }
}
