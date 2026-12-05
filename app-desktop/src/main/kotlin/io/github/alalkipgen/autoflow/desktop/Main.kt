package io.github.alalkipgen.autoflow.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DefaultWindowExceptionHandlerFactory
import androidx.compose.ui.window.LocalWindowExceptionHandlerFactory
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowExceptionHandler
import androidx.compose.ui.window.WindowExceptionHandlerFactory
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.alalkipgen.autoflow.ai.registry.aiModule
import io.github.alalkipgen.autoflow.platform.AppDirs
import io.github.alalkipgen.autoflow.platform.desktop
import io.github.alalkipgen.autoflow.ui.di.uiModule
import io.github.alalkipgen.autoflow.ui.shell.App
import java.awt.Frame
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import kotlin.system.exitProcess

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    // `--render` / `--help` run on the command line, without the window.
    if (HeadlessRender.wanted(args)) {
        System.setProperty("java.awt.headless", "true")
        exitProcess(HeadlessRender.run(args.toList()))
    }
    val crashLog = CrashLog(AppDirs.desktop().root, runCatching { readResource("/config/build.txt").trim() }.getOrDefault(""))
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        crashLog.write(error, thread.name)
        previous?.uncaughtException(thread, error) ?: error.printStackTrace()
    }
    var mainWindow: Frame? = null
    startKoin { modules(desktopModule { mainWindow }, uiModule, aiModule) }
    application {
        CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides crashLog.windowHandlers()) {
            Window(
                onCloseRequest = ::exitApplication,
                title = "Auto Flow",
                state = rememberWindowState(size = DpSize(1280.dp, 800.dp)),
            ) {
                mainWindow = window
                App()
            }
        }
    }
    stopBackgroundWork(GlobalContext.get()) // no ffmpeg or AI job outlives the window
    stopKoin() // closes the AI HTTP client
}

/** A layout or drawing error in the window: the crash log first, then Compose's own error box and close. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun CrashLog.windowHandlers(): WindowExceptionHandlerFactory = object : WindowExceptionHandlerFactory {
    override fun exceptionHandler(window: java.awt.Window): WindowExceptionHandler {
        val shown = DefaultWindowExceptionHandlerFactory.exceptionHandler(window)
        return object : WindowExceptionHandler {
            override fun onException(throwable: Throwable) {
                write(throwable, "window")
                shown.onException(throwable)
            }
        }
    }
}
