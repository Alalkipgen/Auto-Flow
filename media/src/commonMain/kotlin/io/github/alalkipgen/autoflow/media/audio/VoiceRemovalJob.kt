package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.media.render.MediaTaskJob

/**
 * On-device voice removal as a render-queue task (the voice removal gate passed at 3 dB): the sound of
 * [source] through `VoiceRemoval` — Spleeter 2-stem and UVR-MDX-Net 9482, min-spec, the music lowered [db] where the
 * voice stem has speech (Silero VAD) — into two m4a files: the music and effects (the task's output) and the voices
 * ([voice]). `:platform` `VoiceRemovalRun` does it ([KIND], an `InProcessTask`). The model files are absolute paths from
 * the model store, checked when the task is made; [source] and [voice] are relative to the project folder or absolute.
 * [leadMs] is the source's sound start against its picture (source sound alignment), so both stems start at its first
 * video frame.
 */
data class VoiceRemovalJob(
    val source: String,
    val voice: String,
    val vocals: String,
    val accompaniment: String,
    val uvr: String,
    val vad: String,
    val db: Double,
    val leadMs: Long = 0,
) {
    fun args(): List<String> = listOf(SOURCE, source, VOICE, voice, VOCALS, vocals, ACCOMPANIMENT, accompaniment, UVR, uvr, VAD, vad, DB, db.toString()) +
        if (leadMs != 0L) listOf(LEAD, leadMs.toString()) else emptyList()

    /** The model files, in the order the store keeps them (Spleeter's two, UVR, the VAD). */
    data class Models(val vocals: String, val accompaniment: String, val uvr: String, val vad: String)

    companion object {
        const val KIND = "voice-removal"
        const val DIR = "exports/voice-removal"
        /** Both stems as AAC at this rate (a 10-min film ≈ 14 MB each). */
        const val BITRATE = "192k"
        private const val SOURCE = "--source"
        private const val VOICE = "--voice"
        private const val VOCALS = "--vocals"
        private const val ACCOMPANIMENT = "--accompaniment"
        private const val UVR = "--uvr"
        private const val VAD = "--vad"
        private const val DB = "--db"
        private const val LEAD = "--lead"

        fun parse(args: List<String>): VoiceRemovalJob? {
            if (args.size % 2 != 0) return null
            val m = args.chunked(2).associate { it[0] to it[1] }
            return VoiceRemovalJob(
                m[SOURCE] ?: return null, m[VOICE] ?: return null, m[VOCALS] ?: return null, m[ACCOMPANIMENT] ?: return null,
                m[UVR] ?: return null, m[VAD] ?: return null, m[DB]?.toDoubleOrNull() ?: return null,
                m[LEAD]?.let { it.toLongOrNull() ?: return null } ?: 0,
            )
        }

        /**
         * The task for [source] ([sourceBytes] long, [durationMs] of sound) with [models]; [modelKey] names the models (their
         * SHA-256s), so the same film with the same models gives the same two files — a finished one is reused and a
         * stopped one runs again (Resume) — and other models give new ones. [leadMs] is the source's sound start against its
         * picture; a source whose sound starts with its picture keeps the files it had before.
         */
        fun task(source: String, sourceBytes: Long, durationMs: Long, models: Models, modelKey: String, db: Double, leadMs: Long = 0): MediaTaskJob {
            val key = DubMixer.key(listOf(KIND, source, sourceBytes.toString(), modelKey, db.toString()) + if (leadMs != 0L) listOf(leadMs.toString()) else emptyList())
            val job = VoiceRemovalJob(source, "$DIR/$key-voice.m4a", models.vocals, models.accompaniment, models.uvr, models.vad, db, leadMs)
            return MediaTaskJob(KIND, job.args(), "$DIR/$key-music.m4a", durationMs)
        }
    }
}
