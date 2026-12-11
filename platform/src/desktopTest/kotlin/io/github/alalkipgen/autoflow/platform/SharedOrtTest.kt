package io.github.alalkipgen.autoflow.platform

import com.sun.jna.Platform
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.Kernel32Util
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * ONNX models run on sherpa-onnx's own ONNX Runtime through the C API — one runtime in the process
 * (Linux: one mapped file; Windows: one `onnxruntime.dll` module). Runs on the Linux `check` job and the Windows job.
 * The model is a tiny graph written here, so nothing is downloaded.
 */
class SharedOrtTest {
    @Test
    fun theRuntimeIsSherpaOnnxsOwn() {
        val ort = SharedOrt.get()
        assertEquals("1.28.2", ort.version)
        assertSame(ort, SharedOrt.get())
        assertEquals(1, loadedRuntimes().size, "ONNX Runtime libraries in this process: ${loadedRuntimes()}")
    }

    @Test
    fun aModelRunsWithADynamicWidth() {
        SharedOrt.get().open(reluTimesTwo()).use { model ->
            assertEquals(listOf("x"), model.inputs)
            assertEquals(listOf("y"), model.outputs)
            val out = model.run(floatArrayOf(-1f, 0.5f, 2f, -3f, 4f, 0f), longArrayOf(1, 2, 3))
            assertContentEquals(longArrayOf(1, 2, 3), out.shape)
            assertContentEquals(floatArrayOf(0f, 1f, 4f, 0f, 8f, 0f), out.data)
            val wide = model.run(FloatArray(2 * 40) { it - 40f }, longArrayOf(1, 2, 40))
            assertContentEquals(longArrayOf(1, 2, 40), wide.shape)
            assertEquals(78f, wide.data.last())
        }
        assertEquals(1, loadedRuntimes().size)
    }

    @Test
    fun errorsComeBackAsExceptionsNotCrashes() {
        val ort = SharedOrt.get()
        val bad = assertFailsWith<OrtException> { ort.open(byteArrayOf(1, 2, 3, 4)) }
        assertTrue(bad.message!!.isNotBlank())
        ort.open(reluTimesTwo()).use { model ->
            assertFailsWith<OrtException> { model.run(FloatArray(4), longArrayOf(1, 4)) } // rank 2, the model takes rank 3
            assertFailsWith<IllegalArgumentException> { model.run(FloatArray(5), longArrayOf(1, 2, 3)) }
            model.close()
            assertFailsWith<OrtException> { model.run(FloatArray(6), longArrayOf(1, 2, 3)) }
        }
    }

    @Test
    fun aFileLoadsByPathEvenWithANonAsciiName() {
        val dir = kotlin.io.path.createTempDirectory("ort").toFile()
        try {
            val file = File(File(dir, "မော်ဒယ် é").apply { mkdirs() }, "relu.onnx").apply { writeBytes(reluTimesTwo()) }
            SharedOrt.get().open(file, threads = 2).use { model ->
                assertContentEquals(floatArrayOf(2f, 0f), model.run(floatArrayOf(1f, -1f), longArrayOf(1, 2, 1)).data)
            }
            assertFailsWith<OrtException> { SharedOrt.get().open(File(dir, "missing.onnx")) }
            val junk = File(dir, "junk.onnx").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            assertFailsWith<OrtException> { SharedOrt.get().open(junk) }
        } finally {
            dir.deleteRecursively()
        }
        assertEquals(1, loadedRuntimes().size)
    }

    @Test
    fun int64AndFloatTensorsGoInAndComeOutByName() {
        SharedOrt.get().open(twoInTwoOut()).use { model ->
            assertEquals(listOf("tokens", "scale"), model.inputs)
            assertEquals(listOf("twice", "scaled"), model.outputs)
            val out = model.run(mapOf(
                "scale" to OrtTensor(floatArrayOf(0.5f, 1f, 2f), longArrayOf(1, 3)),
                "tokens" to OrtTensor(longArrayOf(3, 5_000_000_000L, -7), longArrayOf(1, 3)),
            ))
            assertContentEquals(longArrayOf(6, 10_000_000_000L, -14), out.getValue("twice").longs)
            assertContentEquals(longArrayOf(1, 3), out.getValue("twice").shape)
            assertContentEquals(floatArrayOf(1.5f, 5e9f, -14f), out.getValue("scaled").data)
            val one = model.run(mapOf("tokens" to OrtTensor(longArrayOf(1), longArrayOf(1, 1)), "scale" to OrtTensor(floatArrayOf(3f), longArrayOf(1, 1))),
                listOf("scaled"))
            assertEquals(setOf("scaled"), one.keys)
            assertContentEquals(floatArrayOf(3f), one.getValue("scaled").data)
            assertFailsWith<OrtException> { model.run(mapOf("tokens" to OrtTensor(longArrayOf(1), longArrayOf(1, 1)))) } // scale missing
            assertFailsWith<IllegalArgumentException> { OrtTensor(longArrayOf(1, 2), longArrayOf(1, 3)) }
        }
    }

    /** Distinct ONNX Runtime library files loaded into this process. */
    private fun loadedRuntimes(): Set<String> = if (Platform.isWindows()) {
        Kernel32Util.getModules(Kernel32.INSTANCE.GetCurrentProcessId())
            .filter { it.szModule().equals("onnxruntime.dll", ignoreCase = true) }.map { it.szExePath() }.toSet()
    } else {
        File("/proc/self/maps").readLines().map { it.substringAfterLast(' ') }.filter { "libonnxruntime" in it }.toSet()
    }

    companion object {
        /** `y = Relu(x) * 2` for `x` float [1, 2, w] (w dynamic), as ONNX protobuf bytes (IR 8, opset 13). */
        fun reluTimesTwo(): ByteArray {
            fun valueInfo(name: String) = Proto().str(1, name).msg(2, Proto().msg(1, Proto().int(1, 1).msg(2, Proto()
                .msg(1, Proto().int(1, 1)).msg(1, Proto().int(1, 2)).msg(1, Proto().str(2, "w")))))
            val two = Proto().int(1, 1).int(2, 1).str(8, "two").bytes(9, java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putFloat(2f).array())
            val graph = Proto()
                .msg(1, Proto().str(1, "x").str(2, "r").str(3, "relu").str(4, "Relu"))
                .msg(1, Proto().str(1, "r").str(1, "two").str(2, "y").str(3, "mul").str(4, "Mul"))
                .str(2, "g").msg(5, two).msg(11, valueInfo("x")).msg(12, valueInfo("y"))
            return Proto().int(1, 8).msg(7, graph).msg(8, Proto().str(1, "").int(2, 13)).toByteArray()
        }

        /**
         * `twice = tokens + tokens` (int64) and `scaled = Cast(tokens) * scale` (float) for `tokens` int64 [1, n] and
         * `scale` float [1, n] — the shapes and types of a TTS encoder's inputs.
         */
        fun twoInTwoOut(): ByteArray {
            fun valueInfo(name: String, type: Long) = Proto().str(1, name).msg(2, Proto().msg(1, Proto().int(1, type).msg(2, Proto()
                .msg(1, Proto().int(1, 1)).msg(1, Proto().str(2, "n")))))
            val toFloat = Proto().str(1, "to").int(3, 1).int(20, 2)
            val graph = Proto()
                .msg(1, Proto().str(1, "tokens").str(1, "tokens").str(2, "twice").str(3, "add").str(4, "Add"))
                .msg(1, Proto().str(1, "tokens").str(2, "f").str(3, "cast").str(4, "Cast").msg(5, toFloat))
                .msg(1, Proto().str(1, "f").str(1, "scale").str(2, "scaled").str(3, "mul").str(4, "Mul"))
                .str(2, "g").msg(11, valueInfo("tokens", 7)).msg(11, valueInfo("scale", 1))
                .msg(12, valueInfo("twice", 7)).msg(12, valueInfo("scaled", 1))
            return Proto().int(1, 8).msg(7, graph).msg(8, Proto().str(1, "").int(2, 13)).toByteArray()
        }
    }

    /** Just enough protobuf to write an ONNX model. */
    private class Proto {
        private val out = ByteArrayOutputStream()
        private fun varint(v: Long) { var x = v; while (x and 0x7FL.inv() != 0L) { out.write(((x and 0x7F) or 0x80).toInt()); x = x ushr 7 }; out.write(x.toInt()) }
        fun int(field: Int, v: Long) = apply { varint((field shl 3).toLong()); varint(v) }
        fun bytes(field: Int, b: ByteArray) = apply { varint(((field shl 3) or 2).toLong()); varint(b.size.toLong()); out.write(b) }
        fun str(field: Int, s: String) = bytes(field, s.toByteArray())
        fun msg(field: Int, m: Proto) = bytes(field, m.toByteArray())
        fun toByteArray(): ByteArray = out.toByteArray()
    }
}
