package io.github.alalkipgen.autoflow.ui.recap

import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.recap.RecapSources
import io.github.alalkipgen.autoflow.core.recap.RecapV2
import io.github.alalkipgen.autoflow.core.store.ProjectStore
import io.github.alalkipgen.autoflow.ui.projects.CurrentProject
import io.github.alalkipgen.autoflow.ui.projects.ProjectIndex
import io.github.alalkipgen.autoflow.ui.projects.ProjectSession
import kotlin.test.Test
import kotlin.test.assertEquals

/** Scene transcription's coverage reads only the `.srt` subtitle import wrote, never a path a damaged project names. */
class SceneTranscriberCuesTest {
    private val fs = InMemoryFileSystem()
    private val tx = SceneTranscriber(ProjectSession(fs, ProjectStore(fs), ProjectIndex(fs, "/app/projects.json"), CurrentProject()), fs, null, null)
    private fun naming(rel: String) = RecapV2(sources = RecapSources(subtitles = rel))

    @Test fun onlyTheImportedSubtitlesFileIsRead() {
        fs.createDirectories("/p/A.autoflow/source"); fs.createDirectories("/p/B.autoflow/source")
        fs.writeDurably("/p/A.autoflow/source/subtitles.srt", "1\n00:00:01,000 --> 00:00:02,000\nHere\n".encodeToByteArray())
        fs.writeDurably("/p/B.autoflow/source/other.srt", "1\n00:00:05,000 --> 00:00:06,000\nThere\n".encodeToByteArray())
        assertEquals(listOf(1_000L), tx.cuesOf("/p/A.autoflow", naming("source/subtitles.srt")).map { it.startMs })
        assertEquals(listOf(1_000L), tx.cuesOf("/p/A.autoflow", naming("../B.autoflow/source/other.srt")).map { it.startMs },
            "never another project's file")
        assertEquals(emptyList(), tx.cuesOf("/p/B.autoflow", naming("source/other.srt")), "B has no imported subtitles")
        assertEquals(emptyList(), tx.cuesOf("/p/A.autoflow", RecapV2()))
    }
}
