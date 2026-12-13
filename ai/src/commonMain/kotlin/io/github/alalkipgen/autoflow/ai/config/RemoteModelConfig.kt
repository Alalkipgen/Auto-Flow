package io.github.alalkipgen.autoflow.ai.config

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.registry.defaultAiHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.contentLength
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The repo's `config/models.json`, so model names, prices and the Edge endpoint can be fixed without a
 * new APK / EXE. A downloaded file is used only when [problem] finds nothing wrong with it; it never carries a key.
 */
object RemoteModelConfig {
    const val URL = "https://raw.githubusercontent.com/Alalkipgen/Auto-Flow/main/config/models.json"
    const val MAX_BYTES = 256 * 1024
    const val CHECK_EVERY_MS = 24L * 60 * 60 * 1000

    /** Every link in the file must point here, over https / wss: the hosts the shipped file already uses. */
    val HOSTS = setOf(
        "generativelanguage.googleapis.com", "aistudio.google.com", "ai.google.dev", "labs.google",
        "ai.chatboxai.app", "chatboxai.app", "speech.platform.bing.com",
        // On-device models: their source pages (GitHub, Hugging Face), and the files from this repository's releases only.
        "github.com", "huggingface.co",
    )

    /** The only host the Chatbox AI license key is sent to (`chatbox.baseUrl`). */
    const val CHATBOX_HOST = "ai.chatboxai.app"

    /** The only host the Edge voices' token is sent to (`tts.edge.endpoint`). */
    const val EDGE_HOST = "speech.platform.bing.com"

    /** Where every on-device model file must come from (each one pinned by size and SHA-256 as well). */
    const val RELEASES = "https://github.com/Alalkipgen/Auto-Flow/releases/download/"

    /** Where every on-device model file's `mirror` must be: the Model mirror's own release, a separate repository. */
    const val MIRROR = "https://github.com/Alalkipgen/autoflow-models/releases/download/"

    private val json = Json { isLenient = true }
    private val keyNames = listOf("apikey", "secret", "password", "licensekey", "authorization")
    private val geminiKey = Regex("AIza[0-9A-Za-z_\\-]{30,}")

    /**
     * Null when [text] may be used: small, parses, has text and voice models, links only to [HOSTS] (model files only to
     * [RELEASES], the Chatbox AI and Edge endpoints only to [CHATBOX_HOST] / [EDGE_HOST]), holds no key.
     */
    fun problem(text: String): String? {
        if (text.encodeToByteArray().size > MAX_BYTES) return "larger than ${MAX_BYTES / 1024} KB"
        val root = try { json.parseToJsonElement(text) } catch (e: IllegalArgumentException) { return "not JSON" }
        if (root !is JsonObject) return "not a JSON object"
        val config = (ModelConfig.parse(text) as? AiResult.Ok)?.value ?: return "not a models.json"
        if (config.text.candidates.isEmpty()) return "no text models"
        if (config.tts.candidates.isEmpty()) return "no voice models"
        config.onDevice.models.flatMap { it.files }.firstOrNull { !it.url.startsWith(RELEASES) || ".." in it.url }
            ?.let { return "on-device model file outside this repository's releases (${it.url})" }
        config.onDevice.models.flatMap { it.files }.mapNotNull { it.mirror }.firstOrNull { !it.startsWith(MIRROR) || ".." in it }
            ?.let { return "on-device model mirror outside the Model mirror's releases ($it)" }
        walk(root)?.let { return it }
        return pinned("chatbox.baseUrl", config.chatbox.baseUrl, CHATBOX_HOST) ?: pinned("tts.edge.endpoint", config.tts.edge.endpoint, EDGE_HOST)
    }

    /** A key or token goes with every request to [field]: another known host (a page, GitHub) is still refused. */
    private fun pinned(field: String, url: String, host: String): String? =
        if (url.isBlank() || host(url) == host) null else "$field must point to $host"

    /**
     * The host a request to [s] really goes to, read by the HTTP client's own parser (`io.ktor.http.Url`), or null when
     * the link is not one plain https / wss address: a user name or password before the host (`host:443@evil`), another
     * port, a backslash, a space or a control character. A cut-at-the-first-`/` reading said `ai.chatboxai.app` for
     * `https://ai.chatboxai.app:443@evil.example/`, where the client sends to `evil.example`.
     */
    internal fun host(s: String): String? {
        if (s.any { it == '@' || it == '\\' || it.isWhitespace() || it.isISOControl() }) return null
        val url = try { Url(s) } catch (e: Exception) { return null }
        if (url.protocol != URLProtocol.HTTPS && url.protocol != URLProtocol.WSS) return null
        if (url.user != null || url.password != null || url.port != url.protocol.defaultPort) return null
        if (!s.substringAfter("://").startsWith(url.host, ignoreCase = true)) return null
        return url.host.lowercase().takeIf { it.isNotEmpty() && !it.endsWith('.') && it.all { c -> c.isLetterOrDigit() || c == '.' || c == '-' } }
    }

    private fun walk(e: JsonElement): String? = when (e) {
        is JsonObject -> e.entries.firstNotNullOfOrNull { (k, v) ->
            if (keyNames.any { it in k.lowercase().filter(Char::isLetter) }) "holds a key field ($k)" else walk(v)
        }
        is JsonArray -> e.firstNotNullOfOrNull(::walk)
        is JsonPrimitive -> if (e.isString) value(e.content) else null
    }

    private fun value(s: String): String? {
        if (geminiKey.containsMatchIn(s)) return "holds a key"
        val scheme = s.substringBefore("://", "").lowercase()
        if (scheme !in setOf("http", "https", "ws", "wss")) return null
        if (scheme == "http" || scheme == "ws") return "insecure link $s"
        val host = host(s) ?: return "link that is not one plain address ($s)"
        return if (host in HOSTS) null else "link to an unknown host ($host)"
    }
}

/** One plain GET of a public file — no key, no cookie, no header of ours — or null on any failure or past [maxBytes]. */
fun interface WebGet {
    suspend fun text(url: String, maxBytes: Int): String?
}

/** [WebGet] on the app's HTTP client (CIO on desktop, OkHttp on Android). */
class KtorWebGet(private val http: Lazy<HttpClient> = lazy { defaultAiHttpClient(redirects = true) }) : WebGet {
    override suspend fun text(url: String, maxBytes: Int): String? = try {
        http.value.prepareGet(url).execute { r ->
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
