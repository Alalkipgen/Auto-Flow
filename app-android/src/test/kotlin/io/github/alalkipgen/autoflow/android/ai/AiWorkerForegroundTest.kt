package io.github.alalkipgen.autoflow.android.ai

import android.app.Notification
import android.content.Context
import android.content.ContextWrapper
import androidx.work.Data
import androidx.work.ForegroundUpdater
import androidx.work.ProgressUpdater
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.utils.taskexecutor.TaskExecutor
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import io.github.alalkipgen.autoflow.platform.JvmFs
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.Executor
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

/**
 * An expedited AI job has its foreground notification ready before it runs (WorkManager asks for it before Android 12),
 * also for a job file that is gone; an empty notification stands in, as the Android stubs build none.
 */
class AiWorkerForegroundTest {
    private val files = Files.createTempDirectory("ai-worker").toFile()
    private val context = object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = files
    }

    private val built = AiWorker.finish

    @BeforeTest fun buildAnEmptyNotification() { AiWorker.finish = { Notification() } }

    @AfterTest fun clean() {
        AiWorker.finish = built
        files.deleteRecursively()
    }

    @Suppress("RestrictedApi")
    private fun worker(jobId: String?): AiWorker {
        fun <T> unused(type: Class<T>): T = type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, _, _ -> null })
        val input = Data.Builder().apply { jobId?.let { putString(AiWorker.KEY_JOB_ID, it) } }.build()
        return AiWorker(context, WorkerParameters(UUID.randomUUID(), input, emptyList(), WorkerParameters.RuntimeExtras(), 0, 0,
            Executor { it.run() }, EmptyCoroutineContext, unused(TaskExecutor::class.java), object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) = null
            },
            unused(ProgressUpdater::class.java), unused(ForegroundUpdater::class.java)))
    }

    @Test fun theNotificationIsReadyForAKnownAndAMissingJob() = runTest {
        AiJobStore(JvmFs(), File(files, "autoflow/ai-jobs").absolutePath)
            .save(AiJob("speak", AiJobKind.TTS_ALL, "/projects/P.autoflow", items = listOf("b1")))
        for (id in listOf("speak", "gone", null)) {
            assertEquals(AiWorker.ID_NOTIFICATION, worker(id).getForegroundInfo().notificationId, "job $id")
        }
    }
}
