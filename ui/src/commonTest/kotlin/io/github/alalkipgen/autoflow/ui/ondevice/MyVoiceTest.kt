package io.github.alalkipgen.autoflow.ui.ondevice

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.ondevice.ModelFetch
import io.github.alalkipgen.autoflow.core.ondevice.ModelFiles
import io.github.alalkipgen.autoflow.core.ondevice.OnDeviceModelStore
import io.github.alalkipgen.autoflow.media.audio.PcmWav
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import io.github.alalkipgen.autoflow.ui.media.MediaTools
import io.github.alalkipgen.autoflow.ui.settings.FakePicker
import io.github.alalkipgen.autoflow.ui.settings.FakeTools
import io.github.alalkipgen.autoflow.ui.settings.SettingsStore
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

/** My voice: the cloned voice's clip, chosen only after consent, cut to 16 kHz mono, 10–30 s, kept on this device only. */
class MyVoiceTest {
    private val fs = InMemoryFileSystem()
    private val deleted = mutableListOf<String>()
    private val store = OnDeviceModelStore(fs, "/app/models", object : ModelFiles {
        override suspend fun download(url: String, to: String, bytes: Long, sha256: String, progress: (Long) -> Unit) = ModelFetch.Done
        override fun deleteDir(dir: String): Boolean {
            deleted += dir
            fs.list(dir).forEach { fs.deleteFile("$dir/$it") }
            return true
        }
    })
    private val runs = mutableListOf<List<String>>()

    /** ffmpeg as the clip's [seconds] of a tone (or of silence) at 16 kHz, written where the command says. */
    private fun runner(seconds: Double, silent: Boolean = false, exit: Int = 0) = ToolRunner { cmd, _, _, _, _ ->
        runs += cmd
        if (exit == 0) {
            val n = (seconds * MyVoice.RATE).toInt()
            val samples = FloatArray(n) { i -> if (silent) 0f else (0.2 * sin(2 * PI * 220 * i / MyVoice.RATE)).toFloat() }
            fs.writeDurably(cmd.last(), PcmWav.encode(MyVoice.RATE, samples))
        }
        ToolExec.Done(exit, "", listOf("Invalid data found when processing input"), 5, timedOut = false)
    }

    private fun TestScope.voice(runner: ToolRunner?, picker: FakePicker = FakePicker(files = listOf("/home/me/clip.m4a")), ffmpeg: String? = "/bin/ffmpeg") =
        MyVoice(store, fs, picker, { MediaTools(SettingsStore(fs, "/app/settings.json"), FakeTools(ffmpeg = ffmpeg), runner) }, this)

    @Test fun nothingIsChosenWithoutConsent() = runTest {
        val v = voice(runner(20.0))
        assertNull(v.choose(consent = false))
        assertTrue(runs.isEmpty())
        assertEquals(MyVoice.State.None, v.state.value)
    }

    @Test fun aClipIsCutTo30sAt16kHzMonoAndKeptOnThisDevice() = runTest {
        val v = voice(runner(24.0))
        v.choose(consent = true)?.join()
        assertEquals(MyVoice.State.Ready(24), v.state.value)
        assertTrue(store.hasMyVoice())
        assertEquals("/app/models/my-voice/reference.wav", store.myVoice())
        val cmd = runs.single()
        assertEquals("/home/me/clip.m4a", cmd[cmd.indexOf("-i") + 1])
        assertEquals("30", cmd[cmd.indexOf("-t") + 1])
        assertEquals("1", cmd[cmd.indexOf("-ac") + 1])
        assertEquals("16000", cmd[cmd.indexOf("-ar") + 1])
        assertFalse(fs.exists("/app/models/my-voice/new-reference.wav"), "the converted file was moved, not copied")
        assertEquals(MyVoice.State.Ready(24), voice(null).state.value, "read again on the next start")
    }

    @Test fun aShortSilentOrUnreadableClipIsNotKeptAndTheOneBeforeStays() = runTest {
        voice(runner(20.0)).choose(consent = true)?.join()
        val before = fs.read(store.myVoice()).size
        val short = voice(runner(8.0))
        short.choose(consent = true)?.join()
        assertEquals(UiText.MY_VOICE_TOO_SHORT, (short.state.value as MyVoice.State.Failed).notice.key)
        val silent = voice(runner(20.0, silent = true))
        silent.choose(consent = true)?.join()
        assertEquals(UiText.MY_VOICE_SILENT, (silent.state.value as MyVoice.State.Failed).notice.key)
        val broken = voice(runner(20.0, exit = 1))
        broken.choose(consent = true)?.join()
        assertEquals(UiText.MY_VOICE_UNREADABLE, (broken.state.value as MyVoice.State.Failed).notice.key)
        assertEquals(before, fs.read(store.myVoice()).size, "the clip before is kept")
        assertFalse(fs.exists("/app/models/my-voice/new-reference.wav"))
        broken.dismiss()
        assertEquals(MyVoice.State.Ready(20), broken.state.value)
    }

    @Test fun noFfmpegNoPickerOrACancelledPick() = runTest {
        val noFfmpeg = voice(runner(20.0), ffmpeg = null)
        noFfmpeg.choose(consent = true)?.join()
        assertEquals(UiText.MY_VOICE_NO_FFMPEG, (noFfmpeg.state.value as MyVoice.State.Failed).notice.key)
        val noDialogs = voice(runner(20.0), picker = FakePicker(unsupported = true))
        noDialogs.choose(consent = true)?.join()
        assertEquals(UiText.CHOOSE_FILES_UNAVAILABLE, (noDialogs.state.value as MyVoice.State.Failed).notice.key)
        val cancelled = voice(runner(20.0), picker = FakePicker(files = emptyList()))
        cancelled.choose(consent = true)?.join()
        assertEquals(MyVoice.State.None, cancelled.state.value)
        assertTrue(runs.isEmpty())
    }

    @Test fun removeDeletesTheClipAndItsTakes() = runTest {
        val v = voice(runner(20.0))
        v.choose(consent = true)?.join()
        fs.writeDurably("/app/models/my-voice/take-1.wav", ByteArray(4))
        assertTrue(v.remove())
        assertEquals(listOf("/app/models/my-voice"), deleted)
        assertFalse(store.hasMyVoice())
        assertFalse(fs.exists("/app/models/my-voice/take-1.wav"))
        assertEquals(MyVoice.State.None, v.state.value)
    }

    @Test fun noStoreNoVoice() = runTest {
        val v = MyVoice(null, fs, FakePicker(files = listOf("/a.wav")), { null }, this)
        assertNull(v.choose(consent = true))
        assertFalse(v.remove())
        assertEquals(MyVoice.State.None, v.state.value)
    }
}
