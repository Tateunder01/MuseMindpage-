package app.pdfreader.ai

enum class Capability { TEXT, VISION, TTS }

enum class KeyStatus { ACTIVE, RATE_LIMITED, DAILY_QUOTA_EXCEEDED, INVALID, TEMPORARILY_UNAVAILABLE, DISABLED }

enum class FailKind { RATE_LIMIT, DAILY_QUOTA, INVALID_KEY, NETWORK, TIMEOUT, SERVER, BAD_REQUEST, MODEL_UNAVAILABLE, BLOCKED, EMPTY }

enum class AiTask { EXTRACT, TRANSLATE, EXPLAIN, SUMMARIZE, TTS, HIGHLIGHT }

class AiRequest(
    val prompt: String,
    val system: String? = null,
    val imageJpeg: ByteArray? = null,
    val task: AiTask = AiTask.EXTRACT,
    val maxOutputTokens: Int? = null,
)

sealed interface AiResult {
    class Ok(
        val text: String,
        val audio: ByteArray? = null,
        val promptTokens: Int = 0,
        val candidatesTokens: Int = 0,
        val thoughtsTokens: Int = 0,
    ) : AiResult

    class Fail(val kind: FailKind, val detail: String, val retryAfterMs: Long? = null) : AiResult
}

/** Generic provider contract. Router and UI never know which concrete provider is used. */
interface AiProvider {
    suspend fun generate(
        baseUrl: String,
        model: String,
        apiKey: String,
        req: AiRequest,
        onPartial: ((String) -> Unit)? = null,
    ): AiResult

    /** Text-to-speech. Providers without TTS simply inherit this "not supported" answer. */
    suspend fun synthesize(
        baseUrl: String,
        model: String,
        apiKey: String,
        text: String,
        voice: String,
        style: String = "",
    ): AiResult = AiResult.Fail(FailKind.BAD_REQUEST, "این provider تبدیل متن به صدا را پشتیبانی نمی‌کند")
}

data class Lang(val code: String, val label: String, val english: String)

object Languages {
    val all = listOf(
        Lang("auto", "تشخیص خودکار", "auto-detected language"),
        Lang("en", "English", "English"),
        Lang("fa", "فارسی", "Persian"),
        Lang("ar", "العربية", "Arabic"),
        Lang("de", "Deutsch", "German"),
        Lang("fr", "Français", "French"),
        Lang("tr", "Türkçe", "Turkish"),
        Lang("ru", "Русский", "Russian"),
        Lang("es", "Español", "Spanish"),
        Lang("it", "Italiano", "Italian"),
        Lang("zh", "中文", "Chinese"),
    )

    val targets = all.filter { it.code != "auto" }

    fun byCode(c: String): Lang = all.firstOrNull { it.code == c } ?: all.first { it.code == "en" }
}

object ProviderTypes {
    const val GEMINI = "GEMINI"
    const val OPENAI = "OPENAI"

    fun defaultBaseUrl(type: String) =
        if (type == GEMINI) "https://generativelanguage.googleapis.com" else "https://api.openai.com/v1"

    fun label(type: String) = if (type == GEMINI) "Gemini" else "سازگار با OpenAI"
}

/**
 * Centrally configured model hierarchies with explicit priority order.
 *
 * Section 4 (TTS Priority):
 * 1. "gemini-3.8-flash-lite-tts"
 * 2. "gemini-3.8-flash-tts"
 * 3. "gemini-2.5-flash-preview-tts"
 * 4. "gemini-3.1-flash-tts-preview"
 * 5. "gemini-2.5-pro-preview-tts"
 *
 * Section 5 (Text Priority):
 * 1. "gemini-2.5-flash-lite" (if supported)
 * 2. "gemini-3.1-flash-lite"
 * 3. "gemini-3.5-flash-lite"
 * 4. "gemini-3.8-flash"
 * 5. "gemini-3.1-pro-preview" (exceptional complex tasks only)
 */
object GeminiModels {
    /**
     * Default TEXT seed order: cheapest-first → higher quality.
     * Runtime list is the DB; these are only the initial defaults.
     * User can add any id; no invented IDs beyond this seed + API listModels.
     */
    val TEXT = listOf(
        "gemini-3.1-flash-lite",
        "gemini-3.5-flash-lite",
        "gemini-3.5-flash",
        "gemini-3.7-flash",
        "gemini-3.6-flash",
        "gemini-3.8-flash",
    )

    val LITE_FIRST = TEXT
    val FLASH_FIRST = listOf(
        "gemini-3.5-flash",
        "gemini-3.7-flash",
        "gemini-3.6-flash",
        "gemini-3.8-flash",
        "gemini-3.5-flash-lite",
        "gemini-3.1-flash-lite",
    )

    /**
     * Default TTS seed — IDs the user requested to evaluate.
     * Enabled only after seed; validation is runtime (API 404 disables path).
     * Official extra TTS ids can be imported via "Fetch from API".
     */
    val TTS = listOf(
        "gemini-3.8-flash-lite-tts",
        "gemini-3.8-flash-tts",
        "gemini-2.5-flash-preview-tts",
        "gemini-2.5-pro-preview-tts",
        "gemini-3.1-flash-tts-preview",
    )

    val KNOWN: Set<String> = (TEXT + TTS).toSet()
}



