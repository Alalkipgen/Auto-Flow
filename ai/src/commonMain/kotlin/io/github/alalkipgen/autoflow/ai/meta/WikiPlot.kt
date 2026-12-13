package io.github.alalkipgen.autoflow.ai.meta

import io.github.alalkipgen.autoflow.ai.registry.defaultAiHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Plot from Wikipedia: the Story summary's **Find plot**. [search] asks English Wikipedia's search for a title (and its
 * year) and offers up to [MAX_CANDIDATES] articles (title and short description, disambiguation pages left out); the
 * owner picks one and [plot] reads that article's plain text and keeps its first section named in [PLOT_HEADINGS],
 * trimmed to about [MAX_CHARS] characters. Never automatic, no key, nothing signed in: two plain GETs to the public API
 * with an Auto Flow User-Agent naming the repository (Wikimedia's API policy). The text is CC BY-SA 4.0, so
 * [Plot.summary] ends with the source and the article's link.
 */
class WikiPlot(private val get: WikiGet) {
    /** A search result: the article [title], its short [description] (may be empty) and its [url]. */
    data class Candidate(val title: String, val description: String, val url: String)

    /** The plot of article [title] at [url]: the section [heading]'s plain [text] (trimmed). */
    data class Plot(val title: String, val url: String, val heading: String, val text: String) {
        /** What goes into the summary: the plot, then the source line with the article's link. */
        val summary: String get() = "$text\n\n$SOURCE $url"
    }

    /** An answer: [Found], [None] (Wikipedia answered with nothing to use) or [Failed] (no answer). */
    sealed interface Answer<out T> {
        data class Found<T>(val value: T) : Answer<T>
        data object None : Answer<Nothing>
        data object Failed : Answer<Nothing>
    }

    /** Up to [MAX_CANDIDATES] articles for [title] (and [year]) in search order. */
    suspend fun search(title: String, year: Int? = null): Answer<List<Candidate>> {
        val q = query(title, year) ?: return Answer.None
        val body = get.text(searchUrl(q)) ?: return Answer.Failed
        val found = candidates(body) ?: return Answer.Failed
        return if (found.isEmpty()) Answer.None else Answer.Found(found)
    }

    /** The plot section of article [title]; [Answer.None] when it has none. */
    suspend fun plot(title: String): Answer<Plot> {
        val body = get.text(extractUrl(title)) ?: return Answer.Failed
        return when (val p = parsePlot(body)) {
            null -> if (isAnswer(body)) Answer.None else Answer.Failed
            else -> Answer.Found(p)
        }
    }

    companion object {
        const val API = "https://en.wikipedia.org/w/api.php"
        const val MAX_CANDIDATES = 5
        /** About this many characters of plot are kept, cut after a sentence. */
        const val MAX_CHARS = 3_000
        /** The headings a plot section has on English Wikipedia, any of them, the first one in the article wins. */
        val PLOT_HEADINGS = listOf("Plot", "Plot summary", "Synopsis", "Premise", "Storyline")
        const val SOURCE = "Source: Wikipedia (CC BY-SA 4.0)"
        /** Wikimedia asks every client to name itself and a way to reach its makers. */
        const val USER_AGENT = "AutoFlow (https://github.com/Alalkipgen/Auto-Flow)"

        private val json = Json { ignoreUnknownKeys = true }
        private val HEADING = Regex("^(={2,6})\\s*(.*?)\\s*\\1\\s*$")

        /** The search text: the title, then the year when there is one; null for a blank title. */
        fun query(title: String, year: Int?): String? {
            val t = title.trim().replace(Regex("\\s+"), " ").takeIf { it.isNotEmpty() } ?: return null
            return if (year != null && year in 1870..2200) "$t $year" else t
        }

        fun searchUrl(query: String): String = API + "?action=query&format=json&formatversion=2&generator=search" +
            "&gsrnamespace=0&gsrlimit=${MAX_CANDIDATES + 3}&gsrsearch=${encode(query)}" +
            "&prop=description%7Cpageprops%7Cinfo&ppprop=disambiguation&inprop=url"

        fun extractUrl(title: String): String = API + "?action=query&format=json&formatversion=2&redirects=1" +
            "&prop=extracts%7Cinfo&explaintext=1&exsectionformat=wiki&inprop=url&titles=${encode(title)}"

        /** The candidates in a search answer, in search order; null when [body] is not one. */
        fun candidates(body: String): List<Candidate>? {
            val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
            if (root["error"] != null) return null
            val pages = ((root["query"] as? JsonObject)?.get("pages") as? JsonArray) ?: return emptyList()
            return pages.mapNotNull { it as? JsonObject }
                .filter { (it["pageprops"] as? JsonObject)?.containsKey("disambiguation") != true }
                .sortedBy { (it["index"] as? JsonPrimitive)?.intOrNull ?: Int.MAX_VALUE }
                .mapNotNull { p ->
                    val title = p.str("title") ?: return@mapNotNull null
                    Candidate(title, p.str("description").orEmpty(), p.str("fullurl") ?: articleUrl(title))
                }
                .take(MAX_CANDIDATES)
        }

        /** The plot in an extract answer; null without a page, an extract or a plot section. */
        fun parsePlot(body: String): Plot? {
            val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
            val page = ((root["query"] as? JsonObject)?.get("pages") as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
            if ((page["missing"] as? JsonPrimitive)?.booleanOrNull == true) return null
            val title = page.str("title") ?: return null
            val (heading, text) = section(page.str("extract") ?: return null) ?: return null
            return Plot(title, page.str("fullurl") ?: articleUrl(title), heading, trim(text))
        }

        /**
         * The first section of [extract] (plain text, `== Heading ==` lines) named in [PLOT_HEADINGS], with its
         * sub-sections' text (their headings left out); null when there is none or it is empty.
         */
        fun section(extract: String): Pair<String, String>? {
            val lines = extract.lines()
            var at = -1
            var level = 0
            var name = ""
            for ((i, line) in lines.withIndex()) {
                val m = HEADING.matchEntire(line.trim()) ?: continue
                val n = m.groupValues[2]
                if (PLOT_HEADINGS.any { it.equals(n, ignoreCase = true) }) { at = i; level = m.groupValues[1].length; name = n; break }
            }
            if (at < 0) return null
            val body = mutableListOf<String>()
            for (line in lines.drop(at + 1)) {
                val m = HEADING.matchEntire(line.trim())
                if (m != null) { if (m.groupValues[1].length <= level) break else continue }
                body += line.trim()
            }
            val text = body.joinToString("\n").replace(Regex("\n{2,}"), "\n").trim()
            return if (text.isEmpty()) null else name to text
        }

        /** [text] cut to about [MAX_CHARS]: after the last sentence that ends within it, else at a space with "…". */
        fun trim(text: String, max: Int = MAX_CHARS): String {
            if (text.length <= max) return text
            val head = text.take(max)
            val end = Regex("[.!?][\"”’)]?(?=\\s|$)").findAll(head).lastOrNull()?.range?.last
            if (end != null && end >= max / 2) return head.take(end + 1).trim()
            val space = head.lastIndexOf(' ').takeIf { it >= max / 2 } ?: max
            return head.take(space).trim() + "…"
        }

        fun articleUrl(title: String): String = "https://en.wikipedia.org/wiki/" + encode(title.replace(' ', '_'), keep = "_()',:!-.~*")

        /** Whether [body] is an API answer (not an error or a page in its place). */
        private fun isAnswer(body: String): Boolean =
            runCatching { (json.parseToJsonElement(body) as? JsonObject)?.let { it["error"] == null && it["query"] != null } }.getOrNull() == true

        /** UTF-8 percent-encoding of everything but letters, digits and [keep]. */
        fun encode(s: String, keep: String = "-_.~"): String = buildString {
            for (b in s.encodeToByteArray()) {
                val c = (b.toInt() and 0xff).toChar()
                if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || (c.code < 0x80 && c in keep)) append(c)
                else append('%').append(HEX[(b.toInt() shr 4) and 0xf]).append(HEX[b.toInt() and 0xf])
            }
        }

        private const val HEX = "0123456789ABCDEF"

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}

/** A plain GET of a Wikipedia API URL: the body, or null when there is no answer (no connection, not 200, too big). */
fun interface WikiGet {
    suspend fun text(url: String): String?
}

/** [WikiGet] on the app's HTTP client (CIO on desktop, OkHttp on Android), with [userAgent] and no cookie or key. */
class KtorWikiGet(
    private val userAgent: String = WikiPlot.USER_AGENT,
    private val http: Lazy<HttpClient> = lazy { defaultAiHttpClient(redirects = true) },
    private val maxBytes: Int = 4_000_000,
) : WikiGet {
    override suspend fun text(url: String): String? = try {
        http.value.prepareGet(url) {
            header("User-Agent", userAgent)
            header("Api-User-Agent", userAgent)
        }.execute { r ->
            if (r.status.value != 200 || (r.contentLength() ?: 0L) > maxBytes) return@execute null
            val bytes = r.bodyAsChannel().readRemaining(maxBytes + 1L).readByteArray()
            bytes.takeIf { it.size <= maxBytes }?.decodeToString()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}
