package io.github.alalkipgen.autoflow.core.ondevice

/**
 * The on-device engines of this build: `:platform`'s `JvmOnDeviceEngines` on Android, Windows and Linux (the
 * same shared Kotlin), none in tests or a build without sherpa-onnx. Each gives null until its models are downloaded
 * and checked ([OnDeviceModelStore.ready]).
 */
interface OnDeviceEngines {
    /** SenseVoice + Silero VAD ([OnDeviceCatalog.asrPair]); kept loaded between calls. */
    fun speech(store: OnDeviceModelStore, catalog: OnDeviceCatalog): OnDeviceSpeech?

    /** PP-OCRv5 mobile ([OnDeviceModel.OCR]); kept loaded between calls. */
    fun ocr(store: OnDeviceModelStore, catalog: OnDeviceCatalog): OnDeviceOcr?

    /** Silero VAD alone ([OnDeviceModel.VAD], how much of a film is speech); null until it is ready. */
    fun vad(store: OnDeviceModelStore, catalog: OnDeviceCatalog): OnDeviceVad? = null
}

/**
 * Where on-device is offered (only what passed its gate, no bar moved after a run): speech for Chinese only
 * (en, ja and ko stay on Gemini), burned-in subtitles for Chinese only (the on-device OCR gate — English and
 * the rest stay on Gemini with the changed-strips dedupe). The codes are `transcribe.languages` entries.
 */
object OnDeviceOffer {
    val SPEECH_LANGS: Set<String> = setOf("zh")
    val OCR_LANGS: Set<String> = setOf("zh")

    fun speech(lang: String?): Boolean = lang in SPEECH_LANGS
    fun ocr(lang: String?): Boolean = lang in OCR_LANGS
}
