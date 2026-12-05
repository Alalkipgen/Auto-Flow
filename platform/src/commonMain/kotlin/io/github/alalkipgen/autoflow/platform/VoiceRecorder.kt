package io.github.alalkipgen.autoflow.platform

/**
 * Microphone recording for Movie Recap narration. One recording at a time:
 * [start] writes to a file (Android asks for the microphone permission the first time), [stop] finishes it and
 * returns its length in ms. [extension] is the file type written (`m4a` on Android, `wav` on desktop).
 */
interface VoiceRecorder {
    val extension: String

    suspend fun start(path: String): PlatformResult<Unit>

    suspend fun stop(): PlatformResult<Long>

    /** Stops and deletes the file being written; nothing when not recording. */
    fun cancel()

    /** [stop] failure reasons the app shows in the owner's language. */
    companion object {
        /** The file could not be written (disk full, no permission); the reason follows after ": ". */
        const val NOT_SAVED = "The recording could not be saved"
        /** The file was still being written when the wait ended. */
        const val NOT_FINISHED = "The recording was still being saved"
        /** No sound reached the file. */
        const val EMPTY = "The recording is empty"
    }
}
