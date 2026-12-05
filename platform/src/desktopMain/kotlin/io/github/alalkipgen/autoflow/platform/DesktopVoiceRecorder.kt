package io.github.alalkipgen.autoflow.platform

import java.io.File
import java.util.concurrent.atomic.AtomicReference
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.TargetDataLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [VoiceRecorder] with `javax.sound`: 44.1 kHz 16-bit mono WAV from the default microphone.
 *
 * [stop] reports a file that could not be written (disk full, no permission), one still being written after the
 * wait, and an empty one, instead of a length; such a file is not kept. [start], [stop] and [cancel] may come from
 * different threads: the running recording is swapped under one lock.
 */
class DesktopVoiceRecorder : VoiceRecorder {
    override val extension: String = "wav"

    private class Recording(val line: TargetDataLine, val writer: Thread, val file: File, val startedAt: Long, val error: AtomicReference<Throwable?>)

    private val lock = Any()
    private var current: Recording? = null

    override suspend fun start(path: String): PlatformResult<Unit> = withContext(Dispatchers.IO) {
        if (synchronized(lock) { current != null }) return@withContext PlatformResult.Failed("A recording is already running")
        val format = AudioFormat(44_100f, 16, 1, true, false)
        val l = try {
            AudioSystem.getTargetDataLine(format).apply { open(format) }
        } catch (e: Exception) {
            return@withContext PlatformResult.Unsupported("No microphone is available: ${e.message ?: e::class.simpleName}")
        }
        val out = File(path).also { it.parentFile?.mkdirs() }
        val error = AtomicReference<Throwable?>(null)
        val writer = Thread {
            try {
                AudioSystem.write(AudioInputStream(l), AudioFileFormat.Type.WAVE, out)
            } catch (e: Throwable) {
                error.set(e)
            }
        }.apply { isDaemon = true }
        val recording = Recording(l, writer, out, System.currentTimeMillis(), error)
        val started = synchronized(lock) { if (current == null) { current = recording; true } else false }
        if (!started) {
            l.close()
            return@withContext PlatformResult.Failed("A recording is already running")
        }
        l.start()
        writer.start()
        PlatformResult.Ok(Unit)
    }

    override suspend fun stop(): PlatformResult<Long> = withContext(Dispatchers.IO) {
        val r = take() ?: return@withContext PlatformResult.Failed("Not recording")
        val ms = System.currentTimeMillis() - r.startedAt
        r.line.stop()
        r.line.close()
        r.writer.join(WRITE_WAIT_MS)
        val alive = r.writer.isAlive
        val result = finish(alive, r.error.get(), r.file.takeIf { it.exists() }?.length(), ms)
        if (result !is PlatformResult.Ok && !alive) r.file.delete()
        result
    }

    override fun cancel() {
        val r = take() ?: return
        r.line.stop()
        r.line.close()
        r.writer.join(WRITE_WAIT_MS)
        r.file.delete()
    }

    private fun take(): Recording? = synchronized(lock) { current.also { current = null } }

    companion object {
        /** A WAV file of this size or less holds no sound (the header only). */
        internal const val WAV_HEADER_BYTES = 44L
        private const val WRITE_WAIT_MS = 5_000L

        /**
         * The result of a stopped recording of [ms]: the writer still running after the wait, a write error, a
         * missing ([fileBytes] null) or header-only file are failures; otherwise the length.
         */
        internal fun finish(writerAlive: Boolean, error: Throwable?, fileBytes: Long?, ms: Long): PlatformResult<Long> = when {
            writerAlive -> PlatformResult.Failed(VoiceRecorder.NOT_FINISHED)
            error != null -> PlatformResult.Failed("${VoiceRecorder.NOT_SAVED}: ${error.message ?: error::class.simpleName}")
            fileBytes == null || fileBytes <= WAV_HEADER_BYTES -> PlatformResult.Failed(VoiceRecorder.EMPTY)
            else -> PlatformResult.Ok(ms)
        }
    }
}
