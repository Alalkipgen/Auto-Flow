package io.github.alalkipgen.autoflow.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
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
import io.github.alalkipgen.autoflow.media.render.RenderQueue
import io.github.alalkipgen.autoflow.platform.AppDirs
import io.github.alalkipgen.autoflow.platform.desktop
import io.github.alalkipgen.autoflow.ui.di.uiModule
import io.github.alalkipgen.autoflow.ui.media.InProcessRenderQueue
import io.github.alalkipgen.autoflow.ui.shell.App
import io.github.alalkipgen.autoflow.ui.shell.CloseGuard
import io.github.alalkipgen.autoflow.ui.shell.CloseGuardDialog
import java.awt.Frame
import org.jetbrains.skia.Image
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import kotlin.system.exitProcess

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    // Link import sends a site's own Origin header, which the JDK's HttpURLConnection drops unless this is set before
    // its first use.
    System.setProperty("sun.net.http.allowRestrictedHeaders", "true")
    // `--link-gate <links> <report>`: the link import gate (tools/link-gate), on the command line.
    if (args.firstOrNull() == LinkGate.FLAG) {
        System.setProperty("java.awt.headless", "true")
        exitProcess(LinkGate.run(args.drop(1)))
    }
    // `--wiki-gate <titles> <report>`: the Plot from Wikipedia gate (tools/wiki-gate), on the command line.
    if (args.firstOrNull() == WikiGate.FLAG) {
        System.setProperty("java.awt.headless", "true")
        exitProcess(WikiGate.run(args.drop(1)))
    }
    // `--run`: a Package for VM's next stage, on the command line (VmRunCommand).
    if (args.firstOrNull() == VmRunCommand.FLAG) {
        System.setProperty("java.awt.headless", "true")
        exitProcess(VmRunCommand.run(args.toList()))
    }
    if (args.firstOrNull() == VmRunCommand.FETCH) {
        System.setProperty("java.awt.headless", "true")
        exitProcess(VmRunCommand.fetch(args.toList()))
    }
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
        val closing = remember {
            CloseGuard(
                rendering = { (GlobalContext.get().getOrNull<RenderQueue>() as? InProcessRenderQueue)?.busy == true },
                exit = ::exitApplication,
            )
        }
        CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides crashLog.windowHandlers()) {
            Window(
                onCloseRequest = {
                    closing.request()
                    if (closing.asking) mainWindow?.showInFront()
                },
                title = "Auto Flow",
                icon = appIcon(),
                state = rememberWindowState(size = DpSize(1280.dp, 800.dp)),
            ) {
                mainWindow = window
                App(overlay = { CloseGuardDialog(closing) })
            }
        }
    }
    stopBackgroundWork(GlobalContext.get()) // no ffmpeg or AI job outlives the window
    stopKoin() // closes the AI HTTP client
}

/** A window closed from the taskbar while minimised comes up, so its question can be seen. */
private fun Frame.showInFront() {
    extendedState = extendedState and Frame.ICONIFIED.inv()
    toFront()
}

/**
 * The title bar and taskbar icon: the owner's logo (docs/brand/) at 192 px, the size Compose draws a window icon at,
 * so it is used pixel for pixel.
 */
internal fun appIcon(): Painter = BitmapPainter(
    Image.makeFromEncoded(checkNotNull(object {}.javaClass.getResourceAsStream(APP_ICON)) { APP_ICON }.use { it.readBytes() })
        .toComposeImageBitmap(),
)

internal const val APP_ICON = "/icons/AutoFlow-Logo-192.png"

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
