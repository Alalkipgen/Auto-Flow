package io.github.alalkipgen.autoflow.platform

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** A render package holds only what a render reads, and unpacks like a backup. */
class RenderPackageTest {
    private val tmp: File = Files.createTempDirectory("af-pack").toFile()

    @AfterTest
    fun cleanup() {
        tmp.deleteRecursively()
    }

    private fun file(path: String, text: String) = File(tmp, path).apply { parentFile.mkdirs(); writeText(text) }
    private fun file(path: String, bytes: ByteArray) = File(tmp, path).apply { parentFile.mkdirs(); writeBytes(bytes) }

    /** project.json → st (current version) → au takes; an old st version, an unused take and every cache / export. */
    private fun project(): File {
        file("Film.autoflow/project.json", """{"id":"p1","name":"Film","mode":"SUBTITLES","subtitles":{"current":"st_111111111111"},"music":"source/song.mp3"}""")
        file("Film.autoflow/source/movie.mp4", ByteArray(2_000) { 3 })
        file("Film.autoflow/source/song.mp3", ByteArray(500) { 4 })
        file("Film.autoflow/artifacts/st_111111111111.json", """{"cues":[{"take":"au_aaaaaaaaaaaa"}],"derivedFrom":null}""")
        file("Film.autoflow/artifacts/st_111111111111.meta.json", """{"id":"st_111111111111","derivedFrom":"st_222222222222"}""")
        file("Film.autoflow/artifacts/au_aaaaaaaaaaaa.wav", ByteArray(800) { 5 })
        file("Film.autoflow/artifacts/au_aaaaaaaaaaaa.meta.json", """{"id":"au_aaaaaaaaaaaa"}""")
        file("Film.autoflow/artifacts/st_222222222222.json", """{"cues":[{"take":"au_bbbbbbbbbbbb"}]}""")
        file("Film.autoflow/artifacts/au_bbbbbbbbbbbb.wav", ByteArray(900) { 6 })
        file("Film.autoflow/exports/film.mp4", ByteArray(100))
        file("Film.autoflow/inbox/shared.png", ByteArray(10))
        file("Film.autoflow/packages/old.zip", ByteArray(10))
        file("Film.autoflow/.cache/fonts/noto.ttf", ByteArray(10))
        file("Film.autoflow/source/.cache/thumb.png", ByteArray(10))
        file("Film.autoflow/project.json.bak", "{}")
        file("Film.autoflow/project.json.tmp", "{}")
        file("Film.autoflow/fonts/old.ttf", ByteArray(10) { 7 })
        return File(tmp, "Film.autoflow")
    }

    @Test
    fun planKeepsWhatTheRenderReadsAndDropsCachesExportsAndOldVersions() {
        val plan = RenderPackage.plan(project(), "Film.autoflow")
        assertEquals(RenderPackage.KIND, plan.kind)
        assertEquals(
            listOf(
                "Film.autoflow/artifacts/au_aaaaaaaaaaaa.meta.json",
                "Film.autoflow/artifacts/au_aaaaaaaaaaaa.wav",
                "Film.autoflow/artifacts/st_111111111111.json",
                "Film.autoflow/artifacts/st_111111111111.meta.json",
                "Film.autoflow/fonts/old.ttf",
                "Film.autoflow/project.json",
                "Film.autoflow/source/movie.mp4",
                "Film.autoflow/source/song.mp3",
            ),
            plan.entries.map { it.path },
            "the old version st_2… is named only in a .meta.json, so it and its take stay out",
        )
        assertEquals(listOf("Film.autoflow"), plan.projects.map { it.name })
    }

    @Test
    fun extrasReplaceAProjectFileAndAPackagedFontReplacesTheOldFonts() {
        val font = ByteArray(64) { 9 }
        val plan = RenderPackage.plan(project(), "Film.autoflow", listOf(
            PackageFile("render.json", """{"format":"autoflow-render"}""".encodeToByteArray()),
            PackageFile("fonts/Noto.ttf", font),
            PackageFile("source/song.mp3", ByteArray(3) { 1 }),
        ))
        val paths = plan.entries.map { it.path }
        assertTrue("Film.autoflow/render.json" in paths)
        assertTrue("Film.autoflow/fonts/Noto.ttf" in paths)
        assertFalse("Film.autoflow/fonts/old.ttf" in paths, "a packaged font replaces the project's fonts/")
        assertEquals(1, paths.count { it == "Film.autoflow/source/song.mp3" })
        assertEquals(3L, plan.entries.single { it.path == "Film.autoflow/source/song.mp3" }.size)
    }

    @Test
    fun packThenUnpackGivesTheProjectBackNextToAnExistingFolder() = runTest {
        val dir = project()
        val zip = File(tmp, "out/Film-render-package.zip")
        val packed = JvmRenderPackages().pack(dir.path, "Film.autoflow", listOf(PackageFile("render.json", "{}".encodeToByteArray())), zip.path)
        assertIs<PlatformResult.Ok<PackedProject>>(packed)
        assertEquals(9, packed.value.files)
        assertTrue(zip.isFile)
        assertFalse(File(zip.path + ".part").exists())
        ZipFile(zip).use { z -> assertTrue(z.getEntry(ProjectZip.MANIFEST)!!.let { e -> z.getInputStream(e).readBytes().decodeToString() }.contains("render-package")) }

        val dest = File(tmp, "other").apply { mkdirs() }
        File(dest, "Film.autoflow").mkdirs()
        val restored = JvmRenderPackages().unpack(zip.path, dest.path)
        assertIs<PlatformResult.Ok<List<RestoredProject>>>(restored)
        val folder = restored.value.single().folder
        assertTrue(restored.value.single().renamed, "an existing folder is never replaced")
        assertContentEquals(File(dir, "source/movie.mp4").readBytes(), File(dest, "$folder/source/movie.mp4").readBytes())
        assertTrue(File(dest, "$folder/render.json").isFile)
        assertFalse(File(dest, "$folder/exports").exists())
    }

    @Test
    fun configOnlyLeavesOutTheVideosAndRenderJsonIsReadWithoutUnpacking() = runTest {
        val dir = project()
        val zip = File(tmp, "out/Film-config-only.zip")
        val plan = """{"format":"autoflow-render","leftOut":[{"path":"source/movie.mp4","sizeBytes":2000,"durationMs":0}]}"""
        val packed = JvmRenderPackages().pack(dir.path, "Film.autoflow", listOf(PackageFile("render.json", plan.encodeToByteArray())), zip.path,
            leave = setOf("source/movie.mp4", "artifacts/au_aaaaaaaaaaaa.wav"))
        assertIs<PlatformResult.Ok<PackedProject>>(packed)
        assertEquals(7, packed.value.files)
        ZipFile(zip).use { z ->
            val names = z.entries().toList().map { it.name }
            assertFalse("Film.autoflow/source/movie.mp4" in names, names.toString())
            assertFalse("Film.autoflow/artifacts/au_aaaaaaaaaaaa.wav" in names)
            assertTrue("Film.autoflow/artifacts/au_aaaaaaaaaaaa.meta.json" in names, "the left-out artifact's record stays")
        }
        assertContentEquals(plan.encodeToByteArray(), assertIs<PlatformResult.Ok<ByteArray?>>(JvmRenderPackages().read(zip.path, "render.json")).value)
        assertEquals(null, assertIs<PlatformResult.Ok<ByteArray?>>(JvmRenderPackages().read(zip.path, "missing.json")).value)
        assertIs<PlatformResult.Failed>(JvmRenderPackages().read(File(dir, "source/song.mp3").path, "render.json"))
    }

    @Test
    fun aFolderWithoutAProjectIsNotPacked() = runTest {
        File(tmp, "empty").mkdirs()
        assertIs<PlatformResult.Failed>(JvmRenderPackages().pack(File(tmp, "empty").path, "x", emptyList(), File(tmp, "x.zip").path))
    }

    /** Over project: project.json is backed up and replaced, the video and old artifacts stay, new files come in. */
    @Test
    fun unpackOverReplacesTheProjectAndKeepsItsVideoAndFiles() = runTest {
        val dir = project()
        val zip = File(tmp, "out/Film-render-package.zip")
        file("Film.autoflow/artifacts/st_333333333333.json", """{"cues":[]}""")
        val packedJson = """{"id":"p1","name":"Film","mode":"SUBTITLES","subtitles":{"current":"st_333333333333"}}"""
        File(dir, "project.json").writeText(packedJson)
        assertIs<PlatformResult.Ok<PackedProject>>(JvmRenderPackages().pack(dir.path, "Film.autoflow",
            listOf(PackageFile("render.json", "{}".encodeToByteArray())), zip.path))
        File(dir, "artifacts/st_333333333333.json").delete()
        val here = """{"id":"p1","name":"Film","mode":"SUBTITLES","subtitles":{"current":"st_111111111111"},"edited":true}"""
        file("Film.autoflow/project.json", here)
        file("Film.autoflow/source/movie.mp4", ByteArray(2_000) { 9 })

        assertIs<PlatformResult.Ok<Unit>>(JvmRenderPackages().unpackOver(zip.path, dir.path))
        assertEquals(packedJson, File(dir, "project.json").readText())
        assertEquals(here, File(dir, "project.json.bak").readText(), "the project it replaced")
        assertTrue(File(dir, "source/movie.mp4").readBytes().all { it == 9.toByte() }, "the project's video stays; the package's is not copied over it")
        assertTrue(File(dir, "artifacts/st_333333333333.json").isFile, "a new artifact comes in")
        assertTrue(File(dir, "artifacts/au_bbbbbbbbbbbb.wav").isFile, "nothing is deleted")
        assertTrue(File(dir, "exports/film.mp4").isFile)
        assertTrue(File(dir, "render.json").isFile)
        assertEquals(listOf("Film.autoflow", "out"), tmp.list()!!.sorted(), "no unpack folder is left next to the project")
    }

    /** Sound in package: an extra read from its file goes in; a project never keeps one or packs its own. */
    @Test
    fun theSoundGoesInThePackageButNeverIntoAProject() = runTest {
        val dir = project()
        file("Film.autoflow/sound.flac", ByteArray(50) { 1 })
        val plain = File(tmp, "out/plain.zip")
        assertIs<PlatformResult.Ok<PackedProject>>(JvmRenderPackages().pack(dir.path, "Film.autoflow", emptyList(), plain.path))
        ZipFile(plain).use { z -> assertEquals(null, z.getEntry("Film.autoflow/sound.flac"), "a project's own sound is never packed") }
        val sound = file("cache/sound.flac", ByteArray(70) { 2 })
        val zip = File(tmp, "out/vm.zip")
        assertIs<PlatformResult.Ok<PackedProject>>(JvmRenderPackages().pack(dir.path, "Film.autoflow",
            listOf(PackageFile(PackageFile.SOUND, ByteArray(0), file = sound.path)), zip.path))
        ZipFile(zip).use { z -> assertContentEquals(sound.readBytes(), z.getInputStream(z.getEntry("Film.autoflow/sound.flac")).readBytes()) }
        val restored = assertIs<PlatformResult.Ok<List<RestoredProject>>>(JvmRenderPackages().unpack(zip.path, File(tmp, "other").path)).value
        assertFalse(File(tmp, "other/${restored.single().folder}/sound.flac").exists(), "opening leaves it out")
        File(dir, "sound.flac").delete()
        assertIs<PlatformResult.Ok<Unit>>(JvmRenderPackages().unpackOver(zip.path, dir.path))
        assertFalse(File(dir, "sound.flac").exists(), "over a project too")
    }

    @Test
    fun aDamagedPackageChangesNothingOverAProject() = runTest {
        val dir = project()
        val before = File(dir, "project.json").readText()
        val bad = File(tmp, "bad.zip").apply { writeBytes(ByteArray(100) { 1 }) }
        assertIs<PlatformResult.Failed>(JvmRenderPackages().unpackOver(bad.path, dir.path))
        assertEquals(before, File(dir, "project.json").readText())
        assertEquals("{}", File(dir, "project.json.bak").readText())
        assertFalse(tmp.list()!!.any { it.startsWith(".package-") })
    }

    @Test
    fun aFileLargerThanItsStatedSizeIsNotReadWhole() = runTest {
        val zip = File(tmp, "lying.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("Film.autoflow/render.json"))
            val block = ByteArray(1 shl 20)
            repeat(17) { z.write(block) }
            z.closeEntry()
        }
        // The central directory's uncompressed size (offset 24 of its header), rewritten to 10 bytes.
        val bytes = zip.readBytes()
        val header = (bytes.size - 4 downTo 0).first {
            bytes[it] == 'P'.code.toByte() && bytes[it + 1] == 'K'.code.toByte() && bytes[it + 2] == 1.toByte() && bytes[it + 3] == 2.toByte()
        }
        byteArrayOf(10, 0, 0, 0).copyInto(bytes, header + 24)
        zip.writeBytes(bytes)
        assertEquals(10L, ZipFile(zip).use { it.entries().nextElement().size })

        val got = assertIs<PlatformResult.Ok<ByteArray?>>(JvmRenderPackages().read(zip.path, "render.json"))
        assertNull(got.value)
    }
}
