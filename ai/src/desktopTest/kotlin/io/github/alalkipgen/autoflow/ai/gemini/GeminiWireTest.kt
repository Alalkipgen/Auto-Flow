package io.github.alalkipgen.autoflow.ai.gemini

import io.github.alalkipgen.autoflow.ai.AiCodes
import io.github.alalkipgen.autoflow.ai.retry.Attempt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.serialization.json.JsonArray

class GeminiWireTest {
    private fun ok(text: String, extra: String = "") =
        """{"candidates":[{"content":{"parts":[$extra{"text":${kotlinx.serialization.json.JsonPrimitive(text)}}]},"finishReason":"STOP"}]}"""

    @Test
    fun thoughtPartsAreSkippedAndArraysAccepted() {
        val r = GeminiWire.classify(200, ok("""[{"shot":1}]""", extra = """{"text":"thinking…","thought":true},"""))
        assertIs<JsonArray>(assertIs<Attempt.Success<*>>(r).value)
    }

    @Test
    fun brokenOrBlockedAnswers() {
        assertEquals("invalid_json", assertIs<Attempt.Transient>(GeminiWire.classify(200, ok("{\"a\":"))).code)
        assertEquals("invalid_response", assertIs<Attempt.Transient>(GeminiWire.classify(200, "<html>")).code)
        assertEquals("blocked", assertIs<Attempt.Fatal>(GeminiWire.classify(200, """{"promptFeedback":{"blockReason":"SAFETY"}}""")).code)
        val safety = """{"candidates":[{"content":{"parts":[]},"finishReason":"SAFETY"}]}"""
        assertEquals("blocked", assertIs<Attempt.Fatal>(GeminiWire.classify(200, safety)).code)
    }

    @Test
    fun anAnswerCutOffAtTheOutputLimitIsFatalNotRetried() {
        // Retrying a MAX_TOKENS answer only repeats the same cost; the caller splits the request instead.
        val cut = """{"candidates":[{"content":{"parts":[{"text":"{\"segments\":[{\"scene\":1,"}]},"finishReason":"MAX_TOKENS"}]}"""
        assertEquals(AiCodes.OUTPUT_TRUNCATED, assertIs<Attempt.Fatal>(GeminiWire.classify(200, cut)).code)
        val thoughtOnly = """{"candidates":[{"content":{"parts":[{"text":"…","thought":true}]},"finishReason":"MAX_TOKENS"}]}"""
        assertEquals(AiCodes.OUTPUT_TRUNCATED, assertIs<Attempt.Fatal>(GeminiWire.classify(200, thoughtOnly)).code)
        // Complete JSON that happens to end at the limit is still used.
        val whole = """{"candidates":[{"content":{"parts":[{"text":"{\"a\":1}"}]},"finishReason":"MAX_TOKENS"}],""" +
            """"usageMetadata":{"promptTokenCount":10,"candidatesTokenCount":5,"thoughtsTokenCount":7}}"""
        val ok = assertIs<Attempt.Success<*>>(GeminiWire.classify(200, whole))
        assertEquals(Triple(10, 5, 7), Triple(ok.promptTokens, ok.outputTokens, ok.thoughtTokens))
    }

    @Test
    fun thePartReadFromTheImplicitCacheIsKept() {
        // CachedContentTokenCount is part of promptTokenCount; absent = null (nothing cached).
        val body = """{"candidates":[{"content":{"parts":[{"text":"{\"a\":1}"}]},"finishReason":"STOP"}],""" +
            """"usageMetadata":{"promptTokenCount":3000,"cachedContentTokenCount":2048,"candidatesTokenCount":5}}"""
        assertEquals(2048, assertIs<Attempt.Success<*>>(GeminiWire.classify(200, body)).cachedTokens)
        val none = body.replace("\"cachedContentTokenCount\":2048,", "")
        assertEquals(null, assertIs<Attempt.Success<*>>(GeminiWire.classify(200, none)).cachedTokens)
    }

    @Test
    fun errorStatusesWithoutBody() {
        assertEquals("http_500", assertIs<Attempt.Transient>(GeminiWire.classify(500, "")).code)
        assertEquals(null, assertIs<Attempt.Limited>(GeminiWire.classify(429, "")).retryAfterMs)
        assertEquals("permission_denied", assertIs<Attempt.Fatal>(GeminiWire.classify(403, "{}")).code)
        assertEquals("http_418", assertIs<Attempt.Fatal>(GeminiWire.classify(418, "{}")).code)
    }

    /** Gemini keys: the quota a 429 names says per-minute or daily; one that names none is per-minute. */
    @Test
    fun a400ForASettingTheModelDoesNotTakeIsUnavailableOthersAreFatal() {
        fun e(message: String) = """{"error":{"code":400,"message":"$message","status":"INVALID_ARGUMENT"}}"""
        listOf(
            "Thinking level is not supported for this model.",
            "thinking_budget is only supported for Gemini 2.5 series models.",
            "Thinking is not enabled for models/gemini-2.0-flash",
            "This model does not support thinking_level.",
            "media_resolution is not supported for this model.",
        ).forEach { assertEquals("model_unavailable", assertIs<Attempt.Unavailable>(GeminiWire.classify(400, e(it))).code, it) }
        listOf(
            "Invalid JSON payload received. Unknown name foo: Cannot find field.",
            "Request contains an invalid argument.",
            "The input token count exceeds the maximum number of tokens allowed.",
        ).forEach { assertEquals("bad_request", assertIs<Attempt.Fatal>(GeminiWire.classify(400, e(it))).code, it) }
    }

    @Test
    fun aNegativeRetryDelayIsNoWait() {
        val error = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"details":[{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"-5s"}]}""",
        ) as kotlinx.serialization.json.JsonObject
        assertEquals(0L, GeminiWire.retryDelayMs(error))
    }

    @Test
    fun a429SaysFromItsQuotaWhetherTheLimitIsDaily() {
        fun quota(id: String) = """{"error":{"code":429,"message":"You exceeded your current quota","details":[
            {"@type":"type.googleapis.com/google.rpc.QuotaFailure","violations":[{"quotaMetric":"generativelanguage.googleapis.com/generate_content_free_tier_requests","quotaId":"$id","quotaValue":"250"}]},
            {"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"37s"}]}}"""
        val day = assertIs<Attempt.Limited>(GeminiWire.classify(429, quota("GenerateRequestsPerDayPerProjectPerModel-FreeTier")))
        assertEquals(true, day.daily)
        val minute = assertIs<Attempt.Limited>(GeminiWire.classify(429, quota("GenerateRequestsPerMinutePerProjectPerModel-FreeTier")))
        assertEquals(false, minute.daily)
        assertEquals(37_000L, minute.retryAfterMs)
        assertEquals(false, assertIs<Attempt.Limited>(GeminiWire.classify(429, """{"error":{"code":429,"message":"Busy"}}""")).daily)
        // `limit: 0` stays what it was: no free quota for this model on this key.
        assertEquals("no_free_quota", assertIs<Attempt.Unavailable>(GeminiWire.classify(429,
            """{"error":{"code":429,"message":"Quota exceeded for metric: x, limit: 0, model: m"}}""")).code)
    }
}
