package io.github.alalkipgen.autoflow.core.ondevice

/**
 * The on-device engines of this build: `:platform`'s `JvmOnDeviceEngines` on Android, Windows and Linux (the
 * same shared Kotlin), none in tests or a build without sherpa-onnx. Each gives null until its models are downloaded
 * and checked ([OnDeviceModelStore.ready]).
 */
interface OnDeviceEngines {
    /**
     * [lang]'s speech model + Silero VAD ([OnDeviceCatalog.asrPairFor]; [model] = the speech model picked for [lang],
     * null or empty = the language's own); kept loaded between calls.
     */
    fun speech(store: OnDeviceModelStore, catalog: OnDeviceCatalog, lang: String? = null, model: String? = null): OnDeviceSpeech?

    /** PP-OCRv5 mobile ([OnDeviceModel.OCR]); kept loaded between calls. */
    fun ocr(store: OnDeviceModelStore, catalog: OnDeviceCatalog): OnDeviceOcr?

    /** Silero VAD alone ([OnDeviceModel.VAD], how much of a film is speech); null until it is ready. */
    fun vad(store: OnDeviceModelStore, catalog: OnDeviceCatalog): OnDeviceVad? = null

    /** Voice [id] with its lexicon ([OnDeviceCatalog.voicePair]); one voice kept loaded between calls. */
    fun voice(store: OnDeviceModelStore, catalog: OnDeviceCatalog, id: String): OnDeviceVoice? = null
}

/**
 * Where on-device is offered, read from each model's `gate` in `config/models.json` (a `transcribe.languages`
 * code → its verdict; no entry, not shown). [DEFAULT]: passed its gate, free first. [PASS]: passed, a choice
 * after Gemini. [BELOW]: under the bar but within twice the allowed error, a labeled choice after Gemini. A
 * choice is never picked by itself.
 */
object OnDeviceOffer {
    const val DEFAULT = "default"
    const val PASS = "pass"
    const val BELOW = "below"
    /** The verdicts, best first. */
    val VERDICTS = listOf(DEFAULT, PASS, BELOW)

    /** [model]'s verdict for [lang], or null where it is not offered. */
    fun verdict(model: OnDeviceModel?, lang: String?): String? = lang?.let { model?.gate?.get(it) }?.takeIf { it in VERDICTS }
}
