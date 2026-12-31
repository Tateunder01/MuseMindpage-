package app.pdfreader.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.ui.draw.scale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.clickable

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pdfreader.ai.ApiKeyEntity
import app.pdfreader.ai.GeminiModels
import app.pdfreader.ai.KeyStatus
import app.pdfreader.ai.Lang
import app.pdfreader.ai.Languages
import app.pdfreader.ai.ModelEntity
import app.pdfreader.ai.ProviderEntity
import app.pdfreader.ai.ProviderTypes
import app.pdfreader.ai.ReadingProfile
import app.pdfreader.ai.SecretBox
import app.pdfreader.ui.l10n.LocalAppLanguage
import app.pdfreader.ui.l10n.LocalStrings
import app.pdfreader.ui.l10n.NumberFormatter
import app.pdfreader.ui.l10n.localize

fun statusLabel(s: String, isFa: Boolean = true): String = when (s) {
    KeyStatus.ACTIVE.name -> if (isFa) "فعال" else "Active"
    KeyStatus.RATE_LIMITED.name -> if (isFa) "محدودیت نرخ (Rate Limit)" else "Rate Limited"
    KeyStatus.DAILY_QUOTA_EXCEEDED.name -> if (isFa) "سهمیه روزانه تمام شده" else "Daily Quota Exceeded"
    KeyStatus.INVALID.name -> if (isFa) "نامعتبر" else "Invalid"
    KeyStatus.TEMPORARILY_UNAVAILABLE.name -> if (isFa) "موقتاً خارج از دسترس" else "Temporarily Unavailable"
    KeyStatus.DISABLED.name -> if (isFa) "غیرفعال" else "Disabled"
    else -> s
}

fun effectiveStatus(k: ApiKeyEntity, now: Long): String =
    if (k.cooldownUntil in 1..now &&
        (k.status == KeyStatus.RATE_LIMITED.name || k.status == KeyStatus.DAILY_QUOTA_EXCEEDED.name ||
            k.status == KeyStatus.TEMPORARILY_UNAVAILABLE.name)
    ) KeyStatus.ACTIVE.name else k.status

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(vm: AiViewModel, pomodoro: PomodoroManager, onBack: () -> Unit, onUsage: () -> Unit, startSection: Int = -1, embedded: Boolean = false) {
    val providers by vm.providers.collectAsStateWithLifecycle()
    val models by vm.models.collectAsStateWithLifecycle()
    val keys by vm.keys.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val cacheBytes by vm.cacheBytes.collectAsStateWithLifecycle()
    val tests by vm.testMessages.collectAsStateWithLifecycle()
    val audioBytes by vm.audioBytes.collectAsStateWithLifecycle()

    val appLang = LocalAppLanguage.current
    val str = LocalStrings.current
    val isFa = str.isFa

    var addModelFor by remember { mutableStateOf<ProviderEntity?>(null) }
    var addTtsModel by remember { mutableStateOf(false) }
    var expandedSection by rememberSaveable { mutableStateOf(if (startSection == 9) 2 else startSection) }
    val settingsListState = androidx.compose.foundation.lazy.rememberLazyListState()
    // Coming from the welcome tour: bring the "API key" help card (the 11th item of the list) into view.
    androidx.compose.runtime.LaunchedEffect(startSection) {
        if (startSection == 9) settingsListState.scrollToItem(1)
    }
    var addKeyFor by remember { mutableStateOf<ProviderEntity?>(null) }
    var deleteProvider by remember { mutableStateOf<ProviderEntity?>(null) }

    Scaffold(
        // Embedded in the main screen: that screen already has the app bar and the bottom navigation.
        contentWindowInsets = if (embedded) androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
        topBar = {
            if (!embedded) TopAppBar(
                title = { Text(str.settingsTitle, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = str.back)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad),
            state = settingsListState,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                ModernSettingsCard(
                    expanded = expandedSection == 0,
                    onToggle = { expandedSection = if (expandedSection == 0) -1 else 0 },
                    title = if (isFa) "تنظیمات مطالعه" else "Reading settings",
                    icon = Icons.Default.Translate,
                    subtitle = if (isFa) "زبان، ترجمه، متن، صوت و نمایش دو زبانه" else "Language, translation, text, audio, bilingual view",
                ) {
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    Text(if (isFa) "زبان‌ها" else "Languages", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text(str.appLangLabel, style = MaterialTheme.typography.labelLarge)
                    SettingsDropdown(
                        selected = settings.appLanguage,
                        options = listOf("fa" to str.langPersian, "en" to str.langEnglish),
                        onSelect = vm::setAppLanguage,
                        columns = 1,
                        cellWidth = 230.dp,
                    )

                    HorizontalDivider(Modifier.padding(vertical = 12.dp))

                    Text(str.pdfSourceLang, style = MaterialTheme.typography.labelLarge)
                    LangRow(selected = settings.sourceLanguage, options = Languages.all, onSelect = vm::setSourceLanguage)

                    Text(str.targetLang, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    LangRow(selected = settings.targetLanguage, options = Languages.targets, onSelect = vm::setTargetLanguage)

                    Text(str.handoutLang, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    LangRow(selected = settings.handoutLanguage, options = Languages.targets, onSelect = vm::setHandoutLanguage)

                    HorizontalDivider(Modifier.padding(vertical = 12.dp))

                    Text(str.studyLangSection, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(str.vocabLang, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    LangRow(selected = settings.vocabLanguage, options = Languages.targets, onSelect = vm::setVocabLanguage)
                    Text(str.grammarLang, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    LangRow(selected = settings.grammarLanguage, options = Languages.targets, onSelect = vm::setGrammarLanguage)
                    Text(str.studyLang, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    LangRow(selected = settings.studyLanguage, options = Languages.targets, onSelect = vm::setStudyLanguage)
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    Text(if (isFa) "ترجمه و دیکشنری" else "Translation and dictionary", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    val context = androidx.compose.ui.platform.LocalContext.current
                    var dictionary by remember { mutableStateOf(SelectionPrefs.dictionary(context)) }
                    Text(if (isFa) "دیکشنری برای متن انتخاب‌شده" else "Dictionary for selected text", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((id, name) in listOf("google" to "Google Translate", "colordict" to "ColorDict")) {
                            FilterChip(selected = dictionary == id, onClick = { dictionary = id; SelectionPrefs.setDictionary(context, id) }, label = { Text(name) })
                        }
                    }
                    Text(str.translationEngineLabel, style = MaterialTheme.typography.labelLarge)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = settings.translationEngine == "google",
                            onClick = { vm.setTranslationEngine("google") },
                            label = { Text("Google Translate") },
                        )
                        FilterChip(
                            selected = settings.translationEngine == "ai",
                            onClick = { vm.setTranslationEngine("ai") },
                            label = { Text("AI Translation") },
                        )
                        FilterChip(
                            selected = settings.translationEngine == "auto",
                            onClick = { vm.setTranslationEngine("auto") },
                            label = { Text(if (isFa) "خودکار" else "Auto") },
                        )
                    }
                    Text(if (isFa) "دیکشنری نوار انتخاب متن" else "Selection toolbar dictionary", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 14.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(selected = settings.dictionaryEngine == "wiktionary", onClick = { vm.setDictionaryEngine("wiktionary") }, label = { Text("Wiktionary") })
                        FilterChip(selected = settings.dictionaryEngine == "cambridge", onClick = { vm.setDictionaryEngine("cambridge") }, label = { Text("Cambridge") })
                        FilterChip(selected = settings.dictionaryEngine == "google", onClick = { vm.setDictionaryEngine("google") }, label = { Text("Google") })
                    }
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    Text(if (isFa) "استخراج و پردازش متن" else "Text extraction and processing", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    val ocrMode = settings.ocrEngine.let {
                        when {
                            it == "ai_ocr" || it == "online" || it == "gemini" -> "ai"
                            it == "local_only" -> "local"
                            it == "text" || it == "typed" || it == "layer" || it == "text_only" || it == "typed_only" || it == "no_ocr" -> "text"
                            else -> it
                        }
                    }
                    Text(if (isFa) "روش استخراج متن" else "Text extraction mode", style = MaterialTheme.typography.labelLarge)
                    // FlowRow so all 4 modes stay visible in portrait (Row was clipping "Auto").
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        FilterChip(
                            selected = ocrMode == "text",
                            onClick = { vm.setOcrEngine("text") },
                            label = { Text(if (isFa) "فقط متن تایپ‌شده" else "Typed text") },
                        )
                        FilterChip(
                            selected = ocrMode == "local",
                            onClick = { vm.setOcrEngine("local") },
                            label = { Text(if (isFa) "OCR محلی" else "Local OCR") },
                        )
                        FilterChip(
                            selected = ocrMode == "ai",
                            onClick = { vm.setOcrEngine("ai") },
                            label = { Text(if (isFa) "OCR با AI" else "AI OCR") },
                        )
                        FilterChip(
                            selected = ocrMode == "auto",
                            onClick = { vm.setOcrEngine("auto") },
                            label = { Text(if (isFa) "خودکار" else "Auto") },
                        )
                    }
                    if (ocrMode == "local") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = settings.aiLocalCorrection, onCheckedChange = vm::setAiLocalCorrection)
                            Column(Modifier.weight(1f)) {
                                Text(if (isFa) "پردازش و اصلاح متن با AI" else "AI text processing and correction")
                            }
                        }
                    }
                    Text(if (isFa) "کمک AI برای برش شکل، جدول و معادله" else "AI help for cutting figures, tables and equations")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((id, label) in listOf("auto" to (if (isFa) "خودکار" else "Auto"), "on" to (if (isFa) "روشن" else "On"), "off" to (if (isFa) "خاموش" else "Off"))) {
                            FilterChip(selected = settings.aiLayoutMode == id, onClick = { vm.setAiLayoutMode(id) }, label = { Text(label) })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (isFa) "پردازش متن با AI" else "AI text processing", Modifier.weight(1f))
                        Switch(checked = settings.aiTypedTextCleanup, onCheckedChange = { vm.setAiTypedTextCleanup(it) })
                    }
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    Text(if (isFa) "پخش صوتی" else "Audio playback", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    MyVoiceSection(isFa)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(str.highlightPdfTitle, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (isFa) "هایلایت زنده خطوط و کلمات همگام با صوت" else "Highlight sentences on page during speech",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = settings.highlightPdf, onCheckedChange = vm::setHighlightPdf)
                    }
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    Text(if (isFa) "نمایش دو زبانه" else "Bilingual view", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(str.bilingualTitle, style = MaterialTheme.typography.bodyLarge)
                            Text(if (isFa) "نمایش موازی ترجمه و متن سند" else "Show source and translated text side-by-side", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = settings.bilingual, onCheckedChange = vm::setBilingual)
                    }
                }
            }
            item {
                var subSection by rememberSaveable { mutableStateOf(if (startSection == 9) 9 else -1) }
                ModernSettingsCard(
                    expanded = expandedSection == 2,
                    onToggle = { expandedSection = if (expandedSection == 2) -1 else 2 },
                    title = if (isFa) "جمینی" else "Gemini",
                    icon = Icons.Default.Key,
                    subtitle = "",
                ) {
                SubSettingsSection(
                    expanded = subSection == 0,
                    onToggle = { subSection = if (subSection == 0) -1 else 0 },
                    title = str.catApiKeys,
                    icon = Icons.Default.Key,
                    subtitle = if (isFa) "مدیریت کلیدهای API برای درخواست‌های هوش مصنوعی و صوت" else "Manage Gemini API keys and provider endpoints",
                ) {
                    providers.forEach { p ->
                        val pModels = models.filter { it.providerId == p.id }
                        val pKeys = keys.filter { it.providerId == p.id }
                        ProviderCard(
                            p = p,
                            models = pModels,
                            keys = pKeys,
                            tests = tests,
                            vm = vm,
                            onAddModel = { addModelFor = p },
                            onAddKey = { addKeyFor = p },
                            onDelete = { deleteProvider = p },
                            isFa = isFa,
                        )
                    }
                }
                val textModels = models.filter { it.providerId == "gemini" && it.supportsText }.sortedBy { it.position }
                val fetchMsg by vm.modelFetchMsg.collectAsStateWithLifecycle()
                SubSettingsSection(
                    expanded = subSection == 1,
                    onToggle = { subSection = if (subSection == 1) -1 else 1 },
                    title = str.catTextModels,
                    icon = Icons.Default.Psychology,
                    subtitle = str.textModelPriorityDesc,
                ) {
                    Text(str.textModelLadderTitle, style = MaterialTheme.typography.labelLarge)
                    Text(
                        if (isFa) "ترتیب = اولویت fallback (ارزان‌تر بالاتر). قیمت رسمی در API موجود نیست → «نامشخص»."
                        else "Order = fallback priority (cheaper first). Official prices are not in the API → shown as Unknown.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    textModels.forEachIndexed { idx, m ->
                        ModelManageRow(
                            m = m,
                            index = idx,
                            isFa = isFa,
                            appLang = appLang,
                            costLabel = if (isFa) "هزینه: نامشخص" else "Cost: Unknown",
                            onToggle = { vm.setModelEnabled(m, it) },
                            onDelete = { vm.deleteModel(m) },
                            onMoveUp = { vm.moveModel(m, -1) },
                            onMoveDown = { vm.moveModel(m, +1) },
                        )
                    }
                    if (textModels.isEmpty()) {
                        Text(if (isFa) "مدل متنی‌ای نیست. اضافه کنید یا از API بگیرید." else "No text models. Add one or fetch from API.")
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { addModelFor = providers.firstOrNull { it.id == "gemini" } }) {
                            Text(if (isFa) "+ افزودن مدل" else "+ Add model")
                        }
                        OutlinedButton(onClick = { vm.fetchGeminiModelsFromApi() }) {
                            Text(if (isFa) "دریافت از API" else "Fetch from API")
                        }
                    }
                    fetchMsg?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        TextButton(onClick = { vm.clearModelFetchMsg() }) { Text(if (isFa) "باشه" else "OK") }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    Text(str.preferredModelLabel, style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.preferredModel.isBlank(),
                            onClick = { vm.setPreferredModel("") },
                            label = { Text(str.autoCheapest) },
                        )
                        textModels.filter { it.enabled }.forEach { m ->
                            FilterChip(
                                selected = settings.preferredModel == m.modelName,
                                onClick = { vm.setPreferredModel(m.modelName) },
                                label = { Text(m.modelName.removePrefix("gemini-")) },
                            )
                        }
                    }
                }
                val ttsModels = models.filter { it.providerId == "gemini" && it.supportsTts }.sortedBy { it.position }
                SubSettingsSection(
                    expanded = subSection == 2,
                    onToggle = { subSection = if (subSection == 2) -1 else 2 },
                    title = if (isFa) "مدل‌های صوتی Gemini TTS" else "Gemini TTS Models",
                    icon = Icons.Default.RecordVoiceOver,
                    subtitle = str.ttsModelPriorityDesc,
                ) {
                    Text(str.ttsModelLadderTitle, style = MaterialTheme.typography.labelLarge)
                    Text(
                        if (isFa) "فقط شناسه‌هایی که اضافه کرده‌اید یا از API آمده‌اند. هزینه رسمی: نامشخص."
                        else "Only IDs you added or fetched from API. Official cost: Unknown.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    ttsModels.forEachIndexed { idx, m ->
                        ModelManageRow(
                            m = m,
                            index = idx,
                            isFa = isFa,
                            appLang = appLang,
                            costLabel = if (isFa) "هزینه: نامشخص" else "Cost: Unknown",
                            onToggle = { vm.setModelEnabled(m, it) },
                            onDelete = { vm.deleteModel(m) },
                            onMoveUp = { vm.moveModel(m, -1) },
                            onMoveDown = { vm.moveModel(m, +1) },
                        )
                    }
                    if (ttsModels.isEmpty()) {
                        Text(if (isFa) "مدل TTSای نیست." else "No TTS models yet.")
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            // Reuse add dialog but mark TTS via special provider flag — dialog updated below
                            addTtsModel = true
                        },
                    ) {
                        Text(if (isFa) "+ افزودن مدل TTS" else "+ Add TTS model")
                    }
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    Text(str.preferredTtsLabel, style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.preferredTtsModel.isBlank(),
                            onClick = { vm.setPreferredTtsModel("") },
                            label = { Text(str.autoCheapest) },
                        )
                        ttsModels.filter { it.enabled }.forEach { m ->
                            FilterChip(
                                selected = settings.preferredTtsModel == m.modelName,
                                onClick = { vm.setPreferredTtsModel(m.modelName) },
                                label = { Text(m.modelName.removePrefix("gemini-")) },
                            )
                        }
                    }
                }
                SubSettingsSection(
                    expanded = subSection == 3,
                    onToggle = { subSection = if (subSection == 3) -1 else 3 },
                    title = str.catVoiceRouting,
                    icon = Icons.Default.RecordVoiceOver,
                    subtitle = str.hybridRoutingTitle,
                ) {
                    // Smart Hybrid Architecture Explanation Banner
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                Text(str.hybridRoutingTitle, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            }
                            Text("• ${str.hybridPersianRule}", style = MaterialTheme.typography.bodySmall)
                            Text("• ${str.hybridForeignRule}", style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Text(if (isFa) "موتور صدا برای متن‌های غیرفارسی" else "Voice engine for non-Persian text", style = MaterialTheme.typography.labelLarge)
                    Text(
                        if (isFa) "Edge رایگان است. Gemini صدای طبیعی‌تری می‌دهد ولی از سهمیه‌ی کلید شما مصرف می‌کند. متن فارسی همیشه اول با Gemini خوانده می‌شود."
                        else "Edge is free. Gemini sounds more natural but uses your key quota. Persian text always uses Gemini first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.foreignTtsEngine != "gemini",
                            onClick = { vm.setForeignTtsEngine("edge") },
                            label = { Text("Edge") },
                        )
                        FilterChip(
                            selected = settings.foreignTtsEngine == "gemini",
                            onClick = { vm.setForeignTtsEngine("gemini") },
                            label = { Text("Gemini") },
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    Text(if (isFa) "انتخاب صدای Gemini" else "Gemini Voice", style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Kore", "Puck", "Charon", "Fenrir", "Aoede", "Leda", "Orus", "Zephyr").forEach { v ->
                            FilterChip(
                                selected = settings.voice == v,
                                onClick = { vm.setVoice(v) },
                                label = { Text(v) },
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Text(if (isFa) "ترجیح صدای Edge TTS (برای متن‌های انگلیسی و خارجی)" else "Edge TTS Voice Preference (Foreign Languages)", style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "fa-IR-DilaraNeural" to (if (isFa) "صدای زن (Dilara/Jenny)" else "Female Voice"),
                            "fa-IR-FaridNeural" to (if (isFa) "صدای مرد (Farid/Guy)" else "Male Voice"),
                        ).forEach { (id, label) ->
                            FilterChip(
                                selected = settings.edgeVoice == id,
                                onClick = { vm.setEdgeVoice(id) },
                                label = { Text(label) },
                            )
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth().padding(top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (isFa) "در صورت قطعی Edge در متون خارجی → تنزل به Gemini" else "Fallback to Gemini if Edge fails for foreign text",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Switch(
                            checked = settings.ttsFallbackGemini,
                            onCheckedChange = vm::setTtsFallbackGemini,
                        )
                    }

                    Row(
                        Modifier.fillMaxWidth().padding(top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (isFa) "صدای فارسی طبیعی‌تر (لهجه‌ی تهرانی)" else "More natural Persian voice (Tehrani accent)",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                if (isFa) "به صدا دستور لهجه می‌دهد و مخفف‌ها، شماره‌ها و نمادها را فارسی می‌خواند. اگر گوینده جمله‌ی دستور را بلند خواند، خاموشش کن."
                                else "Gives the voice an accent direction and reads acronyms, numbers and symbols the Persian way. Turn off if the narrator speaks the direction aloud.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.persianVoiceStyle,
                            onCheckedChange = vm::setPersianVoiceStyle,
                        )
                    }

                    Row(
                        Modifier.fillMaxWidth().padding(top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (isFa) "در صورت خطای Gemini برای متن فارسی یا ترجمه به فارسی → استفاده از Edge (به‌صورت پیش‌فرض خاموش)" else "If Gemini fails for Persian text or translation into Persian, use Edge (off by default)",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Switch(
                            checked = settings.ttsFallbackEdgeFa,
                            onCheckedChange = vm::setTtsFallbackEdgeFa,
                        )
                    }
                }
                SubSettingsSection(
                    expanded = subSection == 8,
                    onToggle = { subSection = if (subSection == 8) -1 else 8 },
                    title = if (isFa) "حافظه و مصرف API" else "Storage and API usage",
                    icon = Icons.Default.Storage,
                    subtitle = "",
                ) {
                    Text("${str.cacheSizeLabel}: ${NumberFormatter.formatBytes(cacheBytes, appLang)}")
                    Text("${str.audioCacheSizeLabel}: ${NumberFormatter.formatBytes(audioBytes, appLang)}")
                    OutlinedButton(onClick = vm::clearCache, modifier = Modifier.fillMaxWidth()) { Text(str.clearCacheBtn) }
                    Button(onClick = onUsage, modifier = Modifier.fillMaxWidth()) { Text(str.usageScreenBtn) }
                }
                SubSettingsSection(
                    expanded = subSection == 9,
                    onToggle = { subSection = if (subSection == 9) -1 else 9 },
                    title = if (isFa) "راهنما: دریافت و ثبت API Key" else "Help: API key setup",
                    icon = Icons.Default.Info,
                    subtitle = "",
                ) {
                    ApiKeyGuide(isFa = isFa)
                }
                }
            }
        }
    }

    addModelFor?.let { p ->
        AddModelDialog(
            isFa = isFa,
            ttsMode = false,
            onDismiss = { addModelFor = null },
            onAdd = { n, text, vision, tts ->
                vm.addModel(p.id, n, text, vision, tts)
                addModelFor = null
            },
        )
    }
    if (addTtsModel) {
        AddModelDialog(
            isFa = isFa,
            ttsMode = true,
            onDismiss = { addTtsModel = false },
            onAdd = { n, _, _, _ ->
                vm.addModel("gemini", n, text = false, vision = false, tts = true)
                addTtsModel = false
            },
        )
    }

    addKeyFor?.let { p ->
        AddKeyDialog(onDismiss = { addKeyFor = null }, onAdd = { l, s -> vm.addKey(p.id, l, s); addKeyFor = null })
    }

    deleteProvider?.let { p ->
        AlertDialog(
            onDismissRequest = { deleteProvider = null },
            title = { Text(if (isFa) "حذف ${p.name}؟" else "Delete ${p.name}?") },
            text = { Text(if (isFa) "مدل‌ها و کلیدهای این provider نیز حذف می‌شوند." else "Models and keys of this provider will also be removed.") },
            confirmButton = { TextButton(onClick = { vm.deleteProvider(p); deleteProvider = null }) { Text(str.delete) } },
            dismissButton = { TextButton(onClick = { deleteProvider = null }) { Text(str.cancel) } },
        )
    }
}

@Composable
private fun ModernSettingsCard(
    title: String,
    icon: ImageVector,
    subtitle: String? = null,
    expanded: Boolean = false,
    onToggle: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "card_arrow_rotation",
    )
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .let { if (onToggle != null) it.clickable { onToggle() } else it },
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(8.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (subtitle != null) {
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (onToggle != null) {
                    IconButton(onClick = onToggle) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = if (expanded) "بستن" else "باز کردن",
                            modifier = Modifier.graphicsLayer { rotationZ = rotation },
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(),
                exit = shrinkVertically(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    content()
                }
            }
        }
    }
}

/** A collapsible sub-section inside a settings card (used to group the Gemini keys, models and voice options). */
@Composable
private fun SubSettingsSection(
    title: String,
    icon: ImageVector,
    subtitle: String? = null,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    val rotation by animateFloatAsState(targetValue = if (expanded) 180f else 0f, label = "sub_arrow_rotation")
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onToggle),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.graphicsLayer { rotationZ = rotation },
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(visible = expanded, enter = expandVertically(), exit = shrinkVertically()) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    content()
                }
            }
        }
    }
}

@Composable
private fun ProviderCard(
    p: ProviderEntity,
    models: List<ModelEntity>,
    keys: List<ApiKeyEntity>,
    tests: Map<String, String>,
    vm: AiViewModel,
    onAddModel: () -> Unit,
    onAddKey: () -> Unit,
    onDelete: () -> Unit,
    isFa: Boolean,
) {
    var showModels by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "${ProviderTypes.label(p.type)} · ${p.baseUrl}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = p.enabled, onCheckedChange = { vm.setProviderEnabled(p, it) })
            }

            Text(
                "${if (isFa) "کلیدها" else "API Keys"} (${keys.size})",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
            keys.forEach { k -> KeyRow(k, tests[k.id], vm, isFa) }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onAddKey, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Add, contentDescription = null, Modifier.size(16.dp))
                    Text(if (isFa) "افزودن کلید" else "Add Key", Modifier.padding(start = 4.dp))
                }
                OutlinedButton(onClick = { showModels = !showModels }, modifier = Modifier.weight(1f)) {
                    Text(if (showModels) (if (isFa) "بستن مدل‌ها" else "Hide Models") else (if (isFa) "مشاهده مدل‌ها" else "Show Models"))
                }
            }

            if (showModels) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text(
                    "${if (isFa) "مدل‌های فعال" else "Active Models"} (${models.size})",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
                models.forEach { m ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(m.modelName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            Text(
                                listOfNotNull(
                                    "Text".takeIf { m.supportsText },
                                    "Vision/OCR".takeIf { m.supportsVision },
                                    "TTS".takeIf { m.supportsTts },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = m.enabled, onCheckedChange = { vm.setModelEnabled(m, it) })
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyRow(k: ApiKeyEntity, testMessage: String?, vm: AiViewModel, isFa: Boolean) {
    var reveal by remember { mutableStateOf(false) }
    val plain = remember(k.secret) { try { SecretBox.decrypt(k.secret) } catch (e: Exception) { "" } }
    val masked = if (plain.length > 8) "••••••••" + plain.takeLast(4) else "••••••••"
    val st = effectiveStatus(k, System.currentTimeMillis())

    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(k.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (st == KeyStatus.ACTIVE.name) Color(0xFF2E7D32).copy(alpha = 0.2f) else MaterialTheme.colorScheme.errorContainer,
                ) {
                    Text(
                        statusLabel(st, isFa),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (st == KeyStatus.ACTIVE.name) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                    )
                }
            }

            Text(
                if (reveal) plain.ifEmpty { "(key unavailable)" } else masked,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { reveal = !reveal }) {
                    Text(if (reveal) (if (isFa) "مخفی" else "Hide") else (if (isFa) "نمایش" else "Reveal"), fontSize = 12.sp)
                }
                TextButton(onClick = { vm.testKey(k) }) {
                    Text(if (isFa) "تست اتصال" else "Test", fontSize = 12.sp)
                }
                TextButton(onClick = { vm.setKeyDisabled(k, k.status != KeyStatus.DISABLED.name) }) {
                    Text(if (k.status == KeyStatus.DISABLED.name) (if (isFa) "فعال‌سازی" else "Enable") else (if (isFa) "غیرفعال" else "Disable"), fontSize = 12.sp)
                }
                TextButton(onClick = { vm.deleteKey(k) }) {
                    Text(if (isFa) "حذف" else "Delete", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
            }

            if (testMessage != null) {
                Text(
                    testMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (testMessage.contains("موفق") || testMessage.contains("OK")) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/**
 * A collapsed field with a down arrow. Tapping it opens a compact grid of choices in several columns
 * (instead of one long list), so a language list takes little vertical space.
 */
@Composable
private fun SettingsDropdown(
    selected: String,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
    columns: Int = 3,
    cellWidth: androidx.compose.ui.unit.Dp = 100.dp,
) {
    var expanded by remember { mutableStateOf(false) }
    val current = options.firstOrNull { it.first == selected }?.second ?: options.firstOrNull()?.second.orEmpty()
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        OutlinedTextField(
            value = current,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            trailingIcon = {
                Icon(
                    if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
        // The text field swallows taps, so an invisible layer on top opens the menu.
        Box(Modifier.matchParentSize().clickable { expanded = true })
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            val cols = columns.coerceAtLeast(1)
            options.chunked(cols).forEach { rowItems ->
                Row {
                    rowItems.forEach { (code, label) ->
                        val isSel = code == selected
                        Box(
                            Modifier
                                .width(cellWidth)
                                .background(if (isSel) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                                .clickable {
                                    onSelect(code)
                                    expanded = false
                                }
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                        ) {
                            Text(
                                label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                color = if (isSel) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    repeat(cols - rowItems.size) { Spacer(Modifier.width(cellWidth)) }
                }
            }
        }
    }
}

@Composable
private fun LangRow(selected: String, options: List<Lang>, onSelect: (String) -> Unit) {
    val isFa = LocalStrings.current.isFa
    val items = options.map { lang ->
        val label = when {
            lang.code == "auto" && !isFa -> "Auto-detect"
            lang.code == "auto" && isFa -> "تشخیص خودکار"
            isFa -> lang.label
            else -> when (lang.code) {
                "fa" -> "Persian"
                "ar" -> "Arabic"
                else -> lang.english.ifBlank { lang.label }
            }
        }
        lang.code to label
    }
    SettingsDropdown(selected = selected, options = items, onSelect = onSelect)
}

@Composable
private fun ModelManageRow(
    m: ModelEntity,
    index: Int,
    isFa: Boolean,
    appLang: String,
    costLabel: String,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    val showCost = costLabel.isNotBlank() && !costLabel.contains("نامشخص") && !costLabel.contains("Unknown", ignoreCase = true)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Switch(
                    checked = m.enabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.scale(0.8f),
                )
                Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Text(
                        (index + 1).localize(appLang),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    m.modelName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = onMoveUp, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Move Up", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onMoveDown, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Move Down", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = if (isFa) "حذف" else "Delete", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                }
            }
            if (showCost) {
                Text(
                    costLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun AddModelDialog(
    isFa: Boolean,
    ttsMode: Boolean,
    onDismiss: () -> Unit,
    onAdd: (name: String, text: Boolean, vision: Boolean, tts: Boolean) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var text by remember { mutableStateOf(!ttsMode) }
    var vision by remember { mutableStateOf(!ttsMode) }
    var tts by remember { mutableStateOf(ttsMode) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isFa) (if (ttsMode) "افزودن مدل TTS" else "افزودن مدل متنی") else (if (ttsMode) "Add TTS model" else "Add text model")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(if (isFa) "شناسه مدل (دقیق، بدون حدس)" else "Exact model id (no guessing)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!ttsMode) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = text, onCheckedChange = { text = it })
                        Text(if (isFa) "متن" else "Text")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = vision, onCheckedChange = { vision = it })
                        Text(if (isFa) "تصویر / OCR" else "Vision / OCR")
                    }
                } else {
                    Text(if (isFa) "این مدل فقط برای TTS علامت می‌خورد." else "This model will be marked TTS-only.")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank()) {
                        if (ttsMode) onAdd(name.trim(), false, false, true)
                        else onAdd(name.trim(), text, vision, tts)
                    }
                },
            ) { Text(if (isFa) "افزودن" else "Add") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(if (isFa) "انصراف" else "Cancel") }
        },
    )
}

@Composable
private fun AddKeyDialog(onDismiss: () -> Unit, onAdd: (String, String) -> Unit) {
    var label by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    val isFa = LocalStrings.current.isFa

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isFa) "افزودن کلید API" else "Add API Key") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(if (isFa) "نام یا برچسب کلید" else "Name or label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text(if (isFa) "کلید API" else "API key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { if (secret.isNotBlank()) onAdd(label.ifBlank { if (isFa) "کلید" else "Key" }, secret.trim()) }) {
                Text(if (isFa) "ذخیره" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(if (isFa) "انصراف" else "Cancel") }
        },
    )
}


@Composable
private fun ApiKeyGuide(isFa: Boolean) {
    val context = LocalContext.current
    // One caption for every six seconds of the clip.
    val captions = if (isFa) listOf(
        "در سایت aistudio.google.com دکمه‌ی Create API key را بزنید.",
        "فهرست پروژه‌ها را باز کنید و Create project را بزنید.",
        "برای پروژه یک اسم بنویسید و Create project را بزنید.",
        "پروژه‌ی تازه انتخاب شده است. Create key را بزنید.",
        "کلید ساخته شد. با دکمه‌ی کپی آن را بردارید و به کسی ندهید.",
        "در برنامه به «تنظیمات» بروید و «جمینی» را باز کنید.",
        "«تنظیمات کلیدهای API» را باز کنید.",
        "«افزودن کلید» را بزنید.",
        "یک نام دلخواه بنویسید و در کادر «کلید API» نگه دارید تا گزینه‌ی چسباندن بیاید.",
        "کلید را که چسباندید، «ذخیره» را بزنید. تمام!",
    ) else listOf(
        "On aistudio.google.com, tap “Create API key”.",
        "Open the project list and tap “Create project”.",
        "Name the project, then tap “Create project”.",
        "With the new project selected, tap “Create key”.",
        "Your key is ready. Copy it and keep it private.",
        "In the app, go to Settings and open “Gemini”.",
        "Open “API key settings”.",
        "Tap “Add key”.",
        "Type any name, then long-press the “API key” box to paste.",
        "With the key pasted, tap “Save”. Done!",
    )
    var at by remember { mutableStateOf(0) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            if (isFa) "• وارد سایت aistudio.google.com شوید و با حساب گوگل وارد شوید.\n• اگر در ایران هستید، اول فیلترشکن را روشن کنید.\n• دست‌کم ۶ کلید رایگان بسازید و هر کدام را از یک پروژه‌ی جدا بگیرید. سهمیه برای هر پروژه جداست، پس بیشتر می‌توانید استفاده کنید.\n• کلیدها را به هیچ‌کس ندهید."
            else "• Go to aistudio.google.com and sign in with a Google account.\n• If the site is blocked where you are (for example in Iran), turn on a VPN first.\n• Make at least 6 free keys, each in a different project. Quota is counted per project, so you get more of it.\n• Never share your keys.",
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(onClick = {
            runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://aistudio.google.com/apikey"))) }
        }) { Text(if (isFa) "باز کردن سایت" else "Open the site") }
        LoopingVideo(app.pdfreader.R.raw.api_key_guide, Modifier.height(460.dp).aspectRatio(720f / 1420f)) { ms -> at = (ms / 6000).coerceIn(0, captions.lastIndex) }
        Text(captions[at], modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontWeight = FontWeight.SemiBold)
    }
}
