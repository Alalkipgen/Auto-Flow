package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.ondevice.Duck
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSeparation
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSpeech
import io.github.alalkipgen.autoflow.core.ondevice.VoiceRemoval
import io.github.alalkipgen.autoflow.media.audio.VoiceRemovalJob
import io.github.alalkipgen.autoflow.media.render.FfmpegRunner
import io.github.alalkipgen.autoflow.media.render.InProcessTask
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.RenderState
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Does a [VoiceRemovalJob] on the render queue — the pipeline that passed the voice removal gate at 3 dB,
 * the same steps as `SeparationBenchTest`: ffmpeg decodes the sound to 44.1 kHz stereo float; pass 1 Spleeter's music
 * to a scratch file; pass 2 UVR-MDX-Net with min-spec → music and voice (original − music); the voice mixed down to
 * 16 kHz mono for Silero VAD; `Duck` lowers the music by the job's dB over the VAD's stretches; ffmpeg writes both as
 * m4a (the voice to its own file first, then the music to [part], which the runner renames). One engine is loaded at a
 * time. Before anything heavy it refuses — with a plain reason — when a model file is missing, when the device has
 * less free memory than [VoiceRemoval.MEMORY_BYTES] ([memory] null = unknown, then it runs) or less free storage than
 * the three scratch files need. The scratch folder (`<part>.work`) is deleted however the task ends.
 */
class VoiceRemovalRun(
    private val ffmpeg: FfmpegRunner,
    private val memory: () -> Long? = DeviceMemory::availableBytes,
    private val freeBytes: (String) -> Long? = { p -> File(p).usableSpace.takeIf { it > 0 } },
    private val spleeter: (VoiceRemovalJob) -> OnDeviceSeparation = { SherpaSeparation.open(File(it.vocals), File(it.accompaniment)) },
    private val uvr: (VoiceRemovalJob) -> OnDeviceSeparation = { SherpaSeparation.openUvr(File(it.uvr)) },
    private val stretches: suspend (VoiceRemovalJob, ShortArray) -> List<Pair<Int, Int>> = { job, samples ->
        val vad = SherpaSpeech("", "", job.vad)
        try { vad.stretchesOf(samples) } finally { vad.close() }
    },
) : InProcessTask {
    override suspend fun run(task: MediaTaskJob, workDir: String, part: String, onProgress: (Double) -> Unit): RenderState {
        val job = VoiceRemovalJob.parse(task.args) ?: return RenderState.Failed("not a voice-removal task")
        val missing = listOf(job.vocals, job.accompaniment, job.uvr, job.vad).filterNot { File(it).isFile }
        if (missing.isNotEmpty()) return RenderState.Failed("the voice-removal models are not downloaded (${missing.joinToString { File(it).name }})")
        memory()?.let { free -> if (free < VoiceRemoval.MEMORY_BYTES) return RenderState.Failed(lowMemory(free)) }
        val source = MediaTaskJob.absolute(workDir, job.source)
        val voiceOut = File(MediaTaskJob.absolute(workDir, job.voice))
        val work = File("$part.work")
        return try {
            work.deleteRecursively()
            work.mkdirs()
            voiceOut.parentFile?.mkdirs()
            removeVoices(task, job, workDir, source, voiceOut, File(part), work, onProgress)
        } catch (e: java.io.IOException) {
            // A scratch file that cannot be written or ends early (a full disk, a stem shorter than the sound).
            RenderState.Failed("the voice removal work files could not be read or written (${e.message ?: e::class.simpleName})")
        } finally {
            withContext(kotlinx.coroutines.NonCancellable) { work.deleteRecursively() }
        }
    }

    private suspend fun removeVoices(task: MediaTaskJob, job: VoiceRemovalJob, workDir: String, source: String, voiceOut: File, part: File,
        work: File, onProgress: (Double) -> Unit): RenderState {
        val original = File(work, "original.f32")
        ff(listOf("-hide_banner", "-y", "-nostdin", "-i", source, "-vn", "-ac", "2", "-ar", "$RATE", "-f", "f32le", original.path), workDir, task.durationMs)
            ?.let { return it }
        onProgress(DECODE)
        val bytes = original.length()
        if (bytes < 8) return RenderState.Failed("the file has no sound to separate")
        freeBytes(work.path)?.let { free -> if (free < 3 * bytes + MARGIN_BYTES) return RenderState.Failed(lowStorage(free, 3 * bytes + MARGIN_BYTES)) }
        val first = File(work, "spleeter.f32")
        val music = File(work, "music.f32")
        val voice = File(work, "voice.f32")
        F32(original).use { src ->
            val frames = src.frames
            F32(first, write = true).use { out ->
                engine(spleeter(job)) { sep -> VoiceRemoval.first(sep, frames, src::read, out::append) { onProgress(DECODE + FIRST * it) } }
            }
            F32(first).use { firstMusic -> F32(music, write = true).use { m -> F32(voice, write = true).use { v ->
                engine(uvr(job)) { u ->
                    VoiceRemoval.second(u, frames, src::read, firstMusic::read, { s -> m.append(s.musicLeft, s.musicRight); v.append(s.voiceLeft, s.voiceRight) }) {
                        onProgress(DECODE + FIRST + SECOND * it)
                    }
                }
            } } }
        }
        first.delete()
        original.delete()
        // The voice stem as the app mixes sound down for speech, then the VAD's stretches of it.
        val pcm = File(work, "voice16k.pcm")
        ff(listOf("-hide_banner", "-y", "-nostdin") + raw(voice) + listOf("-ac", "1", "-ar", "${OnDeviceSpeech.RATE}", "-f", "s16le", pcm.path), workDir, task.durationMs)
            ?.let { return it }
        val samples = withContext(Dispatchers.IO) { readPcm16(pcm) }
        pcm.delete()
        val duck = Duck(stretches(job, samples), job.db)
        F32(music, write = true, append = false).use { it.inPlace(duck::apply) }
        onProgress(DECODE + FIRST + SECOND + VAD)
        val voicePart = File(voiceOut.path.substringBeforeLast('.') + ".part.m4a")
        ff(encode(voice, voicePart), workDir, task.durationMs)?.let { voicePart.delete(); return it }
        withContext(Dispatchers.IO) { Files.move(voicePart.toPath(), voiceOut.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        voice.delete()
        ff(encode(music, part), workDir, task.durationMs)?.let { return it }
        onProgress(1.0)
        return RenderState.Done(part.path, 0, task.durationMs, null)
    }

    /** ffmpeg once; null when it worked, else the failure as a state. */
    private suspend fun ff(args: List<String>, workDir: String, durationMs: Long): RenderState? =
        when (val r = ffmpeg.render(args, workDir, durationMs)) {
            is FfmpegRunner.Outcome.Rendered -> null
            is FfmpegRunner.Outcome.CannotStart -> RenderState.Failed("ffmpeg cannot start: ${r.message}")
            is FfmpegRunner.Outcome.Failed -> RenderState.Failed(if (r.timedOut) "ffmpeg took too long and was stopped" else "ffmpeg failed (exit ${r.exitCode})", r.tail)
        }

    private fun encode(f32: File, to: File) = listOf("-hide_banner", "-y", "-nostdin") + raw(f32) +
        listOf("-c:a", "aac", "-b:a", VoiceRemovalJob.BITRATE, "-movflags", "+faststart", "-f", "mp4", to.path)

    /** [engine] for [block], then closed (one engine in memory at a time). */
    private suspend fun engine(engine: OnDeviceSeparation, block: suspend (OnDeviceSeparation) -> Unit) {
        try { block(engine) } finally { (engine as? AutoCloseable)?.close() }
    }

    /** Interleaved stereo float on disk: read a window, append in order, or change it in place. */
    private class F32(file: File, write: Boolean = false, append: Boolean = true) : AutoCloseable {
        private val raf = RandomAccessFile(file, if (write) "rw" else "r").also { if (write && append) it.setLength(0) }
        private val ch: FileChannel = raf.channel
        val frames: Long get() = ch.size() / 8

        fun read(from: Long, count: Int): Pair<FloatArray, FloatArray> {
            val b = ByteBuffer.allocate(count * 8).order(ByteOrder.LITTLE_ENDIAN)
            while (b.hasRemaining()) if (ch.read(b, from * 8 + b.position()) <= 0) throw java.io.EOFException("a work file ends before frame ${from + count}")
            b.flip()
            val l = FloatArray(count)
            val r = FloatArray(count)
            for (i in 0 until count) { l[i] = b.float; r[i] = b.float }
            return l to r
        }

        fun append(l: FloatArray, r: FloatArray) = put(ch.size(), l, r)

        private fun put(at: Long, l: FloatArray, r: FloatArray) {
            val b = ByteBuffer.allocate(l.size * 8).order(ByteOrder.LITTLE_ENDIAN)
            for (i in l.indices) { b.putFloat(l[i]); b.putFloat(r[i]) }
            b.flip()
            var pos = at * 8
            while (b.hasRemaining()) pos += ch.write(b, pos)
        }

        suspend fun inPlace(change: (Long, FloatArray, FloatArray) -> Unit) {
            var at = 0L
            val total = frames
            while (at < total) {
                coroutineContext.ensureActive()
                val n = minOf(total - at, CHUNK).toInt()
                val (l, r) = read(at, n)
                change(at, l, r)
                put(at, l, r)
                at += n
            }
        }

        override fun close() = raf.close()
    }

    companion object {
        /**
         * 16-bit little-endian mono [pcm] as samples, read in 64 KB pieces straight into the array: no second whole
         * copy of the file in memory (a 3-hour movie's voice is about 345 MB at 16 kHz).
         */
        internal fun readPcm16(pcm: File): ShortArray {
            val n = pcm.length() / 2
            require(n <= Int.MAX_VALUE) { "the voice is too long to scan for speech" }
            val out = ShortArray(n.toInt())
            FileChannel.open(pcm.toPath()).use { ch ->
                val buf = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
                var at = 0
                while (at < out.size && ch.read(buf) >= 0) {
                    buf.flip()
                    val k = minOf(buf.remaining() / 2, out.size - at)
                    buf.asShortBuffer().get(out, at, k)
                    buf.position(buf.position() + k * 2)
                    buf.compact()
                    at += k
                }
            }
            return out
        }

        private const val RATE = OnDeviceSeparation.SAMPLE_RATE
        private const val CHUNK = 1L shl 18
        /** Room left beside the scratch files (the two m4a files and the VAD's copy are small). */
        private const val MARGIN_BYTES = 200L * 1024 * 1024
        // Progress by where the time goes (sandbox, 2 cores: Spleeter ≈ 46 s, UVR ≈ 220 s per 600 s).
        private const val DECODE = 0.03
        private const val FIRST = 0.17
        private const val SECOND = 0.7
        private const val VAD = 0.03

        private fun raw(f: File) = listOf("-f", "f32le", "-ar", "$RATE", "-ac", "2", "-i", f.path)

        private fun gb(b: Long) = "%.1f GB".format(b / 1e9)

        fun lowMemory(free: Long) = "not enough free memory for voice removal: ${gb(free)} free, ${gb(VoiceRemoval.MEMORY_BYTES)} needed"

        fun lowStorage(free: Long, need: Long) = "not enough free storage for voice removal: ${gb(free)} free, ${gb(need)} needed"
    }
}
