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

/** The voice track as queue tasks: the stems, then the voice that mixes them (run in this order). */
data class DubVoicePlan(val stems: List<MediaTaskJob>, val voice: MediaTaskJob) {
    val tasks: List<MediaTaskJob> get() = stems + voice
}

/**
 * The dub mix and export (docs/specs/dubbing.md) as direct ffmpeg commands on the render queue, one per task:
 * stems of `dubbing.stemGroup` cues (every cue an `amix` input over a silent bed of the video's length, as the Dubbing spike
 * measured), the voice track mixing the stems, then the export — the original sound at its Lower volume (none for
 * Mute) under the voice, the picture copied (`-c:v copy`) or, with Burmese subtitles, burned like [SubtitleBurn].
 * Stem and voice names come from their own arguments, so the same lines give the same files and a finished one is
 * reused (Resume), and changed lines give new files.
 */
object DubMixer {
    const val STEM = "dub-stem"
    const val VOICE = "dub-voice"
    const val EXPORT = "dub-export"
    const val PARTS_DIR = "exports/dub-parts"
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

    /** The voice track: [stems] (each already the video's length) mixed as they are. */
    fun voiceArgs(stems: List<String>, totalMs: Long): List<String> = mix(stems, stems.indices.map { "[$it:a]$FORMAT[c$it]" }, totalMs)

    /** Stems of [group] cues each, then the voice at [voiceOut] (null = in [PARTS_DIR], named by its arguments). */
    fun voicePlan(cues: List<DubCue>, totalMs: Long, group: Int, voiceOut: String? = null): DubVoicePlan {
        val stems = cues.chunked(group.coerceAtLeast(1)).map { g ->
            val args = stemArgs(g, totalMs)
            MediaTaskJob(STEM, args, "$PARTS_DIR/stem-${key(args)}.wav", totalMs)
        }
        val args = voiceArgs(stems.map { it.output }, totalMs)
        return DubVoicePlan(stems, MediaTaskJob(VOICE, args, voiceOut ?: "$PARTS_DIR/voice-${key(args)}.wav", totalMs))
    }

    /**
     * The export of [video] with the [voice] track: the original sound (when [hasSound]) at [originalVolume] under it
     * (0 = Mute: only the voice), the length of the video ([totalMs]). [ass] null = the picture is copied into
     * [outExt] (`VideoSound.videoExt`); else the subtitles are burned (libx264 [x264Preset] / [crf], mp4).
     */
    fun exportArgs(video: String, voice: String, totalMs: Long, originalVolume: Double, hasSound: Boolean, outExt: String, bitrate: String,
        ass: String? = null, fontsDir: String = "", x264Preset: String = "veryfast", crf: Int = 20): List<String> =
        exportArgs(video, voice, totalMs, originalVolume, hasSound, outExt, bitrate, DubPicture(ass = ass, fontsDir = fontsDir), x264Preset, crf)

    /**
     * The export with what Style draws on the picture: [picture] = the blur / colour boxes, the
     * watermark (its image the third input) and the burned subtitles, made into a new libx264 mp4; nothing drawn = the
     * picture copied, as above. Subtitles only make the same command as before.
     */
    fun exportArgs(video: String, voice: String, totalMs: Long, originalVolume: Double, hasSound: Boolean, outExt: String, bitrate: String,
        picture: DubPicture, x264Preset: String = "veryfast", crf: Int = 20): List<String> =
        exportArgs(video, voice, totalMs, DubSound(originalVolume), hasSound, outExt, bitrate, picture, x264Preset, crf)

    /**
     * The export with its [sound]: the original constant or ducked in the voice spans (`volume` with a timeline
     * expression, `eval=frame`), the voice, and the background music (its own input after the watermark's, looped by the
     * demuxer, trimmed to the video, ducked the same way, faded in and out), mixed without normalising. Without
     * ducking or music this is the command of before.
     */
    fun exportArgs(video: String, voice: String, totalMs: Long, sound: DubSound, hasSound: Boolean, outExt: String, bitrate: String,
        picture: DubPicture, x264Preset: String = "veryfast", crf: Int = 20): List<String> {
        val originalInput = 2 + (if (picture.mark != null) 1 else 0)
        val musicInput = originalInput + (if (sound.originalFile != null) 1 else 0)
        val chains = mutableListOf<String>()
        val mixed = mutableListOf<String>()
        if ((hasSound || sound.originalFile != null) && (sound.originalVolume > 0 || (sound.betweenVolume ?: 0.0) > 0)) {
            val level = sound.betweenVolume?.let { envelope(sound.spans, gain(sound.originalVolume), gain(it), sound.rampMs) }
            val from = if (sound.originalFile != null) "[$originalInput:a]$FORMAT,atrim=duration=${sec(totalMs)},asetpts=PTS-STARTPTS" else "[0:a]$FORMAT"
            chains += "$from,${level?.let { "volume='$it':eval=frame" } ?: "volume=${num(gain(sound.originalVolume))}"}[orig]"
            mixed += "[orig]"
        }
        chains += "[1:a]$FORMAT[dub]"
        mixed += "[dub]"
        sound.music?.let { m ->
            val level = m.underVoice?.let { envelope(sound.spans, gain(it), gain(m.volume), sound.rampMs) }
            val fade = minOf(AudioFilters.BGM_FADE_MS, totalMs / 3)
            val fades = if (fade > 0) ",afade=t=in:st=0:d=${sec(fade)},afade=t=out:st=${sec(totalMs - fade)}:d=${sec(fade)}" else ""
            chains += "[$musicInput:a]$FORMAT,atrim=duration=${sec(totalMs)},asetpts=PTS-STARTPTS," +
                "${level?.let { "volume='$it':eval=frame" } ?: "volume=${num(gain(m.volume))}"}$fades[bgm]"
            mixed += "[bgm]"
        }
        val audio = if (mixed.size == 1) "[1:a]$FORMAT[aout]"
            else (chains + "${mixed.joinToString("")}amix=inputs=${mixed.size}:duration=longest:normalize=0[aout]").joinToString(";")
        val drawn = picture.drawn
        val pictureArgs = if (!drawn) listOf("-map", "0:v:0", "-c:v", "copy")
            else listOf("-map", "[vout]", "-c:v", "libx264", "-preset", x264Preset, "-crf", crf.toString(), "-pix_fmt", "yuv420p")
        val graph = if (!drawn) audio else "${picture.chain()};$audio"
        val container = if (!drawn && outExt == "mkv") listOf("-f", "matroska") else listOf("-movflags", "+faststart", "-f", "mp4")
        val mark = picture.mark?.let { listOf("-i", it.file) }.orEmpty() + sound.originalFile?.let { listOf("-i", it) }.orEmpty()
        val music = sound.music?.let { listOf("-stream_loop", "-1", "-i", it.file) }.orEmpty()
        return listOf("-hide_banner", "-y", "-nostdin", "-i", video, "-i", voice) + mark + music + listOf("-filter_complex", graph) + pictureArgs +
            listOf("-map", "[aout]", "-c:a", "aac", "-b:a", bitrate, "-t", sec(totalMs)) + container + MediaTaskJob.PART
    }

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
