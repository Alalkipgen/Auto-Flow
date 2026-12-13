package io.github.alalkipgen.autoflow.media.render

import io.github.alalkipgen.autoflow.media.audio.AudioFilters
import io.github.alalkipgen.autoflow.media.audio.LoudnessMeasurement
import io.github.alalkipgen.autoflow.media.audio.SourceSound

import io.github.alalkipgen.autoflow.core.model.ArtifactId
import io.github.alalkipgen.autoflow.core.recap.BackgroundMode
import io.github.alalkipgen.autoflow.core.recap.FrameBackground
import io.github.alalkipgen.autoflow.core.recap.Layer
import io.github.alalkipgen.autoflow.core.recap.LayerType
import io.github.alalkipgen.autoflow.core.recap.Look
import io.github.alalkipgen.autoflow.core.recap.RecapMask
import java.util.Locale

/**
 * RenderGraph → one `ffmpeg -filter_complex` command, the only filtergraph code for desktop
 * and Android. Per clip: input seek/length (or a dark placeholder card / silence made by `color` / `anullsrc`
 * source filters in the graph — no `-f lavfi` inputs), scale/pad to the output, fps, exact
 * length; clips joined with `concat` (cuts) and `xfade` (crossfades); `.ass` overlays (libass, fonts only from
 * `fontsdir`); song with offset / fades, alone or mixed over the clips' sound; `-t` = graph length.
 * The caller writes [Compiled.Ok.ass] and [Compiled.Ok.layerAssFiles] before running ffmpeg and adds progress flags.
 */
object RenderCompiler {
    /**
     * A resolved video artifact: the file to read, whether it has an audio stream and when that sound starts against
     * the first video frame (from the probe; Source sound alignment).
     */
    data class ClipMedia(val path: String, val hasAudio: Boolean, val audioLeadMs: Long = 0)

    /**
     * Where things are: [resolve] maps a video artifact to its file, [songPath] is the song file ([AudioTrack.file]
     * resolved), [assPath] / [fontsDir] feed `ass=`, [assScale] is [FontInfo.assScale] per family, and
     * [placeholderFont] draws the "#NN — pending" cards (none = plain dark card).
     */
    data class Env(
        val resolve: (ArtifactId) -> ClipMedia?,
        val songPath: String?,
        val assPath: String,
        val fontsDir: String,
        val outputPath: String,
        val assScale: (String) -> Double? = { null },
        val placeholderFont: String? = null,
        /** [Clip.source] → its file (resolved and probed by the runner). */
        val resolveSource: (String) -> ClipMedia? = { null },
        /** [VoiceCue.file] → an existing file, else null. */
        val voicePath: (String) -> String? = { null },
        /** Layer image id → an absolute file path, or null when the artifact is missing. */
        val resolveLayerImage: (String) -> String? = { null },
        /** Background image absolute path for [FrameBackground.IMAGE]; null = not found. */
        val backgroundImageFile: String? = null,
        /** The fonts in [fontsDir], for the characters a caption's font has not ([AssWriter.write]); null = none named. */
        val fallback: FontFallback? = null,
    )

    sealed interface Compiled {
        /**
         * [args] start after the binary name; [ass] is the final captions/labels pass (null when absent); [measureArgs] = the audio-only
         * loudness pass 1 when the graph asks for a loudness target (its `loudnorm` prints the JSON to parse).
         */
        data class Ok(
            val args: List<String>,
            val ass: String?,
            val durationMs: Long,
            val measureArgs: List<String>? = null,
            /** Per-TEXT ASS sidecars, applied in layer order, before the final captions pass. */
            val layerAssFiles: Map<String, String> = emptyMap(),
        ) : Compiled

        data class Invalid(val reason: String) : Compiled
    }

    const val PLACEHOLDER_COLOR = "0x1A1A1A"
    private const val AUDIO_FORMAT = "aformat=sample_fmts=fltp:sample_rates=48000:channel_layouts=stereo"

    /** Freeze frame: the clip's own sound fades out over this much before the picture holds. */
    const val FREEZE_FADE_MS = 80L

    /** Film moments: the film's sound fades in and out over this much at each of its clip's edges; the music ramps as long. */
    const val FILM_FADE_MS = 150L

    /** [loudness] = the pass-1 numbers for the graph's loudness target (two-pass); null = one-pass `loudnorm`. */
    fun compile(graph: RenderGraph, env: Env, loudness: LoudnessMeasurement? = null): Compiled {
        invalid(graph, env)?.let { return Compiled.Invalid(it) }
        val out = graph.output
        val total = graph.durationMs
        val audio = graph.audio
        val voice = graph.voice
        val useClipAudio = if (voice != null) voice.clipsVolume > 0 || graph.hasFilm else audio == null || !audio.muteClips
        // Film moments: each clip's sound gets its own gain (film 1.0, the rest the movie volume) instead of one for all.
        val perClip = voice != null && graph.hasFilm
        val inputs = mutableListOf<String>()
        val chains = mutableListOf<String>()
        // The sound's own chains (also in [chains]): the loudness measure pass runs them alone, without any picture.
        val sound = mutableListOf<String>()
        var index = 0
        fun input(vararg args: String): Int { inputs += args; return index++ }

        // Output start of every clip (a crossfade overlaps the previous one).
        val starts = starts(graph)
        // BACKGROUND layers fill what the fitted picture leaves free, so they are composed per clip, behind
        // the picture — never painted over the finished frame, where the opaque bars would hide them.
        val backdrops = graph.layers.filter { it.type == LayerType.BACKGROUND }
        graph.clips.forEachIndexed { k, clip ->
            val d = sec(clip.durationMs)
            val fromSource = clip.artifact == null && clip.source != null
            val media = clip.artifact?.let(env.resolve) ?: clip.source?.takeIf { fromSource }?.let(env.resolveSource)
            // A long movie is opened once per clip: fewer decoder threads keep the memory down on the phone.
            val threads = if (fromSource) arrayOf("-threads", "2") else emptyArray()
            // A movie whose sound starts before its picture is moved back, so its times are the picture's own.
            // An input's `-t` counts each stream from its own first frame, so that sound is read for longer.
            val shift = if (fromSource && media != null) SourceSound.input(media.audioLeadMs).toTypedArray() else emptyArray()
            // Freeze frame: only [Clip.playMs] of the source is read; tpad below holds its last frame.
            val play = sec(clip.playMs)
            val read = if (fromSource && media != null) sec(SourceSound.readMs(clip.playMs, media.audioLeadMs)) else play
            val v = media?.let { input(*threads, *shift, *(if (clip.trimInMs > 0) arrayOf("-ss", sec(clip.trimInMs)) else emptyArray()), "-t", read, "-i", it.path) }
            // Generated sources are filters inside the graph, never `-f lavfi` inputs: the Android build has no input devices.
            val videoSource = if (v != null) "[$v:v]" else "color=c=$PLACEHOLDER_COLOR:s=${out.width}x${out.height}:r=${out.fps}:d=$d,"
            val looks = if (fromSource) graph.looks.toSet() else emptySet()
            // Blur boxes on the movie picture itself (before the looks), so they follow the movie at any ratio.
            val masked = if (fromSource && v != null && graph.masks.isNotEmpty()) {
                chains += maskChains(v, k, graph.masks)
                "[mk${k}_${graph.masks.lastIndex}]"
            } else videoSource
            val pre = (if (Look.MIRROR in looks) "hflip," else "") + (if (Look.ZOOM in looks) "crop=iw*0.9:ih*0.9," else "")
            val background = if (fromSource) graph.background else FrameBackground.BARS
            /** The project-wide fit: Fill, image, blur, colour or bars. [tag] keeps the labels unique. */
            fun legacyFit(tag: String): String {
                val imgBg = background == FrameBackground.IMAGE && graph.backgroundImageFile != null
                return when {
                    Look.FILL in looks -> "scale=${out.width}:${out.height}:force_original_aspect_ratio=increase,crop=${out.width}:${out.height},"
                    imgBg -> {
                        // IMAGE background: a still image opens as a separate input, blurred and scaled to cover the
                        // frame; the movie picture is fitted on top (like BLUR but the backing comes from a file, not the movie).
                        val bi = input("-loop", "1", "-i", graph.backgroundImageFile)
                        chains += "[$bi:v]scale=${out.width}:${out.height}:force_original_aspect_ratio=increase,crop=${out.width}:${out.height},gblur=sigma=4,setsar=1[imgbg$tag]"
                        // Scale movie to fit, then overlay on the blurred image background
                        "scale=${out.width}:${out.height}:force_original_aspect_ratio=decrease,setsar=1[mfg$tag];[imgbg$tag][mfg$tag]overlay=(main_w-overlay_w)/2:(main_h-overlay_h)/2,"
                    }
                    background == FrameBackground.BLUR -> blurredBackground(tag, out.width, out.height)
                    else -> {
                        val colour = if (background == FrameBackground.COLOUR) ":color=${hexColour(graph.backgroundColour)}" else ""
                        "scale=${out.width}:${out.height}:force_original_aspect_ratio=decrease,pad=${out.width}:${out.height}:(ow-iw)/2:(oh-ih)/2$colour,"
                    }
                }
            }
            /** A BACKGROUND layer's fit: the picture fitted inside the frame over the layer's blur / image / colour. */
            fun layerFit(layer: Layer, tag: String): String {
                val w = out.width; val h = out.height
                val fitted = "scale=$w:$h:force_original_aspect_ratio=decrease"
                return when (layer.params.mode) {
                    BackgroundMode.BLUR -> blurredBackground(tag, w, h)
                    BackgroundMode.COLOUR -> "$fitted,pad=$w:$h:(ow-iw)/2:(oh-ih)/2:color=${hexColour(layer.params.colour)},"
                    BackgroundMode.IMAGE -> {
                        // invalid() made sure the image resolves. The still loops at the output rate for the clip's length.
                        // settb=AVTB on both sides: the still (1/fps) and the movie (e.g. 1/12288) must share a time base.
                        // FFmpeg 8 and 9 hand overlay's end time on without converting it, so 2 s became 1024 s; tpad /
                        // fps then padded the clip to that and the next clips fell past the end (frozen picture).
                        val bi = input("-framerate", "${out.fps}", "-loop", "1", "-t", d, "-i", env.resolveLayerImage(layer.params.image!!)!!)
                        chains += "[$bi:v]scale=$w:$h:force_original_aspect_ratio=increase,crop=$w:$h,setsar=1,settb=AVTB[lbg$tag]"
                        "$fitted,setsar=1,settb=AVTB[lfg$tag];[lbg$tag][lfg$tag]overlay=(main_w-overlay_w)/2:(main_h-overlay_h)/2:shortest=1,"
                    }
                }
            }
            // Which BACKGROUND layers cover this clip, and when (in the clip's own output time).
            val clipFrom = starts[k]
            val clipTo = clipFrom + clip.durationMs
            val behind = if (v == null || Look.FILL in looks) emptyList()
            else backdrops.filter { l -> l.fromMs < clipTo && (l.toMs ?: Long.MAX_VALUE) > clipFrom }
            val whole = behind.indexOfLast { l -> l.fromMs <= clipFrom && (l.toMs ?: Long.MAX_VALUE) >= clipTo }
            // One picture per fit: the first covers the whole clip, every later one is laid over it for its window.
            val fits: List<Pair<Layer?, String>> = when {
                behind.isEmpty() -> listOf(null to "$k")
                whole >= 0 -> behind.drop(whole).mapIndexed { j, l -> l to "${k}_$j" }
                else -> listOf(null to "${k}_0") + behind.mapIndexed { j, l -> l to "${k}_${j + 1}" }
            }
            val warm = if (Look.WARM in looks) "eq=saturation=1.15:contrast=1.05," else ""
            // SmartFit SLOW_VIDEO: setpts slows the picture (factor < 1 → PTS multiplied by 1/factor).
            // Locale.ROOT: ffmpeg needs `2.0000`, never the system language's `2,0000` or `၂.၀၀၀၀`.
            val slowPts = if (clip.slowFactor in 0.01f..0.999f) "setpts=${String.format(Locale.ROOT, "%.4f", 1f / clip.slowFactor)}*PTS," else ""
            // Frame-exact cuts: the clip covers output frames frameAt(start) until frameAt(end), so the picture never
            // drifts from the sound, which is placed in ms. tpad holds the last frame for long enough, fps puts the
            // picture on the output grid (and gives xfade its constant frame rate), trim cuts the exact frame count.
            val frames = clipFrames(starts[k], clip.durationMs, out.fps)
            // A held clip's picture ends exactly at its played length (a sound read for longer never adds picture).
            val held = if (clip.holds) "trim=duration=$play," else ""
            val tail = "setsar=1,format=yuv420p,$warm$slowPts$held" +
                "tpad=stop_mode=clone:stop_duration=$d,setpts=PTS-STARTPTS,fps=${out.fps},trim=end_frame=$frames"
            if (fits.size == 1) {
                val (layer, tag) = fits.single()
                chains += "$masked$pre${layer?.let { layerFit(it, tag) } ?: legacyFit(tag)}$tail[v$k]"
            } else {
                // Each fit is a whole clip picture; the later ones are shown over the first only inside their window.
                chains += "$masked${pre}split=${fits.size}" + fits.indices.joinToString("") { "[vs${k}_$it]" }
                fits.forEachIndexed { j, (layer, tag) ->
                    chains += "[vs${k}_$j]${layer?.let { layerFit(it, tag) } ?: legacyFit(tag)}$tail[vf${k}_$j]"
                }
                var acc = "vf${k}_0"
                for (j in 1 until fits.size) {
                    val l = fits[j].first!!
                    val a = maxOf(0L, l.fromMs - clipFrom)
                    val b = minOf(clip.durationMs, (l.toMs ?: Long.MAX_VALUE) - clipFrom)
                    val next = if (j == fits.lastIndex) "v$k" else "vo${k}_$j"
                    chains += "[$acc][vf${k}_$j]overlay=0:0:enable='between(t,${sec(a)},${sec(b)})'" +
                        (if (j == fits.lastIndex) ",fps=${out.fps}" else "") + "[$next]"
                    acc = next
                }
            }
            if (useClipAudio) {
                // A movie clip's sound from the movie's music & effects (voice removal) at the clip's own times.
                // A film moment always plays the movie's own track (its voices included).
                val bed = voice?.clipsSound?.takeIf { fromSource && media != null && !clip.film }?.let { f ->
                    input(*(if (clip.trimInMs > 0) arrayOf("-ss", sec(clip.trimInMs)) else emptyArray()), "-t", play, "-i", env.voicePath(f) ?: "")
                }
                val audioSource = when {
                    bed != null -> "[$bed:a]"
                    media?.hasAudio == true && fromSource -> "[$v:a]${SourceSound.ALIGN},"
                    media?.hasAudio == true -> "[$v:a]"
                    else -> "anullsrc=r=48000:cl=stereo:d=$d,"
                }
                // A held clip's sound fades out over its last 80 ms and is silent while the picture holds.
                val fade = if (clip.holds && (bed != null || media?.hasAudio == true)) {
                    val f = minOf(FREEZE_FADE_MS, clip.playMs)
                    "atrim=duration=$play,afade=t=out:st=${sec(clip.playMs - f)}:d=${sec(f)},"
                } else ""
                // Film moments: the clip's own gain, and a film clip fades in and out at its edges (no step at a cut).
                val level = if (!perClip) "" else ",volume=${gain(if (clip.film) 1.0 else voice!!.clipsVolume)}" +
                    (if (clip.film) filmFades(clip.durationMs) else "")
                sound += "$audioSource$AUDIO_FORMAT,${fade}apad=whole_dur=$d,atrim=duration=$d,asetpts=PTS-STARTPTS$level[a$k]".also { chains += it }
            }
        }
        chains += join(graph, "v", "vseq") { x, off -> "xfade=transition=fade:duration=${sec(x)}:offset=$off" }
        if (useClipAudio) sound += join(graph, "a", "aseq") { x, _ -> "acrossfade=d=${sec(x)}" }.also { chains += it }

        val labels = env.placeholderFont?.let { font ->
            graph.clips.withIndex().filter { it.value.artifact == null && it.value.source == null && it.value.label.isNotBlank() }.map { (k, c) ->
                Overlay(c.label, starts[k], starts[k] + c.durationMs, font, out.height / 24, "#B0FFFFFF", Pos.CENTER)
            }
        }.orEmpty()

        // Compile composited layers; images for layers follow the base clips and song in the input list.
        // BACKGROUND layers are already behind each clip's picture; the rest is drawn over the strip in list order.
        // A TEXT layer without a style uses the captions' font (else the placeholder font), never an unknown family.
        val layerAssFiles = mutableMapOf<String, String>()
        val layerResult = LayerCompiler.compile(
            layers = graph.layers.filter { it.type != LayerType.BACKGROUND },
            output = out,
            totalMs = total,
            resolveImage = env.resolveLayerImage,
            baseInputCount = index,
            textFont = graph.overlays.firstOrNull()?.font ?: env.placeholderFont,
            textFilter = { k, event ->
                // Index-based names cannot escape the work folder, even if a persisted layer id is untrusted.
                val path = "${env.assPath}.layer-$k.ass"
                layerAssFiles[path] = AssWriter.write(listOf(event), out, env.fallback, env.assScale)
                "ass=filename=${filterPath(path)}:fontsdir=${filterPath(env.fontsDir)}"
            },
        )
        layerResult.inputPaths.forEach { path -> input("-i", path) }
        chains += layerResult.chains

        // After layers, apply ASS overlays. The video label entering ASS is [vlayer] when layers exist, else [vseq].
        val preAssLabel = if (layerResult.chains.isNotEmpty()) "vlayer" else "vseq"
        val drawn = graph.overlays + labels
        val ass = if (drawn.isEmpty()) null else AssWriter.write(drawn, out, env.fallback, env.assScale)
        chains += if (ass == null) "[$preAssLabel]null[vout]" else "[$preAssLabel]ass=filename=${filterPath(env.assPath)}:fontsdir=${filterPath(env.fontsDir)}[vout]"

        val song = audio?.let { a ->
            val s = input(*(if (a.offsetMs < 0) arrayOf("-ss", sec(-a.offsetMs)) else emptyArray()), "-i", env.songPath ?: "")
            val delay = if (a.offsetMs > 0) ",adelay=${a.offsetMs}|${a.offsetMs}" else ""
            val fadeIn = if (a.fadeInMs > 0) ",afade=t=in:st=${sec(maxOf(0, a.offsetMs))}:d=${sec(a.fadeInMs.toLong())}" else ""
            val fadeOut = if (a.fadeOutMs > 0) ",afade=t=out:st=${sec(maxOf(0, total - a.fadeOutMs))}:d=${sec(a.fadeOutMs.toLong())}" else ""
            val volume = if (a.volume != 1.0) ",volume=${gain(a.volume)}" else ""
            "[$s:a]$AUDIO_FORMAT$delay$volume$fadeIn$fadeOut,apad=whole_dur=${sec(total)},atrim=duration=${sec(total)}"
        }
        // SmartFit SPEED: atempo filter — chain multiple atempos if factor > 2 (ffmpeg limit per filter).
        fun atempoChain(speed: Float): String = Atempo.chain(speed).let { if (it.isEmpty()) "" else "$it," }
        data class CueTuple(val inputIdx: Int, val startMs: Long, val speed: Float, val trimMs: Long)
        val cues = voice?.cues.orEmpty().map { c -> CueTuple(input("-i", env.voicePath(c.file) ?: ""), c.startMs, c.speedFactor, c.trimStartMs) }
        // Take onset: the take's lead is cut before the speed-up, so the voice itself starts at the cue.
        fun lead(ms: Long): String = if (ms > 0) "atrim=start=${sec(ms)},asetpts=PTS-STARTPTS," else ""
        val musicInput = voice?.music?.let { m -> input("-i", env.voicePath(m.file) ?: "") }
        /** The narrated mix ending in `[aout]`, with [loud] (`,loudnorm…` or nothing) as its last filters. */
        fun narrated(voice: VoiceTrack, loud: String): String {
            // Polished takes are mixed on their own ([vo]) so the music can duck under the voice only.
            val base = if (useClipAudio) "[aseq]${if (perClip) "anull" else "volume=${gain(voice.clipsVolume)}"}[base]" else "anullsrc=r=48000:cl=stereo:d=${sec(total)},$AUDIO_FORMAT[base]"
            val polish = if (voice.polish) "," + AudioFilters.voicePolish() else ""
            val delayed = cues.mapIndexed { k, (i, at, spd, trim) -> "[${i}:a]$AUDIO_FORMAT,${lead(trim)}${atempoChain(spd)}$polish,adelay=$at|$at[c$k]".replace(",,", ",") }
            val bed = "anullsrc=r=48000:cl=stereo:d=${sec(total)},$AUDIO_FORMAT[vbed]"
            val vo = "[vbed]" + cues.indices.joinToString("") { "[c$it]" } + "amix=inputs=${cues.size + 1}:duration=first:normalize=0[vo]"
            val music = voice.music?.let { m ->
                listOf("[$musicInput:a]$AUDIO_FORMAT,${AudioFilters.bgm(total, m.volume)}${filmDuck(graph, starts)}[bgm]") + AudioFilters.mixWithMusic("vo", "bgm", "vm", m.duck)
            }.orEmpty()
            val narration = if (voice.music != null) "vm" else "vo"
            return (listOf(base) + delayed + bed + vo + music).joinToString(";") +
                ";[base][$narration]amix=inputs=2:duration=first:normalize=0,atrim=duration=${sec(total)}$loud[aout]"
        }
        // Loudness: with the pass-1 [loudness] numbers, `loudnorm` applies them (two-pass);
        // without them it is the one-pass fallback, which [RenderJobRunner] reports as such.
        val lufs = voice?.loudnessLufs
        val finalSound = when {
            voice != null && voice.music == null && lufs == null && !voice.polish -> {
                val base = if (useClipAudio) "[aseq]${if (perClip) "anull" else "volume=${gain(voice.clipsVolume)}"}[base]" else "anullsrc=r=48000:cl=stereo:d=${sec(total)},$AUDIO_FORMAT[base]"
                val delayed = cues.mapIndexed { k, (i, at, spd, trim) -> "[${i}:a]$AUDIO_FORMAT,${lead(trim)}${atempoChain(spd)}adelay=$at|$at[c$k]" }
                (listOf(base) + delayed).joinToString(";") + ";[base]" + cues.indices.joinToString("") { "[c$it]" } +
                    "amix=inputs=${cues.size + 1}:duration=first:normalize=0,atrim=duration=${sec(total)}[aout]"
            }
            voice != null -> narrated(voice, lufs?.let { l ->
                "," + (loudness?.let { AudioFilters.loudnormApply(it, l) } ?: AudioFilters.loudnormSinglePass(l)) + ",$AUDIO_FORMAT"
            } ?: "")
            song == null -> "[aseq]anull[aout]"
            !useClipAudio -> "$song[aout]"
            else -> "$song[song];[aseq]volume=${gain(audio.clipsVolume)}[clips];[clips][song]amix=inputs=2:duration=first:normalize=0[aout]"
        }
        chains += finalSound

        val q = out.quality
        val args = buildList {
            addAll(listOf("-hide_banner", "-y", "-nostdin"))
            addAll(inputs)
            addAll(listOf("-filter_complex", chains.joinToString(";"), "-map", "[vout]", "-map", "[aout]"))
            addAll(listOf("-c:v", "libx264", "-preset", q.x264Preset, "-crf", "${q.crf}", "-pix_fmt", "yuv420p", "-r", "${out.fps}"))
            addAll(listOf("-c:a", "aac", "-b:a", q.audioBitrate, "-ar", "48000", "-ac", "2"))
            addAll(listOf("-t", sec(total), "-movflags", "+faststart", env.outputPath))
        }
        // Pass 1 of the loudness: the same inputs and sound chains, `loudnorm` only measuring (JSON on stderr), no
        // picture decoded or encoded, nothing written.
        val measure = if (voice != null && lufs != null) buildList<String> {
            addAll(listOf("-hide_banner", "-y", "-nostdin"))
            addAll(inputs)
            addAll(listOf("-filter_complex", (sound + narrated(voice, ",${AudioFilters.loudnormMeasure(lufs)}")).joinToString(";")))
            addAll(listOf("-map", "[aout]", "-vn", "-sn", "-t", sec(total), "-f", "null", "-"))
        } else null
        return Compiled.Ok(args, ass, total, measure, layerAssFiles)
    }

    /**
     * `[p0][p1]concat…` for cuts only, else a pairwise chain (`xfade` / `acrossfade` at crossfades, `concat` at cuts).
     * [fade] gets the crossfade length and the next clip's start on the output frame grid, in ffmpeg seconds.
     */
    private fun join(graph: RenderGraph, p: String, outLabel: String, fade: (Long, String) -> String): String {
        val clips = graph.clips
        val av = if (p == "v") "v=1:a=0" else "v=0:a=1"
        if (clips.size == 1) return "[${p}0]${if (p == "v") "null" else "anull"}[$outLabel]"
        if (clips.all { it.crossfadeMs == 0L }) return clips.indices.joinToString("") { "[$p$it]" } + "concat=n=${clips.size}:$av[$outLabel]"
        val starts = starts(graph)
        val fps = graph.output.fps
        val steps = mutableListOf<String>()
        var acc = "${p}0"
        for (k in 1 until clips.size) {
            val next = if (k == clips.lastIndex) outLabel else "${p}j$k"
            val x = clips[k].crossfadeMs
            // concat drops the constant frame rate that a following xfade requires, so video cuts re-state it.
            val cut = if (p == "v") "concat=n=2:$av,fps=$fps" else "concat=n=2:$av"
            // The crossfade starts on the frame where the clip starts, the same grid as the cuts.
            steps += "[$acc][$p$k]" + (if (x > 0) fade(x, frameSec(frameAt(starts[k], fps), fps)) else cut) + "[$next]"
            acc = next
        }
        return steps.joinToString(";")
    }

    /** Output start of every clip in ms: a crossfade overlaps the previous clip. */
    fun starts(graph: RenderGraph): List<Long> {
        val starts = ArrayList<Long>(graph.clips.size)
        graph.clips.forEachIndexed { k, clip -> starts += if (k == 0) 0 else starts.last() + graph.clips[k - 1].durationMs - clip.crossfadeMs }
        return starts
    }

    /** The output frame at [ms], rounded to the nearest frame: frame n starts at n / [fps] s. */
    fun frameAt(ms: Long, fps: Int): Long = (ms * fps + 500) / 1000

    /** How many output frames a clip from [startMs] for [durationMs] covers (at least one). */
    fun clipFrames(startMs: Long, durationMs: Long, fps: Int): Long =
        maxOf(1L, frameAt(startMs + durationMs, fps) - frameAt(startMs, fps))

    /**
     * Frame [n]'s start as ffmpeg seconds, rounded down to the microsecond so the frame itself is at or after it:
     * `7.500`, `1.541666`.
     */
    fun frameSec(n: Long, fps: Int): String {
        val us = n * 1_000_000 / fps
        val frac = (us % 1_000_000).toString().padStart(6, '0').trimEnd('0').padEnd(3, '0')
        return "${us / 1_000_000}.$frac"
    }

    private fun invalid(graph: RenderGraph, env: Env): String? {
        if (graph.clips.isEmpty()) return "the timeline has no clips"
        // Before any division by the frame rate: a broken saved output must be a reason, not a crash.
        val o = graph.output
        if (o.fps <= 0 || o.width <= 0 || o.height <= 0) return "the output size or frame rate is not valid (${o.width}×${o.height}, ${o.fps} fps)"
        val frameMs = 1000L / o.fps
        graph.clips.forEachIndexed { k, c ->
            val n = "clip ${k + 1}"
            if (c.durationMs < frameMs) return "$n is shorter than one frame"
            if (c.artifact != null && env.resolve(c.artifact) == null) return "$n: the video ${c.artifact} is missing"
            if (c.artifact == null && c.source != null && env.resolveSource(c.source) == null) return "$n: the file ${c.source} is missing"
            if (c.transition == Transition.CROSSFADE && k > 0) {
                if (c.transitionMs <= 0) return "$n: the crossfade needs a length"
                if (c.crossfadeMs >= minOf(c.durationMs, graph.clips[k - 1].durationMs)) return "$n: the crossfade is longer than a clip"
            }
        }
        graph.overlays.forEachIndexed { k, o -> if (o.endMs <= o.startMs) return "overlay ${k + 1} ends before it starts" }
        // An image layer whose file cannot be found fails the render instead of quietly leaving it out.
        graph.layers.forEach { l ->
            val needsImage = l.type == LayerType.IMAGE || (l.type == LayerType.BACKGROUND && l.params.mode == BackgroundMode.IMAGE)
            if (needsImage) {
                val image = l.params.image ?: return "layer ${l.id}: no image is chosen"
                if (env.resolveLayerImage(image) == null) return "layer ${l.id}: the image $image is missing"
            }
        }
        if (graph.audio != null && env.songPath == null) return "the song file is missing"
        graph.voice?.let { v ->
            if (graph.audio != null) return "a song and a narration cannot be mixed in one render"
            v.cues.forEachIndexed { k, c -> if (env.voicePath(c.file) == null) return "narration ${k + 1}: the file ${c.file} is missing" }
            v.music?.let { m -> if (env.voicePath(m.file) == null) return "the background music file ${m.file} is missing" }
            v.clipsSound?.let { f -> if (env.voicePath(f) == null) return "the movie's music & effects file $f is missing" }
        }
        return null
    }

    /**
     * One blur box after another on input [input]'s picture (clip [k]): split, crop the box (0–1 of the picture),
     * `gblur`, overlay it back. Ends in `[mk<k>_<last>]`.
     */
    private fun maskChains(input: Int, k: Int, masks: List<RecapMask>): String {
        var cur = "$input:v"
        return masks.mapIndexed { j, m ->
            val (x, y, w, h) = (0..3).map { i -> f3(m.rect.getOrElse(i) { if (i < 2) 0f else 1f }) }
            val l = "mk${k}_$j"
            "[$cur]split[${l}a][${l}b];[${l}b]crop=w=iw*$w:h=ih*$h:x=iw*$x:y=ih*$y,gblur=sigma=${m.strength.sigma}[${l}c];" +
                "[${l}a][${l}c]overlay=x=main_w*$x:y=main_h*$y[$l]".also { cur = l }
        }.joinToString(";")
    }

    /**
     * The picture fitted inside [w] × [h] over a blurred copy of itself that covers the frame. The copy is
     * blurred at a quarter size (cheap on the phone) and scaled back up. Ends with a `,` so the chain continues.
     */
    private fun blurredBackground(k: String, w: Int, h: Int): String {
        val sw = maxOf(2, w / 4 / 2 * 2)
        val sh = maxOf(2, h / 4 / 2 * 2)
        return "split[bf$k][bb$k];" +
            "[bb$k]scale=$sw:$sh:force_original_aspect_ratio=increase,crop=$sw:$sh,gblur=sigma=12,scale=$w:$h,setsar=1[bbl$k];" +
            "[bf$k]scale=$w:$h:force_original_aspect_ratio=decrease,setsar=1[bfs$k];" +
            "[bbl$k][bfs$k]overlay=(main_w-overlay_w)/2:(main_h-overlay_h)/2,"
    }

    /** A film clip's fade in and out over [FILM_FADE_MS] (a third of a short clip at most), after its gain. */
    private fun filmFades(ms: Long): String {
        val f = minOf(FILM_FADE_MS, ms / 3)
        return if (f <= 0) "" else ",afade=t=in:st=0:d=${sec(f)},afade=t=out:st=${sec(ms - f)}:d=${sec(f)}"
    }

    /**
     * The background music under film moments: down to `DubDuck.MUSIC_UNDER_VOICE` of its volume over each film clip
     * (output time from [starts]), ramping over [FILM_FADE_MS] outside it; nothing without film moments.
     */
    private fun filmDuck(graph: RenderGraph, starts: List<Long>): String {
        val spans = graph.clips.indices.filter { graph.clips[it].film }
            .map { io.github.alalkipgen.autoflow.core.dubbing.DubSpan(starts[it], starts[it] + graph.clips[it].durationMs) }
        if (spans.isEmpty()) return ""
        val level = io.github.alalkipgen.autoflow.media.audio.DubMixer.envelope(spans,
            io.github.alalkipgen.autoflow.core.dubbing.DubDuck.MUSIC_UNDER_VOICE, 1.0, FILM_FADE_MS)
        return ",volume='$level':eval=frame"
    }

    /** A saved volume as `volume=` takes it: 0–4, and 1 (as it is) when it is not a number (a damaged project). */
    private fun gain(v: Double): Double = if (v.isFinite()) v.coerceIn(0.0, 4.0) else 1.0

    /** `#RRGGBB` → `0xRRGGBB` (black when it is not a colour). */
    internal fun hexColour(c: String): String {
        val hex = c.removePrefix("#")
        return if (hex.length == 6 && hex.all { it in "0123456789abcdefABCDEF" }) "0x${hex.uppercase()}" else "0x000000"
    }

    /** A 0–1 value with at most three decimals, never in exponent form. */
    private fun f3(v: Float): String {
        val r = kotlin.math.round(v.coerceIn(0f, 1f) * 1000).toInt()
        return if (r % 1000 == 0) "${r / 1000}" else "${r / 1000}.${(r % 1000).toString().padStart(3, '0').trimEnd('0')}"
    }

    /** Milliseconds as ffmpeg seconds: `8.000`; below zero `-0.500` (never `0.-500`, which ffmpeg refuses). */
    fun sec(ms: Long): String {
        val a = if (ms == Long.MIN_VALUE) Long.MAX_VALUE else kotlin.math.abs(ms)
        return (if (ms < 0) "-" else "") + "${a / 1000}.${(a % 1000).toString().padStart(3, '0')}"
    }

    /**
     * A path as a filter option value inside `-filter_complex`: `\` → `/`, then escaped for the option parser
     * (`\ ' :`) and again for the graph parser (`\ ' [ ] , ;`), so `C:/x` and `a,b's` survive both levels.
     */
    fun filterPath(path: String): String {
        val option = path.replace('\\', '/').fold(StringBuilder()) { b, c -> if (c in "\\':") b.append('\\'); b.append(c) }
        return option.fold(StringBuilder()) { b, c -> if (c in "\\'[],;") b.append('\\'); b.append(c) }.toString()
    }
}
