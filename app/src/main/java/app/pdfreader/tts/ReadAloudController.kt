package app.pdfreader.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import app.pdfreader.ai.AiRouter
import app.pdfreader.ai.AiTask
import app.pdfreader.ai.HybridMediaRouter
import app.pdfreader.ai.PT
import app.pdfreader.ai.PageTextService
import app.pdfreader.ai.RTL_LANGS
import app.pdfreader.ai.ReadingProfile
import app.pdfreader.ai.ReadingSettings
import app.pdfreader.ai.SettingsRepo
import app.pdfreader.ai.TextQuality
import app.pdfreader.ai.Wav
import app.pdfreader.ai.plainForSpeech
import app.pdfreader.ai.splitLongSentence
import app.pdfreader.ai.sha256
import app.pdfreader.core.pdf.PdfDocument
import app.pdfreader.ui.TextPick
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private const val PLAN_TIMEOUT_MS = 60_000L
private const val NO_TEXT_MARK = "[[NO_TEXT]]"

enum class ReadMode { ORIGINAL, TRANSLATE_AUDIO }

data class ReadState(
    val active: Boolean = false,
    val page: Int = 0,
    val mode: ReadMode = ReadMode.ORIGINAL,
    val sentences: List<String> = emptyList(),
    val sentenceIndex: Int = -1,
    val playing: Boolean = false,
    val status: String? = null,
    val error: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val rtl: Boolean = false,
    val highlight: List<NRect> = emptyList(),
    val highlightPossible: Boolean = false,
    val highlightNote: String? = null,
    val wordHighlight: List<NRect> = emptyList(),
    val aheadMs: Long = 0,
    /** Bottom player expanded; false collapses to FAB. Toggled by page tap / auto-hide. */
    val panelExpanded: Boolean = true,
    /** Actual processing engines used to prepare the current spoken page. */
    val engineLabels: List<String> = emptyList(),
    /** The Gemini voice failed for Persian text and Edge is off: the panel offers "use Edge just this once". */
    val edgeOffer: Boolean = false,
    /** Book name shown in the playback notification. */
    val docTitle: String = "",
)

private class Chunk(val text: String, val first: Int, val last: Int, val lens: IntArray) {
    @Volatile var file: File? = null
    @Volatile var durationMs: Long = 0
    @Volatile var starts: LongArray? = null
}

private class Preloaded(val ci: Int, val mp: MediaPlayer, val plan: Plan) {
    @Volatile var ready = false
}

private data class Plan(
    val page: Int,
    val sentences: List<String>,
    val chunks: List<Chunk>,
    val rtl: Boolean,
    val rects: List<List<NRect>>? = null,
    val note: String? = null,
    val ranges: List<IntRange?>? = null,
    val chars: PageChars? = null,
    val engineLabels: List<String> = emptyList(),
)

/** One paragraph of a PDF page: its text and where it sits on the page (normalized 0..1). */
class ParaItem(val text: String, val rects: List<NRect>) {
    val l: Float = rects.minOf { it.l }
    val t: Float = rects.minOf { it.t }
    val r: Float = rects.maxOf { it.r }
    val b: Float = rects.maxOf { it.b }
    val area: Float get() = (r - l) * (b - t)
    fun contains(nx: Float, ny: Float, padX: Float = 0.01f, padY: Float = 0.006f): Boolean =
        nx >= l - padX && nx <= r + padX && ny >= t - padY && ny <= b + padY
}

class ParaTranslation(val text: String?, val error: String?, val rtl: Boolean)

class ReadAloudController(
    context: Context,
    private val router: AiRouter,
    private val texts: PageTextService,
    private val settings: SettingsRepo,
    private val textEngine: PdfiumTextEngine,
) {
    private val ctx = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow(ReadState())
    val state: StateFlow<ReadState> = _state.asStateFlow()

    private val ttsDir = File(ctx.filesDir, "tts").also { it.mkdirs() }
    // Which audio clips were made while reading which book, so removing a book can remove its audio too.
    private val ttsIndexDir = File(ctx.filesDir, "tts_index").also { it.mkdirs() }
    private val indexedClips = HashSet<String>()

    private fun indexAudio(uri: String, f: File) {
        if (uri.isBlank()) return
        val mark = uri + "|" + f.name
        synchronized(indexedClips) { if (!indexedClips.add(mark)) return }
        try { File(ttsIndexDir, sha256(uri) + ".txt").appendText(f.name + "\n") } catch (_: Exception) { }
    }

    /** Deletes every audio clip that was generated for this book. */
    fun deleteAudioForDoc(uri: String) {
        try {
            val idx = File(ttsIndexDir, sha256(uri) + ".txt")
            if (idx.exists()) {
                idx.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.contains('/') && !it.contains('\\') }
                    .toSet().forEach { File(ttsDir, it).delete() }
                idx.delete()
            }
            synchronized(indexedClips) { indexedClips.removeAll { it.startsWith("$uri|") } }
        } catch (_: Exception) { }
    }
    private val inflight = ConcurrentHashMap<String, Deferred<File?>>()
    private val plans = HashMap<String, Deferred<Plan?>>()
    /** Reading text of each page BEFORE page-break joining; lets a page know how its neighbours begin / end. */
    private val baseTexts = HashMap<Int, String?>()

    /** Same pipeline as the start of [buildPlan], for the page after the current one (used only to finish a sentence). */
    private suspend fun baseTextOf(d: PdfDocument, uri: String, page: Int): String? {
        synchronized(baseTexts) { if (baseTexts.containsKey(page)) return baseTexts[page] }
        val s = settings.state.value
        val ex = texts.extract(d, uri, page, s)
        var t: String? = (ex as? PT.Ok)?.text
        if (t != null) {
            // Same rule as [buildPlan]: the geometry layer is used only if the text really came from the PDF layer (not OCR).
            val fromPdfLayer = (ex as? PT.Ok)?.model.orEmpty().let { it.contains("pdf text", true) || it.contains("pdf-layer", true) }
            val layer = try {
                if (fromPdfLayer) textEngine.pageTextForSpeech(uri, page)?.let { TextQuality.stripChannelHandles(it) } else null
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
            t = if (!layer.isNullOrBlank()) layer else TextQuality.stripPageFurniture(t)
            t = t.trim().ifEmpty { null }
        }
        synchronized(baseTexts) { baseTexts[page] = t }
        return t
    }
    private var preloaded: Preloaded? = null
    private var nextPlanReady: Plan? = null
    private var nextPageJob: Job? = null
    private var playJob: Job? = null
    private var lastWord: IntRange? = null

    private var doc: PdfDocument? = null
    private var docUri = ""
    private var mode = ReadMode.ORIGINAL
    private var plan: Plan? = null
    private var chunkIndex = 0
    private var player: MediaPlayer? = null
    private var ticker: Job? = null
    private var bgJob: Job? = null
    private var startJob: Job? = null
    private var speed = 1f
    private var generation = 0
    @Volatile private var lastSynthError = ""
    @Volatile private var edgeOfferPending = false
    /** True when the last speech request failed because every key/model is out of quota or cooling down: retrying at once is pointless. */
    @Volatile private var lastSynthQuota = false
    /** Until this time the Persian voice goes straight to Edge: no request is sent to Gemini at all (quota is out). */
    @Volatile private var edgeUntilMs = 0L
    /** After a failed preparation of the next page, do not try again before this time (the 100 ms ticker used to retry at once). */
    @Volatile private var nextPrepBlockedUntil = 0L
    /** While a seek is in progress MediaPlayer still reports the OLD position; the highlight must use the target instead. */
    private var seekTargetMs = -1L
    private var seekIssuedAt = 0L
    @Volatile private var stickyTtsModel = ""
    @Volatile private var edgeOnceText: String? = null
    private var failedChunkIndex = -1
    private var failedChunkText: String? = null

    private var systemTts: TextToSpeech? = null
    private var systemTtsReady = false

    private fun ensureSystemTts(onReady: () -> Unit) {
        if (systemTtsReady && systemTts != null) {
            onReady()
            return
        }
        systemTts?.shutdown()
        systemTts = TextToSpeech(ctx) { status ->
            if (status == TextToSpeech.SUCCESS) {
                systemTtsReady = true
                systemTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        val idx = utteranceId?.removePrefix("utt_")?.toIntOrNull() ?: return
                        scope.launch {
                            val pl = plan ?: return@launch
                            val hl = pl.rects?.getOrNull(idx).orEmpty()
                            _state.update { it.copy(sentenceIndex = idx, highlight = hl, playing = true, status = null) }
                        }
                    }
                    override fun onDone(utteranceId: String?) {
                        val idx = utteranceId?.removePrefix("utt_")?.toIntOrNull() ?: return
                        scope.launch {
                            val pl = plan ?: return@launch
                            if (idx + 1 < pl.sentences.size) {
                                playSystemSentence(idx + 1)
                            } else {
                                onPageDone()
                            }
                        }
                    }
                    override fun onError(utteranceId: String?) {
                        scope.launch { fail("خطا در موتور صوتی سیستم") }
                    }
                })
                onReady()
            } else {
                fail("موتور صوتی سیستم در دسترس نیست")
            }
        }
    }

    private fun playSystemSentence(idx: Int) {
        val pl = plan ?: return
        if (idx !in pl.sentences.indices) return
        val tts = systemTts ?: return
        val s = settings.state.value
        val locale = if (pl.rtl || s.targetLanguage in RTL_LANGS) Locale("fa") else Locale.ENGLISH
        try { tts.language = locale } catch (ignored: Exception) {}
        try { tts.setSpeechRate(speed) } catch (ignored: Exception) {}
        val sent = pl.sentences[idx]
        tts.speak(sent, TextToSpeech.QUEUE_FLUSH, null, "utt_$idx")
    }

    private fun uiFa(): Boolean = settings.state.value.appLanguage != "en"

    private fun st(fa: String, en: String): String = if (uiFa()) fa else en

    fun setPanelExpanded(expanded: Boolean) {
        _state.update { it.copy(panelExpanded = expanded) }
    }

    fun togglePanelExpanded() {
        _state.update { it.copy(panelExpanded = !it.panelExpanded) }
    }

    fun start(doc: PdfDocument, docUri: String, page: Int, mode: ReadMode, title: String = "") {
        stop()
        this.doc = doc
        this.docUri = docUri
        this.mode = mode
        _state.value = ReadState(
            active = true, page = page, mode = mode,
            status = st(fa = "در حال آماده‌سازی…", en = "Preparing…"),
            speed = speed, panelExpanded = true, docTitle = title,
        )
        startJob = scope.launch { openPage(page, 0) }
        // Foreground media service: keeps generating audio / translating while the screen is off or the app is in the background.
        ReadAloudService.ensureRunning(ctx)
    }

    fun toggle() {
        val st = _state.value
        if (!st.active) return
        val isSystem = settings.state.value.ttsEngine == "system"
        if (isSystem) {
            if (st.playing) {
                systemTts?.stop()
                _state.update { it.copy(playing = false) }
            } else {
                val nextIdx = st.sentenceIndex.coerceAtLeast(0)
                ensureSystemTts { playSystemSentence(nextIdx) }
            }
            return
        }

        val p = player
        if (st.error != null || p == null) {
            _state.update { it.copy(error = null) }
            val ci = plan?.let { pl -> pl.chunks.indexOfFirst { c -> st.sentenceIndex in c.first..c.last } }
            if (plan != null && ci != null && ci >= 0) playChunkAt(ci, st.sentenceIndex.coerceAtLeast(0))
            else {
                startJob?.cancel()
                startJob = scope.launch { openPage(st.page, st.sentenceIndex.coerceAtLeast(0)) }
            }
            return
        }

        try {
            if (p.isPlaying) {
                p.pause()
                ticker?.cancel()
                bgJob?.cancel()
                _state.update { it.copy(playing = false) }
            } else {
                p.start()
                _state.update { it.copy(playing = true) }
                startTicker(generation)
                plan?.let { startPrefetch(it) }
            }
        } catch (e: IllegalStateException) {}
    }

    fun seekBy(deltaMs: Int) {
        if (settings.state.value.ttsEngine == "system") {
            jumpSentence(if (deltaMs > 0) 1 else -1)
            return
        }
        val p = player ?: return
        val pl = plan ?: return
        val c = pl.chunks.getOrNull(chunkIndex) ?: return
        try {
            val target = p.currentPosition + deltaMs
            val dur = if (c.durationMs > 0) c.durationMs.toInt() else p.duration
            when {
                target < 0 -> if (chunkIndex > 0) {
                    val prev = pl.chunks[chunkIndex - 1]
                    playChunkAt(chunkIndex - 1, startMs = (prev.durationMs + target).toInt().coerceAtLeast(0))
                } else p.seekTo(0)
                target >= dur -> onChunkDone(chunkIndex)
                else -> {
                    p.seekTo(target)
                    seekTargetMs = target.toLong()
                    seekIssuedAt = System.currentTimeMillis()
                }
            }
        } catch (e: IllegalStateException) {}
    }

    fun jumpSentence(delta: Int) {
        val pl = plan ?: return
        val target = _state.value.sentenceIndex.coerceAtLeast(0) + delta
        if (settings.state.value.ttsEngine == "system") {
            val clamped = target.coerceIn(0, pl.sentences.lastIndex)
            playSystemSentence(clamped)
            return
        }
        when {
            target < 0 -> playChunkAt(0, 0)
            target >= pl.sentences.size -> onChunkDone(pl.chunks.size - 1)
            else -> playChunkAt(chunkOfSentence(pl, target), target)
        }
    }

    fun seekToFraction(f: Float) {
        val pl = plan ?: return
        if (settings.state.value.ttsEngine == "system") {
            val idx = (pl.sentences.size * f).toInt().coerceIn(0, pl.sentences.lastIndex)
            playSystemSentence(idx)
            return
        }
        val total = pl.chunks.sumOf { estimateMs(it) }
        var remaining = (total * f).toLong()
        for ((i, c) in pl.chunks.withIndex()) {
            val d = estimateMs(c)
            if (remaining < d || i == pl.chunks.lastIndex) {
                playChunkAt(i, startMs = remaining.coerceAtMost(d).toInt())
                return
            }
            remaining -= d
        }
    }

    fun setSpeed(v: Float) {
        speed = v.coerceIn(0.5f, 2.5f)
        discardPreloaded()
        _state.update { it.copy(speed = speed) }
        player?.let { p ->
            try {
                val was = p.isPlaying
                applySpeed(p)
                if (!was) p.pause()
            } catch (e: IllegalStateException) {}
        }
        try { systemTts?.setSpeechRate(speed) } catch (ignored: Exception) {}
    }

    fun stop() {
        generation++
        startJob?.cancel()
        playJob?.cancel()
        bgJob?.cancel()
        nextPageJob?.cancel()
        ticker?.cancel()
        // Speech requests that are already on their way are NOT cancelled: the server counts them against the quota
        // anyway, and the finished audio is saved to disk. Cancelling threw the audio away, and pressing play again
        // asked (and paid) for the same chunks a second time.
        releasePlayer()
        discardPreloaded()
        systemTts?.stop()
        plans.values.forEach { it.cancel() }
        plans.clear()
        synchronized(baseTexts) { baseTexts.clear() }
        plan = null
        nextPlanReady = null
        nextPageJob = null
        lastWord = null
        _state.value = ReadState(speed = speed)
    }

    // ------------------------------------------------------------------ sleep timer
    private val _sleepEndsAt = MutableStateFlow<Long?>(null)
    /** Wall-clock time (ms) at which the sleep timer ends, or null when no timer runs. */
    val sleepEndsAt: StateFlow<Long?> = _sleepEndsAt.asStateFlow()
    private var sleepJob: Job? = null
    @Volatile private var sleepVolumeFactor = 1f
    /** Called on the main thread after the timer stopped playback; the activity uses it to close the app. */
    @Volatile var onSleepTimerFinished: (() -> Unit)? = null

    fun startSleepTimer(minutes: Int) {
        cancelSleepTimer()
        if (minutes <= 0) return
        sleepVolumeFactor = 1f
        try { player?.setVolume(1f, 1f) } catch (_: Exception) { }
        val end = System.currentTimeMillis() + minutes * 60_000L
        _sleepEndsAt.value = end
        sleepJob = scope.launch {
            // Compare against wall-clock time so time spent with the screen/device asleep is counted.
            // During the final 30 seconds, gently fade generated audio instead of cutting it off abruptly.
            while (true) {
                val left = end - System.currentTimeMillis()
                if (left <= 0L) break
                val factor = if (left <= 30_000L) (left / 30_000f).coerceIn(0f, 1f) else 1f
                sleepVolumeFactor = factor
                try { player?.setVolume(factor, factor) } catch (_: Exception) { }
                delay(minOf(left, if (left <= 30_000L) 1_000L else 5_000L))
            }
            finishSleepTimer()
        }
    }

    fun cancelSleepTimer() {
        sleepJob?.cancel()
        sleepJob = null
        sleepVolumeFactor = 1f
        try { player?.setVolume(1f, 1f) } catch (_: Exception) { }
        _sleepEndsAt.value = null
    }

    /** The close button of the player: ends the playback and any sleep timer with it. */
    fun closePlayer() {
        cancelSleepTimer()
        stop()
    }

    private fun finishSleepTimer() {
        sleepJob = null
        sleepVolumeFactor = 1f
        _sleepEndsAt.value = null
        // Unlike a normal stop, speech requests that are still being generated are cancelled too.
        stop()
        inflight.values.forEach { it.cancel() }
        inflight.clear()
        try { systemTts?.shutdown() } catch (_: Exception) { }
        systemTts = null
        systemTtsReady = false
        onSleepTimerFinished?.invoke()
    }

    fun clearAudio() {
        stop()
        ttsDir.listFiles()?.forEach { it.delete() }
        ttsIndexDir.listFiles()?.forEach { it.delete() }
        synchronized(indexedClips) { indexedClips.clear() }
    }

    fun audioBytes(): Long = ttsDir.listFiles()?.sumOf { it.length() } ?: 0L

    private suspend fun openPage(startPage: Int, startSentence: Int) {
        val d = doc ?: return
        var page = startPage
        var sentence = startSentence
        while (page < d.pageCount) {
            _state.update {
                it.copy(
                    page = page, status = st(fa = "در حال آماده‌سازی صفحه ${page + 1}…", en = "Preparing page ${page + 1}…"), error = null,
                    sentences = emptyList(), sentenceIndex = -1, positionMs = 0, durationMs = 0, playing = false, engineLabels = emptyList(),
                    highlight = emptyList(), wordHighlight = emptyList(),
                )
            }
            val pl = awaitPlan(page)
            if (!_state.value.active) return
            if (pl == null) {
                if (_state.value.error == null) fail("آماده‌سازی صفحه ${page + 1} ممکن نشد. دوباره تلاش کنید.")
                return
            }
            if (pl.chunks.isEmpty()) {
                page++
                sentence = 0
                continue
            }
            activatePlan(pl)
            if (settings.state.value.ttsEngine == "system") {
                ensureSystemTts { playSystemSentence(sentence) }
            } else {
                playChunkAt(chunkOfSentence(pl, sentence), sentence)
            }
            return
        }
        stop()
    }

    private fun activatePlan(pl: Plan) {
        plan = pl
        nextPrepBlockedUntil = 0L
        lastWord = null
        val found = pl.rects?.count { it.isNotEmpty() } ?: 0
        val possible = pl.rects != null && pl.sentences.isNotEmpty() && found * 100 >= pl.sentences.size * 40
        _state.update {
            it.copy(
                page = pl.page, sentences = pl.sentences, rtl = pl.rtl, status = null, error = null,
                highlight = emptyList(), wordHighlight = emptyList(), sentenceIndex = -1,
                highlightPossible = possible,
                highlightNote = if (possible) null else (pl.note ?: if (pl.rects != null) "جمله‌ها روی PDF پیدا نشدند" else null),
                engineLabels = pl.engineLabels,
            )
        }
        startPrefetch(pl)
    }

    private fun planFor(page: Int): Deferred<Plan?> {
        val d = doc
        val uri = docUri
        val m = mode
        return plans.getOrPut("$page|${m.name}") {
            scope.async(Dispatchers.IO) {
                try {
                    withTimeout(PLAN_TIMEOUT_MS) { buildPlan(d, uri, m, page) }
                } catch (e: TimeoutCancellationException) {
                    failFor(page, "آماده‌سازی صفحه ${page + 1} بیش از حد طول کشید.")
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    failFor(page, "آماده‌سازی این صفحه ممکن نشد. دوباره تلاش کنید.")
                    null
                }
            }
        }
    }

    private suspend fun awaitPlan(page: Int): Plan? {
        val key = "$page|${mode.name}"
        val d = planFor(page)
        val r = try {
            d.await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        }
        if (r == null) plans.remove(key, d)
        return r
    }

    private suspend fun buildPlan(d: PdfDocument?, uri: String, m: ReadMode, page: Int): Plan? {
        if (d == null) return null
        val s = settings.state.value

        val ex = try {
            texts.extract(d, uri, page, s) { phase ->
                if (page == _state.value.page) _state.update { it.copy(status = phase) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // A cleanup/OCR-stage failure must not kill reading: fall back to the raw speech layer.
            val raw = try { textEngine.pageTextForSpeech(uri, page) } catch (_: Throwable) { null }
            if (!raw.isNullOrBlank()) PT.Ok(raw, "pdf text", false)
            else { failFor(page, "آماده‌سازی این صفحه ممکن نشد. دوباره تلاش کنید."); return null }
        }
        var text = when (ex) {
            is PT.Ok -> ex.text
            PT.NoText -> return Plan(page, emptyList(), emptyList(), false)
            is PT.Fail -> { failFor(page, ex.message); return null }
        }

        // For PDFs with a real text layer, use the geometry-aware speech selection rather than
        // the flat extraction stream. Scanned pages return null here and keep the existing OCR path.
        // Only when the extracted text really came from the PDF text layer: if the page was OCRed (scanned page that
        // carries a small typed stamp), the geometry layer would replace the OCR text by the stamp again.
        val fromPdfLayer = (ex as? PT.Ok)?.model.orEmpty().let { it.contains("pdf text", true) || it.contains("pdf-layer", true) }
        val speechLayer = if (!fromPdfLayer) null else try { textEngine.pageTextForSpeech(uri, page) } catch (_: Exception) { null }
        val hasGeometrySpeechLayer = !speechLayer.isNullOrBlank()
        if (hasGeometrySpeechLayer) {
            text = speechLayer!!
        } else {
            // Fallback OCR/PDF text can still contain folio numbers and running page furniture.
            // Strip only high-confidence page furniture here; keep captions, tables and technical prose.
            text = TextQuality.stripPageFurniture(text)
        }

        // A sentence that runs over the page break is read (and translated) as one: the open start of the next page is
        // added here and left out of that page. Only what is already known about the previous page is used (a jump
        // into the middle of the book must not start OCR of the page before).
        synchronized(baseTexts) { baseTexts[page] = text.trim() }
        run {
            val joined = texts.joinAcrossPages(
                text,
                { synchronized(baseTexts) { baseTexts[page - 1] } },
                { if (d != null) baseTextOf(d, uri, page + 1) else null },
            )
            if (joined.isNotBlank()) text = joined
        }

        // The source side of the highlight match: the same filtered text that is translated (no tables, no diagram labels).
        val sourceForHighlight = text

        val existingTranslation = if (m == ReadMode.TRANSLATE_AUDIO) texts.cached(AiTask.TRANSLATE, uri, page, s) else null
        // Reuse a page translation only if it was generated from this exact filtered source.
        // This prevents older cached translations from reintroducing diagram labels.
        val hasExistingTranslation = existingTranslation != null && existingTranslation.text.isNotBlank() &&
            (!hasGeometrySpeechLayer || existingTranslation.source?.trim() == text.trim())

        // Translation audio always uses the same page-level translation as the Translate tool:
        // send the complete page text in one AI request, then split only the finished translation
        // into speech sentences. Never translate independent paragraphs/segments here.

        var translationEngineUsed: String? = existingTranslation?.model
        val planKey = sha256("plan_v13_full_page_translation|$uri${app.pdfreader.data.DocPurge.tag(uri)}|$page|${m.name}|${s.translationEngine}|${s.sourceLanguage}|${s.targetLanguage}|${s.profile.name}|${if (s.profile == ReadingProfile.CUSTOM) s.customInstruction else ""}|${sha256(text)}")
        val cached = texts.cachedText(planKey)
        var rtl: Boolean
        if (cached != null) {
            if (cached == NO_TEXT_MARK) return Plan(page, emptyList(), emptyList(), false)
            text = cached
            rtl = if (m == ReadMode.TRANSLATE_AUDIO) s.targetLanguage in RTL_LANGS else isRtlText(text)
        } else {
            if (hasExistingTranslation) {
                text = existingTranslation!!.text
                rtl = s.targetLanguage in RTL_LANGS
                if (page == _state.value.page) {
                    _state.update { it.copy(status = st(fa = "استفاده از ترجمه‌ی قبلی صفحه (بدون مصرف توکن اضافه)…", en = "Using cached page translation…")) }
                }
            } else {
                rtl = isRtlText(text)
                if (m == ReadMode.TRANSLATE_AUDIO && s.sourceLanguage != s.targetLanguage) {
                    if (page == _state.value.page) _state.update { it.copy(status = st(fa = "در حال ترجمه برای تولید صدا…", en = "Translating for audio…")) }
                    when (val tr = texts.process(AiTask.TRANSLATE, uri, page, s, text)) {
                        is PT.Ok -> { text = tr.text; translationEngineUsed = tr.model }
                        is PT.Fail -> { failFor(page, tr.message); return null }
                        PT.NoText -> return Plan(page, emptyList(), emptyList(), false)
                    }
                    rtl = s.targetLanguage in RTL_LANGS
                }
            }
            texts.saveText(planKey, text)
        }

        val spoken = text.lines().filterNot { it.trimStart().startsWith("|") }.joinToString("\n")
        val sentences = try {
            splitSentences(plainForSpeech(spoken))
        } catch (_: Throwable) {
            plainForSpeech(spoken).lines().map { it.trim() }.filter { it.isNotEmpty() }
        }
        var rects: List<List<NRect>>? = null
        var ranges: List<IntRange?>? = null
        val chars: PageChars? = null
        var note: String? = null
        if (s.highlightPdf && sentences.isNotEmpty()) {
            if (m == ReadMode.ORIGINAL) {
                var map = textEngine.mapSentences(uri, page, sentences)
                var hit = map?.rects?.count { it.isNotEmpty() } ?: 0
                if (map != null && sentences.size >= 3 && hit * 100 < sentences.size * 45) {
                    val soft = splitSentences(plainForSpeech(TextQuality.localClean(spoken)))
                    if (soft.isNotEmpty() && soft != sentences) {
                        val map2 = textEngine.mapSentences(uri, page, soft)
                        val hit2 = map2?.rects?.count { it.isNotEmpty() } ?: 0
                        if (map2 != null && hit2 > hit) {
                            map = map2
                            hit = hit2
                            if (soft.size == sentences.size) {
                                rects = map2.rects
                                ranges = map2.ranges
                            }
                        }
                    }
                }
                if (rects == null) {
                    if (map == null) note = textEngine.lastError
                    else {
                        rects = map.rects
                        ranges = map.ranges
                        if (hit * 100 < sentences.size * 40) {
                            note = st(fa = "فقط بخشی از جمله‌ها روی PDF پیدا شد ($hit/${sentences.size})", en = "Only some sentences matched on PDF ($hit/${sentences.size})")
                        }
                    }
                }
            } else if (m == ReadMode.TRANSLATE_AUDIO && rects == null) {
                // The spoken sentences are a translation, so they are matched to the sentences of the SOURCE text that
                // was translated. Only that filtered text takes part (never the raw page text with its tables and
                // diagram labels), otherwise the highlight kept landing on tables the voice had skipped.
                val blank = Regex("""\n\s*\n""")
                val srcParas = sourceForHighlight.split(blank).map { it.trim() }.filter { it.isNotEmpty() }
                    .map { splitSentences(plainForSpeech(it)) }
                val srcSents = srcParas.flatten()
                val spokenParas = spoken.split(blank).map { it.trim() }.filter { it.isNotEmpty() }
                    .map { splitSentences(plainForSpeech(it)) }
                // The grouping must reproduce exactly the sentences that are spoken; if not, one group = whole page.
                val dstParas = if (spokenParas.flatten() == sentences) spokenParas else listOf(sentences)
                val map = if (srcSents.isNotEmpty()) textEngine.mapSentences(uri, page, srcSents) else null
                if (map != null && map.rects.any { it.isNotEmpty() }) {
                    val pick = HighlightAlign.map(
                        dstParas.map { para -> IntArray(para.size) { para[it].length } },
                        srcParas.map { para -> IntArray(para.size) { para[it].length } },
                        sentences.map { HighlightAlign.keys(it) },
                        srcSents.map { HighlightAlign.keys(it) },
                    )
                    val mapped = ArrayList<List<NRect>>(sentences.size)
                    val mappedRanges = ArrayList<IntRange?>(sentences.size)
                    for (i in sentences.indices) {
                        val j = pick.getOrElse(i) { -1 }
                        // Source sentences that no translated sentence picked are lit together with the one before.
                        val next = pick.getOrElse(i + 1) { j + 1 }
                        val end = if (j >= 0) (next - 1).coerceIn(j, j + 2) else j
                        mapped += if (j >= 0) (j..end).flatMap { map.rects.getOrNull(it).orEmpty() } else emptyList()
                        mappedRanges += if (j >= 0) map.ranges.getOrNull(j) else null
                    }
                    rects = mapped
                    ranges = mappedRanges
                    note = st(fa = "هایلایت تقریبی روی متن اصلی", en = "Approximate highlight on source text")
                }
            }
        }
        // Use several sentences so a lone page number like "۱" does not mis-label the engine.
        val labelSample = sentences.take(4).joinToString(" ").ifBlank { sentences.firstOrNull().orEmpty() }
        val labels = buildEngineLabels((ex as? PT.Ok)?.model, translationEngineUsed, labelSample, m, s)
        val geminiRouting = if (sentences.isEmpty()) null
            else HybridMediaRouter.decideTtsRouting(sentences.take(3).joinToString(" "), m, s)
        val geminiVoice = geminiRouting?.useGemini == true
        // Speech-only vowel marks harvested from the cleanup/translation request that already ran for this
        // page (no extra request). Display sentences and highlight mapping stay unmarked; a marked variant
        // is used only when it is word-for-word the display sentence, otherwise the plain sentence is spoken.
        val spokenSentences = if (geminiRouting?.isPersian == true) {
            sentences.map { sent -> try { texts.diacritizedSentence(sent) } catch (_: Exception) { null } ?: sent }
        } else sentences
        return Plan(page, sentences, buildChunks(spokenSentences, quotaSaving = geminiVoice, spelled = geminiRouting?.isPersian == true && s.persianVoiceStyle), rtl, rects, note, ranges, chars, labels)
    }

    private fun buildEngineLabels(ocrModel: String?, translationModel: String?, sample: String, readMode: ReadMode, s: ReadingSettings): List<String> {
        val labels = linkedSetOf<String>()
        val ocr = ocrModel?.trim().orEmpty()
        if (ocr.isNotBlank()) {
            val isPdfLayer = ocr.contains("PDF text", true) || ocr.contains("pdf-layer", true)
            labels += when {
                isPdfLayer -> "Text: PDF layer"
                ocr.contains("AI-assisted OCR", true) -> "OCR: AI OCR"
                ocr.contains("AI Correction", true) -> "OCR: Local"
                else -> "OCR: $ocr"
            }
            val correctionModel = Regex("""AI Correction \(([^)]+)\)""").find(ocr)?.groupValues?.getOrNull(1)
            if (ocr.contains("AI Correction", true) || ocr.contains("AI-assisted", true)) {
                labels += "Cleanup: ${correctionModel ?: "AI"}"
            }
        }
        if (readMode == ReadMode.TRANSLATE_AUDIO && s.sourceLanguage != s.targetLanguage) {
            val tr = translationModel?.trim().orEmpty()
            val provider = when {
                tr.contains("Google", true) && (tr.contains("AI", true) || tr.contains("Gemini", true)) -> "Google + AI"
                tr.contains("Google", true) -> "Google Translate"
                tr.contains("Gemini", true) -> "Gemini AI"
                tr.isNotBlank() -> tr
                s.translationEngine == "google" -> "Google Translate"
                s.translationEngine == "ai" -> "Gemini AI"
                else -> "Auto"
            }
            labels += "Translation: $provider"
        }
        if (s.ttsEngine == "system") {
            labels += "Voice: System TTS"
        } else {
            val routing = HybridMediaRouter.decideTtsRouting(sample, readMode, s)
            labels += if (routing.useGemini) "Voice: Gemini TTS" else "Voice: Edge TTS"
        }
        return labels.toList()
    }

    private fun startPrefetch(pl: Plan) {
        bgJob?.cancel()
        if (settings.state.value.ttsEngine == "system") return
        bgJob = scope.launch {
            val sample = pl.chunks.getOrNull(chunkIndex)?.text.orEmpty()
            val geminiVoiced = HybridMediaRouter.decideTtsRouting(sample, mode, settings.state.value).useGemini
            // Keep a longer queue ready (chunks are still generated one after another, never in parallel):
            // a slow request then no longer causes an audible gap.
            val targetAhead = if (geminiVoiced) 40_000L else 30_000L
            val maxPrepare = 3
            var ci = chunkIndex + 1
            var prepared = 0
            while (isActive && _state.value.playing && ci < pl.chunks.size && prepared < maxPrepare) {
                if (aheadMs() >= targetAhead) break
                val nextChunk = pl.chunks[ci]
                if (nextChunk.file == null) {
                    if (!ensureWithRetry(nextChunk)) break
                    prepared++
                }
                ci++
            }
            withContext(Dispatchers.Main) {
                maybePreload()
                maybePrepareNextPage()
            }
        }
    }

    private suspend fun ensureWithRetry(c: Chunk): Boolean {
        var wait = 2_000L
        for (attempt in 0 until 2) {
            if (ensureChunk(c) != null) return true
            if (lastSynthQuota) return false   // out of quota: a second round over all keys would only repeat the refusals
            if (attempt < 1) {
                delay(wait)
                wait = (wait * 2).coerceAtMost(6_000L)
            }
        }
        return false
    }

    private fun aheadMs(): Long {
        val pl = plan ?: return 0
        var ms = 0L
        for (i in chunkIndex + 1 until pl.chunks.size) {
            val c = pl.chunks[i]
            if (c.file == null) return ms
            ms += c.durationMs
        }
        nextPlanReady?.let { np ->
            for (c in np.chunks) {
                if (c.file == null) break
                ms += c.durationMs
            }
        }
        return ms
    }

    /** Remaining playback time on the current page (current chunk rest + later chunks). */
    private fun remainingMsOnPage(): Long {
        val pl = plan ?: return 0
        var ms = 0L
        val p = player
        if (p != null && chunkIndex in pl.chunks.indices) {
            val c = pl.chunks[chunkIndex]
            val pos = try { p.currentPosition.toLong() } catch (_: Exception) { 0L }
            val dur = when {
                c.durationMs > 0 -> c.durationMs
                else -> try { p.duration.toLong() } catch (_: Exception) { estimateMs(c) }
            }
            ms += (dur - pos).coerceAtLeast(0)
        }
        for (i in chunkIndex + 1 until pl.chunks.size) {
            ms += estimateMs(pl.chunks[i])
        }
        return ms
    }

    /**
     * When ~75 s remain on the current page, build the next page's plan and
     * synthesize its first two audio chunks so the page transition has little/no gap.
     */
    private fun maybePrepareNextPage() {
        if (settings.state.value.ttsEngine == "system") return
        if (!_state.value.active || !_state.value.playing) return
        if (nextPageJob?.isActive == true) return
        if (System.currentTimeMillis() < nextPrepBlockedUntil) return
        val d = doc ?: return
        val nextPage = _state.value.page + 1
        if (nextPage >= d.pageCount) return
        if (nextPlanReady?.page == nextPage) {
            // Plan ready; make sure the first two chunks are on disk (non-blocking fire-and-forget).
            val readyPlan = nextPlanReady
            val first = readyPlan?.chunks?.firstOrNull()
            val second = readyPlan?.chunks?.getOrNull(1)
            if ((first != null && first.file == null) || (second != null && second.file == null)) {
                nextPageJob = scope.launch {
                    var ok = true
                    if (first != null && first.file == null) ok = ensureWithRetry(first) && ok
                    if (ok && second != null && second.file == null) ok = ensureWithRetry(second)
                    if (!ok) nextPrepBlockedUntil = System.currentTimeMillis() + 45_000L
                }
            }
            return
        }
        // Start early (about 75 s before the end of the page): translating the next page and generating its
        // first chunk can take a long time, especially with Gemini.
        if (remainingMsOnPage() > 75_000L) return
        val gen = generation
        nextPageJob = scope.launch {
            try {
                val pl = awaitPlan(nextPage) ?: run {
                    nextPrepBlockedUntil = System.currentTimeMillis() + 45_000L
                    return@launch
                }
                if (gen != generation || !_state.value.active) return@launch
                if (pl.page != nextPage || pl.chunks.isEmpty()) return@launch
                // First chunk audio
                val firstOk = ensureWithRetry(pl.chunks.first())
                if (gen != generation || !_state.value.active) return@launch
                nextPlanReady = pl
                if (!firstOk) {
                    nextPrepBlockedUntil = System.currentTimeMillis() + 45_000L
                    return@launch
                }
                // The second chunk right behind it, so the new page starts with a queue instead of a gap.
                pl.chunks.getOrNull(1)?.let { if (it.file == null && !ensureWithRetry(it)) nextPrepBlockedUntil = System.currentTimeMillis() + 45_000L }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort; onPageDone will fall back to openPage.
            }
        }
    }

    private suspend fun ensureChunk(c: Chunk): File? {
        c.file?.let { return it }
        if (!_state.value.active) return null
        val gen = generation
        val st = settings.state.value
        val routing = HybridMediaRouter.decideTtsRouting(c.text, mode, st)
        val voice = if (routing.useGemini) st.voice.ifBlank { "Kore" } else resolveEdgeVoice(c.text)
        val engineTag = if (routing.useGemini) "gemini_tts" else "edge_tts"
        val key = sha256("tts|v7|$engineTag|$voice|${if (routing.isPersian) st.persianVoiceStyle else false}${if (routing.isPersian && st.persianVoiceStyle) "|d1" else ""}|${c.text}")
        // Gemini clips are stored as ".s.wav" (end-of-clip noise burst and hiss removed by the current detector). Earlier
        // versions kept them as ".q.wav" / ".p.wav" / ".wav"; those are cleaned once from disk instead of calling the API again.
        val f = File(ttsDir, if (routing.useGemini) "$key.v.wav" else "$key.p.wav")
        val legacy: File? = (if (routing.useGemini) listOf("$key.u.wav", "$key.t.wav", "$key.s.wav", "$key.r.wav", "$key.q.wav", "$key.p.wav", "$key.wav") else listOf("$key.wav"))
            .map { File(ttsDir, it) }
            .firstOrNull { it.exists() && it.length() > 44 }
        val ready: File? = when {
            f.exists() && f.length() > 44 -> f
            legacy != null -> withContext(Dispatchers.IO) { upgradeLegacy(legacy, f) }
            else -> {
                val job = inflight.getOrPut(key) {
                    scope.async(Dispatchers.IO) {
                        try {
                            if (!_state.value.active || gen != generation) null
                            else synthesizeTo(c.text, f, voice)
                        } finally {
                            inflight.remove(key)
                        }
                    }
                }
                val result = job.await()
                if (gen != generation || !_state.value.active) null else result
            }
        }
        if (ready != null) {
            indexAudio(docUri, ready)
            analyse(c, ready)
            trimAudioCacheIfNeeded()
        }
        return ready
    }

    private fun trimAudioCacheIfNeeded() {
        val maxBytes = 80L * 1024 * 1024
        val files = ttsDir.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        for (f in files) {
            if (total <= maxBytes) break
            val len = f.length()
            if (f.delete()) total -= len
        }
    }

    private suspend fun analyse(c: Chunk, f: File) = withContext(Dispatchers.IO) {
        val bytes = try { f.readBytes() } catch (e: Exception) { null }
        if (bytes != null && bytes.size > 44 && isWavHeader(bytes)) {
            val dur = Wav.durationMs(bytes)
            c.durationMs = dur
            c.starts = try { SentenceTiming.align(c.lens, dur, Wav.pauses(bytes)) } catch (e: Exception) { null }
        } else {
            c.durationMs = audioDurationMs(f).takeIf { it > 0 } ?: estimateDurationFromText(c)
            c.starts = try { SentenceTiming.align(c.lens, c.durationMs, emptyList()) } catch (e: Exception) { null }
        }
        c.file = f
    }

    private fun isWavHeader(b: ByteArray): Boolean =
        b.size >= 12 && b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() &&
            b[2] == 'F'.code.toByte() && b[3] == 'F'.code.toByte()

    private fun audioDurationMs(f: File): Long = try {
        val r = android.media.MediaMetadataRetriever()
        r.setDataSource(f.absolutePath)
        val ms = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        r.release()
        ms
    } catch (e: Exception) {
        try {
            val mp = MediaPlayer()
            mp.setDataSource(f.absolutePath)
            mp.prepare()
            val d = mp.duration.toLong().coerceAtLeast(0)
            mp.release()
            d
        } catch (e2: Exception) { 0L }
    }

    private fun estimateDurationFromText(c: Chunk): Long {
        val chars = c.text.length.coerceAtLeast(1)
        return (chars * 1000L / 14).coerceIn(800L, 120_000L)
    }

    // ---- Tap-to-translate: paragraphs of a page with their position, and the translation of one paragraph ----
    private val paraCache = HashMap<String, List<ParaItem>>()

    /** Paragraphs of [page] with their rectangles (empty when the page has no text layer: scanned pages). */
    suspend fun pageParagraphs(doc: PdfDocument, uri: String, page: Int): List<ParaItem> {
        val key = "$uri|$page"
        paraCache[key]?.let { return it }
        val blocks = textEngine.pageBlocks(uri, page) ?: return emptyList()
        val out = blocks.map { ParaItem(it.text, listOf(it.rect)) }
        if (out.isNotEmpty()) paraCache[key] = out
        return out
    }

    suspend fun sentenceAt(uri: String, page: Int, x: Float, y: Float): SentencePick? =
        try { textEngine.sentenceAt(uri, page, x, y) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    /** Translates one paragraph into the target language of the settings (cached like every other translation). */
    suspend fun translateParagraph(uri: String, page: Int, text: String): ParaTranslation {
        val s = settings.state.value
        val rtl = s.targetLanguage in RTL_LANGS
        return try {
            val res = texts.translateSegments(uri, page, s, listOf(text))
            val item = res.items?.firstOrNull()?.trim().orEmpty()
            if (item.isNotEmpty()) ParaTranslation(item, null, rtl) else ParaTranslation(null, res.error, rtl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ParaTranslation(null, e.message, rtl)
        }
    }

    private fun upgradeLegacy(legacy: File, target: File): File {
        return try {
            val bytes = legacy.readBytes()
            // Only real WAV data can be cleaned; anything else (e.g. MP3) is used as it is.
            if (!isWavHeader(bytes)) return legacy
            val polished = Wav.polish(bytes)
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.writeBytes(polished)
            if (tmp.renameTo(target)) {
                legacy.delete()
                target
            } else legacy
        } catch (e: Exception) {
            legacy
        }
    }

    private suspend fun synthesizeTo(text: String, f: File, voice: String): File? {
        return try {
            val audio = synth(text, voice) ?: return null
            val tmp = File(f.parentFile, f.name + ".tmp")
            val isMp3 = audio.size >= 3 && (
                (audio[0] == 0xFF.toByte() && (audio[1].toInt() and 0xE0) == 0xE0) ||
                    (audio[0] == 'I'.code.toByte() && audio[1] == 'D'.code.toByte() && audio[2] == '3'.code.toByte())
            )
            val isWav = audio.size >= 4 &&
                audio[0] == 'R'.code.toByte() && audio[1] == 'I'.code.toByte() &&
                audio[2] == 'F'.code.toByte() && audio[3] == 'F'.code.toByte()
            tmp.writeBytes(if (isMp3) audio else if (isWav) Wav.polish(audio) else Wav.polish(audio))
            if (tmp.renameTo(f)) f else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastSynthError = "ذخیره‌ی صدا ممکن نشد: " + (e.message ?: e.javaClass.simpleName)
            null
        }
    }

    private fun resolveEdgeVoice(spokenText: String): String {
        val s = settings.state.value
        // Never force an English Edge voice onto Arabic-script / Persian text.
        val lang = when (mode) {
            ReadMode.TRANSLATE_AUDIO -> s.targetLanguage.ifBlank { "fa" }
            ReadMode.ORIGINAL -> when {
                HybridMediaRouter.isPersian(spokenText) -> "fa"
                s.sourceLanguage.isNotBlank() && s.sourceLanguage != "auto" -> s.sourceLanguage
                else -> EdgeTts.detectLang(spokenText)
            }
        }
        return EdgeTts.voiceFor(lang, s.edgeVoice.ifBlank { "fa-IR-DilaraNeural" })
    }

    private suspend fun synth(text: String, voice: String): ByteArray? {
        val s = settings.state.value
        val routing = HybridMediaRouter.decideTtsRouting(text, mode, s)
        lastSynthQuota = false

        if (routing.useGemini) {
            // Same voice id sounds slightly different on every TTS model. Unless the user fixed a model in the
            // settings, keep using the model that last produced audio, so the narrator does not change mid-book.
            val preferred = s.preferredTtsModel.ifBlank { stickyTtsModel }
            var activeModel = ""
            val edgeDirect = System.currentTimeMillis() < edgeUntilMs
            var geminiErr = ""
            if (!edgeDirect) {
                // Acronyms ("BFW", "P&ID"), tags, digits and symbols are spelled the Persian way, and a short narrator
                // direction is added, so the voice does not drift into an English accent. Display text is unchanged.
                val spokenText = if (routing.isPersian && s.persianVoiceStyle) PersianSpeech.prepare(text) else text
                val styleDirection = if (routing.isPersian && s.persianVoiceStyle) PersianSpeech.styleDirection() else ""
                val outcome = router.synthesize(
                    spokenText, voice.ifBlank { s.voice.ifBlank { "Kore" } }, preferred,
                    onModelActive = { activeModel = it },
                    style = styleDirection,
                )
                lastSynthQuota = outcome is AiRouter.Outcome.Failed &&
                    (outcome.reason == AiRouter.Reason.ALL_COOLING_DOWN || outcome.detail.contains("DAILY_QUOTA"))
                if (outcome is AiRouter.Outcome.Ok && outcome.audio != null && outcome.audio!!.isNotEmpty()) {
                    lastSynthError = ""
                    if (s.preferredTtsModel.isBlank() && activeModel.isNotBlank()) stickyTtsModel = activeModel
                    return outcome.audio
                }
                geminiErr = if (outcome is AiRouter.Outcome.Failed) texts.describe(outcome) else "پاسخ صوتی خالی از Gemini"
            }
            // Edge is used for Persian ONLY when the user explicitly allowed it (settings, "this once", or "until the quota resets").
            // For foreign text the user picked Gemini over Edge, so falling back to Edge on a Gemini failure is fine.
            val allowEdge = !routing.isPersian || s.ttsFallbackEdgeFa || edgeDirect || (edgeOnceText != null && edgeOnceText == text)
            if (!allowEdge) {
                edgeOfferPending = true
                lastSynthError = "تولید صوت فارسی با Gemini ناموفق بود: $geminiErr"
                return null
            }
            // Fallback: Edge with a voice for the spoken language (explicit Persian voice for Persian text — never English).
            try {
                val fallbackVoice = if (routing.isPersian) EdgeTts.voiceFor("fa", s.edgeVoice.ifBlank { "fa-IR-DilaraNeural" })
                    else resolveEdgeVoice(text)
                val fallbackText = if (routing.isPersian && s.persianVoiceStyle) PersianSpeech.prepare(text) else text
                val bytes = EdgeTts.synthesize(fallbackText, fallbackVoice)
                if (bytes.isNotEmpty()) {
                    if (edgeOnceText == text) edgeOnceText = null   // "just this once" is used up
                    lastSynthError = "Gemini ناموفق بود؛ از Edge ($fallbackVoice) استفاده شد. $geminiErr"
                    return bytes
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastSynthError = "تولید صوت ناموفق: Gemini: $geminiErr | Edge: ${e.message}"
                return null
            }
            lastSynthError = "تولید صوت با مدل‌های Gemini ناموفق بود: $geminiErr"
            return null
        }

        val edgeVoice = resolveEdgeVoice(text)
        try {
            val bytes = EdgeTts.synthesize(text, edgeVoice)
            if (bytes.isNotEmpty()) {
                lastSynthError = ""
                return bytes
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastSynthError = "Edge-TTS: ${e.message}"
        }

        if (s.ttsFallbackGemini) {
            val o = router.synthesize(text, s.voice.ifBlank { "Kore" }, s.preferredTtsModel)
            if (o is AiRouter.Outcome.Ok && o.audio != null && o.audio!!.isNotEmpty()) {
                lastSynthError = ""
                return o.audio
            }
        }
        return null
    }

    private fun chunkOfSentence(pl: Plan, sentence: Int): Int =
        pl.chunks.indexOfFirst { sentence in it.first..it.last }.coerceAtLeast(0)

    private fun playChunkAt(ci: Int, startSentence: Int? = null, startMs: Int = 0) {
        val pl = plan ?: return
        val chunk = pl.chunks.getOrNull(ci) ?: return
        val gen = ++generation
        chunkIndex = ci
        ticker?.cancel()
        discardPreloaded()
        lastWord = null
        playJob?.cancel()

        if (settings.state.value.ttsEngine == "system") {
            ensureSystemTts { playSystemSentence(startSentence ?: chunk.first) }
            return
        }

        playJob = scope.launch {
            try {
                if (chunk.file == null) {
                    val routing = HybridMediaRouter.decideTtsRouting(chunk.text, mode, settings.state.value)
                    val msg = if (routing.useGemini) st(fa = "در حال تولید صدا (Gemini)…", en = "Generating audio (Gemini)…")
                        else st(fa = "در حال تولید صدا (Edge)…", en = "Generating audio (Edge)…")
                    _state.update { it.copy(status = msg, error = null) }
                }
                val f = ensureChunk(chunk)
                if (gen != generation || !_state.value.active) return@launch
                if (f == null) {
                    val err = lastSynthError.ifBlank {
                        st(
                            fa = "تولید صدا ممکن نشد. اتصال اینترنت یا تنظیمات TTS را بررسی کنید.",
                            en = "Could not generate audio. Check network or TTS settings.",
                        )
                    }
                    val routingNow = HybridMediaRouter.decideTtsRouting(chunk.text, mode, settings.state.value)
                    val offer = edgeOfferPending && routingNow.isPersian && !settings.state.value.ttsFallbackEdgeFa
                    edgeOfferPending = false
                    if (offer) { failedChunkIndex = ci; failedChunkText = chunk.text }
                    fail(err, offer)
                    return@launch
                }
                var offset = startMs
                if (startSentence != null && startSentence in chunk.first..chunk.last) {
                    val st = chunk.starts
                    val k = startSentence - chunk.first
                    offset = if (st != null && k in st.indices) {
                        st[k].toInt()
                    } else {
                        val total = (chunk.first..chunk.last).sumOf { pl.sentences[it].length + 1 }.coerceAtLeast(1)
                        val before = (chunk.first until startSentence).sumOf { pl.sentences[it].length + 1 }
                        (chunk.durationMs * before / total).toInt()
                    }
                }
                startPrefetch(pl)
                startPlayer(f, ci, offset, gen, startSentence ?: chunk.first)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) fail("پخش صدا ممکن نشد: " + (e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private fun newPlayer(f: File): MediaPlayer {
        val mp = MediaPlayer()
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(f.absolutePath)
            mp.setVolume(sleepVolumeFactor, sleepVolumeFactor)
            if (speed != 1f && Build.VERSION.SDK_INT >= 23) {
                try { mp.playbackParams = PlaybackParams().setSpeed(speed) } catch (e: Exception) {}
            }
        } catch (e: Exception) {
            try { mp.release() } catch (ignored: Exception) {}
            throw e
        }
        return mp
    }

    private fun startPlayer(f: File, ci: Int, offsetMs: Int, gen: Int, initialSentence: Int = -1) {
        releasePlayer()
        val mp = try {
            newPlayer(f)
        } catch (e: Exception) {
            fail("پخش صدا ممکن نشد.")
            return
        }
        var prepared = false
        try {
            mp.setOnPreparedListener { p ->
                prepared = true
                if (gen != generation) {
                    try { p.release() } catch (ignored: Exception) {}
                    return@setOnPreparedListener
                }
                if (needsSpeed(p)) applySpeed(p)
                if (offsetMs > 0) {
                    p.seekTo(offsetMs)
                    seekTargetMs = offsetMs.toLong()
                    seekIssuedAt = System.currentTimeMillis()
                } else seekTargetMs = -1L
                p.start()
                val pl = plan
                val c = pl?.chunks?.getOrNull(ci)
                val currentSent = if (initialSentence >= 0) initialSentence else (c?.first ?: 0)
                _state.update {
                    it.copy(
                        playing = true,
                        status = null,
                        error = null,
                        sentenceIndex = currentSent,
                        highlight = pl?.rects?.getOrNull(currentSent).orEmpty(),
                    )
                }
                startTicker(gen)
            }
            mp.setOnCompletionListener { onChunkDone(ci) }
            mp.setOnErrorListener { _, _, _ ->
                if (gen == generation) fail("خطا در پخش فایل صوتی.")
                true
            }
            player = mp
            mp.prepareAsync()
        } catch (e: Exception) {
            if (!prepared) try { mp.release() } catch (ignored: Exception) {}
            fail("آماده‌سازی پخش ناموفق بود.")
        }
    }

    private fun maybePreload() {
        if (preloaded != null) return
        val pl = plan ?: return
        val nextCi = chunkIndex + 1
        val targetPlan = if (nextCi < pl.chunks.size) pl else nextPlanReady
        val targetCi = if (nextCi < pl.chunks.size) nextCi else 0
        if (targetPlan == null) return
        val nextChunk = targetPlan.chunks.getOrNull(targetCi) ?: return
        val f = nextChunk.file ?: return
        if (!f.exists() || f.length() <= 44) return

        val mp = try { newPlayer(f) } catch (e: Exception) { return }
        val holder = Preloaded(targetCi, mp, targetPlan)
        preloaded = holder
        mp.setOnPreparedListener { holder.ready = true }
        mp.setOnErrorListener { _, _, _ ->
            discardPreloaded()
            true
        }
        try { mp.prepareAsync() } catch (e: Exception) { discardPreloaded() }
    }

    private fun discardPreloaded() {
        preloaded?.let {
            try { it.mp.release() } catch (ignored: Exception) {}
        }
        preloaded = null
    }

    private fun onChunkDone(ci: Int) {
        try {
            val pl = plan ?: return
            if (ci + 1 < pl.chunks.size) {
                val nextCi = ci + 1
                chunkIndex = nextCi
                val pre = preloaded
                if (pre != null && pre.ci == nextCi && pre.ready && pre.plan === pl) {
                    handoverTo(pre)
                } else {
                    discardPreloaded()
                    playChunkAt(nextCi)
                }
            } else {
                onPageDone()
            }
        } catch (e: Exception) {
            try {
                discardPreloaded()
                releasePlayer()
            } catch (_: Exception) {}
            fail("خطا در جابجایی به قطعه بعدی. دوباره پخش را شروع کنید.")
        }
    }

    private fun handoverTo(pre: Preloaded) {
        val targetPlayer = pre.mp
        preloaded = null
        try {
            val gen = ++generation
            player?.let { try { it.release() } catch (ignored: Exception) {} }
            player = targetPlayer
            val p = targetPlayer
            val c = pre.plan.chunks.getOrNull(pre.ci) ?: run {
                releasePlayer()
                return
            }
            chunkIndex = pre.ci
            p.setOnCompletionListener { onChunkDone(pre.ci) }
            p.setOnErrorListener { _, _, _ ->
                if (gen == generation) fail("خطا در پخش فایل صوتی.")
                true
            }
            if (needsSpeed(p)) applySpeed(p)
            p.start()
            _state.update {
                it.copy(
                    playing = true,
                    status = null,
                    error = null,
                    sentenceIndex = c.first,
                    highlight = pre.plan.rects?.getOrNull(c.first).orEmpty(),
                )
            }
            startTicker(gen)
            startPrefetch(pre.plan)
        } catch (e: Exception) {
            try { targetPlayer.release() } catch (ignored: Exception) {}
            player = null
            playChunkAt(pre.ci)
        }
    }

    private fun onPageDone() {
        val d = doc ?: return
        val nextPage = _state.value.page + 1
        if (nextPage >= d.pageCount) {
            stop()
            return
        }
        val ready = nextPlanReady
        if (ready != null && ready.page == nextPage && ready.chunks.isNotEmpty()) {
            nextPlanReady = null
            nextPageJob?.cancel()
            nextPageJob = null
            activatePlan(ready)
            if (settings.state.value.ttsEngine == "system") {
                ensureSystemTts { playSystemSentence(0) }
            } else {
                playChunkAt(0)
            }
            return
        }
        scope.launch { openPage(nextPage, 0) }
    }

    private fun needsSpeed(p: MediaPlayer): Boolean =
        speed != 1f && Build.VERSION.SDK_INT >= 23 && p.playbackParams?.speed != speed

    private fun applySpeed(p: MediaPlayer) {
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                p.playbackParams = PlaybackParams().setSpeed(speed)
            } catch (e: Exception) {}
        }
    }

    private fun startTicker(gen: Int) {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive && gen == generation) {
                updateProgress()
                maybePreload()
                maybePrepareNextPage()
                delay(100)
            }
        }
    }

    private fun updateProgress() {
        try {
            val pl = plan ?: return
            val p = player ?: return
            val c = pl.chunks.getOrNull(chunkIndex) ?: return
            val rawPos = try { p.currentPosition.toLong() } catch (e: Exception) { return }
            // Right after a seek (jump to a sentence, drag the slider, restart) the player still reports the old
            // position for a moment, which flashed the highlight on the first sentence of the chunk. Use the target.
            val pos = if (seekTargetMs >= 0) {
                if (System.currentTimeMillis() - seekIssuedAt < 900L && kotlin.math.abs(rawPos - seekTargetMs) > 400L) seekTargetMs
                else { seekTargetMs = -1L; rawPos }
            } else rawPos
            val dur = if (c.durationMs > 0) c.durationMs else try { p.duration.toLong() } catch (e: Exception) { 0L }
            val maxSentIdx = pl.sentences.lastIndex.coerceAtLeast(0)
            var idx = c.first.coerceIn(0, maxSentIdx)
            val st = c.starts
            if (st != null && st.size == c.last - c.first + 1) {
                val t = pos + 120
                for (i in st.indices) {
                    if (st[i] <= t) idx = (c.first + i).coerceIn(0, maxSentIdx) else break
                }
            } else {
                val safeFirst = c.first.coerceIn(0, maxSentIdx)
                val safeLast = c.last.coerceIn(safeFirst, maxSentIdx)
                val total = (safeFirst..safeLast).sumOf { pl.sentences.getOrNull(it)?.length?.plus(1) ?: 1 }.coerceAtLeast(1)
                val frac = if (dur > 0) (pos.toDouble() / dur).let { if (it.isNaN() || it.isInfinite()) 0.0 else it.coerceIn(0.0, 1.0) } else 0.0
                var acc = 0
                for (i in safeFirst..safeLast) {
                    acc += (pl.sentences.getOrNull(i)?.length ?: 0) + 1
                    idx = i
                    if (acc.toDouble() / total >= frac) break
                }
            }
            val before = pl.chunks.take(chunkIndex).sumOf { estimateMs(it) }
            val all = pl.chunks.sumOf { estimateMs(it) }
            val hl = if (idx != _state.value.sentenceIndex) pl.rects?.getOrNull(idx).orEmpty() else null
            val word = currentWord(pl, c, idx, pos)
            val wordRects: List<NRect>? = if (word != lastWord) {
                lastWord = word
                if (word == null) emptyList() else pl.chars?.let { TextPick.rects(it, word.first, word.last) } ?: emptyList()
            } else null
            val ahead = aheadMs()
            _state.update {
                it.copy(
                    sentenceIndex = idx, positionMs = before + pos, durationMs = maxOf(all, before + dur),
                    highlight = hl ?: it.highlight, wordHighlight = wordRects ?: it.wordHighlight, aheadMs = ahead,
                )
            }
        } catch (ignored: Throwable) {}
    }

    private fun currentWord(pl: Plan, c: Chunk, idx: Int, posMs: Long): IntRange? {
        val chars = pl.chars ?: return null
        val range = pl.ranges?.getOrNull(idx) ?: return null
        val st = c.starts ?: return null
        val k = idx - c.first
        if (k !in st.indices) return null
        val from = st[k]
        val to = if (k + 1 < st.size) st[k + 1] else (c.durationMs - 100).coerceAtLeast(from + 200)
        val text = chars.text
        val words = ArrayList<IntRange>()
        var i = range.first.coerceAtLeast(0)
        val end = minOf(range.last, text.length - 1)
        while (i <= end) {
            while (i <= end && text[i].isWhitespace()) i++
            val ws = i
            while (i <= end && !text[i].isWhitespace()) i++
            if (i > ws) words += ws until i
        }
        if (words.isEmpty()) return null
        val total = words.sumOf { it.last - it.first + 2 }
        val denom = (to - from).coerceAtLeast(1)
        val rawFrac = (posMs + 120 - from).toDouble() / denom
        val frac = if (rawFrac.isNaN() || rawFrac.isInfinite()) 0.0 else rawFrac.coerceIn(0.0, 0.999)
        var acc = 0
        for (w in words) {
            acc += w.last - w.first + 2
            if (acc.toDouble() / total > frac) return w
        }
        return words.last()
    }

    private fun estimateMs(c: Chunk): Long = if (c.durationMs > 0) c.durationMs else c.text.length * 70L

    private fun fail(message: String, edgeOffer: Boolean = false) {
        ticker?.cancel()
        try { player?.pause() } catch (e: Exception) {}
        try { systemTts?.stop() } catch (e: Exception) {}
        _state.update { it.copy(error = message, playing = false, status = null, edgeOffer = edgeOffer) }
    }

    /** User chose "use Edge just this once" after Gemini failed: retry only the failed chunk with Edge. */
    fun useEdgeOnce() {
        val text = failedChunkText ?: return
        val ci = failedChunkIndex
        if (ci < 0 || !_state.value.active) return
        edgeOnceText = text
        _state.update {
            it.copy(
                error = null, edgeOffer = false,
                status = st(fa = "در حال تولید صدا (Edge، فقط این بار)…", en = "Generating audio (Edge, this time only)…"),
            )
        }
        playChunkAt(ci)
    }

    /** User chose "continue with Edge until the Gemini quota resets": no more Gemini requests until then. */
    fun useEdgeUntilQuotaReset() {
        val text = failedChunkText ?: return
        val ci = failedChunkIndex
        if (ci < 0 || !_state.value.active) return
        edgeUntilMs = System.currentTimeMillis() + millisUntilGeminiQuotaReset()
        edgeOnceText = text
        _state.update {
            it.copy(
                error = null, edgeOffer = false,
                status = st(fa = "در حال تولید صدا (Edge، تا بازنشانی سهمیه)…", en = "Generating audio (Edge, until the quota resets)…"),
            )
        }
        playChunkAt(ci)
    }

    /** Gemini's free daily quota resets at midnight Pacific time. */
    private fun millisUntilGeminiQuotaReset(now: Long = System.currentTimeMillis()): Long {
        val zone = java.time.ZoneId.of("America/Los_Angeles")
        val next = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1)
            .atStartOfDay(zone).toInstant().toEpochMilli()
        return (next - now).coerceIn(15 * 60_000L, 12 * 60 * 60_000L)
    }

    private fun failFor(page: Int, message: String) {
        if (page == _state.value.page) fail(message)
    }

    private fun releasePlayer() {
        discardPreloaded()
        player?.let { try { it.release() } catch (e: Exception) {} }
        player = null
    }

    private val ABBREVS = setOf(
        "fig", "figs", "figure", "figures", "eq", "eqs", "equation", "ref", "refs",
        "al", "et al", "eg", "e.g", "ie", "i.e", "vs", "dr", "mr", "mrs", "ms",
        "prof", "dept", "sec", "secs", "section", "approx", "no", "nos", "vol",
        "pp", "p", "ch", "chap", "app", "inc", "ltd", "corp", "co"
    )

    private fun isAbbreviation(word: String): Boolean {
        val clean = word.lowercase().trim().removeSuffix(".")
        return clean in ABBREVS || (clean.length == 1 && clean[0].isLetter())
    }

    private fun splitSentences(t: String): List<String> {
        val paragraphs = t.split(Regex("\\n+")).map { it.trim() }.filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        for (para in paragraphs) {
            val n = para.length
            var start = 0
            var i = 0
            while (i < n) {
                val ch = para[i]
                if (ch == '.' || ch == '!' || ch == '?' || ch == '؟' || ch == '۔' || ch == '…') {
                    val nextChar = if (i + 1 < n) para[i + 1] else ' '
                    if (ch == '.' && nextChar.isDigit()) {
                        i++
                        continue
                    }
                    if (ch == '.') {
                        val prevSpace = para.lastIndexOf(' ', i - 1).coerceAtLeast(start)
                        val wordBefore = para.substring(prevSpace, i).trim()
                        if (isAbbreviation(wordBefore)) {
                            i++
                            continue
                        }
                    }
                    var j = i + 1
                    while (j < n && (para[j] == ' ' || para[j] == '\t' || para[j] == '"' || para[j] == '»' || para[j] == '”' || para[j] == ')')) {
                        j++
                    }
                    if (j == n) {
                        val s = para.substring(start, n).trim()
                        if (s.isNotEmpty()) out += s
                        start = n
                        break
                    } else if (j > i + 1) {
                        val next = para[j]
                        if (next.isUpperCase() || next in '\u0600'..'\u06FF' || next in "«\"“‘'([•-*" || next.isDigit()) {
                            val s = para.substring(start, j).trim()
                            if (s.isNotEmpty()) out += s
                            start = j
                            i = j - 1
                        }
                    }
                }
                i++
            }
            if (start < n) {
                val s = para.substring(start, n).trim()
                if (s.isNotEmpty()) out += s
            }
        }
        // Very long sentences are read in one breath and are where the voice swaps words (حداقل/حداکثر).
        // Splitting them at commas gives breathing points and a finer highlight step at the same time;
        // each piece is still a substring of the page, so sentence-to-rect mapping keeps working.
        return out.flatMap { splitLongSentence(it) }
    }

    /**
     * Groups sentences into audio requests. Every request counts against the (very small) free daily quota of the
     * Gemini voice models, so for the Persian voice the chunks are longer than for Edge — but no longer ~1400
     * characters: in chunks that long the generative voice measurably swapped words for their antonyms
     * (حداقل read as حداکثر) and drifted in volume. ~700 characters keeps a page at roughly 5-6 requests
     * while each request stays short enough to be read faithfully. The first chunk stays short so playback
     * starts quickly.
     */
    private fun buildChunks(sentences: List<String>, quotaSaving: Boolean = false, spelled: Boolean = false): List<Chunk> {
        val out = mutableListOf<Chunk>()
        var i = 0
        while (i < sentences.size) {
            var text = sentences[i]
            val start = i
            val targetLen = if (out.isEmpty()) (if (quotaSaving) 300 else 110) else (if (quotaSaving) 700 else 400)
            val hardCap = if (out.isEmpty()) (if (quotaSaving) 480 else 220) else (if (quotaSaving) 900 else 520)
            while (i + 1 < sentences.size) {
                val nextLen = sentences[i + 1].length
                if (text.length >= targetLen && text.any { it.isLetter() }) break
                if (text.length >= 80 && text.length + nextLen > hardCap) break
                i++
                // A heading or paragraph without end punctuation gets a full stop for the voice, so it ends cleanly.
                text = "${closed(text)} ${sentences[i]}"
            }
            val end = i
            // Sentence timing follows what is really spoken (spelled-out acronyms and numbers take longer).
            val lens = IntArray(end - start + 1) {
                val raw = sentences[start + it]
                val said = if (spelled) try { PersianSpeech.prepare(raw) } catch (_: Throwable) { raw } else raw
                said.length + 3 * said.count { ch -> ch.isDigit() }
            }
            out += Chunk(closed(text), start, end, lens)
            i++
        }
        return out
    }

    private fun closed(t: String): String {
        val last = t.trimEnd().trimEnd('"', '»', '”', ')', ']').lastOrNull() ?: return t
        return if (last in ".!?؟۔…:؛;،,") t else t.trimEnd() + "."
    }

    private fun isRtlText(s: String): Boolean {
        var rtl = 0
        var ltr = 0
        for (ch in s) {
            when (Character.getDirectionality(ch)) {
                Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> rtl++
                Character.DIRECTIONALITY_LEFT_TO_RIGHT -> ltr++
                else -> {}
            }
        }
        return rtl > 0 && rtl >= ltr
    }

    fun wavDurationMs(f: File): Long = try {
        f.inputStream().use { ins ->
            val h = ByteArray(44)
            if (ins.read(h) < 44) 0L else {
                val byteRate = ByteBuffer.wrap(h, 28, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (byteRate > 0) (f.length() - 44) * 1000L / byteRate else 0L
            }
        }
    } catch (e: Exception) { 0L }
}