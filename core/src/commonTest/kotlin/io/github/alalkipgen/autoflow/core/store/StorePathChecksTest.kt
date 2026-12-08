package io.github.alalkipgen.autoflow.core.store

import io.github.alalkipgen.autoflow.core.CoreError
import io.github.alalkipgen.autoflow.core.CoreResult
import io.github.alalkipgen.autoflow.core.io.InMemoryFileSystem
import io.github.alalkipgen.autoflow.core.library.LibraryStore
import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.model.ArtifactKind
import io.github.alalkipgen.autoflow.core.recap.AiJob
import io.github.alalkipgen.autoflow.core.recap.AiJobKind
import io.github.alalkipgen.autoflow.core.recap.AiJobStore
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A damaged or hand-edited file never makes a store read, copy or write outside its own folder: an artifact sidecar
 * must name `<id>.<ext>`, a Library file must be `files/<name>`, an AI job id must be letters, digits, `-` and `_`.
 */
class StorePathChecksTest {
    private val fs = InMemoryFileSystem().apply { createDirectories("/outside"); writeDurably("/outside/secret.wav", byteArrayOf(9)) }

    @Test fun anArtifactSidecarNamingAnotherFileIsDamaged() {
        val store = ArtifactStore(fs, "/p/a", TestClock())
        val a = (store.put(byteArrayOf(1, 2), ArtifactKind.AUDIO, "wav") as CoreResult.Ok).value
        val sidecar = "/p/a/artifacts/${a.id}.meta.json"
        val original = fs.read(sidecar).decodeToString()
        for (file in listOf("../../../outside/secret.wav", "/outside/secret.wav", "au_000000000000.wav", "${a.id}.wav/../x", "${a.id}.")) {
            fs.writeDurably(sidecar, original.replace("\"${a.file}\"", "\"$file\"").encodeToByteArray())
            assertIs<CoreError.Corrupt>(assertIs<CoreResult.Err>(store.get(a.id), file).error, file)
            assertIs<CoreResult.Err>(store.readBytes(a.id), file)
            assertEquals(listOf("${a.id}.meta.json"), (store.scan() as CoreResult.Ok).value.unreadable, file)
        }
        fs.writeDurably(sidecar, original.encodeToByteArray())
        assertContentEquals(byteArrayOf(1, 2), (store.readBytes(a.id) as CoreResult.Ok).value)
    }

    @Test fun anIdThatIsNotAnArtifactIdNeverNamesAPath() {
        val store = ArtifactStore(fs, "/p/a", TestClock())
        fs.createDirectories("/p/outside")
        for (id in listOf("../outside/x", "au_../../x", "/outside/secret")) {
            assertIs<CoreError.InvalidInput>(assertIs<CoreResult.Err>(store.get(ArtifactId(id))).error, id)
            assertIs<CoreResult.Err>(store.readBytes(ArtifactId(id)), id)
        }
    }

    @Test fun aLibraryFileMustBeAPlainNameInFiles() {
        val library = LibraryStore(fs, "/lib")
        fs.createDirectories("/lib/files")
        fs.writeDurably("/lib/files/logo.png", byteArrayOf(1))
        fs.createDirectories("/proj")
        assertEquals("/lib/files/logo.png", library.assetPath("files/logo.png"))
        assertEquals("/proj/logo.png", library.copyAsset("files/logo.png", "/proj"))
        for (bad in listOf("files/../../outside/secret.wav", "/outside/secret.wav", "files/a/b.png", "files/", "logo.png", "files/..\\x", "files/C:x")) {
            assertRefused(bad) { library.assetPath(bad) }
            assertRefused(bad) { library.copyAsset(bad, "/proj") }
        }
        assertEquals("files/kit_logo.png", library.copyAssetFromPath("/lib/files/logo.png", "kit_logo.png"))
        for (bad in listOf("../outside.png", "a/b.png", "..", "")) {
            assertRefused(bad) { library.copyAssetFromPath("/lib/files/logo.png", bad) }
        }
    }

    @Test fun anAiJobIdNeverNamesAnotherPath() {
        val jobs = AiJobStore(fs, "/jobs")
        val job = AiJob(id = "tx-p1-1-a", kind = AiJobKind.TTS_ALL, project = "/p/a", items = listOf("0"))
        jobs.save(job)
        fs.writeDurably("/jobs/not a job.json", "{}".encodeToByteArray())
        for (bad in listOf("../outside/secret", "a/b", "x.y", "")) {
            assertEquals(AiJobStore.Read.Missing, jobs.read(bad), bad)
            assertNull(jobs.update(bad) { it.copy(items = emptyList()) }, bad)
            assertRefused(bad) { jobs.save(job.copy(id = bad)) }
        }
        assertEquals(listOf("tx-p1-1-a"), jobs.loadAll().map { it.id })
        assertEquals(emptyList(), jobs.damaged())
    }

    /** Refused by the store's own check (not by the file system failing later). */
    private fun assertRefused(what: String, block: () -> Unit) {
        val e = assertFailsWith<IllegalArgumentException>(what) { block() }
        assertTrue(e.message.orEmpty().startsWith("Not a"), "$what: ${e.message}")
    }
}
