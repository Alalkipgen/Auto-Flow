package io.github.alalkipgen.autoflow.platform

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.Pointer
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSeparation
import io.github.alalkipgen.autoflow.core.ondevice.Stems
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * On-device vocal separation (Phase 15 F3d, D-213): Spleeter 2-stem (Deezer, MIT; sherpa-onnx's int8 export) through
 * sherpa-onnx's **C API** (`SherpaOnnxCreateOfflineSourceSeparation`; its Java API has no separation), called with JNA
 * — the same Kotlin on Android, Windows and Linux. The C API library links to `libonnxruntime.so` / `onnxruntime.dll`
 * by name and is loaded only after sherpa-onnx's Java API has loaded that runtime, so the loader reuses it (one runtime,
 * D-207; the release's copy is the same file byte for byte). Each window ([OnDeviceSeparation.separate]) is copied in,
 * separated and copied out; `SeparationWindows` walks a film through. Not offered in the app until G-SEP passes.
 */
class SherpaSeparation private constructor(private val api: NativeLibrary, private var engine: Pointer?) : OnDeviceSeparation, AutoCloseable {
    override suspend fun separate(left: FloatArray, right: FloatArray): Stems = withContext(Dispatchers.Default) { process(left, right) }

    @Synchronized
    private fun process(left: FloatArray, right: FloatArray): Stems {
        require(left.size == right.size && left.isNotEmpty()) { "both channels, the same length" }
        val ss = engine ?: error("separation closed")
        val n = left.size
        val l = Memory(n * 4L).apply { write(0, left, 0, n) }
        val r = Memory(n * 4L).apply { write(0, right, 0, n) }
        val channels = Memory(2L * P).apply { setPointer(0, l); setPointer(P, r) }
        val out = api.getFunction("SherpaOnnxOfflineSourceSeparationProcess")
            .invokePointer(arrayOf<Any?>(ss, channels, 2, n, OnDeviceSeparation.SAMPLE_RATE))
        check(l.size() + r.size() > 0) // keeps the input reachable until the call is back
        if (out == null) error("separation gave nothing")
        try {
            check(out.getInt(P) == 2) { "Spleeter 2-stem gives two stems, got ${out.getInt(P)}" }
            // SherpaOnnxSourceSeparationStem { float **samples; int32 num_channels; int32 n } × 2: vocals, accompaniment.
            fun channel(stem: Int, c: Int): FloatArray {
                val s = out.getPointer(0).share(stem * (P + 8L))
                val got = s.getInt(P + 4L)
                return FloatArray(n).also { s.getPointer(0).getPointer(c * P).read(0, it, 0, minOf(got, n)) }
            }
            return Stems(channel(0, 0), channel(0, 1), channel(1, 0), channel(1, 1))
        } finally {
            api.getFunction("SherpaOnnxDestroySourceSeparationOutput").invokeVoid(arrayOf<Any?>(out))
        }
    }

    @Synchronized
    override fun close() {
        engine?.let { api.getFunction("SherpaOnnxDestroyOfflineSourceSeparation").invokeVoid(arrayOf<Any?>(it)) }
        engine = null
    }

    companion object {
        private val P = Native.POINTER_SIZE.toLong()
        private const val VERSION = "2.0.1"

        /** Spleeter's two models; throws when the engine cannot load them. */
        fun open(vocals: File, accompaniment: File, threads: Int = SherpaSpeech.defaultThreads()): SherpaSeparation {
            require(vocals.isFile && accompaniment.isFile) { "missing model file" } // sherpa-onnx stops the process on a missing file
            val api = capi()
            fun utf8(s: String) = s.toByteArray().let { b -> Memory(b.size + 1L).apply { write(0, b, 0, b.size); setByte(b.size.toLong(), 0) } }
            val v = utf8(vocals.absolutePath)
            val a = utf8(accompaniment.absolutePath)
            val cpu = utf8("cpu")
            // SherpaOnnxOfflineSourceSeparationConfig { spleeter { vocals; accompaniment }; uvr { model }; num_threads; debug; provider }
            val config = Memory(4 * P + 8).apply {
                clear(); setPointer(0, v); setPointer(P, a); setInt(3 * P, threads); setInt(3 * P + 4, 0); setPointer(3 * P + 8, cpu)
            }
            val engine: Pointer? = api.getFunction("SherpaOnnxCreateOfflineSourceSeparation").invokePointer(arrayOf<Any?>(config))
            check(v.size() + a.size() + cpu.size() > 0) // keeps the strings reachable until the call is back
            return SherpaSeparation(api, engine ?: error("sherpa-onnx could not load the separation models"))
        }

        /** Spleeter from [store], or null until it is downloaded and checked. */
        fun from(store: OnDeviceModelStore, catalog: OnDeviceCatalog): SherpaSeparation? {
            val model = catalog.forTask(OnDeviceModel.SEPARATION)?.takeIf { store.ready(listOf(it)) } ?: return null
            val vocals = model.files.firstOrNull { it.name.startsWith("vocals") } ?: return null
            val accompaniment = model.files.firstOrNull { it.name.startsWith("accompaniment") } ?: return null
            return open(File(store.path(model, vocals)), File(store.path(model, accompaniment)))
        }

        @Volatile private var lib: NativeLibrary? = null

        /** sherpa-onnx's C API library, after its Java API (and so its ONNX Runtime) is loaded; one per process. */
        fun capi(): NativeLibrary = lib ?: synchronized(this) {
            lib ?: run {
                SherpaSpeech.engineVersion()
                NativeLibrary.getInstance(libraryPath())
            }.also { lib = it }
        }

        /** Android: the APK's own copy; desktop: the build's copy (`:platform` resources), written once to a temp folder. */
        private fun libraryPath(): String {
            if (Platform.isAndroid()) {
                val loader = SherpaSeparation::class.java.classLoader!!
                return loader.javaClass.getMethod("findLibrary", String::class.java).invoke(loader, "sherpa-onnx-c-api") as String?
                    ?: error("libsherpa-onnx-c-api.so is not in the APK")
            }
            val name = if (Platform.isWindows()) "sherpa-onnx-c-api.dll" else "libsherpa-onnx-c-api.so"
            val bytes = SherpaSeparation::class.java.getResourceAsStream("/sherpa-onnx-c-api/$name")?.use { it.readBytes() }
                ?: error("$name is not in this build")
            val file = File(System.getProperty("java.io.tmpdir"), "autoflow-sherpa-onnx-c-api-$VERSION/$name")
            if (!file.isFile || file.length() != bytes.size.toLong()) {
                file.parentFile.mkdirs()
                val part = File(file.parentFile, "$name.${System.nanoTime()}.part")
                part.writeBytes(bytes)
                if (!part.renameTo(file)) { file.delete(); check(part.renameTo(file)) { "could not write $file" } }
            }
            return file.absolutePath
        }
    }
}
