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
 * On-device vocal separation: Spleeter 2-stem (Deezer, MIT; sherpa-onnx's int8 export) through
 * sherpa-onnx's **C API** (`SherpaOnnxCreateOfflineSourceSeparation`; its Java API has no separation), called with JNA
 * — the same Kotlin on Android, Windows and Linux. The C API library links to `libonnxruntime.so` / `onnxruntime.dll`
 * by name and is loaded only after sherpa-onnx's Java API has loaded that runtime, so the loader reuses it (one runtime,
 * the shared ONNX runtime; the release's copy is the same file byte for byte). Each window ([OnDeviceSeparation.separate]) is copied in,
 * separated and copied out; `SeparationWindows` walks a film through. F3d-3 adds UVR-MDX-Net ([openUvr]), the second
 * engine of `VoiceRemoval`. Not offered in the app until the voice removal gate passes.
 */
class SherpaSeparation private constructor(private val api: NativeLibrary, private var engine: Pointer?) : OnDeviceSeparation, AutoCloseable {
    override suspend fun separate(left: FloatArray, right: FloatArray): Stems = withContext(Dispatchers.Default) { process(left, right) }

    @Synchronized
    private fun process(left: FloatArray, right: FloatArray): Stems {
        require(left.size == right.size && left.isNotEmpty()) { "both channels, the same length" }
        val ss = engine ?: error("separation closed")
        val n = left.size
        return NativeBuffers().use { buffers ->
            val l = buffers.of(n * 4L).apply { write(0, left, 0, n) }
            val r = buffers.of(n * 4L).apply { write(0, right, 0, n) }
            val channels = buffers.of(2L * P).apply { setPointer(0, l); setPointer(P, r) }
            val out = api.getFunction("SherpaOnnxOfflineSourceSeparationProcess")
                .invokePointer(arrayOf<Any?>(ss, channels, 2, n, OnDeviceSeparation.SAMPLE_RATE)) ?: error("separation gave nothing")
            try {
                check(out.getInt(P) == 2) { "two stems expected, got ${out.getInt(P)}" }
                // SherpaOnnxSourceSeparationStem { float **samples; int32 num_channels; int32 n } × 2: the voice, the rest.
                fun channel(stem: Int, c: Int): FloatArray {
                    val s = out.getPointer(0).share(stem * (P + 8L))
                    val got = s.getInt(P + 4L)
                    return FloatArray(n).also { s.getPointer(0).getPointer(c * P).read(0, it, 0, minOf(got, n)) }
                }
                Stems(channel(0, 0), channel(0, 1), channel(1, 0), channel(1, 1))
            } finally {
                api.getFunction("SherpaOnnxDestroySourceSeparationOutput").invokeVoid(arrayOf<Any?>(out))
            }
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
            return create(threads, vocals, accompaniment, null)
        }

        /** A UVR-MDX-Net model (F3d-3); throws when the engine cannot load it. */
        fun openUvr(model: File, threads: Int = SherpaSpeech.defaultThreads()): SherpaSeparation {
            require(model.isFile) { "missing model file" }
            return create(threads, null, null, model)
        }

        private fun create(threads: Int, vocals: File?, accompaniment: File?, uvr: File?): SherpaSeparation {
            val api = capi()
            // The engine copies the config and its strings, so they are freed as soon as it is made.
            val engine: Pointer? = NativeBuffers().use { buffers ->
                fun utf8(s: String) = s.toByteArray().let { b -> buffers.of(b.size + 1L).apply { write(0, b, 0, b.size); setByte(b.size.toLong(), 0) } }
                val strings = listOfNotNull(vocals, accompaniment, uvr).associateWith { utf8(it.absolutePath) }
                val cpu = utf8("cpu")
                // SherpaOnnxOfflineSourceSeparationConfig { spleeter { vocals; accompaniment }; uvr { model }; num_threads; debug; provider }
                val config = buffers.of(4 * P + 8).apply {
                    clear()
                    vocals?.let { setPointer(0, strings[it]) }; accompaniment?.let { setPointer(P, strings[it]) }; uvr?.let { setPointer(2 * P, strings[it]) }
                    setInt(3 * P, threads); setInt(3 * P + 4, 0); setPointer(3 * P + 8, cpu)
                }
                api.getFunction("SherpaOnnxCreateOfflineSourceSeparation").invokePointer(arrayOf<Any?>(config))
            }
            return SherpaSeparation(api, engine ?: error("sherpa-onnx could not load the separation models"))
        }

        /** The fix round's second engine (UVR-MDX-Net, the second separation model) from [store], or null until it is downloaded and checked. */
        fun uvrFrom(store: OnDeviceModelStore, catalog: OnDeviceCatalog): SherpaSeparation? {
            val model = catalog.models.filter { it.task == OnDeviceModel.SEPARATION }.getOrNull(1)?.takeIf { store.ready(listOf(it)) } ?: return null
            val file = model.files.firstOrNull { it.name.endsWith(".onnx") } ?: return null
            return openUvr(File(store.path(model, file)))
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
            // The same bytes, not only the same size: a damaged or other copy of the same length is written again.
            if (!file.isFile || file.length() != bytes.size.toLong() || !file.readBytes().contentEquals(bytes)) {
                file.parentFile.mkdirs()
                val part = File(file.parentFile, "$name.${System.nanoTime()}.part")
                part.writeBytes(bytes)
                if (!part.renameTo(file)) { file.delete(); check(part.renameTo(file)) { "could not write $file" } }
            }
            return file.absolutePath
        }
    }
}

/** The JNA buffers of one native call: [close] frees every one, also when the call or reading its result throws. */
internal class NativeBuffers : AutoCloseable {
    private val all = mutableListOf<Memory>()

    fun of(size: Long): Memory = Memory(size).also { all += it }

    override fun close() {
        all.forEach { it.close() }
        all.clear()
    }
}
