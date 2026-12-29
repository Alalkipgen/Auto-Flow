package io.github.alalkipgen.autoflow.android

import android.app.Application
import android.content.pm.PackageInstaller
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.ui.settings.UpdateFailure
import io.github.alalkipgen.autoflow.ui.settings.UpdateProgress
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** One-tap update never stays on Installing, and a session that was not committed is not left behind. */
class ApkUpdaterTest {
    private val files = object : ModelFiles {
        override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit): ModelFetch = ModelFetch.Done
        override fun deleteDir(dir: String) = true
    }

    @Test fun aConfirmStepWithoutAScreenFails() {
        val updater = ApkUpdater(Application(), files, "1.0.0")
        updater.onStatus(Application(), PackageInstaller.STATUS_PENDING_USER_ACTION, null)
        assertEquals(UpdateProgress.Failed(UpdateFailure.INSTALL), updater.state.value)
    }

    @Test fun onlyASessionThatFailedBeforeItsCommitIsAbandoned() {
        var abandoned = 0
        assertFailsWith<IOException> { abandonUnlessCommitted({ abandoned++ }) { throw IOException("no space") } }
        assertEquals(1, abandoned)
        assertFailsWith<IOException> { abandonUnlessCommitted({ abandoned++ }) { committed -> committed(); throw IOException("on close") } }
        abandonUnlessCommitted({ abandoned++ }) { committed -> committed() }
        assertEquals(1, abandoned)
        assertFailsWith<IOException> { abandonUnlessCommitted({ error("abandon failed too") }) { throw IOException("the first reason stays") } }
    }
}
