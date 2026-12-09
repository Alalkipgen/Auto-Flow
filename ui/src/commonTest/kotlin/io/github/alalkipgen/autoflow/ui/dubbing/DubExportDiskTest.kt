package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.ai.usage.DubLengthEstimate
import io.github.alalkipgen.autoflow.media.audio.DubMixer
import io.github.alalkipgen.autoflow.media.audio.VoiceRemovalJob
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import kotlin.test.*

/** The disk check before a dub export counts only the stages still to make, by the whole-dub estimate's rates. */
class DubExportDiskTest {
    private val hour = 3_600_000L
    private fun task(kind: String, ms: Long) = MediaTaskJob(kind, emptyList(), "exports/dub-parts/$kind-$ms", ms)

    @Test fun eachStageCountsItsOwnBytes() {
        val source = 4_000_000_000L
        val twoHours = 2 * hour
        val voice = (0 until 12).map { task(DubMixer.VOICE, 600_000) }
        val pieces = (0 until 12).map { task(DubMixer.PICTURE, 600_000) }
        val all = voice + task(DubMixer.AUDIO, twoHours) + pieces + task(DubMixer.EXPORT, twoHours)
        val need = DubExportDisk.need(all, stemsMs = 6 * 600_000L, sourceBytes = source, videoMs = twoHours)
        val expected = 2 * DubLengthEstimate.VOICE_BYTES_PER_HOUR + 2 * DubLengthEstimate.DUB_AUDIO_BYTES_PER_HOUR + source + source +
            DubLengthEstimate.VOICE_BYTES_PER_HOUR + DubLengthEstimate.DISK_MARGIN_BYTES
        assertTrue(kotlin.math.abs(need - expected) < 1_000, "$need vs $expected")
        // Half the pieces made: half their share is left.
        val later = DubExportDisk.need(voice.drop(12) + task(DubMixer.AUDIO, twoHours) + pieces.drop(6) + task(DubMixer.EXPORT, twoHours), 0, source, twoHours)
        assertTrue(kotlin.math.abs(later - (2 * DubLengthEstimate.DUB_AUDIO_BYTES_PER_HOUR + source / 2 + source + DubLengthEstimate.DISK_MARGIN_BYTES)) < 1_000)
        val removal = DubExportDisk.need(listOf(task(VoiceRemovalJob.KIND, hour)), 0, source, twoHours)
        assertEquals(DubLengthEstimate.REMOVAL_SCRATCH_BYTES + DubLengthEstimate.REMOVAL_BYTES_PER_HOUR + DubLengthEstimate.DISK_MARGIN_BYTES, removal)
    }

    @Test fun nothingLeftOrAnUnknownFreeSpaceNeverRefuses() {
        assertEquals(0L, DubExportDisk.need(emptyList(), 0, 4_000_000_000, hour))
        assertNull(DubExportDisk.refusal(0, 1))
        assertNull(DubExportDisk.refusal(5_000_000_000, null))
        assertNull(DubExportDisk.refusal(5_000_000_000, 5_000_000_000))
        val no = assertNotNull(DubExportDisk.refusal(5_000_000_000, 1_000_000_000))
        assertEquals(UiText.DUB_DISK_LOW, no.key)
        assertEquals(UiText.DUB_DISK_LOW.text(UiLanguage.ENGLISH, "need" to "5.0", "free" to "1.0"), no.text(UiLanguage.ENGLISH))
    }
}
