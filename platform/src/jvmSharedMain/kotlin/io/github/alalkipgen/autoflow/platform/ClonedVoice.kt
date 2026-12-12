package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.ondevice.CloneLevel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceVoice
import io.github.alalkipgen.autoflow.core.ondevice.SpokenAudio
import io.github.alalkipgen.autoflow.media.audio.PcmWav
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The cloned voice: VoxCPM2 run by llama.cpp's `llama-tts` as its own process, like ffmpeg, once per take, with the
 * reference clip (`--tts-speaker-file`) and the seed of its gate. The take is levelled by [CloneLevel] to the reference
 * clip's loudness; it has no word times (it is timed as a take without Edge's words is). The program runs in the
 * model's folder with relative paths and reads the text from a file, so a folder or a line with non-Latin letters
 * reaches it unchanged on Windows too. One take runs at a time. Desktop only: the model is over Android's memory split.
 */
class ClonedVoice internal constructor(
    private val program: File,
    private val folder: File,
    private val model: String,
    private val mmproj: String,
    private val reference: File,
    private val threads: Int = SherpaSpeech.defaultThreads(),
) : OnDeviceVoice {
    private val target: Double by lazy {
        PcmWav.parse(reference.readBytes())?.let { CloneLevel.target(it.samples, it.rate) } ?: ((CloneLevel.MIN_LUFS + CloneLevel.MAX_LUFS) / 2)
    }

    /** The program's arguments for one take: [text] read from [textFile], written to [out] (both relative to the model's folder). */
    internal fun command(textFile: String, out: String): List<String> = listOf(program.path, "-m", model, "-mm", mmproj,
        "--tts-speaker-file", relative(reference), "-f", textFile, "-o", out, "-c", CONTEXT, "-t", "$threads", "--seed", SEED)

    override suspend fun speak(text: String, speed: Double): SpokenAudio = ONE_AT_A_TIME.withLock { take(text) }

    private suspend fun take(text: String): SpokenAudio {
        val id = UUID.randomUUID().toString()
        val textFile = File(reference.parentFile, "line-$id.txt")
        val out = File(reference.parentFile, "take-$id.wav")
        try {
            textFile.writeText(text.trim(), Charsets.UTF_8)
            val r = ProcessRunner.run(command(relative(textFile), relative(out)), folder, TIMEOUT_MS, environment())
            val done = r as? ProcessRunner.Exec.Done ?: error("The voice program did not start: ${(r as ProcessRunner.Exec.CannotStart).message}")
            if (done.exitCode != 0 || !out.isFile) {
                error("The voice program stopped (exit ${done.exitCode}${if (done.timedOut) ", too slow" else ""}): " +
                    done.tail.lastOrNull { it.isNotBlank() }.orEmpty())
            }
            val wav = PcmWav.parse(out.readBytes()) ?: error("The voice program wrote no sound")
            return SpokenAudio(CloneLevel.level(wav.samples, wav.rate, target), wav.rate, emptyList())
        } finally {
            textFile.delete()
            out.delete()
        }
    }

    override fun close() = Unit

    private fun relative(f: File): String = folder.toPath().relativize(f.toPath()).toString()

    /** On Windows the program needs the Visual C++ runtime, which this app's Java runtime carries in its `bin` folder. */
    private fun environment(): Map<String, String> {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return emptyMap()
        val bin = File(System.getProperty("java.home").orEmpty(), "bin")
        return mapOf("PATH" to listOf(bin.path, System.getenv("PATH").orEmpty()).filter { it.isNotEmpty() }.joinToString(File.pathSeparator))
    }

    companion object {
        const val CONTEXT = "2048"
        const val SEED = "42"
        /** One take never runs longer than this (a long line runs ≈ 15 × its length on 2 cores). */
        const val TIMEOUT_MS = 30L * 60 * 1000
        private const val UNPACKED = ".unpacked"
        /** One take at a time in the whole app: each run of the program peaks at 4–5 GB. */
        private val ONE_AT_A_TIME = Mutex()

        /**
         * The voice for [pair] (the clone model, then this system's program) and [store]'s reference clip, or null until
         * all are here. The program's zip is unpacked once into `bin/` of its folder (again when the zip changes).
         */
        fun from(store: OnDeviceModelStore, pair: List<OnDeviceModel>): ClonedVoice? {
            val (clone, program) = pair.takeIf { it.size == 2 } ?: return null
            if (!store.ready(pair) || !store.hasMyVoice()) return null
            val gguf = clone.files.filter { it.name.endsWith(".gguf") }
            val mmproj = gguf.firstOrNull { it.name.startsWith("mmproj") } ?: return null
            val model = gguf.firstOrNull { it !== mmproj } ?: return null
            val zip = program.files.firstOrNull { it.name.endsWith(".zip") } ?: return null
            val bin = unpack(File(store.path(program, zip)), File(store.dir(program), "bin"), zip.sha256) ?: return null
            val exe = File(bin, if (program.os == OnDeviceModel.OS_WINDOWS_X64) "llama-tts.exe" else "llama-tts").takeIf { it.isFile } ?: return null
            return ClonedVoice(exe, File(store.dir(clone)), model.name, mmproj.name, File(store.myVoice()))
        }

        /**
         * [zip]'s files (flat names only — no folder, no `..`) in [into], executable; skipped when [into] already holds
         * this zip ([sha256] in its mark). Null when the zip cannot be read or holds a name with a folder.
         */
        internal fun unpack(zip: File, into: File, sha256: String): File? {
            val mark = File(into, UNPACKED)
            if (mark.isFile && mark.readText() == sha256) return into
            into.deleteRecursively()
            val ok = try {
                into.mkdirs()
                ZipFile(zip).use { z ->
                    z.entries().asSequence().filter { !it.isDirectory }.all { e ->
                        val name = e.name
                        val flat = !(name.contains('/') || name.contains('\\') || name.startsWith(".") || name.contains(".."))
                        if (flat) {
                            val f = File(into, name)
                            z.getInputStream(e).use { input -> f.outputStream().use { input.copyTo(it) } }
                            f.setExecutable(true, true)
                        }
                        flat
                    }
                }.also { if (it) mark.writeText(sha256) }
            } catch (_: Exception) {
                false
            }
            if (!ok) into.deleteRecursively()
            return into.takeIf { ok }
        }
    }
}
