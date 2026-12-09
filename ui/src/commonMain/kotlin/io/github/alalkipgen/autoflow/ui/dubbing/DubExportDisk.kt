package io.github.alalkipgen.autoflow.ui.dubbing

import io.github.alalkipgen.autoflow.ai.usage.DubLengthEstimate
import io.github.alalkipgen.autoflow.media.audio.DubMixer
import io.github.alalkipgen.autoflow.media.audio.VoiceRemovalJob
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.ui.i18n.UiNotice
import io.github.alalkipgen.autoflow.ui.i18n.UiText

/**
 * The disk check before a dub export (docs/specs/dubbing.md, Jobs, mix and export): the bytes the stages still to make
 * write where the project is, by the whole-dub estimate's rates, against the free space there.
 */
object DubExportDisk {
    private const val HOUR_MS = 3_600_000.0

    /**
     * The bytes [left] still writes: a voice window or the kept WAV at 48 kHz stereo, the stems of the largest window
     * left ([stemsMs], their lengths added; they go once their window is made), the dub sound, the picture pieces and
     * the finished video about as large as their share of the [sourceBytes] video of [videoMs], voice removal's scratch,
     * and the margin. Nothing left = 0.
     */
    fun need(left: List<MediaTaskJob>, stemsMs: Long, sourceBytes: Long, videoMs: Long): Long {
        if (left.isEmpty()) return 0
        val source = sourceBytes.coerceAtLeast(0)
        fun rate(ms: Long, perHour: Long) = (ms.coerceAtLeast(0) / HOUR_MS * perHour).toLong()
        val share = { ms: Long -> if (videoMs <= 0) source else (source * (ms.coerceAtLeast(0) / videoMs.toDouble())).toLong() }
        val bytes = left.sumOf { t ->
            when (t.kind) {
                DubMixer.STEM -> 0L
                DubMixer.VOICE -> rate(t.durationMs, DubLengthEstimate.VOICE_BYTES_PER_HOUR)
                DubMixer.AUDIO -> rate(t.durationMs, DubLengthEstimate.DUB_AUDIO_BYTES_PER_HOUR)
                DubMixer.PICTURE -> share(t.durationMs)
                VoiceRemovalJob.KIND -> DubLengthEstimate.REMOVAL_SCRATCH_BYTES + rate(t.durationMs, DubLengthEstimate.REMOVAL_BYTES_PER_HOUR)
                else -> source
            }
        }
        return bytes + rate(stemsMs, DubLengthEstimate.VOICE_BYTES_PER_HOUR) + DubLengthEstimate.DISK_MARGIN_BYTES
    }

    /** Why the export does not start when [free] bytes (null = unknown) are fewer than [need]; null = enough. */
    fun refusal(need: Long, free: Long?): UiNotice? =
        if (free == null || need <= 0 || free >= need) null
        else UiNotice(UiText.DUB_DISK_LOW, "need" to DubLengthAsk.gb(need), "free" to DubLengthAsk.gb(free))
}
