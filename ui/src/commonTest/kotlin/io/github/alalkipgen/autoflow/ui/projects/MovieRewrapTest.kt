package io.github.alalkipgen.autoflow.ui.projects

import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.FileSystem
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.model.Mode
import io.github.alalkipgen.autoflow.core.model.Project
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.i18n.UiLanguage
import io.github.alalkipgen.autoflow.ui.i18n.UiText
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** An MPEG-TS/PS movie is rewrapped as `source/movie.mkv` after its copy; when it cannot be, nothing stays in `source/`. */
class MovieRewrapTest {
    private class FreeFs(val inner: InMemoryFileSystem = InMemoryFileSystem(), var free: Long? = null) : FileSystem by inner {
        override fun freeBytes(path: String): Long? = free
    }

    /** [ts] = the copy is MPEG-TS; [writes] = how a rewrap ends (false: ffmpeg fails after writing part of it). */
    private inner class FakeRewrap(var ts: Boolean = true, var writes: Boolean = true) : MovieRewrap {
        val written = mutableListOf<Pair<String, String>>()
        override suspend fun needed(path: String): Boolean = ts
        override suspend fun write(from: String, to: String): Boolean {
            written += from to to
            fs.writeDurably(to, if (writes) fs.read(from) else byteArrayOf(1))
            return writes
        }
    }

    private val fs = FreeFs()
    private val store = ProjectStore(fs)
    private val current = CurrentProject()
    private val rewrap = FakeRewrap()
    private val session = ProjectSession(fs, store, ProjectIndex(fs, "/h/projects.json"), current, rewrap = rewrap)

    private fun copied(): String {
        val p = assertIs<CoreResult.Ok<Project>>(store.create("/p", "P", Mode.MOVIE_RECAP)).value
        current.set(OpenProject("/p", p))
        fs.createDirectories("/dl")
        fs.writeDurably("/dl/film.mp4", ByteArray(2048) { 7 })
        return assertIs<CoreResult.Ok<String>>(session.importMovie("/dl/film.mp4")).value
    }

    private fun movies() = fs.list("/p/source").filter { it.startsWith("movie.") }

    @Test fun anMpegTsMovieIsRewrappedAsMkvAndTheCopyIsDeleted() = runTest {
        val copy = copied()
        assertEquals(ProjectSession.Settled.Ready("/p/source/movie.mkv"), session.settleMovie(copy))
        assertEquals(listOf(copy to "/p/source/movie.mkv.tmp"), rewrap.written, "written next to it, then moved in")
        assertEquals(listOf("movie.mkv"), movies())
        assertEquals(2048, fs.read("/p/source/movie.mkv").size)
    }

    @Test fun anyOtherMovieStaysAsCopied() = runTest {
        rewrap.ts = false
        val copy = copied()
        assertEquals(ProjectSession.Settled.Ready(copy), session.settleMovie(copy))
        assertEquals(emptyList(), rewrap.written)
        assertEquals(listOf("movie.mp4"), movies())
    }

    @Test fun aRewrapThatFailsLeavesNothingInSource() = runTest {
        rewrap.writes = false
        val copy = copied()
        val refused = assertIs<ProjectSession.Settled.Refused>(session.settleMovie(copy))
        assertEquals(UiText.MOVIE_REWRAP_FAILED, refused.notice.key)
        assertEquals(true, refused.notice.text(UiLanguage.BURMESE).contains("MPEG-TS"))
        assertEquals(emptyList(), movies(), "no copy and no half-written rewrap")
    }

    @Test fun tooLittleDiskForTheRewrapIsRefusedBeforeIt() = runTest {
        val copy = copied()
        fs.free = 1_000
        val refused = assertIs<ProjectSession.Settled.Refused>(session.settleMovie(copy))
        assertEquals(UiText.MOVIE_DISK_LOW, refused.notice.key)
        assertEquals(emptyList(), rewrap.written)
        assertEquals(emptyList(), movies())
    }
}
