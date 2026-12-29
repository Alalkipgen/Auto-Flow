package io.github.alalkipgen.autoflow.android

import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import java.io.IOException
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** Shares copied at the same time under one name each keep their own file: none replaces another. */
class SharedClaimTest {
    @Test fun sameNamedSharesFinishingTogetherAllStay() {
        val dir = Files.createTempDirectory("shared-claim").toFile()
        val count = 12
        val parts = (0 until count).map { i -> dir.resolve(".clip.mp4.$i.part").apply { writeText("share $i") } }
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(count)
        val claimed = parts.map { part -> pool.submit<Boolean> { start.await(); claim(part, dir, "clip.mp4") } }
        start.countDown()
        assertTrue(claimed.all { it.get(30, TimeUnit.SECONDS) })
        pool.shutdown()
        val kept = dir.listFiles()!!.filter { !it.name.startsWith(".") }
        assertEquals(count, kept.size, "every share has its own file: ${kept.map { it.name }}")
        assertEquals((0 until count).map { "share $it" }.toSet(), kept.map { it.readText() }.toSet())
        assertTrue("clip.mp4" in kept.map { it.name } && "clip (2).mp4" in kept.map { it.name })
    }

    @Test fun aCopyThatBreaksLeavesNoPart() {
        val part = Files.createTempDirectory("shared-part").toFile().resolve(".clip.mp4.1.part")
        assertFailsWith<IOException> { writingPart(part) { part.writeText("half"); throw IOException("the stream broke") } }
        assertFalse(part.exists())
        assertEquals(4, writingPart(part) { part.writeText("done"); part.length().toInt() })
        assertTrue(part.exists(), "a whole copy stays")
    }
}
