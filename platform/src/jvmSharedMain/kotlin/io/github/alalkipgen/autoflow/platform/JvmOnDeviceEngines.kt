package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceEngines
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceOcr
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceSpeech
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceVad
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceVoice

/**
 * The on-device engines on sherpa-onnx — one class for Android, Windows and Linux: [SherpaSpeech], [PaddleOcr] and
 * [NaraMiniVoice] (and the [ClonedVoice]) once their models are ready, each kept (and its models loaded) for the next job while the files stay the
 * same; a new model list gives a new engine and frees the old one.
 */
class JvmOnDeviceEngines(
    /** The clone's program where the app carries it (a phone: `libllamatts.so` in the native library folder); null on Desktop. */
    private val bundledClone: java.io.File? = null,
) : OnDeviceEngines {
    private var speech: Pair<String, SherpaSpeech>? = null
    private var ocr: Pair<String, PaddleOcr>? = null
    private var voice: Pair<String, NaraMiniVoice>? = null
    private var cloned: Pair<String, ClonedVoice>? = null

    @Synchronized
    override fun speech(store: OnDeviceModelStore, catalog: OnDeviceCatalog, lang: String?, model: String?): OnDeviceSpeech? {
        val pair = catalog.asrPairFor(lang, model).takeIf { store.ready(it) } ?: return null
        val key = pair.joinToString("|") { m -> m.id + m.files.joinToString(",") { it.sha256 } }
        speech?.takeIf { it.first == key }?.let { return it.second }
        speech?.second?.close()
        speech = null
        return SherpaSpeech.from(store, catalog, lang = lang, model = model)?.also { speech = key to it }
    }

    @Synchronized
    override fun ocr(store: OnDeviceModelStore, catalog: OnDeviceCatalog): OnDeviceOcr? {
        val model = catalog.forTask(io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel.OCR)?.takeIf { store.ready(listOf(it)) } ?: return null
        val key = model.id + model.files.joinToString(",") { it.sha256 }
        ocr?.takeIf { it.first == key }?.let { return it.second }
        ocr?.second?.close()
        return PaddleOcr.from(store, catalog)?.also { ocr = key to it }
    }

    /** The VAD alone — a [SherpaSpeech] with no ASR files, made per call and freed by [OnDeviceVad.close]. */
    override fun vad(store: OnDeviceModelStore, catalog: OnDeviceCatalog): OnDeviceVad? {
        val model = catalog.forTask(io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel.VAD)?.takeIf { store.ready(listOf(it)) } ?: return null
        val file = model.files.firstOrNull { it.name.endsWith(".onnx") } ?: return null
        val speech = SherpaSpeech("", "", store.path(model, file))
        return object : OnDeviceVad {
            override suspend fun stretches(samples: ShortArray): List<Pair<Int, Int>> = speech.stretchesOf(samples)
            override fun close() = speech.close()
        }
    }

    /**
     * One voice loaded at a time (≈ 600 MB while it speaks): another voice frees the one before. The cloned voice
     * ([OnDeviceCatalog.clonePair]) loads nothing here — its program runs per take — and is made again when its
     * reference clip changes.
     */
    @Synchronized
    override fun voice(store: OnDeviceModelStore, catalog: OnDeviceCatalog, id: String): OnDeviceVoice? {
        val clone = catalog.clonePair
        if (clone.firstOrNull()?.id == id) {
            val ref = java.io.File(store.myVoice())
            val key = clone.joinToString("|") { m -> m.id + m.files.joinToString(",") { it.sha256 } } + "|" + ref.lastModified() + ":" + ref.length()
            cloned?.takeIf { it.first == key }?.let { return it.second }
            cloned = null
            return ClonedVoice.from(store, clone, bundledClone)?.also { cloned = key to it }
        }
        val pair = catalog.voicePair(id).takeIf { store.ready(it) } ?: return null
        val key = pair.joinToString("|") { m -> m.id + m.files.joinToString(",") { it.sha256 } }
        voice?.takeIf { it.first == key }?.let { return it.second }
        voice?.second?.close()
        voice = null
        return NaraMiniVoice.from(store, pair)?.also { voice = key to it }
    }
}
