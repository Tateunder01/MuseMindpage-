package app.pdfreader.ai

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ReadingProfile(val label: String, val hint: String) {
    GENERAL("عمومی", ""),
    TECHNICAL("فنی / مهندسی", "Technical text: preserve engineering terms, acronyms, formulas and units. Keep English term in parentheses on first use."),
    ACADEMIC("آکادمیک", "Academic text: keep precise scholarly register, retain citations and references intact."),
    MEDICAL("پزشکی", "Medical text: use accurate terminology; preserve drug names, dosages and units exactly."),
    LITERATURE("ادبیات", "Literary text: favor natural, elegant phrasing and preserve tone."),
    CUSTOM("سفارشی", "");
}

data class ReadingSettings(
    val sourceLanguage: String = "auto",
    val targetLanguage: String = "fa",
    val handoutLanguage: String = "fa",
    /** Language of Study Mode quiz / exercise questions. Fixed once the user sets it; default English. */
    val studyLanguage: String = "en",
    /** How many quiz questions may be about a figure or table of the book (0 = none; each needs a picture sent to the AI). */
    /** Language of the word meaning on Vocab cards. */
    val vocabLanguage: String = "fa",
    /** Language of Grammar explanations. */
    val grammarLanguage: String = "fa",
    /** Handout size: "compact", "balanced" (default) or "full". */
    val handoutDetail: String = "balanced",
    /** Font size of the generated handout / translation PDF: "medium" (default), "large" or "xlarge". */
    val pdfFont: String = "medium",
    val profile: ReadingProfile = ReadingProfile.TECHNICAL,
    val customInstruction: String = "",
    val preferredModel: String = "",
    val preferredTtsModel: String = "",
    val persistOcr: Boolean = true,
    /** "mlkit" (on-device, default) or "gemini" */
    val ocrEngine: String = "auto",
    /** AI may correct locally extracted text; never sends the page image. */
    val aiLocalCorrection: Boolean = false,
    /**
     * AI helps to cut figures / tables / equations: the book's pages are cut locally first; only the cuts whose
     * confidence is below [layoutQualityThreshold] are looked at by a vision model (one small image per page).
     */
    val aiLayoutAssist: Boolean = true,
    /** "auto" asks the AI only about pages that really have a picture or table. */
    val aiLayoutMode: String = "auto",
    /** Minimum confidence (0..100) of a local cut; below this the AI is asked where the item is. */
    val layoutQualityThreshold: Int = 100,
    /** Auto OCR minimum composite quality score (0..100). */
    val ocrQualityThreshold: Int = 95,
    /** When true (default), weak/failed local OCR may try online if mode allows. */
    val ocrOnlineFallback: Boolean = true,
    /** Minimum Tesseract mean confidence 0..100; below this counts as weak. */
    val ocrMinConfidence: Int = 55,
    /** off | weak | always — AI text repair after local OCR/layer (shared by all tools) */
    val textRepair: String = "weak",
    /** Optional AI cleanup for native PDF text layer only; OCR path is intentionally excluded. */
    val aiTypedTextCleanup: Boolean = false,
    /** Smart Highlight: shows the floating button on the PDF page; results stay saved while it is off. */
    val smartHighlight: Boolean = false,
    /** Fully offline deterministic cleanup applied to every extracted page; never calls an API. */
    val localPageCleanup: Boolean = true,
    /** Strip repeated headers/footers / license-only lines before Google Translate */
    val stripHeaders: Boolean = true,
    val googleTranslateBase: String = "https://translate.googleapis.com",
    val translationEngine: String = "google",
    /** Dictionary provider used by the reader selection toolbar: wiktionary | cambridge | google. */
    val dictionaryEngine: String = "wiktionary",
    val ttsEngine: String = "edge",
    /** Voice engine for non-Persian text: "edge" (default, free) or "gemini" (uses the user's Gemini key/quota). Persian always uses Gemini first. */
    val foreignTtsEngine: String = "edge",
    val edgeVoice: String = "fa-IR-DilaraNeural",
    val ttsFallbackGemini: Boolean = true,
    /** Persian text (or translation into Persian): jump from Gemini to Edge ONLY when the user turns this on. */
    val ttsFallbackEdgeFa: Boolean = false,
    /** Gemini TTS for Persian: prepend a short "natural Tehrani narrator" direction and spell acronyms/digits the Persian way. */
    val persianVoiceStyle: Boolean = true,
    val bilingual: Boolean = false,
    val voice: String = "Kore",
    val readText: Boolean = false,
    val highlightPdf: Boolean = true,
    val hideFallbackText: Boolean = false,
    val nightMode: Boolean = false,
    val appLanguage: String = "fa",
    val translateMainTextOnly: Boolean = false,
    val studyMode: Boolean = false,
    /** Continuous | Single (Flip removed). */
    val pageViewMode: String = "Continuous",
    /** auto | portrait | landscape — screen rotation lock. */
    val screenOrientation: String = "auto",
)

class SettingsRepo(context: Context) {
    private val prefs = context.getSharedPreferences("reader_settings", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(
        ReadingSettings(
            sourceLanguage = prefs.getString("source", "auto") ?: "auto",
            targetLanguage = prefs.getString("target", "fa") ?: "fa",
            handoutLanguage = prefs.getString("handout_lang", "fa") ?: "fa",
            studyLanguage = prefs.getString("study_lang", "en") ?: "en",
            vocabLanguage = prefs.getString("vocab_lang", "fa") ?: "fa",
            grammarLanguage = prefs.getString("grammar_lang", "fa") ?: "fa",
            handoutDetail = (prefs.getString("handout_detail", "balanced") ?: "balanced").takeIf { it in setOf("compact", "balanced", "full") } ?: "balanced",
            pdfFont = (prefs.getString("pdf_font", "medium") ?: "medium").takeIf { it in setOf("medium", "large", "xlarge") } ?: "medium",
            profile = runCatching {
                ReadingProfile.valueOf(prefs.getString("profile", ReadingProfile.TECHNICAL.name)!!)
            }.getOrDefault(ReadingProfile.TECHNICAL),
            customInstruction = prefs.getString("custom", "") ?: "",
            preferredModel = prefs.getString("model", "") ?: "",
            preferredTtsModel = prefs.getString("preferred_tts_model", "") ?: "",
            persistOcr = prefs.getBoolean("persist_ocr", true),
            ocrOnlineFallback = prefs.getBoolean("ocr_online_fallback", true),
            aiLocalCorrection = prefs.getBoolean("ai_local_correction", false),
            ocrQualityThreshold = 95,
            aiLayoutAssist = prefs.getString("ai_layout_mode", "auto") != "off",
            aiLayoutMode = prefs.getString("ai_layout_mode", "auto") ?: "auto",
            layoutQualityThreshold = 100,
            ocrMinConfidence = prefs.getInt("ocr_min_confidence", 55).coerceIn(0, 100),
            aiTypedTextCleanup = prefs.getBoolean("ai_typed_text_cleanup", false),
            smartHighlight = prefs.getBoolean("smart_highlight", false),
            localPageCleanup = true,
            textRepair = when (prefs.getString("text_repair", "weak")) {
                "always", "on" -> "always"
                "off", "never" -> "off"
                else -> "weak"
            },
            ocrEngine = when (prefs.getString("ocr_engine", "auto")) {
                "ai", "ai_ocr", "gemini", "online" -> "ai"
                "local", "local_only", "local_fa", "fa", "local_en", "en", "mlkit" -> "local"
                "text", "typed", "layer", "text_only", "typed_only", "no_ocr" -> "text"
                else -> "auto"
            },
            stripHeaders = true,
            googleTranslateBase = prefs.getString("gt_base", "https://translate.googleapis.com") ?: "https://translate.googleapis.com",
            translationEngine = prefs.getString("translation_engine", "google") ?: "google",
            dictionaryEngine = prefs.getString("dictionary_engine", "wiktionary") ?: "wiktionary",
            ttsEngine = (prefs.getString("tts_engine", "edge") ?: "edge").let { if (it == "system") "edge" else it },
            foreignTtsEngine = if (prefs.getString("foreign_tts_engine", "edge") == "gemini") "gemini" else "edge",
            edgeVoice = prefs.getString("edge_voice", "fa-IR-DilaraNeural") ?: "fa-IR-DilaraNeural",
            ttsFallbackGemini = prefs.getBoolean("tts_fallback_gemini", true),
            ttsFallbackEdgeFa = prefs.getBoolean("tts_fallback_edge_fa", false),
            persianVoiceStyle = prefs.getBoolean("persian_voice_style", true),
            bilingual = prefs.getBoolean("bilingual", false),
            voice = prefs.getString("voice", "Kore") ?: "Kore",
            readText = prefs.getBoolean("read_text_v2", false),
            highlightPdf = prefs.getBoolean("highlight_pdf", true),
            hideFallbackText = prefs.getBoolean("hide_fallback_text", false),
            nightMode = prefs.getBoolean("night_mode", false),
            appLanguage = prefs.getString("app_language", null) ?: if (java.util.Locale.getDefault().language == "fa") "fa" else "en",
            translateMainTextOnly = prefs.getBoolean("translate_main_text_only", false),
            studyMode = prefs.getBoolean("study_mode", false),
            pageViewMode = (prefs.getString("page_view_mode", "Continuous") ?: "Continuous").let {
                if (it == "Flip") "Single" else it
            },
            screenOrientation = prefs.getString("screen_orientation", "auto") ?: "auto",
        )
    )

    val state: StateFlow<ReadingSettings> = _state.asStateFlow()

    fun update(transform: (ReadingSettings) -> ReadingSettings) {
        val s = transform(_state.value)
        _state.value = s
        prefs.edit()
            .putString("source", s.sourceLanguage)
            .putString("target", s.targetLanguage)
            .putString("handout_lang", s.handoutLanguage)
            .putString("study_lang", s.studyLanguage)
            .putString("vocab_lang", s.vocabLanguage)
            .putString("grammar_lang", s.grammarLanguage)
            .putString("handout_detail", s.handoutDetail)
            .putString("pdf_font", s.pdfFont)
            .putString("profile", s.profile.name)
            .putString("custom", s.customInstruction)
            .putString("model", s.preferredModel)
            .putString("preferred_tts_model", s.preferredTtsModel)
            .putBoolean("persist_ocr", s.persistOcr)
            .putString("ocr_engine", s.ocrEngine)
            .putBoolean("ai_local_correction", s.aiLocalCorrection)
            .putInt("ocr_quality_threshold", s.ocrQualityThreshold)
            .putString("ai_layout_mode", s.aiLayoutMode)
            .putInt("layout_quality_threshold", s.layoutQualityThreshold)
            .putBoolean("ocr_online_fallback", s.ocrOnlineFallback)
            .putInt("ocr_min_confidence", s.ocrMinConfidence)
            .putString("text_repair", s.textRepair)
            .putBoolean("ai_typed_text_cleanup", s.aiTypedTextCleanup)
            .putBoolean("smart_highlight", s.smartHighlight)
            .putBoolean("local_page_cleanup", s.localPageCleanup)
            .putBoolean("strip_headers", s.stripHeaders)
            .putString("gt_base", s.googleTranslateBase)
            .putString("translation_engine", s.translationEngine)
            .putString("dictionary_engine", s.dictionaryEngine)
            .putString("tts_engine", s.ttsEngine)
            .putString("foreign_tts_engine", s.foreignTtsEngine)
            .putString("edge_voice", s.edgeVoice)
            .putBoolean("tts_fallback_gemini", s.ttsFallbackGemini)
            .putBoolean("tts_fallback_edge_fa", s.ttsFallbackEdgeFa)
            .putBoolean("persian_voice_style", s.persianVoiceStyle)
            .putBoolean("bilingual", s.bilingual)
            .putString("voice", s.voice)
            .putBoolean("read_text_v2", s.readText)
            .putBoolean("highlight_pdf", s.highlightPdf)
            .putBoolean("hide_fallback_text", s.hideFallbackText)
            .putBoolean("night_mode", s.nightMode)
            .putString("app_language", s.appLanguage)
            .putBoolean("translate_main_text_only", s.translateMainTextOnly)
            .putBoolean("study_mode", s.studyMode)
            .putString("page_view_mode", s.pageViewMode)
            .putString("screen_orientation", s.screenOrientation)
            .apply()
    }

    fun seedVersion(): Int = prefs.getInt("seed_version", 0)
    fun setSeedVersion(v: Int) { prefs.edit().putInt("seed_version", v).apply() }
}