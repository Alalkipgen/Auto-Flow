package io.github.alalkipgen.autoflow.android.selftest

import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Media3 self-test frame: a picture that cannot be written leaves no file and does not stop the run. */
class FrameWriteTest {
    private val dir = Files.createTempDirectory("frame-write").toFile()

    @Test fun aWrittenFrameIsKept() {
        val png = dir.resolve("m1.png")
        assertTrue(Media3Fallback.writeFrame(png) { it.write(byteArrayOf(1, 2, 3)); true })
        assertContentEquals(byteArrayOf(1, 2, 3), png.readBytes())
    }

    @Test fun aFolderThatIsGoneOrAFailedWriteIsNoPicture() {
        val gone = dir.resolve("not-a-folder").apply { writeText("file") }.resolve("m1.png")
        assertFalse(Media3Fallback.writeFrame(gone) { true }, "the folder is a file: no picture, no exception")
        val full = dir.resolve("m2.png")
        assertFalse(Media3Fallback.writeFrame(full) { it.write(1); throw IOException("No space left on device") })
        assertFalse(full.exists(), "a half-written picture is removed")
        val refused = dir.resolve("m3.png")
        assertFalse(Media3Fallback.writeFrame(refused) { false })
        assertFalse(refused.exists(), "a frame the encoder refused leaves no empty file")
    }
}
