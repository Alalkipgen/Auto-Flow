package io.github.alalkipgen.autoflow.core.ondevice

/**
 * The on-device engines of this build (F5 U-1): `:platform`'s `JvmOnDeviceEngines` on Android, Windows and Linux (the
 * same shared Kotlin), none in tests or a build without sherpa-onnx. Each gives null until its models are downloaded
 * and checked ([OnDeviceModelStore.ready]).
 */
interface OnDeviceEngines {
    /** SenseVoice + Silero VAD ([OnDeviceCatalog.asrPair]); kept loaded between calls. */
    fun speech(store: OnDeviceModelStore, catalog: OnDeviceCatalog): OnDeviceSpeech?

    /** PP-OCRv5 mobile ([OnDeviceModel.OCR]); kept loaded between calls. */
    fun ocr(store: OnDeviceModelStore, catalog: OnDeviceCatalog): OnDeviceOcr?

    /** Silero VAD alone ([OnDeviceModel.VAD], F5 U-3: how much of a film is speech); null until it is ready. */
    fun vad(store: OnDeviceModelStore, catalog: OnDeviceCatalog): OnDeviceVad? = null
}

/**
 * Where on-device is offered (R-1, R-5: only what passed its gate, no bar moved after a run): speech for Chinese only
 * (G-ASR, D-208 / D-211 — en, ja and ko stay on Gemini), burned-in subtitles for Chinese only (G-OCR, D-212 — English and
 * the rest stay on Gemini with C-1). The codes are `transcribe.languages` entries.
 */
object OnDeviceOffer {
    val SPEECH_LANGS: Set<String> = setOf("zh")
    val OCR_LANGS: Set<String> = setOf("zh")

    fun speech(lang: String?): Boolean = lang in SPEECH_LANGS
    fun ocr(lang: String?): Boolean = lang in OCR_LANGS
}
