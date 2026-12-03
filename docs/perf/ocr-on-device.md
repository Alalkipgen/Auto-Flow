# Burned-in subtitles on the device (F4)

Phase 15 F4 (spec [`v1-final-plan.md`](../specs/v1-final-plan.md) §3 item 2, D-194 condition (c)): RapidOCR / PP-OCR
ONNX models (Apache-2.0) only if they run on the ONNX Runtime that sherpa-onnx already ships, on Android, Windows and
Linux — no second runtime. Gemini OCR with C-1 ([`ocr-dedupe.md`](ocr-dedupe.md)) stays either way.

## Spike (F4a, 2026-12-03)

sherpa-onnx 2.0.1 (D-206) ships ONNX Runtime **1.28.2** (`GetVersionString`): `libonnxruntime.so` on Linux x64 and
Android arm64-v8a (soname `libonnxruntime.so`, symbol version `VERS_1.28.2`), `onnxruntime.dll` on Windows x64.

| Way | Linux x64 | Windows x64 | Android arm64-v8a | |
|---|---|---|---|---|
| ONNX Runtime's Java package (Maven `onnxruntime` / `onnxruntime-android` 1.28.0) bound to sherpa-onnx's library | ✗ its JNI library needs `libonnxruntime.so.1` and the symbol version `VERS_1.28.0`: `dlopen` fails with "version `VERS_1.28.0' not found" (tried, with sherpa-onnx's library under that name) | ✓ in theory (DLLs import by name, no versions) | ✗ the same `VERS_1.28.0` need (bionic checks it too) | not shared |
| The Java package with its own runtime | a second runtime: + 29 MB | + 16 MB | + 24 MB, and two `libonnxruntime.so` cannot both be in one APK | ruled out (D-194) |
| ONNX Runtime's **C API** on the library sherpa-onnx loaded (JNA) | ✓ tried | ✓ (`windows` job) | ✓ the same library (static check in the `android` job; phone QA runs it) | **shared** |

Maven Central has no 1.28.2 Java package (1.27.0, 1.28.0, 1.29.0 … 1.32.0), and every version asks for its own
`VERS_` tag, so the Java package can never bind to the copy sherpa-onnx ships on Linux or Android.

**The C API way** (`SharedOrt`, `:platform` jvmShared — one Kotlin class for all three): `OrtGetApiBase` is looked up
only in a runtime that is already loaded — `dlopen("libonnxruntime.so", RTLD_NOW | RTLD_NOLOAD)` + `dlsym` on Linux and
Android (the loader matches sherpa-onnx's library by its soname), `GetModuleHandleW("onnxruntime.dll")` +
`GetProcAddress` on Windows — so a second copy can never be loaded, and with none loaded it fails instead of loading one.
`GetApi(28)` gives ONNX Runtime's function table; `SharedOrt` calls 26 of its functions by index (from
`onnxruntime_c_api.h` 1.28; the table only grows, so later runtimes keep them): an environment, a session from the model
bytes (no path encoding to get wrong), a float tensor in, the first output out, every status turned into an
`OrtException`. JNA is already a desktop dependency (D-19); Android adds only JNA's `libjnidispatch.so` (176 KB,
arm64-v8a; the jar's libraries for other systems stay out of the APK).

**Tried** (Linux x64, the build machine): sherpa-onnx's JNI library and PP-OCRv4's Chinese recogniser
(`ch_PP-OCRv4_rec_infer.onnx`, 10.9 MB, Apache-2.0, its 6 623 characters in the model) in one process, through the C API:
one `libonnxruntime.so` mapped (sherpa-onnx's), version 1.28.2, and four rendered subtitle lines (white text with a black
outline on a picture) read exactly — 你好，今天我们去看电影吧 / Where are you going tonight? / 他说：“我不知道。” /
第3集 2026年. A prototype, not a gate.

**In CI:** `SharedOrtTest` on the Linux `check` job and the Windows job — version 1.28.2, one runtime in the process
(Linux `/proc/self/maps`, Windows the module list), a tiny model written by the test (`Relu(x) × 2`, a dynamic width)
run twice, and errors (bad model bytes, a wrong rank, a closed model) as exceptions, not crashes. The `android` job checks
the APK: one `lib/arm64-v8a/libonnxruntime.so` that exports `OrtGetApiBase`, no second binding, JNA's `libjnidispatch.so`.

**Result: one runtime on all three platforms → F4 goes on** (D-207): the engine and G-OCR next (F4b), ship or delete by
G-OCR (R-1).
