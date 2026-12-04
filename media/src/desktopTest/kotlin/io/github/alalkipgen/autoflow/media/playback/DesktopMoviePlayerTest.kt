package io.github.alalkipgen.autoflow.media.playback

import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import org.junit.AssumptionViolatedException
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.*

class DesktopMoviePlayerTest {
    @Test fun missingMovieAndBadConfiguredDirectoryAreUnavailableNotStartupFailures() {
        assertIs<MovieOpen.Unavailable>(DesktopMoviePlayer.open("/does-not-exist/movie.mp4"))
        val file = Files.createTempFile("af-not-a-movie", ".mp4").toFile()
        try {
            val result = assertIs<MovieOpen.Unavailable>(DesktopMoviePlayer.open(file.path, file.path))
            assertTrue(result.reason.contains("Settings"))
        } finally { file.delete() }
    }

    @Test fun realInstalledVlcDecodesPausesSeeksChangesMediaAndReleases() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("DesktopMoviePlayerTest")
            ?: throw AssumptionViolatedException("ffmpeg / ffprobe unavailable")
        val dir = Files.createTempDirectory("af-vlc-runtime").toFile()
        val file = File(dir, "portrait.mp4")
        try {
            RealFfmpeg.ok(listOf(ffmpeg, "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=size=180x320:rate=25",
                "-t", "10", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-g", "25", file.path))
            val opened = DesktopMoviePlayer.open(file.path, System.getenv("AUTOFLOW_VLC_DIR"))
            if (opened is MovieOpen.Unavailable) {
                if (System.getenv("AUTOFLOW_EXPECT_VLC") == "1") fail(opened.reason)
                throw AssumptionViolatedException("No compatible separately installed VLC: ${opened.reason}")
            }
            val player = (opened as MovieOpen.Ready).player
            try {
                player.setPlaying(true)
                await("two changing decoded frames") { (player.frames.value?.serial ?: 0) > 2 }
                val first = player.frames.value!!
                await("source clock advances") { player.snapshot().positionMs > 600 }
                val second = player.frames.value!!
                assertFalse(first.bgra.contentEquals(second.bgra), "real changing video pixels, not a thumbnail")
                assertEquals(180 * 320, second.width * second.height, "decoder padding is cropped")
                assertTrue((3 until second.bgra.size step 4).all { second.bgra[it] == 0xFF.toByte() }, "RV32 unused alpha is normalized before offscreen compositing")
                player.setPlaying(false)
                await("paused") { player.snapshot().phase == MoviePhase.PAUSED }
                Thread.sleep(150)
                val paused = player.snapshot().positionMs
                Thread.sleep(250)
                assertTrue(abs(player.snapshot().positionMs - paused) <= 80, "pause freezes the actual decoder clock")
                player.seek(5_000)
                await("paused seek changes actual source clock") { abs(player.snapshot().positionMs - 5_000) < 250 }
                player.setRate(0.8f); player.setPlaying(true)
                await("resume after seek") { player.snapshot().positionMs > 5_400 }
                assertNull(player.snapshot().problem)
            } finally { player.close(); player.close() }
            assertEquals(MoviePhase.CLOSED, player.snapshot().phase)
            assertNull(player.frames.value)
            player.setPlaying(true); player.seek(0) // disposed player is safe and never revived
            assertEquals(MoviePhase.CLOSED, player.snapshot().phase)
            // A project/media replacement creates a NEW decoder, rather than retaining the first file or frame.
            val replacement = assertIs<MovieOpen.Ready>(DesktopMoviePlayer.open(file.path, System.getenv("AUTOFLOW_VLC_DIR"))).player
            try { replacement.setPlaying(true); await("replacement frame") { replacement.frames.value != null } }
            finally { replacement.close() }
            println("PLAYBACK_EVIDENCE: real VLC frames changed; pause <=80ms; paused seek ±250ms; rate/resume; close twice; replacement decode")
        } finally { dir.deleteRecursively() }
    }

    /**
     * Paused seek (CI probe: 15 of 15 before the fix): paused just after the 4 s keyframe, a paused seek made at once back to
     * 3.5 s made libVLC report 3500 but show a picture from before the seek. The target picture must arrive, and no
     * other picture may be published after the seek. Also paused later (4.5 s) and seeking 30 ms after the pause.
     */
    @Test fun aPausedSeekBackIntoThePreviousPictureGroupShowsTheTargetPicture() {
        val (ffmpeg, _) = RealFfmpeg.orSkip("DesktopMoviePlayerTest")
            ?: throw AssumptionViolatedException("ffmpeg / ffprobe unavailable")
        val dir = Files.createTempDirectory("af-vlc-paused-seek").toFile()
        val file = File(dir, "patches.mp4")
        try {
            // Top-left patch: red 0-2 s, green 2-4 s, blue 4-6 s; one keyframe a second.
            val patches = listOf("0xff0000", "0x00ff00", "0x0000ff").mapIndexed { i, c ->
                "drawbox=x=0:y=0:w=80:h=60:color=$c:t=fill:enable='gte(t,${i * 2})*lt(t,${i * 2 + 2})'" }.joinToString(",")
            RealFfmpeg.ok(listOf(ffmpeg, "-v", "error", "-nostdin", "-y", "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=25", "-t", "6",
                "-vf", patches, "-c:v", "libx264", "-pix_fmt", "yuv420p", "-g", "25", file.path))
            val cases = listOf(4_050L to 0L, 4_050L to 0L, 4_050L to 0L, 4_500L to 0L, 4_500L to 30L, 4_050L to 30L)
            val latency = mutableListOf<Long>()
            cases.forEachIndexed { trial, (pauseFrom, delay) ->
                val opened = DesktopMoviePlayer.open(file.path, System.getenv("AUTOFLOW_VLC_DIR"))
                if (opened is MovieOpen.Unavailable) {
                    if (System.getenv("AUTOFLOW_EXPECT_VLC") == "1") fail(opened.reason)
                    throw AssumptionViolatedException("No compatible separately installed VLC: ${opened.reason}")
                }
                val player = (opened as MovieOpen.Ready).player
                try {
                    player.seek(3_500); player.setPlaying(true)
                    awaitFast("playing into the blue range") { player.snapshot().let { it.phase == MoviePhase.PLAYING && it.positionMs >= pauseFrom } && player.frames.value != null }
                    player.setPlaying(false)
                    awaitFast("paused") { player.snapshot().phase == MoviePhase.PAUSED }
                    if (delay > 0) Thread.sleep(delay)
                    player.seek(3_500)
                    // Read after seek(): libVLC shows one more picture about a frame after PAUSED. Read before, that
                    // picture could land in between and count as "after the seek" (1 of 240 trials in a traced CI
                    // run: B published 1 ms before the seek). The player keeps back every picture from the seek on.
                    val before = player.frames.value?.serial ?: 0
                    val start = System.nanoTime()
                    val seen = mutableListOf<String>()
                    var last = before
                    var lastPoll = 0L
                    while (System.nanoTime() - start < 3_000_000_000L && seen.lastOrNull() != "G") {
                        // Like the UI: a snapshot every 40 ms (the confirming seek is sent from there).
                        if (System.nanoTime() - lastPoll >= 40_000_000L) { lastPoll = System.nanoTime(); player.snapshot() }
                        val f = player.frames.value
                        if (f != null && f.serial != last) { last = f.serial; seen += patch(f) }
                        Thread.sleep(3)
                    }
                    latency += (System.nanoTime() - start) / 1_000_000
                    assertEquals("G", seen.lastOrNull(), "trial $trial ($pauseFrom ms, +$delay ms): pictures after the seek: $seen")
                    assertEquals(listOf("G"), seen, "trial $trial: only the seek's own picture is published after it")
                    assertTrue(abs(player.snapshot().positionMs - 3_500) < 250)
                } finally { player.close() }
            }
            println("PLAYBACK_EVIDENCE: paused seek 4.05/4.5 s -> 3.5 s shows only the 3.5 s picture; latency ms $latency")
        } finally { dir.deleteRecursively() }
    }

    private fun awaitFast(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000L
        while (!condition() && System.nanoTime() < end) Thread.sleep(5)
        assertTrue(condition(), "Timed out: $what")
    }

    /** Colour of the top-left patch (R / G / B), "?" otherwise. */
    private fun patch(f: MovieFrame?): String {
        if (f == null) return "-"
        val i = (f.height / 10) * f.rowBytes + (f.width / 10) * 4
        val b = f.bgra[i].toInt() and 255; val g = f.bgra[i + 1].toInt() and 255; val r = f.bgra[i + 2].toInt() and 255
        return when {
            r > 180 && g < 70 && b < 70 -> "R"
            r < 70 && g > 180 && b < 70 -> "G"
            r < 70 && g < 70 && b > 180 -> "B"
            else -> "?"
        }
    }

    private fun await(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000L
        while (!condition() && System.nanoTime() < end) Thread.sleep(30)
        assertTrue(condition(), "Timed out: $what")
    }
}
