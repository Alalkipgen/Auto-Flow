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
        assertNull(SherpaSpeech.modelFiles(OnDeviceModel.NEMO_TRANSDUCER, listOf("encoder.int8.onnx", "tokens.txt")))
        assertNull(SherpaSpeech.modelFiles(OnDeviceModel.OMNILINGUAL_CTC, listOf("acoustic.onnx")), "no tokens")
    }
}
