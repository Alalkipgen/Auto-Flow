package io.github.alalkipgen.autoflow.core.io

/**
 * One table of media file types for every module: the audio and video extensions the app accepts, the MIME
 * type a saved or shared file is published with, and the extension of a picked file whose provider gives no usable
 * file name. The MIME names are Android's own (`MimeTypeMap`: `wav` = `audio/x-wav`), so MediaStore keeps a saved
 * file's name and kind as given; the AI upload types (LyricSyncModel, ChatCompletionsWire) are a separate matter.
 */
object MediaTypes {
    /** Songs, narration, music, sound to clean (the ffmpeg build reads all of them). */
    val AUDIO_EXTENSIONS: Set<String> = linkedSetOf("mp3", "m4a", "aac", "wav", "ogg", "opus", "flac")

    /** Movies and videos (Recap, Subtitles, Dubbing, Video sound). */
    val VIDEO_EXTENSIONS: Set<String> = linkedSetOf("mp4", "mkv", "mov", "webm", "m4v")

    const val UNKNOWN = "application/octet-stream"

    private val MIME = mapOf(
        "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "wav" to "audio/x-wav", "ogg" to "audio/ogg",
        "opus" to "audio/ogg", "flac" to "audio/flac",
        "mp4" to "video/mp4", "m4v" to "video/x-m4v", "mov" to "video/quicktime", "mkv" to "video/x-matroska", "webm" to "video/webm",
        "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "webp" to "image/webp",
    )

    private val FROM_MIME = mapOf(
        "audio/mpeg" to "mp3", "audio/mp3" to "mp3", "audio/mpeg3" to "mp3", "audio/x-mpeg" to "mp3", "audio/x-mp3" to "mp3",
        "audio/mp4" to "m4a", "audio/x-m4a" to "m4a", "audio/m4a" to "m4a", "audio/mp4a-latm" to "m4a",
        "audio/aac" to "aac", "audio/x-aac" to "aac", "audio/aac-adts" to "aac", "audio/aacp" to "aac",
        "audio/wav" to "wav", "audio/x-wav" to "wav", "audio/wave" to "wav", "audio/vnd.wave" to "wav",
        "audio/ogg" to "ogg", "application/ogg" to "ogg", "audio/vorbis" to "ogg", "audio/opus" to "opus",
        "audio/flac" to "flac", "audio/x-flac" to "flac",
        "video/mp4" to "mp4", "video/x-m4v" to "m4v", "video/quicktime" to "mov", "video/x-matroska" to "mkv", "video/webm" to "webm",
        "image/png" to "png", "image/jpeg" to "jpg", "image/jpg" to "jpg", "image/webp" to "webp",
        "application/zip" to "zip", "application/x-zip-compressed" to "zip",
    )

    /** The same format under another name: an `.mp4` holding only sound is a fine `.m4a` (ffmpeg reads the content). */
    private val ALIASES = mapOf("mp4" to "m4a", "m4b" to "m4a", "oga" to "ogg", "wave" to "wav", "mpga" to "mp3", "jpeg" to "jpg", "jpg" to "jpeg")

    /** The MIME type a file with [ext] is saved or shared as ([UNKNOWN] for other types). */
    fun mime(ext: String): String = MIME[ext.lowercase()] ?: UNKNOWN

    /** The MIME type of [path] by its extension. */
    fun mimeOf(path: String): String = mime(path.substringAfterLast('/').substringAfterLast('.', ""))

    /** The extension for a [mime] type (parameters ignored), or null when the app has none for it. */
    fun extensionOf(mime: String?): String? = mime?.substringBefore(';')?.trim()?.lowercase()?.let(FROM_MIME::get)

    /** Whether [ext] is a sound file, also under the same format's other name (`m4b`, `oga`, `wave`, `mpga`). */
    fun isAudio(ext: String): Boolean = kind(ext).startsWith("audio/")
    fun isVideo(ext: String): Boolean = kind(ext).startsWith("video/")

    private fun kind(ext: String): String = ext.lowercase().let { e -> MIME[e] ?: ALIASES[e]?.let(MIME::get) ?: UNKNOWN }

    /**
     * The extension a picked file is copied under when [allowed] are the wanted ones (empty = any): its own
     * ([nameExt], from the file name) when wanted, else the one of its [mime] type, else the same format's other name;
     * null = not a wanted file.
     */
    fun pickedExtension(nameExt: String, mime: String?, allowed: Set<String>): String? {
        val own = nameExt.lowercase().takeIf { it.isNotEmpty() && it.all(Char::isLetterOrDigit) }
        val byMime = extensionOf(mime)
        if (allowed.isEmpty()) return own ?: byMime ?: "bin"
        val wanted = allowed.map { it.lowercase() }.toSet()
        return listOfNotNull(own, byMime).flatMap { listOfNotNull(it, ALIASES[it]) }.firstOrNull { it in wanted }
    }

    /**
     * The type filters of a system file picker for [extensions]: the audio, video and image wildcards as needed (audio
     * and video both for Clean up sound), or the any-type wildcard when another type is wanted.
     */
    fun pickerFilters(extensions: Set<String>): List<String> {
        val kinds = extensions.map { MIME[it.lowercase()]?.substringBefore('/') }
        if (kinds.isEmpty() || kinds.any { it == null }) return listOf("*/*")
        return kinds.filterNotNull().distinct().map { "$it/*" }
    }
}
