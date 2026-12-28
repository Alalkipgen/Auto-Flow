package io.github.alalkipgen.autoflow.core.link

import kotlinx.serialization.Serializable

/** One file a site serves: its link, the headers its host wants (never the user's cookies) and its size when known. */
data class LinkFile(val url: String, val headers: Map<String, String> = emptyMap(), val bytes: Long? = null) {
    override fun toString(): String = "LinkFile(bytes=$bytes)" // signed links never reach a log
}

/**
 * One way a site offers a video: [picture] holding its own sound ([sound] null: a whole file), or [picture] alone
 * with [sound] to merge. Codecs are the site's own strings (`avc1.640028`, `vp09.00.40.08`, `mp4a.40.2`, `opus`);
 * null when the site does not say.
 */
data class LinkOffer(
    val picture: LinkFile,
    val height: Int?,
    val videoCodec: String?,
    val sound: LinkFile? = null,
    val audioCodec: String? = null,
    /** The whole file's extension, from the site's own type (`mp4`, `webm`); unused with [sound]. */
    val ext: String = "mp4",
    val bitrate: Long? = null,
)

/** The offer Link import takes and the container its download ends in (`mp4`, `mkv`, or a whole file's own). */
data class LinkChoice(val offer: LinkOffer, val container: String) {
    /** Both files' bytes; null when a size is unknown. */
    val bytes: Long? get() = offer.picture.bytes?.let { p -> if (offer.sound == null) p else offer.sound.bytes?.let { p + it } }
}

/**
 * What a lookup found: the site, the title and length it states, the offer chosen by default, and in [choices] the
 * best offer of each offered height up to 1080p, highest first, for the user to pick from (docs/specs/link-import.md).
 * Only [choice] has its unknown sizes read at lookup.
 */
data class LinkFound(
    val site: LinkSite,
    val title: String?,
    val durationMs: Long?,
    val choice: LinkChoice,
    val choices: List<LinkChoice> = listOf(choice),
)

/** Why a link cannot be imported; every one ends with "Download it another way and import the file". */
enum class LinkFailure {
    /** Not a single video this app takes (a playlist, a profile, another site). */
    NOT_A_VIDEO,
    PRIVATE,
    SIGN_IN,
    REGION,
    NO_FILE,
    /** `linkSites` stops the site. */
    STOPPED,
    /** The site's answer cannot be read. */
    CHANGED,
    NETWORK,
    NO_SPACE,
}

/** The format choice (docs/specs/link-import.md, Format choice). */
object LinkFormats {
    const val MAX_HEIGHT = 1080

    enum class Video { AVC, VP9 }
    enum class Audio { AAC, OPUS }

    fun video(codec: String?): Video? = codec?.lowercase()?.let { c ->
        when {
            c.startsWith("avc1") || c.startsWith("avc3") || c == "h264" -> Video.AVC
            c.startsWith("vp09") || c == "vp9" -> Video.VP9
            else -> null // AV1, HEVC, VP8 and the rest
        }
    }

    fun audio(codec: String?): Audio? = codec?.lowercase()?.let { c ->
        when {
            c.startsWith("mp4a") || c == "aac" -> Audio.AAC
            c == "opus" -> Audio.OPUS
            else -> null
        }
    }

    /**
     * H.264 first, then VP9, never AV1, at the best height up to 1080p; AAC first, then Opus. AVC with AAC is merged
     * into MP4, any other pair into MKV. With no such pair, the best whole file with sound up to 1080p (one that names
     * no AV1 or other picture codec). Null when none is left ("This video has no file the app can use"). With
     * [height], an offer of that height first (VM render picks the phone video's).
     */
    fun choose(offers: List<LinkOffer>, height: Int? = null): LinkChoice? {
        if (height != null) offers.filter { it.height == height }.takeIf { it.isNotEmpty() }?.let { choose(it) }?.let { return it }
        val pairs = offers.filter { o ->
            o.sound != null && video(o.videoCodec) != null && audio(o.audioCodec) != null && (o.height ?: 0) in 1..MAX_HEIGHT
        }
        pairs.sortedWith(
            compareByDescending<LinkOffer> { it.height ?: 0 }
                .thenBy { video(it.videoCodec)!!.ordinal }
                .thenBy { audio(it.audioCodec)!!.ordinal }
                .thenByDescending { it.bitrate ?: 0 },
        ).firstOrNull()?.let { o ->
            val mp4 = video(o.videoCodec) == Video.AVC && audio(o.audioCodec) == Audio.AAC
            return LinkChoice(o, if (mp4) "mp4" else "mkv")
        }
        val whole = offers.filter { o ->
            o.sound == null && (o.videoCodec == null || video(o.videoCodec) != null) && (o.height ?: 0) <= MAX_HEIGHT &&
                o.ext.lowercase() in LinkUrls.FILE_EXTENSIONS
        }
        return whole.sortedWith(
            compareByDescending<LinkOffer> { it.height ?: 0 }
                .thenBy { video(it.videoCodec)?.ordinal ?: 0 }
                .thenByDescending { it.bitrate ?: 0 },
        ).firstOrNull()?.let { LinkChoice(it, it.ext.lowercase()) }
    }

    /**
     * The qualities to pick from: the best offer of each height up to 1080p (as [choose] ranks them), highest first.
     * [chosen] stands for its own height; with no height on it, it is the only one.
     */
    fun choices(offers: List<LinkOffer>, chosen: LinkChoice): List<LinkChoice> {
        val picked = chosen.offer.height ?: return listOf(chosen)
        val others = offers.mapNotNull { it.height }.filter { it in 1..MAX_HEIGHT && it != picked }.distinct()
            .mapNotNull { h -> choose(offers.filter { it.height == h }) }
        return (others + chosen).sortedByDescending { it.offer.height }
    }
}

/** One site's `linkSites` entry in `config/models.json`: off stops Link import for it with its message. */
@Serializable
data class LinkSiteStatus(val on: Boolean = true, val messageMy: String = "", val messageEn: String = "")

/** What a lookup answers. */
sealed interface LinkLook {
    data class Found(val found: LinkFound) : LinkLook
    /** [detail] is short and holds no link, cookie or header. */
    data class Failed(val reason: LinkFailure, val detail: String = "") : LinkLook
}

/** Looks a [LinkTarget] up on its own site, signed out (`:platform` `SiteLinkLookup`). */
fun interface LinkLookup {
    suspend fun look(target: LinkTarget): LinkLook

    /** [choice] with its unknown sizes read from their hosts; a size a host does not state stays unknown. */
    suspend fun sized(choice: LinkChoice): LinkChoice = choice
}

/** What a [LinkFiles] download answers. */
sealed interface LinkFetch {
    data object Done : LinkFetch
    /** The signed link no longer opens (HTTP 403 or 410): one fresh lookup may give a new one. */
    data object Expired : LinkFetch
    data class Failed(val reason: LinkFailure, val detail: String = "") : LinkFetch
}

/** Downloads a [LinkFile] (`:platform` `RangedDownloader`). */
interface LinkFiles {
    /**
     * [file] into [to], in ranges of at most 10 MiB, going on from `[to].part`, each request tried 3 times;
     * [progress] gets the bytes so far. The part is kept on failure (a next try goes on from it) and deleted by [clear].
     */
    suspend fun download(file: LinkFile, to: String, progress: (Long) -> Unit): LinkFetch

    /** Deletes [to] and its part. */
    fun clear(to: String)
}
