package io.github.alalkipgen.autoflow.desktop

import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.recap.AiJobRunner
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.media.render.RenderQueue
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import io.github.alalkipgen.autoflow.platform.AppDirs
import io.github.alalkipgen.autoflow.platform.AppExit
import io.github.alalkipgen.autoflow.platform.AwtClipboard
import io.github.alalkipgen.autoflow.platform.Clipboard
import io.github.alalkipgen.autoflow.platform.DesktopToolLocator
import io.github.alalkipgen.autoflow.platform.DesktopUrlOpener
import io.github.alalkipgen.autoflow.platform.FilePicker
import io.github.alalkipgen.autoflow.platform.FileShare
import io.github.alalkipgen.autoflow.platform.JvmFs
import io.github.alalkipgen.autoflow.platform.SecureStorage
import io.github.alalkipgen.autoflow.platform.SwingFilePicker
import io.github.alalkipgen.autoflow.platform.ToolLocator
import io.github.alalkipgen.autoflow.platform.UrlOpener
import io.github.alalkipgen.autoflow.platform.desktop
import io.github.alalkipgen.autoflow.platform.desktopSecureStorage
import io.github.alalkipgen.autoflow.ui.jobs.DesktopAiJobRunner
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.recap.RecapModel
import io.github.alalkipgen.autoflow.ui.media.InProcessRenderQueue
import io.github.alalkipgen.autoflow.ui.settings.BundledConfig
import io.github.alalkipgen.autoflow.ui.settings.AppInfo
import java.awt.Frame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.dsl.module

/**
 * Desktop platform bindings that `uiModule` and `aiModule` need. [window] is the owner for file dialogs.
 * [startAiJobs] false (`--render`): there is no AI job runner, so no job a closed app left behind is resumed.
 */
fun desktopModule(startAiJobs: Boolean = true, window: () -> Frame? = { null }) = module {
    single { AppDirs.desktop() }
    single<FileSystem> { JvmFs() }
    single<io.github.alalkipgen.autoflow.core.ondevice.ModelFiles> { io.github.alalkipgen.autoflow.platform.JvmModelFiles() }
    single<io.github.alalkipgen.autoflow.core.ondevice.DeviceReader> { io.github.alalkipgen.autoflow.platform.JvmDeviceReader { io.github.alalkipgen.autoflow.platform.desktopPhysicalMemory() } }
    // On-device speech (Chinese) and burned-in subtitles (Chinese) on sherpa-onnx's runtime.
    single<io.github.alalkipgen.autoflow.core.ondevice.OnDeviceEngines> { io.github.alalkipgen.autoflow.platform.JvmOnDeviceEngines() }
    single<SecureStorage> { desktopSecureStorage(get(), get()) }
    single<Clipboard> { AwtClipboard() }
    single<UrlOpener> { DesktopUrlOpener() }
    // A project's video pick offers a link first (link import); qjs is fetched the first time YouTube needs it.
    single<FilePicker> { io.github.alalkipgen.autoflow.ui.link.LinkPicker(SwingFilePicker(owner = window), get()) }
    single<io.github.alalkipgen.autoflow.core.link.LinkFiles> { io.github.alalkipgen.autoflow.platform.link.RangedDownloader() }
    single<io.github.alalkipgen.autoflow.core.link.LinkLookup> {
        val root = get<AppDirs>().root
        val files = get<io.github.alalkipgen.autoflow.core.ondevice.ModelFiles>()
        io.github.alalkipgen.autoflow.platform.link.SiteLinkLookup(
            qjs = { io.github.alalkipgen.autoflow.platform.link.QjsProgram.desktop(root, files) },
            workDir = java.io.File(root, "cache/qjs"))
    }
    single<io.github.alalkipgen.autoflow.platform.VoiceRecorder> { io.github.alalkipgen.autoflow.platform.DesktopVoiceRecorder() }
    single<ToolLocator> { DesktopToolLocator(get()) }
    single<ToolRunner> { DesktopToolRunner() }
    single {
        AppInfo(readResource("/config/build.txt").trim(), system = listOf("os.name", "os.version").joinToString(" ") { System.getProperty(it).orEmpty() } +
            " (${System.getProperty("os.arch").orEmpty()}) · Java ${System.getProperty("java.version").orEmpty()}")
    }
    // Plain GETs of public files (the repo's models.json); no key is ever sent.
    single<io.github.alalkipgen.autoflow.ai.config.WebGet> { io.github.alalkipgen.autoflow.ai.config.KtorWebGet() }
    single<BundledConfig> {
        object : BundledConfig {
            override fun modelsJson(): String = readResource("/config/models.json")
            override fun toolsJson(): String? = readResourceOrNull("/config/tools.json")
            override fun configJson(name: String): String? = readResourceOrNull("/config/$name")
            override fun configBytes(name: String): ByteArray? =
                DesktopModule::class.java.getResourceAsStream("/config/$name")?.use { it.readBytes() }
            override fun bundledFont(name: String): ByteArray? =
                DesktopModule::class.java.getResourceAsStream("/config/fonts/$name")?.use { it.readBytes() }
        }
    }
    // Export on Windows: renders in this process, one at a time; Open plays the result.
    single<io.github.alalkipgen.autoflow.media.render.MemoryReader> {
        io.github.alalkipgen.autoflow.media.render.MemoryReader(io.github.alalkipgen.autoflow.platform.DeviceMemory::availableBytes)
    }
    // On-device voice removal is a task on the same queue.
    single<RenderQueue> { InProcessRenderQueue(get(), get(), CoroutineScope(SupervisorJob() + Dispatchers.Default),
        inProcess = { ff -> mapOf(io.github.alalkipgen.autoflow.media.audio.VoiceRemovalJob.KIND to io.github.alalkipgen.autoflow.platform.VoiceRemovalRun(ff)) }) }
    single<FileShare> { DesktopFileShare() }
    // Render packages (Export ▸ Render package; Projects ▸ Open package; `AutoFlow --render`).
    single<io.github.alalkipgen.autoflow.platform.RenderPackages> { io.github.alalkipgen.autoflow.platform.JvmRenderPackages() }
    // AI job runner: in-process runner with the project-bound TTS processor; created at start so
    // jobs a closed app left QUEUED / RUNNING resume. The processor finds the RecapModel when an item runs (the
    // model takes the runner for Speak All).
    single { AiJobStore(get(), get<AppDirs>().aiJobs) }
    if (startAiJobs) single<AiJobRunner>(createdAtStart = true) {
        val koin = getKoin()
        DesktopAiJobRunner(get(), CoroutineScope(SupervisorJob() + Dispatchers.Default), RecapJobProcessor({ koin.getOrNull<RecapModel>() }, { koin.getOrNull<io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber>() },
            { koin.getOrNull<io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranslateJob>() },
            { koin.getOrNull<io.github.alalkipgen.autoflow.ui.voice.VoiceSpeakJob>() },
            { koin.getOrNull<io.github.alalkipgen.autoflow.ui.dubbing.DubSpeakJob>() },
            { koin.getOrNull<io.github.alalkipgen.autoflow.ui.dubbing.DubSpeakerJob>() },
                { koin.getOrNull<io.github.alalkipgen.autoflow.ui.recap.WatchLedgerJob>() },
                { koin.getOrNull<io.github.alalkipgen.autoflow.ui.subtitles.VideoOcr>() }))
    }
    // Exit hook; on desktop the Window's onCloseRequest handles it, so this is a no-op stub.
    single<AppExit> { AppExit { /* desktop exits via Window.onCloseRequest */ } }
}

internal fun readResource(path: String): String =
    DesktopModule::class.java.getResourceAsStream(path)?.use { it.readBytes().decodeToString() }
        ?: error("missing resource $path")

private fun readResourceOrNull(path: String): String? =
    DesktopModule::class.java.getResourceAsStream(path)?.use { it.readBytes().decodeToString() }

private object DesktopModule
