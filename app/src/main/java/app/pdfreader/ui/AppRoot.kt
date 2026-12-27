package app.pdfreader.ui

import app.pdfreader.ReaderApp
import android.content.Context
import androidx.compose.runtime.remember
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.pdfreader.R

@Composable
fun AppRoot(vm: AppViewModel) {
    val context = LocalContext.current
    val aiVm: AiViewModel = viewModel()
    val reader by vm.reader.collectAsStateWithLifecycle()
    val docs by vm.documents.collectAsStateWithLifecycle()
    val handouts by aiVm.handouts.collectAsStateWithLifecycle()
    val ai by aiVm.ui.collectAsStateWithLifecycle()
    val aiHidden by aiVm.hidden.collectAsStateWithLifecycle()
    val bg by aiVm.bg.collectAsStateWithLifecycle()
    val rs by aiVm.settings.collectAsStateWithLifecycle()
    val readCtrl = remember { (context.applicationContext as ReaderApp).container.readAloud }
    val pomodoro = remember { PomodoroManager.create(context) }
    var screen by rememberSaveable { mutableStateOf("library") }
    // First Back while the player is active stops playback and keeps the current PDF open.
    // A second Back exits the reader, preventing accidental returns to the library.
    val handleReaderBack = {
        if (readCtrl.state.value.active) {
            readCtrl.stop()
        } else {
            aiVm.leaveReader()
            vm.closeReader()
            screen = "library"
        }
    }
    // Opens a generated handout / translation PDF in the reader.
    val openHandout: (app.pdfreader.data.HandoutEntity) -> Unit = { h ->
        try {
            val f = java.io.File(h.pdfPath)
            if (f.exists()) {
                // Files made before the speech sidecar existed: draw the PDF again from the saved markdown.
                if (!java.io.File(f.path + app.pdfreader.data.MarkdownPdf.SPEECH_SIDECAR_SUFFIX).exists() && h.markdown.isNotBlank()) {
                    try {
                        val rtl = h.markdown.any { it.code in 0x0600..0x06FF }
                        val word = if (h.kind == "translation") (if (rtl) "ترجمه" else "Translation") else (if (rtl) "جزوه" else "Handout")
                        val sub = if (rtl) "$word · صفحات ${h.fromPage + 1} تا ${h.toPage + 1}" else "$word · pages ${h.fromPage + 1}–${h.toPage + 1}"
                        app.pdfreader.data.MarkdownPdf.render(h.markdown, f, title = "${h.docName.bookTitle()}\n$sub", rtl = rtl, fontScale = app.pdfreader.data.MarkdownPdf.fontScale(rs.pdfFont))
                    } catch (_: Exception) {}
                }
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    context, context.packageName + ".files", f
                )
                screen = "reader"
                vm.openDocument(uri)
            }
        } catch (_: Exception) {}
    }

    // Set by the welcome tour: open Settings with the "API key" help card expanded.
    var apiGuideRequested by rememberSaveable { mutableStateOf(false) }
    val introPrefs = remember(context) { context.getSharedPreferences("mindpage_first_run", Context.MODE_PRIVATE) }
    // rememberSaveable: rotating the phone during the tour must not drop it, while the pref below makes it a one-time tour.
    var showFirstRun by rememberSaveable { mutableStateOf(!introPrefs.getBoolean("completed", false)) }
    LaunchedEffect(showFirstRun) {
        if (showFirstRun) introPrefs.edit().putBoolean("completed", true).apply()
    }
    // First-run demo over the real screens: seed the bundled sample into Recent.
    var demoHighlight by remember { mutableStateOf<List<app.pdfreader.tts.NRect>>(emptyList()) }
    var demoRadial by remember { mutableStateOf<Boolean?>(null) }
    var demoContinueCenter by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    var demoFabCenter by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    var demoToolCenters by remember { mutableStateOf<Map<String, androidx.compose.ui.geometry.Offset>>(emptyMap()) }
    var demoMore by remember { mutableStateOf<Boolean?>(null) }
    var demoMoreSpotlight by remember { mutableStateOf<String?>(null) }
    var demoBarsHidden by remember { mutableStateOf(false) }
    var sampleUri by remember { mutableStateOf<Uri?>(null) }
    LaunchedEffect(showFirstRun) {
        if (showFirstRun) {
            sampleUri = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    val dir = java.io.File(context.filesDir, "imported/demo").apply { mkdirs() }
                    val f = java.io.File(dir, "MindPage-Sample-Chapter.pdf")
                    if (!f.exists() || f.length() == 0L) {
                        context.assets.open("demo/MindPage-Sample-Chapter.pdf").use { input ->
                            f.outputStream().use { input.copyTo(it) }
                        }
                    }
                    Uri.fromFile(f)
                } catch (_: Exception) { null }
            }
            sampleUri?.let { vm.seedSample(it, "MindPage-Sample-Chapter") }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
                // ignore: still readable for this session
            }
            screen = "reader"
            vm.openDocument(uri)
        }
    }

    // What a pulled-down task made: the PDF of a finished handout / translation, otherwise its sheet again.
    val openAiFinished: () -> Unit = {
        val d = ai as? AiUi.Done
        val h = d?.handoutId?.let { id -> handouts.firstOrNull { it.id == id } }
        if (h != null) { aiVm.dismissResult(); openHandout(h) } else aiVm.showSheet()
    }
    val openAiFinishedNow by androidx.compose.runtime.rememberUpdatedState(openAiFinished)
    // The "ready" notification was tapped.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        var seen = app.pdfreader.ai.AiJobBridge.openRequests.value
        app.pdfreader.ai.AiJobBridge.openRequests.collect { n ->
            if (n > seen) { seen = n; openAiFinishedNow() }
        }
    }

        // If AI result / loading sheet is open, system Back only closes it — stay on the book page.
    BackHandler(enabled = reader !is ReaderState.Closed && ai !is AiUi.Idle && !aiHidden) {
        // A running task is only pulled down (it goes on); cancelling is the button or the cross.
        if (ai is AiUi.Loading || ai is AiUi.Streaming) aiVm.hideSheet()
        else aiVm.dismissResult()
    }
    // Back from Settings/Usage returns to the still-open reader when Settings was opened
    // from a book. Never close the PDF just to show Settings.
    BackHandler(enabled = screen == "usage") { screen = "settings" }
    BackHandler(enabled = screen == "settings") {
        apiGuideRequested = false
        screen = if (reader is ReaderState.Open) "reader" else "library"
    }
    BackHandler(enabled = reader !is ReaderState.Closed && screen == "reader" && (ai is AiUi.Idle || aiHidden)) {
        handleReaderBack()
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
        when (val r = reader) {
            ReaderState.Closed -> when (screen) {
                "usage" -> UsageScreen(aiVm, onBack = { screen = "settings" })
                else -> LibraryScreen(
                    docs = docs,
                    handouts = handouts,
                    onOpenPicker = { picker.launch(arrayOf("application/pdf")) },
                    onOpen = { screen = "reader"; vm.openDocument(Uri.parse(it.uri)) },
                    onToggleFavorite = vm::toggleFavorite,
                    onRemove = vm::removeFromList,
                    onDeleteHandout = aiVm::deleteHandout,
                    onOpenHandout = openHandout,
                    onOpenSettings = { screen = "settings" },
                    onOpenUsage = { screen = "usage" },
                    // Settings opens inside the library screen, so the bottom bar (Recent / Shelf / Settings / Me) stays.
                    settingsOpen = screen == "settings",
                    onCloseSettings = { apiGuideRequested = false; if (screen == "settings") screen = "library" },
                    pomodoro = pomodoro,
                    onContinueBounds = { demoContinueCenter = it },
                    settingsContent = {
                        SettingsScreen(
                            aiVm, pomodoro,
                            onBack = { apiGuideRequested = false; screen = "library" },
                            onUsage = { screen = "usage" },
                            startSection = if (apiGuideRequested) 9 else -1,
                            embedded = true,
                        )
                    },
                )
            }
            ReaderState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.opening))
                }
            }
            is ReaderState.Error -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(stringResource(r.message), textAlign = TextAlign.Center)
                    Button(onClick = vm::closeReader) { Text(stringResource(R.string.back)) }
                }
            }
            is ReaderState.Open -> if (screen == "settings") {
                SettingsScreen(aiVm, pomodoro, onBack = { apiGuideRequested = false; screen = "reader" }, onUsage = { screen = "usage" }, startSection = if (apiGuideRequested) 9 else -1)
            } else if (screen == "usage") {
                UsageScreen(aiVm, onBack = { screen = "settings" })
            } else ReaderScreen(
                state = r,
                favorite = docs.firstOrNull { it.uri == r.uri }?.favorite ?: false,
                onBack = handleReaderBack,
                onToggleFavorite = { docs.firstOrNull { it.uri == r.uri }?.let(vm::toggleFavorite) },
                onProgress = { page, offset -> vm.saveProgress(r.uri, page, offset) },
                ai = if (aiHidden) AiUi.Idle else ai,
                bilingual = rs.bilingual,
                onBilingual = aiVm::setBilingual,
                onAiTask = { task, page, force -> aiVm.runPageTask(r.doc, r.uri, page, task, force) },
                onRangeSummary = { f, t, force -> aiVm.runRangeSummary(r.doc, r.uri, f, t, force) },
                onRangeTranslate = { f, t, force -> aiVm.runRangeTranslate(r.doc, r.uri, f, t, force) },
                onAiDismiss = aiVm::dismissResult,
                onAiHide = aiVm::hideSheet,
                onAiCancel = aiVm::cancelTask,
                onAiNextModel = aiVm::nextModel,
                onOpenSettings = {
                    readCtrl.stop()
                    aiVm.leaveReader()
                    screen = "settings"
                },
                demoHighlight = demoHighlight,
                demoRadialOpen = demoRadial,
                demoActive = showFirstRun,
                onDemoFabBounds = { demoFabCenter = it },
                onDemoToolBounds = { id, center ->
                    val prev = demoToolCenters[id]
                    if (prev == null || kotlin.math.abs(prev.x - center.x) > 1f ||
                        kotlin.math.abs(prev.y - center.y) > 1f
                    ) demoToolCenters = demoToolCenters + (id to center)
                },
                demoMoreOpen = demoMore,
                demoMoreSpotlight = demoMoreSpotlight,
                demoBarsHidden = demoBarsHidden,
            )
        }
        // The sheet of a running / finished task when no book is on screen (library, settings): same sheet, same buttons.
        if (!(reader is ReaderState.Open && screen == "reader")) {
            AiResultScreen(
                state = if (aiHidden) AiUi.Idle else ai,
                bilingual = rs.bilingual,
                onBilingualChange = aiVm::setBilingual,
                onDismiss = aiVm::dismissResult,
                onHide = aiVm::hideSheet,
                onCancel = aiVm::cancelTask,
            )
            BackHandler(enabled = ai !is AiUi.Idle && !aiHidden) {
                if (ai is AiUi.Loading || ai is AiUi.Streaming) aiVm.hideSheet() else aiVm.dismissResult()
            }
        }
        // The half-pill on the left edge: what is being made, whatever screen is open.
        AiJobPill(ai = ai, hidden = aiHidden, onTap = { openAiFinished() })
        QuizJobPill(below = aiHidden && ai !is AiUi.Idle, onTap = { request ->
            QuizJob.restore = request
            screen = "reader"
            if ((reader as? ReaderState.Open)?.uri != request.docUri) vm.openDocument(android.net.Uri.parse(request.docUri))
        })
        // The countdown always runs; the tomato itself is shown only on the PDF page.
        PomodoroTicker(pomodoro)
        if (screen == "reader" && reader is ReaderState.Open) {
            PomodoroFloatingWidget(pomodoro)
        }
        if (showFirstRun) {
            DemoTour(
                fa = rs.appLanguage == "fa",
                sampleUri = sampleUri,
                continueCenter = demoContinueCenter,
                fabCenter = demoFabCenter,
                toolCenters = demoToolCenters,
                onOpenSample = { uri -> screen = "reader"; vm.openDocument(uri) },
                onHighlight = { demoHighlight = it },
                onRadial = { demoRadial = it },
                onMore = { demoMore = it },
                onMoreSpotlight = { demoMoreSpotlight = it },
                onBarsHidden = { demoBarsHidden = it },
                onFinish = {
                    introPrefs.edit().putBoolean("completed", true).apply()
                    showFirstRun = false
                    demoHighlight = emptyList(); demoRadial = null; demoMore = null; demoMoreSpotlight = null; demoBarsHidden = false
                    aiVm.leaveReader(); vm.closeReader(); screen = "library"
                },
                onOpenGuide = {
                    introPrefs.edit().putBoolean("completed", true).apply()
                    showFirstRun = false
                    demoHighlight = emptyList(); demoRadial = null; demoMore = null; demoMoreSpotlight = null; demoBarsHidden = false
                    aiVm.leaveReader(); vm.closeReader()
                    apiGuideRequested = true
                    screen = "settings"
                },
            )
        }
        }
    }
}
