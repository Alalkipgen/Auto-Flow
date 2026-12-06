package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.core.recap.CaptionSize
import io.github.alalkipgen.autoflow.core.recap.CaptionStyle
import io.github.alalkipgen.autoflow.core.recap.SrtCue
import io.github.alalkipgen.autoflow.core.text.CaptionWidth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The burn is one fixed ffmpeg command; cues keep their own times; long lines break, never mid-syllable. */
class SubtitleBurnTest {
    @Test
    fun argsKeepPictureAndCopySound() {
        assertEquals(
            listOf("-y", "-nostdin", "-i", "source/movie.mp4", "-vf", "ass=filename=.cache/burn/a.ass:fontsdir=.cache/fonts",
                "-map", "0:v:0", "-map", "0:a:0?", "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p",
                "-c:a", "copy", "-movflags", "+faststart", "-f", "mp4", MediaTaskJob.PART),
            SubtitleBurn.args("source/movie.mp4", ".cache/burn/a.ass", ".cache/fonts", "aac", "veryfast", 20))
        val opus = SubtitleBurn.args("source/movie.mkv", ".cache/burn/a.ass", ".cache/fonts", "opus", "veryfast", 20)
        assertEquals(listOf("-c:a", "aac", "-b:a", "192k"), opus.subList(opus.indexOf("-c:a"), opus.indexOf("-c:a") + 4))
        assertTrue(SubtitleBurn.args("s.mp4", "a.ass", "f", null, "fast", 18).containsAll(listOf("-c:a", "copy")))
        assertTrue(SubtitleBurn.copiesSound("AAC") && SubtitleBurn.copiesSound("mp3") && !SubtitleBurn.copiesSound("pcm_s16le"))
        // A Windows path or a quote survives the filter parser.
        assertTrue(SubtitleBurn.args("s.mp4", "C:\\p\\it's.ass", "f", null, "fast", 18)[5].startsWith("ass=filename=C\\\\:/p/it\\\\\\'s.ass"))
    }

    @Test
    fun frameArgsSeekWithCueTimes() {
        assertEquals(listOf("-y", "-nostdin", "-ss", "12.345", "-copyts", "-i", "s.mp4", "-vf", "ass=filename=a.ass:fontsdir=f",
            "-frames:v", "1", "-update", "1", "frame.png"), SubtitleBurn.frameArgs("s.mp4", "a.ass", "f", 12_345, "frame.png"))
    }

    @Test
    fun overlaysKeepTimesAndLook() {
        val cues = listOf(SrtCue(1_000, 2_500, "Hello"), SrtCue(3_000, 3_000, "zero"), SrtCue(4_000, 5_000, "  "), SrtCue(6_000, 7_250, "Bye\nnow"))
        val clean = SubtitleBurn.overlays(cues, 1920, 1080, "Sans", BurnLook.CLEAN, BurnSize.MEDIUM, 1.0)
        assertEquals(listOf(1_000L to 2_500L, 6_000L to 7_250L), clean.map { it.startMs to it.endMs })
        assertEquals(listOf("Hello", "Bye\nnow"), clean.map { it.text })
        assertEquals(59, clean[0].sizePx)
        assertFalse(clean[0].box); assertEquals(0, clean[0].strokeWidth)
        val boxed = SubtitleBurn.overlays(cues, 1920, 1080, "Sans", BurnLook.BOXED, BurnSize.SMALL, 1.0)[0]
        assertTrue(boxed.box); assertEquals(49, boxed.sizePx)
        val outline = SubtitleBurn.overlays(cues, 1920, 1080, "Sans", BurnLook.OUTLINE, BurnSize.LARGE, 1.0)[0]
        assertFalse(outline.box); assertEquals(76, outline.sizePx); assertEquals(7, outline.strokeWidth)
    }

    /** A 9:16 video's text is the size of the same video turned landscape (Movie Recap's 60 px at 1080), not 106 px. */
    @Test
    fun theTextSizeFollowsTheShortSide() {
        val cue = listOf(SrtCue(0, 1_000, "Hi"))
        assertEquals(59, SubtitleBurn.overlays(cue, 1080, 1920, "Sans", BurnLook.CLEAN, BurnSize.MEDIUM, 1.0)[0].sizePx)
        assertEquals(59, SubtitleBurn.overlays(cue, 1080, 1080, "Sans", BurnLook.CLEAN, BurnSize.MEDIUM, 1.0)[0].sizePx)
        assertEquals(59, SubtitleBurn.overlays(cue, 1920, 1080, "Sans", BurnLook.CLEAN, BurnSize.MEDIUM, 1.0)[0].sizePx)
    }

    /** Every line, with its padding or outline, fits the safe width — Short within its share — at every size. */
    @Test
    fun linesStayInsideTheSafeAreaAtEverySize() {
        val texts = listOf(
            "မင်္ဂလာပါ ခင်ဗျား ဒီနေ့ ရာသီဥတု အရမ်းကောင်းတယ် နော် ဒါကြောင့် အပြင်ထွက်ကြရအောင် ကြည့်ရှုသူများအတွက်ပါ",
            "The quick brown fox jumps over the lazy dog and keeps on running far away from home",
            "ဒီဇာတ်ကား Netflix မှာ 3 ခုပါ ကြည့်ရှုလို့ရပါတယ် ok",
            "我们正在学习英语，同时也在继续学习缅甸语和中文，每天都很努力地学习",
        )
        for ((w, h) in listOf(1080 to 1920, 1920 to 1080, 1080 to 1080, 540 to 960)) for (text in texts) {
            for (style in listOf(CaptionStyle(size = CaptionSize.S), CaptionStyle(), CaptionStyle(customSizeFactor = 1.4f),
                CaptionStyle(customSizeFactor = 3f), CaptionStyle(box = true, customSizeFactor = 3f), CaptionStyle(strokeWidth = 8))) {
                for (length in BurnLength.entries) {
                    val share = length.share(0.65)
                    val room = SafeArea.textWidthPx(w, h) * share
                    SubtitleBurn.overlays(listOf(SrtCue(0, 9_000, text)), w, h, "Sans", style, share, maxLines = 2).forEach { o ->
                        o.text.split('\n').forEach { l ->
                            val px = CaptionWidth.em(l) * o.sizePx + 2 * AssWriter.edgePx(o)
                            assertTrue(px <= room + 0.5, "$w×$h $style $length: $px > $room px: $l")
                        }
                    }
                }
            }
        }
    }

    /** Long and Short differ in a 9:16 frame too (they were both the 15-letter frame limit). */
    @Test
    fun longIsLongerThanShortInATallFrame() {
        val text = "မင်္ဂလာပါ ခင်ဗျား ဒီနေ့ ရာသီဥတု အရမ်းကောင်းတယ် နော် ဒါကြောင့် အပြင်ထွက်ကြရအောင်"
        val cue = listOf(SrtCue(0, 9_000, text))
        val long = SubtitleBurn.overlays(cue, 1080, 1920, "Sans", CaptionStyle(box = true), 1.0, maxLines = 1)
        val short = SubtitleBurn.overlays(cue, 1080, 1920, "Sans", CaptionStyle(box = true), 0.65, maxLines = 1)
        assertTrue(long.size < short.size, "${long.map { it.text }} / ${short.map { it.text }}")
        assertTrue(long.maxOf { CaptionWidth.em(it.text) } > short.maxOf { CaptionWidth.em(it.text) })
    }

    /** A logo beside the captions (bottom right, 22 % wide) keeps the lines clear of it. */
    @Test
    fun linesKeepClearOfTheLogo() {
        val text = "The quick brown fox jumps over the lazy dog and keeps on running far away from home tonight"
        val logo = listOf(1f - 0.02f - 0.22f, 0.78f, 0.22f, 0.12f)
        val w = 1920; val h = 1080
        val free = SubtitleBurn.overlays(listOf(SrtCue(0, 9_000, text)), w, h, "Sans", CaptionStyle(), 1.0, maxLines = 1)
        val clear = SubtitleBurn.overlays(listOf(SrtCue(0, 9_000, text)), w, h, "Sans", CaptionStyle(), 1.0, maxLines = 1, logo = logo)
        assertTrue(clear.size > free.size, "narrower lines beside the logo")
        clear.forEach { o ->
            val half = (CaptionWidth.em(o.text) * o.sizePx + 2 * AssWriter.edgePx(o)) / 2
            assertTrue(w / 2 + half <= logo[0] * w, "${o.text} reaches the logo")
        }
        // A logo at the top changes nothing at the bottom.
        assertEquals(free, SubtitleBurn.overlays(listOf(SrtCue(0, 9_000, text)), w, h, "Sans", CaptionStyle(), 1.0, maxLines = 1,
            logo = listOf(0.76f, 0.02f, 0.22f, 0.12f)))
    }

    @Test
    fun longLinesBreakToFitTheWidth() {
        val long = "The quick brown fox jumps over the lazy dog and keeps on running far away"
        val wide = SubtitleBurn.overlays(listOf(SrtCue(0, 1_000, long)), 1920, 1080, "Sans", BurnLook.CLEAN, BurnSize.MEDIUM, 0.65)[0]
        assertTrue(wide.text.lines().size >= 2, wide.text)
        assertEquals(long.split(' '), wide.text.split('\n', ' '))
        // Burmese breaks between syllables, never inside one (a vowel sign or asat never starts a line).
        val my = "မင်္ဂလာပါ ခင်ဗျား ဒီနေ့ ရာသီဥတု အရမ်းကောင်းတယ် နော် ဒါကြောင့် အပြင်ထွက်ကြရအောင်"
        val mine = SubtitleBurn.overlays(listOf(SrtCue(0, 1_000, my)), 1080, 1920, "Pyidaungsu", BurnLook.CLEAN, BurnSize.MEDIUM, 1.0)[0]
        assertTrue(mine.text.lines().size >= 2, mine.text)
        assertTrue(mine.text.lines().drop(1).none { it.first() in '\u102B'..'\u103E' }, mine.text)
        assertEquals(my.replace(" ", ""), mine.text.replace("\n", "").replace(" ", ""))
    }

    @Test
    fun assUsesTheSourceSize() {
        val ass = SubtitleBurn.ass(listOf(SrtCue(1_000, 2_500, "Hi")), 1920, 800, "Sans", BurnLook.CLEAN, BurnSize.MEDIUM, 1.0, null)
        assertTrue("PlayResX: 1920" in ass && "PlayResY: 800" in ass, ass)
        assertTrue("0:00:01.00,0:00:02.50" in ass, ass)
    }

    /** Owner, 2026-11-21: three long lines covered a landscape dub; at most N lines at once, a long cue in timed parts. */
    @Test
    fun maxLinesShowsALongCueInTimedParts() {
        val text = "မင်းရဲ့ မင်းဆက်က ဒီနိုင်ငံတွေကို စုစည်းပြီး မှောင်မိုက်ခေတ်ကို တားဆီးနိုင်ပါ့မလား။ သူတို့အားလုံး ဒီမှာ စောင့်နေကြတယ်။"
        val cues = listOf(SrtCue(10_000, 16_000, text), SrtCue(20_000, 21_000, "Hi"))
        val all = SubtitleBurn.overlays(cues, 1920, 1080, "Sans", BurnLook.BOXED, BurnSize.MEDIUM, 0.65)
        assertEquals(2, all.size)
        assertTrue(all[0].text.count { it == '\n' } >= 1, "no limit: the whole cue at once, wrapped")
        val one = SubtitleBurn.overlays(cues, 1920, 1080, "Sans", BurnLook.BOXED, BurnSize.MEDIUM, 0.65, maxLines = 1)
        val parts = one.dropLast(1)
        assertTrue(parts.size >= 2, "${parts.map { it.text }}")
        assertTrue(parts.all { '\n' !in it.text })
        assertEquals(10_000L, parts.first().startMs)
        assertEquals(16_000L, parts.last().endMs)
        parts.zipWithNext().forEach { (a, b) -> assertEquals(a.endMs, b.startMs) }
        assertEquals(text.replace(" ", ""), parts.joinToString("") { it.text.replace(" ", "") })
        assertEquals(SrtCueLike(20_000, 21_000, "Hi"), one.last().let { SrtCueLike(it.startMs, it.endMs, it.text) })
        val two = SubtitleBurn.overlays(cues, 1920, 1080, "Sans", BurnLook.BOXED, BurnSize.MEDIUM, 0.65, maxLines = 2)
        assertTrue(two.dropLast(1).all { it.text.count { c -> c == '\n' } <= 1 })
        assertTrue(two.size < one.size)
        // The same choice in the .ass: one Dialogue per part.
        val ass = SubtitleBurn.ass(cues, 1920, 1080, "Sans", BurnLook.CLEAN, BurnSize.MEDIUM, 0.65, null, maxLines = 1)
        assertEquals(SubtitleBurn.overlays(cues, 1920, 1080, "Sans", BurnLook.CLEAN, BurnSize.MEDIUM, 0.65, maxLines = 1).size,
            ass.lines().count { it.startsWith("Dialogue:") })
    }

    private data class SrtCueLike(val startMs: Long, val endMs: Long, val text: String)

    @Test
    fun autoFitFollowsTheFrame() {
        assertEquals(BurnFit(1, BurnLength.SHORT), BurnFit.auto(1920, 1080))
        assertEquals(BurnFit(1, BurnLength.SHORT), BurnFit.auto(1920, 800))
        assertEquals(BurnFit(2, BurnLength.LONG), BurnFit.auto(1080, 1920))
        assertEquals(BurnFit(2, BurnLength.LONG), BurnFit.auto(1080, 1080))
        assertEquals(1.0, BurnLength.LONG.share(0.65))
        assertEquals(0.65, BurnLength.SHORT.share(0.65))
    }

    /** Dubbing's caption style; its default (white, Medium, boxed) burns exactly what BOXED / MEDIUM burns. */
    @Test
    fun captionStyleKeepsTheOldDefaultAndDrawsColourOutlineAndSize() {
        val cues = listOf(SrtCue(1_000, 2_500, "မင်္ဂလာပါ ခင်ဗျာ"), SrtCue(6_000, 7_250, "Bye\nnow"))
        val boxed = CaptionStyle(box = true)
        for ((w, h) in listOf(1920 to 1080, 1080 to 1920, 1280 to 720)) {
            assertEquals(SubtitleBurn.overlays(cues, w, h, "Sans", BurnLook.BOXED, BurnSize.MEDIUM, 0.65, maxLines = 1),
                SubtitleBurn.overlays(cues, w, h, "Sans", boxed, 0.65, maxLines = 1))
            assertEquals(SubtitleBurn.ass(cues, w, h, "Sans", BurnLook.BOXED, BurnSize.MEDIUM, 0.65, 1.1, maxLines = 2),
                SubtitleBurn.ass(cues, w, h, "Sans", boxed, 0.65, 1.1, maxLines = 2))
        }
        assertEquals(BurnSize.SMALL.share, SubtitleBurn.share(CaptionStyle(size = CaptionSize.S)))
        assertEquals(BurnSize.LARGE.share, SubtitleBurn.share(CaptionStyle(size = CaptionSize.L)))
        assertEquals(BurnSize.MEDIUM.share * 1.4, SubtitleBurn.share(CaptionStyle(size = CaptionSize.L, customSizeFactor = 1.4f)), 1e-6)
        val yellow = SubtitleBurn.overlays(cues, 1280, 720, "Sans", CaptionStyle(colour = "#FFE14D", strokeWidth = 6, strokeColour = "#FF4444"), 0.65)[0]
        assertEquals("#FFE14D", yellow.color); assertFalse(yellow.box)
        assertEquals(4, yellow.strokeWidth, "6 px at 1080 → 4 px on a 720p video"); assertEquals("#FF4444", yellow.strokeColour)
        assertEquals(40, yellow.sizePx)
        val custom = SubtitleBurn.overlays(cues, 1920, 1080, "Sans", CaptionStyle(customColour = "#123456", box = true, strokeWidth = 3), 0.65)[0]
        assertEquals("#123456", custom.color); assertTrue(custom.box); assertEquals(0, custom.strokeWidth, "the box has no outline")
        assertEquals(0, SubtitleBurn.overlays(cues, 1920, 1080, "Sans", CaptionStyle(), 0.65)[0].strokeWidth, "Clean = the automatic thin outline")
        val onBand = SubtitleBurn.ass(cues, 1920, 1080, "Sans", CaptionStyle(colour = "#FFE14D", strokeWidth = 3), 0.65, null, centerY = .885f)
        assertTrue(onBand.lines().filter { it.startsWith("Dialogue:") }.all { "\\an5\\pos(960,955)" in it }, onBand)
        assertTrue("&H004DE1FF" in onBand, "the colour in the style line")
    }

    /** Subtitles Both: the original and its Burmese are fitted on their own lines and stay on screen together. */
    @Test
    fun bothShowsTheOriginalAndTheBurmeseTogether() {
        val p = SubtitleBurn.PAIR
        val long = "We have to leave tonight before the storm reaches the valley and closes every road out of here"
        val cues = listOf(SrtCue(0, 6_000, "$long${p}မနက်ဖြန် ထွက်မယ်"), SrtCue(7_000, 8_000, "Hi${p}ဟိုင်း"), SrtCue(9_000, 10_000, "Only"))
        val parts = SubtitleBurn.parts(cues, 20.0, 2)
        val first = parts.filter { it.endMs <= 6_000 }
        assertTrue(first.size > 1, first.toString())
        // Each part: one line of the original over the Burmese line, which stays while the original goes on.
        assertTrue(first.all { it.text.lines().size == 2 && it.text.lines()[1] == "မနက်ဖြန် ထွက်မယ်" }, first.toString())
        assertEquals(long, first.joinToString(" ") { it.text.lines()[0] })
        assertEquals(0L to 6_000L, first.first().startMs to first.last().endMs)
        assertTrue(first.zipWithNext().all { (a, b) -> a.endMs == b.startMs })
        assertEquals("Hi\nဟိုင်း", parts.single { it.startMs == 7_000L }.text)
        assertEquals("Only", parts.single { it.startMs == 9_000L }.text)
        assertTrue(parts.none { p in it.text })
        // Two lines each (Both at 2 lines on screen = 4): the Burmese gets its own two lines too.
        val two = SubtitleBurn.parts(listOf(SrtCue(0, 4_000, "$long${p}ဟုတ်")), 20.0, 4)
        assertTrue(two.all { it.text.lines().last() == "ဟုတ်" && it.text.lines().size <= 3 }, two.toString())
    }

    /**
     * Captions moved by hand: Bottom / Middle / Top over a band's centre (a blur box), then nudged; the lines are fitted
     * where they land (narrower when moved sideways), so the block still fits the frame.
     */
    @Test
    fun aPlaceMovesTheCaptionsOffTheirBandAndNudgesThem() {
        val cues = listOf(SrtCue(0, 2_000, "ဒီနေ့ ရုပ်ရှင်အသစ် တစ်ကားကို အတူတူ ကြည့်ကြရအောင်"))
        val style = CaptionStyle()
        val band = SubtitleBurn.overlays(cues, 1920, 1080, "", style, .9, maxLines = 1, centerY = .7f)
        assertTrue(band.isNotEmpty() && band.all { it.centerY == .7f && it.nudgeX == 0f }, band.toString())
        val top = SubtitleBurn.overlays(cues, 1920, 1080, "", style, .9, maxLines = 1, centerY = .7f,
            place = io.github.alalkipgen.autoflow.core.recap.CaptionPlace(io.github.alalkipgen.autoflow.core.model.LyricPosition.TOP, dy = .02f))
        assertTrue(top.all { it.centerY == null && it.position == Pos.TOP && it.nudgeY == .02f }, top.toString())
        val middle = SubtitleBurn.overlays(cues, 1920, 1080, "", style, .9, maxLines = 1,
            place = io.github.alalkipgen.autoflow.core.recap.CaptionPlace(io.github.alalkipgen.autoflow.core.model.LyricPosition.MIDDLE))
        assertTrue(middle.all { it.position == Pos.CENTER && it.centerY == null }, middle.toString())
        val nudged = SubtitleBurn.overlays(cues, 1920, 1080, "", style, .9, maxLines = 1, centerY = .7f,
            place = io.github.alalkipgen.autoflow.core.recap.CaptionPlace(dx = .2f))
        assertTrue(nudged.all { it.centerY == .7f && it.nudgeX == .2f }, nudged.toString())
        // Moved 20 % sideways, the lines are shorter (more parts), each still inside the frame there.
        assertTrue(nudged.size > band.size, "${nudged.size} vs ${band.size}")
        val px = SubtitleBurn.px(1920, 1080, SubtitleBurn.share(style)).toDouble()
        assertTrue(SubtitleBurn.lineEm(1920, 1080, px, .1, .9, 1, null, .7f, null, nudgeX = .2f) <
            SubtitleBurn.lineEm(1920, 1080, px, .1, .9, 1, null, .7f, null))
    }
}
