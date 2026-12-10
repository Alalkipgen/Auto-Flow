package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.model.CoreJson
import io.github.alalkipgen.autoflow.media.probe.MediaProbe
import io.github.alalkipgen.autoflow.media.probe.StreamTimes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** Sync check: frames ±1, the sound's length ±1 frame, its start within 2 frames of the picture. */
class SyncCheckTest {
    private fun times(frames: Long? = 240, audioMs: Long? = 10_000, audioStart: Long? = 0) =
        StreamTimes(fps = 24.0, frames = frames, videoMs = 10_000, videoStartMs = 0, audioMs = audioMs, audioStartMs = audioStart)

    @Test fun eachCheckHasItsTolerance() {
        assertEquals(SyncCheck.Status.PASS, SyncCheck.of(times(), 10_000, 24.0)!!.status)
        assertEquals(SyncCheck.Status.PASS, SyncCheck.of(times(frames = 241, audioMs = 10_041, audioStart = 83), 10_000, 24.0)!!.status)
        assertEquals(SyncCheck.Status.WARN, SyncCheck.of(times(frames = 242), 10_000, 24.0)!!.status)
        assertEquals(SyncCheck.Status.WARN, SyncCheck.of(times(audioMs = 9_950), 10_000, 24.0)!!.status)
        assertEquals(SyncCheck.Status.WARN, SyncCheck.of(times(audioStart = 90), 10_000, 24.0)!!.status)
        // No sound: only the picture is checked. No frame count: the picture's length at its rate.
        assertEquals(SyncCheck.Status.PASS, SyncCheck.of(times(audioMs = null, audioStart = null), 10_000, 24.0)!!.status)
        assertEquals(240, SyncCheck.of(times(frames = null), 10_000, null)!!.frames)
        // No rate at all: nothing can be said.
        assertNull(SyncCheck.of(times().copy(fps = null), 10_000, null))
    }

    @Test fun ffprobeOutputIsReadAndTheRecordStaysSmall() {
        val s = MediaProbe.parseStreams("""{"streams":[{"codec_type":"video","avg_frame_rate":"24000/1001","nb_frames":"240","duration":"10.010000",
            "start_time":"0.000000"},{"codec_type":"audio","duration":"10.005333","start_time":"0.021333"}],"format":{"duration":"10.010000"}}""")
        assertEquals(StreamTimes(24000 / 1001.0, 240, 10_010, 0, 10_005, 21), s)
        // A video in a container without stream lengths (mkv): the file's length.
        assertEquals(5_000, MediaProbe.parseStreams("""{"streams":[{"codec_type":"video","r_frame_rate":"25/1"}],"format":{"duration":"5.0"}}""")!!.videoMs)
        assertNull(MediaProbe.parseStreams("""{"streams":[{"codec_type":"audio"}]}"""))
        // The record of a render without a check is written as before.
        assertFalse("syncCheck" in CoreJson.encodeToString(RenderResult.serializer(), RenderResult("a.mp4", 1, 1, 1)))
    }
}
