package app.pdfreader.ai

import app.pdfreader.ui.l10n.tr
import android.graphics.Bitmap
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.util.Log
import android.util.LruCache
import app.pdfreader.core.pdf.PdfDocument
import app.pdfreader.tts.PdfiumTextEngine
import app.pdfreader.tts.NRect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.ByteArrayOutputStream

sealed interface PT {
    class Ok(val text: String, val model: String = "", val fromCache: Boolean = false, val source: String? = null, val via: String? = null) : PT
    data object NoText : PT
    class Fail(val message: String) : PT
}

class PageTextService(
    private val dao: AiDao,
    private val router: AiRouter,
    private val engine: PdfiumTextEngine,
    private val appContext: Context,
) {
    private val session = LruCache<String, String>(300)
    private val sessionEngine = LruCache<String, String>(300)
    private val googleSemaphore = Semaphore(2)

    fun clearSession() = session.evictAll()

        private fun uiFa(s: ReadingSettings): Boolean = s.appLanguage != "en"

private fun extractKey(docUri: String, page: Int, s: ReadingSettings, structured: Boolean = false) = sha256(
        "v25|$docUri${app.pdfreader.data.DocPurge.tag(docUri)}|$page|${s.sourceLanguage}|${s.ocrEngine}|${s.aiLocalCorrection}|${s.ocrQualityThreshold}|${s.stripHeaders}|${s.aiTypedTextCleanup}|${s.localPageCleanup}" +
            (if (structured) "|structfx1" else "") + (if (s.aiTypedTextCleanup) "|harakat1" else "")
    )

    private fun finalKey(task: AiTask, docUri: String, page: Int, s: ReadingSettings) = sha256(
        "v23${if (task == AiTask.TRANSLATE) "f2" else ""}|$docUri${app.pdfreader.data.DocPurge.tag(docUri)}|$page|${task.name}|${if (task == AiTask.TRANSLATE) s.translationEngine else "ai"}|${s.sourceLanguage}|${s.targetLanguage}|${s.profile.name}|${s.aiTypedTextCleanup}|${s.localPageCleanup}|" +
            (if (s.profile == ReadingProfile.CUSTOM) s.customInstruction else "") + (if (s.aiTypedTextCleanup) "|harakat1" else "")
    )

    private fun contentKey(task: AiTask, s: ReadingSettings, text: String): String = sha256(
        // Only translation output changed (stricter prompt); handout/explain caches stay valid.
        "${if (task == AiTask.TRANSLATE) "v16" else "v15"}|content|${task.name}|${if (task == AiTask.TRANSLATE) s.translationEngine else "ai"}|${s.targetLanguage}|${s.profile.name}|" +
            (if (s.profile == ReadingProfile.CUSTOM) s.customInstruction else "") + "|" +
            sha256(text.trim().lowercase())
    )

    suspend fun cached(task: AiTask, docUri: String, page: Int, s: ReadingSettings): PT.Ok? {
        val k = finalKey(task, docUri, page, s)
        return dao.cached(k)?.let { PT.Ok(it.text, it.model, true, dao.cached("$k|src")?.text) }
    }

    /**
     * The text of another page as it is used to judge a page break: watermark ids and page furniture removed.
     * With [cacheOnly] nothing new is extracted (no OCR / AI is started for a neighbour page).
     */
    suspend fun flowBase(
        doc: PdfDocument, docUri: String, page: Int, s: ReadingSettings, structured: Boolean, cacheOnly: Boolean = false,
    ): String? {
        if (page < 0 || page >= doc.pageCount) return null
        val key = extractKey(docUri, page, s, structured)
        val raw: String? = session.get(key)?.takeIf { it != Prompts.NO_TEXT }
            ?: dao.cached("ocr|${s.ocrEngine}|$key")?.text
        val text = raw ?: if (cacheOnly) return null else (extract(doc, docUri, page, s, false, structured) as? PT.Ok)?.text
        return text?.let { TextQuality.stripPageFurniture(TextQuality.stripChannelHandles(it)).trim() }?.takeIf { it.isNotEmpty() }
    }

    /**
     * Makes the page's text whole at the page breaks: when the previous page left a sentence open, the first sentence of
     * this page was already added to that page and is removed here; when this page ends in the middle of a sentence, the
     * start of the next page (up to its first sentence end) is appended. [prevText] / [nextText] return the neighbours'
     * [flowBase] texts, so both sides take the same decision.
     */
    suspend fun joinAcrossPages(text: String, prevText: suspend () -> String?, nextText: suspend () -> String?): String {
        var t = text.trim()
        if (t.isEmpty()) return t
        try {
            val prev = prevText()
            if (prev != null && PageFlow.endsOpen(prev) && PageFlow.startsContinuation(prev, t)) {
                val head = PageFlow.headFragment(t)
                if (head != null) {
                    val rest = t.substring(head.length).trim()
                    // a page that is nothing but that fragment keeps it (it would otherwise vanish from both pages)
                    if (rest.isNotBlank()) t = rest
                }
            }
            if (PageFlow.endsOpen(t)) {
                val next = nextText()
                if (next != null && PageFlow.startsContinuation(t, next)) {
                    PageFlow.headFragment(next)?.let { head -> t = PageFlow.glue(t, head) }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) { }
        return t
    }

    /**
     * Check if text is already written in the target language (avoiding wasteful translation calls).
     */
    fun isAlreadyTargetLanguage(text: String, targetLang: String): Boolean {
        val letters = text.filter { it.isLetter() }
        if (letters.length < 20) return false
        if (targetLang in RTL_LANGS) {
            val rtlLetters = letters.count { ch ->
                ch in '\u0600'..'\u06FF' || ch in '\u0750'..'\u077F' || ch in '\uFB50'..'\uFDFF' || ch in '\uFE70'..'\uFEFF'
            }
            return (rtlLetters.toDouble() / letters.length) > 0.65
        }
        if (targetLang == "en") {
            val latinLetters = letters.count { it in 'a'..'z' || it in 'A'..'Z' }
            return (latinLetters.toDouble() / letters.length) > 0.80
        }
        return false
    }

    suspend fun extract(
        doc: PdfDocument, docUri: String, page: Int, s: ReadingSettings,
        force: Boolean = false, structured: Boolean = false, onPhase: (String) -> Unit = {},
    ): PT {
        // structured = true is used for translation: the geometry-based text (tables kept as rows/columns, margin
        // watermark removed) is preferred whenever it really found a table or watermark; otherwise plain reading order.
        val key = extractKey(docUri, page, s, structured)
        if (!force) {
            session.get(key)?.let {
            return if (it == Prompts.NO_TEXT) PT.NoText else PT.Ok(it, sessionEngine.get(key).orEmpty(), true)
        }
            dao.cached("ocr|${s.ocrEngine}|$key")?.let {
                session.put(key, it.text)
                sessionEngine.put(key, it.model)
                return PT.Ok(it.text, it.model, true)
            }
        }
        val textOnly = s.ocrEngine == "text"
        var verdict = TextVerdict(PageTextKind.NONE, if (force) tr("OCR درخواستی", "OCR requested") else "")
        var layer = ""
        // Typed text is never OCR'd, also when a page is read again (force): force only skips the saved copy.
        run {
            onPhase(if (uiFa(s)) "در حال بررسی لایه‌ی متنی صفحه ${page + 1}…" else "Checking text layer on page ${page + 1}…")
            val raw = try {
                // Speech uses plain reading order. Translation explicitly prefers geometry-based
                // extraction so headings, tables, and line boundaries survive into translation.
                val plain = engine.pageText(docUri, page)?.takeIf { it.trim().length >= 20 }
                val noiseOrCaption = plain != null && (
                    TextQuality.hasPublisherNoise(plain) ||
                        Regex("""(?i)\b(?:table|جدول)\s*\d""").containsMatchIn(plain)
                    )
                // Translation: what is cut out of the book as a picture (figures, tables, their captions and labels)
                // is not translated, so no caption or label of a drawing leaks into the text.
                val tmpPages = HashMap<Int, android.graphics.Bitmap>()
                val lay = if (structured) try { layoutOf(doc, docUri, page, tmpPages) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } else null
                for (b in tmpPages.values) { try { b.recycle() } catch (_: Throwable) { } }
                val geo = if (structured || noiseOrCaption || plain == null) {
                    engine.pageTextStructured(docUri, page, lay?.regions.orEmpty(), lay?.text.orEmpty())
                } else null
                when {
                    geo == null -> plain
                    plain == null -> geo
                    geo.trim().length >= 20 && (structured || noiseOrCaption || geo.contains("| --- |")) -> geo
                    else -> plain
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (raw != null) {
                // Channel stamps ("@id-@id") must not count as text: otherwise a scanned page whose only
                // typed text is the stamp is judged CLEAN and OCR is skipped.
                val stripped = TextQuality.stripChannelHandles(raw)
                layer = stripped
                verdict = TextQuality.assess(stripped)
            }
        }
        // Typed-text-only mode: never OCR. Clean whatever the PDF text layer gives us.
        if (textOnly && !force) {
            if (layer.isBlank()) {
                onPhase(if (uiFa(s)) "لایه‌ی متنی ندارد؛ حالت «فقط متن تایپ‌شده» OCR را اجرا نمی‌کند." else "No text layer; typed-text-only mode will not OCR.")
                return PT.NoText
            }
            // Even if assess marks it GARBLED, still try to clean and speak it — user opted out of OCR.
            val cleaned = cleanLayer(layer, key, page, s, onPhase, preserveLayout = structured)
            if (cleaned is PT.NoText && layer.trim().length >= 20) {
                // Soft fallback: return lightly cleaned original instead of empty / OCR
                val soft = TextQuality.localClean(layer).ifBlank { layer.trim() }
                if (soft.isNotBlank()) {
                    return commitPageText(
                        key, soft, localGood = false, engine = "pdf-layer", s = s,
                        via = if (uiFa(s)) "متن PDF (پاکسازی ملایم)" else "PDF text (soft clean)",
                        onPhase = onPhase, allowAiRepair = false, preserveLayout = structured,
                    )
                }
            }
            return cleaned
        }
        // GENERAL scanned-page guard (any book): a page can carry a small typed text layer (channel stamp, library
        // stamp, page number, a few typed words) on top of a scanned image. That tiny layer looks "clean", so the
        // image text used to be skipped and only the stamp was read. If most of the visible ink on the page is NOT
        // covered by the text layer's character boxes, the text layer does not represent the page: run OCR instead.
        // (An invisible OCR layer from a scanner covers the ink, so such PDFs still use their fast text layer.)
        // Only a small layer can be a stamp over a scan. A full one is a typed page, also in two columns or around figures.
        if (verdict.kind == PageTextKind.CLEAN && !textOnly && layer.length < 600 && layerMissesPageContent(doc, docUri, page, layer)) {
            onPhase(if (uiFa(s)) "لایه‌ی متنی فقط بخش کوچکی از صفحه است؛ OCR صفحه ${page + 1}…" else "Text layer covers only a small part of page ${page + 1}; OCR…")
            val ocr = ocrPage(doc, key, page, s, "OCR (لایه‌ی متنی ناقص)", onPhase)
            // If OCR finds nothing usable, fall back to the typed layer below rather than losing the page.
            if (ocr is PT.Ok && ocr.text.isNotBlank()) return ocr
        }
        if (verdict.kind == PageTextKind.CLEAN) {
            val cleaned = cleanLayer(layer, key, page, s, onPhase, preserveLayout = structured)
            // localClean wiped a non-empty layer → treat as suspicious, try OCR once
            if (cleaned is PT.NoText && layer.trim().length >= 40) {
                onPhase(if (uiFa(s)) "پاک‌سازی محلی متن را خالی کرد؛ OCR صفحه ${page + 1}…" else "Local clean emptied text; OCR page ${page + 1}…")
                return ocrPage(doc, key, page, s, "OCR (پس از پاک‌سازی خالی)", onPhase)
            }
            return cleaned
        }
        onPhase(
            if (verdict.kind == PageTextKind.GARBLED) "متن PDF مخدوش است (${verdict.reason})؛ OCR صفحه ${page + 1}…"
            else "صفحه‌ی اسکن‌شده؛ OCR فشرده‌ی صفحه ${page + 1}…"
        )
        return ocrPage(doc, key, page, s, if (verdict.kind == PageTextKind.GARBLED) "OCR (متن مخدوش)" else "OCR", onPhase)
    }

    
    /** Optional low-token AI repair shared by every tool that calls extract(). */
    /**
     * True when the page's visible ink is mostly OUTSIDE the boxes of its text-layer characters, i.e. the page is
     * (largely) an image and the text layer is only a small stamp/overlay. Cheap: one 400 px render, one pass.
     */
    private suspend fun layerMissesPageContent(doc: PdfDocument, docUri: String, page: Int, layer: String): Boolean {
        return try {
            // Decided only from the page's geometry (where the ink is, where the typed characters are), never from
            // what the text says, so it does not depend on any particular book, language, stamp or watermark.
            val boxes = engine.charBoxes(docUri, page) ?: return false
            // Typed body text (several wide lines) means a typed page, however many pictures of tables or figures
            // it carries. A header / footer / stamp on a scanned page does not make that many.
            if (typedLines(boxes).count { it >= 0.45f } >= 4) return false
            withContext(Dispatchers.Default) {
                val bmp = withContext(Dispatchers.IO) { doc.render(page, 600) }
                try {
                    val w = bmp.width; val h = bmp.height
                    if (w < 50 || h < 50) return@withContext false
                    val px = IntArray(w * h)
                    bmp.getPixels(px, 0, w, 0, 0, w, h)
                    val lum = IntArray(w * h) { i ->
                        val c = px[i]
                        ((c shr 16 and 0xFF) * 3 + (c shr 8 and 0xFF) * 6 + (c and 0xFF)) / 10
                    }
                    // Paper level = bright percentile; ink = clearly darker than paper.
                    val hist = IntArray(256); for (v in lum) hist[v]++
                    var acc = 0; var paper = 255
                    val target = (lum.size * 0.80).toInt()
                    for (v in 0..255) { acc += hist[v]; if (acc >= target) { paper = v; break } }
                    val limit = paper - 70
                    if (limit < 20) return@withContext false
                    val covered = BooleanArray(w * h)
                    val padX = (w * 0.012f).toInt().coerceAtLeast(1)
                    val padY = (h * 0.006f).toInt().coerceAtLeast(1)
                    for (b in boxes) {
                        val x0 = ((b.l * w).toInt() - padX).coerceIn(0, w - 1)
                        val x1 = ((b.r * w).toInt() + padX).coerceIn(0, w - 1)
                        val y0 = ((b.t * h).toInt() - padY).coerceIn(0, h - 1)
                        val y1 = ((b.b * h).toInt() + padY).coerceIn(0, h - 1)
                        for (y in y0..y1) { val row = y * w; for (x in x0..x1) covered[row + x] = true }
                    }
                    var ink = 0; var outside = 0
                    val rowInk = IntArray(h)
                    for (y in 0 until h) {
                        val row = y * w
                        for (x in 0 until w) {
                            val i = row + x
                            if (lum[i] < limit) { ink++; if (!covered[i]) { outside++; rowInk[y]++ } }
                        }
                    }
                    if (ink < lum.size * 0.004 || outside < ink * 0.55) return@withContext false
                    // 2) The uncovered ink must look like TEXT LINES (many separate horizontal bands of line height),
                    //    not like a figure / diagram / photo, which has only a few big blobs.
                    val minRow = (w * 0.015f).toInt().coerceAtLeast(2)
                    val minBand = (h * 0.004f).toInt().coerceAtLeast(2)
                    val maxBand = (h * 0.05f).toInt()
                    var bands = 0
                    var y = 0
                    while (y < h) {
                        if (rowInk[y] < minRow) { y++; continue }
                        var e = y
                        while (e < h && rowInk[e] >= minRow) e++
                        if (e - y in minBand..maxBand) bands++
                        y = e
                    }
                    // Image text must also outnumber the typed lines: a typed page with a large labelled figure keeps
                    // its own (exact) layer, while long headers / stamps on a scanned page cannot hide the scan.
                    bands >= 8 && bands > typedLines(boxes).size
                } finally { bmp.recycle() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Widths (share of the page width) of the horizontal lines of typed text. A line needs 3+ characters side by
     * side, so slanted or vertical stamps do not add lines.
     */
    private fun typedLines(boxes: List<NRect>): List<Float> {
        val widths = ArrayList<Float>()
        var count = 0
        var lineY = -1f
        var left = 1f
        var right = 0f
        for (b in boxes.sortedBy { it.t + it.b }) {
            val y = (b.t + b.b) / 2f
            if (count == 0 || y - lineY > (b.b - b.t) * 0.6f) {
                if (count >= 3) widths.add(right - left)
                count = 0
                lineY = y
                left = 1f
                right = 0f
            }
            count++
            left = minOf(left, b.l)
            right = maxOf(right, b.r)
        }
        if (count >= 3) widths.add(right - left)
        return widths
    }

    private fun wantsRepair(s: ReadingSettings, localGood: Boolean, text: String = ""): Boolean {
        if (s.textRepair == "off") return false
        if (s.textRepair == "always") return true
        // "weak" (default): also force repair when publisher noise or a table caption without Markdown grid
        if (!localGood) return true
        if (text.isNotBlank() && TextQuality.hasPublisherNoise(text)) return true
        val hasTableCaption = Regex("""(?i)\b(?:table|جدول)\s*\d""").containsMatchIn(text)
        val hasMdTable = text.contains("| ---") || text.contains("|---")
        if (hasTableCaption && !hasMdTable) return true
        return false
    }

    private suspend fun maybeRepair(
        text: String,
        localGood: Boolean,
        s: ReadingSettings,
        onPhase: (String) -> Unit,
    ): Pair<String, String> {
        var work = if (s.stripHeaders) TextQuality.stripPublisherNoise(text) else text
        if (work.isBlank() || work == Prompts.NO_TEXT) return text to ""
        if (!wantsRepair(s, localGood, work)) return work to ""
        val fa = uiFa(s)
        onPhase(if (fa) "آماده‌سازی متن با AI (پاکسازی + جدول)…" else "AI text prep (cleanup + tables)…")
        return when (val o = router.run(Capability.TEXT, Prompts.buildOcrRepair(s, work.take(30000)), s.preferredModel)) {
            is AiRouter.Outcome.Ok -> {
                var out = harvestHarakat(o.text.trim())
                if (out.contains(Prompts.NO_TEXT) && out.length < 32) return text to ""
                if (out.isBlank()) return text to ""
                // Reject pathological shrink
                if (out.length < text.length / 4 && text.length > 200) return text to ""
                if (s.stripHeaders) out = TextQuality.stripPageFurniture(out)
                else out = TextQuality.localClean(out)
                // Local geometry table promotion as a second pass on residual grids
                out = TextQuality.promoteTables(out)
                if (out.isBlank()) text to "" else out to (o.model.ifBlank { "repair" })
            }
            is AiRouter.Outcome.Failed -> text to ""
        }
    }

    private suspend fun commitPageText(
        key: String,
        text: String,
        localGood: Boolean,
        engine: String,
        s: ReadingSettings,
        via: String,
        onPhase: (String) -> Unit,
        allowAiRepair: Boolean = true,
        forceAiRepair: Boolean = false,
        preserveLayout: Boolean = false,
        aiRereadModel: String = "",
    ): PT {
        val text = TextQuality.stripChannelHandles(text)
        // Deterministic page cleanup runs locally before any optional AI repair when enabled.
        // Typed-text-only mode keeps the aggressive body cleanup (no tables/captions).
        // If the user disabled localPageCleanup, only normalize whitespace so speech/highlight stay close to the PDF layer.
        val locallyCleaned = when {
            preserveLayout -> TextQuality.translationLayoutCleanup(text, s.stripHeaders)
            // The AI already read the page image and left out furniture: only normalise whitespace.
            aiRereadModel.isNotBlank() -> TextQuality.localClean(text)
            s.ocrEngine == "text" -> TextQuality.readingBodyCleanup(text)
            s.localPageCleanup -> TextQuality.manualPageCleanup(text)
            else -> TextQuality.localClean(text)
        }
        val safeLocal = if (locallyCleaned.isBlank() && text.isNotBlank()) text else locallyCleaned
        if (s.localPageCleanup) {
            val removedLines = text.lines().filter { line ->
                line.isNotBlank() && locallyCleaned.lines().none { it.trim() == line.trim() }
            }
            if (removedLines.isNotEmpty()) {
                dao.upsertCache(CacheEntity("ocr_removed|$key", removedLines.joinToString("\n"), "Quarantined cleanup text", System.currentTimeMillis()))
            }
        }
        // AI OCR repair is intentionally limited to on-device OCR results.
        // Online Vision output is already model-produced and must not trigger another paid request.
        val (finalText, repairModel) = if (allowAiRepair && (forceAiRepair || s.aiLocalCorrection)) {
            maybeRepair(safeLocal, localGood, s.copy(textRepair = "always"), onPhase)
        } else safeLocal to ""
        if (finalText.isBlank() || finalText == Prompts.NO_TEXT) {
            session.put(key, Prompts.NO_TEXT)
            return PT.NoText
        }
        session.put(key, finalText)
        val label = if (aiRereadModel.isNotBlank()) {
            "Local OCR + AI Re-read ($aiRereadModel)"
        } else if (repairModel.isNotBlank()) {
            if (s.ocrEngine == "local") "Local OCR + AI Correction ($repairModel)" else "AI-assisted OCR"
        } else if (engine == "pdf-layer") "PDF text layer" else "Local OCR"
        dao.upsertCache(CacheEntity("ocr|${s.ocrEngine}|$key", finalText, label, System.currentTimeMillis()))
        sessionEngine.put(key, label)
        val via2 = if (repairModel.isNotBlank()) "$via · $label" else via
        return PT.Ok(finalText, label, false, null, via2)
    }

    /** Grayscale + mild contrast boost for OCR. */
    private fun enhanceForOcr(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val cm = ColorMatrix().apply {
            setSaturation(0f)
            val c = 1.25f
            val t = (-0.125f * 255f)
            postConcat(ColorMatrix(floatArrayOf(
                c, 0f, 0f, 0f, t,
                0f, c, 0f, 0f, t,
                0f, 0f, c, 0f, t,
                0f, 0f, 0f, 1f, 0f,
            )))
        }
        Canvas(out).drawBitmap(src, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(cm) })
        return out
    }

    private suspend fun cleanLayer(
        layer: String, key: String, page: Int, s: ReadingSettings,
        onPhase: (String) -> Unit, preserveLayout: Boolean = false,
    ): PT {
        val typedOnly = s.ocrEngine == "text"
        onPhase(
            if (preserveLayout) {
                if (uiFa(s)) "حفظ ساختار صفحه برای ترجمه…" else "Preserving page structure for translation…"
            } else if (typedOnly) {
                if (uiFa(s)) "متن تایپ‌شده؛ حذف هدر/فوتر، جدول، کپشن و اضافات…"
                else "Typed text; stripping headers, tables, captions and extras…"
            } else {
                if (uiFa(s)) "متن سالم PDF؛ پردازش سریع محلی…"
                else "Clean PDF text; local processing…"
            }
        )
        // Typed-text-only mode: aggressive body cleanup (headers, footers, page numbers,
        // footnotes, figure/table captions, tables). Other modes stay conservative.
        var local = when {
            preserveLayout -> TextQuality.translationLayoutCleanup(layer, s.stripHeaders)
            typedOnly -> TextQuality.readingBodyCleanup(layer)
            s.stripHeaders -> TextQuality.stripPageFurniture(layer)
            else -> TextQuality.localClean(layer)
        }
        if (local.isBlank()) return PT.NoText
        // This optional path is deliberately limited to the native, selectable PDF text layer.
        // Scanned/OCR text continues to use the existing local/OCR repair settings.
        // In typed-only mode we already removed tables/captions; AI cleanup may reintroduce them — skip by default
        // unless the user explicitly enabled aiTypedTextCleanup.
        var cleanupModel = ""
        if (!preserveLayout && s.aiTypedTextCleanup && local.length <= 30000) {
            onPhase(if (uiFa(s)) "پاک‌سازی هوشمند متن تایپ‌شده با AI…" else "AI cleanup of selectable PDF text…")
            val input = local
            when (val result = router.run(Capability.TEXT, Prompts.buildTypedTextCleanup(s, input), s.preferredModel)) {
                is AiRouter.Outcome.Ok -> {
                    val candidate = harvestHarakat(result.text.trim())
                    val safe = candidate.isNotBlank() && candidate != Prompts.NO_TEXT &&
                        !(input.length > 300 && candidate.length < input.length / 3)
                    if (safe) {
                        // For typed-only reading, re-run body cleanup so AI does not bring tables/captions back.
                        local = if (typedOnly) TextQuality.readingBodyCleanup(candidate)
                        else TextQuality.promoteTables(candidate)
                        cleanupModel = result.model.ifBlank { "AI" }
                    }
                }
                is AiRouter.Outcome.Failed -> {
                    // Keep the local-cleaned original; optional AI failure must never block reading.
                    onPhase(if (uiFa(s)) "پاک‌سازی AI در دسترس نبود؛ متن محلی استفاده شد." else "AI cleanup unavailable; using locally cleaned text.")
                }
            }
        } else if (!preserveLayout && s.aiTypedTextCleanup && local.length > 12000) {
            onPhase(if (uiFa(s)) "متن این صفحه طولانی است؛ برای جلوگیری از حذف ناخواسته، پاک‌سازی AI رد شد." else "Page text is long; skipped AI cleanup to avoid truncation.")
        }
        val committed = commitPageText(
            key, local, localGood = true, engine = "pdf-layer", s = s,
            via = if (typedOnly) "متن PDF · بدنه خواندنی" else "متن PDF",
            onPhase = onPhase,
            // Body already cleaned offline in typed-only mode; avoid a second aggressive AI pass unless requested.
            allowAiRepair = if (typedOnly || preserveLayout) false else (!s.aiTypedTextCleanup || local.length > 12000),
            preserveLayout = preserveLayout,
        )
        return if (committed is PT.Ok && cleanupModel.isNotBlank())
            PT.Ok(committed.text, "pdf-layer+AI-cleanup ($cleanupModel)", committed.fromCache, committed.source, "متن PDF · پاک‌سازی AI")
        else committed
    }

    /** Three public modes: local, ai (text-only correction), and auto. */
    private fun ocrMode(s: ReadingSettings): String = when (s.ocrEngine) {
        "ai", "ai_ocr" -> "ai"
        "local", "local_only", "local_fa", "local_en" -> "local"
        else -> "auto"
    }

    private class LocalOcrOutcome(
        val text: String, val engine: String, val good: Boolean, val failure: String?,
        val quality: Int = 0,
    )

    private fun engineLabel(engine: String): String =
        if (engine == "mlkit") "ML Kit" else "Tesseract فارسی (آفلاین)"

    /**
     * Runs the on-device recognizers. Source language decides which one runs:
     * fa/ar -> Tesseract (fas) only, other explicit languages -> ML Kit only,
     * auto -> ML Kit first, Tesseract only if the Latin result is weak.
     */
    private suspend fun runLocalOcr(doc: PdfDocument, bmp: Bitmap, page: Int, s: ReadingSettings): LocalOcrOutcome {
        val fa = uiFa(s)
        val explicitlyRtl = s.sourceLanguage == "fa" || s.sourceLanguage == "ar"
        var failure: String? = null

        var latinText = ""
        if (!explicitlyRtl) {
            val raw = try {
                withContext(Dispatchers.Default) { LocalOcr.recognize(bmp) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = if (fa) "OCR ML Kit اجرا نشد: ${e.message ?: e.javaClass.simpleName}" else "ML Kit OCR failed: ${e.message ?: e.javaClass.simpleName}"
                ""
            }
            if (raw.isNotBlank()) {
                latinText = if (s.stripHeaders) TextQuality.stripPageFurniture(raw) else TextQuality.localClean(raw)
            }
        }
        val latinQuality = TextQuality.ocrQualityScore(latinText, OcrScript.LATIN, null)
        val latinGood = latinText.isNotBlank() && latinQuality >= s.ocrQualityThreshold

        var persianText = ""
        var persianConf: Int? = null
        // A Persian/Arabic scan with a few Latin words (names, titles, footnotes) makes ML Kit return only those words
        // (or junk). So whenever the Latin result is weak or short, the Persian recognizer runs too - whatever the
        // source-language setting is - and the better of the two is used below.
        val needPersian = explicitlyRtl || !latinGood || latinText.length < 150
        if (needPersian) {
            // Tesseract reads small Persian print better from a larger render.
            val big: Bitmap? = try {
                withContext(Dispatchers.IO) { doc.render(page, 2200) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            val src = big ?: bmp
            try {
                val r = withContext(Dispatchers.Default) { LocalOcr.recognizePersian(appContext, src) }
                persianConf = if (r.confidence >= 0) r.confidence else null
                if (r.text.isNotBlank()) {
                    persianText = if (s.stripHeaders) TextQuality.stripPageFurniture(r.text) else TextQuality.localClean(r.text)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e("PageTextService", "Persian OCR failed", t)
                failure = if (fa) "OCR فارسی محلی اجرا نشد: ${t.message ?: t.javaClass.simpleName}" else "Local Persian OCR failed: ${t.message ?: t.javaClass.simpleName}"
            } finally {
                big?.recycle()
            }
        }

        val persianLetters = persianText.count { it in '\u0600'..'\u06FF' || it in '\uFB50'..'\uFEFF' }
        val latinLetters = latinText.count { it in 'A'..'Z' || it in 'a'..'z' }
        val usePersian = persianText.isNotBlank() && (
            explicitlyRtl ||
                (persianLetters >= 12 && persianLetters > latinLetters / 2) ||
                (latinText.length < 40 && persianLetters >= 8)
            )
        return if (usePersian) {
            LocalOcrOutcome(
                persianText, "tesseract-fas",
                TextQuality.ocrQualityScore(persianText, OcrScript.PERSIAN, persianConf) >= s.ocrQualityThreshold &&
                    (persianConf == null || persianConf >= s.ocrMinConfidence),
                failure, TextQuality.ocrQualityScore(persianText, OcrScript.PERSIAN, persianConf)
            )
        } else {
            LocalOcrOutcome(latinText, if (latinText.isBlank()) "" else "mlkit", latinGood, failure, latinQuality)
        }
    }

    /**
     * OCR path. Mode (Settings → OCR engine):
     *  - local:      on-device first; if empty or low quality, try online (Gemini Vision);
     *                if online is unavailable, keep the best local text (marked low quality).
     *  - local_only: on-device only, never goes online.
     *  - online:     Gemini Vision only.
     */
    /**
     * Sends the page image + the local OCR draft to a vision model and returns (cleanText, modelName), or null when
     * the AI could not produce a trustworthy result (no vision model, network, empty or suspiciously short output).
     */
    private suspend fun aiRereadPage(
        doc: PdfDocument, page: Int, draft: String, s: ReadingSettings, onPhase: (String) -> Unit,
    ): Pair<String, String>? {
        val fa = uiFa(s)
        onPhase(if (fa) "بازخوانی کامل صفحه ${page + 1} با AI (دیدن تصویر صفحه)…" else "AI re-reading page ${page + 1} from the image…")
        val jpeg: ByteArray = try {
            withContext(Dispatchers.IO) {
                val bmp = doc.render(page, 1600)
                try {
                    val bos = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, 85, bos)
                    bos.toByteArray()
                } finally { bmp.recycle() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return null
        }
        val outcome = try {
            router.run(Capability.VISION, Prompts.buildVisionReread(s, draft.take(12000), jpeg), s.preferredModel)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return null
        }
        if (outcome !is AiRouter.Outcome.Ok) return null
        var out = outcome.text.trim()
            .removePrefix("```markdown").removePrefix("```text").removePrefix("```").removeSuffix("```").trim()
        if (out.isBlank() || (out.contains(Prompts.NO_TEXT) && out.length < 32)) return null
        out = TextQuality.stripChannelHandles(out)
        // Reject a pathological shrink relative to a healthy local draft (the model refused or summarised).
        val draftLetters = draft.count { it.isLetter() }
        val outLetters = out.count { it.isLetter() }
        if (draftLetters > 300 && outLetters < draftLetters * 0.45) return null
        if (outLetters < 8) return null
        return out to outcome.model
    }

    private suspend fun ocrPage(
        doc: PdfDocument, key: String, page: Int, s: ReadingSettings, via: String,
        onPhase: (String) -> Unit = {},
    ): PT {
        val mode = ocrMode(s)
        val fa = uiFa(s)
        var bmp = try {
            withContext(Dispatchers.IO) {
                val raw = doc.render(page, 1800)
                val enhanced = enhanceForOcr(raw)
                if (enhanced !== raw) raw.recycle()
                enhanced
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return PT.Fail(if (fa) "رندر صفحه برای OCR ممکن نشد." else "Could not render page for OCR.")
        }

        var local = try {
            onPhase(if (fa) "OCR محلی صفحه ${page + 1}…" else "Local OCR page ${page + 1}…")
            runLocalOcr(doc, bmp, page, s)
        } catch (e: CancellationException) {
            bmp.recycle()
            throw e
        } catch (t: Throwable) {
            Log.e("PageTextService", "Local OCR failed", t)
            LocalOcrOutcome("", "", false, t.message, 0)
        }

        // Auto mode gets one deterministic higher-resolution local retry before AI is considered.
        if (mode == "auto" && local.quality < s.ocrQualityThreshold) {
            onPhase(if (fa) "کیفیت OCR کافی نیست (${local.quality}٪)؛ تلاش مجدد محلی…" else "OCR quality is low (${local.quality}%); retrying locally…")
            val retry = try {
                withContext(Dispatchers.IO) {
                    val raw = doc.render(page, 2600)
                    val enhanced = enhanceForOcr(raw)
                    if (enhanced !== raw) raw.recycle()
                    enhanced
                }
            } catch (_: Throwable) { null }
            if (retry != null) {
                val second = try { runLocalOcr(doc, retry, page, s) }
                catch (e: CancellationException) { retry.recycle(); bmp.recycle(); throw e }
                catch (_: Throwable) { null }
                retry.recycle()
                if (second != null && second.quality > local.quality) local = second
            }
        }

        bmp.recycle()
        if (local.text.isBlank()) {
            return local.failure?.let { PT.Fail(it) } ?: PT.NoText
        }

        val shouldUseAi = mode == "ai" ||
            (mode == "auto" && local.quality < s.ocrQualityThreshold) ||
            (mode == "local" && s.aiLocalCorrection)
        val status = when {
            shouldUseAi -> if (fa) "اصلاح متن و ساختار استخراج‌شده با AI…" else "AI correction of extracted text and layout…"
            local.good -> if (fa) "کیفیت OCR مناسب است (${local.quality}٪)." else "OCR quality is sufficient (${local.quality}%)."
            else -> if (fa) "خروجی محلی با کیفیت پایین نگه داشته شد (${local.quality}٪)." else "Keeping low-confidence local OCR (${local.quality}%)."
        }
        onPhase(status)
        val weak = if (local.good) "" else if (fa) " · کیفیت ${local.quality}٪" else " · quality ${local.quality}%"
        // AI re-read: the model looks at the page IMAGE (the local OCR text is only a draft), so text that local OCR
        // missed (headings, bullets, whole paragraphs) is recovered and the result is a clean, readable page.
        // Falls back to the old text-only repair below when no vision model / network is available.
        if (shouldUseAi) {
            val reread = aiRereadPage(doc, page, local.text, s, onPhase)
            if (reread != null) {
                return commitPageText(
                    key = key,
                    text = reread.first,
                    localGood = true,
                    engine = local.engine,
                    s = s,
                    via = "$via · ${engineLabel(local.engine)}$weak",
                    onPhase = onPhase,
                    allowAiRepair = false,
                    aiRereadModel = reread.second.ifBlank { "vision" },
                )
            }
        }
        return commitPageText(
            key = key,
            text = local.text,
            localGood = local.good,
            engine = local.engine,
            s = s,
            via = "$via · ${engineLabel(local.engine)}$weak",
            onPhase = onPhase,
            allowAiRepair = shouldUseAi,
            forceAiRepair = shouldUseAi,
        )
    }


    /** Unified cache methods */
    suspend fun cachedOcrMethod(docUri: String, page: Int, s: ReadingSettings, structured: Boolean = false): String? {
        val key = extractKey(docUri, page, s, structured)
        return dao.cached("ocr|${s.ocrEngine}|$key")?.model
    }

    suspend fun removedTextForPage(docUri: String, page: Int, s: ReadingSettings, structured: Boolean = false): String? {
        val key = extractKey(docUri, page, s, structured)
        return dao.cached("ocr_removed|$key")?.text
    }

    suspend fun cachedText(key: String): String? = dao.cached(key)?.text
    suspend fun loadSavedText(key: String): String? = cachedText(key)

    suspend fun saveText(key: String, text: String) =
        dao.upsertCache(CacheEntity(key, text, "", System.currentTimeMillis()))

    // ---- Harakat harvested from the existing AI cleanup/translation request (no extra request) ----
    private fun stripHarakat(t: String) = t.filterNot { it in '\u064B'..'\u065F' || it == '\u0670' }
    private fun harakatNorm(t: String) = stripHarakat(t).replace(Regex("[*#>`]"), "")
        .replace(Regex("\\s+"), " ").trim()
    private fun harakatKey(sentence: String) = "harakat1|" + sha256(harakatNorm(sentence))

    /** Stores the marked sentences of an AI output for speech; returns the text with marks stripped for display. */
    suspend fun harvestHarakat(text: String): String {
        if (text.none { it in '\u064B'..'\u065F' || it == '\u0670' }) return text
        val now = System.currentTimeMillis()
        for (line in text.lines()) {
            for (piece in line.split(Regex("(?<=[.!?؟۔…])\\s+"))) {
                val s = piece.trim()
                if (s.length >= 4 && s.any { it in '\u064B'..'\u065F' || it == '\u0670' }) {
                    runCatching { dao.upsertCache(CacheEntity(harakatKey(s), s, "harakat", now)) }
                }
            }
        }
        return stripHarakat(text)
    }

    /** The marked version of [sentence] for speech, or null if none / its words differ from the display sentence. */
    suspend fun speechVersion(sentence: String): String? {
        val marked = runCatching { dao.cached(harakatKey(sentence))?.text }.getOrNull() ?: return null
        return if (harakatNorm(marked) == harakatNorm(sentence)) marked else null
    }

    /**
     * Persist a translation produced by the read-aloud path under the same keys
     * that the plain "ترجمه" button uses, so the two features share one cache and
     * never spend tokens twice for the same page.
     */
    suspend fun saveTranslation(docUri: String, page: Int, s: ReadingSettings, translated: String, source: String) {
        val pageKey = finalKey(AiTask.TRANSLATE, docUri, page, s)
        val cKey = contentKey(AiTask.TRANSLATE, s, source)
        val now = System.currentTimeMillis()
        dao.upsertCache(CacheEntity(pageKey, translated, "segment", now))
        dao.upsertCache(CacheEntity(cKey, translated, "segment", now))
        dao.upsertCache(CacheEntity("$pageKey|src", source, "", now))
    }

    class SegmentResult(val items: List<String>?, val error: String?, val engine: String? = null)

    suspend fun translateSegments(docUri: String, page: Int, s: ReadingSettings, segments: List<String>): SegmentResult {
        if (segments.isEmpty()) return SegmentResult(emptyList(), null)
        val engine = s.translationEngine
        val key = sha256("seg|v10|$docUri${app.pdfreader.data.DocPurge.tag(docUri)}|$page|$engine|${s.sourceLanguage}|${s.targetLanguage}|${s.translateMainTextOnly}|${s.profile.name}|${if (s.profile == ReadingProfile.CUSTOM) s.customInstruction else ""}|" + segments.joinToString(""))
        dao.cached(key)?.let { c -> parseSegments(c.text, segments.size)?.let { return SegmentResult(it, null, c.model) } }

        if (s.translationEngine == "google") {
            return googleSegments(segments, key, s)
        }
        if (s.translationEngine == "auto") {
            val translated = segments.toMutableList()
            val usedEngines = linkedSetOf<String>()
            val aiIndexes = mutableListOf<Int>()
            val googleIndexes = mutableListOf<Int>()
            val arabicPair = (s.targetLanguage == "fa" && s.sourceLanguage == "ar") || (s.targetLanguage == "ar" && s.sourceLanguage == "fa")
            segments.forEachIndexed { index, segment ->
                val kind = translationBlocks(segment).map { it.kind }
                when {
                    kind.all { it == "protected" } -> translated[index] = segment
                    // Already written in the target script (Persian/Arabic): translating it again only damages it.
                    s.targetLanguage in RTL_LANGS && !arabicPair && isAlreadyTargetLanguage(segment, s.targetLanguage) -> translated[index] = segment
                    kind.any { it == "ai" } -> aiIndexes += index
                    else -> googleIndexes += index
                }
            }
            if (googleIndexes.isNotEmpty()) {
                val result = googleSegments(googleIndexes.map { segments[it] }, "$key|google", s)
                if (result.items == null) {
                    // Google is unreachable (blocked / offline): let the AI translate these segments instead of failing the page.
                    aiIndexes.addAll(googleIndexes)
                } else {
                    result.engine?.let(usedEngines::add)
                    googleIndexes.forEachIndexed { i, idx -> translated[idx] = result.items[i] }
                }
            }
            if (aiIndexes.isNotEmpty()) {
                when (val outcome = router.run(
                    Capability.TEXT,
                    Prompts.buildSegments(s.copy(translateMainTextOnly = false), aiIndexes.map { segments[it] }),
                    s.preferredModel
                )) {
                    is AiRouter.Outcome.Ok -> {
                        usedEngines += outcome.model.ifBlank { "Gemini AI" }
                        val parsed = parseSegments(outcome.text, aiIndexes.size)
                        if (parsed != null) aiIndexes.forEachIndexed { i, idx -> translated[idx] = harvestHarakat(parsed[i]) }
                        else return SegmentResult(null, (if (uiFa(s)) "پاسخ ترجمه‌ی هوش مصنوعی قابل خواندن نبود؛ دوباره تلاش کنید." else "The AI translation could not be read; try again."))
                    }
                    is AiRouter.Outcome.Failed -> return SegmentResult(null, describe(outcome))
                }
            }
            val joined = translated.mapIndexed { i, item -> "[[${i + 1}]] $item" }.joinToString("\n\n")
            val engineLabel = usedEngines.joinToString(" + ").ifBlank { "Auto translation" }
            dao.upsertCache(CacheEntity(key, joined, engineLabel, System.currentTimeMillis()))
            return SegmentResult(translated, null, engineLabel)
        }

        // Gemini path: exactly one structured batch request. Do not retry the same page
        // or fan out into one paid request per segment when marker parsing fails.
        when (val o = router.run(Capability.TEXT, Prompts.buildSegments(s.copy(translateMainTextOnly = false), segments), s.preferredModel)) {
            is AiRouter.Outcome.Ok -> {
                val items = parseSegments(o.text, segments.size)
                if (items != null) {
                    val clean = items.map { harvestHarakat(it) }
                    dao.upsertCache(CacheEntity(key, clean.mapIndexed { i, item -> "[[${i + 1}]] $item" }.joinToString("\n\n"), o.model, System.currentTimeMillis()))
                    return SegmentResult(clean.map { PersianPolish.polishIfPersian(it, s.targetLanguage) }, null, o.model.ifBlank { "Gemini AI" })
                }
                return SegmentResult(null, (if (uiFa(s)) "پاسخ ترجمه‌ی هوش مصنوعی قابل خواندن نبود؛ دوباره تلاش کنید." else "The AI translation could not be read; try again."))
            }
            is AiRouter.Outcome.Failed -> return SegmentResult(null, describe(o))
        }
    }

    private suspend fun googleSegments(
        segments: List<String>,
        key: String,
        s: ReadingSettings,
    ): SegmentResult = try {
        val translatedList = coroutineScope {
            segments.map { seg ->
                async(Dispatchers.IO) {
                    val segHash = sha256(seg)
                    val segKey = "gt_seg|v9|${s.sourceLanguage}|${s.targetLanguage}|$segHash"
                    val cached = dao.cached(segKey)?.text
                    if (!cached.isNullOrBlank()) {
                        cached
                    } else {
                        googleSemaphore.withPermit {
                            val t = GoogleTranslateService.translate(
                                seg,
                                s.sourceLanguage,
                                s.targetLanguage,
                                s.googleTranslateBase,
                                s.stripHeaders
                            )
                            dao.upsertCache(CacheEntity(segKey, t, "Google Translate", System.currentTimeMillis()))
                            t
                        }
                    }
                }
            }.awaitAll()
        }
        val joined = translatedList.mapIndexed { i, t -> "[[${i + 1}]] $t" }.joinToString("\n\n")
        dao.upsertCache(CacheEntity(key, joined, "Google Translate", System.currentTimeMillis()))
        SegmentResult(translatedList, null, "Google Translate")
    } catch (e: Exception) {
        SegmentResult(null, "Google Translate: ${e.message}")
    }

    /**
     * More tolerant parser: accepts [[1]], [[ 1 ]], [1], 1. etc. and reconstructs by number order.
     * Falls back to sequential split if markers are missing but count of paragraphs matches.
     */
    private fun parseSegments(raw: String, n: Int): List<String>? {
        if (n <= 0) return null
        // Primary: numbered markers [[N]] or [N] or N.
        val markRegex = Regex("""(?:\[\[|\[)\s*(\d+)\s*(?:\]\]|\])|(?:^|\n)\s*(\d+)[\.\)]\s+""", RegexOption.MULTILINE)
        val marks = markRegex.findAll(raw).mapNotNull { m ->
            val num = (m.groupValues[1].ifBlank { m.groupValues[2] }).toIntOrNull() ?: return@mapNotNull null
            num to m.range
        }.toList()
        if (marks.isNotEmpty()) {
            val byNum = sortedMapOf<Int, String>()
            for ((i, pair) in marks.withIndex()) {
                val (num, range) = pair
                val end = if (i + 1 < marks.size) marks[i + 1].second.first else raw.length
                val t = raw.substring(range.last + 1, end).trim()
                    .removePrefix("\n").trim()
                if (t.isNotBlank()) byNum[num] = t
            }
            if (byNum.size == n && byNum.keys.first() == 1 && byNum.keys.last() == n) {
                return (1..n).map { byNum[it]!! }
            }
            // Accept if we got exactly the expected consecutive numbers even if start is not 1 (rare)
            if (byNum.size == n) {
                val sorted = byNum.toList().sortedBy { it.first }
                if (sorted.zipWithNext().all { (a, b) -> b.first == a.first + 1 }) {
                    return sorted.map { it.second }
                }
            }
        }
        // Fallback: split on blank lines if the model ignored numbering but produced the right count of blocks
        val blocks = raw.split(Regex("\n\\s*\n")).map { it.trim() }.filter { it.isNotBlank() && !it.matches(Regex("^\\[\\[?\\d+\\]?\\]$")) }
        if (blocks.size == n) return blocks
        return null
    }


    private data class TranslationBlock(val raw: String, val kind: String)

    /** Split only at structural boundaries; tables remain whole row/column grids. */
    private fun translationBlocks(text: String): List<TranslationBlock> {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').lines()
        val groups = mutableListOf<String>()
        val current = mutableListOf<String>()
        fun flush() {
            if (current.isNotEmpty()) {
                groups += current.joinToString("\n").trim()
                current.clear()
            }
        }
        var inTable = false
        for (line in lines) {
            val t = line.trim()
            val tableLine = t.startsWith("|") && t.count { it == '|' } >= 2
            if (t.isBlank()) {
                flush()
                inTable = false
            } else if (tableLine) {
                if (!inTable) flush()
                current += line
                inTable = true
            } else {
                if (inTable) flush()
                current += line
                inTable = false
            }
        }
        flush()
        return groups.map { raw ->
            val t = raw.trim()
            val isTable = t.lines().count { it.trim().startsWith("|") } >= 2
            val formulaOnly = Regex("""(?s)^[\s$\\(){}\[\]0-9A-Za-z_+\-*/=<>.,:;|^]+$""").matches(t) &&
                (t.contains("=") || t.contains("∫") || t.contains("∑") || t.contains("√"))
            val formulaMixed = t.contains(Regex("""(?:\\[a-zA-Z]+|[∑∫√≈≠≤≥∞]|[A-Za-z]\s*=\s*[^ ]+)"""))
            // Only blocks that really need the AI go to it (it is slower and uses the daily quota): a caption such as
            // "Figure 5.1 ..." or a block that is mostly capitals/codes. A normal paragraph that merely mentions
            // "Table 3" or contains a few acronyms stays with Google.
            val letterCount = t.count { it.isLetter() }
            val upperCount = t.count { it.isUpperCase() }
            val technical = (t.length <= 220 &&
                    Regex("""(?i)\b(?:figure|fig\.|table|equation|eq\.|algorithm|theorem|lemma|definition)\s+\d""").containsMatchIn(t)) ||
                Regex("""\b(?:MPa|kPa|psi|N·m|kg/m[³3]|m/s|°C|°F)\b""").containsMatchIn(t) ||
                (upperCount >= 8 && letterCount > 30 && upperCount.toDouble() / letterCount >= 0.12)
            val kind = when {
                formulaOnly -> "protected"
                isTable || formulaMixed || technical -> "ai"
                else -> "google"
            }
            TranslationBlock(raw, kind)
        }
    }

    private suspend fun autoTranslateAndCache(
        text: String, pageKey: String, cKey: String, s: ReadingSettings,
        onModelActive: ((String) -> Unit)?, onPartial: ((String) -> Unit)?,
    ): PT {
        val blocks = translationBlocks(text)
        if (blocks.isEmpty()) return PT.Ok(text, "Auto Translation", false, text)
        val translated = blocks.map { it.raw }.toMutableList()
        val engines = linkedSetOf<String>()
        val blockEngines = blocks.map { if (it.kind == "protected") "Protected formula" else "" }.toMutableList()
        val blockKeys = blocks.map { block ->
            "block_translation|v5|${s.sourceLanguage}|${s.targetLanguage}|${s.profile.name}|${if (s.profile == ReadingProfile.CUSTOM) s.customInstruction else ""}|${sha256(block.kind + "|" + block.raw)}"
        }
        val cachedBlocks = blockKeys.map { dao.cached(it) }
        cachedBlocks.forEachIndexed { index, cached ->
            if (cached != null) {
                translated[index] = cached.text
                blockEngines[index] = cached.model.ifBlank { if (blocks[index].kind == "protected") "Protected formula" else "" }
                if (cached.model.isNotBlank() && blocks[index].kind != "protected") engines += cached.model
            }
        }
        var aiIndexes = blocks.indices.filter { blocks[it].kind == "ai" && cachedBlocks[it] == null }
        var googleFailure: String? = null
        val googleIndexes = blocks.indices.filter { blocks[it].kind == "google" && cachedBlocks[it] == null }

        // Ordinary prose is sent to Google as one structure-preserving page payload.
        if (googleIndexes.isNotEmpty()) {
            onModelActive?.invoke("Google Translate")
            val googlePayload = googleIndexes.joinToString("\n\n") { blocks[it].raw }
            try {
                val result = GoogleTranslateService.translate(
                    googlePayload, s.sourceLanguage, s.targetLanguage, s.googleTranslateBase, s.stripHeaders
                )
                val translatedParts = result.split(Regex("\n\\s*\n")).map { it.trim() }.filter { it.isNotBlank() }
                if (translatedParts.size == googleIndexes.size) {
                    googleIndexes.forEachIndexed { i, idx -> translated[idx] = translatedParts[i] }
                } else if (googleIndexes.size == 1) {
                    translated[googleIndexes[0]] = result
                } else {
                    // Ambiguous boundaries: preserve mapping by retrying only these prose blocks.
                    for (idx in googleIndexes) {
                        translated[idx] = GoogleTranslateService.translate(
                            blocks[idx].raw, s.sourceLanguage, s.targetLanguage, s.googleTranslateBase, s.stripHeaders
                        )
                    }
                }
                googleIndexes.forEach { blockEngines[it] = "Google Translate" }
                engines += "Google Translate"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Google is unreachable (blocked / offline): the AI translates these blocks instead of failing the page.
                googleFailure = e.message ?: "network error"
                aiIndexes = (aiIndexes + googleIndexes).distinct()
            }
        }

        // A visibly poor Google result is promoted to the same single AI batch.
        val weakGoogle = if (googleFailure != null) emptyList<Int>() else googleIndexes.filter { idx ->
            val source = blocks[idx].raw.filter { it.isLetter() }
            val result = translated[idx].filter { it.isLetter() }
            val same = source.equals(result, ignoreCase = true)
            val wrongScript = when {
                s.targetLanguage in RTL_LANGS -> result.count { it in '\u0600'..'\u06FF' || it in '\uFB50'..'\uFEFF' }.toDouble() / result.length.coerceAtLeast(1) < 0.12
                s.targetLanguage == "en" -> result.count { it in 'A'..'Z' || it in 'a'..'z' }.toDouble() / result.length.coerceAtLeast(1) < 0.25
                else -> false
            }
            same || wrongScript
        }
        aiIndexes = (aiIndexes + weakGoogle).distinct()

        // All special and low-quality Google blocks share one structured AI batch.
        if (aiIndexes.isNotEmpty()) {
            onModelActive?.invoke("AI Translation")
            val payloads = aiIndexes.map { blocks[it].raw }
            val aiResult = router.run(
                Capability.TEXT,
                Prompts.buildSegments(s.copy(translateMainTextOnly = false), payloads),
                s.preferredModel, onModelActive
            )
            when (aiResult) {
                is AiRouter.Outcome.Ok -> {
                    val parsed = parseSegments(aiResult.text, payloads.size) ?: return PT.Fail((if (uiFa(s)) "پاسخ ترجمه‌ی هوش مصنوعی قابل خواندن نبود؛ دوباره تلاش کنید." else "The AI translation could not be read; try again."))
                    aiIndexes.forEachIndexed { i, idx ->
                        translated[idx] = harvestHarakat(parsed[i])
                        blockEngines[idx] = "AI Translation"
                    }
                    engines += "AI Translation"
                }
                is AiRouter.Outcome.Failed -> return PT.Fail(describe(aiResult))
            }
        }

        // Formula-only blocks are protected byte-for-byte; surrounding prose is translated.
        val finalText = translated.joinToString("\n\n")
        val label = engines.joinToString(" + ").ifBlank { "Protected content" }
        val now = System.currentTimeMillis()
        blocks.forEachIndexed { index, block ->
            val engine = blockEngines[index].ifBlank {
                if (block.kind == "protected") "Protected formula" else "Google Translate"
            }
            dao.upsertCache(CacheEntity(blockKeys[index], translated[index], engine, now))
        }
        dao.upsertCache(CacheEntity(pageKey, finalText, label, now))
        dao.upsertCache(CacheEntity(cKey, finalText, label, now))
        dao.upsertCache(CacheEntity("$pageKey|src", text, "", now))
        onPartial?.invoke(finalText)
        return PT.Ok(finalText, label, false, text)
    }

    /** Normalize common plain-text engineering unit notation after AI translation.
     *  This keeps units readable in RTL paragraphs instead of exposing LaTeX-like syntax.
     */
    private fun normalizeTechnicalNotation(value: String): String = runCatching {
        var out = value
        // Raw Kotlin strings keep regex escapes intact and avoid the Android Pattern
        // syntax failure that can occur when braces/backslashes are double-escaped.
        out = out.replace(Regex("""(?i)\bm\s*\^\s*3\s*h\s*\^\s*\{\s*-1\s*\}"""), "m³ h⁻¹")
        out = out.replace(Regex("""(?i)\bm\s*\^\s*3\s*h\s*\^\s*-1\b"""), "m³ h⁻¹")
        out = out.replace(Regex("""(?i)\bm3\s+h-1\b"""), "m³ h⁻¹")
        out = out.replace(Regex("""(?i)\bm\s*\^\s*3\b"""), "m³")
        out = out.replace(Regex("""(?i)\bh\s*\^\s*\{\s*-1\s*\}"""), "h⁻¹")
        out = out.replace(Regex("""(?i)\bh\s*\^\s*-1\b"""), "h⁻¹")
        out
    }.getOrDefault(value)


    suspend fun process(
        task: AiTask, docUri: String, page: Int, s: ReadingSettings, text: String,
        force: Boolean = false,
        onModelActive: ((String) -> Unit)? = null,
        onPartial: ((String) -> Unit)? = null,
    ): PT {
        if (task == AiTask.TRANSLATE && isAlreadyTargetLanguage(text, s.targetLanguage)) {
            return PT.Ok(text, tr("متن از قبل به زبان مقصد است", "The text is already in the target language"), true, text)
        }

        val pageKey = finalKey(task, docUri, page, s)
        val cKey = contentKey(task, s, text)

        if (!force) {
            dao.cached(pageKey)?.let { return PT.Ok(it.text, it.model, true, dao.cached("$pageKey|src")?.text) }
            dao.cached(cKey)?.let { return PT.Ok(it.text, it.model, true, text) }
        }

        if (task == AiTask.TRANSLATE) {
            onModelActive?.invoke(if (s.translationEngine == "google") "Google Translate" else "Gemini AI")
            // One page-level translation path: do not split/filter away table rows, short labels,
            // captions or formula lines before the structure-aware translator sees them.
            if (s.translationEngine == "auto") {
                return autoTranslateAndCache(text, pageKey, cKey, s, onModelActive, onPartial)
            }
            if (s.translationEngine == "google") {
                return googleTranslateAndCache(text, pageKey, cKey, s, onPartial)
            }
            val req = Prompts.buildText(AiTask.TRANSLATE, s.copy(translateMainTextOnly = false), text)
            return when (val o = router.run(Capability.TEXT, req, s.preferredModel, onModelActive, onPartial)) {
                is AiRouter.Outcome.Ok -> {
                    val translated = PersianPolish.polishIfPersian(normalizeTechnicalNotation(harvestHarakat(o.text)), s.targetLanguage)
                    val now = System.currentTimeMillis()
                    dao.upsertCache(CacheEntity(pageKey, translated, o.model, now))
                    dao.upsertCache(CacheEntity(cKey, translated, o.model, now))
                    dao.upsertCache(CacheEntity("$pageKey|src", text, "", now))
                    PT.Ok(translated, o.model, false, text)
                }
                is AiRouter.Outcome.Failed -> PT.Fail(describe(o))
            }
        }

        val req = Prompts.buildText(task, s, text)
        return when (val o = router.run(Capability.TEXT, req, s.preferredModel, onModelActive, onPartial)) {
            is AiRouter.Outcome.Ok -> {
                val now = System.currentTimeMillis()
                dao.upsertCache(CacheEntity(pageKey, o.text, o.model, now))
                dao.upsertCache(CacheEntity(cKey, o.text, o.model, now))
                if (task == AiTask.TRANSLATE) dao.upsertCache(CacheEntity("$pageKey|src", text, "", now))
                PT.Ok(o.text, o.model, false, text)
            }
            is AiRouter.Outcome.Failed -> {
                PT.Fail(describe(o))
            }
        }
    }

    private suspend fun googleTranslateAndCache(
        text: String,
        pageKey: String,
        cKey: String,
        s: ReadingSettings,
        onPartial: ((String) -> Unit)?,
    ): PT = try {
        val translated = GoogleTranslateService.translate(text, s.sourceLanguage, s.targetLanguage, s.googleTranslateBase, s.stripHeaders)
        val now = System.currentTimeMillis()
        val engineName = "Google Translate"
        dao.upsertCache(CacheEntity(pageKey, translated, engineName, now))
        dao.upsertCache(CacheEntity(cKey, translated, engineName, now))
        dao.upsertCache(CacheEntity("$pageKey|src", text, "", now))
        onPartial?.invoke(translated)
        PT.Ok(translated, engineName, false, text)
    } catch (e: Exception) {
        PT.Fail((if (uiFa(s)) "خطا در ارتباط با Google Translate: " else "Google Translate error: ") + (e.message ?: (if (uiFa(s)) "اتصال اینترنت را بررسی کنید" else "Check your internet connection")))
    }

    private companion object HandoutLimits {
        const val HANDOUT_GROUP_PAGES = 3
        const val HANDOUT_GROUP_CHARS = 8_000
    }

    /**
     * Replaces each "[[figure: X]]" (and legacy "[[table: X]]") marker the model wrote with "[[img:<file>|X]]",
     * where the file is the region cut out of the source page. New handouts/translations only emit figure markers;
     * tables are rebuilt as Markdown. A region that cannot be found is dropped quietly.
     */
    /**
     * Cuts empty page margins off a rendered crop while keeping a comfortable border so thin frame lines and the top
     * of a drawing are not sliced. Light-grey borders count as content (threshold 248) so pale boxes survive.
     */
    private fun trimWhite(src: android.graphics.Bitmap): android.graphics.Bitmap {
        val w = src.width
        val h = src.height
        if (w < 60 || h < 60) return src
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        fun ink(c: Int): Boolean {
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
            // Count near-white frame lines / soft fills as content, not only dark ink.
            return (r + g + b) / 3 < 248
        }
        var minX = w; var minY = h; var maxX = -1; var maxY = -1
        val rowInk = IntArray(h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) if (ink(px[row + x])) {
                rowInk[y]++
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }
        if (maxX >= 0) {
            // ---- Remove stray strips at the edges that do not belong to the figure ----
            // (the descenders of the paragraph above, a running header, a clipped line of the next paragraph,
            // a speck of the neighbouring column). A thin continuous frame line is kept.
            fun longestRunInRow(y: Int): Int {
                var best = 0; var cur = 0
                val row = y * w
                for (x in 0 until w) { if (ink(px[row + x])) { cur++; if (cur > best) best = cur } else cur = 0 }
                return best
            }
            fun rowBands(y0: Int, y1: Int): List<IntArray> {
                val out = ArrayList<IntArray>()
                var start = -1; var last = -1
                for (y in y0..y1) {
                    if (rowInk[y] >= 2) {
                        if (start < 0) start = y
                        else if (y - last > 3) { out += intArrayOf(start, last); start = y }
                        last = y
                    }
                }
                if (start >= 0) out += intArrayOf(start, last)
                return out
            }
            fun isFrameBand(b: IntArray): Boolean {
                for (y in b[0]..b[1]) if (longestRunInRow(y) >= w * 0.35f) return true
                return false
            }
            val fullH = maxY - minY + 1
            repeat(3) {
                val bands = rowBands(minY, maxY)
                if (bands.size >= 2) {
                    val first = bands.first(); val second = bands[1]
                    val bh = first[1] - first[0] + 1
                    val gap = second[0] - first[1] - 1
                    val sliver = bh <= 14 && gap >= 16
                    val header = bh <= 60 && gap >= maxOf(70, (bh * 2.5f).toInt())
                    if ((sliver || header) && !isFrameBand(first) && (maxY - second[0] + 1) >= fullH * 0.4f) minY = second[0]
                }
            }
            repeat(2) {
                val bands = rowBands(minY, maxY)
                if (bands.size >= 2) {
                    val last = bands.last(); val prev = bands[bands.size - 2]
                    val bh = last[1] - last[0] + 1
                    val gap = last[0] - prev[1] - 1
                    if (bh <= 14 && gap >= 16 && !isFrameBand(last) && (prev[1] - minY + 1) >= fullH * 0.4f) maxY = prev[1]
                }
            }
            // Left / right edge: thin specks, or a far-away narrow strip (margin note, page mark).
            val colInk = IntArray(w)
            val colRun = IntArray(w)
            val colCur = IntArray(w)
            for (y in minY..maxY) {
                val row = y * w
                for (x in 0 until w) {
                    if (ink(px[row + x])) { colInk[x]++; colCur[x]++; if (colCur[x] > colRun[x]) colRun[x] = colCur[x] } else colCur[x] = 0
                }
            }
            fun colBands(x0: Int, x1: Int): List<IntArray> {
                val out = ArrayList<IntArray>()
                var start = -1; var last = -1
                for (x in x0..x1) {
                    if (colInk[x] >= 2) {
                        if (start < 0) start = x
                        else if (x - last > 3) { out += intArrayOf(start, last); start = x }
                        last = x
                    }
                }
                if (start >= 0) out += intArrayOf(start, last)
                return out
            }
            fun isVFrame(b: IntArray): Boolean {
                val hh = (maxY - minY + 1)
                for (x in b[0]..b[1]) if (colRun[x] >= hh * 0.35f) return true
                return false
            }
            val fullW = maxX - minX + 1
            repeat(2) {
                val bands = colBands(minX, maxX)
                if (bands.size >= 2) {
                    val first = bands.first(); val second = bands[1]
                    val bw = first[1] - first[0] + 1; val gap = second[0] - first[1] - 1
                    val drop = (bw <= 14 && gap >= 16) || (bw <= fullW * 0.10f && gap >= fullW * 0.15f)
                    if (drop && !isVFrame(first) && (maxX - second[0] + 1) >= fullW * 0.4f) minX = second[0]
                }
            }
            repeat(2) {
                val bands = colBands(minX, maxX)
                if (bands.size >= 2) {
                    val last = bands.last(); val prev = bands[bands.size - 2]
                    val bw = last[1] - last[0] + 1; val gap = last[0] - prev[1] - 1
                    val drop = (bw <= 14 && gap >= 16) || (bw <= fullW * 0.10f && gap >= fullW * 0.15f)
                    if (drop && !isVFrame(last) && (prev[1] - minX + 1) >= fullW * 0.4f) maxX = prev[1]
                }
            }
        }
        if (maxX < 0) return src
        // Generous padding, especially on top, so the crown of a diagram is not cropped.
        val padX = maxOf(8, w / 160)
        val padTop = maxOf(8, h / 140)
        val padBot = maxOf(8, h / 140)
        val x0 = (minX - padX).coerceAtLeast(0)
        val y0 = (minY - padTop).coerceAtLeast(0)
        val x1 = (maxX + padX).coerceAtMost(w - 1)
        val y1 = (maxY + padBot).coerceAtMost(h - 1)
        if (x1 - x0 < 40 || y1 - y0 < 40) return src
        // If trimming removes almost nothing, keep the original to avoid a second allocation.
        if (x0 <= 2 && y0 <= 2 && x1 >= w - 3 && y1 >= h - 3) return src
        return android.graphics.Bitmap.createBitmap(src, x0, y0, x1 - x0 + 1, y1 - y0 + 1)
    }

    /**
     * Where to cut between two figures that stand next to each other: the widest completely empty vertical strip of the
     * rendered page (inside the rows [yTop, yBot)) between the two caption starts [a] and [b] (fractions of the page
     * width). Returns the strip's centre as a fraction, or null when the page has no clear gap there.
     */
    private fun blankDivider(page: android.graphics.Bitmap, yTop: Int, yBot: Int, a: Float, b: Float): Float? {
        val w = page.width
        val lo = (minOf(a, b) * w).toInt().coerceIn(0, w - 1)
        val hi = (maxOf(a, b) * w).toInt().coerceIn(lo + 1, w)
        if (hi - lo < 8) return null
        val h = (yBot - yTop).coerceAtLeast(1)
        val step = maxOf(1, h / 400)
        val row = IntArray(w)
        val inkCount = IntArray(w)
        var y = yTop
        while (y < yBot && y < page.height) {
            page.getPixels(row, 0, w, 0, y, w, 1)
            for (x in lo until hi) {
                val c = row[x]
                val lum = (((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)) / 3
                if (lum < 235) inkCount[x]++
            }
            y += step
        }
        // A column counts as empty when at most one sampled row has ink in it (scan noise).
        var bestStart = -1
        var bestLen = 0
        var runStart = -1
        for (x in lo..hi) {
            val empty = x < hi && inkCount[x] <= 1
            if (empty) {
                if (runStart < 0) runStart = x
            } else if (runStart >= 0) {
                val len = x - runStart
                if (len > bestLen) { bestLen = len; bestStart = runStart }
                runStart = -1
            }
        }
        // Wide enough to be a real gap between two pictures (not the space between two letters).
        if (bestStart < 0 || bestLen < maxOf(6, w / 140)) return null
        return (bestStart + bestLen / 2f) / w
    }

    private val captionIndex = object : LinkedHashMap<String, Set<String>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Set<String>>?): Boolean = size > 600
    }

    /** "t:5.3" / "f:5.3" for every table / figure caption in the text layer of page [p]; found once per page, without rendering it. */
    private suspend fun captionKeys(doc: PdfDocument, docUri: String, p: Int): Set<String> {
        val key = "v1|$docUri|$p"
        synchronized(captionIndex) { captionIndex[key] }?.let { return it }
        val chars = engine.pageChars(docUri, p) ?: return emptySet()
        val aspect = try { doc.pageAspect(p) } catch (e: CancellationException) { throw e } catch (_: Throwable) { return emptySet() }
        val segments = FigureCrop.segments(chars.text, chars.boxes, aspect)
        val keys = FigureCrop.captions(segments).map { (if (it.isTable) "t:" else "f:") + it.label }.toSet()
        synchronized(captionIndex) { captionIndex[key] = keys }
        return keys
    }

    /**
     * The pages of [order] whose text layer has the caption of this table / figure. The cuts that start from a caption
     * can only succeed there, so they no longer walk through every page of the range for every item.
     */
    private suspend fun pagesWithCaption(doc: PdfDocument, docUri: String, kind: String, label: String, order: List<Int>): List<Int> {
        val tag = (if (kind == "table") "t:" else "f:") + FigureRefs.label(label)
        return order.filter { tag in captionKeys(doc, docUri, it) }
    }

    /** The picture of figure [label] on page [p] together with its caption, or null (see [FigureCrop]). */
    private suspend fun pictureOf(
        doc: PdfDocument, docUri: String, p: Int, label: String,
        pages: HashMap<Int, android.graphics.Bitmap>,
    ): android.graphics.Bitmap? {
        val b = pictureBounds(doc, docUri, p, label, pages) ?: return null
        val page = pages.getOrPut(p) { doc.render(p, app.pdfreader.data.MarkdownPdf.FIGURE_RENDER_WIDTH) }
        val cut = android.graphics.Bitmap.createBitmap(page, b[0], b[1], b[2] - b[0], b[3] - b[1])
        return if (cut === page) page.copy(android.graphics.Bitmap.Config.ARGB_8888, false) else cut
    }

    /** Printed cells (dark pixels) of a rendered page, as a grid of 4 px cells. */
    private class InkGrid(val cols: Int, val rows: Int, val cell: Int, val ink: BooleanArray)

    private val inkGrids = java.util.WeakHashMap<android.graphics.Bitmap, InkGrid>()

    /** Computed once per rendered page (the callers copy [InkGrid.ink] before they change it). */
    private fun inkGrid(page: android.graphics.Bitmap): InkGrid {
        synchronized(inkGrids) { inkGrids[page] }?.let { return it }
        val g = computeInkGrid(page)
        synchronized(inkGrids) { inkGrids[page] = g }
        return g
    }

    private fun computeInkGrid(page: android.graphics.Bitmap): InkGrid {
        val cell = 4
        val cols = page.width / cell
        val rows = page.height / cell
        val ink = BooleanArray(cols * rows)
        val line = IntArray(page.width)
        for (y in 0 until rows * cell) {
            page.getPixels(line, 0, page.width, 0, y, page.width, 1)
            for (x in 0 until cols * cell) {
                val c = line[x]
                if ((((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)) / 3 < 235) ink[(y / cell) * cols + x / cell] = true
            }
        }
        return InkGrid(cols, rows, cell, ink)
    }

    private fun clearInk(g: InkGrid, ink: BooleanArray, x0: Int, y0: Int, x1: Int, y1: Int) {
        for (y in y0.coerceAtLeast(0) until y1.coerceAtMost(g.rows)) {
            for (x in x0.coerceAtLeast(0) until x1.coerceAtMost(g.cols)) ink[y * g.cols + x] = false
        }
    }

    /** Thin horizontal rules of a rendered page: runs of dark pixels as wide as 15% of the page, top to bottom. */
    private fun findRules(page: android.graphics.Bitmap): List<FigureCrop.Rule> {
        val w = page.width
        val h = page.height
        val minRun = (w * 0.15f).toInt()
        val dark = 170
        val line = IntArray(w)
        val cand = ArrayList<IntArray>() // y, x0, x1
        fun lum(c: Int) = (((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)) / 3
        for (y in 0 until h) {
            page.getPixels(line, 0, w, 0, y, w, 1)
            var run = -1
            for (x in 0..w) {
                val d = x < w && lum(line[x]) < dark
                if (d && run < 0) run = x
                if (!d && run >= 0) {
                    if (x - run >= minRun) cand.add(intArrayOf(y, run, x))
                    run = -1
                }
            }
        }
        // A rule is thin: three pixel rows above or below it the run is mostly light (a text row is not).
        fun darkShare(y: Int, a: Int, b: Int): Float {
            page.getPixels(line, 0, w, 0, y.coerceIn(0, h - 1), w, 1)
            var n = 0
            for (x in a until b) if (lum(line[x]) < dark) n++
            return n.toFloat() / maxOf(1, b - a)
        }
        val merged = ArrayList<IntArray>() // y0, y1, x0, x1
        for (c in cand) {
            if (!(darkShare(c[0] - 3, c[1], c[2]) < 0.35f || darkShare(c[0] + 3, c[1], c[2]) < 0.35f)) continue
            val m = merged.firstOrNull { c[0] <= it[1] + 1 && kotlin.math.abs(c[1] - it[2]) <= 6 && kotlin.math.abs(c[2] - it[3]) <= 6 && c[0] + 1 - it[0] <= 5 }
            if (m != null) { m[1] = c[0] + 1; m[2] = minOf(m[2], c[1]); m[3] = maxOf(m[3], c[2]) }
            else merged.add(intArrayOf(c[0], c[0] + 1, c[1], c[2]))
        }
        return merged.sortedBy { it[0] }.map { FigureCrop.Rule(it[0], it[1], it[2], it[3]) }
    }

    /** Pixel boxes [l, t, r, b] of the tables and of the figures (with their captions) of one page. */
    private class PageLayout(
        val tables: Map<String, IntArray>, val figures: Map<String, IntArray>,
        /** Cut-out regions (without padding) and the running text, as fractions of the page: see [figureExclusions]. */
        val regions: List<app.pdfreader.tts.NRect> = emptyList(), val text: List<app.pdfreader.tts.NRect> = emptyList(),
    )

    private val layoutCache = object : LinkedHashMap<String, PageLayout>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PageLayout>?): Boolean = size > 24
    }

    /**
     * Where every table and figure of page [p] is. Tables: the caption and the rules under it (text-only tables
     * and tables with symbols alike). Figures: the ink that belongs to a caption, after the body text, the captions
     * and the tables have been taken away (see [FigureCrop.findFigures]).
     */
    private suspend fun layoutOf(
        doc: PdfDocument, docUri: String, p: Int,
        pages: HashMap<Int, android.graphics.Bitmap>,
    ): PageLayout? {
        val key = "v2|$docUri|$p"
        synchronized(layoutCache) { layoutCache[key] }?.let { return it }
        val chars = engine.pageChars(docUri, p) ?: return null
        val page = pages.getOrPut(p) { doc.render(p, app.pdfreader.data.MarkdownPdf.FIGURE_RENDER_WIDTH) }
        val segments = FigureCrop.segments(chars.text, chars.boxes, page.height.toFloat() / page.width)
        val captions = FigureCrop.captions(segments)
        val empty = PageLayout(emptyMap(), emptyMap())
        if (captions.isEmpty()) { synchronized(layoutCache) { layoutCache[key] = empty }; return empty }
        val glyph = FigureCrop.glyphHeight(chars.boxes)
        val bodies = FigureCrop.bodyText(segments, captions, glyph)
        val g = inkGrid(page)
        val rules = findRules(page)
        fun cellBox(r: app.pdfreader.tts.NRect) = FigureCrop.Box(
            (r.l * g.cols).toInt(), (r.t * g.rows).toInt(), (r.r * g.cols).toInt() + 1, (r.b * g.rows).toInt() + 1,
        )
        val ink = g.ink.copyOf()
        clearInk(g, ink, 0, 0, g.cols, g.rows * 5 / 100)
        clearInk(g, ink, 0, g.rows * 95 / 100, g.cols, g.rows)
        for (rect in bodies + captions.map { it.segment.rect }) {
            val b = cellBox(rect)
            clearInk(g, ink, b.l - 1, b.t - 1, b.r + 1, b.b + 1)
        }
        val tables = HashMap<String, IntArray>()
        val tableBoxes = ArrayList<FigureCrop.Box>()
        val pad = 8
        for (c in captions) {
            if (!c.isTable) continue
            val t = FigureCrop.tableRegion(c, captions, bodies, rules, page.width, page.height, glyph * page.height) ?: continue
            if (c.label !in tables) tables[c.label] = intArrayOf(
                (t[0] - pad).coerceAtLeast(0), (t[1] - pad).coerceAtLeast(0),
                (t[2] + pad).coerceAtMost(page.width), (t[3] + pad).coerceAtMost(page.height),
            )
            val b = FigureCrop.Box(t[0] / g.cell, t[1] / g.cell, t[2] / g.cell + 1, t[3] / g.cell + 1)
            tableBoxes.add(b)
            clearInk(g, ink, b.l - 1, b.t - 1, b.r + 1, b.b + 1)
        }
        val figCaps = captions.filter { !it.isTable }
        val figCapBoxes = figCaps.map { cellBox(it.segment.rect) }
        val capBoxes = figCapBoxes + captions.filter { it.isTable }.map { cellBox(it.segment.rect) }
        val pictures = FigureCrop.findFigures(ink, g.cols, g.rows, figCapBoxes, bodies.map { cellBox(it) }, tableBoxes, capBoxes)
        val figures = HashMap<String, IntArray>()
        for ((i, c) in figCaps.withIndex()) {
            val f = pictures[i] ?: continue
            val all = f.union(figCapBoxes[i])
            if (c.label in figures) continue
            figures[c.label] = intArrayOf(
                (all.l * g.cell - 10).coerceAtLeast(0), (all.t * g.cell - 10).coerceAtLeast(0),
                (all.r * g.cell + 10).coerceAtMost(page.width), (all.b * g.cell + 10).coerceAtMost(page.height),
            )
        }
        val regions = ArrayList<app.pdfreader.tts.NRect>()
        for ((i, c) in figCaps.withIndex()) {
            val f = pictures[i] ?: continue
            val all = f.union(figCapBoxes[i])
            regions.add(app.pdfreader.tts.NRect(all.l.toFloat() / g.cols, all.t.toFloat() / g.rows, all.r.toFloat() / g.cols, all.b.toFloat() / g.rows))
        }
        for (t in tableBoxes) regions.add(app.pdfreader.tts.NRect(t.l.toFloat() / g.cols, t.t.toFloat() / g.rows, t.r.toFloat() / g.cols, t.b.toFloat() / g.rows))
        // Running text is protected from a wrong picture region; the cells of a table (found by its rules) are not text.
        val tableRects = tableBoxes.map { app.pdfreader.tts.NRect(it.l.toFloat() / g.cols, it.t.toFloat() / g.rows, it.r.toFloat() / g.cols, it.b.toFloat() / g.rows) }
        val runningText = bodies.filter { b ->
            val cx = (b.l + b.r) / 2f
            val cy = (b.t + b.b) / 2f
            tableRects.none { cx >= it.l && cx <= it.r && cy >= it.t && cy <= it.b }
        }
        val layout = PageLayout(tables, figures, regions, runningText)
        synchronized(layoutCache) { layoutCache[key] = layout }
        return layout
    }

    /** Where a table of the book is: its pixel box (with caption when attached), its rows without caption, and whether it holds drawings. */
    private class TableInfo(val box: IntArray, val region: app.pdfreader.tts.NRect, val graphics: Boolean)

    /** The table [label] of page [p] as a pixel box, and whether it holds drawings (symbols, pictures) next to its text. */
    private suspend fun tableBounds(
        doc: PdfDocument, docUri: String, p: Int, label: String,
        pages: HashMap<Int, android.graphics.Bitmap>,
    ): Pair<IntArray, Boolean>? = tableInfo(doc, docUri, p, label, pages)?.let { it.box to it.graphics }

    private suspend fun tableInfo(
        doc: PdfDocument, docUri: String, p: Int, label: String,
        pages: HashMap<Int, android.graphics.Bitmap>,
    ): TableInfo? {
        val want = FigureRefs.label(label)
        layoutOf(doc, docUri, p, pages)?.tables?.get(want)?.let { b ->
            val pg = pages.getOrPut(p) { doc.render(p, app.pdfreader.data.MarkdownPdf.FIGURE_RENDER_WIDTH) }
            val region = app.pdfreader.tts.NRect(b[0].toFloat() / pg.width, b[1].toFloat() / pg.height, b[2].toFloat() / pg.width, b[3].toFloat() / pg.height)
            return TableInfo(b, region, true)
        }
        val chars = engine.pageChars(docUri, p) ?: return null
        val page = pages.getOrPut(p) { doc.render(p, app.pdfreader.data.MarkdownPdf.FIGURE_RENDER_WIDTH) }
        val segments = FigureCrop.segments(chars.text, chars.boxes, page.height.toFloat() / page.width)
        val captions = FigureCrop.captions(segments)
        val target = captions.indexOfFirst { it.isTable && it.label == want }
        if (target < 0) return null
        val glyph = FigureCrop.glyphHeight(chars.boxes)
        val g = inkGrid(page)
        fun box(r: app.pdfreader.tts.NRect) = FigureCrop.Box(
            (r.l * g.cols).toInt(), (r.t * g.rows).toInt(), (r.r * g.cols).toInt() + 1, (r.b * g.rows).toInt() + 1,
        )
        val ink = g.ink.copyOf()
        clearInk(g, ink, 0, 0, g.cols, g.rows * 5 / 100)
        clearInk(g, ink, 0, g.rows * 95 / 100, g.cols, g.rows)
        val prose = FigureCrop.bodyText(segments, captions, glyph)
        for (rect in prose + captions.map { it.segment.rect }) {
            val b = box(rect)
            clearInk(g, ink, b.l - 1, b.t - 1, b.r + 1, b.b + 1)
        }
        val boxes = captions.map { box(it.segment.rect) }
        val own = boxes[target]
        // The rows of the table as the text layer prints them (reliable for text-only tables) and what the ink says.
        val textRows = FigureCrop.tableRows(segments, captions[target], glyph)?.let { box(it) }
        val inkBox = FigureCrop.find(ink, g.cols, g.rows, boxes, target, captions.map { it.isTable })
        val found = when {
            textRows != null && inkBox != null ->
                if (inkBox.gapY(textRows) <= g.rows / 40 && inkBox.gapX(textRows) <= g.cols / 40) inkBox.union(textRows) else textRows
            textRows != null -> textRows
            else -> inkBox
        } ?: return null
        // Drawings: what is left of the table when every piece of text is taken away.
        val noText = g.ink.copyOf()
        for (s in segments) {
            val b = box(s.rect)
            clearInk(g, noText, b.l - 1, b.t - 1, b.r + 1, b.b + 1)
        }
        val graphics = FigureCrop.hasDrawings(noText, g.cols, g.rows, found)
        val all = if (found.gapX(own) == 0 && found.gapY(own) <= g.rows / 12) found.union(own) else found
        val x0 = (all.l * g.cell - 10).coerceAtLeast(0)
        val y0 = (all.t * g.cell - 10).coerceAtLeast(0)
        val x1 = (all.r * g.cell + 10).coerceAtMost(page.width)
        val y1 = (all.b * g.cell + 10).coerceAtMost(page.height)
        if (x1 - x0 < 20 || y1 - y0 < 20) return null
        val region = app.pdfreader.tts.NRect(
            (found.l.toFloat() / g.cols).coerceIn(0f, 1f), (found.t.toFloat() / g.rows).coerceIn(0f, 1f),
            (found.r.toFloat() / g.cols).coerceIn(0f, 1f), (found.b.toFloat() / g.rows).coerceIn(0f, 1f),
        )
        return TableInfo(intArrayOf(x0, y0, x1, y1), region, graphics)
    }

    /** The numbered equations printed on page [p]: (label, height on the page as a fraction), top to bottom. */
    private suspend fun equationNumbersOn(
        doc: PdfDocument, docUri: String, p: Int,
        pages: HashMap<Int, android.graphics.Bitmap>,
    ): List<Pair<String, Float>> {
        val chars = engine.pageChars(docUri, p) ?: return emptyList()
        val page = pages.getOrPut(p) { doc.render(p, app.pdfreader.data.MarkdownPdf.FIGURE_RENDER_WIDTH) }
        val segments = FigureCrop.segments(chars.text, chars.boxes, page.height.toFloat() / page.width)
        val rx = Regex("^\\(\\s*(\\d+[.\\-–]\\d+)\\s*\\)$")
        val out = ArrayList<Pair<String, Float>>()
        for (s in segments) {
            if (s.rect.l <= 0.5f) continue
            val m = rx.find(FigureCrop.digits(s.text.trim())) ?: continue
            val label = FigureRefs.label(m.groupValues[1])
            if (out.any { it.first == label }) continue
            if (equationBounds(doc, docUri, p, label, pages) == null) continue
            out += label to ((s.rect.t + s.rect.b) / 2f)
        }
        return out
    }

    /** A numbered equation "(7.3)" of page [p] with everything that belongs to it (fractions, indices), as a pixel box. */
    private suspend fun equationBounds(
        doc: PdfDocument, docUri: String, p: Int, label: String,
        pages: HashMap<Int, android.graphics.Bitmap>,
    ): IntArray? {
        val chars = engine.pageChars(docUri, p) ?: return null
        val want = FigureRefs.label(label)
        val numberRx = Regex("^\\(?\\s*" + want.split('.').joinToString("[.\\-–]") { Regex.escape(it) } + "\\s*\\)?$")
        val page = pages.getOrPut(p) { doc.render(p, app.pdfreader.data.MarkdownPdf.FIGURE_RENDER_WIDTH) }
        val segments = FigureCrop.segments(chars.text, chars.boxes, page.height.toFloat() / page.width)
        val captions = FigureCrop.captions(segments)
        val h = FigureCrop.glyphHeight(chars.boxes)
        val prose = FigureCrop.bodyText(segments, captions, h)
        fun inProse(s: FigureCrop.Segment): Boolean {
            val cx = (s.rect.l + s.rect.r) / 2f
            val cy = (s.rect.t + s.rect.b) / 2f
            return prose.any { cx >= it.l && cx <= it.r && cy >= it.t && cy <= it.b }
        }
        val number = segments.firstOrNull { it.rect.l > 0.5f && numberRx.matches(FigureCrop.digits(it.text.trim())) && !inProse(it) }
            ?: return null
        val mid = (number.rect.t + number.rect.b) / 2f
        val body = segments.filter {
            it !== number && it.rect.r <= number.rect.l + 0.01f && !inProse(it) &&
                kotlin.math.abs((it.rect.t + it.rect.b) / 2f - mid) < h * 2.5f
        }
        if (body.isEmpty()) return null
        var l = number.rect.l
        var t = number.rect.t
        var r = number.rect.r
        var b = number.rect.b
        for (s in body) { l = minOf(l, s.rect.l); t = minOf(t, s.rect.t); r = maxOf(r, s.rect.r); b = maxOf(b, s.rect.b) }
        // Fraction bars, roots and indices are printed outside the text boxes: take the ink around the equation too.
        val g = inkGrid(page)
        val ink = g.ink.copyOf()
        for (rect in prose) {
            clearInk(g, ink, (rect.l * g.cols).toInt() - 1, (rect.t * g.rows).toInt() - 1, (rect.r * g.cols).toInt() + 2, (rect.b * g.rows).toInt() + 2)
        }
        val bandT = ((t - h * 1.5f) * g.rows).toInt().coerceAtLeast(0)
        val bandB = ((b + h * 1.5f) * g.rows).toInt().coerceAtMost(g.rows)
        val bandL = ((l - 0.01f) * g.cols).toInt().coerceAtLeast(0)
        val bandR = ((r + 0.01f) * g.cols).toInt().coerceAtMost(g.cols)
        var minX = (l * g.cols).toInt(); var maxX = (r * g.cols).toInt()
        var minY = (t * g.rows).toInt(); var maxY = (b * g.rows).toInt()
        for (y in bandT until bandB) for (x in bandL until bandR) {
            if (ink[y * g.cols + x]) { minX = minOf(minX, x); maxX = maxOf(maxX, x); minY = minOf(minY, y); maxY = maxOf(maxY, y) }
        }
        val x0 = (minX * g.cell - 12).coerceAtLeast(0)
        val y0 = (minY * g.cell - 12).coerceAtLeast(0)
        val x1 = ((maxX + 1) * g.cell + 12).coerceAtMost(page.width)
        val y1 = ((maxY + 1) * g.cell + 12).coerceAtMost(page.height)
        return if (x1 - x0 < 20 || y1 - y0 < 12) null else intArrayOf(x0, y0, x1, y1)
    }

    /**
     * A Markdown table that has drawings in the source (symbols next to its text) is shown as the picture of the
     * book's table instead: its place in the text becomes a [[table: N]] marker. Text-only tables stay as they are.
     */
    private suspend fun swapGraphicTables(
        doc: PdfDocument, docUri: String, markdown: String, order: List<Int>,
        pages: HashMap<Int, android.graphics.Bitmap>,
        allTables: Boolean = true,
    ): String {
        val lines = markdown.split("\n").toMutableList()
        val tableName = Regex("(?i)(?:جدول|table|tab\\.?)\\s*(\\d+(?:[.\\-–]\\d+)*)")
        val graphic = HashMap<String, Boolean>()
        var i = 0
        while (i < lines.size) {
            if (!lines[i].trimStart().startsWith("|")) { i++; continue }
            var j = i
            while (j + 1 < lines.size && lines[j + 1].trimStart().startsWith("|")) j++
            // Its caption: one of the last lines before the table that begins with the table's name.
            var label: String? = null
            var k = i - 1
            var seen = 0
            while (k >= 0 && seen < 3) {
                if (lines[k].isNotBlank()) {
                    val m = tableName.find(FigureCrop.digits(lines[k].trim().trimStart('*', '#', ' ')))
                    if (m != null && m.range.first <= 2) { label = FigureRefs.label(m.groupValues[1]); break }
                    seen++
                }
                k--
            }
            if (label != null) {
                val lab: String = label
                val isGraphic = graphic.getOrPut(lab) {
                    var result = false
                    for (p in pagesWithCaption(doc, docUri, "table", lab, order)) {
                        val hit = try { tableBounds(doc, docUri, p, lab, pages) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                        if (hit != null) { result = allTables || hit.second; break }
                    }
                    result
                }
                if (isGraphic) {
                    for (n in j downTo i) lines.removeAt(n)
                    lines.add(i, "[[table: $lab]]")
                    i++
                    continue
                }
            }
            i = j + 1
        }
        return lines.joinToString("\n")
    }

    /** Pixel box [x0, y0, x1, y1] of figure [label] (with its caption) on the rendered page [p], or null. */
    private suspend fun pictureBounds(
        doc: PdfDocument, docUri: String, p: Int, label: String,
        pages: HashMap<Int, android.graphics.Bitmap>,
    ): IntArray? {
        val want = FigureRefs.label(label)
        layoutOf(doc, docUri, p, pages)?.figures?.get(want)?.let { return it }
        val chars = engine.pageChars(docUri, p) ?: return null
        val page = pages.getOrPut(p) { doc.render(p, app.pdfreader.data.MarkdownPdf.FIGURE_RENDER_WIDTH) }
        val aspect = page.height.toFloat() / page.width
        val segments = FigureCrop.segments(chars.text, chars.boxes, aspect)
        val captions = FigureCrop.captions(segments)
        val target = captions.indexOfFirst { !it.isTable && it.label == want }
        if (target < 0) return null
        val cell = 4
        val cols = page.width / cell
        val rows = page.height / cell
        val ink = BooleanArray(cols * rows)
        val line = IntArray(page.width)
        for (y in 0 until rows * cell) {
            page.getPixels(line, 0, page.width, 0, y, page.width, 1)
            for (x in 0 until cols * cell) {
                val c = line[x]
                if ((((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)) / 3 < 235) ink[(y / cell) * cols + x / cell] = true
            }
        }
        fun box(r: app.pdfreader.tts.NRect) = FigureCrop.Box(
            (r.l * cols).toInt(), (r.t * rows).toInt(), (r.r * cols).toInt() + 1, (r.b * rows).toInt() + 1,
        )
        fun clear(x0: Int, y0: Int, x1: Int, y1: Int) {
            for (y in y0.coerceAtLeast(0) until y1.coerceAtMost(rows)) {
                for (x in x0.coerceAtLeast(0) until x1.coerceAtMost(cols)) ink[y * cols + x] = false
            }
        }
        // Remove what is certainly not picture: running head and foot, body text and the captions.
        clear(0, 0, cols, rows * 5 / 100)
        clear(0, rows * 95 / 100, cols, rows)
        val text = FigureCrop.bodyText(segments, captions, FigureCrop.glyphHeight(chars.boxes))
        for (rect in text + captions.map { it.segment.rect }) {
            val b = box(rect)
            clear(b.l - 1, b.t - 1, b.r + 1, b.b + 1)
        }
        val boxes = captions.map { box(it.segment.rect) }
        val found = FigureCrop.find(ink, cols, rows, boxes, target) ?: return null
        val own = boxes[target]
        // Keep the caption with its picture when it sits directly above or below it.
        val all = if (found.gapX(own) == 0 && found.gapY(own) <= rows / 12) found.union(own) else found
        val x0 = (all.l * cell - 10).coerceAtLeast(0)
        val y0 = (all.t * cell - 10).coerceAtLeast(0)
        val x1 = (all.r * cell + 10).coerceAtMost(page.width)
        val y1 = (all.b * cell + 10).coerceAtMost(page.height)
        return if (x1 - x0 < 20 || y1 - y0 < 20) null else intArrayOf(x0, y0, x1, y1)
    }

    /** A cut of one item: a pixel box [x0, y0, x1, y1] on page [page] rendered at FIGURE_RENDER_WIDTH. */
    /** [prev]: the cut this one replaced (for example the local cut that the AI box replaced), kept as a fallback if this one fails the picture check. */
    private class LocalCut(val page: Int, val box: IntArray, val trim: Boolean, val via: String, val prev: LocalCut? = null)

    /** The local cut of one item (no AI): tables and equations by the page layout, figures by layout, ink or text layout. */
    private suspend fun localCut(
        doc: PdfDocument, docUri: String, kind: String, label: String, order: List<Int>,
        pages: HashMap<Int, android.graphics.Bitmap>,
    ): LocalCut? {
        val want = FigureRefs.label(label)
        if (kind == "table") {
            for (p in pagesWithCaption(doc, docUri, kind, label, order)) {
                val b = tableBounds(doc, docUri, p, label, pages)?.first ?: continue
                val ruled = layoutOf(doc, docUri, p, pages)?.tables?.containsKey(want) == true
                return LocalCut(p, b, false, if (ruled) "layout" else "ink")
            }
        } else if (kind == "equation") {
            for (p in order) {
                val b = equationBounds(doc, docUri, p, label, pages) ?: continue
                return LocalCut(p, b, false, "layout")
            }
            return null
        } else {
            for (p in pagesWithCaption(doc, docUri, kind, label, order)) {
                val b = pictureBounds(doc, docUri, p, label, pages) ?: continue
                val laid = layoutOf(doc, docUri, p, pages)?.figures?.containsKey(want) == true
                return LocalCut(p, b, false, if (laid) "layout" else "ink")
            }
        }
        return textLayoutCut(doc, docUri, kind, label, order, pages)
    }

    /** The text-layout cut (the original method): the fallback for figures and tables the page layout did not find. */
    private suspend fun textLayoutCut(
        doc: PdfDocument, docUri: String, kind: String, label: String, order: List<Int>,
        pages: HashMap<Int, android.graphics.Bitmap>,
    ): LocalCut? {
        for (p in order) {
            val fr = engine.figureRegionEx(docUri, p, label, kind) ?: continue
            val page = pages.getOrPut(p) { doc.render(p, app.pdfreader.data.MarkdownPdf.FIGURE_RENDER_WIDTH) }
            val r = fr.rect
            // Slight upward slack so the top of boxes/arrows is not cut before trimWhite runs.
            val yTop = ((r.t - 0.003f) * page.height).toInt().coerceIn(0, page.height - 1)
            val yBot = ((r.b + 0.002f) * page.height).toInt().coerceIn(yTop + 1, page.height)
            // Side-by-side figures: cut at an empty vertical strip of the real page, never through a drawing.
            var lf = r.l
            var rt = r.r
            val own = fr.ownLeft
            if (own != null) {
                val pv = fr.prevLeft
                val nx = fr.nextLeft
                lf = if (pv != null) (blankDivider(page, yTop, yBot, pv, own) ?: (own - 0.004f)) else r.l
                rt = if (nx != null) (blankDivider(page, yTop, yBot, own, nx) ?: (nx - 0.004f)) else r.r
                if (rt - lf < 0.08f) { lf = r.l; rt = r.r }
            }
            var x0 = (lf * page.width).toInt().coerceIn(0, page.width - 1)
            var y0 = yTop
            var w = ((rt - lf) * page.width).toInt().coerceIn(1, page.width - x0)
            var h = (yBot - yTop).coerceIn(1, page.height - y0)
            // Tighten (or slightly complete) the cut by the extent of the drawing itself: text lines or a
            // neighbouring figure inside the cut are left out. Never trusted far from the original cut.
            if (kind == "figure") {
                val t = try { pictureBounds(doc, docUri, p, label, pages) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                if (t != null) {
                    val mx = (page.width * 0.03f).toInt()
                    val my = (page.height * 0.04f).toInt()
                    val near = t[0] >= x0 - mx && t[1] >= y0 - my && t[2] <= x0 + w + mx && t[3] <= y0 + h + my
                    val area = (t[2] - t[0]).toLong() * (t[3] - t[1])
                    if (near && area * 10 >= w.toLong() * h * 3) {
                        x0 = t[0].coerceIn(0, page.width - 1)
                        y0 = t[1].coerceIn(0, page.height - 1)
                        w = (t[2] - t[0]).coerceIn(1, page.width - x0)
                        h = (t[3] - t[1]).coerceIn(1, page.height - y0)
                    }
                }
            }
            return LocalCut(p, intArrayOf(x0, y0, x0 + w, y0 + h), true, "text")
        }
        return null
    }

    /**
     * Visual QA while cutting: the box is compared with the real page. A side that cuts through printed content (ink
     * just inside AND just outside it) is grown until the content is whole (never into running text, never far); then
     * the picture is written and must be readable again, not blank (also not when it is pale), not tiny and not
     * absurdly thin. Returns false (and nothing stays on disk) when the cut is incomplete or unusable, so a partial or
     * white picture is never put into a document.
     */
    private suspend fun writeCut(
        doc: PdfDocument, docUri: String, cut: LocalCut, pages: HashMap<Int, android.graphics.Bitmap>, f: java.io.File,
        kind: String = "figure",
    ): Boolean {
        val page = pages.getOrPut(cut.page) { doc.render(cut.page, app.pdfreader.data.MarkdownPdf.FIGURE_RENDER_WIDTH) }
        val text = layoutOf(doc, docUri, cut.page, pages)?.text ?: emptyList()
        val start = intArrayOf(
            cut.box[0].coerceIn(0, page.width - 1), cut.box[1].coerceIn(0, page.height - 1),
            cut.box[2].coerceIn(1, page.width), cut.box[3].coerceIn(1, page.height),
        )
        if (start[2] <= start[0] || start[3] <= start[1]) return false
        val done = LayoutAssist.completeBox(
            start, page.width, page.height,
            { a, b, c, d -> inkIn(page, a, b, c, d) },
            { a, b, c, d ->
                LayoutAssist.coveredShare(floatArrayOf(a.toFloat() / page.width, b.toFloat() / page.height, c.toFloat() / page.width, d.toFloat() / page.height), text)
            },
            guardText = kind != "table",
        )
        if (!done.complete) return false
        val x0 = done.box[0].coerceIn(0, page.width - 1)
        val y0 = done.box[1].coerceIn(0, page.height - 1)
        val x1 = done.box[2].coerceIn(x0 + 1, page.width)
        val y1 = done.box[3].coerceIn(y0 + 1, page.height)
        val raw = android.graphics.Bitmap.createBitmap(page, x0, y0, x1 - x0, y1 - y0)
        val crop = if (cut.trim) trimWhite(raw) else raw
        if (crop !== raw && raw !== page) raw.recycle()
        val ink = inkShareOf(crop)
        val verdict = LayoutAssist.checkCrop(kind, crop.width, crop.height, ink)
        if (!verdict.ok) {
            if (crop !== page) crop.recycle()
            return false
        }
        f.outputStream().use { crop.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
        if (crop !== page) crop.recycle()
        // The file must be readable again (a half-written or corrupt file would otherwise vanish later, in the PDF).
        val readable = try {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(f.absolutePath, o)
            o.outWidth > 0 && o.outHeight > 0
        } catch (_: Throwable) { false }
        if (!readable) {
            try { f.delete() } catch (_: Throwable) { }
            return false
        }
        return true
    }

    /**
     * The figures and tables whose captions are on pages [from]..[to] (kind "figure" / "table", label "9.7"), in page
     * order, for picture questions in a quiz. Reads the text layer only.
     */
    /**
     * A table is whole when it runs from its caption to its last row. The box of the cut is compared with what the page
     * itself says (the caption line and the chain of rules / text rows under it): a box that starts or ends inside the
     * table, or leaves the "Table 9.5" line out, is widened to that. A box that does not overlap the table at all is left
     * alone. The original cut stays as the fallback ([LocalCut.prev]).
     */
    private suspend fun fitTable(
        doc: PdfDocument, docUri: String, cut: LocalCut, label: String, pages: HashMap<Int, android.graphics.Bitmap>,
    ): LocalCut {
        val page = pages.getOrPut(cut.page) { doc.render(cut.page, app.pdfreader.data.MarkdownPdf.FIGURE_RENDER_WIDTH) }
        val box = cut.box.copyOf()
        var changed = false
        val own = tableBounds(doc, docUri, cut.page, label, pages)?.first
        if (own != null) {
            val iw = minOf(box[2], own[2]) - maxOf(box[0], own[0])
            val ih = minOf(box[3], own[3]) - maxOf(box[1], own[1])
            val smaller = minOf((box[2] - box[0]).toLong() * (box[3] - box[1]), (own[2] - own[0]).toLong() * (own[3] - own[1]))
            if (iw > 0 && ih > 0 && smaller > 0 && iw.toLong() * ih * 10 >= smaller * 3) {
                val tol = (page.height * 0.01f).toInt()
                if (own[0] < box[0] - tol || own[1] < box[1] - tol || own[2] > box[2] + tol || own[3] > box[3] + tol) {
                    box[0] = minOf(box[0], own[0]); box[1] = minOf(box[1], own[1])
                    box[2] = maxOf(box[2], own[2]); box[3] = maxOf(box[3], own[3])
                    changed = true
                }
            }
        }
        // The caption line ("Table 9.5 ...") directly above the table belongs to the picture.
        val chars = engine.pageChars(docUri, cut.page)
        if (chars != null) {
            val segments = FigureCrop.segments(chars.text, chars.boxes, page.height.toFloat() / page.width)
            val want = FigureRefs.label(label)
            val cap = FigureCrop.captions(segments).firstOrNull { it.isTable && it.label == want }?.segment?.rect
            if (cap != null) {
                val ct = (cap.t * page.height).toInt()
                val cb = (cap.b * page.height).toInt()
                val sideways = minOf(box[2].toFloat(), cap.r * page.width) - maxOf(box[0].toFloat(), cap.l * page.width) > 0f
                if (sideways && cb <= box[1] + (page.height * 0.01f) && box[1] - cb <= page.height * 0.08f && ct < box[1]) {
                    box[1] = (ct - 8).coerceAtLeast(0)
                    box[0] = minOf(box[0], (cap.l * page.width).toInt() - 6).coerceAtLeast(0)
                    changed = true
                }
            }
        }
        return if (changed) LocalCut(cut.page, box, cut.trim, cut.via + "+table", cut) else cut
    }

    /** Share of printed (also pale) pixels in the rectangle [x0, x1) x [y0, y1) of [page], clipped to the page. */
    private fun inkIn(page: android.graphics.Bitmap, x0: Int, y0: Int, x1: Int, y1: Int): Float {
        val l = x0.coerceIn(0, page.width)
        val t = y0.coerceIn(0, page.height)
        val r = x1.coerceIn(l, page.width)
        val b = y1.coerceIn(t, page.height)
        val cw = r - l
        val ch = b - t
        if (cw <= 0 || ch <= 0) return 0f
        val px = IntArray(cw * ch)
        page.getPixels(px, 0, cw, l, t, cw, ch)
        var n = 0
        for (c in px) if ((((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)) / 3 < 232) n++
        return n.toFloat() / px.size
    }

    /** Share of non-white pixels of [bmp], sampled on a grid of at most about 40 000 points. */
    private fun inkShareOf(bmp: android.graphics.Bitmap): Float {
        val stepX = (bmp.width / 200).coerceAtLeast(1)
        val stepY = (bmp.height / 200).coerceAtLeast(1)
        var total = 0
        var dark = 0
        var y = 0
        while (y < bmp.height) {
            var x = 0
            while (x < bmp.width) {
                val c = bmp.getPixel(x, y)
                if ((((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)) / 3 < 240) dark++
                total++
                x += stepX
            }
            y += stepY
        }
        return if (total == 0) 0f else dark.toFloat() / total
    }

    /** Share of dark pixels in the rectangle [x0, x1) x [y0, y1) of [page] (clipped to the page). */
    private fun darkShare(page: android.graphics.Bitmap, x0: Int, y0: Int, x1: Int, y1: Int): Float {
        val l = x0.coerceIn(0, page.width)
        val t = y0.coerceIn(0, page.height)
        val r = x1.coerceIn(l, page.width)
        val b = y1.coerceIn(t, page.height)
        val cw = r - l
        val ch = b - t
        if (cw <= 0 || ch <= 0) return 0f
        val px = IntArray(cw * ch)
        page.getPixels(px, 0, cw, l, t, cw, ch)
        var n = 0
        for (c in px) if ((((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)) / 3 < 170) n++
        return n.toFloat() / px.size
    }

    /** Confidence (0..100) of a local cut: see [LayoutAssist.score]. */
    private suspend fun cutScore(
        doc: PdfDocument, docUri: String, kind: String, cut: LocalCut, pages: HashMap<Int, android.graphics.Bitmap>,
    ): Int {
        val page = pages.getOrPut(cut.page) { doc.render(cut.page, app.pdfreader.data.MarkdownPdf.FIGURE_RENDER_WIDTH) }
        val w = page.width
        val h = page.height
        val b = cut.box
        val area = ((b[2] - b[0]).toLong() * (b[3] - b[1])).toFloat() / (w.toFloat() * h)
        val band = 3
        // Ink touching the border of the cut means the cut goes through the drawing (borders on the page edge don't count).
        val edge = floatArrayOf(
            if (b[0] <= 2) 0f else darkShare(page, b[0], b[1], b[0] + band, b[3]),
            if (b[1] <= 2) 0f else darkShare(page, b[0], b[1], b[2], b[1] + band),
            if (b[2] >= w - 3) 0f else darkShare(page, b[2] - band, b[1], b[2], b[3]),
            if (b[3] >= h - 3) 0f else darkShare(page, b[0], b[3] - band, b[2], b[3]),
        )
        val frac = floatArrayOf(b[0].toFloat() / w, b[1].toFloat() / h, b[2].toFloat() / w, b[3].toFloat() / h)
        val text = layoutOf(doc, docUri, cut.page, pages)?.text ?: emptyList()
        return LayoutAssist.score(cut.via, area, edge, LayoutAssist.coveredShare(frac, text), kind == "equation").first
    }

    /**
     * Fits a box (from the AI, so only roughly right) to the real ink of the page: a side that has ink on it grows
     * outwards (the drawing goes on), a side with nothing on it shrinks inwards; running text is never taken in.
     */
    private fun snapToInk(page: android.graphics.Bitmap, box: IntArray, text: List<NRect>): IntArray {
        val w = page.width
        val h = page.height
        var l = box[0].coerceIn(0, w - 2)
        var t = box[1].coerceIn(0, h - 2)
        var r = box[2].coerceIn(l + 1, w)
        var b = box[3].coerceIn(t + 1, h)
        val step = 3
        val growX = (w * 0.012f).toInt()
        val growY = (h * 0.012f).toInt()
        val shrinkX = (w * 0.06f).toInt()
        val shrinkY = (h * 0.06f).toInt()
        fun inText(x0: Int, y0: Int, x1: Int, y1: Int): Boolean {
            val cx = (x0 + x1) / 2f / w
            val cy = (y0 + y1) / 2f / h
            return text.any { cx >= it.l && cx <= it.r && cy >= it.t && cy <= it.b }
        }
        fun hasInk(x0: Int, y0: Int, x1: Int, y1: Int) = darkShare(page, x0, y0, x1, y1) > 0.003f
        var n = 0
        while (n < growY && t - step >= 0 && hasInk(l, t, r, t + step) && !inText(l, t - step, r, t)) { t -= step; n += step }
        n = 0
        while (n < shrinkY && b - t > h * 0.03f && !hasInk(l, t, r, t + step)) { t += step; n += step }
        n = 0
        while (n < growY && b + step <= h && hasInk(l, b - step, r, b) && !inText(l, b, r, b + step)) { b += step; n += step }
        n = 0
        while (n < shrinkY && b - t > h * 0.03f && !hasInk(l, b - step, r, b)) { b -= step; n += step }
        n = 0
        while (n < growX && l - step >= 0 && hasInk(l, t, l + step, b) && !inText(l - step, t, l, b)) { l -= step; n += step }
        n = 0
        while (n < shrinkX && r - l > w * 0.05f && !hasInk(l, t, l + step, b)) { l += step; n += step }
        n = 0
        while (n < growX && r + step <= w && hasInk(r - step, t, r, b) && !inText(r, t, r + step, b)) { r += step; n += step }
        n = 0
        while (n < shrinkX && r - l > w * 0.05f && !hasInk(r - step, t, r, b)) { r -= step; n += step }
        // Lines of the running text that the box still touches at its top or bottom are cut away (the page's text layer
        // knows exactly where they are).
        var again = true
        var guard = 0
        while (again && guard++ < 12) {
            again = false
            for (q in text) {
                val ql = q.l * w; val qr = q.r * w; val qt = q.t * h; val qb = q.b * h
                val overlapX = minOf(r.toFloat(), qr) - maxOf(l.toFloat(), ql)
                if (overlapX < (qr - ql) * 0.5f || qb <= t || qt >= b) continue
                val mid = (qt + qb) / 2f
                val height = (b - t).toFloat()
                if (mid < t + height * 0.3f && qb < b - height * 0.3f) { t = qb.toInt() + 1; again = true }
                else if (mid > b - height * 0.3f && qt > t + height * 0.3f) { b = qt.toInt() - 1; again = true }
            }
        }
        val pad = 8
        return intArrayOf((l - pad).coerceAtLeast(0), (t - pad).coerceAtLeast(0), (r + pad).coerceAtMost(w), (b + pad).coerceAtMost(h))
    }

    /** The page on which the caption (or number) of an item stands, from the text already read for the pages; null when unknown. */
    private suspend fun hintPage(
        doc: PdfDocument, docUri: String, key: Pair<String, String>, order: List<Int>, s: ReadingSettings,
    ): Int? {
        val (kind, label) = key
        val num = FigureRefs.label(label).split('.').joinToString("[.\\-–]") { Regex.escape(it) }
        val rx = if (kind == "equation") Regex("(?m)\\(\\s*" + num + "\\s*\\)\\s*\$")
        else Regex(
            "(?im)^[\\s*#|>]*(?:" + (if (kind == "table") "table|tab\\.?|جدول" else "figure|fig\\.?|شکل") + ")\\s*" + num + "(?!\\d|\\.\\d)",
        )
        for (p in order) {
            val t = flowBase(doc, docUri, p, s, false, true) ?: continue
            if (rx.containsMatchIn(FigureCrop.digits(t))) return p
        }
        return null
    }

    private val layoutAiDir get() = java.io.File(appContext.filesDir, "layout_ai")

    /** Where the AI's answer for page [p] is stored (same name as always, so earlier answers stay valid). */
    private fun layoutAnswerFile(docUri: String, p: Int, wants: List<LayoutAssist.Want>, discover: Boolean): java.io.File {
        val id = sha256(
            "v3|layout|$docUri${app.pdfreader.data.DocPurge.tag(docUri)}|$p|" +
                (if (discover) "discover" else wants.map { it.kind + ":" + it.label }.sorted().joinToString(",")),
        )
        return java.io.File(layoutAiDir, "$id.txt")
    }

    /**
     * Asks the vision model about page [p]: ONE small picture and one request for the whole page. With [keys] it
     * locates those items; with [discover] it lists every numbered figure, table and equation of the page. The answer
     * is stored (per document, page and items), so making a handout again costs nothing. Returns null when the model
     * could not be reached.
     */
    private suspend fun askLayout(
        doc: PdfDocument, docUri: String, p: Int, keys: List<Pair<String, String>>, discover: Boolean,
        pages: HashMap<Int, android.graphics.Bitmap>, s: ReadingSettings, onProgress: (String) -> Unit,
        counter: IntArray, cacheEmpty: Boolean = false,
    ): List<LayoutAssist.Found>? {
        val wants = keys.map { LayoutAssist.Want(it.first, FigureRefs.label(it.second)) }
            .distinctBy { it.kind + ":" + it.label }
        val file = layoutAnswerFile(docUri, p, wants, discover)
        if (file.isFile) {
            val cached = try { file.readText() } catch (_: Throwable) { null }
            if (cached != null) {
                return LayoutAssist.parse(cached)
            }
        }
        if (counter[0] >= LayoutAssist.MAX_PAGES_PER_JOB) {
            return null
        }
        counter[0]++
        val fa = uiFa(s)
        onProgress(if (fa) "کمک AI برای تشخیص جای شکل/جدول در صفحه ${p + 1}…" else "AI layout assist on page ${p + 1}…")
        val page = pages.getOrPut(p) { doc.render(p, app.pdfreader.data.MarkdownPdf.FIGURE_RENDER_WIDTH) }
        val jpeg: ByteArray = withContext(Dispatchers.IO) {
            val small = if (page.width > LayoutAssist.IMAGE_WIDTH)
                android.graphics.Bitmap.createScaledBitmap(page, LayoutAssist.IMAGE_WIDTH, (page.height.toLong() * LayoutAssist.IMAGE_WIDTH / page.width).toInt().coerceAtLeast(1), true)
            else page
            try {
                val bos = ByteArrayOutputStream()
                small.compress(Bitmap.CompressFormat.JPEG, LayoutAssist.JPEG_QUALITY, bos)
                bos.toByteArray()
            } finally {
                if (small !== page) small.recycle()
            }
        }
        val req = AiRequest(
            prompt = if (discover) LayoutAssist.promptAll() else LayoutAssist.prompt(wants),
            imageJpeg = jpeg, task = AiTask.EXTRACT, maxOutputTokens = if (discover) 1500 else 700,
        )
        val outcome = router.run(Capability.VISION, req, s.preferredModel)
        if (outcome !is AiRouter.Outcome.Ok) {
            onProgress(if (fa) "کمک AI در دسترس نبود؛ برش محلی می‌ماند." else "AI layout assist unavailable; keeping local cuts.")
            return null
        }
        val parsed = LayoutAssist.parse(outcome.text)
        // Only a usable answer is kept: "nothing found" or a broken answer must be asked again next time.
        // A genuine "[]" for a page that has no caption in its text layer is kept too, so plain text pages are never sent twice.
        val complete = if (discover) (parsed.isNotEmpty() || (cacheEmpty && LayoutAssist.isEmptyAnswer(outcome.text))) else wants.all { w -> parsed.any { it.kind == w.kind && it.label == w.label } }
        if (complete) {
            try {
                file.parentFile?.mkdirs()
                file.writeText(outcome.text)
            } catch (_: Throwable) { }
        }
        return parsed
    }

    /** Fits the AI's box [f] on page [p] to the real page and, when it is sound, replaces the local cut of [key]. */
    private suspend fun applyFound(
        doc: PdfDocument, docUri: String, p: Int, key: Pair<String, String>, f: LayoutAssist.Found,
        pages: HashMap<Int, android.graphics.Bitmap>, cuts: LinkedHashMap<Pair<String, String>, LocalCut>,
    ): Boolean {
        val textRects = layoutOf(doc, docUri, p, pages)?.text ?: emptyList()
        val page = pages.getOrPut(p) { doc.render(p, app.pdfreader.data.MarkdownPdf.FIGURE_RENDER_WIDTH) }
        val w = page.width
        val h = page.height
        val raw = intArrayOf((f.box[0] * w).toInt(), (f.box[1] * h).toInt(), (f.box[2] * w).toInt(), (f.box[3] * h).toInt())
        val snapped = snapToInk(page, raw, textRects)
        val frac = floatArrayOf(snapped[0].toFloat() / w, snapped[1].toFloat() / h, snapped[2].toFloat() / w, snapped[3].toFloat() / h)
        if (LayoutAssist.sanitize(frac) == null) return false
        // A box that is mostly running text is a wrong answer (never cut a paragraph out as a figure).
        if (f.kind != "equation" && LayoutAssist.coveredShare(frac, textRects) > 0.35f) {
            return false
        }
        val old = cuts[key]
        if (old != null && old.page == p) {
            val oldFrac = floatArrayOf(old.box[0].toFloat() / w, old.box[1].toFloat() / h, old.box[2].toFloat() / w, old.box[3].toFloat() / h)
            if (LayoutAssist.iou(oldFrac, frac) > 0.9f) return true
        }
        cuts[key] = LocalCut(p, snapped, false, "ai", old)
        return true
    }

    /**
     * Cuts whose confidence is below the threshold (or that could not be made) are looked at by a vision model; its
     * boxes are checked against the page and fitted to the real ink before they replace the local cut. At 100 % every
     * page that was listed by [discovered] decides, and everything not found there is asked for one by one.
     */
    private suspend fun refineWithAi(
        doc: PdfDocument, docUri: String, from: Int, to: Int, order: List<Int>,
        keys: List<Pair<String, String>>, cuts: LinkedHashMap<Pair<String, String>, LocalCut>,
        discovered: Map<Int, List<LayoutAssist.Found>>,
        pages: HashMap<Int, android.graphics.Bitmap>, s: ReadingSettings, onProgress: (String) -> Unit,
        counter: IntArray,
    ) {
        val solvedAll = HashSet<Pair<String, String>>()
        for ((p, list) in discovered) {
            for (f in list) {
                val key = keys.firstOrNull { it.first == f.kind && FigureRefs.label(it.second) == f.label } ?: continue
                if (key in solvedAll) continue
                if (applyFound(doc, docUri, p, key, f, pages, cuts)) solvedAll += key
            }
        }
        val weak = ArrayList<Pair<String, String>>()
        for (key in keys) {
            if (key in solvedAll) continue
            val c = cuts[key]
            val q = if (c == null) 0 else cutScore(doc, docUri, key.first, c, pages)
            if (q < s.layoutQualityThreshold || s.layoutQualityThreshold >= 100) weak += key
        }
        if (weak.isEmpty()) return
        val byPage = LinkedHashMap<Int, MutableList<Pair<String, String>>>()
        for (key in weak) {
            val c = cuts[key]
            val p = c?.page ?: hintPage(doc, docUri, key, order, s)
            if (p != null) byPage.getOrPut(p) { ArrayList() }.add(key)
        }
        var reachable = true
        suspend fun ask(p: Int, ks: List<Pair<String, String>>): Set<Pair<String, String>> {
            val solved = HashSet<Pair<String, String>>()
            if (!reachable) return solved
            val found = askLayout(doc, docUri, p, ks, false, pages, s, onProgress, counter)
            if (found == null) {
                if (counter[0] >= LayoutAssist.MAX_PAGES_PER_JOB) reachable = false
                return solved
            }
            for (f in found) {
                val key = ks.firstOrNull { it.first == f.kind && FigureRefs.label(it.second) == f.label } ?: continue
                if (applyFound(doc, docUri, p, key, f, pages, cuts)) solved += key
            }
            return solved
        }
        for ((p, ks) in byPage) solvedAll += ask(p, ks)
        // Items the AI did not find on the page we expected (or whose page is unknown): the other pages of the job are
        // tried one after the other, until the page limit of the job.
        var pending = weak.filter { it !in solvedAll }
        for (p in order) {
            if (pending.isEmpty() || !reachable) break
            val ks = pending.filter { byPage[p]?.contains(it) != true }
            if (ks.isEmpty()) continue
            solvedAll += ask(p, ks)
            pending = weak.filter { it !in solvedAll }
        }
    }

    /**
     * At 100 %: the pages of the job are listed by the AI (all numbered figures, tables, equations with their boxes).
     * A long range is processed in stages: pages already answered cost nothing, pages whose text layer has a caption
     * come first, and what does not fit into the page budget of this run is left (not dropped) and is
     * picked up by the next run, because every finished page is stored.
     */
    private suspend fun discoverAll(
        doc: PdfDocument, docUri: String, from: Int, to: Int, pages: HashMap<Int, android.graphics.Bitmap>,
        s: ReadingSettings, onProgress: (String) -> Unit, counter: IntArray,
    ): Map<Int, List<LayoutAssist.Found>> {
        val all = (from..to).toList()
        val priority = HashSet<Int>()
        for (p in all) {
            val has = try {
                engine.captionLabels(docUri, p).isNotEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                false
            }
            if (has) priority += p
        }
        val answered = all.filter { layoutAnswerFile(docUri, it, emptyList(), true).isFile }.toSet()
        val room = (LayoutAssist.MAX_PAGES_PER_JOB - counter[0]).coerceAtLeast(0)
        val fresh = all.count { it !in answered }
        // When not everything fits, a few requests stay free for items the AI list missed (asked one by one later).
        val budget = if (fresh > room) (room - LayoutAssist.DISCOVER_RESERVE).coerceAtLeast(0) else room
        val (toAsk, skipped) = LayoutAssist.planDiscovery(all, priority, { it in answered }, budget)
        if (skipped.isNotEmpty()) {
            onProgress(
                if (uiFa(s)) "سقف صفحه‌های AI در این اجرا پر شد؛ ${skipped.size} صفحه برای اجرای بعدی می‌ماند (صفحه‌های انجام‌شده از کش می‌آیند)."
                else "The AI page budget of this run is used up; ${skipped.size} page(s) are left for the next run (finished pages come from the stored copy).",
            )
        }
        val out = LinkedHashMap<Int, List<LayoutAssist.Found>>()
        for (p in toAsk) {
            val found = askLayout(doc, docUri, p, emptyList(), true, pages, s, onProgress, counter, cacheEmpty = p !in priority) ?: continue
            out[p] = found
        }
        return out
    }

    /**
     * A figure or table the AI saw on a page but the text never marked (its caption lives inside the picture): when the
     * text names it, a marker is put after the first paragraph that does, so it is cut out and shown there.
     */
    private fun addDiscoveredMarkers(
        markdown: String, discovered: Map<Int, List<LayoutAssist.Found>>,
    ): String {
        val markerRx = Regex("\\[\\[(figure|table|equation):\\s*([^\\]\\n]{1,20}?)\\s*]]")
        val have = markerRx.findAll(markdown).map { it.groupValues[1] to FigureRefs.label(it.groupValues[2]) }.toSet()
        var paragraphs = markdown.split(Regex("\\n\\s*\\n")).toMutableList()
        val added = HashSet<Pair<String, String>>()
        for (list in discovered.values) for (f in list) {
            val key = f.kind to f.label
            if (f.kind == "equation" || key in have || key in added) continue
            val rx = figureMention(f.label, f.kind)
            val at = paragraphs.indexOfFirst { rx.containsMatchIn(FigureCrop.digits(it)) && !it.trimStart().startsWith("[[") }
            if (at < 0) continue
            paragraphs[at] = paragraphs[at].trimEnd() + "\n[[" + f.kind + ": " + f.label + "]]"
            added += key
        }
        return paragraphs.joinToString("\n\n")
    }

    /**
     * "Figure 6.9" (kind figure) or "Table 6.9" (kind table), also inside a list: "Figures 6.8 and 6.9",
     * "شکل‌های 6.7 و 6.8 و 6.9". A figure is never found by a mention of a table with the same number, and the other way round.
     */
    private fun figureMention(label: String, kind: String = "figure") = Regex(
        "(?i)(?:" + (if (kind == "table") "جدول(?:\\u200c?ها(?:ی)?)?|tables?|tab\\.?"
        else "(?:شکل|تصویر)(?:\\u200c?ها(?:ی)?)?|figures?|figs?\\.?") + ")\\s*" +
            "(?:\\d+(?:\\.\\d+)*\\s*(?:و|تا|،|,|and|&)\\s*)*" + Regex.escape(label) + "(?!\\d|\\.\\d)"
    )

    /**
     * Put each figure marker immediately after the paragraph that explicitly references that figure.
     * Model output can otherwise leave a marker at the end of a multi-page handout chunk, causing an
     * unrelated crop (or a full-page-looking crop) to appear far from its discussion.
     */
    private fun anchorFigureMarkers(markdown: String): String {
        val marker = Regex("\\[\\[figure:\\s*([^\\]\\n]{1,20}?)\\s*]]", RegexOption.IGNORE_CASE)
        val matches = marker.findAll(markdown).toList()
        if (matches.isEmpty()) return markdown
        // Markers that already follow the text naming them stay exactly there.
        var lastText = ""
        var placed = true
        for (line in markdown.split("\n")) {
            val here = marker.findAll(line).map { FigureRefs.label(it.groupValues[1]) }.toList()
            if (here.isEmpty()) {
                if (line.isNotBlank()) lastText = line
                continue
            }
            val text = lastText + " " + marker.replace(line, "")
            if (!here.all { it in FigureRefs.mentioned(text) }) placed = false
        }
        if (placed) return markdown
        val paragraphs = markdown.split(Regex("\\n\\s*\\n")).toMutableList()
        val labels = matches.map { it.groupValues[1].trim() }.distinct()
        // Remove all figure markers first, then reinsert them at their textual anchors.
        for (i in paragraphs.indices) paragraphs[i] = marker.replace(paragraphs[i], "").trim()
        for (label in labels) {
            val ref = figureMention(FigureCrop.digits(label))
            val anchor = paragraphs.indexOfFirst { ref.containsMatchIn(FigureCrop.digits(it)) }
            val target = if (anchor >= 0) anchor else {
                // No textual reference: preserve the marker's original location rather than inventing a location.
                val original = matches.first { it.groupValues[1].trim() == label }.range.first
                val prefix = markdown.substring(0, original)
                Regex("\\n\\s*\\n").findAll(prefix).count().coerceIn(0, paragraphs.lastIndex)
            }
            val line = "[[figure: $label]]"
            paragraphs[target] = listOf(paragraphs[target].trimEnd(), line).filter { it.isNotBlank() }.joinToString("\n")
        }
        return paragraphs.joinToString("\n\n").trim()
    }

    /** A caption on the page, or a good amount of ink that is not text (a drawing, photo or ruled table). */
    private suspend fun hasVisual(doc: PdfDocument, docUri: String, p: Int): Boolean {
        if (captionKeys(doc, docUri, p).isNotEmpty()) return true
        return try {
            val bmp = doc.render(p, 200)
            val w = bmp.width
            val h = bmp.height
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            // Lines of text leave blank rows between them; a picture is a tall unbroken band of inked rows.
            var band = 0
            var tallest = 0
            for (y in 0 until h) {
                val inked = (0 until w).count { x -> val c = px[y * w + x]; ((c shr 16 and 255) + (c shr 8 and 255) + (c and 255)) < 600 }
                band = if (inked > 2) band + 1 else 0
                tallest = maxOf(tallest, band)
            }
            tallest > h / 14
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            true
        }
    }

    suspend fun resolveFigures(
        doc: PdfDocument, docUri: String, from: Int, to: Int, markdown: String, outDir: java.io.File, tag: String,
        settings: ReadingSettings? = null,
        onProgress: (String) -> Unit = {},
    ): String = withContext(Dispatchers.Default) {
        // The model often writes the marker at the end of a bullet, not on its own line: find it anywhere.
        val anchoredMarkdown = anchorFigureMarkers(
            // One spelling per figure, so "۶-۸" and "6.8" are not two pictures.
            Regex("\\[\\[figure:\\s*([^\\]\\n]{1,20}?)\\s*]]").replace(markdown) { "[[figure: ${FigureRefs.label(it.groupValues[1])}]]" }
        )
        val rx = Regex("\\[\\[(figure|table|equation):\\s*([^\\]\\n]{1,20}?)\\s*]]")
        // A page is rendered once, however many figures sit on it.
        val pageBitmaps = HashMap<Int, android.graphics.Bitmap>()
        val order = (from..to).toList() + listOf(to + 1, to + 2, from - 1).filter { it >= 0 && it < doc.pageCount && it !in from..to }
        // A model occasionally emits both a Markdown transcription and [[table:N]] for the same
        // table. Prefer the structured Markdown table: inserting the source crop as well duplicates it.
        // Only suppress a table marker when a real pipe-table is close to that marker in the same chunk.
        val pipeTableLine = Regex("(?m)^\\s*\\|[^\\n]*\\|\\s*$")
        val tableMarkers = rx.findAll(anchoredMarkdown).filter { it.groupValues[1] == "table" }.toList()
        var deduplicated = anchoredMarkdown
        for (marker in tableMarkers.asReversed()) {
            val nearbyStart = (marker.range.first - 1800).coerceAtLeast(0)
            val nearbyEnd = (marker.range.last + 1800).coerceAtMost(anchoredMarkdown.length - 1)
            val nearby = anchoredMarkdown.substring(nearbyStart, nearbyEnd + 1)
            if (pipeTableLine.findAll(nearby).count() >= 2) {
                deduplicated = deduplicated.removeRange(marker.range)
            }
        }
        deduplicated = try {
            swapGraphicTables(doc, docUri, deduplicated, order, pageBitmaps, true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            deduplicated
        }
        // Older versions wrote a run report next to the stored answers; it is gone for good.
        try { java.io.File(layoutAiDir, "last_report.txt").delete() } catch (_: Throwable) { }
        val aiCounter = IntArray(1)
        val discovered = LinkedHashMap<Int, List<LayoutAssist.Found>>()
        if (settings != null && settings.aiLayoutAssist) {
            if (settings.layoutQualityThreshold >= 100) {
                try {
                    // Text-only pages are recognised on the phone and never sent.
                    val pages = if (settings.aiLayoutMode == "auto") (from..to).filter { hasVisual(doc, docUri, it) } else (from..to).toList()
                    for (run in pages.fold(mutableListOf<IntRange>()) { runs, p ->
                        if (runs.isNotEmpty() && runs.last().last == p - 1) runs[runs.lastIndex] = runs.last().first..p else runs.add(p..p)
                        runs
                    }) discovered.putAll(discoverAll(doc, docUri, run.first, run.last, pageBitmaps, settings, onProgress, aiCounter))
                    deduplicated = addDiscoveredMarkers(deduplicated, discovered)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.e("PageTextService", "discover failed", t)
                }
            }
        }
        val keys = rx.findAll(deduplicated).map { it.groupValues[1] to it.groupValues[2].trim() }
            .filter { it.second.isNotEmpty() }.distinct().toList()
        if (keys.isEmpty()) {
            for (b in pageBitmaps.values) { try { b.recycle() } catch (_: Throwable) { } }
            return@withContext deduplicated
        }
        outDir.mkdirs()
        val fa = markdown.any { it.code in 0x0600..0x06FF }
        fun word(kind: String) = when (kind) {
            "table" -> if (fa) "جدول" else "Table"
            "equation" -> if (fa) "رابطه" else "Equation"
            else -> if (fa) "شکل" else "Figure"
        }
        val files = HashMap<Pair<String, String>, java.io.File>()
        // Phase 1: the local cut of every item (a box on the rendered page); nothing is written yet.
        val cuts = LinkedHashMap<Pair<String, String>, LocalCut>()
        for ((number, key) in keys.withIndex()) {
            val (kind, label) = key
            onProgress(tr("برش ${word(kind)} $label (${number + 1} از ${keys.size})…", "Cutting ${word(kind)} $label (${number + 1} of ${keys.size})…"))
            try {
                val lc = localCut(doc, docUri, kind, label, order, pageBitmaps)
                if (lc != null) cuts[key] = lc
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) { }
        }
        // Phase 2 (only when the person turned it on): cuts with low confidence are shown to a vision model.
        if (settings != null && settings.aiLayoutAssist) {
            try {
                refineWithAi(doc, docUri, from, to, order, keys, cuts, discovered, pageBitmaps, settings, onProgress, aiCounter)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e("PageTextService", "AI layout assist failed", t)
            }
        }
        // Phase 3: the pictures are written and checked against the real page (visual QA). A cut that is incomplete is
        // grown first; when it still fails it is replaced by the cut it replaced, and when that fails too nothing is
        // inserted: the text keeps its reference only.
        suspend fun writeChecked(first: LocalCut, f: java.io.File, kind: String): Boolean {
            var cur: LocalCut? = first
            while (cur != null) {
                val ok = try {
                    writeCut(doc, docUri, cur, pageBitmaps, f, kind)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    false
                }
                if (ok) return true
                try { f.delete() } catch (_: Throwable) { }
                cur = cur.prev
            }
            return false
        }
        // A table that goes on over the next page(s) ("Table 8.1 (continued)") is cut there too and follows its first part.
        val continuations = HashMap<Pair<String, String>, List<java.io.File>>()
        for ((key, cut) in cuts) {
            val (kind, label) = key
            val f = java.io.File(outDir, tag + "_" + kind + "_" + label.filter { it.isLetterOrDigit() } + ".jpg")
            val toWrite = if (kind == "table") {
                try { fitTable(doc, docUri, cut, label, pageBitmaps) } catch (e: CancellationException) { throw e } catch (_: Throwable) { cut }
            } else cut
            if (!writeChecked(toWrite, f, kind)) continue
            files[key] = f
            if (kind != "table") continue
            val more = ArrayList<java.io.File>()
            var expected = cut.page + 1
            for (pg in order) {
                if (pg != expected) continue
                val b = (try { tableBounds(doc, docUri, pg, label, pageBitmaps)?.first } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }) ?: break
                val cf = java.io.File(outDir, tag + "_table_" + label.filter { it.isLetterOrDigit() } + "_c" + (more.size + 1) + ".jpg")
                if (!writeChecked(LocalCut(pg, b, false, "layout"), cf, "table")) break
                more += cf
                expected++
            }
            if (more.isNotEmpty()) continuations[key] = more
        }
        for (b in pageBitmaps.values) { try { b.recycle() } catch (_: Throwable) { } }
        // Each marker is cut out of its line; the picture goes on its own line right after that line.
        // If the prose already names the figure ("شکل 5.16" / "Figure 5.16"), do NOT append a second reference.
        val out = StringBuilder()
        val prose = FigureCrop.digits(rx.replace(deduplicated, ""))
        for (line in deduplicated.split("\n")) {
            val found = rx.findAll(line).toList()
            if (found.isEmpty()) { out.append(line).append('\n'); continue }
            var rest = rx.replace(line, "").replace(Regex("[ \\t]{2,}"), " ").trimEnd()
            val images = StringBuilder()
            val mentions = ArrayList<String>()
            for (m in found) {
                val kind = m.groupValues[1]
                val label = m.groupValues[2].trim()
                val f = files.remove(kind to label) // each one once
                val already = when (kind) {
                    "figure" -> label in FigureRefs.mentioned(prose)
                    "equation" -> true // the text names it by number; nothing to add
                    else -> figureMention(FigureCrop.digits(label), "table").containsMatchIn(prose)
                }
                if (!already) mentions += word(kind) + " " + label
                if (f != null) images.append("[[img:").append(f.absolutePath).append('|').append(word(kind)).append(' ').append(label).append("]]\n")
                if (f != null) continuations[kind to label]?.forEach { c ->
                    images.append("[[img:").append(c.absolutePath).append('|').append(word(kind)).append(' ').append(label)
                        .append(if (fa) " (ادامه)" else " (continued)").append("]]\n")
                }
            }
            if (mentions.isNotEmpty()) {
                val ref = "(" + mentions.joinToString("، ") + ")"
                rest = if (rest.isBlank()) ref else "$rest $ref"
            }
            if (rest.isNotBlank()) out.append(rest).append('\n')
            out.append(images)
        }
        out.toString().trimEnd('\n')
    }

    /** Puts one [[figure:]] marker after the first text of a summary that refers to each figure (see [FigureRefs]). */
    fun placeFigureMarkers(markdown: String): String = FigureRefs.place(markdown)

    /**
     * A handout is a long background job: when every model is only busy (503) or rate limited for a moment, wait and
     * ask again instead of throwing the whole job away.
     */
    private suspend fun runPatient(
        req: AiRequest, preferred: String, stream: ((String) -> Unit)?, onProgress: (String) -> Unit,
    ): AiRouter.Outcome {
        var outcome = router.run(Capability.TEXT, req, preferred, null, stream)
        for (waitSec in listOf(35L, 60L)) {
            val failed = outcome as? AiRouter.Outcome.Failed ?: break
            val soon = failed.retryAtMs?.let { it - System.currentTimeMillis() <= 90_000L } ?: false
            val temporary = when (failed.reason) {
                AiRouter.Reason.ALL_COOLING_DOWN -> soon
                AiRouter.Reason.ALL_FAILED -> ": SERVER" in failed.detail || ": RATE_LIMIT" in failed.detail
                else -> false
            }
            if (!temporary) break
            onProgress(tr("مدل‌ها شلوغ‌اند؛ $waitSec ثانیه صبر و تلاش دوباره…", "Models are busy; waiting $waitSec s, then retrying…"))
            kotlinx.coroutines.delay(waitSec * 1000)
            outcome = router.run(Capability.TEXT, req, preferred, null, stream)
        }
        return outcome
    }

    suspend fun summarizeRange(
        doc: PdfDocument, docUri: String, from: Int, to: Int, s: ReadingSettings, force: Boolean,
        onProgress: (String) -> Unit, onPartial: ((String) -> Unit)?,
    ): PT {
        val key = sha256(
            // v11: text tables → Markdown; schematic tables / figures → crops; missing markers filled in.
            "v14|handout|$docUri${app.pdfreader.data.DocPurge.tag(docUri)}|$from|$to|${s.handoutLanguage}|${s.handoutDetail}|${s.targetLanguage}|${s.profile.name}|lay2${if (s.aiLayoutAssist) s.layoutQualityThreshold else 0}|" +
                (if (s.profile == ReadingProfile.CUSTOM) s.customInstruction else "")
        )
        if (!force) dao.cached(key)?.let { return PT.Ok(it.text, it.model, true) }
        val n = to - from + 1
        val pageTexts = mutableListOf<Pair<Int, String>>() // pageIndex to text
        for (p in from..to) {
            onProgress(tr("در حال خواندن صفحه ${p + 1} (${p - from + 1} از $n)…", "Reading page ${p + 1} (${p - from + 1} of $n)…"))
            when (val ex = extract(doc, docUri, p, s)) {
                is PT.Fail -> return PT.Fail(tr("صفحه ${p + 1}: ", "Page ${p + 1}: ") + ex.message)
                PT.NoText -> {}
                is PT.Ok -> pageTexts += (p to "[Page ${p + 1}]\n${ex.text}")
            }
        }
        if (pageTexts.isEmpty()) return PT.NoText

        // The pages are split into small groups (about 3 pages) that are summarized in order and then JOINED, not merged
        // again by the model: a final "merge" call is what used to shrink the handout to 2-3 pages. Every finished group
        // is cached, so a retry after a failure only repeats the missing groups.
        val groups = mutableListOf<List<Pair<Int, String>>>()
        var cur = mutableListOf<Pair<Int, String>>()
        var curChars = 0
        for (pt in pageTexts) {
            if (cur.isNotEmpty() && (curChars + pt.second.length > HANDOUT_GROUP_CHARS || cur.size >= HANDOUT_GROUP_PAGES)) {
                groups.add(cur)
                cur = mutableListOf()
                curChars = 0
            }
            cur.add(pt)
            curChars += pt.second.length
        }
        if (cur.isNotEmpty()) groups.add(cur)

        val custom = if (s.profile == ReadingProfile.CUSTOM) s.customInstruction else ""
        val bodies = mutableListOf<String>()
        var usedModel = ""
        // The parts are written at the same time, roughly one per free key, and joined in page order.
        // With one key this stays sequential, exactly as before.
        val width = router.parallelism()
        val parts = arrayOfNulls<String>(groups.size)
        val failed = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val slotsFree = Semaphore(width)
        fun finished(i: Int, text: String) = synchronized(parts) {
            parts[i] = text
            val prefix = parts.takeWhile { it != null }
            // A later part finishing first must not blank what is already shown.
            if (prefix.isNotEmpty()) onPartial?.invoke(prefix.joinToString("\n\n"))
            Unit
        }
        coroutineScope {
            groups.mapIndexed { i, g ->
                async {
                    slotsFree.withPermit {
                        if (failed.get() != null) return@withPermit
                        val pStart = g.first().first + 1
                        val pEnd = g.last().first + 1
                        onProgress(tr("جزوهٔ بخش ${i + 1} از ${groups.size} (صفحات $pStart تا $pEnd)…", "Handout part ${i + 1} of ${groups.size} (pages $pStart to $pEnd)…"))
                        val groupText = g.joinToString("\n\n") { it.second }
                        val groupKey = sha256(
                            "v6|hgroup|${s.handoutLanguage}|${s.targetLanguage}|${s.handoutDetail}|${s.profile.name}|$custom|" +
                                "$i/${groups.size}|${from}-${to}|${sha256(groupText)}"
                        )
                        val cachedGroup = if (force) null else dao.cached(groupKey)
                        if (cachedGroup != null && cachedGroup.text.isNotBlank()) {
                            if (cachedGroup.model.isNotBlank()) usedModel = cachedGroup.model
                            finished(i, cachedGroup.text)
                            return@withPermit
                        }
                        // While parts run in parallel only the first is shown as it is written; the rest
                        // appear in page order when done. Sequentially (one key) every part streams, as before.
                        val prefix = synchronized(parts) { parts.takeWhile { it != null }.joinToString("\n\n") }
                        val stream: ((String) -> Unit)? = if (width > 1 && i > 0) null else onPartial?.let { cb ->
                            val fn: (String) -> Unit = { p -> cb(if (prefix.isEmpty()) p else prefix + "\n\n" + p) }
                            fn
                        }
                        val req = Prompts.buildHandoutChunk(s, from, to, g.first().first, g.last().first, groupText, i, groups.size)
                        when (val o = runPatient(req, s.preferredModel, stream, onProgress)) {
                            is AiRouter.Outcome.Ok -> {
                                usedModel = o.model
                                finished(i, o.text.trim())
                                dao.upsertCache(CacheEntity(groupKey, o.text.trim(), o.model, System.currentTimeMillis()))
                            }
                            is AiRouter.Outcome.Failed -> failed.compareAndSet(null, describe(o))
                        }
                    }
                }
            }.awaitAll()
        }
        failed.get()?.let { return PT.Fail(it) }
        parts.forEach { it?.let(bodies::add) }

        val bodyText = app.pdfreader.data.MarkdownTables.mergeSplitTables(bodies.joinToString("\n\n"))
        onProgress(tr("در حال ساخت چکیده، اصطلاحات و سؤالات مرور…", "Writing the abstract, key terms and review questions…"))
        // Overview, terms and questions are a bonus: if this call fails, the handout is still delivered.
        val extras = when (val o = runPatient(
            Prompts.buildHandoutExtras(s, from, to, bodyText.take(60_000)), s.preferredModel, null, onProgress,
        )) {
            is AiRouter.Outcome.Ok -> o.text
            is AiRouter.Outcome.Failed -> null
        }
        val finalText = Prompts.assembleHandout(s, bodyText, extras)
        onPartial?.invoke(finalText)
        val result: PT = PT.Ok(finalText, usedModel)
        // A handout without its overview/questions is not cached as final, so the next run can complete it.
        if (result is PT.Ok && extras != null) dao.upsertCache(CacheEntity(key, result.text, result.model, System.currentTimeMillis()))
        return result
    }

    /**
     * Translates pages [from]..[to] one after the other (each page is translated as a whole, reusing the page cache) and
     * joins them into one Markdown document. The figures of every page are cut out of the book and put next to the
     * paragraph that mentions them; a table is cut out too unless the translation already rebuilt it as a table.
     * A finished page is cached, so a retry after a failure only repeats the missing pages.
     */
    suspend fun translateRange(
        doc: PdfDocument, docUri: String, from: Int, to: Int, s: ReadingSettings, force: Boolean,
        figDir: java.io.File, tag: String,
        onProgress: (String) -> Unit,
    ): PT {
        val n = to - from + 1
        val rtl = s.targetLanguage in RTL_LANGS
        val md = StringBuilder()
        var model = ""
        var anyText = false
        fun digits(t: String): String = buildString(t.length) {
            for (c in t) append(
                when (c.code) {
                    in 0x0660..0x0669 -> '0' + (c.code - 0x0660)
                    in 0x06F0..0x06F9 -> '0' + (c.code - 0x06F0)
                    else -> c
                }
            )
        }
        // Phase 1 (sequential, local): cache hits and text extraction of every page.
        class Slot(val page: Int, var translated: String = "", var extracted: String? = null)
        val slots = ArrayList<Slot>()
        for (p in from..to) {
            onProgress(tr("در حال خواندن صفحه ${p + 1} (${p - from + 1} از $n)…", "Reading page ${p + 1} (${p - from + 1} of $n)…"))
            val slot = Slot(p)
            val hit = if (force) null else cached(AiTask.TRANSLATE, docUri, p, s)
            if (hit != null) {
                slot.translated = hit.text
                if (hit.model.isNotBlank()) model = hit.model
            } else {
                when (val ex = extract(doc, docUri, p, s, force, true)) {
                    is PT.Fail -> return PT.Fail(tr("صفحه ${p + 1}: ", "Page ${p + 1}: ") + ex.message)
                    PT.NoText -> {}
                    is PT.Ok -> slot.extracted = ex.text
                }
            }
            slots += slot
        }
        // Phase 1b: a sentence that runs over a page break is made whole (the open start of the next page moves to
        // this page, and is removed from that page), so each page is translated as complete sentences.
        val flowBases = HashMap<Int, String?>()
        for (sl in slots) sl.extracted?.let { flowBases[sl.page] = app.pdfreader.data.PageLayoutFix.floatEdges(TextQuality.stripPageFurniture(TextQuality.stripChannelHandles(it))) }
        suspend fun flowOf(p: Int): String? =
            if (flowBases.containsKey(p)) flowBases[p] else flowBase(doc, docUri, p, s, true)?.let { app.pdfreader.data.PageLayoutFix.floatEdges(it) }.also { flowBases[p] = it }
        for (sl in slots) {
            val ex = sl.extracted ?: continue
            val joined = joinAcrossPages(flowBases[sl.page] ?: ex, { flowOf(sl.page - 1) }, { flowOf(sl.page + 1) })
            if (joined.isNotBlank()) sl.extracted = joined
        }
        // Phase 2: the AI calls run a few at a time (the router handles cooldowns / key rotation), results stay in page order.
        val pending = slots.filter { it.extracted != null }
        if (pending.isNotEmpty()) {
            var done = 0
            val gate = Semaphore(router.parallelism().coerceAtLeast(3))
            val failure = java.util.concurrent.atomic.AtomicReference<String?>(null)
            onProgress(tr("در حال ترجمهٔ ${pending.size} صفحه…", "Translating ${pending.size} pages…"))
            coroutineScope {
                pending.map { slot ->
                    async {
                        gate.withPermit {
                            if (failure.get() != null) return@withPermit
                            when (val r = process(AiTask.TRANSLATE, docUri, slot.page, s, slot.extracted!!, force)) {
                                is PT.Fail -> failure.compareAndSet(null, tr("صفحه ${slot.page + 1}: ", "Page ${slot.page + 1}: ") + r.message)
                                PT.NoText -> {}
                                is PT.Ok -> {
                                    slot.translated = r.text
                                    if (r.model.isNotBlank()) model = r.model
                                }
                            }
                            done++
                            onProgress(tr("ترجمه شد: $done از ${pending.size} صفحه…", "Translated: $done of ${pending.size} pages…"))
                        }
                    }
                }.awaitAll()
            }
            failure.get()?.let { return PT.Fail(it) }
        }

        // Phase 3: pictures and rebuilt tables go right after the first paragraph (of any page of the range) that names
        // them ("Figure 8.1" never finds "Table 8.1"); one that no text names stays where it stands on its page.
        val translateBitmaps = HashMap<Int, android.graphics.Bitmap>()
        class Placement(val page: Int, val kind: String, val label: String, val block: String?, val frac: Float? = null)
        val placements = ArrayList<Placement>()
        val pageParts = ArrayList<String>()
        val pageLines = ArrayList<MutableList<String>>()
        val pageOf = ArrayList<Int>()
        val figureMarker = Regex("\\[\\[figure:\\s*([^\\]\\n]{1,20}?)\\s*]]", RegexOption.IGNORE_CASE)
        val pipeRow = { l: String -> l.trimStart().startsWith("|") }
        val tableName = Regex("(?i)(?:جدول|table|tab\\.?)\\s*(\\d+(?:[.\\-–]\\d+)*)")
        for (slot in slots) {
            val p = slot.page
            val body = slot.translated.trim()
            if (body.isNotEmpty()) anyText = true
            val caps = try { engine.captionLabels(docUri, p) } catch (e: Exception) { emptyList() }
            // A table with drawings in the book is shown as the book's picture instead of a rebuilt Markdown table.
            val swapped = try {
                swapGraphicTables(doc, docUri, body, listOf(p), translateBitmaps)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                body
            }
            // Figure markers the model wrote are taken out: where they go is decided below, by the text.
            val lines = ArrayList<String>()
            for (raw in swapped.split("\n")) {
                val found = figureMarker.findAll(raw).map { FigureRefs.label(it.groupValues[1]) }.toList()
                if (found.isEmpty()) { lines.add(raw); continue }
                found.forEach { placements += Placement(p, "figure", it, null) }
                val rest = figureMarker.replace(raw, "").trimEnd()
                if (rest.isNotBlank()) lines.add(rest)
            }
            for (eq in FigureRefs.mentionedEquations(swapped)) {
                val at = lines.indexOfFirst { eq in FigureRefs.mentionedEquations(it) && !it.trimStart().startsWith("|") }
                if (at < 0) continue
                var idx = at
                while (idx + 1 < lines.size && lines[idx + 1].isNotBlank()) idx++
                lines.add(idx + 1, "")
                lines.add(idx + 2, "[[equation: $eq]]")
            }
            // Tables that the translation already has (as Markdown, or as a marker for a drawn table).
            val covered = HashSet<String>()
            val blocks = ArrayList<IntRange>()
            run {
                var i = 0
                while (i < lines.size) {
                    if (!pipeRow(lines[i])) { i++; continue }
                    var j = i
                    while (j + 1 < lines.size && pipeRow(lines[j + 1])) j++
                    var label: String? = null
                    var k = i - 1
                    var seen = 0
                    while (k >= 0 && seen < 3) {
                        if (lines[k].isNotBlank()) {
                            val m = tableName.find(digits(lines[k].trim().trimStart('*', '#', ' ')))
                            if (m != null && m.range.first <= 2) { label = FigureRefs.label(m.groupValues[1]); break }
                            seen++
                        }
                        k--
                    }
                    if (label != null) covered += label else blocks += i..j
                    i = j + 1
                }
            }
            for (l in lines) Regex("^\\[\\[table:\\s*([^\\]]+?)\\s*]]$").find(l.trim())?.let { covered += FigureRefs.label(it.groupValues[1]) }
            // Every table of the book is cut out whole and put in the text; no rebuilt text table stays next to it.
            val uncovered = ArrayList<String>()
            for ((kind, label) in caps) {
                if (kind == "figure") {
                    if (placements.none { it.kind == "figure" && it.label == label }) placements += Placement(p, "figure", label, null)
                } else if (label !in covered && label !in uncovered) uncovered += label
            }
            // A Markdown table the model wrote without a caption of its own becomes the picture of the next missing table.
            val swaps = ArrayList<Pair<IntRange, String>>()
            for ((n, label) in uncovered.withIndex()) {
                if (n < blocks.size) swaps += blocks[n] to label else placements += Placement(p, "table", label, null)
            }
            for ((range, label) in swaps.sortedByDescending { it.first.first }) {
                for (k in range.last downTo range.first) lines.removeAt(k)
                lines.add(range.first, "[[table: $label]]")
            }
            // Numbered equations that no text names are still cut out, at their place on the page.
            val mentionedEq = FigureRefs.mentionedEquations(swapped).toSet()
            val eqs = try { equationNumbersOn(doc, docUri, p, translateBitmaps) } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
            for ((label, frac) in eqs) if (label !in mentionedEq) placements += Placement(p, "equation", label, null, frac)
            pageLines += lines
            pageOf += p
        }
        run {
            class Ins(val at: Int, val seq: Int, val text: String)
            val inserts = HashMap<Int, MutableList<Ins>>()
            var seq = 0
            fun mentionRx(kind: String, label: String) =
                if (kind == "equation") Regex("(?i)(?:\\bequations?|\\beq\\.?|معادله|رابطه|فرمول)(?:\\u200c?ها(?:ی)?)?\\s*[(（]?\\s*" + Regex.escape(label) + "\\s*[)）]?(?!\\d|\\.\\d)")
                else figureMention(label, kind)
            val doneKeys = HashSet<String>()
            for (pl in placements) {
                if (!doneKeys.add(pl.kind + ":" + pl.label)) continue
                val rx = mentionRx(pl.kind, pl.label)
                var pi = -1
                var li = -1
                val captionLine = Regex("^[\\s*«(]*(?:شکل|جدول|Figure|Table)\\s*\\d+(?:[.\\-–]\\d+)*[^.!?؟]{0,90}\\.?[\\s*»)]*$")
                val headingLine = Regex("^\\s*(#.*|\\*\\*[^*]+\\*\\*\\s*:?\\s*)$")
                // "Figure 11.2 shows …" is a body sentence naming the picture, not its caption.
                val captionVerb = Regex("(?i)\\b(is|are|shows?|lists?|presents?|gives?)\\b|نشان|بیان می|است(?![\\u0600-\\u06FF])")
                search@ for (a2 in pageLines.indices) {
                    for ((i, l) in pageLines[a2].withIndex()) {
                        if (pipeRow(l) || l.trim().startsWith("[[") || headingLine.matches(l) || (captionLine.matches(digits(l.trim())) && !captionVerb.containsMatchIn(l))) continue
                        if (rx.containsMatchIn(digits(l))) { pi = a2; li = i; break@search }
                    }
                }
                if (pi < 0) {
                    // No text names it: it stays at its height on its own page.
                    pi = pageOf.indexOf(pl.page)
                    if (pi < 0) continue
                    val lines = pageLines[pi]
                    val frac = pl.frac ?: (try {
                        val lay = layoutOf(doc, docUri, pl.page, translateBitmaps)
                        val bx = if (pl.kind == "table") lay?.tables?.get(pl.label) else lay?.figures?.get(pl.label)
                        val ph = translateBitmaps[pl.page]?.height
                        if (bx != null && ph != null) bx[3].toFloat() / ph else null
                    } catch (e: CancellationException) { throw e } catch (_: Throwable) { null })
                        ?: (try { engine.figureRegionEx(docUri, pl.page, pl.label, pl.kind)?.rect?.b } catch (_: Exception) { null }) ?: 1f
                    val total = lines.sumOf { it.length + 1 }.coerceAtLeast(1)
                    var acc = 0
                    li = lines.lastIndex
                    for ((i, l) in lines.withIndex()) {
                        acc += l.length + 1
                        if (acc.toFloat() / total >= frac) { li = i; break }
                    }
                }
                val lines = pageLines[pi]
                if (li < 0) li = lines.lastIndex
                while (li >= 0 && li + 1 < lines.size && (lines[li + 1].isNotBlank() || pipeRow(lines[li + 1]))) li++
                val text = pl.block?.let { "\n" + it + "\n" } ?: "\n[[" + pl.kind + ": " + pl.label + "]]"
                inserts.getOrPut(pi) { mutableListOf() }.add(Ins(li, seq++, text))
            }
            for ((pi, list) in inserts) {
                val lines = pageLines[pi]
                for (ins in list.sortedWith(compareByDescending<Ins> { it.at }.thenByDescending { it.seq })) {
                    lines.addAll((ins.at + 1).coerceIn(0, lines.size), ins.text.split("\n"))
                }
            }
        }
        for (lines in pageLines) {
            val pageMd = lines.joinToString("\n").trim()
            if (pageMd.isNotEmpty()) pageParts += pageMd
        }
        for (b in translateBitmaps.values) { try { b.recycle() } catch (_: Throwable) { } }
        // A sentence that runs over a page break is glued back together; everything else is separated by a blank line.
        val enders = ".!?؟:؛۔…)»\"\u201D]"
        for (part in pageParts) {
            if (md.isEmpty()) { md.append(part); continue }
            // A table that goes on over the page break is one table (its repeated header row is dropped).
            val continued = app.pdfreader.data.MarkdownTables.continueTable(md.toString(), part)
            if (continued != null) { md.setLength(0); md.append(continued); continue }
            val prevLast = md.toString().trimEnd().lines().lastOrNull().orEmpty().trim()
            val firstLine = part.lines().firstOrNull().orEmpty().trim()
            val prevOpen = prevLast.isNotEmpty() && prevLast.last() !in enders &&
                !prevLast.startsWith("|") && !prevLast.startsWith("#") && !prevLast.startsWith("[[") &&
                !prevLast.startsWith("- ") && !prevLast.startsWith("* ")
            val nextPlain = firstLine.isNotEmpty() && !Regex("^(#|\\||\\[\\[|[-*•] |\\d+[.)] )").containsMatchIn(firstLine)
            if (prevOpen && nextPlain) {
                // remove the trailing blank space of md and continue the same paragraph
                val t = md.toString().trimEnd()
                md.setLength(0); md.append(t).append(' ').append(part)
            } else md.append("\n\n").append(part)
        }
        if (!anyText && !md.contains("[[")) return PT.NoText
        onProgress(tr("در حال برش شکل‌ها از کتاب…", "Cutting the figures out of the book…"))
        val withFigures = try {
            resolveFigures(doc, docUri, from, to, md.toString(), figDir, tag, settings = s, onProgress = onProgress)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            md.toString()
        }
        return PT.Ok(withFigures, model)
    }

    fun describe(f: AiRouter.Outcome.Failed, isFa: Boolean = true): String {
        fun humanizeDetail(raw: String): String {
            val d = raw
            return when {
                d.contains("location is not supported", ignoreCase = true) ->
                    if (isFa) "گوگل در این موقعیت شبکه، Gemini API را قبول نمی‌کند (User location is not supported). VPN را روشن کنید؛ ترجمهٔ Google Translate از مسیر دیگری می‌رود و به همین دلیل ممکن است کار کند."
                    else "Google rejects Gemini API calls from this network location. Turn on a VPN; Google Translate uses a different endpoint, so it can still work."
                d.contains("RECITATION", ignoreCase = true) ->
                    if (isFa) "محتوای صفحه به‌عنوان متن دارای حق‌نشر شناسایی شد. دوباره تلاش کنید؛ پاسخ بدون نقل‌قول مستقیم از کتاب خواهد بود."
                    else "The page text triggered a copyright/recitation filter. Retry — the answer will paraphrase instead of quoting the book."
                // Only a real daily-quota answer says "daily". Every Gemini 429 (also the per-minute one) contains
                // RESOURCE_EXHAUSTED, which used to be shown as "daily quota finished" even when a minute's wait was enough.
                d.contains("limit=0") ->
                    if (isFa) "گوگل گزارش کرده سهمیهٔ رایگان این مدل برای کلید(ها) «صفر» است؛ یعنی تمام نشده، از اول اجازه‌ی استفاده ندارد. برای این مدل باید Billing فعال باشد؛ در تنظیمات مدل صوتی دیگری انتخاب کنید یا صدای Edge را بزنید."
                    else "Google reports a free-tier quota of ZERO for this model on the key(s): it is not used up, it was never allowed. This model needs billing; pick another voice model in Settings or use the Edge voice."
                d.contains("DAILY_QUOTA", ignoreCase = true) ->
                    if (isFa) "سهمیهٔ روزانهٔ این مدل برای کلید(ها) تمام شده است (مدل‌های صوتی در طرح رایگان سهمیهٔ بسیار کمی دارند). کلید دیگری اضافه کنید، مدل صوتی دیگری انتخاب کنید یا بعد از نیمه‌شب وقت اقیانوس آرام (حدود ۱۰:۳۰ تا ۱۱:۳۰ صبح به وقت ایران) دوباره تلاش کنید."
                    else "The daily quota of this model is used up on the key(s) (TTS models have a very small free quota). Add another key, pick another voice model, or try again after midnight Pacific time."
                d.contains("RATE_LIMIT", ignoreCase = true) || d.contains("429") || d.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ->
                    if (isFa) "محدودیت تعداد درخواست در دقیقه (429). چند ثانیه صبر کنید و دوباره بزنید؛ سهمیهٔ روزانه هنوز تمام نشده است."
                    else "Per-minute rate limit (429). Wait a few seconds and retry; the daily quota is not used up."
                d.contains(": SERVER") ->
                    if (isFa) "سرور Gemini فعلاً شلوغ است یا خطا می‌دهد (مثلاً 503). مشکل از اینترنت یا سهمیهٔ شما نیست؛ چند دقیقه بعد دوباره تلاش کنید."
                    else "Gemini servers are busy or failing (e.g. 503). This is not your connection or quota; retry in a few minutes."
                d.contains("MODEL_UNAVAILABLE", ignoreCase = true) || d.contains("\"code\": 404") ->
                    if (isFa) "برخی مدل‌ها در این کلید در دسترس نیستند؛ مدل‌های دیگر را هم امتحان کردیم."
                    else "Some models are unavailable on this key; other models were also tried."
                d.contains("429") ->
                    if (isFa) "محدودیت نرخ درخواست (429). کمی صبر کنید و دوباره بزنید."
                    else "Rate limited (429). Wait a moment and retry."
                d.contains("timeout", ignoreCase = true) || d.contains("socket", ignoreCase = true) || d.contains("connection closed", ignoreCase = true) ->
                    if (isFa)
                        "اتصال به سرور Gemini برقرار نشد (timeout / قطع ارتباط).\n" +
                        "اگر در ایران هستید معمولاً نیاز به VPN دارید. VPN را روشن کنید و دوباره تلاش کنید.\n" +
                        "کلید API احتمالاً سالم است؛ مشکل از شبکه است نه اتمام سهمیه."
                    else
                        "Could not reach Gemini servers (timeout / connection closed).\n" +
                        "If Google APIs are blocked on your network, turn on a VPN and retry.\n" +
                        "This is usually a network issue, not an exhausted API key."
                else -> d.lines().take(6).joinToString("\n").take(400)
            }
        }
        return when (f.reason) {
            AiRouter.Reason.NOT_CONFIGURED ->
                if (isFa) "هیچ کلید معتبری تنظیم نشده است. از تنظیمات، کلید Gemini را اضافه کنید."
                else "No valid API key configured. Add a Gemini key in Settings."
            AiRouter.Reason.ALL_COOLING_DOWN -> {
                val sec = ((f.retryAtMs ?: 0L) - System.currentTimeMillis()).coerceAtLeast(0L) / 1000
                if (sec > 0) {
                    if (isFa) "محدودیت موقت اعمال شده است (حدود ${waitText(sec, true)}). برای ارسال مجدد دکمهٔ تلاش دوباره را بزنید."
                    else "Temporary limit applied (about ${waitText(sec, false)}). Tap Retry to send again."
                } else {
                    if (isFa) "سرویس آماده است. دکمهٔ تلاش دوباره را بزنید."
                    else "Service is ready. Tap Retry."
                }
            }
            AiRouter.Reason.NETWORK ->
                (if (isFa) "ارتباط با Gemini برقرار نشد (اینترنت، VPN یا مسدود بودن دسترسی)."
                else "Could not connect to Gemini (internet, VPN or blocked access).") +
                    f.detail.lines().filter { it.isNotBlank() }.takeLast(3).let { lines ->
                        if (lines.isEmpty()) "" else "\n\n" + (if (isFa) "جزئیات فنی:\n" else "Technical details:\n") +
                            lines.joinToString("\n") { it.take(150) }
                    }
            AiRouter.Reason.TIMEOUT ->
                if (isFa) "پاسخ سرویس بیش از حد طول کشید. مدل‌های دیگر را امتحان کنید."
                else "The service timed out. Try other models."
            AiRouter.Reason.CANCELLED ->
                if (isFa) "عملیات توسط کاربر لغو شد."
                else "Cancelled by user."
            AiRouter.Reason.ALL_FAILED ->
                (if (isFa) "درخواست روی همه‌ی کلیدها و مدل‌ها ناموفق بود.\n" else "Request failed on all keys and models.\n") +
                    humanizeDetail(f.detail) +
                    // What Google really answered, per key/model, so the cause can be read instead of guessed.
                    f.detail.lines().filter { it.isNotBlank() }.take(4).let { lines ->
                        if (lines.isEmpty()) "" else "\n\n" + (if (isFa) "جزئیات فنی:\n" else "Technical details:\n") +
                            lines.joinToString("\n") { it.take(150) }
                    }
        }
    }

    private fun waitText(seconds: Long, isFa: Boolean): String = when {
        seconds < 90 -> if (isFa) "$seconds ثانیه" else "$seconds s"
        seconds < 5400 -> if (isFa) "${seconds / 60} دقیقه" else "${seconds / 60} min"
        else -> if (isFa) "${seconds / 3600} ساعت" else "${seconds / 3600} h"
    }
}

private val FIGURE_REF = Regex("[ \\t]*\\[\\[(figure|table|equation):\\s*([^\\]\\n]{1,20}?)\\s*]]")
private val IMG_LINE = Regex("(?m)^[ \\t]*\\[\\[img:[^\\n]*?]][ \\t]*\\n?")

/** The handout text as shown on screen: picture lines removed, a marker turned into "(شکل X)" / "(جدول X)". */
fun stripFigureMarkers(text: String): String {
    val fa = text.any { it.code in 0x0600..0x06FF }
    return FIGURE_REF.replace(IMG_LINE.replace(text, "")) { m ->
        val w = when (m.groupValues[1]) {
            "table" -> if (fa) "جدول" else "Table"
            "equation" -> if (fa) "رابطه" else "Equation"
            else -> if (fa) "شکل" else "Figure"
        }
        val ref = "($w ${m.groupValues[2].trim()})"
        if (m.range.first == 0 || text[m.range.first - 1] == '\n') ref else " $ref"
    }.lines().joinToString("\n") { it.trimEnd() }
}
