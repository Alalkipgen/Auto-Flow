package io.github.alalkipgen.autoflow.platform

import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Each speech model family finds its files by name; a missing one gives null. */
class SpeechModelFilesTest {
    @Test
    fun filesByFamily() {
        assertEquals(listOf("model.int8.onnx", "tokens.txt", "", ""), SherpaSpeech.modelFiles(OnDeviceModel.SENSE_VOICE, listOf("model.int8.onnx", "tokens.txt")))
        assertEquals(listOf("encoder.int8.onnx", "tokens.txt", "decoder.int8.onnx", "joiner.int8.onnx"),
            SherpaSpeech.modelFiles(OnDeviceModel.NEMO_TRANSDUCER, listOf("decoder.int8.onnx", "encoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")))
        assertEquals(listOf("parakeet-encoder.int8.onnx", "parakeet-tokens.txt", "parakeet-decoder.int8.onnx", "parakeet-joiner.int8.onnx"),
            SherpaSpeech.modelFiles(OnDeviceModel.NEMO_TRANSDUCER, listOf("parakeet-encoder.int8.onnx", "parakeet-decoder.int8.onnx", "parakeet-joiner.int8.onnx", "parakeet-tokens.txt")),
            "names are unique across models, so each carries the model's name")
        assertNull(SherpaSpeech.modelFiles(OnDeviceModel.NEMO_TRANSDUCER, listOf("encoder.int8.onnx", "tokens.txt")))
        assertNull(SherpaSpeech.modelFiles(OnDeviceModel.OMNILINGUAL_CTC, listOf("acoustic.onnx")), "no tokens")
        assertEquals(listOf("whisper-small-encoder.int8.onnx", "whisper-small-tokens.txt", "whisper-small-decoder.int8.onnx", ""),
            SherpaSpeech.modelFiles(OnDeviceModel.WHISPER, listOf("whisper-small-decoder.int8.onnx", "whisper-small-encoder.int8.onnx", "whisper-small-tokens.txt")))
        assertNull(SherpaSpeech.modelFiles(OnDeviceModel.WHISPER, listOf("whisper-small-encoder.int8.onnx", "whisper-small-tokens.txt")), "no decoder")
        assertEquals("hi", SherpaSpeech.whisperLanguage("HI"))
        assertEquals("", SherpaSpeech.whisperLanguage("auto"), "Whisper detects")
        assertEquals("", SherpaSpeech.whisperLanguage("my"))
        val qwen = listOf("qwen3-asr-0.6b-conv-frontend.onnx", "qwen3-asr-0.6b-encoder.int8.onnx", "qwen3-asr-0.6b-decoder.int8.onnx") + SherpaSpeech.QWEN3_TOKENIZER
        assertEquals(listOf("qwen3-asr-0.6b-encoder.int8.onnx", "vocab.json", "qwen3-asr-0.6b-decoder.int8.onnx", "qwen3-asr-0.6b-conv-frontend.onnx"),
            SherpaSpeech.modelFiles(OnDeviceModel.QWEN3_ASR, qwen))
        assertNull(SherpaSpeech.modelFiles(OnDeviceModel.QWEN3_ASR, qwen - "merges.txt"), "the tokenizer is incomplete")
    }
}
