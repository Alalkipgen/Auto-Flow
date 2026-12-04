package io.github.alalkipgen.autoflow.platform

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.StringArray
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference

/**
 * ONNX Runtime's C API on the one runtime sherpa-onnx has already loaded (Phase 15 F4a, D-207) — the same Kotlin on
 * Android, Windows and Linux, for ONNX models sherpa-onnx has no Java API for (on-device OCR).
 *
 * ONNX Runtime's own Java package cannot use that copy: its JNI library asks for the symbol version of the runtime it
 * was built with (`VERS_1.28.0` on Maven Central) and sherpa-onnx 2.0.1 ships 1.28.2 (`VERS_1.28.2`), which Linux's and
 * Android's loaders refuse — and a second runtime is what D-194 rules out. So the few calls a model needs go through
 * the C function table (`OrtGetApiBase` → `GetApi(28)`, indices from `onnxruntime_c_api.h`; the table only grows, so
 * they hold for later runtimes) with JNA. The library is looked up only among the loaded ones (`dlopen` with
 * `RTLD_NOLOAD`, `GetModuleHandleW`), so this never loads another copy.
 */
class SharedOrt private constructor(private val api: Pointer, val version: String) {
    private val env: Pointer
    private val cpu: Pointer
    private val allocator: Pointer

    init {
        val e = PointerByReference()
        check(call(CREATE_ENV, LOG_ERROR, "autoflow", e))
        env = e.value
        val m = PointerByReference()
        check(call(CREATE_CPU_MEMORY_INFO, ARENA_ALLOCATOR, MEM_TYPE_DEFAULT, m))
        cpu = m.value
        val a = PointerByReference()
        check(call(GET_ALLOCATOR_WITH_DEFAULT_OPTIONS, a))
        allocator = a.value
    }

    /** A session on [model] (the `.onnx` bytes: no path encoding to get wrong on any OS). */
    fun open(model: ByteArray, threads: Int = 1): OrtModel {
        val options = PointerByReference()
        check(call(CREATE_SESSION_OPTIONS, options))
        try {
            check(call(SET_INTRA_OP_NUM_THREADS, options.value, threads.coerceAtLeast(1)))
            check(call(SET_INTER_OP_NUM_THREADS, options.value, 1))
            val session = PointerByReference()
            Memory(model.size.toLong()).use { bytes ->
                bytes.write(0, model, 0, model.size)
                check(call(CREATE_SESSION_FROM_ARRAY, env, bytes, model.size.toLong(), options.value, session))
            }
            return runCatching { OrtModel(this, session.value) }.getOrElse { release(session.value); throw it }
        } finally {
            fn(RELEASE_SESSION_OPTIONS).invokeVoid(arrayOf<Any?>(options.value))
        }
    }

    internal fun names(session: Pointer, count: Int, nameAt: Int): List<String> {
        val n = LongByReference()
        check(call(count, session, n))
        return (0 until n.value).map { i ->
            val name = PointerByReference()
            check(call(nameAt, session, i, allocator, name))
            name.value.getString(0, "UTF-8").also { fn(ALLOCATOR_FREE).invokePointer(arrayOf<Any?>(allocator, name.value)) }
        }
    }

    internal fun run(session: Pointer, input: String, output: String, data: FloatArray, shape: LongArray): OrtOutput {
        Memory(data.size * 4L).use { values ->
            Memory(shape.size * 8L).use { dims ->
                values.write(0, data, 0, data.size)
                dims.write(0, shape, 0, shape.size)
                val tensor = PointerByReference()
                check(call(CREATE_TENSOR_WITH_DATA_AS_ORT_VALUE, cpu, values, data.size * 4L, dims, shape.size.toLong(), FLOAT, tensor))
                try {
                    Memory(Native.POINTER_SIZE.toLong()).use { ins ->
                        Memory(Native.POINTER_SIZE.toLong()).use { outs ->
                            ins.setPointer(0, tensor.value)
                            outs.setPointer(0, null)
                            check(call(RUN, session, null, StringArray(arrayOf(input), "UTF-8"), ins, 1L, StringArray(arrayOf(output), "UTF-8"), 1L, outs))
                            val result = outs.getPointer(0)
                            try {
                                return read(result)
                            } finally {
                                fn(RELEASE_VALUE).invokeVoid(arrayOf<Any?>(result))
                            }
                        }
                    }
                } finally {
                    fn(RELEASE_VALUE).invokeVoid(arrayOf<Any?>(tensor.value))
                }
            }
        }
    }

    internal fun release(session: Pointer) = fn(RELEASE_SESSION).invokeVoid(arrayOf<Any?>(session))

    private fun read(value: Pointer): OrtOutput {
        val info = PointerByReference()
        check(call(GET_TENSOR_TYPE_AND_SHAPE, value, info))
        try {
            val type = IntByReference()
            check(call(GET_TENSOR_ELEMENT_TYPE, info.value, type))
            if (type.value != FLOAT) throw OrtException("output is not float (ONNX element type ${type.value})")
            val n = LongByReference()
            check(call(GET_DIMENSIONS_COUNT, info.value, n))
            val shape = Memory(maxOf(1L, n.value) * 8).use { dims ->
                check(call(GET_DIMENSIONS, info.value, dims, n.value))
                dims.getLongArray(0, n.value.toInt())
            }
            val count = LongByReference()
            check(call(GET_TENSOR_SHAPE_ELEMENT_COUNT, info.value, count))
            val data = PointerByReference()
            check(call(GET_TENSOR_MUTABLE_DATA, value, data))
            return OrtOutput(shape, data.value.getFloatArray(0, count.value.toInt()))
        } finally {
            fn(RELEASE_TENSOR_TYPE_AND_SHAPE_INFO).invokeVoid(arrayOf<Any?>(info.value))
        }
    }

    private fun fn(index: Int): Function = Function.getFunction(api.getPointer(index.toLong() * Native.POINTER_SIZE))

    private fun call(index: Int, vararg args: Any?): Pointer? = fn(index).invokePointer(args)

    /** A non-null `OrtStatus*` is an error: its message, then the status freed. */
    private fun check(status: Pointer?) {
        if (status == null) return
        val message = fn(GET_ERROR_MESSAGE).invokeString(arrayOf<Any?>(status), false)
        fn(RELEASE_STATUS).invokeVoid(arrayOf<Any?>(status))
        throw OrtException(message ?: "ONNX Runtime error")
    }

    companion object {
        /** The C API version asked for: the pinned runtime's (sherpa-onnx 2.0.1 → ONNX Runtime 1.28.2). */
        const val API_VERSION = 28

        // OrtApi function indices (onnxruntime_c_api.h, API 28).
        private const val GET_ERROR_MESSAGE = 2
        private const val CREATE_ENV = 3
        private const val CREATE_SESSION_FROM_ARRAY = 8
        private const val RUN = 9
        private const val CREATE_SESSION_OPTIONS = 10
        private const val SET_INTRA_OP_NUM_THREADS = 24
        private const val SET_INTER_OP_NUM_THREADS = 25
        private const val SESSION_GET_INPUT_COUNT = 30
        private const val SESSION_GET_OUTPUT_COUNT = 31
        private const val SESSION_GET_INPUT_NAME = 36
        private const val SESSION_GET_OUTPUT_NAME = 37
        private const val CREATE_TENSOR_WITH_DATA_AS_ORT_VALUE = 49
        private const val GET_TENSOR_MUTABLE_DATA = 51
        private const val GET_TENSOR_ELEMENT_TYPE = 60
        private const val GET_DIMENSIONS_COUNT = 61
        private const val GET_DIMENSIONS = 62
        private const val GET_TENSOR_SHAPE_ELEMENT_COUNT = 64
        private const val GET_TENSOR_TYPE_AND_SHAPE = 65
        private const val CREATE_CPU_MEMORY_INFO = 69
        private const val ALLOCATOR_FREE = 76
        private const val GET_ALLOCATOR_WITH_DEFAULT_OPTIONS = 78
        private const val RELEASE_STATUS = 93
        private const val RELEASE_SESSION = 95
        private const val RELEASE_VALUE = 96
        private const val RELEASE_TENSOR_TYPE_AND_SHAPE_INFO = 99
        private const val RELEASE_SESSION_OPTIONS = 100

        internal const val INPUT_COUNT = SESSION_GET_INPUT_COUNT
        internal const val OUTPUT_COUNT = SESSION_GET_OUTPUT_COUNT
        internal const val INPUT_NAME = SESSION_GET_INPUT_NAME
        internal const val OUTPUT_NAME = SESSION_GET_OUTPUT_NAME

        private const val LOG_ERROR = 3
        private const val ARENA_ALLOCATOR = 1
        private const val MEM_TYPE_DEFAULT = 0
        private const val FLOAT = 1
        private const val RTLD_NOW = 2
        private const val RTLD_NOLOAD = 4

        @Volatile private var shared: SharedOrt? = null

        /**
         * The runtime sherpa-onnx loaded (its native library is loaded first, as for [SherpaSpeech]); one per process.
         * Throws [OrtException] when no ONNX Runtime is loaded or it is older than [API_VERSION].
         */
        fun get(): SharedOrt = shared ?: synchronized(this) {
            shared ?: load().also { shared = it }
        }

        private fun load(): SharedOrt {
            SherpaSpeech.engineVersion()
            val entry = apiBaseEntry() ?: throw OrtException("sherpa-onnx's ONNX Runtime is not loaded")
            val base = Function.getFunction(entry).invokePointer(emptyArray<Any>()) ?: throw OrtException("OrtGetApiBase gave nothing")
            val version = Function.getFunction(base.getPointer(Native.POINTER_SIZE.toLong())).invokeString(emptyArray<Any>(), false)
            val api = Function.getFunction(base.getPointer(0)).invokePointer(arrayOf<Any?>(API_VERSION))
                ?: throw OrtException("ONNX Runtime $version has no C API $API_VERSION")
            return SharedOrt(api, version)
        }

        /** `OrtGetApiBase` of the ONNX Runtime already in this process, or null; never loads a library. */
        private fun apiBaseEntry(): Pointer? = if (Platform.isWindows()) {
            val kernel = NativeLibrary.getInstance("kernel32")
            kernel.getFunction("GetModuleHandleW").invokePointer(arrayOf<Any?>(WString("onnxruntime.dll")))
                ?.let { kernel.getFunction("GetProcAddress").invokePointer(arrayOf<Any?>(it, "OrtGetApiBase")) }
        } else {
            val dl = runCatching { NativeLibrary.getInstance("dl") }.getOrElse { NativeLibrary.getInstance(Platform.C_LIBRARY_NAME) }
            dl.getFunction("dlopen").invokePointer(arrayOf<Any?>("libonnxruntime.so", RTLD_NOW or RTLD_NOLOAD))
                ?.let { dl.getFunction("dlsym").invokePointer(arrayOf<Any?>(it, "OrtGetApiBase")) }
        }
    }
}

/** One ONNX model: a float tensor in, the first output out (enough for PP-OCR's detector and recogniser). */
class OrtModel internal constructor(private val ort: SharedOrt, private var session: Pointer?) : AutoCloseable {
    val inputs: List<String> = ort.names(session!!, SharedOrt.INPUT_COUNT, SharedOrt.INPUT_NAME)
    val outputs: List<String> = ort.names(session!!, SharedOrt.OUTPUT_COUNT, SharedOrt.OUTPUT_NAME)

    /** [data] in row-major order with [shape] as the first input; the first output. */
    @Synchronized
    fun run(data: FloatArray, shape: LongArray): OrtOutput {
        val s = session ?: throw OrtException("model closed")
        require(shape.fold(1L) { a, d -> a * d } == data.size.toLong()) { "shape ${shape.toList()} needs ${shape.fold(1L) { a, d -> a * d }} values, got ${data.size}" }
        return ort.run(s, inputs.first(), outputs.first(), data, shape)
    }

    @Synchronized
    override fun close() {
        session?.let { ort.release(it) }
        session = null
    }
}

class OrtOutput(val shape: LongArray, val data: FloatArray)

class OrtException(message: String) : RuntimeException(message)
