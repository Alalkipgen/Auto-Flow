package io.github.alalkipgen.autoflow.desktop

import androidx.compose.ui.geometry.Size
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The computer app's icons are the owner's logo files, unchanged (their SHA-256 from the owner's SHA256SUMS.txt). */
class AppIconTest {
    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test fun theWindowIconIsTheLogoAt192px() {
        assertEquals(Size(192f, 192f), appIcon().intrinsicSize)
        val bytes = checkNotNull(javaClass.getResourceAsStream(APP_ICON)).use { it.readBytes() }
        assertEquals("2662eb3d12aeb91e9f97236ffd6cb1dd7b75799874f0e0e149d21b72cd52c5ba", sha256(bytes))
    }

    @Test fun theInstallerAndMenuIconsAreTheOwnersFiles() {
        assertEquals("529dcdccb85c0aff32f553036a042288227b14266c8507f1f92fa6e3d4c61c31", sha256(File("icons/AutoFlow.ico").readBytes()))
        assertEquals("5171a6a9a5c8ba57e72a7c7d1fffd4f101cb0404566ec0668b641860320537f7", sha256(File("icons/AutoFlow-Logo-512.png").readBytes()))
    }

    /** `sha256sum -c SHA256SUMS.txt` in docs/brand/: the master copy is what the owner sent. */
    @Test fun theBrandMasterCopyMatchesItsChecksums() {
        val dir = File("../docs/brand")
        val lines = File(dir, "SHA256SUMS.txt").readLines().filter { it.isNotBlank() }
        assertEquals(listOf("AutoFlow-Logo.svg", "AutoFlow-Mark.svg"), lines.map { it.substringAfter("  ") })
        lines.forEach { line ->
            val (hash, name) = line.split("  ", limit = 2)
            assertEquals(hash, sha256(File(dir, name).readBytes()), name)
        }
    }
}
