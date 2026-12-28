package io.github.alalkipgen.autoflow.core.link

/** A site Link import takes a video from; [key] is its name in `linkSites` (null: a direct file link has no status). */
enum class LinkSite(val key: String?) {
    DIRECT(null),
    YOUTUBE("youtube"),
    FACEBOOK("facebook"),
    TIKTOK("tiktok"),
    VK("vk"),
    INSTAGRAM("instagram"),
}

/** A link Link import takes: its site and the `https` link itself. */
/** [height]: the picture height wanted (VM render: the phone video's), else the best the site offers. */
data class LinkTarget(val site: LinkSite, val url: String, val height: Int? = null)

/**
 * Which pasted or shared links Link import takes (docs/specs/link-import.md, Links it takes): one video on YouTube,
 * Facebook, TikTok, Instagram or VK, or an `https` link to a video file. Anything else — playlists, channels,
 * profiles, other sites — is refused here, before any request.
 */
object LinkUrls {
    /** The extensions a direct file link may end in. */
    val FILE_EXTENSIONS = setOf("mp4", "mov", "m4v", "mkv", "webm")

    private const val MAX_CHARS = 2048
    private val LINK = Regex("""(?i)\b(?:https?://)?(?:[a-z0-9-]+\.)+[a-z]{2,}(?::\d{1,5})?(?:/[^\s<>"']*)?""")
    private val PARTS = Regex("""(?i)^(https?)://([^/?#:@\s]+)(?::(\d{1,5}))?([^?#]*)(\?[^#]*)?(#.*)?$""")
    private val YT_ID = Regex("[A-Za-z0-9_-]{11}")
    private val DIGITS = Regex("[0-9]{5,25}")
    private val CODE = Regex("[A-Za-z0-9_-]{3,40}")
    private val YOUTUBE = setOf("youtube.com", "www.youtube.com", "m.youtube.com")
    private val FACEBOOK = setOf("facebook.com", "www.facebook.com", "m.facebook.com", "web.facebook.com")
    private val TIKTOK = setOf("tiktok.com", "www.tiktok.com", "m.tiktok.com")
    private val VK = setOf("vk.com", "www.vk.com", "m.vk.com", "vk.ru", "m.vk.ru", "vkvideo.ru")
    private val VK_ITEM = Regex("(?:video|clip)-?[0-9]{1,19}_[0-9]{1,19}")
    private val VK_NUMBER = Regex("-?[0-9]{1,19}")
    private val INSTAGRAM = setOf("instagram.com", "www.instagram.com", "m.instagram.com")
    private val SHORTCODE = Regex("[A-Za-z0-9_-]{8,64}")
    private val IG_KINDS = setOf("p", "reel", "reels", "tv")
    private val USER = Regex("[A-Za-z0-9._]{1,30}")

    /**
     * The first link in [text] (a share text often wraps it in words) as a [LinkTarget], or null when it is not a
     * single video this app takes. A site link written without `https://` or with `http://` is read as `https`; a
     * direct file link must be `https`.
     */
    fun classify(text: String): LinkTarget? {
        if (text.length > MAX_CHARS * 4) return null
        return LINK.findAll(text).take(20).firstNotNullOfOrNull { one(it.value.trimEnd('.', ',', ')', ']', '!', '?', ';')) }
    }

    private fun one(raw: String): LinkTarget? {
        if (raw.length > MAX_CHARS) return null
        val m = PARTS.matchEntire(if (raw.contains("://")) raw else "https://$raw") ?: return null
        val scheme = m.groupValues[1].lowercase()
        val host = m.groupValues[2].lowercase().removeSuffix(".")
        val port = m.groupValues[3].takeUnless { it.isEmpty() || it == "443" }?.let { ":$it" }.orEmpty()
        val path = m.groupValues[4].ifEmpty { "/" }
        val query = m.groupValues[5].removePrefix("?")
        val https = "https://$host$port$path${if (query.isEmpty()) "" else "?$query"}"
        site(host, path, query)?.let { return if (port.isEmpty()) LinkTarget(it, https) else null }
        if (scheme != "https") return null
        val ext = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        return if (ext in FILE_EXTENSIONS) LinkTarget(LinkSite.DIRECT, https) else null
    }

    private fun site(host: String, path: String, query: String): LinkSite? {
        val seg = path.split('/').filter { it.isNotEmpty() }
        fun param(name: String) = query.split('&').firstOrNull { it.startsWith("$name=") }?.substringAfter('=')
        return when {
            host in YOUTUBE -> when {
                seg.firstOrNull() == "watch" && seg.size == 1 && param("v")?.let(YT_ID::matches) == true -> LinkSite.YOUTUBE
                seg.size == 2 && seg[0] == "shorts" && YT_ID.matches(seg[1]) -> LinkSite.YOUTUBE
                else -> null
            }
            host == "youtu.be" -> LinkSite.YOUTUBE.takeIf { seg.size == 1 && YT_ID.matches(seg[0]) }
            host in FACEBOOK -> when {
                seg.size >= 3 && seg[seg.size - 2] == "videos" && DIGITS.matches(seg.last()) -> LinkSite.FACEBOOK
                seg.size == 2 && seg[0] == "reel" && DIGITS.matches(seg[1]) -> LinkSite.FACEBOOK
                seg == listOf("watch") && param("v")?.let(DIGITS::matches) == true -> LinkSite.FACEBOOK
                seg.size == 3 && seg[0] == "share" && seg[1] in setOf("v", "r") && CODE.matches(seg[2]) -> LinkSite.FACEBOOK
                else -> null
            }
            host == "fb.watch" -> LinkSite.FACEBOOK.takeIf { seg.size == 1 && CODE.matches(seg[0]) }
            host in TIKTOK -> when {
                seg.size == 3 && seg[0].startsWith("@") && seg[1] == "video" && DIGITS.matches(seg[2]) -> LinkSite.TIKTOK
                seg.size == 2 && seg[0] == "t" && CODE.matches(seg[1]) -> LinkSite.TIKTOK
                else -> null
            }
            host == "vm.tiktok.com" || host == "vt.tiktok.com" -> LinkSite.TIKTOK.takeIf { seg.size == 1 && CODE.matches(seg[0]) }
            host in VK || host.endsWith(".vkvideo.ru") -> LinkSite.VK.takeIf {
                (seg.size == 1 && VK_ITEM.matches(seg[0])) || param("z")?.replace("%2F", "/", ignoreCase = true)?.substringBefore('/')?.let(VK_ITEM::matches) == true ||
                    (seg == listOf("video_ext.php") && param("oid")?.let(VK_NUMBER::matches) == true && param("id")?.let(VK_NUMBER::matches) == true)
            }
            host in INSTAGRAM -> LinkSite.INSTAGRAM.takeIf {
                (seg.size == 2 && seg[0] in IG_KINDS && SHORTCODE.matches(seg[1])) ||
                    (seg.size == 3 && USER.matches(seg[0]) && seg[1] in IG_KINDS && SHORTCODE.matches(seg[2]))
            }
            else -> null
        }
    }
}
