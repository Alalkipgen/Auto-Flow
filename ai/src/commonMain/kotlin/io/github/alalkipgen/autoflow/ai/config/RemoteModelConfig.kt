package io.github.alalkipgen.autoflow.ai.config

import io.github.alalkipgen.autoflow.ai.AiResult
import io.github.alalkipgen.autoflow.ai.registry.defaultAiHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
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
 * M-1 (D-194 §5): the repo's `config/models.json`, so model names, prices and the Edge endpoint can be fixed without a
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
        // On-device models (F3a, D-205): their source pages, and the files from this repository's releases only.
        "github.com",
    )

    /** Where every on-device model file must come from (each one pinned by size and SHA-256 as well). */
    const val RELEASES = "https://github.com/Alalkipgen/Auto-Flow/releases/download/"

    private val json = Json { isLenient = true }
    private val keyNames = listOf("apikey", "secret", "password", "licensekey", "authorization")
    private val geminiKey = Regex("AIza[0-9A-Za-z_\\-]{30,}")

    /** Null when [text] may be used: small, parses, has text and voice models, links only to [HOSTS] (model files only to [RELEASES]), holds no key. */
    fun problem(text: String): String? {
        if (text.encodeToByteArray().size > MAX_BYTES) return "larger than ${MAX_BYTES / 1024} KB"
        val root = try { json.parseToJsonElement(text) } catch (e: IllegalArgumentException) { return "not JSON" }
        if (root !is JsonObject) return "not a JSON object"
        val config = (ModelConfig.parse(text) as? AiResult.Ok)?.value ?: return "not a models.json"
        if (config.text.candidates.isEmpty()) return "no text models"
        if (config.tts.candidates.isEmpty()) return "no voice models"
        config.onDevice.models.flatMap { it.files }.firstOrNull { !it.url.startsWith(RELEASES) || ".." in it.url }
            ?.let { return "on-device model file outside this repository's releases (${it.url})" }
        return walk(root)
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
        val host = s.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':').lowercase()
        return if (host in HOSTS) null else "link to an unknown host ($host)"
    }
}

/** One plain GET of a public file — no key, no cookie, no header of ours — or null on any failure or past [maxBytes]. */
fun interface WebGet {
    suspend fun text(url: String, maxBytes: Int): String?
}

/** [WebGet] on the app's HTTP client (CIO on desktop, OkHttp on Android). */
class KtorWebGet(private val http: Lazy<HttpClient> = lazy { defaultAiHttpClient() }) : WebGet {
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
