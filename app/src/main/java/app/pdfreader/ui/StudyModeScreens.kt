package app.pdfreader.ui

import app.pdfreader.ui.l10n.tr
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import app.pdfreader.ai.ProviderTypes
import app.pdfreader.ai.KeyStatus
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.CompositionLocalProvider

import app.pdfreader.ui.l10n.LocalStrings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import android.speech.tts.TextToSpeech
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import app.pdfreader.ai.AiDao
import app.pdfreader.ai.AiRequest
import app.pdfreader.ai.AiRouter
import app.pdfreader.ai.AiTask
import app.pdfreader.ai.CacheEntity
import app.pdfreader.ai.Languages
import app.pdfreader.ai.Capability
import app.pdfreader.ai.PT
import app.pdfreader.ai.PageTextService
import app.pdfreader.ai.ReadingSettings
import app.pdfreader.core.pdf.PdfDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

enum class StudyTool { Vocab, Grammar, Quiz, Exercise }

/**
 * Full-screen Study Mode tool screen.
 * Reuses extract/OCR cache via [PageTextService] and caches AI responses in [AiDao]
 * so subsequent opens use 0 extra tokens and display instantly.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudyToolScreen(
    tool: StudyTool,
    doc: PdfDocument,
    docUri: String,
    page: Int,
    settings: ReadingSettings,
    pageText: PageTextService,
    router: AiRouter,
    dao: AiDao,
    onDismiss: () -> Unit,
    quizConfig: QuizConfig? = null,
) {
    val str = LocalStrings.current
    val title = when (tool) {
        StudyTool.Vocab -> if (str.isFa) "واژگان صفحه ${page + 1}" else "Vocabulary · page ${page + 1}"
        StudyTool.Grammar -> if (str.isFa) "گرامر صفحه ${page + 1}" else "Grammar · page ${page + 1}"
        StudyTool.Quiz -> if (str.isFa) "آزمون" else "Quiz"
        StudyTool.Exercise -> if (str.isFa) "تمرین صفحه ${page + 1}" else "Exercises · page ${page + 1}"
    }

    val initialPhase = if (str.isFa) "در حال بررسی متن صفحه…" else "Checking page text…"
    var phase by remember { mutableStateOf(initialPhase) }
    var body by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }
    var reloadTrigger by remember { mutableStateOf(0) }
    // Study-mode quiz: level + count, always single page (no range).
    // Reopened from the side tab: take up the same request instead of asking again.
    val resumed = remember { QuizJob.restore?.takeIf { tool == StudyTool.Quiz && it.docUri == docUri }?.config }
    var studyQuizReady by remember { mutableStateOf(quizConfig != null || resumed != null || tool != StudyTool.Quiz) }
    var studyLevel by remember { mutableStateOf(quizConfig?.level ?: resumed?.level ?: "medium") }
    var studyCount by remember { mutableStateOf(quizConfig?.count ?: resumed?.count ?: 5) }
    var studyKind by remember { mutableStateOf(quizConfig?.kind ?: resumed?.kind ?: "both") }
    val effectiveQuizConfig: QuizConfig? = when {
        quizConfig != null -> quizConfig
        tool == StudyTool.Quiz && studyQuizReady -> QuizConfig(
            fromPage = page,
            toPage = page,
            level = studyLevel,
            count = studyCount.coerceIn(1, 40),
            kind = studyKind,
        )
        else -> null
    }

    val clipboard = LocalClipboardManager.current
    if (tool == StudyTool.Quiz) {
        androidx.compose.runtime.DisposableEffect(Unit) {
            QuizJob.opened()
            onDispose { QuizJob.closed() }
        }
    }
    val context = androidx.compose.ui.platform.LocalContext.current

    // Study Mode quiz / exercises are written in the user's "study language" (default English, fixed in Settings).
    // A quiz started from the normal "More" menu (quizConfig != null) still follows the interface language.
    val isStudyQuizOrExercise = (tool == StudyTool.Quiz && quizConfig == null) || tool == StudyTool.Exercise
    val studyLangCode = settings.studyLanguage.ifBlank { "en" }
    val studyLangName = Languages.byCode(studyLangCode).english
    val studyLangRtl = studyLangCode == "fa" || studyLangCode == "ar"
    val vocabLangCode = settings.vocabLanguage.ifBlank { "fa" }
    val vocabLangName = Languages.byCode(vocabLangCode).english
    val grammarLangCode = settings.grammarLanguage.ifBlank { "fa" }
    val grammarLangName = Languages.byCode(grammarLangCode).english
    val grammarLangRtl = grammarLangCode == "fa" || grammarLangCode == "ar"

    // A written answer is judged by the AI.
    val gradeFn: suspend (String, String, String) -> String? = { q, sample, answer ->
        val langName = if (isStudyQuizOrExercise) studyLangName else (if (str.isFa) "Persian" else "English")
        val gradePrompt = """
            You are a fair examiner. Judge a person's written answer.
            QUESTION: $q
            REFERENCE ANSWER (from the book): $sample
            THE PERSON'S ANSWER: $answer

            The person does not have to use the same words: judge whether the meaning is correct and complete enough.
            Speak directly TO the person, as "you" (in Persian «شما», for example «پاسخ شما …»). Never say "the student", "the user" or "the answerer".
            Write in $langName, in exactly this form:
            VERDICT: CORRECT or PARTIAL or WRONG (choose one word)
            then 1 to 3 short sentences: what is right in your answer, and what is missing or wrong. Do not repeat the question.
        """.trimIndent()
        when (val o = withContext(Dispatchers.IO) {
            router.run(Capability.TEXT, AiRequest(prompt = gradePrompt, imageJpeg = null, task = AiTask.EXPLAIN, maxOutputTokens = 700), settings.preferredModel, null)
        }) {
            is AiRouter.Outcome.Ok -> o.text
            else -> null
        }
    }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2000L)
            copied = false
        }
    }

    val cacheKey = buildString {
        append("study_v12|${tool.name}|$docUri${app.pdfreader.data.DocPurge.tag(docUri)}|")
        if (tool == StudyTool.Quiz && effectiveQuizConfig != null) {
            append("${effectiveQuizConfig.fromPage}-${effectiveQuizConfig.toPage}|${effectiveQuizConfig.level}|${effectiveQuizConfig.count}|${effectiveQuizConfig.kind}|")
            append(if (str.isFa) "fa|" else "en|")
        } else append("$page|")
        append("$studyLangCode|$vocabLangCode|$grammarLangCode")
    }

    LaunchedEffect(tool, page, effectiveQuizConfig, reloadTrigger) {
        if (tool == StudyTool.Quiz && effectiveQuizConfig == null) return@LaunchedEffect
        val work: suspend kotlinx.coroutines.CoroutineScope.() -> Unit = work@{
        loading = true
        error = null
        // Clear previous result when regenerating so old quiz/vocab does not linger.
        if (reloadTrigger > 0) body = ""

        // 1. Check local persistent cache to prevent wasting tokens!
        if (reloadTrigger == 0) {
            val cached = withContext(Dispatchers.IO) { dao.cached(cacheKey) }
            if (cached != null && cached.text.isNotBlank()) {
                body = cached.text
                loading = false
                return@work
            }
        }

        phase = if (str.isFa) "خواندن متن صفحه…" else "Reading page text…"
        var quizHold = false
        try {
            val text = if (tool == StudyTool.Quiz && effectiveQuizConfig != null && effectiveQuizConfig.fromPage != effectiveQuizConfig.toPage) {
                buildString {
                    for (p in effectiveQuizConfig.fromPage..effectiveQuizConfig.toPage) {
                        phase = if (str.isFa) "خواندن صفحه ${p + 1}…" else "Reading page ${p + 1}…"
                        var ex = pageText.extract(doc, docUri, p, settings, force = false)
                        if (ex is PT.NoText) ex = pageText.extract(doc, docUri, p, settings, force = true)
                        val t = (ex as? PT.Ok)?.text?.trim().orEmpty()
                        if (t.isNotBlank()) {
                            append("\n\n--- Page ${p + 1} ---\n")
                            append(t)
                        }
                    }
                }.trim()
            } else {
                var ex = pageText.extract(doc, docUri, page, settings, force = false)
                if (ex is PT.NoText) {
                    phase = if (str.isFa) "متن لایه خالی بود؛ OCR…" else "No text layer; running OCR…"
                    ex = pageText.extract(doc, docUri, page, settings, force = true)
                }
                when (ex) {
                    is PT.Ok -> ex.text
                    PT.NoText -> {
                        error = if (str.isFa) "متن این صفحه استخراج نشد." else "Could not extract text from this page."
                        loading = false
                        return@work
                    }
                    is PT.Fail -> {
                        error = ex.message
                        loading = false
                        return@work
                    }
                }
            }
            if (text.isBlank()) {
                error = if (str.isFa) "متن این صفحه استخراج نشد." else "Could not extract text from this page."
                loading = false
                return@work
            }

            phase = if (str.isFa) "در حال پردازش با هوش مصنوعی…" else "Processing with AI…"

            val hasGemini = withContext(Dispatchers.IO) {
                val prov = dao.providers().firstOrNull { it.enabled && it.type == ProviderTypes.GEMINI }
                prov != null && dao.keysFor(prov.id).any { it.status != KeyStatus.INVALID.name && it.status != KeyStatus.DISABLED.name }
            }
            var vocabJpeg: ByteArray? = null
            if (tool == StudyTool.Vocab && hasGemini) {
                vocabJpeg = try {
                    withContext(Dispatchers.IO) {
                        val bmp = doc.render(page, 1200)
                        val out = ByteArrayOutputStream()
                        bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
                        bmp.recycle()
                        out.toByteArray()
                    }
                } catch (_: Exception) {
                    null
                }
            }

            val commonRules = """
                FORMATTING RULES (very important):
                - No LaTeX and no $ signs or \text.
                - Write formulas and patterns as plain text inside backticks `...` (for example `Subject + Verb + to-infinitive`).
                - Never use horizontal rules (---). Use only ## and ### headings for sections.
                - Use bold (**) only for key terms and important concepts.
                - Keep English example sentences exactly in English. Write ALL explanations and labels in $grammarLangName.
            """.trimIndent()

            val level = effectiveQuizConfig?.level ?: "medium"
            val count = (effectiveQuizConfig?.count ?: 6).coerceIn(1, 40)
            val kind = effectiveQuizConfig?.kind ?: "mc"
            // Study-mode quiz/exercise: the study language from Settings (English by default).
            // Normal-mode quiz (from the More menu) follows the interface language.
            val quizInFa = tool == StudyTool.Quiz && effectiveQuizConfig != null && quizConfig != null && str.isFa
            val langRule = when {
                isStudyQuizOrExercise ->
                    "LANGUAGE RULE: Write EVERYTHING in $studyLangName only (questions, options, answers, explanations). " +
                        "Do not use any other language, except for technical terms that must stay unchanged."
                quizInFa ->
                    "LANGUAGE RULE: Write EVERYTHING in natural Persian (Farsi): questions, options, answers, and explanations. Do not mix English into the questions unless a technical term must stay in English."
                else ->
                    "LANGUAGE RULE: Write EVERYTHING in English only (questions, options, answers, explanations). No Persian."
            }
            val levelGuide = when (level) {
                "easy" -> "EASY: straightforward recall and basic comprehension."
                "hard" -> "HARD: inference, application, and subtle distinctions."
                else -> "MEDIUM: mix of comprehension and light application."
            }
            val kindGuide = when (kind) {
                "mc" -> "Create ONLY multiple-choice questions. EVERY question must be tagged [MC] and have exactly four options A) B) C) D). " +
                    "Do NOT write any [ESSAY], open-ended, explain-in-words, true/false or fill-in-the-blank question."
                "essay" -> "Create ONLY short essay / open-ended questions. EVERY question must be tagged [ESSAY]; do not write options A) B) C) D)."
                else -> "Create a MIX: about 60% multiple-choice and 40% essay."
            }

            val mcFormat = """
                    ### Q1 [MC]
                    (the question text)
                    A) (first option text)
                    B) (second option text)
                    C) (third option text)
                    D) (fourth option text)
                    **Answer:** B
                    **Explain:** (one very short reason)
                """.trimIndent()
            val essayFormat = """
                    ### Q2 [ESSAY]
                    (the open-ended question text)
                    **Answer:** (sample answer in 2-4 sentences)
                    **Explain:** (optional short tip)
                """.trimIndent()
            val quizFormat = when (kind) {
                "mc" -> mcFormat + "\n\nEvery question uses the [MC] tag. Answer must be a single letter A-D."
                "essay" -> essayFormat.replace("Q2", "Q1") + "\n\nEvery question uses the [ESSAY] tag."
                else -> mcFormat + "\n\n" + essayFormat + "\n\nUse [MC] or [ESSAY] tags correctly. For MC, Answer must be a single letter A-D."
            }

            val prompt = when (tool) {
                StudyTool.Exercise -> """
                    CRITICAL: Do NOT copy long textbook passages. Paraphrase. Use short original examples only.
                    You are an expert tutor solving exercises from this textbook page.
                    $langRule

                    Identify exercises on the page. For each item use this exact structure:

                    ### Q1 [ESSAY]
                    <question or exercise prompt in $studyLangName>
                    **Answer:** <concise correct answer in $studyLangName>
                    **Explain:** <one short teaching note in $studyLangName>

                    If the page has no printed exercises, invent 4 comprehension items from the page content.

                    PAGE TEXT:
                    $text
                """.trimIndent()

                StudyTool.Quiz -> """
                    CRITICAL: Do NOT copy long textbook passages. Paraphrase. Use short original examples only.
                    You are an educational coach. Create a quiz from the PAGE TEXT below.
                    $langRule

                    Difficulty: $levelGuide
                    $kindGuide
                    Create exactly $count questions.
                    Do not mention or ask about any figure or table.

                    STRICT OUTPUT FORMAT (no horizontal rules, no extra commentary):

                    $quizFormat

                    The text in round brackets above only describes what to write there: never print the brackets or those descriptions, and never write the words "question", "open-ended question" or "option" as a label, and never use the characters < or > anywhere in the output. Write only the real question and option texts.

                    PAGE TEXT:
                    $text
                """.trimIndent()

                StudyTool.Grammar -> """
                    CRITICAL: Do NOT copy long textbook passages. Paraphrase. Use short original examples only.
                    You are an English language grammar teacher. Analyze the grammar structures, verb tenses, sentence patterns, and syntax rules present on this page.

                    $commonRules

                    Fixed structure for every item (translate the labels into $grammarLangName):
                    ## Structure {number}: {name of the structure}
                    - **Formula:** `{pattern or formula}`
                    - **Usage:** {simple explanation of when it is used}
                    - **Examples:**
                      - {example 1 taken directly from this page}
                      - {example 2}
                    - **Common mistake:** ❌ {wrong phrase} → ✅ {correct phrase} ({short explanation})

                    PAGE TEXT:
                    $text
                """.trimIndent()

                StudyTool.Vocab -> if (vocabJpeg != null) {
                    """
                    CRITICAL: Paraphrase examples only. Do not copy long passages.
                    تصویر را ببین: بولد و برجسته‌ها و کادر GLOSSARY اجباری‌اند.
                    You are a vocabulary coach for technical and academic English.
                    Analyze the attached PAGE IMAGE and extract comprehensive vocabulary items up to ~30 entries.

                    MANDATORY PRIORITY:
                    1. First, include ALL headwords/terms from the GLOSSARY / wordlist box on the page.
                    2. Include ALL words and multi-word phrases that are printed in bold, highlighted (yellow/green), or visually emphasized on the page.
                    3. Multi-word phrases, phrasal verbs, idioms, and collocations (such as "set an example", "take the blame") MUST be kept as a single headword entry.
                    4. Fill remaining entries with other high-value, educational terms from the page up to ~30 entries.

                    Output STRICT Markdown for each word/phrase in this exact template:
                    ### Headword
                    - **POS:** noun|verb|adjective|adverb|phrase|idiom
                    - **IPA:** /pronunciation in IPA/
                    - **EN:** short clear English definition
                    - **FA:** short natural meaning/translation in $vocabLangName
                    - **Example:** one short original example sentence in English
                    - **Synonyms:** synonym1 / synonym2
                    - **Antonyms:** antonym1 / antonym2

                    Rules:
                    - Headword line must be plain text after ### (no ** around headword)
                    - Language of field labels stays in English as above so the app can parse cards.
                    - The $vocabLangName meaning goes only in the FA field (the field key stays FA so the app can parse it).
                    - Always include IPA when reasonably possible.
                    """.trimIndent()
                } else {
                    """
                    CRITICAL: Paraphrase examples only. Do not copy long passages.
                    You are a vocabulary coach for technical and academic English.
                    From the PAGE TEXT, extract comprehensive vocabulary items up to ~30 entries.

                    MANDATORY PRIORITY:
                    1. First, extract ALL headwords from any GLOSSARY or wordlist box in the text.
                    2. Extract multi-word expressions, phrasal verbs, and collocations (e.g. "set an example", "take the blame") as single entries.
                    3. Extract clear, high-value terms from the page up to ~30 entries.

                    Output STRICT Markdown for each word/phrase in this exact template:
                    ### Headword
                    - **POS:** noun|verb|adjective|adverb|phrase|idiom
                    - **IPA:** /pronunciation in IPA/
                    - **EN:** short clear English definition
                    - **FA:** short natural meaning/translation in $vocabLangName
                    - **Example:** one short original example sentence in English
                    - **Synonyms:** synonym1 / synonym2
                    - **Antonyms:** antonym1 / antonym2

                    Rules:
                    - Headword line must be plain text after ### (no ** around headword)
                    - Language of field labels stays in English as above so the app can parse cards.
                    - The $vocabLangName meaning goes only in the FA field (the field key stays FA so the app can parse it).
                    - Always include IPA when reasonably possible.

                    PAGE TEXT:
                    $text
                    """.trimIndent()
                }
            }
            val maxTokens = if (tool == StudyTool.Vocab) 8192 else 4096
            // A quiz being made keeps going when the screen is left (the app stays alive, the answer is stored and a notice comes).
            if (tool == StudyTool.Quiz) {
                quizHold = true
                app.pdfreader.ai.AiJobService.begin(
                    context.applicationContext,
                    if (str.isFa) "در حال ساخت آزمون" else "Making the quiz",
                    if (str.isFa) "چند لحظه…" else "A moment…",
                    str.isFa,
                )
            }
            val sentJpeg = vocabJpeg
            val cap = if (sentJpeg != null) Capability.VISION else Capability.TEXT
            val req = AiRequest(prompt = prompt, imageJpeg = sentJpeg, task = AiTask.EXPLAIN, maxOutputTokens = maxTokens)
            when (val o = withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                router.run(cap, req, settings.preferredModel, { m ->
                    phase = (if (str.isFa) "در حال پردازش با هوش مصنوعی… " else "Processing with AI… ") + m
                })
            }) {
                is AiRouter.Outcome.Ok -> {
                    var text = o.text
                    // With a single kind selected, wrong-kind questions are dropped; ask once more for what is missing.
                    val qCfg = effectiveQuizConfig
                    if (tool == StudyTool.Quiz && qCfg != null && qCfg.kind != "both") {
                        val have = filterQuizKind(parseQuizItems(text), qCfg.kind)
                        val missing = count - have.size
                        if (missing in 1..count) {
                            val prompt2 = prompt.replace("Create exactly $count questions.", "Create exactly $missing questions.") +
                                "\n\nDo NOT repeat these questions:\n" + have.joinToString("\n") { "- " + it.question.take(160) }
                            val req2 = AiRequest(prompt = prompt2, imageJpeg = null, task = AiTask.EXPLAIN, maxOutputTokens = maxTokens)
                            val o2 = withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { router.run(Capability.TEXT, req2, settings.preferredModel, null) }
                            if (o2 is AiRouter.Outcome.Ok) text = text.trimEnd() + "\n\n" + o2.text
                        }
                    }
                    body = text
                    // Save to persistent cache so subsequent openings consume ZERO tokens
                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                        dao.upsertCache(CacheEntity(cacheKey, text, o.model, System.currentTimeMillis()))
                    }
                    // The screen was left meanwhile: say that the quiz is ready (opening the same quiz again shows it at once).
                    if (tool == StudyTool.Quiz && !QuizJob.screenOpen) {
                        app.pdfreader.ai.AiJobService.done(
                            context.applicationContext,
                            if (str.isFa) "آزمون آماده شد" else "Your quiz is ready",
                            if (str.isFa) "همان آزمون را دوباره باز کنید؛ بدون هزینهٔ تازه نشان داده می‌شود." else "Open the same quiz again; it shows at once, at no new cost.",
                            str.isFa,
                        )
                    }
                }
                is AiRouter.Outcome.Failed -> {
                    error = when (o.reason) {
                        AiRouter.Reason.NOT_CONFIGURED ->
                            if (str.isFa)
                                "کلید API تنظیم نشده است. از تنظیمات → کلیدهای API یک کلید Gemini اضافه کنید تا حالت مطالعه کار کند."
                            else
                                "No API key configured. Open Settings → API Keys and add a Gemini key so Study Mode can run."
                        AiRouter.Reason.ALL_COOLING_DOWN ->
                            if (str.isFa) "همه مدل‌ها موقتاً در حالت خنک‌سازی هستند. چند لحظه بعد دوباره تلاش کنید."
                            else "All models are cooling down. Try again in a moment."
                        else -> pageText.describe(o, str.isFa)
                    }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // the screen was left or the request restarted: not an error to show
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        } finally {
            if (quizHold) app.pdfreader.ai.AiJobService.end(context.applicationContext)
            loading = false
        }
        }
        val cfg = effectiveQuizConfig
        if (tool != StudyTool.Quiz || cfg == null) work()
        else {
            // Runs outside this screen, so it goes on when the screen is pulled down.
            val request = QuizJob.Request(cacheKey, docUri, page, cfg, external = quizConfig != null)
            QuizJob.run(request, restart = reloadTrigger > 0, succeeded = { dao.cached(cacheKey) != null }, work = work)
        }
    }


    if (tool == StudyTool.Quiz && !studyQuizReady) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(if (str.isFa) "تنظیم آزمون (صفحه فعلی)" else "Quiz setup (current page)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (str.isFa) "سطح" else "Level", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((code, labelFa, labelEn) in listOf(
                            Triple("easy", "آسان", "Easy"),
                            Triple("medium", "متوسط", "Medium"),
                            Triple("hard", "سخت", "Hard"),
                        )) {
                            FilterChip(
                                selected = studyLevel == code,
                                onClick = { studyLevel = code },
                                label = { Text(if (str.isFa) labelFa else labelEn) },
                            )
                        }
                    }
                    Text(if (str.isFa) "نوع" else "Type", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((code, labelFa, labelEn) in listOf(
                            Triple("mc", "تستی", "MC"),
                            Triple("essay", "تشریحی", "Essay"),
                            Triple("both", "هر دو", "Both"),
                        )) {
                            FilterChip(
                                selected = studyKind == code,
                                onClick = { studyKind = code },
                                label = { Text(if (str.isFa) labelFa else labelEn) },
                            )
                        }
                    }
                    Text(if (str.isFa) "تعداد سوال (۱–۴۰)" else "Question count (1–40)", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { studyCount = (studyCount - 1).coerceAtLeast(1) }) { Text("−") }
                        Text("$studyCount", style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { studyCount = (studyCount + 1).coerceAtMost(40) }) { Text("+") }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { studyQuizReady = true }) {
                    Text(if (str.isFa) "شروع" else "Start")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text(if (str.isFa) "بستن" else "Close") }
            },
        )
        return
    }

    Scaffold(
        // While a quiz is being made, pulling the page down puts it away; the side tab stands for it.
        modifier = Modifier.pointerInput(loading) {
            if (tool == StudyTool.Quiz && loading) {
                var pulled = 0f
                detectVerticalDragGestures(onDragStart = { pulled = 0f }) { _, dy ->
                    val before = pulled
                    pulled += dy
                    if (before <= 90.dp.toPx() && pulled > 90.dp.toPx()) onDismiss()
                }
            }
        },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        if (tool != StudyTool.Quiz) {
                            Text(
                                LocalStrings.current.studyModeActive,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = tr("بستن", "Close"))
                    }
                },
                actions = {
                    if (body.isNotBlank() && !loading) {
                        FilledTonalButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(body))
                                copied = true
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.padding(end = 4.dp),
                        ) {
                            Text(if (copied) (if (str.isFa) "کپی شد ✓" else "Copied ✓") else (if (str.isFa) "کپی" else "Copy"))
                        }
                    }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            when {
                loading -> {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.5.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Column {
                                    Text(phase, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    Text(if (str.isFa) "پاسخ در حافظه ذخیره می‌شود تا توکن تکراری مصرف نشود." else "Answer is cached to avoid repeated token use.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }

                        // Modern shimmer skeleton while loading
                        AiShimmerSkeleton()
                    }
                }
                error != null -> {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(if (str.isFa) "خطا در پردازش هوش مصنوعی:" else "AI processing error:", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                                Text(error!!, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = {
                                router.forceClearAllCooldowns()
                                reloadTrigger++
                            }) {
                                Text(if (str.isFa) "تلاش دوباره" else "Retry")
                            }
                            OutlinedButton(onClick = onDismiss) {
                                Text(if (str.isFa) "بستن" else "Close")
                            }
                        }
                    }
                }
                else -> {
                    val isRtlContent = when (tool) {
                        StudyTool.Grammar -> grammarLangRtl
                        StudyTool.Vocab -> vocabLangCode == "fa" || vocabLangCode == "ar"
                        StudyTool.Quiz, StudyTool.Exercise ->
                            if (isStudyQuizOrExercise) studyLangRtl else str.isFa
                    }
                    val vocabCards = if (tool == StudyTool.Vocab) parseVocabCards(body) else emptyList()
                    val quizItems = when (tool) {
                        StudyTool.Quiz -> {
                            val all = parseQuizItems(body)
                            val c = effectiveQuizConfig
                            if (c != null) filterQuizKind(all, c.kind, c.count.coerceAtLeast(1)) else all
                        }
                        StudyTool.Exercise -> parseQuizItems(body)
                        else -> emptyList()
                    }
                    // UI chrome language for guide labels follows quiz content language.
                    val quizLabelsFa = if (isStudyQuizOrExercise) studyLangCode == "fa"
                        else tool == StudyTool.Quiz && effectiveQuizConfig != null && str.isFa
                    SelectionContainer {
                        Column(
                            Modifier
                                .weight(1f)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            when {
                                tool == StudyTool.Vocab && vocabCards.isNotEmpty() ->
                                    vocabCards.forEach { card -> VocabCardView(card, str.isFa, vocabLangCode) }
                                quizItems.isNotEmpty() -> {
                                    // English (or other LTR) questions inside the Persian UI must lay out left-to-right.
                                    val dir = if (isStudyQuizOrExercise && !studyLangRtl) LayoutDirection.Ltr
                                    else LocalLayoutDirection.current
                                    CompositionLocalProvider(LocalLayoutDirection provides dir) {
                                        if (tool == StudyTool.Quiz) QuizSessionView(quizItems, quizLabelsFa, gradeFn, onFinish = onDismiss)
                                        else QuizItemsView(quizItems, quizLabelsFa)
                                    }
                                }
                                else -> AiMarkdownBody(text = body, isRtl = isRtlContent)
                            }
                        }
                    }

                    Surface(
                        tonalElevation = 3.dp,
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FilledTonalButton(onClick = { reloadTrigger++ }) {
                                Text(if (str.isFa) "تولید دوباره" else "Regenerate")
                            }
                            if (tool == StudyTool.Vocab && vocabCards.isNotEmpty()) {
                                TextButton(onClick = {
                                    val tsv = buildAnkiTsv(vocabCards)
                                    clipboard.setText(AnnotatedString(tsv))
                                    copied = true
                                }) {
                                    Text(if (str.isFa) "خروجی Anki" else "Export Anki")
                                }
                            }
                            TextButton(onClick = onDismiss) {
                                Text(if (str.isFa) "بستن" else "Close")
                            }
                        }
                    }
                }
            }
        }
    }
}


data class VocabCard(
    val head: String,
    val pos: String,
    val ipa: String,
    val en: String,
    val fa: String,
    val example: String,
    val syn: String,
    val ant: String,
)

fun parseVocabCards(md: String): List<VocabCard> {
    val parts = md.split(Regex("(?m)^###\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
    val out = ArrayList<VocabCard>()
    for ((index, p) in parts.withIndex()) {
        val lines = p.lines()
        if (lines.isEmpty()) continue
        val head = lines.first().trim().trim('`', '*', ' ')
        if (head.length < 2 || head.startsWith("Key") || head.startsWith("Here")) continue
        fun field(key: String): String {
            val re = Regex("(?im)^[-*]\\s*(?:\\*\\*\\s*$key\\s*:?\\s*\\*\\*|\\b$key\\b)\\s*:?\\s*(.+)$")
            return re.find(p)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        }
        val pos = field("POS")
        val ipa = field("IPA").ifBlank { field("Pronunciation") }
        val en = field("EN").ifBlank { field("Meaning") }
        val fa = field("FA")
        val example = field("Example")
        val syn = field("Synonyms")
        val ant = field("Antonyms")

        val isLast = index == parts.lastIndex
        if (isLast && (en.isBlank() || fa.isBlank() || (example.isBlank() && !p.contains("Example", ignoreCase = true)))) {
            continue
        }

        if (head.isNotBlank() && (en.isNotBlank() || fa.isNotBlank())) {
            out += VocabCard(head, pos, ipa, en, fa, example, syn, ant)
        }
    }
    return out
}

private fun buildAnkiTsv(cards: List<VocabCard>): String = buildString {
    appendLine("Front\tBack")
    for (c in cards) {
        val front = c.head.replace("\t", " ").replace("\n", " ")
        val back = listOfNotNull(
            c.ipa.takeIf { it.isNotBlank() },
            c.fa.takeIf { it.isNotBlank() },
            c.en.takeIf { it.isNotBlank() },
            c.pos.takeIf { it.isNotBlank() }?.let { "($it)" },
            c.example.takeIf { it.isNotBlank() }?.let { "e.g. $it" },
        ).joinToString(" · ").replace("\t", " ").replace("\n", " ")
        append(front).append('\t').append(back).append('\n')
    }
}

@Composable
fun VocabCardView(card: VocabCard, isFa: Boolean = false, meaningLang: String = "fa") {
    val context = LocalContext.current
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    var faOpen by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                engine?.language = Locale.US
            }
        }
        tts = engine
        onDispose {
            engine?.stop()
            engine?.shutdown()
        }
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            tonalElevation = 2.dp,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = card.head,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Left,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (card.pos.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.padding(end = 4.dp),
                            ) {
                                Text(
                                    card.pos,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        }
                        IconButton(onClick = {
                            tts?.speak(card.head, TextToSpeech.QUEUE_FLUSH, null, "vocab")
                        }) {
                            Icon(Icons.Default.VolumeUp, contentDescription = "Pronounce")
                        }
                    }
                }

                if (card.ipa.isNotBlank()) {
                    Text(
                        card.ipa,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                }

                if (card.en.isNotBlank()) {
                    Text(
                        card.en,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Left,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (card.fa.isNotBlank()) {
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { faOpen = !faOpen }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                if (isFa) "معنی (${Languages.byCode(meaningLang).label})" else "Meaning (${Languages.byCode(meaningLang).english})",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.tertiary,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Icon(
                                if (faOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                        AnimatedVisibility(visible = faOpen) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                val meaningRtl = meaningLang == "fa" || meaningLang == "ar"
                                CompositionLocalProvider(LocalLayoutDirection provides (if (meaningRtl) LayoutDirection.Rtl else LayoutDirection.Ltr)) {
                                    Text(
                                        text = card.fa,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        textAlign = if (meaningRtl) TextAlign.Right else TextAlign.Left,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                if (card.example.isNotBlank()) {
                    Text(
                        card.example,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Left,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (card.syn.isNotBlank() || card.ant.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (card.syn.isNotBlank()) {
                            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                                Text("≈ ${card.syn}", Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (card.ant.isNotBlank()) {
                            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.errorContainer) {
                                Text("≠ ${card.ant}", Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

