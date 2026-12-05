package io.github.alalkipgen.autoflow.android

import android.app.Application
import android.content.Context
import io.github.alalkipgen.autoflow.ai.registry.aiModule
import io.github.alalkipgen.autoflow.android.ai.AiWorkerRegistry
import io.github.alalkipgen.autoflow.ui.di.uiModule
import io.github.alalkipgen.autoflow.ui.jobs.RecapJobProcessor
import io.github.alalkipgen.autoflow.ui.recap.RecapModel
import org.koin.android.ext.android.getKoin
import org.koin.core.context.startKoin

class AutoFlowApp : Application() {
    /** True once the app's wiring (Koin and the AI job processor) has started; screens that need it check first. */
    var wired = false
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        // A wiring error must not crash every launch: record it, so MainActivity shows it (and the Self-test still opens).
        try {
            startKoin { modules(androidModule(this@AutoFlowApp), uiModule, aiModule) }
            // Wire the processor into AiWorker so it survives process recreation. The job queue: it speaks the
            // job's own project and block ids (not the open project / scene indexes); other kinds fail, never Done.
            val koin = getKoin()
            AiWorkerRegistry.processor = RecapJobProcessor({ koin.getOrNull<RecapModel>() }, { koin.getOrNull<io.github.alalkipgen.autoflow.ui.subtitles.VideoTranscriber>() },
                { koin.getOrNull<io.github.alalkipgen.autoflow.ui.subtitles.SubtitleTranslateJob>() },
                { koin.getOrNull<io.github.alalkipgen.autoflow.ui.voice.VoiceSpeakJob>() },
                { koin.getOrNull<io.github.alalkipgen.autoflow.ui.dubbing.DubSpeakJob>() },
                { koin.getOrNull<io.github.alalkipgen.autoflow.ui.dubbing.DubSpeakerJob>() },
                { koin.getOrNull<io.github.alalkipgen.autoflow.ui.recap.WatchLedgerJob>() },
                { koin.getOrNull<io.github.alalkipgen.autoflow.ui.subtitles.VideoOcr>() })
            wired = true
        } catch (e: Exception) {
            CrashLog.record(this, Thread.currentThread(), e)
        }
    }

    companion object {
        fun isWired(context: Context) = (context.applicationContext as? AutoFlowApp)?.wired == true
    }
}
