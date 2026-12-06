package io.github.alalkipgen.autoflow.media.render

/**
 * Long → Shorts: one clip of a long video made into a 9:16 Short as one direct ffmpeg command — the
 * same on Android, Windows and Linux. The picture fits inside [WIDTH]×[HEIGHT] (never cropped) on a blurred, filled
 * copy of itself (blurred at a quarter size, then scaled up — cheap on the phone), and the clip's captions are
 * burned below the picture from an `.ass` of clip times (the clip starts at 0). Input seeking (`-ss` before `-i`) is
 * frame-exact because the picture is made again (H.264), and the sound is AAC. Output = [MediaTaskJob.PART] →
 * [output] in the project's `shorts/` folder.
 */
object ShortRender {
    const val KIND = "short"
    const val DIR = "shorts"
    const val WIDTH = 1080
    const val HEIGHT = 1920

    /**
     * Where captions sit (0–1 of the frame) for a [sourceWidth] × [sourceHeight] picture: centred on the blurred band
     * below a landscape picture, inside the safe area; null = the usual bottom place (a tall picture leaves no band).
     */
    fun captionY(sourceWidth: Int, sourceHeight: Int): Float? {
        if (sourceWidth <= 0 || sourceHeight <= 0) return null
        val pictureH = minOf(HEIGHT.toFloat(), WIDTH.toFloat() * sourceHeight / sourceWidth) / HEIGHT
        val below = 0.5f + pictureH / 2f
        val floor = 1f - SafeArea.TALL.bottom
        return if (floor - below < MIN_BAND) null else (below + floor) / 2f
    }

    /** The least band (share of the height) the captions sit on. */
    private const val MIN_BAND = 0.08f

    /** `[0:v]` → `[v]`: the blurred fill, the whole picture centred on it, then the captions when [ass] is given. */
    fun filter(ass: String?, fontsDir: String): String {
        val qw = WIDTH / 4
        val qh = HEIGHT / 4
        return "[0:v]split=2[bg][fg];" +
            "[bg]scale=$qw:$qh:force_original_aspect_ratio=increase,crop=$qw:$qh,gblur=sigma=8,scale=$WIDTH:$HEIGHT,setsar=1[b];" +
            "[fg]scale=$WIDTH:$HEIGHT:force_original_aspect_ratio=decrease,setsar=1[f];" +
            "[b][f]overlay=(W-w)/2:(H-h)/2,format=yuv420p" + (ass?.let { "," + SubtitleBurn.filter(it, fontsDir) } ?: "") + "[v]"
    }

    /** ffmpeg's arguments: [source] from [startMs] to [endMs] (paths relative to the project) into [MediaTaskJob.PART]. */
    fun args(source: String, startMs: Long, endMs: Long, ass: String?, fontsDir: String, x264Preset: String, crf: Int): List<String> =
        listOf("-hide_banner", "-y", "-nostdin", "-ss", RenderCompiler.sec(startMs), "-i", source, "-t", RenderCompiler.sec(endMs - startMs),
            "-filter_complex", filter(ass, fontsDir), "-map", "[v]", "-map", "0:a:0?",
            "-c:v", "libx264", "-preset", x264Preset, "-crf", crf.toString(), "-pix_fmt", "yuv420p",
            "-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", "-f", "mp4", MediaTaskJob.PART)

    /**
     * `shorts/<film>-<start s>-<end s>-9x16[-cc[<place>]].mp4`: the same clip of the same film always gets the same name;
     * captions moved by hand add their place ([io.github.alalkipgen.autoflow.core.recap.CaptionPlace.key]), so another place is another file.
     */
    fun output(source: String, startMs: Long, endMs: Long, captions: Boolean, place: String = ""): String =
        "$DIR/${name(source)}-${startMs / 1000}-${(endMs + 999) / 1000}-9x16${if (captions) "-cc$place" else ""}.mp4"

    /** The clip's `.ass` beside the other burn files (not an artifact). */
    fun assPath(source: String, startMs: Long, endMs: Long): String = ".cache/shorts/${name(source)}-${startMs / 1000}-${(endMs + 999) / 1000}.ass"

    fun task(source: String, startMs: Long, endMs: Long, ass: String?, fontsDir: String, x264Preset: String, crf: Int, place: String = ""): MediaTaskJob =
        MediaTaskJob(KIND, args(source, startMs, endMs, ass, fontsDir, x264Preset, crf), output(source, startMs, endMs, ass != null, place), endMs - startMs)

    private fun name(source: String): String = source.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
        .map { if (it.isLetterOrDigit() || it.code in 0x1000..0x109F) it else '-' }.joinToString("").trim('-').ifEmpty { "movie" }.take(60)
}
