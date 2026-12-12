package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFile
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceEngines
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceOcr
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSpeech
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceVad
import io.github.alalkipgen.autoflow.media.audio.SpanPcm
import io.github.alalkipgen.autoflow.ui.dubbing.SpeakerSound
import kotlinx.coroutines.runBlocking

/**
 * On-device speech fakes: the Silero VAD model (downloaded with [vadReady], else never — [downloads] counts any fetch), a VAD that
 * hears [share] of every span as speech ([vadFails]: the engine throws while loading), and spans of 1 000 samples ([read]: each
 * span asked for; [fail] = not read).
 */
internal class SpeechShareFake(private val fs: InMemoryFileSystem = InMemoryFileSystem(), var share: Double = 0.1, vadReady: Boolean = true) {
    val read = mutableListOf<Pair<Long, Long>>()
    var downloads = 0
    var fail = false
    var vadFails = false
    val vad = OnDeviceModel("silero-vad", OnDeviceModel.VAD, "Silero VAD", license = "MIT", files = listOf(ModelFile("silero_vad.onnx", "https://x/vad", 2, "f".repeat(64))))
    val catalog = OnDeviceCatalog(models = listOf(vad))
    val store = OnDeviceModelStore(fs, "/app/models", object : ModelFiles {
        override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch {
            downloads++; fs.writeDurably(to, ByteArray(bytes.toInt())); return ModelFetch.Done
        }
        override fun deleteDir(dir: String) = true
    })

    init { if (vadReady) runBlocking { store.fetch(vad) }; downloads = 0 }

    val engines = object : OnDeviceEngines {
        override fun speech(store: OnDeviceModelStore, catalog: OnDeviceCatalog, lang: String?, model: String?): OnDeviceSpeech? = null
        override fun ocr(store: OnDeviceModelStore, catalog: OnDeviceCatalog): OnDeviceOcr? = null
        override fun vad(store: OnDeviceModelStore, catalog: OnDeviceCatalog): OnDeviceVad? =
            if (vadFails) throw IllegalStateException("model file damaged") else catalog.forTask(OnDeviceModel.VAD)?.takeIf { store.ready(listOf(it)) }?.let {
                object : OnDeviceVad {
                    override suspend fun stretches(samples: ShortArray) = listOf(0 to (samples.size * share).toInt())
                    override fun close() {}
                }
            }
    }

    val check = SpeechShareCheck(store, { catalog }, engines, null, fs, SpeakerSound { _, from, to, _ ->
        read += from to to
        if (fail) SpanPcm.Result.Failed("no sound") else SpanPcm.Result.Read(ShortArray(1_000), 16_000)
    })
}
