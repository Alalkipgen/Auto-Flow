package io.github.alalkipgen.autoflow.platform.link

import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * quickjs-ng's `qjs` (MIT), the program that runs YouTube's player script for link import (docs/specs/link-import.md).
 * A phone carries it in the APK as `libqjs.so` (the native library folder is the only place Android lets an app run a
 * program); the desktop fetches its system's copy from the `models-1` release (or its mirror) the first time a YouTube
 * link needs it, checked by size and SHA-256, into the app folder's `tools/`.
 */
object QjsProgram {
    const val VERSION = "v0.18.0"
    const val PHONE_FILE = "libqjs.so"
    private const val RELEASE = "https://github.com/Alalkipgen/Auto-Flow/releases/download/models-1/"
    private const val MIRROR = "https://github.com/Alalkipgen/autoflow-models/releases/download/models-1/"

    /** One system's pinned file on `models-1` (the same bytes as quickjs-ng's release asset). */
    data class Pin(val asset: String, val bytes: Long, val sha256: String)

    /** The pinned file for a desktop [os] / [arch] (`os.name`, `os.arch`); null where there is none. */
    fun pin(os: String, arch: String): Pin? {
        val x64 = arch.lowercase() in setOf("amd64", "x86_64")
        val a64 = arch.lowercase() in setOf("aarch64", "arm64")
        return when {
            os.lowercase().startsWith("windows") && x64 -> Pin("qjs-$VERSION-windows-x86_64.exe", 1_873_152, "ff03398d74ea6e6bd3a8e58058f7003225abcac229d7d57775b7aaae812a49c7")
            os.lowercase().startsWith("linux") && x64 -> Pin("qjs-$VERSION-linux-x86_64", 2_534_024, "85ded23b9fabe8c1644fc40a8d2bbdd71157affcbd807359c618cc717ee24d7d")
            os.lowercase().startsWith("linux") && a64 -> Pin("qjs-$VERSION-linux-aarch64", 2_546_640, "2c005c7171424a598d31c53c8dc4a0ae2e4958eb6fbb37908c885a307c78187c")
            else -> null
        }
    }

    /** A phone's `libqjs.so` in [nativeLibraryDir]; null when this APK has none. */
    fun phone(nativeLibraryDir: String): File? = File(nativeLibraryDir, PHONE_FILE).takeIf { it.isFile }

    private val fetching = Mutex()

    /**
     * The desktop's `qjs` under [root]`/tools`, fetched once (the release, then the mirror). Null when this system has
     * no pinned file or both downloads failed (YouTube is then asked only in the ways that need no player script).
     */
    suspend fun desktop(root: String, files: ModelFiles, os: String = System.getProperty("os.name").orEmpty(),
        arch: String = System.getProperty("os.arch").orEmpty()): File? {
        val pin = pin(os, arch) ?: return null
        val file = File(File(root, "tools"), pin.asset)
        return fetching.withLock {
            if (file.isFile && file.length() == pin.bytes) return@withLock file.also { it.setExecutable(true) }
            file.parentFile.mkdirs()
            val ok = listOf(RELEASE, MIRROR).any { base -> files.download(base + pin.asset, file.path, pin.bytes, pin.sha256) {} == ModelFetch.Done }
            if (ok && file.setExecutable(true)) file else null
        }
    }
}
