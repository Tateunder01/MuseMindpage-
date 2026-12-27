package app.pdfreader.ui
import app.pdfreader.ui.l10n.tr
import kotlinx.coroutines.ensureActive
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.verticalScroll
import android.content.pm.ActivityInfo
import android.app.Activity

import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.CompositionLocalProvider

import app.pdfreader.R
import app.pdfreader.ReaderApp
import app.pdfreader.ui.l10n.LocalAppLanguage
import app.pdfreader.ui.l10n.LocalStrings
import app.pdfreader.ui.l10n.localize
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

import androidx.compose.ui.text.style.TextOverflow

import app.pdfreader.tts.NRect
import app.pdfreader.ai.SmartHighlightColors
import app.pdfreader.ai.SmartHighlightService
import app.pdfreader.ai.SmartHl
import app.pdfreader.ai.SmartPage
import app.pdfreader.data.Annot
import app.pdfreader.data.HIGHLIGHT_COLORS
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import java.util.UUID
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape as RoundShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.pdfreader.data.markerPoint
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.foundation.Canvas
import app.pdfreader.tts.ReadMode
import androidx.compose.material3.FloatingActionButton
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import android.widget.Toast
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ScreenLockLandscape
import androidx.compose.material.icons.filled.ScreenLockPortrait
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.pdfreader.ai.AiTask
import app.pdfreader.core.pdf.PdfDocument
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
private const val MAX_SCALE = 5f
private const val DOUBLE_TAP_SCALE = 2.5f

/** Distinguishes a real tap from a scroll/pinch before toggling reader chrome. */
private enum class ReaderTouchOutcome { Tap, Drag, MultiTouch, Cancelled }

private val InvertMatrix = ColorMatrix(
    floatArrayOf(
        -1f, 0f, 0f, 0f, 255f,
        0f, -1f, 0f, 0f, 255f,
        0f, 0f, -1f, 0f, 255f,
        0f, 0f, 0f, 1f, 0f,
    )
)

enum class PageViewMode { Continuous, Single }

/** Where the reader was (page + fraction of the page scrolled) before the screen width changed. */
private class PosSnap {
    var index = 0
    var frac = 0f
    var width = 0
    var valid = false
}

private data class MoreRow(
    val id: String,
    val icon: AppIcon,
    val label: String,
    val action: () -> Unit,
)

@OptIn(FlowPreview::class, ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ReaderScreen(
    state: ReaderState.Open,
    favorite: Boolean,
    onBack: () -> Unit,
    onToggleFavorite: () -> Unit,
    onProgress: (page: Int, offset: Int) -> Unit,
    ai: AiUi,
    bilingual: Boolean,
    onBilingual: (Boolean) -> Unit,
    onAiTask: (AiTask, Int, Boolean) -> Unit,
    onRangeSummary: (Int, Int, Boolean) -> Unit,
    onRangeTranslate: (Int, Int, Boolean) -> Unit = { _, _, _ -> },
    onAiDismiss: () -> Unit,
    onAiHide: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onAiCancel: () -> Unit = {},
    onAiNextModel: () -> Unit = {},
    demoHighlight: List<NRect> = emptyList(),
    demoRadialOpen: Boolean? = null,
    demoActive: Boolean = false,
    onDemoFabBounds: (androidx.compose.ui.geometry.Offset) -> Unit = {},
    // Demo tour: stable tool id -> measured center (absolute px, RTL-safe).
    onDemoToolBounds: (String, androidx.compose.ui.geometry.Offset) -> Unit = { _, _ -> },
    demoMoreOpen: Boolean? = null,
    // Demo tour: which More-sheet row to ring ("rangehandout"/"rangetranslate").
    demoMoreSpotlight: String? = null,
    // Demo reading-highlight sub-phase: hide top/side bars for a clean page.
    demoBarsHidden: Boolean = false,
    onDemoMoreRowBounds: (String, androidx.compose.ui.geometry.Offset) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val uiStr = LocalStrings.current
    val ctrl = remember { (context.applicationContext as ReaderApp).container.readAloud }
    val read by ctrl.state.collectAsStateWithLifecycle()
    val chat: ChatViewModel = viewModel()
    var chatOpen by remember { mutableStateOf(false) }
    // Live voice conversation about the current page (Gemini Live).
    val live: LiveViewModel = viewModel()
    val liveUi by live.ui.collectAsStateWithLifecycle()
    var livePage by remember { mutableStateOf(0) }
    val startLive = { p: Int ->
        ctrl.stop()
        live.start(state.doc, state.uri, p, state.name)
    }
    // The microphone is required; Bluetooth access (Android 12+) lets the conversation use AirPods and other wireless headsets.
    val micPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        if (result[android.Manifest.permission.RECORD_AUDIO] == true ||
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) startLive(livePage)
        else Toast.makeText(
            context,
            if (uiStr.isFa) "برای گفت‌وگوی صوتی باید دسترسی میکروفون را بدهید." else "Microphone access is needed for live voice.",
            Toast.LENGTH_LONG,
        ).show()
    }
    val onLiveClick = { p: Int ->
        livePage = p
        val wanted = ArrayList<String>()
        fun missing(perm: String) = androidx.core.content.ContextCompat.checkSelfPermission(context, perm) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (missing(android.Manifest.permission.RECORD_AUDIO)) wanted.add(android.Manifest.permission.RECORD_AUDIO)
        if (android.os.Build.VERSION.SDK_INT >= 31 && missing(android.Manifest.permission.BLUETOOTH_CONNECT)) {
            wanted.add(android.Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (wanted.isEmpty()) startLive(p) else micPermission.launch(wanted.toTypedArray())
    }
    // The microphone is released when the app goes to the background, and Back ends the conversation.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) live.stop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    BackHandler(enabled = liveUi.phase != LivePhase.OFF) { live.stop() }
    // Tap-to-translate: with this on, tapping a paragraph shows its translation right under it.
    var tapTranslate by remember { mutableStateOf(false) }
    var paraCard by remember { mutableStateOf<ParaCard?>(null) }
    var rangeOpen by remember { mutableStateOf(false) }
    var rangeTrOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val doc = state.doc
    val container = remember { (context.applicationContext as ReaderApp).container }
    val clipboard = LocalClipboardManager.current

    // highlights and notes of this document (kept in a small file next to the app data)
    val annots = remember(state.uri) { mutableStateListOf<Annot>() }
    LaunchedEffect(state.uri) {
        val saved = container.annotations.load(state.uri)
        annots.clear()
        annots.addAll(saved)
    }
    // Smart Highlights (AI importance highlights) of this document: separate from the user's own highlights above.
    val smartPages = remember(state.uri) { androidx.compose.runtime.mutableStateMapOf<Int, SmartPage>() }
    var smartBusy by remember { mutableStateOf(false) }
    var smartClearConfirm by remember { mutableStateOf(false) }
    LaunchedEffect(state.uri) {
        val saved = container.smartHighlight.load(state.uri)
        smartPages.clear()
        smartPages.putAll(saved)
    }
    val selection = remember(state.uri) {
        SelectionController(container.pdfiumText, state.uri, scope) { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }
    var selecting by remember { mutableStateOf(false) }
    // Screen Y (px) of the last selection touch — used to float the toolbar near the selection
    var selectionAnchorY by remember { mutableFloatStateOf(0f) }
    var magnifierVisible by remember { mutableStateOf(false) }
    var magnifierPage by remember { mutableIntStateOf(-1) }
    var magnifierX by remember { mutableFloatStateOf(0.5f) }
    var magnifierY by remember { mutableFloatStateOf(0.5f) }
    var magnifierTouchX by remember { mutableFloatStateOf(0f) }
    var magnifierTouchY by remember { mutableFloatStateOf(0f) }
    var dictionaryWord by remember { mutableStateOf<String?>(null) }
    var activeAnnot by remember { mutableStateOf<Annot?>(null) }
    var noteOpen by remember { mutableStateOf(false) }
    var selectionTranslation by remember { mutableStateOf<String?>(null) }
    var selectionTranslationError by remember { mutableStateOf<String?>(null) }
    var selectionTranslationBusy by remember { mutableStateOf(false) }
    var listOpen by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf(listOf<Pair<Int,String>>()) }
    var searchBusy by remember { mutableStateOf(false) }
    var searchIndex by remember { mutableIntStateOf(0) }
    fun persistAnnots() {
        val snapshot = annots.toList()
        scope.launch { container.annotations.save(state.uri, snapshot) }
    }
    fun commitSelection(color: Int, note: String, kind: Int = 0) {
        val s = selection.sel ?: return
        val rects = selection.rects()
        if (rects.isEmpty()) return
        annots.add(Annot(UUID.randomUUID().toString(), s.page, color, rects, selection.text(), note.trim(), System.currentTimeMillis(), kind))
        persistAnnots()
        selection.clear()
    }
    val listState = rememberLazyListState(state.startPage, state.startOffset)
    var autoScroll by remember { mutableStateOf(false) }
    var autoSpeed by rememberSaveable { mutableStateOf(3) }
    val speedUnit = with(androidx.compose.ui.platform.LocalDensity.current) { 10.dp.toPx() }
    LaunchedEffect(autoScroll, autoSpeed) {
        if (!autoScroll) return@LaunchedEffect
        var last = androidx.compose.runtime.withFrameNanos { it }
        var owed = 0f
        while (true) {
            val now = androidx.compose.runtime.withFrameNanos { it }
            owed += autoSpeed * speedUnit * ((now - last) / 1e9f)
            last = now
            if (owed >= 1f) {
                try {
                    listState.scrollBy(owed)
                    owed = 0f
                } catch (e: kotlinx.coroutines.CancellationException) {
                    // A finger on the page takes over; carry on shortly after it lets go.
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    kotlinx.coroutines.delay(1500)
                    owed = 0f
                    last = androidx.compose.runtime.withFrameNanos { it }
                }
            }
        }
    }
    val pagerState = rememberPagerState(
        initialPage = state.startPage.coerceIn(0, (doc?.pageCount ?: 1) - 1),
        pageCount = { doc?.pageCount ?: 1 },
    )

    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var barsVisible by remember { mutableStateOf(true) }
    val readerSettings = container.settings.state.collectAsState().value
    val night = readerSettings.nightMode
    var moreOpen by remember { mutableStateOf(false) }
    var radialMenuExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(demoRadialOpen) { demoRadialOpen?.let { if (it) barsVisible = true; radialMenuExpanded = it } }
    LaunchedEffect(demoMoreOpen) { demoMoreOpen?.let { moreOpen = it } }
    LaunchedEffect(demoBarsHidden, demoActive) {
        if (demoBarsHidden) barsVisible = false
        else if (demoActive) barsVisible = true
    }
    val studyMode = readerSettings.studyMode
    val pageViewMode = runCatching { PageViewMode.valueOf(readerSettings.pageViewMode) }.getOrDefault(PageViewMode.Continuous)
    val screenOrientation = readerSettings.screenOrientation
    val activity = LocalContext.current as? Activity
    androidx.compose.runtime.DisposableEffect(screenOrientation) {
        val act = activity
        if (act != null) {
            act.requestedOrientation = when (screenOrientation) {
                "portrait" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                "landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                else -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR // true auto-rotate with device
            }
        }
        onDispose { }
    }

    var studyTool by rememberSaveable(
        stateSaver = androidx.compose.runtime.saveable.Saver<StudyTool?, String>(
            save = { it?.name ?: "" },
            restore = { name -> runCatching { StudyTool.valueOf(name) }.getOrNull() },
        ),
    ) { mutableStateOf<StudyTool?>(null) }
    var quizOpen by remember { mutableStateOf(false) }
    var quizConfig by remember { mutableStateOf<QuizConfig?>(null) }
    LaunchedEffect(QuizJob.restore, state.uri) {
        val r = QuizJob.restore
        if (r != null && r.docUri == state.uri) {
            quizConfig = if (r.external) r.config else null
            studyTool = StudyTool.Quiz
        }
    }
    val rtlRoot = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl
    val padPx = with(LocalDensity.current) { PAGE_SIDE_PAD.toPx() }
    val padVPx = with(LocalDensity.current) { 6.dp.toPx() }
    val flipHPadPx = with(LocalDensity.current) { 2.dp.toPx() }
    var menuOpen by remember { mutableStateOf(false) }
    var pageGridOpen by remember { mutableStateOf(false) }
    var jumpOpen by remember { mutableStateOf(false) }
    // Track page for single/flip pager modes (kept in sync with pagerState)
    var pagerPageIndex by remember { mutableIntStateOf(state.startPage.coerceAtLeast(0)) }
    // Continuous mode: page under viewport center (1-based). Updated via snapshotFlow so the
    // side indicator and AI actions (translate/summary) track scroll, not the open-page only.
    var continuousPage1 by remember { mutableIntStateOf(state.startPage.coerceAtLeast(0) + 1) }
    // Pending jump request (1-based). Applied by the active view mode.
    var pendingJumpPage by remember { mutableIntStateOf(-1) }

    // Keep pagerPageIndex in sync
    LaunchedEffect(pagerState.currentPage) {
        pagerPageIndex = pagerState.currentPage
    }

    // Continuous: recompute focused page whenever first-visible index/offset or layout changes
    LaunchedEffect(listState, pageViewMode) {
        if (pageViewMode != PageViewMode.Continuous) return@LaunchedEffect
        snapshotFlow {
            // Read scroll state so emissions fire on every scroll tick
            val first = listState.firstVisibleItemIndex
            val offset = listState.firstVisibleItemScrollOffset
            val info = listState.layoutInfo
            Triple(first, offset, info.visibleItemsInfo.map { Triple(it.index, it.offset, it.size) })
        }.collect { (first, _, items) ->
            if (items.isEmpty()) {
                continuousPage1 = first + 1
                return@collect
            }
            val info = listState.layoutInfo
            val center = (info.viewportStartOffset + info.viewportEndOffset) / 2
            val hit = items.minByOrNull { (index, offset, size) ->
                val end = offset + size
                if (center in offset until end) 0
                else minOf(kotlin.math.abs(center - offset), kotlin.math.abs(center - end))
            }
            continuousPage1 = (hit?.first ?: first) + 1
        }
    }

    // 1-based page for UI + AI (translate, summary, study, chat)
    val currentPage = if (pageViewMode == PageViewMode.Continuous) {
        continuousPage1.coerceIn(1, (doc?.pageCount ?: 1).coerceAtLeast(1))
    } else {
        (pagerPageIndex + 1).coerceIn(1, (doc?.pageCount ?: 1).coerceAtLeast(1))
    }

    // Apply pending jump in the active mode
    LaunchedEffect(pendingJumpPage, pageViewMode) {
        val n = pendingJumpPage
        if (n < 0) return@LaunchedEffect
        val idx = (n - 1).coerceIn(0, (doc?.pageCount ?: 1) - 1)
        try {
            if (pageViewMode == PageViewMode.Continuous) {
                listState.scrollToItem(idx)
            } else {
                pagerState.scrollToPage(idx)
                pagerPageIndex = idx
            }
        } catch (_: Throwable) {}
        pendingJumpPage = -1
    }

    
    // While reading aloud, the PDF follows the page that is being read.
    // Bars (top chrome + side ribbon) auto-hide after a few seconds, including during read-aloud.
    LaunchedEffect(barsVisible, menuOpen, moreOpen, radialMenuExpanded, demoActive, demoBarsHidden) {
        if (demoBarsHidden) barsVisible = false
        else if (demoActive) barsVisible = true
        else if (barsVisible && !menuOpen && !moreOpen && !radialMenuExpanded) {
            delay(4_000)
            barsVisible = false
        }
    }
    // Reading view: while the bars are hidden the phone's own status bar is hidden too, so the page is full screen and
    // only the small battery percentage (drawn below) stays at the top. It comes back with the bars and when leaving.
    val hostView = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(barsVisible, hostView) {
        val w = (hostView.context as? android.app.Activity)?.window
        val c = w?.let { androidx.core.view.WindowCompat.getInsetsController(it, hostView) }
        if (c != null) {
            c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (barsVisible) c.show(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            else c.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars())
        }
        onDispose { }
    }
    DisposableEffect(hostView) {
        onDispose {
            val w = (hostView.context as? android.app.Activity)?.window
            if (w != null) androidx.core.view.WindowCompat.getInsetsController(w, hostView)
                .show(androidx.core.view.WindowInsetsCompat.Type.statusBars())
        }
    }
    // leaving the reader ends read-aloud completely (player, audio requests, preparation of the next pages)
    DisposableEffect(ctrl) { onDispose { ctrl.stop() } }
    // The page being read that the view has already scrolled to (-1 = none yet). The "keep the spoken line on
    // screen" scroll below waits for it: two scrolls running at once used to cancel each other and left the
    // view on the PREVIOUS page when a page was finished.
    var followedPage by remember { mutableIntStateOf(-1) }
    LaunchedEffect(read.page, read.active, pageViewMode) {
        if (!read.active) { followedPage = -1; return@LaunchedEffect }
        val target = read.page
        if (target !in 0 until (doc?.pageCount ?: 0)) return@LaunchedEffect
        followedPage = -1
        try {
            if (pageViewMode == PageViewMode.Continuous) {
                // Starting playback on a page that is already on screen must not yank the
                // reader to the top of that page. Follow only when the spoken page is off-screen.
                val alreadyVisible = listState.layoutInfo.visibleItemsInfo.any { it.index == target }
                if (!alreadyVisible) {
                    listState.animateScrollToItem(target)
                    if (listState.layoutInfo.visibleItemsInfo.none { it.index == target }) {
                        listState.scrollToItem(target)
                    }
                }
            } else {
                // Do not animate the pager when playback starts on its current page.
                if (pagerState.currentPage != target) {
                    pagerState.animateScrollToPage(target)
                    if (pagerState.currentPage != target) pagerState.scrollToPage(target)
                }
                pagerPageIndex = target
            }
            followedPage = target
        } catch (ignored: Throwable) {}
    }
    // While reading aloud, keep the spoken line on screen (not under the player, not off the edge).
    LaunchedEffect(read.highlight, followedPage) {
        try {
            val r = read.highlight.firstOrNull() ?: return@LaunchedEffect
            if (selecting) return@LaunchedEffect
            if (!read.active || followedPage != read.page) return@LaunchedEffect
            if (pageViewMode != PageViewMode.Continuous) return@LaunchedEffect
            val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == read.page } ?: return@LaunchedEffect
            val vh = (listState.layoutInfo.viewportEndOffset - listState.layoutInfo.viewportStartOffset).toFloat()
            if (vh > 0f) {
                val y = item.offset + r.t * item.size
                if (y < vh * 0.12f || y > vh * 0.55f) listState.animateScrollBy(y - vh * 0.25f)
            }
        } catch (ignored: Throwable) {}
    }
    // Page proportions start uniform (fast open) and are corrected as each page is rendered.
    val aspects = remember(doc) { mutableStateListOf<Float>().apply { addAll(state.aspects) } }

    // Screen point -> (page index, x fraction, y fraction), undoing zoom/pan.
    // Continuous uses LazyColumn item bounds; Single/Flip map onto the centered page in the pager.
    fun hitPage(p: Offset, w: Float, h: Float): Triple<Int, Float, Float>? {
        if (w <= 0f || h <= 0f) return null
        val ux = w / 2f + (p.x - w / 2f - offsetX) / scale
        val uy = h / 2f + (p.y - h / 2f) / scale

        if (pageViewMode != PageViewMode.Continuous) {
            val page = pagerState.currentPage.coerceIn(0, (doc.pageCount - 1).coerceAtLeast(0))
            val aspect = aspects.getOrElse(page) { 1.414f }.coerceAtLeast(0.3f)
            val hPad = 0f
            val contentW = (w - 2f * hPad).coerceAtLeast(1f)
            val contentH = h.coerceAtLeast(1f)
            // Fit page inside the pager cell (width-first, then center vertically).
            val pageW = contentW
            val pageH = (pageW * aspect)
            val left = hPad
            val top = ((contentH - pageH) / 2f).coerceAtLeast(0f)
            val nx = ((ux - left) / pageW).coerceIn(0f, 1f)
            val ny = ((uy - top) / pageH.coerceAtLeast(1f)).coerceIn(0f, 1f)
            return Triple(page, nx, ny)
        }

        val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { uy >= it.offset && uy < it.offset + it.size } ?: return null
        if (item.size <= 0) return null
        // Edge-to-edge continuous: no horizontal page padding.
        return Triple(
            item.index,
            (ux / w).coerceIn(0f, 1f),
            ((uy - item.offset) / item.size).coerceIn(0f, 1f),
        )
    }

    // Resume reading: remember the exact spot (page + pixel offset), debounced.
    // Continuous mode uses list scroll offset; pager modes store page index with offset 0.
    LaunchedEffect(listState, pageViewMode) {
        if (pageViewMode == PageViewMode.Continuous) {
            snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
                .debounce(600)
                .collect { (p, o) -> onProgress(p, o) }
        }
    }
    LaunchedEffect(pagerState, pageViewMode) {
        if (pageViewMode != PageViewMode.Continuous) {
            snapshotFlow { pagerState.currentPage }
                .debounce(400)
                .collect { p -> onProgress(p, 0) }
        }
    }
    DisposableEffect(listState, pagerState, pageViewMode) {
        onDispose {
            if (pageViewMode == PageViewMode.Continuous) {
                onProgress(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
            } else {
                onProgress(pagerState.currentPage, 0)
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(if (night) Color.Black else MaterialTheme.colorScheme.surfaceVariant)
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .clipToBounds()
                // keys include barsVisible + read.active so short-tap toggle does not close over a stale flag
                .pointerInput(state.uri, pageViewMode, barsVisible, read.active) {
                    // Long-press selection. It watches in the Initial pass (before the list and the zoom handler);
                    // once the long press is confirmed it consumes the rest of the gesture so the page does not scroll.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val gw = size.width.toFloat()
                        val gh = size.height.toFloat()
                        // 1) a drag on one of the two selection handles starts at once (no long press needed)
                        val grabbed = if (selection.sel == null) 0 else
                            hitPage(down.position, gw, gh)?.let { selection.grab(it.first, it.second, it.third, aspects.getOrElse(it.first) { 1.414f }) } ?: 0
                        if (grabbed != 0) {
                            selecting = true
                            selectionAnchorY = down.position.y
                            try {
                                down.consume()
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    val c = ev.changes.firstOrNull { it.id == down.id }
                                    ev.changes.forEach { it.consume() }
                                    if (c == null || !c.pressed) break
                                    selectionAnchorY = c.position.y
                                    magnifierTouchX = c.position.x
                                    magnifierTouchY = c.position.y
                                    hitPage(c.position, gw, gh)?.let {
                                        magnifierPage = it.first; magnifierX = it.second; magnifierY = it.third; magnifierVisible = true
                                        selection.moveHandle(grabbed, it.first, it.second, it.third)
                                    }
                                    if (pageViewMode == PageViewMode.Continuous) {
                                        if (c.position.y < 90f) listState.dispatchRawDelta(-18f)
                                        else if (c.position.y > gh - 90f) listState.dispatchRawDelta(18f)
                                    }
                                }
                            } finally {
                                selecting = false
                                magnifierVisible = false
                            }
                            return@awaitEachGesture
                        }
                        val slop = viewConfiguration.touchSlop
                        // A gesture ending without leaving touch-slop is a tap. Crossing touch-slop
                        // is a scroll/drag and MUST NOT toggle the top/side bars or the player.
                        // A timeout means the finger stayed down long enough for text selection.
                        val outcome: ReaderTouchOutcome? = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            var result = ReaderTouchOutcome.Cancelled
                            var waiting = true
                            while (waiting) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                val c = ev.changes.firstOrNull { it.id == down.id }
                                when {
                                    c == null -> { result = ReaderTouchOutcome.Cancelled; waiting = false }
                                    ev.changes.count { it.pressed } > 1 -> { result = ReaderTouchOutcome.MultiTouch; waiting = false }
                                    !c.pressed -> { result = ReaderTouchOutcome.Tap; waiting = false }
                                    (c.position - down.position).getDistance() > slop -> {
                                        result = ReaderTouchOutcome.Drag
                                        waiting = false
                                    }
                                }
                            }
                            result
                        }
                        if (outcome == null) {
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            selecting = true
                            selectionAnchorY = down.position.y
                            magnifierTouchX = down.position.x
                            magnifierTouchY = down.position.y
                            try {
                                selection.clear()
                                hitPage(down.position, w, h)?.let {
                                    magnifierPage = it.first; magnifierX = it.second; magnifierY = it.third; magnifierVisible = true
                                    selection.begin(it.first, it.second, it.third)
                                }
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    val c = ev.changes.firstOrNull { it.id == down.id }
                                    ev.changes.forEach { it.consume() }
                                    if (c == null || !c.pressed) break
                                    selectionAnchorY = c.position.y
                                    magnifierTouchX = c.position.x
                                    magnifierTouchY = c.position.y
                                    hitPage(c.position, w, h)?.let {
                                        magnifierPage = it.first; magnifierX = it.second; magnifierY = it.third; magnifierVisible = true
                                        selection.extend(it.first, it.second, it.third)
                                    }
                                    if (pageViewMode == PageViewMode.Continuous) {
                                        if (c.position.y < 90f) listState.dispatchRawDelta(-18f)
                                        else if (c.position.y > h - 90f) listState.dispatchRawDelta(18f)
                                    }
                                }
                            } finally {
                                selecting = false
                                magnifierVisible = false
                            }
                        } else if (outcome == ReaderTouchOutcome.Tap) {
                            // Only a completed tap toggles chrome. Dragging to scroll, pinching,
                            // and cancelled gestures leave the reader controls untouched.
                            val tapPos = down.position
                            if (paraCard != null) {
                                paraCard = null                       // a tap closes an open translation first
                            } else if (tapTranslate && selection.sel == null) {
                                val hit = hitPage(tapPos, gw, gh)
                                scope.launch {
                                    val paras = if (hit != null) ctrl.pageParagraphs(doc, state.uri, hit.first) else emptyList()
                                    val para = if (hit != null) paras.filter { it.contains(hit.second, hit.third) }.minByOrNull { it.area } else null
                                    if (hit == null || para == null) {
                                        // not on a paragraph: behave like a normal tap
                                        val show = !barsVisible
                                        barsVisible = show
                                        if (read.active) ctrl.setPanelExpanded(show)
                                    } else {
                                        // Only the tapped sentence: from its first to its last word on the page.
                                        val sentence = ctrl.sentenceAt(state.uri, hit.first, hit.second, hit.third)
                                        val top = sentence?.top ?: para.t
                                        val bottom = sentence?.bottom ?: para.b
                                        paraCard = ParaCard(hit.first, top, bottom, null, null, false, true)
                                        val tr = ctrl.translateParagraph(state.uri, hit.first, sentence?.text ?: para.text)
                                        val cur = paraCard
                                        if (cur != null && cur.loading && cur.page == hit.first && cur.bottom == bottom) {
                                            paraCard = ParaCard(hit.first, top, bottom, tr.text, tr.error, tr.rtl, false)
                                        }
                                    }
                                }
                            } else {
                                val show = !barsVisible
                                barsVisible = show
                                if (read.active) ctrl.setPanelExpanded(show)
                            }
                        }
                    }
                }
                .pointerInput(state.uri) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > 1f) {
                                scale = 1f
                                offsetX = 0f
                            } else {
                                scale = DOUBLE_TAP_SCALE
                            }
                        },
                        onTap = { pos ->
                            if (selection.sel != null) {
                                selection.clear()
                            } else {
                                val hit = hitPage(pos, size.width.toFloat(), size.height.toFloat())
                                val tapped = hit?.let { (pg, nx, ny) ->
                                    annots.lastOrNull { a ->
                                        a.page == pg && (a.rects.any { r ->
                                            nx >= r.l - 0.01f && nx <= r.r + 0.01f && ny >= r.t - 0.01f && ny <= r.b + 0.01f
                                        } || (a.note.isNotBlank() && a.markerPoint()?.let { (mx, my) ->
                                            kotlin.math.abs(nx - mx) < 0.05f && kotlin.math.abs((ny - my) * aspects.getOrElse(pg) { 1.414f }) < 0.05f
                                        } == true))
                                    }
                                }
                                if (tapped != null) {
                                    activeAnnot = tapped
                                }
                                // Chrome show/hide is handled in the Initial-pass short-tap path above
                                // so continuous/pager scrolling cannot eat the event.
                            }
                        },
                    )
                }
                .pointerInput(Unit) {
                    // Pinch-zoom + pan. Runs in the Initial pass so it can take over from the list
                    // only when two fingers are down or the page is already zoomed in.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val multi = event.changes.count { it.pressed } >= 2
                            if (!selecting && (multi || scale > 1f)) {
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                if (zoom != 1f || pan != Offset.Zero) {
                                    val newScale = (scale * zoom).coerceIn(1f, MAX_SCALE)
                                    scale = newScale
                                    val maxX = size.width * (newScale - 1f) / 2f
                                    offsetX = if (newScale <= 1f) 0f else (offsetX + pan.x).coerceIn(-maxX, maxX)
                                    listState.dispatchRawDelta(-pan.y / newScale)
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
        ) {
            val renderWidth = (constraints.maxWidth * maxOf(scale, 1f) * 2.2f).toInt().coerceIn(1200, 3200)
            val cache = remember(doc, renderWidth) {
                val maxBytes = (Runtime.getRuntime().maxMemory() / 4).toInt()
                object : LruCache<Int, Bitmap>(maxBytes) {
                    override fun sizeOf(key: Int, value: Bitmap): Int = value.byteCount
                }
            }
            // Rotation / width change: a page is as tall as the screen is wide, so the old pixel offset would land
            // somewhere else. Remember the page and the fraction of it that was scrolled, and return to that same
            // spot after the change. Zoom and pan are reset because they belonged to the old shape.
            val posSnap = remember { PosSnap() }
            val widthPx = constraints.maxWidth
            LaunchedEffect(widthPx, pageViewMode) {
                val widthChanged = posSnap.width != 0 && posSnap.width != widthPx
                if (widthChanged) { scale = 1f; offsetX = 0f }
                if (pageViewMode != PageViewMode.Continuous) {
                    posSnap.width = widthPx
                    posSnap.valid = false
                    return@LaunchedEffect
                }
                if (widthChanged && posSnap.valid) {
                    val newSize = (widthPx * aspects.getOrElse(posSnap.index) { 1.414f }).toInt()
                    try { listState.scrollToItem(posSnap.index, (posSnap.frac * newSize).toInt().coerceAtLeast(0)) } catch (_: Throwable) {}
                }
                posSnap.valid = false
                snapshotFlow {
                    val first = listState.firstVisibleItemIndex
                    val off = listState.firstVisibleItemScrollOffset
                    val size = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == first }?.size ?: 0
                    Triple(first, off, size)
                }.collect { (first, off, size) ->
                    if (size > 0) {
                        posSnap.index = first
                        posSnap.frac = (off.toFloat() / size).coerceIn(0f, 1f)
                        posSnap.width = widthPx
                        posSnap.valid = true
                    }
                }
            }
            if (pageViewMode == PageViewMode.Continuous) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offsetX
                        },
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                    contentPadding = PaddingValues(0.dp),
                ) {
                    items(count = doc.pageCount, key = { it }) { index ->
                        PageItem(
                            index = index,
                            aspect = aspects.getOrElse(index) { 1.414f },
                            onAspect = { i, a ->
                                if (i in aspects.indices && kotlin.math.abs(aspects[i] - a) > 0.01f) aspects[i] = a
                            },
                            doc = doc,
                            cache = cache,
                            renderWidth = renderWidth,
                            night = night,
                            highlight = if (demoHighlight.isNotEmpty() && index == 0) demoHighlight else if (read.active && read.page == index) read.highlight else emptyList(),
                            annots = annots.filter { it.page == index },
                            smart = if (readerSettings.smartHighlight) smartPages[index]?.items.orEmpty() else emptyList(),
                            selection = if (selection.sel?.page == index) selection.rects() else emptyList(),
                            handles = if (selection.sel?.page == index) selection.handles() else null,
                            wordHighlight = emptyList(),
                            paraCard = paraCard?.takeIf { it.page == index },
                            onDismissParaCard = { paraCard = null },
                        )
                    }
                }
                if (autoScroll) {
                    androidx.compose.material3.Surface(
                        modifier = Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 40.dp),
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shadowElevation = 6.dp,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { autoSpeed = (autoSpeed - 1).coerceAtLeast(1) }) { Text("−", fontSize = 22.sp) }
                            Text(autoSpeed.toString(), fontWeight = FontWeight.Bold)
                            TextButton(onClick = { autoSpeed = (autoSpeed + 1).coerceAtMost(10) }) { Text("+", fontSize = 22.sp) }
                            TextButton(onClick = { autoScroll = false }) { Text("✕") }
                        }
                    }
                }
            } else {
                // Single-page or flip-style horizontal pager (Google Books-like swipe)
                // pagerState is owned at the top of ReaderScreen so Go-to-page and progress work in all modes.
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offsetX
                        },
                ) { index ->
                    val flip = false // 3D page-curl removed
                    val pageOffset = (pagerState.currentPage - index) + pagerState.currentPageOffsetFraction
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 0.dp, vertical = 0.dp)
                            .then(
                                if (flip) {
                                    Modifier.graphicsLayer {
                                        cameraDistance = 24f * density
                                        // Pivot at book spine (right edge in RTL, left edge in LTR)
                                        transformOrigin = if (rtlRoot) {
                                            androidx.compose.ui.graphics.TransformOrigin(1f, 0.5f)
                                        } else {
                                            androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                                        }
                                        if (pageOffset in -1f..1f) {
                                            val rotation = if (rtlRoot) {
                                                (pageOffset * 65f).coerceIn(-90f, 90f)
                                            } else {
                                                (-pageOffset * 65f).coerceIn(-90f, 90f)
                                            }
                                            rotationY = rotation
                                            alpha = (1f - kotlin.math.abs(pageOffset) * 0.15f).coerceIn(0f, 1f)
                                            shadowElevation = (14f * (1f - kotlin.math.abs(pageOffset))).coerceAtLeast(0f)
                                        }
                                    }
                                } else Modifier
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        PageItem(
                            index = index,
                            aspect = aspects.getOrElse(index) { 1.414f },
                            onAspect = { i, a ->
                                if (i in aspects.indices && kotlin.math.abs(aspects[i] - a) > 0.01f) aspects[i] = a
                            },
                            doc = doc,
                            cache = cache,
                            renderWidth = renderWidth,
                            night = night,
                            highlight = if (demoHighlight.isNotEmpty() && index == 0) demoHighlight else if (read.active && read.page == index) read.highlight else emptyList(),
                            annots = annots.filter { it.page == index },
                            smart = if (readerSettings.smartHighlight) smartPages[index]?.items.orEmpty() else emptyList(),
                            selection = if (selection.sel?.page == index) selection.rects() else emptyList(),
                            handles = if (selection.sel?.page == index) selection.handles() else null,
                            wordHighlight = emptyList(),
                            paraCard = paraCard?.takeIf { it.page == index },
                            onDismissParaCard = { paraCard = null },
                        )

                        // Google Books spine crease shadow during page curl
                        if (flip) {
                            Box(
                                modifier = Modifier
                                    .align(if (rtlRoot) Alignment.CenterEnd else Alignment.CenterStart)
                                    .fillMaxHeight()
                                    .width(16.dp)
                                    .background(
                                        androidx.compose.ui.graphics.Brush.horizontalGradient(
                                            colors = if (rtlRoot) listOf(Color.Transparent, Color.Black.copy(alpha = 0.14f))
                                                     else listOf(Color.Black.copy(alpha = 0.14f), Color.Transparent)
                                        )
                                    )
                            )
                        }
                    }
                }
            }
        }

        val cleanBookName = remember(state.name) {
            state.name.replace(".pdf", "", ignoreCase = true)
                .replace('_', ' ')
                .replace('-', ' ')
                .trim()
        }

        // Bold Orange Side Reading Ribbon (large, visible, thumb-friendly, opens page jump on click)
        // Automatically hides/shows with barsVisible (auto-hide timer & toggle on screen tap), on the RIGHT edge!
        // In landscape the screen is short: a smaller ribbon, moved below the top bar so they never overlap.
        val ribbonLandscape = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
        AnimatedVisibility(
            visible = barsVisible,
            modifier = Modifier
                .align(AbsoluteAlignment.CenterRight)
                .padding(top = if (ribbonLandscape) 88.dp else 0.dp),
            enter = fadeIn() + slideInHorizontally { it },
            exit = fadeOut() + slideOutHorizontally { it },
        ) {
            Surface(
                modifier = Modifier
                    .width(if (ribbonLandscape) 34.dp else 42.dp)
                    .height(if (ribbonLandscape) 168.dp else 280.dp)
                    .clip(AbsoluteRoundedCornerShape(topLeft = 18.dp, bottomLeft = 18.dp))
                    .clickable { jumpOpen = true },
                shape = AbsoluteRoundedCornerShape(topLeft = 18.dp, bottomLeft = 18.dp),
                color = MaterialTheme.colorScheme.primary,
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = 10.dp, horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    // 1. Bold Page Number Badge at Top: Current / Total
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color.White.copy(alpha = 0.25f),
                        modifier = Modifier.padding(horizontal = 2.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val appLang = LocalAppLanguage.current
                            Text(
                                text = currentPage.localize(appLang),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Black,
                                color = Color.White,
                                maxLines = 1,
                            )
                            Box(
                                Modifier
                                    .width(16.dp)
                                    .height(1.dp)
                                    .background(Color.White.copy(alpha = 0.6f))
                            )
                            Text(
                                text = doc.pageCount.localize(appLang),
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White.copy(alpha = 0.85f),
                                maxLines = 1,
                            )
                        }
                    }

                    // 2. Full Book Name in the center (rotated -90deg, reading bottom-up like book spines).
                    // The name is limited to the room that is really left between the badge and the search icon.
                    androidx.compose.foundation.layout.BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clipToBounds(),
                        contentAlignment = Alignment.Center,
                    ) {
                        val nameLen = (maxHeight - 4.dp).coerceAtLeast(24.dp)
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(
                                text = cleanBookName,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Black,
                                    textAlign = TextAlign.Center,
                                    textDirection = TextDirection.Content,
                                ),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                softWrap = false,
                                modifier = Modifier
                                    .graphicsLayer { rotationZ = -90f }
                                    .requiredSize(width = nameLen, height = 38.dp)
                                    .wrapContentSize(Alignment.Center),
                            )
                        }
                    }

                    // 3. Mini jump/search icon at bottom
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = tr("پرش به صفحه", "Go to page"),
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        // Full-screen reading: just the battery (icon + percentage), small, at the top left in both orientations.
        AnimatedVisibility(
            visible = !barsVisible,
            modifier = Modifier
                .align(if (LocalLayoutDirection.current == LayoutDirection.Rtl) Alignment.TopEnd else Alignment.TopStart)
                .windowInsetsPadding(
                    WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top + WindowInsetsSides.Left)
                )
                .padding(start = 10.dp, end = 10.dp, top = 4.dp),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            BatteryPercentChip(night)
        }
        AnimatedVisibility(
            visible = barsVisible,
            // No outer statusBarsPadding — TopAppBar windowInsets handles it once (edge-to-edge).
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
        ) {
            val activity = context as? android.app.Activity
            TopAppBar(
                windowInsets = WindowInsets.statusBars,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                ),
                title = {
                    // Book name + page number live only on the side strip — keep top bar clean
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    // Page overview is a first-class reader action (not buried in the overflow menu).
                    IconButton(onClick = { pageGridOpen = true }) {
                        Icon(Icons.Default.GridView, contentDescription = if (uiStr.isFa) "نمای کلی صفحات" else "Page overview")
                    }
                    // Page view mode: Continuous <-> Single
                    IconButton(
                        onClick = {
                            val stay = (currentPage - 1).coerceIn(0, (doc?.pageCount ?: 1) - 1)
                            val nextMode = when (pageViewMode) {
                                PageViewMode.Continuous -> PageViewMode.Single
                                PageViewMode.Single -> PageViewMode.Continuous
                            }
                            container.settings.update { it.copy(pageViewMode = nextMode.name) }
                            pendingJumpPage = stay + 1
                        }
                    ) {
                        when (pageViewMode) {
                            PageViewMode.Continuous -> AppIconView(
                                icon = AppIcon.ContinuousScroll,
                                tint = MaterialTheme.colorScheme.primary,
                                size = 22.dp,
                            )
                            PageViewMode.Single -> AppIconView(
                                icon = AppIcon.SinglePage,
                                tint = MaterialTheme.colorScheme.primary,
                                size = 22.dp,
                            )
                        }
                    }
                    // Screen orientation: auto / portrait / landscape
                    IconButton(
                        onClick = {
                            val next = when (screenOrientation) {
                                "auto" -> "portrait"
                                "portrait" -> "landscape"
                                else -> "auto"
                            }
                            container.settings.update { it.copy(screenOrientation = next) }
                        }
                    ) {
                        // A round tile like the phone's quick settings: coloured while it follows the sensor (auto),
                        // grey with a lock when the screen is held in portrait / landscape.
                        val isAuto = screenOrientation != "portrait" && screenOrientation != "landscape"
                        val orientDesc = when (screenOrientation) {
                            "portrait" -> if (LocalStrings.current.isFa) "عمودی" else "Portrait"
                            "landscape" -> if (LocalStrings.current.isFa) "افقی" else "Landscape"
                            else -> if (LocalStrings.current.isFa) "خودکار" else "Auto rotate"
                        }
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(if (isAuto) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                when (screenOrientation) {
                                    "portrait" -> Icons.Default.ScreenLockPortrait
                                    "landscape" -> Icons.Default.ScreenLockLandscape
                                    else -> Icons.Default.ScreenRotation
                                },
                                contentDescription = orientDesc,
                                tint = if (isAuto) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    // Oval Day / Night Switch with Sun and Moon
                    DayNightSwitch(
                        night = night,
                        onToggle = { container.settings.update { it.copy(nightMode = !it.nightMode) } },
                        modifier = Modifier.padding(end = 2.dp),
                    )
                    // Bookmark current page (red marker + list)
                    val bookmarkLabel = if (LocalStrings.current.isFa) "نشانک" else "Bookmark"
                    IconButton(onClick = {
                        val page = (currentPage - 1).coerceAtLeast(0)
                        val existing = annots.firstOrNull { it.page == page && it.kind == 10 }
                        if (existing != null) {
                            annots.removeAll { it.id == existing.id }
                        } else {
                            annots.add(
                                Annot(
                                    id = java.util.UUID.randomUUID().toString(),
                                    page = page,
                                    color = 0xFFE53935.toInt(),
                                    rects = emptyList(),
                                    text = "",
                                    note = bookmarkLabel,
                                    created = System.currentTimeMillis(),
                                    kind = 10,
                                )
                            )
                        }
                        persistAnnots()
                    }) {
                        val page = (currentPage - 1).coerceAtLeast(0)
                        val marked = annots.any { it.page == page && it.kind == 10 }
                        Icon(
                            if (marked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = bookmarkLabel,
                            tint = if (marked) Color(0xFFE53935) else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    // Full-document text search
                    IconButton(onClick = { searchOpen = true }) {
                        Icon(Icons.Default.Search, contentDescription = LocalStrings.current.search)
                    }
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.more))
                    }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        shape = RoundedCornerShape(20.dp),
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        tonalElevation = 6.dp,
                        shadowElevation = 8.dp,
                    ) {
                        val menuStr = LocalStrings.current
                        DropdownMenuItem(
                            text = { Text(menuStr.highlightsNotes(annots.size), fontWeight = FontWeight.SemiBold) },
                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)) },
                            onClick = { listOpen = true; menuOpen = false },
                        )
                        DropdownMenuItem(
                            text = { Text(if (menuStr.isFa) "اسکرول خودکار" else "Auto scroll", fontWeight = FontWeight.SemiBold) },
                            leadingIcon = { Text("⇣", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) },
                            onClick = { autoScroll = !autoScroll; menuOpen = false },
                        )
                        DropdownMenuItem(
                            text = { Text(menuStr.goToPage, fontWeight = FontWeight.SemiBold) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)) },
                            onClick = { jumpOpen = true; menuOpen = false },
                        )
                        DropdownMenuItem(
                            text = { Text(if (menuStr.isFa) (if (studyMode) "خاموش کردن حالت مطالعه" else "حالت مطالعه") else (if (studyMode) "Turn off Study mode" else "Study mode"), fontWeight = FontWeight.SemiBold) },
                            leadingIcon = { AppIconView(AppIcon.Study, MaterialTheme.colorScheme.primary, size = 20.dp) },
                            onClick = { container.settings.update { it.copy(studyMode = !studyMode) }; menuOpen = false },
                        )
                        // Smart Highlight is a checked setting; its maintenance actions live in an indented,
                        // collapsible sub-section so they are visually grouped beneath the parent item.
                        DropdownMenuItem(
                            text = {
                                Text(if (menuStr.isFa) "هایلایت هوشمند" else "Smart Highlight", fontWeight = FontWeight.SemiBold)
                            },
                            leadingIcon = {
                                Checkbox(
                                    checked = readerSettings.smartHighlight,
                                    onCheckedChange = null,
                                )
                            },
                            onClick = {
                                container.settings.update { it.copy(smartHighlight = !readerSettings.smartHighlight) }
                            },
                        )
                        if (readerSettings.smartHighlight) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 34.dp, end = 8.dp, bottom = 4.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            menuOpen = false
                                            val page = (currentPage - 1).coerceAtLeast(0)
                                            scope.launch {
                                                val left = container.smartHighlight.removePage(state.uri, page)
                                                smartPages.clear()
                                                smartPages.putAll(left)
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        if (menuStr.isFa) "حذف هایلایت‌های هوشمند این صفحه" else "Remove highlights on this page",
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { menuOpen = false; smartClearConfirm = true }
                                        .padding(horizontal = 10.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        if (menuStr.isFa) "پاک کردن همه‌ی هایلایت‌های این سند" else "Clear all highlights in this document",
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                }
                            }
                        }
                        DropdownMenuItem(
                            text = { Text(menuStr.share, fontWeight = FontWeight.SemiBold) },
                            leadingIcon = { Icon(Icons.Default.Share, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)) },
                            onClick = { sharePdf(context, Uri.parse(state.uri)); menuOpen = false },
                        )
                        DropdownMenuItem(
                            text = { Text(menuStr.settingsTitle, fontWeight = FontWeight.SemiBold) },
                            leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp)) },
                            onClick = { menuOpen = false; onOpenSettings() },
                        )
                    }
                },
            )
        }

        // Boox-inspired selection toolbar: palette/style controls above a compact icon strip.
        if (selection.sel != null && !selecting) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val density = LocalDensity.current
                val toolbarH = 104.dp
                val margin = 10.dp
                val frozenY = remember(selection.sel) { selectionAnchorY }
                val yDp = with(density) {
                    (frozenY.toDp() - toolbarH - 10.dp).coerceIn(margin, maxHeight - toolbarH - margin - 72.dp)
                }
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopCenter).offset(y = yDp).padding(horizontal = 8.dp).widthIn(max = 390.dp),
                        shape = RoundedCornerShape(18.dp),
                        tonalElevation = 8.dp,
                        shadowElevation = 12.dp,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.98f),
                    ) {
                        Column(Modifier.padding(horizontal = 9.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                // Highlight styles, matching the three A-style controls in the reference.
                                Box(Modifier.size(31.dp).clip(CircleShape).background(Color(0xFFFFD54F)).clickable { commitSelection(0xFFFFD54F.toInt(), "") }, contentAlignment = Alignment.Center) {
                                    Text("A", color = Color.Black, fontWeight = FontWeight.Bold)
                                }
                                Box(Modifier.size(31.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant).clickable { commitSelection(0xFF43A047.toInt(), "", 1) }, contentAlignment = Alignment.Center) {
                                    Text("A̲", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                                }
                                Box(Modifier.size(31.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant).clickable { commitSelection(0xFF42A5F5.toInt(), "", 2) }, contentAlignment = Alignment.Center) {
                                    Text("A〰", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                                }
                                Spacer(Modifier.weight(1f))
                                for (col in HIGHLIGHT_COLORS.take(5)) {
                                    Box(Modifier.size(23.dp).clip(CircleShape).background(Color(col)).clickable { commitSelection(col, "") })
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f)).padding(horizontal = 3.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                IconButton(onClick = {
                                    clipboard.setText(AnnotatedString(selection.text()))
                                    Toast.makeText(context, if (uiStr.isFa) "کپی شد" else "Copied", Toast.LENGTH_SHORT).show()
                                    selection.clear()
                                }) { Icon(Icons.Default.ContentCopy, contentDescription = if (uiStr.isFa) "کپی" else "Copy") }
                                IconButton(onClick = { commitSelection(0xFFFFD54F.toInt(), "") }) { Icon(Icons.Default.Brush, contentDescription = if (uiStr.isFa) "هایلایت" else "Highlight") }
                                IconButton(onClick = { noteOpen = true }) { Icon(Icons.Default.Edit, contentDescription = if (uiStr.isFa) "یادداشت" else "Note") }
                                IconButton(onClick = { searchQuery = selection.text().trim(); searchOpen = true }) { Icon(Icons.Default.Search, contentDescription = if (uiStr.isFa) "جستجو" else "Search") }
                                IconButton(onClick = {
                                    val word = selection.text().trim().split(Regex("\\s+")).firstOrNull().orEmpty()
                                    if (word.isNotBlank() && !openSystemDictionary(context, word)) dictionaryWord = word
                                }) { Text("A", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
                                IconButton(enabled = !selectionTranslationBusy, onClick = {
                                    val q = selection.text().trim()
                                    val page = selection.sel?.page ?: return@IconButton
                                    if (q.isBlank()) return@IconButton
                                    selectionTranslation = null
                                    selectionTranslationError = null
                                    selectionTranslationBusy = true
                                    scope.launch {
                                        val result = ctrl.translateParagraph(state.uri, page, q)
                                        selectionTranslation = result.text
                                        selectionTranslationError = result.error
                                        selectionTranslationBusy = false
                                    }
                                }) { Icon(Icons.Default.Translate, contentDescription = if (uiStr.isFa) "ترجمه" else "Translate") }
                                IconButton(onClick = {
                                    val page = selection.sel?.page ?: return@IconButton
                                    ctrl.start(doc, state.uri, page, ReadMode.ORIGINAL, state.name)
                                    selection.clear()
                                }) { Icon(Icons.Default.Headphones, contentDescription = if (uiStr.isFa) "خواندن صفحه" else "Read page") }
                                IconButton(onClick = { listOpen = true }) { Icon(Icons.Default.Build, contentDescription = if (uiStr.isFa) "ابزارها" else "Tools") }
                            }
                        }
                    }
                }
            }
        }

        // Finger-following loupe: render a crisp page crop in a floating circular magnifier.
        if (magnifierVisible && selecting && magnifierPage in 0 until doc.pageCount) {
            val loupeBitmap by produceState<Bitmap?>(initialValue = null, doc, magnifierPage) {
                value = runCatching { withContext(kotlinx.coroutines.Dispatchers.IO) { doc.render(magnifierPage, 2400) } }.getOrNull()
            }
            loupeBitmap?.let { bmp ->
                val density = LocalDensity.current
                val loupeSize = 132.dp
                val loupeTint = MaterialTheme.colorScheme.primary
                val centerX = (magnifierX * bmp.width).toInt().coerceIn(0, bmp.width - 1)
                val centerY = (magnifierY * bmp.height).toInt().coerceIn(0, bmp.height - 1)
                // The previous 1/3-page crop produced almost no visible enlargement on phones.
                // Use a tight square crop (about 8x source sampling) so individual glyphs are readable.
                val cropSide = (minOf(bmp.width, bmp.height) / 8).coerceAtLeast(1)
                val srcX = (centerX - cropSide / 2).coerceIn(0, (bmp.width - cropSide).coerceAtLeast(0))
                val srcY = (centerY - cropSide / 2).coerceIn(0, (bmp.height - cropSide).coerceAtLeast(0))
                val touchX = with(density) { magnifierTouchX.toDp() }
                val touchY = with(density) { magnifierTouchY.toDp() }
                Box(
                    Modifier.offset(x = (touchX - loupeSize / 2).coerceIn(4.dp, LocalConfiguration.current.screenWidthDp.dp - loupeSize - 4.dp), y = (touchY - loupeSize - 28.dp).coerceAtLeast(8.dp))
                        .size(loupeSize).shadow(12.dp, CircleShape).clip(CircleShape).background(MaterialTheme.colorScheme.surface).padding(3.dp)
                ) {
                    Canvas(Modifier.fillMaxSize().clip(CircleShape)) {
                        drawImage(
                            image = bmp.asImageBitmap(),
                            srcOffset = IntOffset(srcX, srcY),
                            srcSize = IntSize(cropSide, cropSide),
                            dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                        )
                        drawCircle(color = loupeTint, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()))
                        drawLine(loupeTint.copy(alpha = 0.85f), Offset(size.width * 0.44f, size.height / 2f), Offset(size.width * 0.56f, size.height / 2f), 1.dp.toPx())
                        drawLine(loupeTint.copy(alpha = 0.85f), Offset(size.width / 2f, size.height * 0.44f), Offset(size.width / 2f, size.height * 0.56f), 1.dp.toPx())
                    }
                }
            }
        }

        // Side scrollbar removed: it was too easy to touch accidentally and jump pages.
        // Page number is already shown in the top app bar. Jump dialog remains available via long-press / toolbar if needed.

        // Smart Highlight: a small tab on the LEFT edge of the reading area at its vertical centre (forced left-to-right, so
        // "left" stays left in Persian too). One tap = one explicit AI request for the visible page; nothing runs on scroll.
        if (readerSettings.smartHighlight) {
            fun runSmartHighlight() {
                if (smartBusy) return
                val d = doc ?: return
                val page = (currentPage - 1).coerceIn(0, (d.pageCount - 1).coerceAtLeast(0))
                val fa = readerSettings.appLanguage != "en"
                smartBusy = true
                scope.launch {
                    val r = try {
                        container.smartHighlight.analyze(state.uri, page)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        SmartHighlightService.Result.Failed(e.message ?: if (fa) "خطای ناشناخته" else "Unknown error")
                    }
                    smartBusy = false
                    val msg = when (r) {
                        is SmartHighlightService.Result.Done -> {
                            smartPages[r.page.page] = r.page
                            when {
                                r.page.items.isEmpty() ->
                                    if (fa) "بخش مهمی برای هایلایت در این صفحه پیدا نشد." else "No important passages found on this page."
                                r.fromCache ->
                                    if (fa) "این صفحه قبلاً تحلیل شده بود؛ نتیجه‌ی ذخیره‌شده نمایش داده شد." else "Page already analyzed; showing the saved result."
                                else ->
                                    if (fa) "${r.page.items.size} بخش مهم هایلایت شد." else "${r.page.items.size} important passages highlighted."
                            }
                        }
                        is SmartHighlightService.Result.NoText ->
                            if (fa) "این صفحه متن قابل انتخاب ندارد (اسکن است)؛ هایلایت هوشمند فقط روی صفحه‌های دارای لایه‌ی متنی کار می‌کند."
                            else "This page has no selectable text (a scan); Smart Highlight needs a text layer."
                        is SmartHighlightService.Result.Failed -> r.message
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(Modifier.fillMaxSize()) {
                    SmartHighlightButton(
                        busy = smartBusy,
                        onClick = { runSmartHighlight() },
                        modifier = Modifier.align(Alignment.CenterStart),
                    )
                }
            }
        }

        // Animated Radial Speed Dial Menu (FAB) floating at bottom center
        if (!read.active && liveUi.phase == LivePhase.OFF) {
            val page0 = (currentPage - 1).coerceIn(0, doc.pageCount - 1)
            AnimatedVisibility(
                visible = (barsVisible || demoActive) && !demoBarsHidden,
                modifier = Modifier.fillMaxSize(),
                enter = fadeIn() + androidx.compose.animation.slideInVertically { it },
                exit = fadeOut() + androidx.compose.animation.slideOutVertically { it },
            ) {
                RadialSpeedDialMenu(
                    expanded = radialMenuExpanded,
                    onToggle = { radialMenuExpanded = it },
                    items = run {
                        val s = LocalStrings.current
                        if (studyMode) {
                            listOf(
                                RadialSpeedDialItem(AppIcon.Vocab, if (s.isFa) "ووکب" else "Vocab", id = "vocab") { studyTool = StudyTool.Vocab },
                                RadialSpeedDialItem(AppIcon.Grammar, if (s.isFa) "گرامر" else "Grammar", id = "grammar") { studyTool = StudyTool.Grammar },
                                RadialSpeedDialItem(AppIcon.Quiz, if (s.isFa) "کوئیز" else "Quiz", id = "quiztool") { studyTool = StudyTool.Quiz },
                                RadialSpeedDialItem(AppIcon.Exercise, if (s.isFa) "تمرین" else "Exercise", id = "exercise") { studyTool = StudyTool.Exercise },
                                RadialSpeedDialItem(AppIcon.Live, if (s.isFa) "لایو" else "Live", id = "live") {
                                    barsVisible = false
                                    onLiveClick(page0)
                                },
                            )
                        } else {
                            listOf(
                                RadialSpeedDialItem(AppIcon.Live, if (s.isFa) "لایو" else "Live", id = "live") {
                                    barsVisible = false
                                    onLiveClick(page0)
                                },
                                RadialSpeedDialItem(AppIcon.Speaker, if (s.isFa) "خواندن" else "Read", id = "read") {
                                    barsVisible = false
                                    ctrl.start(doc, state.uri, page0, ReadMode.ORIGINAL, state.name)
                                },
                                RadialSpeedDialItem(
                                    AppIcon.Explain,
                                    if (s.isFa) (if (tapTranslate) "ترجمه با لمس: روشن" else "ترجمه با لمس") else (if (tapTranslate) "Tap translate: on" else "Tap translate"),
                                    id = "tap",
                                    accent = tapTranslate,
                                ) {
                                    tapTranslate = !tapTranslate
                                    paraCard = null
                                    barsVisible = false
                                },
                                RadialSpeedDialItem(AppIcon.ReadTranslate, if (s.isFa) "خواندن+ترجمه" else "Read+Translate", id = "readtranslate") {
                                    barsVisible = false
                                    ctrl.start(doc, state.uri, page0, ReadMode.TRANSLATE_AUDIO, state.name)
                                },
                                RadialSpeedDialItem(AppIcon.Quiz, if (s.isFa) "آزمون" else "Quiz", id = "quiz") {
                                    quizOpen = true
                                },
                                RadialSpeedDialItem(AppIcon.More, if (s.isFa) "بیشتر" else "More", id = "more") { moreOpen = true },
                            )
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    // During the demo, lift the whole dial above the demo control bar.
                    bottomPadding = if (demoActive) 108.dp else 16.dp,
                    onFabBounds = onDemoFabBounds,
                    onItemBounds = onDemoToolBounds,
                )
            }
        } else if (!read.active) {
            // Live voice: the bar replaces the speed dial while the conversation runs.
            LiveBar(live, onClose = { live.stop() }, modifier = Modifier.align(Alignment.BottomCenter))
        } else {
            ReadAloudPanel(read, ctrl, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
        }
    }

    if (smartClearConfirm) {
        val fa = readerSettings.appLanguage != "en"
        AlertDialog(
            onDismissRequest = { smartClearConfirm = false },
            title = { Text(if (fa) "پاک کردن هایلایت‌های هوشمند" else "Clear Smart Highlights") },
            text = {
                Text(
                    if (fa) "همه‌ی هایلایت‌های هوشمند این سند پاک می‌شوند. هایلایت‌ها و یادداشت‌های خودت دست‌نخورده می‌مانند."
                    else "All Smart Highlights of this document will be removed. Your own highlights and notes stay untouched.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    smartClearConfirm = false
                    scope.launch {
                        container.smartHighlight.clear(state.uri)
                        smartPages.clear()
                    }
                }) { Text(if (fa) "پاک کن" else "Clear") }
            },
            dismissButton = { TextButton(onClick = { smartClearConfirm = false }) { Text(if (fa) "انصراف" else "Cancel") } },
        )
    }

    AiResultScreen(
        state = ai,
        bilingual = bilingual,
        onBilingualChange = onBilingual,
        onDismiss = onAiDismiss,
        onHide = onAiHide,
        onRetry = { d ->
            container.router.forceClearAllCooldowns()
            if (d.rangeTo >= 0) { if (d.task == app.pdfreader.ai.AiTask.TRANSLATE) onRangeTranslate(d.page, d.rangeTo, true) else onRangeSummary(d.page, d.rangeTo, true) } else onAiTask(d.task, d.page, true)
        },
        onCancel = onAiCancel,
    )
    BackHandler(enabled = studyTool != null) { studyTool = null }
    studyTool?.let { tool ->
        StudyToolScreen(
            tool = tool,
            doc = doc,
            docUri = state.uri,
            page = QuizJob.restore?.takeIf { tool == StudyTool.Quiz && it.docUri == state.uri }?.page
                ?: (currentPage - 1).coerceIn(0, doc.pageCount - 1),
            settings = readerSettings,
            pageText = container.pageText,
            router = container.router,
            dao = container.aiDao,
            onDismiss = {
                studyTool = null
                quizConfig = null
            },
            quizConfig = if (tool == StudyTool.Quiz) quizConfig else null,
        )
    }
    if (chatOpen) {
        ChatSheet(
            chat = chat,
            currentPage = currentPage.coerceAtMost(doc.pageCount),
            totalPages = doc.pageCount,
            onSend = { q -> chat.send(doc, state.uri, (currentPage - 1).coerceIn(0, doc.pageCount - 1), q) },
            onSendRange = { f, t, q -> chat.send(doc, state.uri, f, t, q) },
            onDismiss = {
                // The conversation is kept (and a running answer keeps going); it is cleared only by the
                // user ("Clear"), when another book is opened, or after a long idle time (see openFor).
                chatOpen = false
            },
        )
    }
    if (rangeOpen) {
        RangeDialog(
            current = currentPage.coerceAtMost(doc.pageCount),
            total = doc.pageCount,
            handoutDetail = readerSettings.handoutDetail,
            onHandoutDetail = { code ->
                container.settings.update { it.copy(handoutDetail = code) }
            },
            pdfFont = readerSettings.pdfFont,
            onPdfFont = { code -> container.settings.update { it.copy(pdfFont = code) } },
            onDismiss = { rangeOpen = false },
            onStart = { f, t ->
                rangeOpen = false
                onRangeSummary(f, t, false)
            },
        )
    }
    if (rangeTrOpen) {
        RangeTranslateDialog(
            current = currentPage.coerceAtMost(doc.pageCount),
            total = doc.pageCount,
            pdfFont = readerSettings.pdfFont,
            onPdfFont = { code -> container.settings.update { it.copy(pdfFont = code) } },
            onDismiss = { rangeTrOpen = false },
            onStart = { f, t ->
                rangeTrOpen = false
                onRangeTranslate(f, t, false)
            },
        )
    }
    if (quizOpen) {
        QuizSetupDialog(
            current = currentPage.coerceAtMost(doc.pageCount),
            total = doc.pageCount,
            onDismiss = { quizOpen = false },
            onStart = { cfg ->
                quizOpen = false
                quizConfig = cfg
                studyTool = StudyTool.Quiz
            },
        )
    }

    if (moreOpen) {
        ModalBottomSheet(
            onDismissRequest = { moreOpen = false },
            shape = RoundedCornerShape(28.dp),
        ) {
            val page0 = (currentPage - 1).coerceIn(0, doc.pageCount - 1)
            val s = LocalStrings.current
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Demo spotlight pulse for the row the fox is explaining.
                val demoPulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "demoMorePulse")
                val demoPulseAlpha by demoPulse.animateFloat(
                    0.35f, 1f,
                    androidx.compose.animation.core.infiniteRepeatable(
                        androidx.compose.animation.core.tween(550, easing = androidx.compose.animation.core.LinearEasing),
                        androidx.compose.animation.core.RepeatMode.Reverse,
                    ), label = "demoMorePulseAlpha",
                )
                for ((rowId, icon, label, action) in listOf(
                    MoreRow("rangehandout", AppIcon.Range, s.rangeSummary) { rangeOpen = true },
                    MoreRow(
                        "rangetranslate", AppIcon.Globe,
                        if (s.isFa) "ترجمهٔ بازهٔ صفحه‌ها" else "Translate a page range",
                    ) { rangeTrOpen = true },
                )) {
                    val spotlighted = demoActive && demoMoreSpotlight == rowId
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                            .then(
                                if (spotlighted) Modifier.border(
                                    3.dp,
                                    MaterialTheme.colorScheme.primary.copy(alpha = demoPulseAlpha),
                                    RoundedCornerShape(22.dp),
                                ) else Modifier
                            )
                            .onGloballyPositioned { c ->
                                onDemoMoreRowBounds(
                                    rowId,
                                    c.positionInRoot() + androidx.compose.ui.geometry.Offset(
                                        c.size.width / 2f, c.size.height / 2f,
                                    ),
                                )
                            }
                            .clickable { if (!demoActive) { moreOpen = false; action() } },
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            AppIconView(icon, MaterialTheme.colorScheme.primary, size = 26.dp)
                            Text(label, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
        }
    }

    if (searchOpen) {
        androidx.compose.ui.window.Popup(alignment = Alignment.TopCenter, onDismissRequest = { searchOpen = false }, properties = androidx.compose.ui.window.PopupProperties(focusable = true)) {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 8.dp, modifier = Modifier.padding(top = 8.dp).widthIn(max = 360.dp).fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (LocalStrings.current.isFa) "جستجو در کتاب" else "Find in book", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    OutlinedTextField(value = searchQuery, onValueChange = { searchQuery = it }, singleLine = true, label = { Text(if (LocalStrings.current.isFa) "کلمه یا عبارت" else "Find") }, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (searchBusy) { if (LocalStrings.current.isFa) "در حال جستجو…" else "Searching…" } else if (searchResults.isEmpty()) { if (LocalStrings.current.isFa) "آماده جستجو" else "Ready" } else { if (LocalStrings.current.isFa) "${searchIndex + 1} از ${searchResults.size} نتیجه" else "${searchIndex + 1} of ${searchResults.size}" }, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(enabled = searchResults.isNotEmpty(), onClick = { searchIndex = (searchIndex - 1 + searchResults.size) % searchResults.size; pendingJumpPage = searchResults[searchIndex].first + 1 }) { Icon(Icons.Default.KeyboardArrowUp, contentDescription = if (LocalStrings.current.isFa) "نتیجه قبلی" else "Previous result") }
                        IconButton(enabled = searchResults.isNotEmpty(), onClick = { searchIndex = (searchIndex + 1) % searchResults.size; pendingJumpPage = searchResults[searchIndex].first + 1 }) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = if (LocalStrings.current.isFa) "نتیجه بعدی" else "Next result") }
                    }
                    if (searchResults.isNotEmpty()) {
                        Text(searchResults[searchIndex.coerceIn(0, searchResults.lastIndex)].second, maxLines = 2, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = { searchOpen = false }) { Text(if (LocalStrings.current.isFa) "بستن" else "Close") }
                        Button(enabled = !searchBusy && searchQuery.isNotBlank(), onClick = {
                            val q = searchQuery.trim()
                            searchBusy = true; searchResults = emptyList(); searchIndex = 0
                            scope.launch {
                                val hits = mutableListOf<Pair<Int, String>>()
                                for (page in 0 until (doc?.pageCount ?: 0)) {
                                    val text = try { container.pdfiumText.pageText(state.uri, page) } catch (_: Exception) { null } ?: continue
                                    var from = 0
                                    while (from < text.length) {
                                        val found = text.indexOf(q, from, ignoreCase = true)
                                        if (found < 0) break
                                        val a = (found - 28).coerceAtLeast(0); val b = (found + q.length + 28).coerceAtMost(text.length)
                                        hits += page to text.substring(a, b).replace("\n", " ").trim()
                                        from = found + q.length.coerceAtLeast(1)
                                        if (hits.size >= 200) break
                                    }
                                    if (hits.size >= 200) break
                                }
                                searchResults = hits; searchBusy = false
                                if (hits.isNotEmpty()) pendingJumpPage = hits[0].first + 1
                            }
                        }) { Text(if (LocalStrings.current.isFa) "جستجو" else "Find") }
                    }
                }
            }
        }
    }

    if (listOpen) {
        ModalBottomSheet(onDismissRequest = { listOpen = false }) {
            if (annots.isEmpty()) {
                Text(
                    LocalStrings.current.emptyAnnots,
                    modifier = Modifier.padding(24.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                LazyColumn(Modifier.padding(bottom = 24.dp)) {
                    items(annots.sortedWith(compareBy({ it.page }, { it.created })), key = { it.id }) { a ->
                        val isBookmark = a.kind == 10
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    listOpen = false
                                    pendingJumpPage = a.page + 1
                                }
                                .padding(horizontal = 20.dp, vertical = 10.dp)
                        ) {
                            val appLang = LocalAppLanguage.current
                            Text(if (LocalStrings.current.isFa) "صفحه ${(a.page + 1).localize(appLang)}" else "Page ${(a.page + 1).localize(appLang)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Text(a.text, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                            if (a.note.isNotBlank()) Text(a.note, maxLines = 3, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row {
                                TextButton(onClick = { activeAnnot = a; listOpen = false }) { Text("ویرایش") }
                                TextButton(onClick = {
                                    annots.removeAll { it.id == a.id }
                                    persistAnnots()
                                }) { Text(tr("حذف", "Delete")) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (pageGridOpen) {
        AlertDialog(
            onDismissRequest = { pageGridOpen = false },
            title = { Text(if (uiStr.isFa) "صفحات سند" else "Document pages") },
            text = {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(92.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(doc.pageCount) { pageIndex ->
                        val thumb by produceState<Bitmap?>(initialValue = null, doc, pageIndex) {
                            value = runCatching { doc.render(pageIndex, 260) }.getOrNull()
                        }
                        Column(
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                pageGridOpen = false
                                scope.launch {
                                    if (pageViewMode == PageViewMode.Continuous) listState.animateScrollToItem(pageIndex)
                                    else pagerState.animateScrollToPage(pageIndex)
                                }
                            },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Surface(
                                modifier = Modifier.fillMaxWidth().aspectRatio(0.70f),
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                tonalElevation = 1.dp,
                            ) {
                                if (thumb != null) Image(thumb!!.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                                else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
                            }
                            Text("${pageIndex + 1}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 3.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pageGridOpen = false }) { Text(if (uiStr.isFa) "بستن" else "Close") } },
        )
    }

    if (selectionTranslationBusy || selectionTranslation != null || selectionTranslationError != null) {
        AlertDialog(
            onDismissRequest = { if (!selectionTranslationBusy) { selectionTranslation = null; selectionTranslationError = null } },
            title = { Text(if (uiStr.isFa) "ترجمه متن انتخاب‌شده" else "Selected text translation") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (selectionTranslationBusy) {
                        androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(if (uiStr.isFa) "در حال ترجمه با موتور انتخاب‌شده در تنظیمات…" else "Translating with the engine selected in Settings…")
                    }
                    selectionTranslation?.let { Text(it, textAlign = TextAlign.Start) }
                    selectionTranslationError?.let { Text(if (uiStr.isFa) "ترجمه انجام نشد: $it" else "Translation failed: $it", color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { TextButton(onClick = { selectionTranslation = null; selectionTranslationError = null }) { Text(if (uiStr.isFa) "بستن" else "Close") } },
            dismissButton = { if (selectionTranslation != null) TextButton(onClick = { clipboard.setText(AnnotatedString(selectionTranslation.orEmpty())) }) { Text(if (uiStr.isFa) "کپی ترجمه" else "Copy") } }
        )
    }

    if (noteOpen) {
        var note by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { noteOpen = false },
            title = { Text(tr("افزودن یادداشت", "Add a note")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(selection.text(), maxLines = 4, style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = note, onValueChange = { note = it }, label = { Text(tr("یادداشت", "Note")) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    commitSelection(0xFFFFB300.toInt(), note, 3)
                    noteOpen = false
                }) { Text(LocalStrings.current.save) }
            },
            dismissButton = { TextButton(onClick = { noteOpen = false }) { Text(tr("انصراف", "Cancel")) } },
        )
    }
    activeAnnot?.let { a ->
        var note by remember(a.id) { mutableStateOf(a.note) }
        ModalBottomSheet(
            onDismissRequest = { activeAnnot = null },
            containerColor = MaterialTheme.colorScheme.surface,
            dragHandle = {
                Surface(Modifier.padding(vertical = 12.dp).size(width = 42.dp, height = 5.dp), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f), shape = CircleShape) {}
            },
        ) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(if (a.note.isBlank()) (if (uiStr.isFa) "هایلایت" else "Highlight") else (if (uiStr.isFa) "یادداشت" else "Note"), color = Color(0xFFC8753D), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(if (uiStr.isFa) "صفحه ${(a.page + 1).localize(LocalAppLanguage.current)}" else "Page ${a.page + 1}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                Text(a.text, style = MaterialTheme.typography.bodyLarge, lineHeight = 28.sp)
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text(if (uiStr.isFa) "یادداشت" else "Note") }, modifier = Modifier.fillMaxWidth(), minLines = 1, maxLines = 4)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        val i = annots.indexOfFirst { it.id == a.id }
                        if (i >= 0) { annots[i] = a.copy(note = note.trim()); persistAnnots() }
                        activeAnnot = null
                    }) { Text(if (uiStr.isFa) "ذخیره" else "Save") }
                    TextButton(onClick = {
                        clipboard.setText(AnnotatedString(a.text))
                        Toast.makeText(context, if (uiStr.isFa) "کپی شد" else "Copied", Toast.LENGTH_SHORT).show()
                    }) { Text(if (uiStr.isFa) "کپی متن" else "Copy text") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        annots.removeAll { it.id == a.id }; persistAnnots(); activeAnnot = null
                    }) { Text(if (uiStr.isFa) "حذف" else "Delete", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }

    dictionaryWord?.let { word ->
        val encoded = java.net.URLEncoder.encode(word, "UTF-8")
        val dictionaryUrl = when (readerSettings.dictionaryEngine) {
            "google" -> "https://www.google.com/search?q=$encoded+meaning"
            "cambridge" -> "https://dictionary.cambridge.org/dictionary/english/$encoded"
            else -> "https://en.wiktionary.org/wiki/$encoded"
        }
        androidx.compose.ui.window.Dialog(onDismissRequest = { dictionaryWord = null }) {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 8.dp, modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(word, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(when (readerSettings.dictionaryEngine) { "google" -> "Google"; "cambridge" -> "Cambridge Dictionary"; else -> "Wiktionary" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { dictionaryWord = null }) { Text(if (uiStr.isFa) "بستن" else "Close") }
                    }
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().height(250.dp),
                        factory = { ctx -> WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.loadsImagesAutomatically = true
                            webViewClient = WebViewClient()
                            tag = dictionaryUrl
                            loadUrl(dictionaryUrl)
                        } },
                        update = { view -> if (view.tag != dictionaryUrl) { view.tag = dictionaryUrl; view.loadUrl(dictionaryUrl) } },
                    )
                }
            }
        }
    }

    if (jumpOpen) {
        var text by remember { mutableStateOf(currentPage.toString()) }
        AlertDialog(
            onDismissRequest = { jumpOpen = false },
            title = { Text(LocalStrings.current.goToPage) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter(Char::isDigit).take(6) },
                    label = { Text(LocalStrings.current.pageNumber) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    text.toIntOrNull()?.let { n ->
                        // Works in Continuous, Single, and Flip modes via pendingJumpPage.
                        pendingJumpPage = n.coerceIn(1, doc.pageCount)
                    }
                    jumpOpen = false
                }) { Text(LocalStrings.current.ok) }
            },
            dismissButton = {
                TextButton(onClick = { jumpOpen = false }) { Text(LocalStrings.current.cancel) }
            },
        )
    }
}

@Composable
private fun PageItem(
    index: Int,
    aspect: Float,
    doc: PdfDocument,
    cache: LruCache<Int, Bitmap>,
    renderWidth: Int,
    night: Boolean,
    onAspect: (Int, Float) -> Unit,
    highlight: List<NRect> = emptyList(),
    annots: List<Annot> = emptyList(),
    smart: List<SmartHl> = emptyList(),
    selection: List<NRect> = emptyList(),
    handles: Pair<NPoint, NPoint>? = null,
    wordHighlight: List<NRect> = emptyList(),
    paraCard: ParaCard? = null,
    onDismissParaCard: () -> Unit = {},
) {
    val bitmap by produceState<Bitmap?>(initialValue = cache.get(index), index, cache) {
        if (value == null) {
            value = try {
                doc.render(index, renderWidth).also {
                    cache.put(index, it)
                    onAspect(index, it.height.toFloat() / it.width.toFloat())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null // closed document or render failure: show the blank placeholder
            }
        }
    }
    val shape = Modifier
        .fillMaxWidth()
        .aspectRatioOf(aspect)

    val bmp = bitmap
    Box(shape) {
        if (bmp == null) {
            Box(Modifier.fillMaxSize().background(if (night) Color.DarkGray else Color.White))
        } else {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillWidth,
                colorFilter = if (night) ColorFilter.colorMatrix(InvertMatrix) else null,
            )
        }
        // Red bookmark ribbon on the page edge
        val bookmarks = annots.filter { it.kind == 10 }
        if (bookmarks.isNotEmpty()) {
            Canvas(Modifier.fillMaxSize()) {
                for (b in bookmarks) {
                    val w = size.width
                    val h = size.height
                    val ribbonW = 18.dp.toPx()
                    val ribbonH = 36.dp.toPx()
                    val x = w - ribbonW
                    drawRect(Color(0xFFE53935), topLeft = Offset(x, 0f), size = androidx.compose.ui.geometry.Size(ribbonW, ribbonH))
                    // small triangle tip
                    val path = androidx.compose.ui.graphics.Path().apply {
                        moveTo(x, ribbonH)
                        lineTo(x + ribbonW / 2f, ribbonH + 10.dp.toPx())
                        lineTo(x + ribbonW, ribbonH)
                        close()
                    }
                    drawPath(path, Color(0xFFE53935))
                }
            }
        }
        if (highlight.isNotEmpty() || annots.isNotEmpty() || smart.isNotEmpty() || selection.isNotEmpty() || wordHighlight.isNotEmpty() || handles != null) {
            Canvas(Modifier.fillMaxSize()) {
                // Smart Highlights first, so the user's own highlights and notes always stay on top of them.
                for (h in smart) {
                    val col = Color(SmartHighlightColors.color(h.score))
                    for (r in h.rects) {
                        val padY = (r.b - r.t) * 0.08f * size.height
                        drawRoundRect(
                            color = col,
                            topLeft = Offset(r.l * size.width, r.t * size.height - padY),
                            size = Size((r.r - r.l) * size.width, (r.b - r.t) * size.height + 2 * padY),
                            cornerRadius = CornerRadius(3f, 3f),
                        )
                    }
                }
                for (a in annots) {
                    if (a.kind == 10) continue
                    val col = Color(a.color)
                    for (r in a.rects) {
                        when (a.kind) {
                            1, 2, 3 -> {
                                val y = if (a.kind == 2) (r.t + r.b) / 2f else r.b
                                drawLine(
                                    color = col.copy(alpha = 1f),
                                    start = Offset(r.l * size.width, y * size.height),
                                    end = Offset(r.r * size.width, y * size.height),
                                    strokeWidth = 1.dp.toPx(),
                                )
                            }
                            else -> drawRoundRect(
                                color = col,
                                topLeft = Offset(r.l * size.width, r.t * size.height),
                                size = Size((r.r - r.l) * size.width, (r.b - r.t) * size.height),
                                cornerRadius = CornerRadius(3f, 3f),
                            )
                        }
                    }
                    if (a.note.isNotBlank()) {
                        a.markerPoint()?.let { (mx, my) ->
                            val cx = mx * size.width
                            val cy = my * size.height
                            val sz = 9.dp.toPx()
                            drawRoundRect(Color(0xFFFFB300), Offset(cx - sz, cy - sz), Size(2 * sz, 2 * sz), CornerRadius(5.dp.toPx(), 5.dp.toPx()))
                            drawLine(Color.White, Offset(cx - sz * 0.5f, cy - sz * 0.25f), Offset(cx + sz * 0.5f, cy - sz * 0.25f), strokeWidth = 1.5f.dp.toPx())
                            drawLine(Color.White, Offset(cx - sz * 0.5f, cy + sz * 0.3f), Offset(cx + sz * 0.25f, cy + sz * 0.3f), strokeWidth = 1.5f.dp.toPx())
                        }
                    }
                }
                for (r in selection) {
                    drawRoundRect(
                        color = Color(0x663D5AFE),
                        topLeft = Offset(r.l * size.width, r.t * size.height),
                        size = Size((r.r - r.l) * size.width, (r.b - r.t) * size.height),
                        cornerRadius = CornerRadius(3f, 3f),
                    )
                }
                for (r in highlight) {
                    // lighter and a little taller than the text line, so it reads like a marker pen
                    val padY = (r.b - r.t) * 0.2f * size.height
                    val padX = 3.dp.toPx()
                    drawRoundRect(
                        color = Color(0x40FFC400),
                        topLeft = Offset(r.l * size.width - padX, r.t * size.height - padY),
                        size = Size((r.r - r.l) * size.width + 2 * padX, (r.b - r.t) * size.height + 2 * padY),
                        cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                    )
                }
                for (r in wordHighlight) {
                    drawRoundRect(
                        color = Color(0x99FF9100),
                        topLeft = Offset(r.l * size.width, r.t * size.height),
                        size = Size((r.r - r.l) * size.width, (r.b - r.t) * size.height),
                        cornerRadius = CornerRadius(4f, 4f),
                    )
                }
                handles?.let { (p1, p2) ->
                    for (p in listOf(p1, p2)) {
                        val x = p.x * size.width
                        val y = p.y * size.height
                        drawLine(Color(0xFF3D5AFE), Offset(x, y), Offset(x, y + 5.dp.toPx()), strokeWidth = 2.dp.toPx())
                        drawCircle(Color(0xFF3D5AFE), radius = 6.dp.toPx(), center = Offset(x, y + 10.dp.toPx()))
                    }
                }
            }
        }
        if (paraCard != null) ParaCardOverlay(paraCard, onDismissParaCard)
    }
}

private val PAGE_SIDE_PAD = 10.dp

private fun Modifier.aspectRatioOf(heightOverWidth: Float): Modifier =
    this.then(Modifier.aspectRatio(1f / heightOverWidth))

/** Try Android's registered system dictionary/definition handler before the in-app web fallback. */
private fun openSystemDictionary(context: Context, word: String): Boolean {
    val intent = Intent("android.intent.action.DEFINE").apply {
        putExtra(Intent.EXTRA_TEXT, word)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return try {
        if (intent.resolveActivity(context.packageManager) != null) { context.startActivity(intent); true } else false
    } catch (_: Exception) { false }
}

/**
 * Opens Google Translate with [text] pre-filled.
 * Tries, in order: PROCESS_TEXT to the Translate package, SEND to the package,
 * custom scheme, then the mobile web URL. Returns true if something launched.
 */
private fun openGoogleTranslate(context: Context, text: String): Boolean {
    val q = text.trim()
    if (q.isBlank()) return false
    val pkg = "com.google.android.apps.translate"

    // 1) PROCESS_TEXT (shows Translate UI with the selection)
    try {
        val i = Intent(Intent.ACTION_PROCESS_TEXT).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_PROCESS_TEXT, q)
            putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
            setPackage(pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(i)
        return true
    } catch (_: Exception) { }

    // 2) ACTION_SEND to Translate package
    try {
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, q)
            setPackage(pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(i)
        return true
    } catch (_: Exception) { }

    // 3) Browser / mobile web with query embedded
    try {
        val encoded = java.net.URLEncoder.encode(q, "UTF-8")
        val url = "https://translate.google.com/m/translate?sl=auto&tl=fa&q=$encoded"
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    } catch (_: Exception) { }
    return false
}

private fun sharePdf(context: Context, uri: Uri) {
    try {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, null))
    } catch (e: Exception) {
        Toast.makeText(context, R.string.err_share, Toast.LENGTH_SHORT).show()
    }
}

/** Three equal chips: font size of the generated PDF (medium / large / very large). */
@Composable
private fun PdfFontChips(value: String, onChange: (String) -> Unit) {
    val s = LocalStrings.current
    Text(
        if (s.isFa) "اندازهٔ فونت PDF" else "PDF font size",
        style = MaterialTheme.typography.labelLarge,
    )
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(
            "medium" to (if (s.isFa) "متوسط" else "Medium"),
            "large" to (if (s.isFa) "بزرگ" else "Large"),
            "xlarge" to (if (s.isFa) "خیلی بزرگ" else "Very large"),
        ).forEach { (code, label) ->
            FilterChip(
                selected = value == code,
                onClick = { onChange(code) },
                label = {
                    Text(
                        label, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun RangeDialog(
    current: Int,
    total: Int,
    handoutDetail: String,
    onHandoutDetail: (String) -> Unit,
    pdfFont: String,
    onPdfFont: (String) -> Unit,
    onDismiss: () -> Unit,
    onStart: (Int, Int) -> Unit,
) {
    val s = LocalStrings.current
    var from by remember { mutableStateOf(current.toString()) }
    var to by remember { mutableStateOf(minOf(total, current + 9).toString()) }
    val f = from.toIntOrNull()
    val t = to.toIntOrNull()
    val valid = f != null && t != null && f in 1..total && t in 1..total
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.rangeSummary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = from, onValueChange = { from = it.filter(Char::isDigit).take(6) },
                        label = { Text(s.fromPage) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = to, onValueChange = { to = it.filter(Char::isDigit).take(6) },
                        label = { Text(s.toPage) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    if (s.isFa) "حجم جزوه" else "Handout size",
                    style = MaterialTheme.typography.labelLarge,
                )
                // Three equal-width chips on one line (long labels used to overflow the dialog).
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        "compact" to (if (s.isFa) "فشرده ۳۰٪" else "Compact 30%"),
                        "balanced" to (if (s.isFa) "متوسط ۵۰٪" else "Medium 50%"),
                        "full" to (if (s.isFa) "کامل ۷۰٪" else "Full 70%"),
                    ).forEach { (code, label) ->
                        FilterChip(
                            selected = handoutDetail == code,
                            onClick = { onHandoutDetail(code) },
                            label = {
                                Text(
                                    label,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                PdfFontChips(pdfFont, onPdfFont)
                if (!valid) {
                    Text(
                        if (s.isFa) "شماره‌ی صفحه‌ها را درست وارد کنید (۱ تا $total)."
                        else "Enter valid page numbers (1 to $total).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (valid) onStart(f!! - 1, t!! - 1) }, enabled = valid) {
                Text(if (s.isFa) "شروع" else "Start")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (s.isFa) "انصراف" else "Cancel")
            }
        },
    )
}

@Composable
private fun RangeTranslateDialog(
    current: Int,
    total: Int,
    pdfFont: String,
    onPdfFont: (String) -> Unit,
    onDismiss: () -> Unit,
    onStart: (Int, Int) -> Unit,
) {
    val s = LocalStrings.current
    var from by remember { mutableStateOf(current.toString()) }
    var to by remember { mutableStateOf(minOf(total, current + 4).toString()) }
    val f = from.toIntOrNull()
    val t = to.toIntOrNull()
    val valid = f != null && t != null && f in 1..total && t in 1..total
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (s.isFa) "ترجمهٔ بازهٔ صفحه‌ها" else "Translate a page range") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = from, onValueChange = { from = it.filter(Char::isDigit).take(6) },
                        label = { Text(s.fromPage) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = to, onValueChange = { to = it.filter(Char::isDigit).take(6) },
                        label = { Text(s.toPage) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                PdfFontChips(pdfFont, onPdfFont)
                if (!valid) {
                    Text(
                        if (s.isFa) "شماره‌ی صفحه‌ها را درست وارد کنید (۱ تا $total)."
                        else "Enter valid page numbers (1 to $total).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (valid) onStart(minOf(f!!, t!!) - 1, maxOf(f, t) - 1) }, enabled = valid) {
                Text(if (s.isFa) "شروع" else "Start")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (s.isFa) "انصراف" else "Cancel")
            }
        },
    )
}

@Composable
private fun QuizSetupDialog(
    current: Int,
    total: Int,
    onDismiss: () -> Unit,
    onStart: (QuizConfig) -> Unit,
) {
    val s = LocalStrings.current
    var from by remember { mutableStateOf(current.toString()) }
    var to by remember { mutableStateOf(current.toString()) }
    var level by remember { mutableStateOf("medium") }
    var kind by remember { mutableStateOf("both") }
    var count by remember { mutableStateOf("5") }
    val f = from.toIntOrNull()
    val t = to.toIntOrNull()
    val n = count.toIntOrNull()
    val valid = f != null && t != null && f in 1..total && t in 1..total && n != null && n in 1..40
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (s.isFa) "آزمون تستی / تشریحی" else "Quiz (MC / Essay)") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = from, onValueChange = { from = it.filter(Char::isDigit).take(6) },
                        label = { Text(s.fromPage) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = to, onValueChange = { to = it.filter(Char::isDigit).take(6) },
                        label = { Text(s.toPage) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(if (s.isFa) "نوع سوال" else "Question type", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "mc" to (if (s.isFa) "تستی" else "MC"),
                        "essay" to (if (s.isFa) "تشریحی" else "Essay"),
                        "both" to (if (s.isFa) "هر دو" else "Both"),
                    ).forEach { (code, label) ->
                        FilterChip(selected = kind == code, onClick = { kind = code }, label = { Text(label) })
                    }
                }
                Text(if (s.isFa) "سطح" else "Level", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "easy" to (if (s.isFa) "آسان" else "Easy"),
                        "medium" to (if (s.isFa) "متوسط" else "Medium"),
                        "hard" to (if (s.isFa) "سخت" else "Hard"),
                    ).forEach { (code, label) ->
                        FilterChip(selected = level == code, onClick = { level = code }, label = { Text(label) })
                    }
                }
                OutlinedTextField(
                    value = count,
                    onValueChange = { count = it.filter(Char::isDigit).take(2) },
                    label = { Text(if (s.isFa) "تعداد سوال (۱–۴۰)" else "Count (1–40)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!valid) {
                    Text(
                        if (s.isFa) "مقادیر را درست وارد کنید." else "Enter valid values.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!valid) return@TextButton
                    val a = minOf(f!!, t!!) - 1
                    val b = maxOf(f, t) - 1
                    onStart(QuizConfig(fromPage = a, toPage = b, level = level, count = n!!, kind = kind))
                },
                enabled = valid,
            ) { Text(if (s.isFa) "شروع" else "Start") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(if (s.isFa) "انصراف" else "Cancel") }
        },
    )
}

@Composable
private fun DayNightSwitch(
    night: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = if (night) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surfaceContainerHigh
    val thumbBg = if (night) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(onClick = onToggle)
            .padding(2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(if (!night) thumbBg else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                AppIconView(
                    icon = AppIcon.Sun,
                    tint = if (!night) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    size = 15.dp,
                )
            }
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(if (night) thumbBg else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                AppIconView(
                    icon = AppIcon.Moon,
                    tint = if (night) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    size = 15.dp,
                )
            }
        }
    }
}

/** The Smart Highlight tab: small, flush with the left edge, translucent, shows a spinner while the page is analysed. */
@Composable
private fun SmartHighlightButton(busy: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier
            .width(34.dp)
            .height(52.dp)
            .clickable(enabled = !busy, onClick = onClick),
        shape = RoundedCornerShape(topEnd = 26.dp, bottomEnd = 26.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 3.dp,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (busy) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                AppIconView(AppIcon.Sparkle, MaterialTheme.colorScheme.onPrimaryContainer, size = 20.dp)
            }
        }
    }
}


/** The battery level as a small percentage (nothing else), shown at the top while reading full screen. */
@Composable
private fun BatteryPercentChip(night: Boolean) {
    val ctx = LocalContext.current
    var pct by remember { mutableIntStateOf(-1) }
    var charging by remember { mutableStateOf(false) }
    DisposableEffect(ctx) {
        fun readLevel(i: android.content.Intent?) {
            if (i == null) return
            val level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100)
            if (level >= 0 && scale > 0) pct = level * 100 / scale
            val st = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
            charging = st == android.os.BatteryManager.BATTERY_STATUS_CHARGING || st == android.os.BatteryManager.BATTERY_STATUS_FULL
        }
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, i: android.content.Intent?) { readLevel(i) }
        }
        val sticky = try {
            ctx.registerReceiver(receiver, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Exception) { null }
        readLevel(sticky)
        onDispose { try { ctx.unregisterReceiver(receiver) } catch (_: Exception) {} }
    }
    if (pct < 0) return
    val lang = if (LocalStrings.current.isFa) "fa" else "en"
    val ink = if (night) Color.White.copy(alpha = 0.9f) else Color.Black.copy(alpha = 0.8f)
    val fill = when {
        charging -> Color(0xFF3DDC84)
        pct <= 15 -> Color(0xFFE53935)
        else -> ink
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = (if (night) Color.Black else Color.White).copy(alpha = 0.55f),
    ) {
        Row(
            Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            // Battery icon: outline, small terminal on the right, and a fill that follows the level.
            Canvas(Modifier.size(width = 22.dp, height = 11.dp)) {
                val stroke = 1.4.dp.toPx()
                val nubW = 2.dp.toPx()
                val bodyW = size.width - nubW
                drawRoundRect(
                    color = ink,
                    topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
                    size = androidx.compose.ui.geometry.Size(bodyW - stroke, size.height - stroke),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.5.dp.toPx()),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(stroke),
                )
                drawRoundRect(
                    color = ink,
                    topLeft = androidx.compose.ui.geometry.Offset(bodyW, size.height * 0.3f),
                    size = androidx.compose.ui.geometry.Size(nubW, size.height * 0.4f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.dp.toPx()),
                )
                val inset = stroke + 1.2.dp.toPx()
                val maxW = bodyW - inset * 2
                drawRoundRect(
                    color = fill,
                    topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                    size = androidx.compose.ui.geometry.Size((maxW * pct.coerceIn(0, 100) / 100f).coerceAtLeast(1.dp.toPx()), size.height - inset * 2),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.2.dp.toPx()),
                )
            }
            Text(
                app.pdfreader.ui.l10n.NumberFormatter.formatPercent(pct, lang),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = ink,
                maxLines = 1,
            )
        }
    }
}
