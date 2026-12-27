package app.pdfreader.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

internal class HttpResponse(val code: Int, val body: String)

/**
 * A blocking HttpURLConnection cannot be interrupted by coroutine cancellation by itself, so a request that hangs
 * would keep the pipeline "locked" even after the user cancels or the timeout fires. The guard coroutine below closes
 * the connection the moment the surrounding coroutine is cancelled, which makes the blocked read fail immediately.
 */
internal suspend fun postJson(url: String, headers: Map<String, String>, body: String): HttpResponse =
    withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        val guard = launch { try { awaitCancellation() } finally { try { c.disconnect() } catch (ignored: Exception) {} } }
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 30_000
            c.readTimeout = 120_000
            c.doOutput = true
            c.instanceFollowRedirects = true
            c.useCaches = false
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("User-Agent", "MindPage/1.0 (Android)")
            c.setRequestProperty("Connection", "close")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { out ->
                out.write(body.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else (c.errorStream ?: c.inputStream)
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            HttpResponse(code, text)
        } finally {
            guard.cancel()
            try { c.disconnect() } catch (ignored: Exception) {}
        }
    }


internal suspend fun getJson(url: String, headers: Map<String, String> = emptyMap()): HttpResponse =
    withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        val guard = launch { try { awaitCancellation() } finally { try { c.disconnect() } catch (_: Exception) {} } }
        try {
            c.requestMethod = "GET"
            c.connectTimeout = 30_000
            c.readTimeout = 60_000
            c.instanceFollowRedirects = true
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("User-Agent", "MindPage/1.0 (Android)")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else (c.errorStream ?: c.inputStream)
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            HttpResponse(code, text)
        } finally {
            guard.cancel()
            try { c.disconnect() } catch (_: Exception) {}
        }
    }

/** Turns every network/parse exception into a typed failure so nothing can crash the app. */
internal suspend fun guarded(block: suspend () -> AiResult): AiResult = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: SocketTimeoutException) {
    AiResult.Fail(FailKind.TIMEOUT, "timeout (عدم دریافت پاسخ در زمان مقرر)")
} catch (e: IOException) {
    val msg = e.message?.lowercase().orEmpty()
    if (msg.contains("closed") || msg.contains("reset") || msg.contains("timeout") || msg.contains("broken pipe")) {
        AiResult.Fail(FailKind.TIMEOUT, "timeout or socket reset: ${e.message}")
    } else {
        AiResult.Fail(FailKind.NETWORK, e.message ?: "network")
    }
} catch (e: JSONException) {
    AiResult.Fail(FailKind.BAD_REQUEST, "bad response format")
} catch (e: Exception) {
    AiResult.Fail(FailKind.NETWORK, e.message ?: "error")
}

private val retryRegex = Regex("\"retryDelay\"\\s*:\\s*\"(\\d+(?:\\.\\d+)?)s\"")

/** True when the body looks like an HTML page (proxy/block/captive portal), not a JSON API error. */
internal fun looksLikeHtml(body: String): Boolean {
    val head = body.trimStart().take(200).lowercase()
    return head.startsWith("<!doctype") || head.startsWith("<html") ||
        "<html" in head || "<head" in head || "text/html" in head
}

/**
 * Some networks/proxies strip the x-goog-api-key header; sending the same request again with the key in the URL fixes
 * that. It is only worth a second request for an HTML interstitial or an auth refusal. For 429 / 5xx / 400 / 404 /
 * empty or blocked answers the second request used to be sent as well: it doubled the calls (and every successful
 * but empty/blocked generation was paid twice) without any chance of a different answer.
 */
internal fun shouldRetryWithQueryKey(code: Int, body: String): Boolean =
    looksLikeHtml(body) || code == 0 || code == 401 || code == 403

private val quotaIdRegex = Regex("\"quotaId\"\\s*:\\s*\"([^\"]+)\"")
private val limitRegex = Regex("limit:\\s*(\\d+)")
private val retryInRegex = Regex("\"retryDelay\"\\s*:\\s*\"([^\"]+)\"")

/** The few facts of a 429 that matter (which quota, what limit, when to retry), kept short and placed first. */
internal fun quotaInfo(body: String): String {
    val parts = ArrayList<String>()
    quotaIdRegex.find(body)?.groupValues?.get(1)?.let { parts += "quotaId=$it" }
    limitRegex.find(body)?.groupValues?.get(1)?.let { parts += "limit=$it" }
    retryInRegex.find(body)?.groupValues?.get(1)?.let { parts += "retry=$it" }
    return if (parts.isEmpty()) "" else "[" + parts.joinToString(" ") + "]"
}

/** Uses ONLY what the provider reported; nothing is guessed locally. */
internal fun classifyError(code: Int, body: String): AiResult.Fail {
    val lower = body.lowercase()
    val squashed = lower.replace("_", "").replace(" ", "")
    // Never treat an HTML interstitial as an invalid API key — that permanently disables the key.
    if (looksLikeHtml(body)) {
        return AiResult.Fail(
            FailKind.NETWORK,
            "پاسخ HTML به‌جای API دریافت شد (احتمال مسدود بودن generativelanguage.googleapis.com یا مشکل پروکسی/VPN). کد HTTP: $code",
        )
    }
    val info = if (code == 429) quotaInfo(body) else ""
    val detail = if (info.isEmpty()) body.take(300) else info + " " + body.take(300)
    val keyMention = "api key not valid" in lower || "api_key_invalid" in lower ||
        "invalid api key" in lower || "api key invalid" in lower ||
        ("permission denied" in lower && "api key" in lower)
    return when {
        code == 402 -> AiResult.Fail(FailKind.DAILY_QUOTA, detail)
        code == 429 -> {
            val credits = "insufficient_quota" in lower || "insufficient balance" in lower ||
                "insufficient credit" in lower || "credit balance" in lower
            // A body that names a per-minute quota is a short rate limit even if the word "daily" appears elsewhere.
            val daily = credits || "perday" in squashed || ("daily" in lower && "perminute" !in squashed)
            if (daily) AiResult.Fail(FailKind.DAILY_QUOTA, detail)
            else AiResult.Fail(
                FailKind.RATE_LIMIT, detail,
                retryRegex.find(body)?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 1000).toLong() },
            )
        }
        // 401 is almost always a bad key. 403 is often "API not enabled" / region / billing —
        // only mark INVALID when the body explicitly says the key itself is invalid.
        code == 401 -> AiResult.Fail(FailKind.INVALID_KEY, detail)
        code == 403 && keyMention -> AiResult.Fail(FailKind.INVALID_KEY, detail)
        code == 403 -> AiResult.Fail(
            FailKind.NETWORK,
            "دسترسی رد شد (403). کلید ممکن است درست باشد ولی API غیرفعال، محدودیت منطقه، یا مشکل شبکه باشد. ${detail.take(160)}",
        )
        code == 400 && keyMention -> AiResult.Fail(FailKind.INVALID_KEY, detail)
        code == 404 -> AiResult.Fail(FailKind.MODEL_UNAVAILABLE, detail)
        code == 408 -> AiResult.Fail(FailKind.TIMEOUT, detail)
        code >= 500 -> AiResult.Fail(FailKind.SERVER, detail)
        else -> AiResult.Fail(FailKind.BAD_REQUEST, detail)
    }
}

/** Reads a server-sent-events style response line by line so text can be shown while it is generated. */
internal suspend fun postStream(
    url: String,
    headers: Map<String, String>,
    body: String,
    onLine: (String) -> Unit,
): HttpResponse = withContext(Dispatchers.IO) {
    val c = URL(url).openConnection() as HttpURLConnection
    val guard = launch { try { awaitCancellation() } finally { try { c.disconnect() } catch (ignored: Exception) {} } }
    try {
        c.requestMethod = "POST"
        c.connectTimeout = 15_000
        c.readTimeout = 45_000 // first-byte budget; then extended below
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = c.responseCode
        if (code !in 200..299) {
            val t = c.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            return@withContext HttpResponse(code, t)
        }
        var firstTokenReceived = false
        c.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.forEach { line ->
                if (!firstTokenReceived && line.isNotBlank()) {
                    firstTokenReceived = true
                    c.readTimeout = 45_000
                }
                onLine(line)
            }
        }
        HttpResponse(code, "")
    } finally {
        guard.cancel()
        try { c.disconnect() } catch (ignored: Exception) {}
    }
}
