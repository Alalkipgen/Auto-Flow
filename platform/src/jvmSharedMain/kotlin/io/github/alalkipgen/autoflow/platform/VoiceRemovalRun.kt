package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.ondevice.Duck
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSeparation
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSpeech
import io.github.alalkipgen.autoflow.core.ondevice.RemovalWindow
import io.github.alalkipgen.autoflow.core.ondevice.RemovalWindows
import io.github.alalkipgen.autoflow.core.ondevice.VoiceRemoval
import io.github.alalkipgen.autoflow.media.audio.SourceSound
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
 * the same steps as `SeparationBenchTest` — in windows of about 10 minutes ([RemovalWindows]), so the work files are one
 * window's and the memory never grows with the length. Per window: ffmpeg decodes it (with 10 s of context each side)
 * to 44.1 kHz stereo float; pass 1 Spleeter's music to a scratch file; pass 2 UVR-MDX-Net with min-spec → music and
 * voice (original − music); the window's voice mixed down to 16 kHz mono for Silero VAD; `Duck` lowers the music by the
 * job's dB over the VAD's stretches; the kept part — its first 50 ms crossfaded with the window before — goes to a
 * FLAC pair in the work folder (`<part>.work`). Then the windows are joined into both m4a files (the voice to its own
 * file first, then the music to [part], which the runner renames). One engine is loaded at a time. It refuses — with
 * a plain reason — when a model file is missing, when the device has less free memory than [VoiceRemoval.MEMORY_BYTES]
 * ([memory] null = unknown, then it runs) or, before each window, less free storage than its work files and the m4a
 * files need. A stop keeps the finished windows and the next run starts at the first one not made; the work folder
 * goes once both files are made (and another source's work folder when a new run starts).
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
    /** A window's length and context in frames (tests use seconds). */
    private val windowFrames: Long = RemovalWindows.SIZE,
    private val marginFrames: Long = RemovalWindows.MARGIN,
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
            withContext(Dispatchers.IO) {
                // Another source's stopped run: its windows go, so one work folder at most is kept.
                work.parentFile?.listFiles()?.filter { it.isDirectory && it.name.endsWith(".work") && it != work }?.forEach { it.deleteRecursively() }
                work.mkdirs()
                voiceOut.parentFile?.mkdirs()
            }
            removeVoices(task, job, workDir, source, voiceOut, File(part), work, onProgress).also {
                if (it is RenderState.Done) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { work.deleteRecursively() }
            }
        } catch (e: java.io.IOException) {
            // A work file that cannot be written or ends early (a full disk, a stem shorter than the sound).
            RenderState.Failed("the voice removal work files could not be read or written (${e.message ?: e::class.simpleName})")
        }
    }

    private suspend fun removeVoices(task: MediaTaskJob, job: VoiceRemovalJob, workDir: String, source: String, voiceOut: File, part: File,
        work: File, onProgress: (Double) -> Unit): RenderState {
        val windows = RemovalWindows.of(task.durationMs * RATE / 1000, windowFrames, marginFrames)
        var count = 0
        for (w in windows) {
            count++
            val made = listOf("music", "voice").all { File(work, "${w.index}.$it.flac").isFile }
            if (!made) window(task, job, workDir, source, w, work) { onProgress((1 - JOIN) * (w.index + it) / windows.size) }?.let { return it }
            if (File(work, "${w.index}.end").exists()) break
        }
        // The windows in order, both stems encoded once.
        for (name in listOf("voice", "music")) {
            File(work, "$name.ffconcat").writeText("ffconcat version 1.0\n" + (0 until count).joinToString("") { "file '$it.$name.flac'\n" })
        }
        val voicePart = File(voiceOut.path.substringBeforeLast('.') + ".part.m4a")
        ff(encode(File(work, "voice.ffconcat"), voicePart), workDir, task.durationMs)?.let { voicePart.delete(); return it }
        withContext(Dispatchers.IO) { Files.move(voicePart.toPath(), voiceOut.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        ff(encode(File(work, "music.ffconcat"), part), workDir, task.durationMs)?.let { return it }
        onProgress(1.0)
        return RenderState.Done(part.path, 0, task.durationMs, null)
    }

    /** Window [w] into `<index>.music.flac` / `<index>.voice.flac` in [work]; null when it worked, else the failure. */
    private suspend fun window(task: MediaTaskJob, job: VoiceRemovalJob, workDir: String, source: String, w: RemovalWindow, work: File,
        progress: (Double) -> Unit): RenderState? {
        val bytes = (w.readTo - w.readFrom) * 8
        // This window's four work files and its FLAC pair, and the two m4a files (about 256 kb/s each).
        val need = 5 * bytes + 2 * task.durationMs * 32 + MARGIN_BYTES
        freeBytes(work.path)?.let { free -> if (free < need) return RenderState.Failed(lowStorage(free, need)) }
        val scratch = File(work, "scratch")
        withContext(Dispatchers.IO) { scratch.deleteRecursively(); scratch.mkdirs() }
        val original = File(scratch, "original.f32")
        val seek = if (w.readFrom > 0) listOf("-ss", seconds(w.readFrom)) else emptyList()
        val length = if (w.last) emptyList() else listOf("-t", seconds(w.readTo - w.readFrom))
        ff(listOf("-hide_banner", "-y", "-nostdin") + SourceSound.input(job.leadMs) + seek + listOf("-i", source, "-vn", "-af", SourceSound.ALIGN) + length +
            listOf("-ac", "2", "-ar", "$RATE", "-f", "f32le", original.path), workDir, task.durationMs)?.let { return it }
        progress(DECODE)
        val frames = original.length() / 8
        if (frames < 1) return RenderState.Failed("the file has no sound to separate")
        // The sound ends inside this window: it is the last, kept to its end.
        val ended = !w.last && frames < w.readTo - w.readFrom
        val keepFrom = w.keepFrom - w.readFrom
        val keepTo = if (w.last || ended) frames else w.keepTo - w.readFrom
        val least = if (w.index > 0) RemovalWindows.FADE else 1L
        if (keepTo - keepFrom < least) return RenderState.Failed("the sound ended before ${seconds(w.keepFrom)} s")
        val first = File(scratch, "spleeter.f32")
        val music = File(scratch, "music.f32")
        val voice = File(scratch, "voice.f32")
        F32(original).use { src ->
            F32(first, write = true).use { out ->
                engine(spleeter(job)) { sep -> VoiceRemoval.first(sep, frames, src::read, out::append) { progress(DECODE + FIRST * it) } }
            }
            F32(first).use { firstMusic -> F32(music, write = true).use { m -> F32(voice, write = true).use { v ->
                engine(uvr(job)) { u ->
                    VoiceRemoval.second(u, frames, src::read, firstMusic::read, { s -> m.append(s.musicLeft, s.musicRight); v.append(s.voiceLeft, s.voiceRight) }) {
                        progress(DECODE + FIRST + SECOND * it)
                    }
                }
            } } }
        }
        first.delete()
        original.delete()
        // The window's voice as the app mixes sound down for speech, then the VAD's stretches of it.
        val pcm = File(scratch, "voice16k.pcm")
        ff(listOf("-hide_banner", "-y", "-nostdin") + raw(voice) + listOf("-ac", "1", "-ar", "${OnDeviceSpeech.RATE}", "-f", "s16le", pcm.path), workDir, task.durationMs)
            ?.let { return it }
        val samples = withContext(Dispatchers.IO) { readPcm16(pcm) }
        pcm.delete()
        val duck = Duck(stretches(job, samples), job.db)
        F32(music, write = true, append = false).use { it.inPlace(duck::apply) }
        progress(DECODE + FIRST + SECOND + VAD)
        // The seam: the window before's last 50 ms fade out under this one's first; this one's last 50 ms are kept for the next.
        val end = if (w.last || ended) keepTo else keepTo - RemovalWindows.FADE
        for ((f32, name) in listOf(music to "music", voice to "voice")) {
            F32(f32, write = true, append = false).use { s ->
                if (w.index > 0) F32(File(work, "${w.index - 1}.$name.tail.f32")).use { t -> s.fadeIn(keepFrom, t) }
                if (end < keepTo) {
                    val tail = File(work, "${w.index}.$name.tail.f32")
                    val tmp = File(work, "${w.index}.$name.tail.part")
                    F32(tmp, write = true).use { t -> s.read(end, RemovalWindows.FADE.toInt()).let { (l, r) -> t.append(l, r) } }
                    withContext(Dispatchers.IO) { Files.move(tmp.toPath(), tail.toPath(), StandardCopyOption.REPLACE_EXISTING) }
                }
            }
        }
        if (ended) withContext(Dispatchers.IO) { File(work, "${w.index}.end").createNewFile() }
        for ((f32, name) in listOf(music to "music", voice to "voice")) {
            val tmp = File(work, "${w.index}.$name.part.flac")
            ff(listOf("-hide_banner", "-y", "-nostdin") + raw(f32) + listOf("-af", "atrim=start_sample=$keepFrom:end_sample=$end",
                "-c:a", "flac", "-sample_fmt", "s16", tmp.path), workDir, task.durationMs)?.let { return it }
            withContext(Dispatchers.IO) { Files.move(tmp.toPath(), File(work, "${w.index}.$name.flac").toPath(), StandardCopyOption.REPLACE_EXISTING) }
        }
        withContext(Dispatchers.IO) { scratch.deleteRecursively() }
        return null
    }

    /** ffmpeg once; null when it worked, else the failure as a state. */
    private suspend fun ff(args: List<String>, workDir: String, durationMs: Long): RenderState? =
        when (val r = ffmpeg.render(args, workDir, durationMs)) {
            is FfmpegRunner.Outcome.Rendered -> null
            is FfmpegRunner.Outcome.CannotStart -> RenderState.Failed("ffmpeg cannot start: ${r.message}")
            is FfmpegRunner.Outcome.Failed -> RenderState.Failed(if (r.timedOut) "ffmpeg took too long and was stopped" else "ffmpeg failed (exit ${r.exitCode})", r.tail)
        }

    /** The windows of [list] joined and encoded once into m4a. */
    private fun encode(list: File, to: File) = listOf("-hide_banner", "-y", "-nostdin", "-f", "concat", "-i", list.path,
        "-c:a", "aac", "-b:a", VoiceRemovalJob.BITRATE, "-movflags", "+faststart", "-f", "mp4", to.path)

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

        /** Frames [at] … of this file, the whole of [earlier] faded out under them. */
        fun fadeIn(at: Long, earlier: F32) {
            val n = earlier.frames.toInt()
            val (el, er) = earlier.read(0, n)
            val (l, r) = read(at, n)
            RemovalWindows.crossfade(el, l)
            RemovalWindows.crossfade(er, r)
            put(at, l, r)
        }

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
         * 16-bit little-endian mono [pcm] (one window's voice, about 20 MB) as samples, read in 64 KB pieces straight
         * into the array.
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
        /** Room left beside the work files (the VAD's copy, the lists). */
        private const val MARGIN_BYTES = 200L * 1024 * 1024
        // Progress by where the time goes (sandbox, 2 cores: Spleeter ≈ 46 s, UVR ≈ 220 s per 600 s).
        private const val DECODE = 0.03
        private const val FIRST = 0.17
        private const val SECOND = 0.7
        private const val VAD = 0.03
        /** Joining the windows into the two m4a files, of the whole run. */
        private const val JOIN = 0.03

        /** [frames] of 44.1 kHz as seconds for `-ss` / `-t` (to the microsecond). */
        private fun seconds(frames: Long): String = (frames * 1_000_000 / RATE).let { "${it / 1_000_000}.${(it % 1_000_000).toString().padStart(6, '0')}" }

        private fun raw(f: File) = listOf("-f", "f32le", "-ar", "$RATE", "-ac", "2", "-i", f.path)

        private fun gb(b: Long) = "%.1f GB".format(b / 1e9)

        fun lowMemory(free: Long) = "not enough free memory for voice removal: ${gb(free)} free, ${gb(VoiceRemoval.MEMORY_BYTES)} needed"

        fun lowStorage(free: Long, need: Long) = "not enough free storage for voice removal: ${gb(free)} free, ${gb(need)} needed"
    }
}
