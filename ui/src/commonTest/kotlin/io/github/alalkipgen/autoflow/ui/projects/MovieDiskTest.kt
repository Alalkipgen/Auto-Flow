package io.github.alalkipgen.autoflow.ui.projects

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Copying a movie into a project: too little disk is refused with both sizes, and a failed copy leaves no half-written file. */
class MovieDiskTest {
    /** [free] = what the disk reports; [full] = every copy and temp write stops part-way. */
    private class DiskFs(val inner: InMemoryFileSystem = InMemoryFileSystem()) : FileSystem by inner {
        var free: Long? = null
        var full = false

        override fun freeBytes(path: String): Long? = free

        override fun copyDurably(from: String, to: String) {
            if (!full) return inner.copyDurably(from, to)
            inner.writeDurably(to, byteArrayOf(1))
            throw IllegalStateException("No space left on device")
        }

        override fun writeDurably(path: String, bytes: ByteArray) {
            if (!full || !path.endsWith(".tmp")) return inner.writeDurably(path, bytes)
            inner.writeDurably(path, bytes.copyOf(1))
            throw IllegalStateException("No space left on device")
        }
    }

    private val fs = DiskFs()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current)

    private fun open(mode: Mode) {
        val p = assertIs<CoreResult.Ok<io.github.alalkipgen.autoflow.core.model.Project>>(store.create("/p", "P", mode)).value
        current.set(OpenProject("/p", p))
        fs.createDirectories("/dl")
    }

    @Test fun theCopyNeedsTheFileAndTheMarginAndFreeSpaceIsRoundedDown() {
        assertNull(MovieDisk.refusal(2_000_000_000, 2_500_000_000), "exactly enough")
        assertNull(MovieDisk.refusal(2_000_000_000, null), "unknown free space never refuses")
        val low = assertNotNull(MovieDisk.refusal(2_000_000_000, 2_499_999_999))
        assertEquals(UiText.MOVIE_DISK_LOW, low.key)
        assertEquals("2.5 GB, 2.4 GB", "${low.arguments["need"]} GB, ${low.arguments["free"]} GB")
        val full = assertNotNull(MovieDisk.refusal(100_000_000, 0))
        assertEquals("0.6 GB, 0.0 GB", "${full.arguments["need"]} GB, ${full.arguments["free"]} GB", "a full disk says 0.0, not 0.1")
        assertTrue(full.text(UiLanguage.BURMESE).contains("0.6 GB") && full.text(UiLanguage.BURMESE).contains("0.0 GB"))
    }

    @Test fun anUnreadableSizePasses() {
        fs.free = 0
        assertNull(MovieDisk.refusal(fs, "/dl/missing.mp4", "/p"))
        fs.createDirectories("/dl")
        fs.writeDurably("/dl/film.mp4", ByteArray(10))
        assertEquals(UiText.MOVIE_DISK_LOW, MovieDisk.refusal(fs, "/dl/film.mp4", "/p")?.key)
    }

    @Test fun aMovieCopyThatStopsPartWayLeavesNoHalfWrittenFile() {
        open(Mode.MOVIE_RECAP)
        fs.writeDurably("/dl/film.mp4", ByteArray(2048) { 7 })
        fs.full = true
        assertIs<CoreResult.Err>(session.importMovie("/dl/film.mp4"))
        assertTrue(fs.list("/p/source").none { it.endsWith(".tmp") }, "left: ${fs.list("/p/source")}")
        assertFalse(fs.exists("/p/source/movie.mp4"))
    }

    @Test fun aSongCopyThatStopsPartWayLeavesNoHalfWrittenFile() {
        open(Mode.MUSIC_VIDEO)
        fs.writeDurably("/dl/song.mp3", ByteArray(2048) { 7 })
        fs.full = true
        assertIs<CoreResult.Err>(session.importSong("/dl/song.mp3"))
        assertTrue(fs.list("/p/source").none { it.endsWith(".tmp") }, "left: ${fs.list("/p/source")}")
        assertFalse(fs.exists("/p/source/song.mp3"))
    }
}
