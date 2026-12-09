package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.media.render.FfmpegRunner.Outcome
import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FilterGraphFileTest {
    private val long = "anullsrc=d=1," + "volume=1,".repeat(1_000) + "anull[a]"

    private fun args(graph: String) = listOf("-y", "-filter_complex", graph, "-map", "[a]", "out.wav")

    /** Runs every command through [answer] and remembers it with the graph file's text at that moment. */
    private class Tools(val fs: InMemoryFileSystem, val answer: (List<String>, (String) -> Unit) -> ToolExec) : ToolRunner {
        val commands = mutableListOf<List<String>>()
        val graphs = mutableListOf<String?>()
        override suspend fun run(command: List<String>, workDir: String, timeoutMs: Long, keepOutput: Boolean, onLine: (String) -> Unit): ToolExec {
            commands += command
            val i = command.indexOfFirst { it == "-/filter_complex" || it == "-filter_complex_script" }
            graphs += if (i < 0) null else fs.read(command[i + 1]).decodeToString()
            return answer(command, onLine)
        }
    }

    private fun ok(): (List<String>, (String) -> Unit) -> ToolExec = { _, _ -> ToolExec.Done(0, "", emptyList(), 5, false) }

    private fun graphFiles(fs: InMemoryFileSystem) = fs.list("/work/${FilterGraphFile.DIR}")

    @Test fun aShortGraphStaysOnTheCommandLine() = runTest {
        val fs = InMemoryFileSystem()
        val tools = Tools(fs, ok())
        assertIs<Outcome.Rendered>(FfmpegRunner(tools, "ffmpeg", fs).render(args("anullsrc=d=1[a]"), "/work", 1_000))
        assertEquals(args("anullsrc=d=1[a]"), tools.commands.single().drop(5))
        assertEquals(emptyList(), fs.log, "nothing written")
    }

    @Test fun aLongGraphGoesToAFileThatIsDeletedAfterwards() = runTest {
        val fs = InMemoryFileSystem()
        val tools = Tools(fs, ok())
        assertIs<Outcome.Rendered>(FfmpegRunner(tools, "ffmpeg", fs).render(args(long), "/work", 1_000))
        val cmd = tools.commands.single()
        val at = cmd.indexOf("-/filter_complex")
        assertTrue(at > 0 && "-filter_complex" !in cmd && long !in cmd, cmd.toString())
        assertTrue(cmd[at + 1].startsWith("/work/${FilterGraphFile.DIR}/graph-") && cmd[at + 1].endsWith(".txt"), cmd[at + 1])
        assertEquals(long, tools.graphs.single(), "ffmpeg reads the whole graph")
        assertEquals(listOf("-map", "[a]", "out.wav"), cmd.takeLast(3))
        assertEquals(emptyList(), graphFiles(fs), "the file is gone after the run")
    }

    @Test fun anOlderFfmpegGetsTheScriptFormOfTheSameFile() = runTest {
        val fs = InMemoryFileSystem()
        val tools = Tools(fs) { cmd, onLine ->
            if ("-/filter_complex" in cmd) {
                onLine("Unrecognized option '/filter_complex'.")
                onLine("Error splitting the argument list: Option not found")
                ToolExec.Done(8, "", emptyList(), 5, false)
            } else {
                ToolExec.Done(0, "", emptyList(), 5, false)
            }
        }
        assertIs<Outcome.Rendered>(FfmpegRunner(tools, "ffmpeg", fs).render(args(long), "/work", 1_000))
        assertEquals(2, tools.commands.size)
        val second = tools.commands[1]
        val at = second.indexOf("-filter_complex_script")
        assertEquals(tools.commands[0][tools.commands[0].indexOf("-/filter_complex") + 1], second[at + 1], "the same file")
        assertEquals(listOf<String?>(long, long), tools.graphs)
        assertEquals(emptyList(), graphFiles(fs))
    }

    @Test fun otherFailuresAreNotRetriedAndStillCleanUp() = runTest {
        val fs = InMemoryFileSystem()
        val tools = Tools(fs) { _, onLine -> onLine("Error initializing filters"); ToolExec.Done(1, "", emptyList(), 5, false) }
        val r = assertIs<Outcome.Failed>(FfmpegRunner(tools, "ffmpeg", fs).render(args(long), "/work", 1_000))
        assertEquals(listOf("Error initializing filters"), r.tail)
        assertEquals(1, tools.commands.size)
        assertEquals(emptyList(), graphFiles(fs))
    }

    @Test fun aCancelStopsAndCleansUp() = runTest {
        val fs = InMemoryFileSystem()
        val tools = Tools(fs) { _, _ -> throw CancellationException("stopped") }
        assertFailsWith<CancellationException> { FfmpegRunner(tools, "ffmpeg", fs).render(args(long), "/work", 1_000) }
        assertFailsWith<CancellationException> { FfmpegRunner(tools, "ffmpeg", fs).measure(args(long), "/work", 1_000) }
        assertEquals(emptyList(), graphFiles(fs))
    }

    @Test fun aGraphThatCannotBeWrittenDoesNotStartFfmpeg() = runTest {
        val fs = InMemoryFileSystem(failWhen = { op, _ -> op == "write" })
        val tools = Tools(fs, ok())
        val r = assertIs<Outcome.CannotStart>(FfmpegRunner(tools, "ffmpeg", fs).render(args(long), "/work", 1_000))
        assertTrue("filter graph" in r.message, r.message)
        assertEquals("", FfmpegRunner(tools, "ffmpeg", fs).measure(args(long), "/work", 1_000), "the measurement falls back")
        assertEquals(emptyList(), tools.commands)
    }

    @Test fun theMeasurementReadsALongGraphFromAFileToo() = runTest {
        val fs = InMemoryFileSystem()
        val tools = Tools(fs) { _, onLine -> onLine("{\"input_i\" : \"-20\"}"); ToolExec.Done(0, "", emptyList(), 5, false) }
        assertEquals("{\"input_i\" : \"-20\"}\n", FfmpegRunner(tools, "ffmpeg", fs).measure(args(long), "/work", 1_000))
        assertTrue("-/filter_complex" in tools.commands.single())
        assertEquals(long, tools.graphs.single())
        assertEquals(emptyList(), graphFiles(fs))
    }

    @Test fun withoutAFileSystemTheCommandIsAsBefore() = runTest {
        val tools = Tools(InMemoryFileSystem(), ok())
        FfmpegRunner(tools, "ffmpeg").render(args(long), "/work", 1_000)
        assertEquals(args(long), tools.commands.single().drop(5))
        assertEquals(listOf(-1, 2), listOf(FilterGraphFile.longGraphs(args("x")).firstOrNull() ?: -1, FilterGraphFile.longGraphs(args(long)).single()))
        assertEquals(listOf(4), FilterGraphFile.longGraphs(listOf("-i", "a", "-y", "-lavfi", long)), "-lavfi too")
    }
}
