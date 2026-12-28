package io.github.alalkipgen.autoflow.platform.link

import com.alal.yft.core.model.media.BrowserRequestContext
import com.alal.yft.core.model.media.MediaCandidate
import com.alal.yft.core.model.media.MediaKind
import com.alal.yft.core.model.media.PageMediaRole
import com.alal.yft.detection.script.QjsSolverEngine
import com.alal.yft.detection.script.YouTubePlayerScriptRunner
import com.alal.yft.extractor.api.ExtractorHttpClient
import com.alal.yft.extractor.api.ExtractorProbeResult
import com.alal.yft.extractor.api.NoPlayerScriptRunner
import com.alal.yft.extractor.api.PlayerScriptRunner
import com.alal.yft.extractor.api.SiteExtractionFailure
import com.alal.yft.extractor.api.SiteExtractionRequest
import com.alal.yft.extractor.api.SiteExtractionResult
import com.alal.yft.extractor.api.SiteExtractor
import com.alal.yft.extractor.sites.facebook.FacebookExtractor
import com.alal.yft.extractor.sites.instagram.InstagramExtractor
import com.alal.yft.extractor.sites.tiktok.TikTokExtractor
import com.alal.yft.extractor.sites.vk.VkExtractor
import com.alal.yft.extractor.sites.youtube.YouTubeExtractor
import io.github.alalkipgen.autoflow.core.link.LinkChoice
import io.github.alalkipgen.autoflow.core.link.LinkFailure
import io.github.alalkipgen.autoflow.core.link.LinkFile
import io.github.alalkipgen.autoflow.core.link.LinkFormats
import io.github.alalkipgen.autoflow.core.link.LinkFound
import io.github.alalkipgen.autoflow.core.link.LinkLook
import io.github.alalkipgen.autoflow.core.link.LinkLookup
import io.github.alalkipgen.autoflow.core.link.LinkOffer
import io.github.alalkipgen.autoflow.core.link.LinkSite
import io.github.alalkipgen.autoflow.core.link.LinkTarget
import io.github.alalkipgen.autoflow.core.link.LinkUrls
import java.io.File
import java.net.URLDecoder

/**
 * Link import's lookup: YFT's own site adapters, signed out — no browser session, no cookie of
 * the user ([BrowserRequestContext] empty), the link sent only to its own site. YouTube's player script, when an
 * answer needs it, runs in quickjs-ng [qjs] (`QjsSolverEngine`); without it YouTube is asked only through the clients
 * that need none. A direct file link is checked with one byte for its size. The answer's files become [LinkOffer]s,
 * [LinkFormats.choose] picks the default and [LinkFormats.choices] the other qualities; a size the site does not state
 * is read from its host (one byte) for the default at lookup and for another quality when its download starts.
 */
class SiteLinkLookup(
    private val http: ExtractorHttpClient = UrlExtractorHttp(),
    /** The `qjs` program, found (or fetched) when a YouTube link first needs it; null = none here. */
    private val qjs: suspend () -> File? = { null },
    private val workDir: File = File(System.getProperty("java.io.tmpdir")),
    private val now: () -> Long = System::currentTimeMillis,
) : LinkLookup {
    private var youtube: SiteExtractor? = null
    private val sites: Map<LinkSite, SiteExtractor> = mapOf(
        LinkSite.FACEBOOK to FacebookExtractor(http),
        LinkSite.TIKTOK to TikTokExtractor(http),
        LinkSite.VK to VkExtractor(http),
        LinkSite.INSTAGRAM to InstagramExtractor(http),
    )

    /** YouTube with the player script run in `qjs`; kept once `qjs` is there, else asked again next time. */
    private suspend fun youtube(): SiteExtractor {
        youtube?.let { return it }
        val program = runCatching { qjs() }.getOrNull()
        val scripts: PlayerScriptRunner = program?.let { YouTubePlayerScriptRunner(http, QjsSolverEngine(it, workDir)) } ?: NoPlayerScriptRunner
        return YouTubeExtractor(http, scripts).also { if (program != null) youtube = it }
    }

    override suspend fun look(target: LinkTarget): LinkLook {
        if (target.site == LinkSite.DIRECT) return direct(target.url)
        val extractor = (if (target.site == LinkSite.YOUTUBE) youtube() else sites[target.site]) ?: return LinkLook.Failed(LinkFailure.NOT_A_VIDEO)
        val identity = extractor.identify(target.url) ?: return LinkLook.Failed(LinkFailure.NOT_A_VIDEO)
        val request = SiteExtractionRequest(identity, BrowserRequestContext(target.url, null, null), now())
        return when (val r = extractor.extract(request)) {
            is SiteExtractionResult.Failure -> LinkLook.Failed(failure(r.reason), r.reason.name.lowercase())
            is SiteExtractionResult.Success -> {
                val offers = r.candidates.mapNotNull { offer(it, soundInside = target.site == LinkSite.TIKTOK) }
                val all = offers.map { it.first }
                val chosen = LinkFormats.choose(all, target.height) ?: return LinkLook.Failed(LinkFailure.NO_FILE)
                val c = offers.first { it.first === chosen.offer }.second
                val sized = sized(chosen)
                val choices = LinkFormats.choices(all, chosen).map { if (it == chosen) sized else it }
                LinkLook.Found(LinkFound(target.site, title(c), statedDuration(target.site, c.durationMillis), sized, choices))
            }
        }
    }

    private suspend fun direct(url: String): LinkLook = when (val p = http.probe(url, emptyMap(), PROBE_MS)) {
        is ExtractorProbeResult.Answered -> {
            val name = runCatching { URLDecoder.decode(url.substringBefore('?').substringAfterLast('/'), "UTF-8") }.getOrNull()
            val ext = url.substringBefore('?').substringAfterLast('.').lowercase().takeIf { it in LinkUrls.FILE_EXTENSIONS } ?: "mp4"
            LinkLook.Found(LinkFound(LinkSite.DIRECT, name, null, LinkChoice(LinkOffer(LinkFile(url, bytes = p.totalBytes), null, null, ext = ext), ext)))
        }
        is ExtractorProbeResult.Refused -> LinkLook.Failed(failure(p.reason), p.statusCode?.let { "HTTP $it" } ?: p.error.orEmpty())
        ExtractorProbeResult.Unsupported -> LinkLook.Failed(LinkFailure.NETWORK)
    }

    /** The chosen files' sizes, read from their hosts when the site does not state them. */
    override suspend fun sized(choice: LinkChoice): LinkChoice {
        suspend fun size(f: LinkFile): LinkFile = if (f.bytes != null) f else
            (http.probe(f.url, f.headers, PROBE_MS) as? ExtractorProbeResult.Answered)?.totalBytes?.let { f.copy(bytes = it) } ?: f
        val o = choice.offer
        return choice.copy(offer = o.copy(picture = size(o.picture), sound = o.sound?.let { size(it) }))
    }

    companion object {
        private const val PROBE_MS = 10_000L

        /**
         * A candidate as an offer (null for a stream list (HLS or DASH), a preview, an ad, DRM or sound alone). The height is the
         * picture's shorter side, so a portrait 720×1280 file counts as 720p. [soundInside]: the site's whole files
         * carry sound though only the picture codec is named (TikTok); the merge check still asks for a sound track.
         */
        internal fun offer(c: MediaCandidate, soundInside: Boolean = false): Pair<LinkOffer, MediaCandidate>? {
            if (c.kind == MediaKind.HLS || c.kind == MediaKind.DASH || c.kind == MediaKind.UNKNOWN || c.pageRole == PageMediaRole.PREVIEW || c.adSign != null || c.drmHint == true) return null
            if (c.mimeType?.startsWith("audio/") == true) return null
            val headers = c.requestContext.replayHeaders()
            val videoCodec = c.codecs.firstOrNull { LinkFormats.audio(it) == null }
            val companion = c.audioCompanion
            val offer = if (companion != null) {
                val pictureBytes = c.contentLengthBytes?.let { all -> companion.contentLengthBytes?.let { all - it } }?.takeIf { it > 0 }
                LinkOffer(
                    picture = LinkFile(c.mediaUrl, headers, pictureBytes), height = shortSide(c), videoCodec = videoCodec,
                    sound = LinkFile(companion.mediaUrl, companion.requestContext.replayHeaders(), companion.contentLengthBytes),
                    audioCodec = companion.codecs.firstOrNull(), bitrate = c.bitrateBitsPerSecond,
                )
            } else {
                // A whole file that names its codecs must name a sound one; one that names none is taken as whole.
                if (!soundInside && c.codecs.isNotEmpty() && c.codecs.none { LinkFormats.audio(it) != null }) return null
                val ext = when {
                    c.mimeType?.contains("webm") == true -> "webm"
                    c.mimeType?.contains("matroska") == true -> "mkv"
                    else -> "mp4"
                }
                LinkOffer(LinkFile(c.mediaUrl, headers, c.contentLengthBytes), shortSide(c), videoCodec, ext = ext, bitrate = c.bitrateBitsPerSecond)
            }
            return offer to c
        }

        private fun shortSide(c: MediaCandidate): Int? = listOfNotNull(c.width, c.height).filter { it > 0 }.minOrNull()

        /**
         * The stated length for the merge check. VK states whole seconds, rounded down (a 35.0 s file says 34), so half
         * a second is added to put the check's ±1 s around the real length.
         */
        internal fun statedDuration(site: LinkSite, millis: Long?): Long? =
            millis?.takeIf { it > 0 }?.let { if (site == LinkSite.VK) it + 500 else it }

        /** The site's title without a quality label the adapter may add after ` · `. */
        private fun title(c: MediaCandidate): String? = c.title?.substringBefore(" · ")?.trim()?.take(200)
            ?.takeIf { it.isNotEmpty() && !VIEW_COUNT.matches(it) }

        /** Facebook sometimes gives a post's view count as its title ("621K views"): no title then. */
        private val VIEW_COUNT = Regex("""[\d.,]+\s*[KMB]?\s+(views|plays)""", RegexOption.IGNORE_CASE)

        internal fun failure(reason: SiteExtractionFailure): LinkFailure = when (reason) {
            SiteExtractionFailure.PRIVATE_OR_UNAVAILABLE -> LinkFailure.PRIVATE
            SiteExtractionFailure.LOGIN_REQUIRED, SiteExtractionFailure.BOT_CHECK -> LinkFailure.SIGN_IN
            SiteExtractionFailure.GEO_RESTRICTED -> LinkFailure.REGION
            SiteExtractionFailure.NO_MEDIA_FOUND, SiteExtractionFailure.DRM_PROTECTED -> LinkFailure.NO_FILE
            SiteExtractionFailure.NETWORK, SiteExtractionFailure.RATE_LIMITED, SiteExtractionFailure.HTTP_STATUS -> LinkFailure.NETWORK
            SiteExtractionFailure.UNSUPPORTED_URL, SiteExtractionFailure.ADAPTER_DISABLED -> LinkFailure.NOT_A_VIDEO
            SiteExtractionFailure.RESPONSE_CHANGED, SiteExtractionFailure.MALFORMED_RESPONSE, SiteExtractionFailure.RESPONSE_TOO_LARGE,
            SiteExtractionFailure.PLAYER_SCRIPT_REQUIRED, SiteExtractionFailure.EXPIRED_LINK -> LinkFailure.CHANGED
        }
    }
}
