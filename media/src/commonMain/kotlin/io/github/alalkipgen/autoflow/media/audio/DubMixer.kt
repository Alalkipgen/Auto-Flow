package io.github.alalkipgen.autoflow.media.audio

import io.github.alalkipgen.autoflow.core.hash.Sha256
import io.github.alalkipgen.autoflow.media.render.DubPicture
import io.github.alalkipgen.autoflow.media.render.MediaTaskJob
import io.github.alalkipgen.autoflow.media.render.SubtitleBurn

/**
 * One dub line for [DubMixer]: take [file] (relative to the project folder or absolute) placed at [atMs] with its
 * first [leadMs] of silence skipped, at [speed] (`atempo` only above 1.0), cut at [maxMs] (its slot) so it never
 * reaches the next line. [gainDb]: the take's level change when a dub has several voices
 * (`DubLevels`); 0 = none, and the chain is exactly as before.
 */
data class DubCue(val file: String, val atMs: Long, val leadMs: Long, val maxMs: Long, val speed: Double = 1.0, val gainDb: Double = 0.0)

/**
 * Background music in a dub export: [file] looped to the video's length (`-stream_loop -1`, no memory buffer) at
 * [volume] with Movie Recap's fades; [underVoice] = its level while the voice speaks (null = no ducking).
 */
data class DubBgm(val file: String, val volume: Double, val underVoice: Double? = null)

/**
 * The sound of a dub export: the original at [originalVolume] (0 = Mute) — or, with [betweenVolume], at
 * [originalVolume] only in the voice [spans] and [betweenVolume] between them, with [rampMs] fades — under the voice,
 * and the [music]. The spans are `DubDuck.merge`d already. [originalFile]: the original's sound
 * read from this file instead of the video — the music & effects of `voice-removal` — its own input after the
 * watermark's.
 */
data class DubSound(val originalVolume: Double, val betweenVolume: Double? = null,
    val spans: List<io.github.alalkipgen.autoflow.core.dubbing.DubSpan> = emptyList(), val rampMs: Long = 300, val music: DubBgm? = null,
    val originalFile: String? = null)

/** One part of the voice track, [startMs] until [endMs] of the video: its stems, then the [voice] WAV that mixes them. */
data class DubVoiceWindow(val startMs: Long, val endMs: Long, val stems: List<MediaTaskJob>, val voice: MediaTaskJob) {
    val tasks: List<MediaTaskJob> get() = stems + voice
}

/**
 * The voice track as queue tasks: [windows] of about [DubMixer.WINDOW_MS] in order, and the concat [list] (its text
 * [listText]) that the export reads them through, one after another — no WAV of the whole video is written.
 */
data class DubVoicePlan(val windows: List<DubVoiceWindow>, val list: String, val listText: String) {
    val tasks: List<MediaTaskJob> get() = windows.flatMap { it.tasks }

    /** Every file of this plan; a part not among them was made for lines as they were before. */
    val files: Set<String> get() = tasks.map { it.output }.toSet() + list
}

/**
 * A drawn picture made in pieces: the [pieces] in order and the concat [list] (its text [listText]) that joins them,
 * each piece read whole (`inpoint 0`) for exactly its own length.
 */
data class DubPicturePlan(val pieces: List<MediaTaskJob>, val list: String, val listText: String) {
    val files: Set<String> get() = pieces.map { it.output }.toSet() + list
}

/**
 * The dub mix and export (docs/specs/dubbing.md) as direct ffmpeg commands on the render queue, one per task:
 * the voice track in windows of about 10 minutes, each cut where no line sounds — stems of `dubbing.stemGroup` cues
 * (every cue an `amix` input over a silent bed of the window's length, as the Dubbing spike measured), then the window's
 * voice mixing them — then the export in two stages: [AUDIO] reads the windows in order through the concat demuxer
 * and mixes the original sound at its Lower volume (none for Mute) under the voice into one AAC `.m4a`; [EXPORT] adds
 * it unchanged to the picture, copied (`-c:v copy`) or, with Burmese subtitles, burned like [SubtitleBurn] — a drawn
 * picture of two [SEGMENT_MS] or more in [PICTURE] pieces first, which [EXPORT] joins without encoding again. Part
 * names come from their own arguments, so the same lines give the same files and a finished one is reused (Resume),
 * and a changed line gives a new file for its window only.
 */
object DubMixer {
    const val STEM = "dub-stem"
    const val VOICE = "dub-voice"
    const val AUDIO = "dub-audio"
    const val PICTURE = "dub-picture"
    const val EXPORT = "dub-export"
    const val PARTS_DIR = "exports/dub-parts"

    /** About this long each window of the voice track (10 minutes); a window ends where no line sounds. */
    const val WINDOW_MS = 600_000L
    /** A drawn picture is made in pieces this long (the last one up to twice as long), so a stop loses one piece at most. */
    const val SEGMENT_MS = 600_000L
    private const val FORMAT = "aformat=sample_rates=48000:channel_layouts=stereo"

    /** One cue's filter chain from input [input] to [label]. */
    fun chain(input: Int, c: DubCue, label: String): String {
        val tempo = if (c.speed > 1.0) ",atempo=${num(c.speed.coerceAtMost(2.0))}" else ""
        val gain = if (c.gainDb.isFinite() && c.gainDb != 0.0) ",volume=${num(c.gainDb)}dB" else ""
        return "[$input:a]$FORMAT$gain,atrim=start=${sec(c.leadMs.coerceAtLeast(0))},asetpts=PTS-STARTPTS$tempo," +
            "atrim=duration=${sec(c.maxMs.coerceAtLeast(1))},adelay=${c.atMs.coerceAtLeast(0)}:all=1[$label]"
    }

    /** [cues] mixed over a silent bed of [totalMs] into a 48 kHz stereo wav at [MediaTaskJob.PART]. */
    fun stemArgs(cues: List<DubCue>, totalMs: Long): List<String> =
        mix(cues.map { it.file }, cues.mapIndexed { k, c -> chain(k, c, "c$k") }, totalMs)

    /** A window's voice: [stems] (each already the window's length, [totalMs]) mixed as they are. */
    fun voiceArgs(stems: List<String>, totalMs: Long): List<String> = mix(stems, stems.indices.map { "[$it:a]$FORMAT[c$it]" }, totalMs)

    /**
     * Where the voice track of [totalMs] is cut: every [targetMs], or later at the first moment no cue sounds
     * (a cue sounds from its start for at most its [DubCue.maxMs]), so no cue is ever split. Start and end of each window.
     */
    fun windows(cues: List<DubCue>, totalMs: Long, targetMs: Long = WINDOW_MS): List<Pair<Long, Long>> {
        // Where a cue sounds, joined where they overlap: [from, to) in order.
        val busy = mutableListOf<LongArray>()
        for (c in cues.sortedBy { it.atMs }) {
            val from = c.atMs.coerceAtLeast(0)
            val to = from + c.maxMs.coerceAtLeast(1)
            val last = busy.lastOrNull()
            if (last != null && from < last[1]) last[1] = maxOf(last[1], to) else busy += longArrayOf(from, to)
        }
        val out = mutableListOf<Pair<Long, Long>>()
        var start = 0L
        var i = 0
        while (start < totalMs) {
            var end = start + targetMs.coerceAtLeast(1)
            while (i < busy.size && busy[i][1] <= end) i++
            if (i < busy.size && busy[i][0] < end) end = busy[i][1]
            end = minOf(end, totalMs)
            out += start to end
            start = end
        }
        return out
    }

    /**
     * The voice track of [cues] over [totalMs] in [windows]: per window, stems of [group] cues each placed from the
     * window's start, then the window's voice; and the concat list of the windows in order (a name made from its text).
     */
    fun voicePlan(cues: List<DubCue>, totalMs: Long, group: Int, windowMs: Long = WINDOW_MS): DubVoicePlan {
        val cuts = windows(cues, totalMs, windowMs)
        val starts = cuts.map { it.first }
        val byWindow = cues.filter { it.atMs < totalMs }.groupBy { c ->
            starts.binarySearch(c.atMs.coerceAtLeast(0)).let { if (it >= 0) it else -it - 2 }
        }
        val windows = cuts.mapIndexed { w, (from, to) ->
            val ms = to - from
            val mine = byWindow[w].orEmpty().map { it.copy(atMs = it.atMs.coerceAtLeast(0) - from) }
            val stems = mine.chunked(group.coerceAtLeast(1)).ifEmpty { listOf(emptyList()) }.map { g ->
                val args = stemArgs(g, ms)
                MediaTaskJob(STEM, args, "$PARTS_DIR/stem-${key(args)}.wav", ms)
            }
            val args = voiceArgs(stems.map { it.output }, ms)
            DubVoiceWindow(from, to, stems, MediaTaskJob(VOICE, args, "$PARTS_DIR/voice-${key(args)}.wav", ms))
        }
        val text = "ffconcat version 1.0\n" + windows.joinToString("") { "file '${it.voice.output.substringAfterLast('/')}'\n" }
        return DubVoicePlan(windows, "$PARTS_DIR/voice-${key(listOf(text))}.ffconcat", text)
    }

    /** The whole voice track of [list] as one WAV (Keep .wav): the windows one after another; RF64 past 4 GiB. */
    fun wavArgs(list: String): List<String> = listOf("-hide_banner", "-y", "-nostdin", "-f", "concat", "-i", list,
        "-c:a", "pcm_s16le", "-rf64", "auto", "-f", "wav", MediaTaskJob.PART)

    /**
     * Stage [AUDIO] of the export: the [sound] — the original (when [hasSound], or its own file) constant or ducked in
     * the voice spans (`volume` with a timeline expression, `eval=frame`), the [voice] track (its windows through the
     * concat demuxer), and the background music (looped by the demuxer, trimmed to the video, ducked the same way,
     * faded in and out) — mixed without normalising and encoded once into AAC `.m4a` of [totalMs]. The video is an
     * input only when its own sound plays. A stop restarts only this stage, which takes minutes.
     */
    fun audioArgs(video: String, voice: String, totalMs: Long, sound: DubSound, hasSound: Boolean, bitrate: String, leadMs: Long = 0): List<String> {
        val inputs = mutableListOf<String>()
        fun input(vararg args: String): Int = inputs.count { it == "-i" }.also { inputs += args }
        val original = (hasSound || sound.originalFile != null) && (sound.originalVolume > 0 || (sound.betweenVolume ?: 0.0) > 0)
        val videoIn = if (original && sound.originalFile == null) input(*SourceSound.input(leadMs).toTypedArray(), "-i", video) else -1
        val voiceIn = if (voice.endsWith(".ffconcat")) input("-f", "concat", "-i", voice) else input("-i", voice)
        val fileIn = if (original) sound.originalFile?.let { input("-i", it) } else null
        val musicIn = sound.music?.let { input("-stream_loop", "-1", "-i", it.file) }
        val chains = mutableListOf<String>()
        val mixed = mutableListOf<String>()
        if (original) {
            val level = sound.betweenVolume?.let { envelope(sound.spans, gain(sound.originalVolume), gain(it), sound.rampMs) }
            val src = if (fileIn != null) "[$fileIn:a]$FORMAT,atrim=duration=${sec(totalMs)},asetpts=PTS-STARTPTS" else "[$videoIn:a]${SourceSound.ALIGN},$FORMAT"
            chains += "$src,${level?.let { "volume='$it':eval=frame" } ?: "volume=${num(gain(sound.originalVolume))}"}[orig]"
            mixed += "[orig]"
        }
        chains += "[$voiceIn:a]$FORMAT[dub]"
        mixed += "[dub]"
        val m = sound.music
        if (m != null && musicIn != null) {
            val level = m.underVoice?.let { envelope(sound.spans, gain(it), gain(m.volume), sound.rampMs) }
            val fade = minOf(AudioFilters.BGM_FADE_MS, totalMs / 3)
            val fades = if (fade > 0) ",afade=t=in:st=0:d=${sec(fade)},afade=t=out:st=${sec(totalMs - fade)}:d=${sec(fade)}" else ""
            chains += "[$musicIn:a]$FORMAT,atrim=duration=${sec(totalMs)},asetpts=PTS-STARTPTS," +
                "${level?.let { "volume='$it':eval=frame" } ?: "volume=${num(gain(m.volume))}"}$fades[bgm]"
            mixed += "[bgm]"
        }
        val graph = if (mixed.size == 1) "[$voiceIn:a]$FORMAT[aout]"
            else (chains + "${mixed.joinToString("")}amix=inputs=${mixed.size}:duration=longest:normalize=0[aout]").joinToString(";")
        return listOf("-hide_banner", "-y", "-nostdin") + inputs + listOf("-filter_complex", graph, "-map", "[aout]",
            "-c:a", "aac", "-b:a", bitrate, "-t", sec(totalMs), "-f", "mp4", MediaTaskJob.PART)
    }

    /**
     * The export of [video] with the [audio] of [audioArgs] added as it is (`-c:a copy`, never encoded again), both
     * [totalMs] long. [picture] = what Style draws — the blur / colour boxes, the watermark (its image the third input),
     * the burned subtitles, a smaller size — made into a new libx264 ([x264Preset] / [crf]) mp4; nothing drawn = the
     * picture copied (`-c:v copy`) into [outExt] (`VideoSound.videoExt`).
     */
    fun pictureArgs(video: String, audio: String, totalMs: Long, outExt: String, picture: DubPicture,
        x264Preset: String = "veryfast", crf: Int = 20, leadMs: Long = 0): List<String> {
        val drawn = picture.drawn
        val pictureArgs = if (!drawn) listOf("-map", "0:v:0", "-c:v", "copy")
            else listOf("-filter_complex", picture.chain(), "-map", "[vout]", "-c:v", "libx264", "-preset", x264Preset, "-crf", crf.toString(), "-pix_fmt", "yuv420p")
        val container = if (!drawn && outExt == "mkv") listOf("-f", "matroska") else listOf("-movflags", "+faststart", "-f", "mp4")
        val mark = picture.mark?.let { listOf("-i", it.file) }.orEmpty()
        // The picture on the sound's timeline: a video whose sound starts first is moved back (Source sound alignment).
        return listOf("-hide_banner", "-y", "-nostdin") + SourceSound.input(leadMs) + listOf("-i", video, "-i", audio) + mark + pictureArgs +
            listOf("-map", "1:a:0", "-c:a", "copy", "-t", sec(totalMs)) + container + MediaTaskJob.PART
    }

    /**
     * A drawn [picture] of [video] in pieces of [segmentMs] — cut at k × [segmentMs] of the video's own times, the last
     * piece running to [totalMs] — or null when the picture is copied or shorter than two pieces (made in one go).
     * A piece's name comes from its arguments and [assKey] (the subtitles' text), so a finished one is reused (Resume).
     */
    fun picturePlan(video: String, totalMs: Long, picture: DubPicture, x264Preset: String = "veryfast", crf: Int = 20,
        assKey: String = "", segmentMs: Long = SEGMENT_MS, leadMs: Long = 0): DubPicturePlan? {
        val count = if (segmentMs > 0) totalMs / segmentMs else 0
        if (!picture.drawn || count < 2) return null
        val pieces = (0 until count).map { k ->
            val from = k * segmentMs
            val to = if (k == count - 1) totalMs else from + segmentMs
            val args = pieceArgs(video, from, to, picture, x264Preset, crf, leadMs)
            MediaTaskJob(PICTURE, args, "$PARTS_DIR/picture-${key(args + assKey)}.mp4", to - from)
        }
        val text = "ffconcat version 1.0\n" + pieces.joinToString("") {
            "file '${it.output.substringAfterLast('/')}'\ninpoint 0\nduration ${sec(it.durationMs)}\n"
        }
        return DubPicturePlan(pieces, "$PARTS_DIR/picture-${key(listOf(text))}.ffconcat", text)
    }

    /**
     * One piece of [picturePlan]: [fromMs] until [toMs] of [video] (`-ss` before the input, so ffmpeg jumps there; each
     * frame falls in exactly one piece), drawn as [pictureArgs] does and encoded without sound. The frames keep their
     * own times (`-fps_mode passthrough` on a 1/90000 clock), so a variable frame rate comes back as it was.
     */
    fun pieceArgs(video: String, fromMs: Long, toMs: Long, picture: DubPicture, x264Preset: String = "veryfast", crf: Int = 20,
        leadMs: Long = 0): List<String> {
        val seek = if (fromMs > 0) listOf("-ss", sec(fromMs)) else emptyList()
        val mark = picture.mark?.let { listOf("-i", it.file) }.orEmpty()
        return listOf("-hide_banner", "-y", "-nostdin") + SourceSound.input(leadMs) + seek + listOf("-i", video) + mark + listOf("-t", sec(toMs - fromMs),
            "-filter_complex", picture.chain(markInput = 1, fromMs = fromMs), "-map", "[vout]", "-c:v", "libx264", "-preset", x264Preset,
            "-crf", crf.toString(), "-pix_fmt", "yuv420p", "-fps_mode", "passthrough", "-enc_time_base", "1/90000", "-an", "-f", "mp4", MediaTaskJob.PART)
    }

    /** The export of a picture made in pieces: the pieces of [list] joined and the [audio] added, both copied, [totalMs] long. */
    fun joinArgs(list: String, audio: String, totalMs: Long): List<String> = listOf("-hide_banner", "-y", "-nostdin",
        "-f", "concat", "-i", list, "-i", audio, "-map", "0:v:0", "-c:v", "copy", "-map", "1:a:0", "-c:a", "copy",
        "-t", sec(totalMs), "-movflags", "+faststart", "-f", "mp4", MediaTaskJob.PART)

    /**
     * The level over time as an FFmpeg expression of `t` (seconds), the same curve as `DubDuck.level`: [between] minus
     * (between − [under]) × the depth, where each span adds `clip(min((t−(start−ramp))/ramp, ((end+ramp)−t)/ramp), 0, 1)`
     * (the sum is capped at 1). No spans = [between]. The spans are sorted, and a balanced tree of `if(lt(t,…),…,…)`
     * picks the span whose ramp starts last before `t` with the earlier ones whose ramps still reach it, so each audio
     * frame works out about log₂(spans) tests and one or two spans instead of every span (a two-hour dub has thousands),
     * even where the ramps of many lines in a row touch.
     */
    fun envelope(spans: List<io.github.alalkipgen.autoflow.core.dubbing.DubSpan>, under: Double, between: Double, rampMs: Long): String {
        if (spans.isEmpty()) return num(between)
        val ramp = io.github.alalkipgen.autoflow.core.dubbing.DubDuck.ramp(rampMs)
        val r = sec(ramp)
        fun term(s: io.github.alalkipgen.autoflow.core.dubbing.DubSpan): String {
            val a = s.startMs - ramp
            val from = if (a < 0) "t+${sec(-a)}" else "t-${sec(a)}"
            return "clip(min(($from)/$r,(${sec(s.endMs + ramp)}-t)/$r),0,1)"
        }
        // A leaf from where a span's ramp starts until the next one's: that span and every earlier one whose ramp
        // still reaches it (spans whose ramps touch overlap there; the others give 0 outside their ramps).
        val leaves = mutableListOf<Pair<Long, List<io.github.alalkipgen.autoflow.core.dubbing.DubSpan>>>()
        var active = emptyList<io.github.alalkipgen.autoflow.core.dubbing.DubSpan>()
        for (s in spans.sortedBy { it.startMs }) {
            val from = s.startMs - ramp
            active = active.filter { it.endMs + ramp > from } + s
            leaves += from to active
        }
        val out = StringBuilder()
        fun tree(from: Int, to: Int) {
            if (from == to) {
                leaves[from].second.forEachIndexed { i, s -> if (i > 0) out.append('+'); out.append(term(s)) }
                return
            }
            val mid = (from + to) / 2
            out.append("if(lt(t,").append(sec(leaves[mid + 1].first)).append("),")
            tree(from, mid)
            out.append(',')
            tree(mid + 1, to)
            out.append(')')
        }
        tree(0, leaves.lastIndex)
        return "${num(between)}-${num(between - under)}*min(1,$out)"
    }

    /** A short name for [args] (16 hex of their SHA-256): the same task, the same name. */
    fun key(args: List<String>): String = Sha256.hex(args.joinToString("\u0000").encodeToByteArray()).take(16)

    private fun mix(inputs: List<String>, chains: List<String>, totalMs: Long): List<String> {
        val t = sec(totalMs)
        val graph = (chains + "anullsrc=r=48000:cl=stereo:d=$t[bed]" +
            "[bed]${chains.indices.joinToString("") { "[c$it]" }}amix=inputs=${chains.size + 1}:duration=first:normalize=0,atrim=duration=$t[aout]")
            .joinToString(";")
        return listOf("-hide_banner", "-y", "-nostdin") + inputs.flatMap { listOf("-i", it) } +
            listOf("-filter_complex", graph, "-map", "[aout]", "-c:a", "pcm_s16le", "-f", "wav", MediaTaskJob.PART)
    }

    /** Seconds with three decimals; a time below zero is 0 (ffmpeg refuses `0.-500`). */
    private fun sec(ms: Long) = ms.coerceAtLeast(0).let { "${it / 1000}.${(it % 1000).toString().padStart(3, '0')}" }

    /** A saved volume as `volume=` takes it: 0–4, and 1 (as it is) when it is not a number (a damaged project). */
    private fun gain(v: Double): Double = if (v.isFinite()) v.coerceIn(0.0, 4.0) else 1.0

    private fun num(v: Double): String = (kotlin.math.round(v * 1000) / 1000).toString().removeSuffix(".0")
}
