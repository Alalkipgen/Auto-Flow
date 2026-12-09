package io.github.alalkipgen.autoflow.media.watch

import io.github.alalkipgen.autoflow.core.config.ToolsConfig
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.media.tool.FakeToolRunner
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The proxy graph, its size estimate, the cache name and the make / cached / failed paths. */
class WatchProxyTest {
    @Test
    fun theGraphIsLowResolutionOneFrameASecondAndMonoSixteenKilohertz() {
        val a = WatchProxy.args("/p/source/movie.mkv", "/p/.cache/watch/proxy.mp4.tmp")
        assertEquals(listOf("-i", "/p/source/movie.mkv"), a.subList(a.indexOf("-i"), a.indexOf("-i") + 2))
        assertEquals("fps=1,scale='if(gte(iw,ih),-2,trunc(min(360,iw)/2)*2)':'if(gte(iw,ih),trunc(min(360,ih)/2)*2,-2)',format=yuv420p",
            a[a.indexOf("-vf") + 1])
        assertTrue(a.containsAll(listOf("0:v:0", "0:a:0?")), "a movie without sound still works: $a")
        assertEquals(listOf("-c:a", "aac", "-b:a", "24k", "-ac", "1", "-ar", "16000"), a.subList(a.indexOf("-c:a"), a.indexOf("-c:a") + 8))
        assertEquals(listOf("-c:v", "libx264", "-preset", "veryfast", "-b:v", "100k", "-maxrate", "150k", "-bufsize", "300k", "-g", "10"),
            a.subList(a.indexOf("-c:v"), a.indexOf("-c:v") + 12))
        assertEquals(listOf("-f", "mp4", "/p/.cache/watch/proxy.mp4.tmp"), a.takeLast(3), "the format is named: the file ends in .tmp")
    }

    @Test
    fun theSlowOptionIsHalfAFrameASecondWithTheSameKeyFrameTime() {
        val a = WatchProxy.args("in.mp4", "out.mp4", slow = true)
        assertTrue(a[a.indexOf("-vf") + 1].startsWith("fps=0.5,"))
        assertEquals("5", a[a.indexOf("-g") + 1])
        val small = WatchProxy.args("in.mp4", "out.mp4", ToolsConfig.Watch(proxyShortSide = 241))
        assertTrue("min(240,iw)" in small[small.indexOf("-vf") + 1], "an odd short side is made even")
    }

    @Test
    fun theSizeEstimateIsBothBitratesForTheLength() {
        assertEquals(9_765_000, WatchProxy.estimateBytes(600_000))
        assertEquals(0, WatchProxy.estimateBytes(-5))
        assertEquals(2 * WatchProxy.estimateBytes(60_000), WatchProxy.estimateBytes(120_000))
    }

    @Test
    fun theCacheNameFollowsTheSourceAndEverySetting() {
        val name = WatchProxy.fileName("123-600000")
        assertTrue(Regex("""proxy-[0-9a-f]{12}\.mp4""").matches(name), name)
        assertEquals(name, WatchProxy.fileName("123-600000", ToolsConfig.Watch()))
        assertNotEquals(name, WatchProxy.fileName("124-600000"))
        assertNotEquals(name, WatchProxy.fileName("123-600000", slow = true))
        assertNotEquals(name, WatchProxy.fileName("123-600000", ToolsConfig.Watch(videoKbps = 80)))
        assertNotEquals(name, WatchProxy.fileName("123-600000", ToolsConfig.Watch(proxyShortSide = 288)))
    }

    @Test
    fun aMadeCopyIsMovedIntoPlaceAndTheNextCallUsesTheCache() = runTest {
        val fs = InMemoryFileSystem()
        val tools = FakeToolRunner { cmd -> fs.writeDurably(cmd.last(), ByteArray(4_000)); ToolExec.Done(0, "", emptyList(), 10, false) }
        val proxy = WatchProxy(tools, "ffmpeg", fs)
        val first = assertIs<WatchProxy.Result.Made>(proxy.make("/p/source/movie.mp4", "9-60000", 60_000, "/p/.cache/watch"))
        assertFalse(first.cached)
        assertEquals("/p/.cache/watch/" + WatchProxy.fileName("9-60000"), first.path)
        assertEquals(4_000, first.bytes)
        assertFalse(fs.exists(first.path + ".tmp"), "the temporary name is gone")
        assertEquals("ffmpeg", tools.commands.single().first())
        assertTrue("-progress" in tools.commands.single(), "progress is read while it runs")
        val second = assertIs<WatchProxy.Result.Made>(proxy.make("/p/source/movie.mp4", "9-60000", 60_000, "/p/.cache/watch"))
        assertTrue(second.cached)
        assertEquals(1, tools.commands.size, "ffmpeg ran once")
    }

    /** Two makes of the same copy at once (Watch Mode and a prefetch): ffmpeg runs once, the second gets the made copy. */
    @Test
    fun twoMakesAtOnceRunFfmpegOnce() = runTest {
        val fs = InMemoryFileSystem()
        var runs = 0
        val tools = ToolRunner { cmd, _, _, _, _ ->
            runs++
            delay(1_000)
            fs.writeDurably(cmd.last(), ByteArray(4_000))
            ToolExec.Done(0, "", emptyList(), 10, false)
        }
        val proxy = WatchProxy(tools, "ffmpeg", fs)
        val both = listOf(async { proxy.make("/p/movie.mp4", "k2", 60_000, "/p/.cache/watch") },
            async { proxy.make("/p/movie.mp4", "k2", 60_000, "/p/.cache/watch") }).awaitAll()
        assertEquals(1, runs, "ffmpeg ran once")
        assertEquals(listOf(false, true), both.map { assertIs<WatchProxy.Result.Made>(it).cached })
    }

    @Test
    fun aFailedOrEmptyRunLeavesNoCopy() = runTest {
        val fs = InMemoryFileSystem()
        val failed = WatchProxy(FakeToolRunner(listOf("Invalid data found")) { ToolExec.Done(1, "", listOf("Invalid data found"), 10, false) }, "ffmpeg", fs)
            .make("/p/movie.mp4", "k", 60_000, "/p/.cache/watch")
        assertEquals(WatchProxy.Result.Failed("Invalid data found"), failed)
        val empty = WatchProxy(FakeToolRunner { cmd -> fs.writeDurably(cmd.last(), ByteArray(0)); ToolExec.Done(0, "", emptyList(), 10, false) }, "ffmpeg", fs)
            .make("/p/movie.mp4", "k", 60_000, "/p/.cache/watch")
        assertEquals(WatchProxy.Result.Failed("ffmpeg wrote no video"), empty)
        assertFalse(fs.exists("/p/.cache/watch/" + WatchProxy.fileName("k")))
        val missing = WatchProxy(FakeToolRunner { ToolExec.CannotStart("not found") }, "ffmpeg", fs).make("/p/movie.mp4", "k", 60_000, "/p/.cache/watch")
        assertEquals(WatchProxy.Result.Failed("ffmpeg cannot start: not found"), missing)
    }
}
