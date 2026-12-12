package io.github.alalkipgen.autoflow.ui.settings

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.config.ModelConfig
import io.github.alalkipgen.autoflow.core.io.FileSystem

/** The `config/models.json` (and the other `config/` files) shipped with the app; bound by the app module. */
fun interface BundledConfig {
    fun modelsJson(): String

    /** Returns the text of the bundled `config/tools.json`, or null if the file is not present. */
    fun toolsJson(): String? = null

    /** Text of another bundled `config/<name>` (e.g. `audio-check.json`), or null if the app does not ship it. */
    fun configJson(name: String): String? = null

    /** Bytes of another bundled `config/<name>` (e.g. `denoise/rnnoise-std.rnnn`), or null if the app does not ship it. */
    fun configBytes(name: String): ByteArray? = null

    /** Bytes of a built-in font from `fonts/` ([BuiltInFonts.FILES]), or null when the app does not ship it. */
    fun bundledFont(name: String): ByteArray? = null
}

/** The model config in use, its text and where it came from, for the read-only view in Settings. */
data class LoadedModelConfig(val config: ModelConfig, val text: String, val source: String, val problem: String?) {
    companion object {
        const val BUNDLED = "bundled config/models.json"

        /** The last good copy of the repo's file ([RemoteModels]). */
        const val REMOTE = "GitHub config/models.json"
    }
}

/** This config with only the on-device models this platform gets ([io.github.alalkipgen.autoflow.core.ondevice.OnDeviceCatalog.forPlatform]). */
fun LoadedModelConfig.forPlatform(maxPeakMb: Int?, os: String? = null, phoneClone: Boolean = false): LoadedModelConfig =
    copy(config = config.copy(onDevice = config.onDevice.forPlatform(maxPeakMb, os, phoneClone)))

/** [loadModelConfig] without a GitHub copy. */
fun loadModelConfig(fs: FileSystem, overridePath: String?, bundled: BundledConfig): LoadedModelConfig = loadModelConfig(fs, overridePath, null, bundled)

/**
 * [overridePath] (Settings) wins when it reads and parses; then [remote], the last good copy of the repo's file
 * ([RemoteModels.lastGood]); otherwise the bundled file, with [LoadedModelConfig.problem].
 */
fun loadModelConfig(fs: FileSystem, overridePath: String?, remote: String?, bundled: BundledConfig): LoadedModelConfig {
    var problem: String? = null
    if (!overridePath.isNullOrBlank()) {
        val text = try {
            fs.read(overridePath).decodeToString()
        } catch (e: Exception) {
            problem = "Cannot read $overridePath (${e::class.simpleName})"
            null
        }
        if (text != null) {
            when (val r = ModelConfig.parse(text)) {
                is AiResult.Ok -> return LoadedModelConfig(r.value, text, overridePath, null)
                is AiResult.Failed -> problem = r.msg
                else -> problem = "Unexpected result reading $overridePath"
            }
        }
    }
    remote?.let { (ModelConfig.parse(it) as? AiResult.Ok)?.let { r -> return LoadedModelConfig(r.value, it, LoadedModelConfig.REMOTE, problem?.let { p -> "$p; using $REMOTE_NAME" }) } }
    val text = bundled.modelsJson()
    return when (val r = ModelConfig.parse(text)) {
        is AiResult.Ok -> LoadedModelConfig(r.value, text, LoadedModelConfig.BUNDLED, problem?.let { "$it; using the bundled models.json" })
        else -> LoadedModelConfig(ModelConfig(), text, LoadedModelConfig.BUNDLED, problem?.let { "$it; using the bundled models.json" } ?: "The bundled models.json is invalid")
    }
}

private const val REMOTE_NAME = "the GitHub models.json"
