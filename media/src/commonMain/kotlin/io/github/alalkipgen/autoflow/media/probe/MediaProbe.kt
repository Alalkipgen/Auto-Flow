package io.github.alalkipgen.autoflow.media.probe

import io.github.alalkipgen.autoflow.media.tool.ToolExec
import io.github.alalkipgen.autoflow.media.tool.ToolRunner
import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * What a media file holds (MediaProbe): length, displayed video size (rotation applied), frame rate,
 * codecs. Read with ffprobe on both platforms (Android bundles it).
 */
data class MediaInfo(
    val durationMs: Long,
    val width: Int?,
    val height: Int?,
    val fps: Double?,
    val videoCodec: String?,
    val audioCodec: String?,
    /** Subtitle streams found in the file. Empty when none or not yet probed. */
    val subtitleTracks: List<io.github.alalkipgen.autoflow.core.recap.SubtitleTrack> = emptyList(),
    /** Source sound alignment: when the sound starts after (> 0) or before (< 0) the first video frame, in ms. */
    val audioLeadMs: Long = 0,
    /** ffprobe's `format_name` (e.g. `mov,mp4,m4a,3gp,3g2,mj2`, `mpegts`); null when not read. */
    val container: String? = null,
) {
    val hasVideo: Boolean get() = videoCodec != null
    val hasAudio: Boolean get() = audioCodec != null
}

/**
 * Sync check: what ffprobe reads of a finished video — the picture's frame count, rate, length and first time, and the
 * sound's length and first time (ms). Null = not in the file.
 */
data class StreamTimes(
    val fps: Double?,
    val frames: Long?,
    val videoMs: Long?,
    val videoStartMs: Long?,
    val audioMs: Long?,
    val audioStartMs: Long?,
)

class MediaProbe(private val tools: ToolRunner, private val ffprobe: String) {
    /** Sync check: [file]'s [StreamTimes]; null when ffprobe cannot read it or it has no picture. */
    suspend fun streams(file: String, workDir: String): StreamTimes? {
        val r = tools.run(listOf(ffprobe) + streamArgs(file), workDir, TIMEOUT_MS, keepOutput = true) {}
        return (r as? ToolExec.Done)?.takeIf { it.exitCode == 0 }?.let { parseStreams(it.output) }
    }

    sealed interface Result {
        data class Ok(val info: MediaInfo) : Result

        data class Failed(val reason: String) : Result
    }

    suspend fun probe(file: String, workDir: String): Result {
        val r = tools.run(listOf(ffprobe) + args(file), workDir, TIMEOUT_MS, keepOutput = true) {}
        return when (r) {
            is ToolExec.CannotStart -> Result.Failed("ffprobe cannot start: ${r.message}")
            is ToolExec.Done -> {
                val info = if (r.exitCode == 0) parse(r.output) else null
                info?.let { Result.Ok(it) } ?: Result.Failed(r.tail.lastOrNull { it.isNotBlank() } ?: "ffprobe exit ${r.exitCode}")
            }
        }
    }

    companion object {
        private const val TIMEOUT_MS = 60_000L

        /** ffmpeg arguments (after the binary) that write subtitle stream [index] of [movie] as SubRip [srt]. */
        fun extractSubtitleArgs(movie: String, index: Int, srt: String): List<String> =
            listOf("-hide_banner", "-y", "-nostdin", "-i", movie, "-map", "0:$index", "-c:s", "srt", srt)
        private val Lenient = Json { ignoreUnknownKeys = true; isLenient = true }

        fun args(file: String): List<String> = listOf(
            "-v", "error", "-print_format", "json",
            // `index` + `language` / `title` tags: subtitle tracks are extracted by their real stream index.
            "-show_entries", "format=duration,format_name:stream=index,codec_type,codec_name,width,height,avg_frame_rate,r_frame_rate,duration,start_time" +
                ":stream_tags=rotate,language,title:stream_side_data=rotation",
            file,
        )

        fun streamArgs(file: String): List<String> = listOf(
            "-v", "error", "-print_format", "json",
            "-show_entries", "format=duration:stream=codec_type,avg_frame_rate,r_frame_rate,nb_frames,duration,start_time", file,
        )

        /** [streamArgs] JSON → [StreamTimes]; null without a video stream. A stream without its own length has the file's. */
        fun parseStreams(output: String): StreamTimes? = runCatching {
            val start = output.indexOf('{')
            val end = output.lastIndexOf('}')
            if (start < 0 || end < start) return null
            val root = Lenient.parseToJsonElement(output.substring(start, end + 1)).jsonObject
            val streams = (root["streams"] as? JsonArray).orEmpty().map { it.jsonObject }
            val video = streams.firstOrNull { it.str("codec_type") == "video" } ?: return null
            val audio = streams.firstOrNull { it.str("codec_type") == "audio" }
            val file = (root["format"] as? JsonObject)?.str("duration")?.toDoubleOrNull()
            fun ms(s: JsonObject, key: String) = s.str(key)?.toDoubleOrNull()?.let { kotlin.math.round(it * 1000).toLong() }
            StreamTimes(
                fps = rate(video.str("avg_frame_rate")) ?: rate(video.str("r_frame_rate")),
                frames = video.str("nb_frames")?.toLongOrNull()?.takeIf { it > 0 },
                videoMs = ms(video, "duration") ?: file?.let { kotlin.math.round(it * 1000).toLong() },
                videoStartMs = ms(video, "start_time"),
                audioMs = audio?.let { ms(it, "duration") ?: file?.let { f -> kotlin.math.round(f * 1000).toLong() } },
                audioStartMs = audio?.let { ms(it, "start_time") },
            )
        }.getOrNull()

        /** ffprobe JSON (stderr lines around it are ignored) → [MediaInfo]; null when there is no usable stream. */
        fun parse(output: String): MediaInfo? = runCatching {
            val start = output.indexOf('{')
            val end = output.lastIndexOf('}')
            if (start < 0 || end < start) return null
            val root = Lenient.parseToJsonElement(output.substring(start, end + 1)).jsonObject
            val streams = (root["streams"] as? JsonArray).orEmpty().map { it.jsonObject }
            val video = streams.firstOrNull { it.str("codec_type") == "video" }
            val audio = streams.firstOrNull { it.str("codec_type") == "audio" }
            if (video == null && audio == null) return null
            val seconds = (root["format"] as? JsonObject)?.str("duration")?.toDoubleOrNull()
                ?: streams.mapNotNull { it.str("duration")?.toDoubleOrNull() }.maxOrNull() ?: 0.0
            val turned = video?.let { rotation(it) }?.let { abs(it) % 180 == 90 } == true
            val w = video?.get("width")?.jsonPrimitive?.intOrNull
            val h = video?.get("height")?.jsonPrimitive?.intOrNull
            // A subtitle stream without its index cannot be extracted (`-map 0:<index>`), so it is left out — never
            // given a made-up index (both tracks became 0, the video stream).
            val subtitleTracks = streams
                .filter { it.str("codec_type") == "subtitle" }
                .mapNotNull { s ->
                    val idx = s["index"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
                    val codec = s.str("codec_name") ?: "unknown"
                    val tags = (s["tags"] as? JsonObject)
                    val lang = tags?.str("language")
                    val title = tags?.str("title")
                    io.github.alalkipgen.autoflow.core.recap.SubtitleTrack(idx, codec, lang, title)
                }
            MediaInfo(
                durationMs = (seconds * 1000).toLong(),
                width = if (turned) h else w,
                height = if (turned) w else h,
                fps = video?.let { rate(it.str("avg_frame_rate")) ?: rate(it.str("r_frame_rate")) },
                videoCodec = video?.str("codec_name"),
                audioCodec = audio?.str("codec_name"),
                subtitleTracks = subtitleTracks,
                audioLeadMs = if (video != null && audio != null)
                    io.github.alalkipgen.autoflow.media.audio.SourceSound.leadMs(audio.str("start_time")?.toDoubleOrNull(), video.str("start_time")?.toDoubleOrNull())
                else 0,
                container = (root["format"] as? JsonObject)?.str("format_name"),
            )
        }.getOrNull()

        private fun JsonObject.str(key: String): String? = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull

        /** Display-matrix rotation (`side_data_list`) or the older `tags.rotate`. */
        private fun rotation(stream: JsonObject): Int? {
            val side = (stream["side_data_list"] as? JsonArray)?.firstNotNullOfOrNull {
                (it as? JsonObject)?.get("rotation")?.jsonPrimitive?.doubleOrNull?.toInt()
            }
            return side ?: (stream["tags"] as? JsonObject)?.str("rotate")?.toIntOrNull()
        }

        /** `"30000/1001"` → 29.97; `"0/0"` → null. */
        private fun rate(r: String?): Double? {
            val (n, d) = r?.split('/')?.takeIf { it.size == 2 }?.map { it.toDoubleOrNull() ?: return null } ?: return null
            return if (n > 0 && d > 0) n / d else null
        }
    }
}
