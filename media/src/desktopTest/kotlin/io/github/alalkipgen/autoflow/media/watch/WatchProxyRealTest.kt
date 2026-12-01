package io.github.alalkipgen.autoflow.media.watch

import io.github.alalkipgen.autoflow.media.render.LocalFs
import io.github.alalkipgen.autoflow.media.render.ProcessTools
import io.github.alalkipgen.autoflow.media.render.RealFfmpeg
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * P13-1 with a real ffmpeg (next-level §9): the proxy of synthetic movies — landscape, portrait, small without sound —
 * has its short side at most 360 (never larger than the source), one frame a second (or one in two), mono 16 kHz sound
 * when the source has sound, and about the estimated size. The same graph runs on Android and Windows (`WatchProxy.args`).
 */
class WatchProxyRealTest {
    private fun probe(ffprobe: String, file: File): List<String> {
        val (code, out) = RealFfmpeg.run(listOf(ffprobe, "-v", "error", "-count_frames", "-show_entries",
            "stream=codec_type,width,height,nb_read_frames,sample_rate,channels", "-of", "csv=p=0", file.path))
        assertEquals(0, code, out)
        return out.trim().lines().filter { it.isNotBlank() }
    }

    private fun source(ffmpeg: String, dir: File, name: String, size: String, seconds: Int, sound: Boolean): File {
        val f = File(dir, name)
        val audio = if (sound) listOf("-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000") else emptyList()
        RealFfmpeg.ok(listOf(ffmpeg, "-hide_banner", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=size=$size:rate=25") + audio +
            listOf("-t", seconds.toString(), "-c:v", "libx264", "-pix_fmt", "yuv420p") + (if (sound) listOf("-c:a", "aac", "-ac", "2") else emptyList()) +
            listOf(f.path))
        return f
    }

    @Test
    fun landscapePortraitAndASmallSilentMovie() {
        val (ffmpeg, ffprobe) = RealFfmpeg.orSkip("WatchProxyRealTest") ?: return
        val dir = Files.createTempDirectory("watch-proxy").toFile()
        try {
            val proxy = WatchProxy(ProcessTools(), ffmpeg, LocalFs())
            val cache = File(dir, ".cache/watch").path
            fun make(src: File, key: String, slow: Boolean = false): File = runBlocking {
                val r = proxy.make(src.path, key, 12_000, cache, slow = slow)
                File(assertIs<WatchProxy.Result.Made>(r, r.toString()).path)
            }
            val wide = make(source(ffmpeg, dir, "wide.mp4", "1280x720", 12, sound = true), "wide")
            val w = probe(ffprobe, wide)
            assertTrue(w.any { it.startsWith("video,640,360,") }, "$w")
            val frames = w.first { it.startsWith("video") }.split(',').last().toInt()
            assertTrue(frames in 11..13, "one frame a second: $w")
            assertTrue(w.any { it.startsWith("audio,16000,1") }, "mono 16 kHz: $w")
            assertTrue(wide.length() < 2 * WatchProxy.estimateBytes(12_000) + 50_000, "${wide.length()} bytes")

            val tall = probe(ffprobe, make(source(ffmpeg, dir, "tall.mp4", "720x1280", 12, sound = true), "tall"))
            assertTrue(tall.any { it.startsWith("video,360,640,") }, "$tall")

            val small = probe(ffprobe, make(source(ffmpeg, dir, "small.mp4", "320x180", 12, sound = false), "small"))
            assertTrue(small.single().startsWith("video,320,180,"), "not scaled up, no sound stream: $small")

            val slow = probe(ffprobe, make(source(ffmpeg, dir, "slow.mp4", "1280x720", 12, sound = true), "slow", slow = true))
            val slowFrames = slow.first { it.startsWith("video") }.split(',').last().toInt()
            assertTrue(slowFrames in 5..7, "one frame in two seconds: $slow")
            assertTrue(File(cache).list()!!.none { it.endsWith(".tmp") })
        } finally {
            dir.deleteRecursively()
        }
    }
}
