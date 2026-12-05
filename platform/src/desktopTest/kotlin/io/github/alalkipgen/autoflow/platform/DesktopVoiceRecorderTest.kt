package io.github.alalkipgen.autoflow.platform

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/** A stopped recording is only "saved" when its file was fully written and holds sound. */
class DesktopVoiceRecorderTest {
    private val header = DesktopVoiceRecorder.WAV_HEADER_BYTES

    @Test
    fun aFullyWrittenRecordingReturnsItsLength() {
        assertEquals(PlatformResult.Ok(3_200L), DesktopVoiceRecorder.finish(writerAlive = false, error = null, fileBytes = header + 88_200, ms = 3_200))
    }

    @Test
    fun aWriteErrorIsReportedWithItsReason() {
        assertEquals(PlatformResult.Failed("${VoiceRecorder.NOT_SAVED}: No space left on device"),
            DesktopVoiceRecorder.finish(writerAlive = false, error = IOException("No space left on device"), fileBytes = header + 4_000, ms = 3_200))
    }

    @Test
    fun aFileStillBeingWrittenIsNotSaved() {
        assertEquals(PlatformResult.Failed(VoiceRecorder.NOT_FINISHED),
            DesktopVoiceRecorder.finish(writerAlive = true, error = null, fileBytes = header + 4_000, ms = 3_200))
    }

    @Test
    fun aMissingOrHeaderOnlyFileIsEmpty() {
        assertEquals(PlatformResult.Failed(VoiceRecorder.EMPTY), DesktopVoiceRecorder.finish(writerAlive = false, error = null, fileBytes = null, ms = 3_200))
        assertEquals(PlatformResult.Failed(VoiceRecorder.EMPTY), DesktopVoiceRecorder.finish(writerAlive = false, error = null, fileBytes = header, ms = 3_200))
    }

    @Test
    fun stopOrCancelWithoutARecordingDoNothing() = runBlocking {
        val recorder = DesktopVoiceRecorder()
        recorder.cancel()
        assertEquals(PlatformResult.Failed("Not recording"), recorder.stop())
    }
}
