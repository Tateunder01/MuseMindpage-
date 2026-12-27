package app.pdfreader.tts

import app.pdfreader.ui.TextPick

import android.content.Context
import android.graphics.RectF
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A rectangle in page coordinates normalized to 0..1, origin at the top-left corner. */
class NRect(val l: Float, val t: Float, val r: Float, val b: Float)

/**
 * A figure's vertical extent plus the horizontal anchors of its caption row: where this caption starts and where the
 * previous / next caption of the same row start (null when the figure stands alone in its row). The exact left and right
 * edge is decided later from the rendered pixels, because a caption position says little about the picture's width.
 */
class FigureRegion(val rect: NRect, val ownLeft: Float?, val prevLeft: Float?, val nextLeft: Float?)

/** The text layer of one page: the text, and the box of every character (null for characters without a box). */
class PageChars(val text: String, val boxes: Array<NRect?>)

/** A paragraph (or table cell) found from the page geometry: its text and its bounding box. */
class TextBlock(
    val text: String,
    val rect: NRect,
    /** Number of geometrically aligned text lines in this block. */
    val lineCount: Int = 1,
    /** Number of words assembled from positioned PDF characters. */
    val wordCount: Int = text.trim().split(Regex("\\s+")).count { it.isNotBlank() },
)

/** Where every spoken sentence sits on the page: its line rectangles and its character range in the page text. */
class SentenceMap(val rects: List<List<NRect>>, val ranges: List<IntRange?>)

/**
 * Finds where spoken sentences sit on the PDF page, using the real text layer through PDFium.
 *
 * The PDFium wrapper is called by reflection on purpose: if a method is named differently in some version,
 * highlighting simply switches off (the reason is kept in [lastError]) and nothing else in the app is affected.
 * Scanned PDFs have no text layer, so there is nothing to highlight there.
 */
class PdfiumTextEngine(private val context: Context) {
    private val lock = Any()
    private var core: Any? = null
    private var coreFailed = false
    private var openUri: String? = null
    private var openDoc: Any? = null
    private var openPfd: ParcelFileDescriptor? = null

    @Volatile var lastError: String? = null
        private set

    /** One list of rectangles per sentence (empty when that sentence was not found), or null if unavailable. */
    suspend fun mapSentences(uri: String, pageIndex: Int, sentences: List<String>): SentenceMap? =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                try {
                    lastError = null
                    mapLocked(uri, pageIndex, sentences)
                } catch (e: Throwable) {
                    lastError = (e.cause ?: e).let { it.javaClass.simpleName + ": " + (it.message ?: "") }.take(140)
                    null
                }
            }
        }

    /** Boxes (0..1 of the page) of every character of the text layer; null when the layer cannot be read. */
    suspend fun charBoxes(uri: String, pageIndex: Int): List<NRect>? =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                try { charsCachedLocked(uri, pageIndex)?.boxes?.filterNotNull() } catch (e: Throwable) { null }
            }
        }

    /** Only the text of the page's text layer (fast, no positions); null when the layer cannot be read. */
    suspend fun pageText(uri: String, pageIndex: Int): String? =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                try {
                    val raw = textLocked(uri, pageIndex)
                    // PDFium's own text order is wrong on Persian lines that contain English: it swaps the Latin words
                    // ("legend sheets" -> "sheets legend") and puts an English phrase before the Persian words that
                    // precede it. Where the page has character boxes the text is rebuilt from the real positions instead.
                    if (raw != null && mixesScripts(raw)) geometryPlainLocked(uri, pageIndex, raw) ?: raw else raw
                } catch (e: Throwable) {
                    lastError = (e.cause ?: e).let { it.javaClass.simpleName + ": " + (it.message ?: "") }.take(140)
                    null
                }
            }
        }

    private fun asciiDigits(t: String): String = buildString(t.length) {
        for (c in t) append(
            when (c.code) {
                in 0x0660..0x0669 -> ('0' + (c.code - 0x0660))
                in 0x06F0..0x06F9 -> ('0' + (c.code - 0x06F0))
                else -> c
            }
        )
    }

    /**
     * Where the illustration whose caption starts with "Figure <label>" sits on this page, as a normalized box
     * (the caption is included). The picture is assumed to lie between the paragraph above and its caption; when
     * several captions stand side by side in one row (Figure 6.54 | 6.55 | 6.56) only this caption's column is cut.
     * Returns null when the page has no such caption or the layout looks unsafe (scan without text layer, tiny area).
     */
    suspend fun figureRegion(uri: String, pageIndex: Int, label: String, kind: String = "figure"): NRect? =
        figureRegionEx(uri, pageIndex, label, kind)?.rect

    suspend fun figureRegionEx(uri: String, pageIndex: Int, label: String, kind: String = "figure"): FigureRegion? =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                try {
                    val pc = charsCachedLocked(uri, pageIndex) ?: return@synchronized null
                    val want = asciiDigits(label).trim()
                    if (want.isEmpty()) return@synchronized null
                    val text = asciiDigits(pc.text) // same length as pc.text
                    val isTable = kind == "table"
                    val words = if (isTable) "table|tab\\.?|جدول" else "figure|fig\\.?|شکل"
                    val wantRx = Regex("(?i)(?:$words)\\s*" + Regex.escape(want) + "(?!\\d|\\.\\d)")
                    val anyRx = Regex("(?i)(?:figure|fig\\.?|table|tab\\.?|شکل|جدول)\\s*\\d+(?:\\.\\d+)*")
                    // Most pages do not contain this caption: leave before the (slow) block analysis.
                    if (!wantRx.containsMatchIn(text)) return@synchronized null
                    val blocks = buildBlocks(pc)
                    if (blocks.isEmpty()) return@synchronized null

                    fun box(i: Int): NRect? = pc.boxes.getOrNull(i)
                    fun cy(r: NRect) = (r.t + r.b) / 2f
                    /** A caption is a figure label that lies inside a short block; body text mentions sit in long paragraphs. */
                    fun ownerOf(i: Int): TextBlock? {
                        val r = box(i) ?: return null
                        val x = (r.l + r.r) / 2f
                        val y = cy(r)
                        val o = blocks.firstOrNull { x in it.rect.l..it.rect.r && y in it.rect.t..it.rect.b } ?: return null
                        return if (o.wordCount <= 30 && o.lineCount <= 3) o else null
                    }
                    /** A real caption BEGINS its block ("Figure 5.3 Five key parameters"); "(Figure 5.3):" at the end of an intro sentence does not. */
                    fun startsCaption(m: MatchResult, o: TextBlock): Boolean {
                        val afterBreak = m.range.first == 0 || text[m.range.first - 1] == '\n' || text[m.range.first - 1] == '\r'
                        val head = asciiDigits(o.text.trim()).take(want.length + 14)
                        val atStart = wantRx.find(head)?.range?.first == 0
                        return atStart || (afterBreak && o.wordCount <= 20)
                    }

                    /**
                     * Running text, as opposed to the labels inside a drawing: lines that carry several words each. A drawing's
                     * labels (\"Sour gas\", \"Stream name\") can be merged into one block by the layout analysis, but they have only
                     * 1-3 words per line.
                     */
                    fun isProse(b: TextBlock, relaxed: Boolean): Boolean {
                        val lines = b.lineCount.coerceAtLeast(1)
                        val wpl = b.wordCount.toFloat() / lines
                        return if (relaxed) b.wordCount >= 16 && lines >= 3 && wpl >= 5f
                        else (b.wordCount >= 10 && lines >= 2 && wpl >= 4.5f) ||
                            (lines == 1 && b.wordCount >= 12 && (b.rect.r - b.rect.l) >= 0.45f)
                    }

                    /** "Figure 6.7 shows good and bad examples ..." is a sentence of the body text, not the caption. */
                    val verbRx = Regex("^(?:shows?|illustrates?|depicts?|presents?|lists?|summari[sz]es?|gives?|provides?|is|are|can|has|have|was|were|will|describes?|displays?|demonstrates?|compares?|represents?|contains?|indicates?|explains?|outlines?|identifies?|highlights?)\\b", RegexOption.IGNORE_CASE)
                    fun sentenceLike(o: TextBlock): Boolean {
                        val s0 = asciiDigits(o.text.trim())
                        val mm = wantRx.find(s0) ?: return false
                        val rest = s0.substring(mm.range.last + 1).trimStart(' ', '.', ':', '-', '\u2013', '\u2014', '\t')
                        return verbRx.containsMatchIn(rest) || rest.take(30).contains("نشان")
                    }

                    /** The crop for one candidate caption; null when the layout around it cannot be used. */
                    fun regionFor(mine: MatchResult, relaxed: Boolean): FigureRegion? {
                    val myBox = box(mine.range.first) ?: return null
                    val owner = ownerOf(mine.range.first) ?: return null
                    val row = cy(myBox)

                    // Captions standing in the same row, left to right.
                    val rowCaps = anyRx.findAll(text)
                        .filter { m -> val bx = box(m.range.first); bx != null && Math.abs(cy(bx) - row) < 0.03f && ownerOf(m.range.first) != null }
                        .sortedBy { box(it.range.first)!!.l }
                        .toList()
                    // Split side-by-side figures by the midpoint between caption centres. The old
                    // implementation used character-index ranges to infer horizontal edges; PDF text
                    // extraction order is not guaranteed to match left-to-right visual order (especially
                    // in RTL documents), which could produce half-width or near-zero crops.
                    val k = rowCaps.indexOfFirst { it.range.first == mine.range.first }
                    var left = 0f
                    var right = 1f
                    if (k >= 0) {
                        val current = box(mine.range.first) ?: return null
                        val currentCenter = (current.l + current.r) / 2f
                        if (k > 0) {
                            val prevBox = box(rowCaps[k - 1].range.first)
                                ?: return null
                            val prevCenter = (prevBox.l + prevBox.r) / 2f
                            left = (prevCenter + currentCenter) / 2f
                        }
                        if (k < rowCaps.size - 1) {
                            val nextBox = box(rowCaps[k + 1].range.first)
                                ?: return null
                            val nextCenter = (nextBox.l + nextBox.r) / 2f
                            right = (currentCenter + nextCenter) / 2f
                        }
                    }
                    // Body text printed BESIDE the figure (two-column layout: the caption stands in the left column and a
                    // paragraph fills the right) is not part of the picture: stop the crop at that paragraph.
                    if (!isTable) {
                        val oc = (owner.rect.l + owner.rect.r) / 2f
                        for (b in blocks) {
                            if (b === owner) continue
                            if (!isProse(b, relaxed) || (b.rect.r - b.rect.l) >= 0.70f) continue
                            // it must stand next to the caption row (vertically overlap it)
                            if (b.rect.b < owner.rect.t - 0.02f || b.rect.t > owner.rect.b + 0.005f) continue
                            if (b.rect.l >= oc && b.rect.l >= owner.rect.r - 0.02f) right = minOf(right, b.rect.l - 0.006f)
                            else if (b.rect.r <= oc && b.rect.r <= owner.rect.l + 0.02f) left = maxOf(left, b.rect.r + 0.006f)
                        }
                    }
                    left = (left - 0.003f).coerceIn(0f, 0.95f)
                    right = (right + 0.003f).coerceIn(left + 0.05f, 1f)

                    // Running text standing BESIDE the picture (a paragraph in the other half of the same row, as for
                    // Figure 5.16) is not part of the figure: shut the crop at that paragraph's edge.
                    if (!isTable) {
                        val ownCx = (owner.rect.l + owner.rect.r) / 2f
                        for (b in blocks) {
                            if (b === owner) continue
                            if (!isProse(b, relaxed)) continue
                            val bw = b.rect.r - b.rect.l
                            if (bw > 0.7f) continue
                            val overlapsRow = b.rect.t < myBox.b && b.rect.b > myBox.t
                            if (!overlapsRow) continue
                            val bcx = (b.rect.l + b.rect.r) / 2f
                            if (bcx > ownCx && b.rect.l > owner.rect.r - 0.02f) {
                                val nr = b.rect.l - 0.006f
                                if (nr - left >= 0.15f && nr < right) right = nr
                            } else if (bcx < ownCx && b.rect.r < owner.rect.l + 0.02f) {
                                val nl = b.rect.r + 0.006f
                                if (right - nl >= 0.15f && nl > left) left = nl
                            }
                        }
                    }

                    if (isTable) {
                        // A table's caption is normally ABOVE it: the table runs from the caption down to the next
                        // full-width paragraph, the next caption, or the bottom margin.
                        var end = 0.955f
                        for (b in blocks) {
                            if (b === owner || b.rect.t < owner.rect.b - 0.002f) continue
                            val wide = (b.rect.r - b.rect.l) >= 0.55f
                            val prose = wide && b.wordCount >= 10 && b.lineCount >= 2
                            val cap2 = anyRx.containsMatchIn(asciiDigits(b.text.trim().take(14)))
                            if (prose || cap2) end = minOf(end, b.rect.t)
                        }
                        val tt = (owner.rect.t - 0.004f).coerceIn(0f, 1f)
                        val bb = (end - 0.002f).coerceIn(0f, 1f)
                        return if (bb - tt < 0.05f) null else FigureRegion(NRect(0f, tt, 1f, bb), null, null, null)
                    }

                    // Top: the bottom of the nearest paragraph (or earlier caption) above this caption.
                    // Start a little higher than the previous hard floor so the crown of a drawing is not cut.
                    var top = 0.030f
                    for (b in blocks) {
                        if (b === owner || b.rect.b > myBox.t + 0.004f) continue
                        if (minOf(b.rect.r, right) - maxOf(b.rect.l, left) <= 0f) continue
                        // The book's running header (e.g. "98 | 6 Fluid Conductors...") is never part of a figure.
                        if (b.rect.b < 0.070f) { top = maxOf(top, b.rect.b); continue }
                        // Running header with a page number / bar ("5.3 Plant Operations | 49", "54 | 5 Principles ...") a bit lower down.
                        if (b.rect.b < 0.115f && b.lineCount <= 2 && b.wordCount <= 14) {
                            val ht = b.text.trim()
                            if (Regex("^\\d{1,4}\\b|\\b\\d{1,4}$|\\|").containsMatchIn(ht)) { top = maxOf(top, b.rect.b); continue }
                        }
                        val prose = isProse(b, relaxed)
                        if (prose || anyRx.containsMatchIn(asciiDigits(b.text.trim().take(14)))) top = maxOf(top, b.rect.b)
                    }
                    // Small upward slack so the top of boxes/arrows is not sliced; still below the prose above.
                    val t = (top + 0.004f).coerceIn(0f, 1f)
                    // Extra room under the caption so the thin frame line / last label is not sliced off.
                    val bottom = (owner.rect.b + 0.014f).coerceIn(0f, 1f)
                    if (bottom - t < 0.06f) return null
                    val prevLeft: Float? = if (k > 0) box(rowCaps[k - 1].range.first)?.l else null
                    val nextLeft: Float? = if (k >= 0 && k < rowCaps.size - 1) box(rowCaps[k + 1].range.first)?.l else null
                    return FigureRegion(NRect(left, t, right, bottom), myBox.l, prevLeft, nextLeft)
                    }

                    val cands = wantRx.findAll(text).filter { m ->
                        val o = ownerOf(m.range.first)
                        o != null && startsCaption(m, o)
                    }.toList()
                    if (cands.isEmpty()) return@synchronized null
                    // Several blocks may start with the same label: the real caption and sentences such as
                    // "Figure 6.7 shows ...". Prefer real captions; among them take the one with the roomiest picture area.
                    val capLike = cands.filter { m -> ownerOf(m.range.first)?.let { !sentenceLike(it) } ?: false }
                    val pool = if (capLike.isNotEmpty()) capLike else cands
                    fun pick(relaxed: Boolean): FigureRegion? {
                        var best: FigureRegion? = null
                        var bestScore = -1f
                        for (m in pool) {
                            val fr = regionFor(m, relaxed) ?: continue
                            val o = ownerOf(m.range.first) ?: continue
                            var score = (fr.rect.b - fr.rect.t) * (fr.rect.r - fr.rect.l)
                            if (o.wordCount > 20) score *= 0.5f
                            if (score > bestScore) { best = fr; bestScore = score }
                        }
                        return best
                    }
                    pick(false) ?: pick(true)
                } catch (e: Throwable) { null }
            }
        }

    /**
     * The figure / table captions printed on this page ("Figure 5.3 ...", "Table 5.1 ..."), top to bottom, as
     * (kind, label) pairs with kind "figure" or "table". A caption is a label that starts a short text block, so a
     * sentence that merely mentions "Figure 5.3" is not reported.
     */
    suspend fun captionLabels(uri: String, pageIndex: Int): List<Pair<String, String>> =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                try {
                    val pc = charsCachedLocked(uri, pageIndex) ?: return@synchronized emptyList<Pair<String, String>>()
                    val text = asciiDigits(pc.text)
                    val rx = Regex("(?i)(figure|fig\\.?|table|tab\\.?|شکل|جدول)\\s*(\\d+(?:\\.\\d+)*)")
                    val found = rx.findAll(text).toList()
                    if (found.isEmpty()) return@synchronized emptyList<Pair<String, String>>()
                    val blocks = buildBlocks(pc)
                    if (blocks.isEmpty()) return@synchronized emptyList<Pair<String, String>>()
                    class Hit(val kind: String, val label: String, val y: Float, val x: Float)
                    val hits = ArrayList<Hit>()
                    for (m in found) {
                        val b = pc.boxes.getOrNull(m.range.first) ?: continue
                        val x = (b.l + b.r) / 2f
                        val y = (b.t + b.b) / 2f
                        val owner = blocks.firstOrNull { x in it.rect.l..it.rect.r && y in it.rect.t..it.rect.b } ?: continue
                        if (owner.wordCount > 30 || owner.lineCount > 3) continue
                        val head = asciiDigits(owner.text.trim()).take(m.value.length + 2)
                        val atStart = rx.find(head)?.range?.first == 0
                        val afterBreak = m.range.first == 0 || text[m.range.first - 1] == '\n' || text[m.range.first - 1] == '\r'
                        if (!atStart && !afterBreak) continue
                        val word = m.groupValues[1].lowercase()
                        val kind = if (word.startsWith("tab") || word == "جدول") "table" else "figure"
                        hits += Hit(kind, m.groupValues[2], y, b.l)
                    }
                    hits.sortedWith(compareBy<Hit>({ Math.round(it.y * 50f) }, { it.x }))
                        .map { it.kind to it.label }
                        .distinct()
                } catch (e: Throwable) { emptyList<Pair<String, String>>() }
            }
        }

    private var sidecarFile: java.io.File? = null
    private var sidecarStamp = 0L
    private var sidecarPages: List<String> = emptyList()

    /** Logical page text written next to a handout PDF by MarkdownPdf, or null for any other PDF. */
    private fun handoutSpeechText(uri: String, pageIndex: Int): String? {
        return try {
            val name = Uri.parse(uri).lastPathSegment ?: return null
            if (!name.endsWith(".pdf", ignoreCase = true)) return null
            val f = java.io.File(java.io.File(context.filesDir, "handouts"), name + app.pdfreader.data.MarkdownPdf.SPEECH_SIDECAR_SUFFIX)
            if (!f.exists()) return null
            if (sidecarFile?.path != f.path || sidecarStamp != f.lastModified()) {
                val arr = org.json.JSONArray(f.readText(Charsets.UTF_8))
                sidecarPages = List(arr.length()) { arr.optString(it, "") }
                sidecarFile = f
                sidecarStamp = f.lastModified()
            }
            sidecarPages.getOrNull(pageIndex)?.takeIf { it.length >= 3 }
        } catch (_: Throwable) { null }
    }

    private fun isArabicScript(c: Char) = c.code in 0x0600..0x06FF || c.code in 0x0750..0x077F || c.code in 0xFB50..0xFEFF

    private fun mixesScripts(t: String): Boolean =
        t.any { isArabicScript(it) } && t.any { it in 'A'..'Z' || it in 'a'..'z' }

    /** All paragraphs of the page in reading order, from character positions (no furniture/caption filtering). */
    private fun geometryPlainLocked(uri: String, pageIndex: Int, raw: String): String? {
        val pc = charsCachedLocked(uri, pageIndex) ?: return null
        val blocks = buildBlocks(pc)
        if (blocks.isEmpty()) return null
        val geo = blocks.joinToString("\n\n") { it.text }.trim()
        // Do not trade the plain text for an incomplete rebuild.
        val rawLetters = raw.count { it.isLetter() }
        val geoLetters = geo.count { it.isLetter() }
        return geo.takeIf { rawLetters == 0 || geoLetters >= rawLetters * 0.85f }
    }

    private fun textLocked(uri: String, pageIndex: Int): String? {
        val doc = documentFor(uri) ?: return null
        val page = doc.call("openPage", pageIndex) ?: return null
        try {
            val tp = page.call("openTextPage") ?: return null
            try {
                val count = (tp.call("textPageCountChars") as? Number)?.toInt() ?: return null
                if (count < 1) return ""
                return tp.call("textPageGetText", 0, count) as? String
            } finally {
                close(tp)
            }
        } finally {
            close(page)
        }
    }

    private val charCache = LinkedHashMap<String, PageChars>() // used under [lock] only

    /** Every character of the page with its position (cached for a few pages); used for selection and word highlight. */
    /** The sentence at [x], [y] (fractions of the page), from its first to its last word; null if there is no text there. */
    suspend fun sentenceAt(uri: String, pageIndex: Int, x: Float, y: Float): SentencePick? {
        val pc = pageChars(uri, pageIndex) ?: return null
        return withContext(Dispatchers.Default) { SentenceFinder.find(pc.text, pc.boxes, x, y) }
    }

    suspend fun pageChars(uri: String, pageIndex: Int): PageChars? =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                try {
                    lastError = null
                    charsCachedLocked(uri, pageIndex)
                } catch (e: Throwable) {
                    lastError = (e.cause ?: e).let { it.javaClass.simpleName + ": " + (it.message ?: "") }.take(140)
                    null
                }
            }
        }

    fun release() = synchronized(lock) { closeDocument() }

    private fun charsCachedLocked(uri: String, pageIndex: Int): PageChars? {
        val key = "$uri#$pageIndex"
        charCache[key]?.let { return it }
        val pc = charsLocked(uri, pageIndex) ?: return null
        charCache[key] = pc
        while (charCache.size > 8) charCache.remove(charCache.keys.first())
        return pc
    }

    private fun charsLocked(uri: String, pageIndex: Int): PageChars? {
        val doc = documentFor(uri) ?: return null
        val page = doc.call("openPage", pageIndex)
        if (page == null) { lastError = "صفحه باز نشد"; return null }
        try {
            val w = (page.call("getPageWidthPoint") as? Number)?.toFloat() ?: return null
            val h = (page.call("getPageHeightPoint") as? Number)?.toFloat() ?: return null
            if (w <= 0f || h <= 0f) return null
            val xf = pageXf(page, w, h)
            val tp = page.call("openTextPage")
            if (tp == null) { lastError = "لایه‌ی متنی باز نشد"; return null }
            try {
                val count = (tp.call("textPageCountChars") as? Number)?.toInt() ?: return null
                if (count < 1) { lastError = "این PDF لایه‌ی متنی ندارد (اسکن‌شده)؛ انتخاب متن ممکن نیست"; return null }
                // Built character by character: getText() may skip or merge characters, which shifted every later
                // index (highlights and selections landed several characters off, more and more towards the page end).
                val sb = StringBuilder(count)
                var perChar = true
                for (i in 0 until count) {
                    val u = try { tp.call("textPageGetUnicode", i) as? Char } catch (e: NoSuchMethodException) { null }
                    if (u == null) { perChar = false; break }
                    sb.append(u)
                }
                val full = if (perChar) sb.toString() else (tp.call("textPageGetText", 0, count) as? String ?: return null)
                val boxes = arrayOfNulls<NRect>(count)
                for (i in 0 until count) {
                    val n = (tp.call("textPageCountRects", i, 1) as? Number)?.toInt() ?: 0
                    if (n > 0) {
                        val r = tp.call("textPageGetRect", 0) as? RectF
                        if (r != null) boxes[i] = toNRect(r, xf)
                    }
                }
                return PageChars(full, boxes)
            } finally {
                close(tp)
            }
        } finally {
            close(page)
        }
    }

    /** Page coordinates (PDF points) -> fractions of the rendered page (0..1, origin top-left). */
    private class PageXf(val a: Float, val b: Float, val c: Float, val d: Float, val e: Float, val f: Float) {
        fun x(px: Float, py: Float) = a * px + c * py + e
        fun y(px: Float, py: Float) = b * px + d * py + f
    }

    /**
     * PDF text boxes are in page space, whose origin is NOT always the corner of the visible page (crop box,
     * bleed, rotation). Dividing them by the page size shifted everything to the right and upwards. PDFium itself is
     * asked how it maps page space to the rendered page; three probe points give the whole transform.
     */
    private fun pageXf(page: Any, w: Float, h: Float): PageXf {
        try {
            val size = 100000
            fun dev(x: Double, y: Double): Pair<Float, Float>? {
                val pt = page.call("mapPageCoordsToDevice", 0, 0, size, size, 0, x, y) as? android.graphics.Point ?: return null
                return pt.x / size.toFloat() to pt.y / size.toFloat()
            }
            val o = dev(0.0, 0.0)
            val px = dev(1000.0, 0.0)
            val py = dev(0.0, 1000.0)
            if (o != null && px != null && py != null) {
                val a = (px.first - o.first) / 1000f
                val b = (px.second - o.second) / 1000f
                val c = (py.first - o.first) / 1000f
                val d = (py.second - o.second) / 1000f
                if (kotlin.math.abs(a) + kotlin.math.abs(c) > 1e-7f && kotlin.math.abs(b) + kotlin.math.abs(d) > 1e-7f) {
                    return PageXf(a, b, c, d, o.first, o.second)
                }
            }
        } catch (e: Exception) { /* fall through */ }
        try {
            val bb = page.call("getPageBoundingBox") as? RectF
            if (bb != null) {
                val bw = kotlin.math.abs(bb.right - bb.left)
                val bh = kotlin.math.abs(bb.top - bb.bottom)
                if (bw > 1f && bh > 1f) {
                    val x0 = minOf(bb.left, bb.right)
                    val yb = minOf(bb.top, bb.bottom)
                    return PageXf(1f / bw, 0f, 0f, -1f / bh, -x0 / bw, 1f + yb / bh)
                }
            }
        } catch (e: Exception) { /* fall through */ }
        return PageXf(1f / w, 0f, 0f, -1f / h, 0f, 1f)
    }

    private fun toNRect(r: RectF, xf: PageXf): NRect {
        val x1 = xf.x(r.left, r.top)
        val y1 = xf.y(r.left, r.top)
        val x2 = xf.x(r.right, r.bottom)
        val y2 = xf.y(r.right, r.bottom)
        return NRect(
            minOf(x1, x2).coerceIn(0f, 1f), minOf(y1, y2).coerceIn(0f, 1f),
            maxOf(x1, x2).coerceIn(0f, 1f), maxOf(y1, y2).coerceIn(0f, 1f),
        )
    }

    // ------------------------------------------------------------------ mapping

    private fun mapLocked(uri: String, pageIndex: Int, sentences: List<String>): SentenceMap? {
        val pc = charsCachedLocked(uri, pageIndex) ?: return null
        if (pc.text.length < 20) { lastError = "این PDF لایه‌ی متنی ندارد (اسکن‌شده)"; return null }
        val pageWords = ArrayList<String>()
        val spans = ArrayList<IntRange>()
        for (word in Regex("\\S+").findAll(pc.text)) {
            val n = normalize(word.value).s
            if (n.isEmpty()) continue
            pageWords.add(n)
            spans.add(word.range)
        }
        val spoken = sentences.map { sentence ->
            sentence.split(Regex("\\s+")).map { normalize(it).s }.filter { it.isNotEmpty() }
        }
        val aligned = WordAlign.align(pageWords, spoken)
        val rects = ArrayList<List<NRect>>(sentences.size)
        val ranges = ArrayList<IntRange?>(sentences.size)
        for ((k, words) in aligned.withIndex()) {
            if (words.isEmpty()) {
                // Right-to-left PDFs may give words in another order than they are read: match whole lines by
                // the words they share with the sentence.
                rects += rectsByLineWords(pc, sentences[k])
                ranges += null
                continue
            }
            // Each unbroken run of words is drawn by itself, so a table in between is not lit up.
            val lines = ArrayList<NRect>()
            var from = 0
            for (i in words.indices) {
                if (i + 1 < words.size && words[i + 1] == words[i] + 1) continue
                lines.addAll(TextPick.rects(pc, spans[words[from]].first, spans[words[i]].last))
                from = i + 1
            }
            rects += lines
            ranges += spans[words.first()].first..spans[words.last()].last
        }
        return SentenceMap(rects, ranges)
    }

    private fun rectsByLineWords(pc: PageChars, sentence: String): List<NRect> {
        val wanted = sentence.split(Regex("\\s+")).map { normalize(it).s }.filter { it.length >= 3 }.toSet()
        if (wanted.size < 3) return emptyList()
        val lines = ArrayList<IntRange>()
        var start = 0
        var lastY = -1f
        for (i in pc.text.indices) {
            val b = pc.boxes.getOrNull(i) ?: continue
            if (pc.text[i].isWhitespace()) continue
            val y = (b.t + b.b) / 2f
            if (lastY >= 0f && kotlin.math.abs(y - lastY) > (b.b - b.t) * 0.8f) {
                lines.add(start until i)
                start = i
            }
            lastY = y
        }
        if (start < pc.text.length) lines.add(start until pc.text.length)
        var best: List<IntRange> = emptyList()
        var bestHits = 0
        var run = ArrayList<IntRange>()
        var hits = 0
        for (line in lines) {
            val words = pc.text.substring(line.first, line.last + 1).split(Regex("\\s+"))
                .map { normalize(it).s }.filter { it.length >= 3 }
            val found = words.count { it in wanted || it.reversed() in wanted }
            if (found >= 2 && found * 2 >= words.size) {
                run.add(line)
                hits += found
                if (hits > bestHits) { bestHits = hits; best = ArrayList(run) }
            } else {
                run = ArrayList()
                hits = 0
            }
        }
        // Too weak a match is worse than no highlight.
        if (bestHits < 3 || bestHits * 3 < wanted.size) return emptyList()
        return best.flatMap { TextPick.rects(pc, it.first, it.last) }
    }

    // ------------------------------------------------------------------ text normalization

    private class Norm(val s: String, val map: IntArray)

    private fun normalize(text: String): Norm {
        val sb = StringBuilder(text.length)
        val idx = ArrayList<Int>(text.length)
        text.forEachIndexed { i, ch ->
            val expanded = when (ch) {
                '\uFB01' -> "fi"
                '\uFB02' -> "fl"
                '\uFB00' -> "ff"
                '\uFB03' -> "ffi"
                '\uFB04' -> "ffl"
                else -> null
            }
            // PDFs often store Persian as presentation forms (and Arabic ye / kaf); spoken text uses base letters.
            val plain = expanded ?: if (ch.code in 0xFB50..0xFEFF) {
                java.text.Normalizer.normalize(ch.toString(), java.text.Normalizer.Form.NFKC)
            } else ch.toString()
            for (e in plain) {
                if (!e.isLetterOrDigit() || e == '\u0640') continue
                val c = when {
                    e == '\u064A' || e == '\u0649' -> '\u06CC'
                    e == '\u0643' -> '\u06A9'
                    e.isDigit() -> '0' + e.digitToInt()
                    else -> e.lowercaseChar()
                }
                sb.append(c)
                idx.add(i)
            }
        }
        return Norm(sb.toString(), idx.toIntArray())
    }

    // ------------------------------------------------------------------ PDFium access (reflection)

    private fun documentFor(uri: String): Any? {
        if (openUri == uri && openDoc != null) return openDoc
        closeDocument()
        val c = core() ?: return null
        val pfd = context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")
        if (pfd == null) { lastError = "فایل باز نشد"; return null }
        val doc = try {
            c.call("newDocument", pfd)
        } catch (e: Throwable) {
            try { pfd.close() } catch (ignored: Throwable) { }
            throw e
        }
        openPfd = pfd
        openDoc = doc
        openUri = uri
        return doc
    }

    private fun closeDocument() {
        close(openDoc)
        try { openPfd?.close() } catch (e: Throwable) { /* ignore */ }
        openDoc = null
        openPfd = null
        openUri = null
    }

    private fun core(): Any? {
        core?.let { return it }
        if (coreFailed) return null
        try {
            val cls = Class.forName("io.legere.pdfiumandroid.PdfiumCore")
            val inst: Any = try {
                cls.getConstructor(Context::class.java).newInstance(context)
            } catch (e: Throwable) {
                try {
                    cls.getConstructor().newInstance()
                } catch (e2: Throwable) {
                    // Kotlin "default argument" constructor: (Context, Config, int mask, DefaultConstructorMarker)
                    val ctor = cls.declaredConstructors.first { it.parameterTypes.firstOrNull() == Context::class.java }
                    ctor.isAccessible = true
                    val n = ctor.parameterTypes.size
                    val args = arrayOfNulls<Any>(n)
                    args[0] = context
                    if (n >= 3 && ctor.parameterTypes[n - 2] == Int::class.javaPrimitiveType) {
                        args[n - 2] = ((1 shl (n - 2)) - 1) and 1.inv()
                    }
                    ctor.newInstance(*args)
                }
            }
            core = inst
            return inst
        } catch (e: Throwable) {
            coreFailed = true
            lastError = "PDFium آماده نشد: " + (e.cause ?: e).javaClass.simpleName
            return null
        }
    }


    /**
     * Rebuild page text using character boxes so multi-column tables keep row/column structure.
     * Falls back to plain pageText when geometry is unavailable.
     * Tables are emitted as GitHub-style Markdown pipes so translators can work cell-wise.
     */
    suspend fun pageTextStructured(
        uri: String, pageIndex: Int,
        exclude: List<NRect> = emptyList(), keep: List<NRect> = emptyList(),
    ): String? =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                try {
                    lastError = null
                    val pc = charsCachedLocked(uri, pageIndex)
                    if (pc == null) {
                        textLocked(uri, pageIndex)
                    } else {
                        rebuildStructured(if (exclude.isEmpty()) pc else withoutRegions(pc, exclude, keep))
                    }
                } catch (e: Throwable) {
                    lastError = (e.cause ?: e).let { it.javaClass.simpleName + ": " + (it.message ?: "") }.take(140)
                    try {
                        textLocked(uri, pageIndex)
                    } catch (_: Throwable) {
                        null
                    }
                }
            }
        }

    /**
     * The page without the characters that lie inside one of [exclude] (cut-out pictures and tables, with their
     * captions and labels), except those inside [keep] (running text: a wrong region must never delete a paragraph).
     */
    private fun withoutRegions(pc: PageChars, exclude: List<NRect>, keep: List<NRect>): PageChars {
        val n = minOf(pc.text.length, pc.boxes.size)
        val sb = StringBuilder()
        val bx = ArrayList<NRect?>()
        fun inside(r: NRect, cx: Float, cy: Float) = cx >= r.l && cx <= r.r && cy >= r.t && cy <= r.b
        for (i in 0 until n) {
            val b = pc.boxes[i]
            if (b != null) {
                val cx = (b.l + b.r) / 2f
                val cy = (b.t + b.b) / 2f
                if (exclude.any { inside(it, cx, cy) } && !keep.any { inside(it, cx, cy) }) continue
            }
            sb.append(pc.text[i]); bx.add(b)
        }
        return PageChars(sb.toString(), bx.toTypedArray())
    }

    /**
     * The table that lies inside [region] (fractions of the page, caption not included) as a GitHub Markdown table,
     * built from the characters in that region only, or null when no row/column grid is found. Used to rebuild a
     * text-only table of the book as text.
     */
    suspend fun tableMarkdownIn(uri: String, pageIndex: Int, region: NRect): String? =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                try {
                    val pc = charsCachedLocked(uri, pageIndex) ?: return@synchronized null
                    val n = minOf(pc.text.length, pc.boxes.size)
                    val sb = StringBuilder()
                    val bx = ArrayList<NRect?>()
                    for (i in 0 until n) {
                        val b = pc.boxes[i]
                        if (b == null) {
                            if (pc.text[i].isWhitespace()) { sb.append(pc.text[i]); bx.add(null) }
                            continue
                        }
                        val cx = (b.l + b.r) / 2f
                        val cy = (b.t + b.b) / 2f
                        if (cx >= region.l - 0.004f && cx <= region.r + 0.004f && cy >= region.t - 0.004f && cy <= region.b + 0.004f) {
                            sb.append(pc.text[i]); bx.add(b)
                        }
                    }
                    val sub = PageChars(sb.toString(), bx.toTypedArray())
                    val words = groupWords(sub)
                    if (words.isEmpty()) return@synchronized null
                    val lines = clusterLines(words)
                    val whole = tryExtractTable(lines, 0)
                    if (whole != null && whole.second >= lines.size) whole.first
                    else gridFromLines(lines) ?: whole?.first
                } catch (e: Throwable) {
                    null
                }
            }
        }

    /**
     * A grid for a table that is known to be one (its caption was found) but that the strict detector does not accept:
     * cells are runs of words without a wide gap, columns are the horizontal extents the cells share.
     */
    private fun gridFromLines(lines: List<LineBox>): String? {
        if (lines.size < 2) return null
        class Cell(val l: Float, val r: Float, val text: String)
        val rowCells = lines.map { ln ->
            val cells = ArrayList<MutableList<WordBox>>()
            for (w in ln.words.sortedBy { it.l }) {
                val last = cells.lastOrNull()
                if (last != null && w.l - last.last().r <= 0.022f) last.add(w) else cells.add(mutableListOf(w))
            }
            cells.map { c -> Cell(c.first().l, c.maxOf { it.r }, LineBox(c, c.minOf { it.t }, c.maxOf { it.b }).text.trim()) }
        }
        val all = rowCells.flatten().sortedBy { it.l }
        val cols = ArrayList<FloatArray>()
        for (c in all) {
            val last = cols.lastOrNull()
            if (last != null && c.l < last[1]) last[1] = maxOf(last[1], c.r) else cols.add(floatArrayOf(c.l, c.r))
        }
        if (cols.size !in 2..8) return null
        val letters = lines.joinToString(" ") { it.text }.filter { it.isLetter() }
        val rtl = letters.isNotEmpty() && letters.count { it.code in 0x0600..0x06FF } * 2 > letters.length
        val grid = rowCells.map { cells ->
            val row = Array(cols.size) { "" }
            for (c in cells) {
                val mid = (c.l + c.r) / 2f
                var k = cols.indexOfFirst { mid >= it[0] && mid <= it[1] }
                if (k < 0) k = cols.indices.minByOrNull { kotlin.math.abs((cols[it][0] + cols[it][1]) / 2f - mid) } ?: 0
                row[k] = if (row[k].isBlank()) c.text else row[k] + " " + c.text
            }
            (if (rtl) row.reversed() else row.toList())
        }
        if (grid.count { r -> r.count { it.isNotBlank() } >= 2 } < 1) return null
        val rows = mergeWrappedRows(grid, lines)
        val sb = StringBuilder()
        fun line(r: List<String>) = "| " + r.joinToString(" | ") { it.replace("|", "\\|") } + " |\n"
        sb.append(line(rows[0]))
        sb.append("| ").append(List(cols.size) { "---" }.joinToString(" | ")).append(" |\n")
        for (r in rows.drop(1)) sb.append(line(r))
        return sb.toString().trimEnd()
    }

    /**
     * Paragraphs of a page found from the geometry of the text layer: words -> lines -> pieces of a line (split at
     * wide gaps, so columns and table cells stay apart) -> paragraphs (the next line is close below, lines up with
     * the one above, has the same font size and is not indented / not a new list item).
     */
    suspend fun pageBlocks(uri: String, pageIndex: Int): List<TextBlock>? =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                try {
                    lastError = null
                    val pc = charsCachedLocked(uri, pageIndex)
                    if (pc == null) null else buildBlocks(pc)
                } catch (e: Throwable) {
                    lastError = (e.cause ?: e).let { it.javaClass.simpleName + ": " + (it.message ?: "") }.take(140)
                    null
                }
            }
        }

    /**
     * Returns only likely prose/reading content from a PDF text layer. The decision is geometric:
     * positioned characters are assembled into words, lines and paragraphs, then short isolated
     * labels near figure captions are excluded. Captions, numbered headings and list items remain.
     * Returns null when the PDF has no usable text layer, allowing the caller to retain its OCR path.
     */
    suspend fun pageTextForSpeech(uri: String, pageIndex: Int): String? =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                try {
                    lastError = null
                    // Handouts made by the app carry their own logical text: no guessing from glyph positions.
                    handoutSpeechText(uri, pageIndex)?.let { return@synchronized it }
                    val pc = charsCachedLocked(uri, pageIndex) ?: return@synchronized null
                    // Channel stamps ("@id-@id") are not content: a scanned page whose only typed text is the stamp must go to OCR.
                    val nonSpace = app.pdfreader.ai.TextQuality.stripChannelHandles(pc.text).count { !it.isWhitespace() && it.isLetterOrDigit() }
                    if (nonSpace < 20) return@synchronized null
                    val boxed = pc.text.indices.count { i ->
                        val ch = pc.text[i]
                        ch.isLetterOrDigit() && pc.boxes.getOrNull(i) != null
                    }
                    // Incomplete geometry must not replace the reliable plain PDF text layer.
                    if (boxed.toFloat() / nonSpace.toFloat() < 0.65f) return@synchronized null
                    val blocks = buildBlocks(pc)
                    if (blocks.isEmpty()) return@synchronized null
                    val selected = selectSpeechBlocks(blocks)
                    val result = selected.joinToString("\n\n") { it.text }.trim()
                    val selectedLetters = result.count { it.isLetterOrDigit() }
                    result.takeIf { it.length >= 20 && selectedLetters >= (nonSpace * 0.22f).toInt() }
                } catch (e: Throwable) {
                    lastError = (e.cause ?: e).let { it.javaClass.simpleName + ": " + (it.message ?: "") }.take(140)
                    null
                }
            }
        }

    private fun selectSpeechBlocks(blocks: List<TextBlock>): List<TextBlock> {
        val caption = Regex("(?i)^(?:figure|fig\\.?|table|chart|diagram|exhibit|جدول|شکل)\\s*\\d+(?:\\.\\d+)*\\b")
        val numberedHeading = Regex("^\\d+(?:\\.\\d+)*\\s+\\S")
        val listItem = Regex("^(?:[•▪◦●*–—-]\\s+|\\(?\\d{1,2}[.)]\\s+)")
        val captions = blocks.filter { caption.containsMatchIn(it.text.trim()) }
        fun words(block: TextBlock) = block.wordCount
        fun shortLabel(block: TextBlock): Boolean =
            words(block) <= 8 && block.text.length <= 72 && block.lineCount <= 2

        val keep = BooleanArray(blocks.size)
        val hardDrop = BooleanArray(blocks.size) // margins and diagram labels: never rescued
        for ((i, block) in blocks.withIndex()) {
            val text = block.text.trim()
            if (text.isBlank() || app.pdfreader.ai.TextQuality.stripChannelHandles(text).isBlank()) { hardDrop[i] = true; continue }
            // Running headers/footers win over the heading heuristic: many books print a
            // section title such as "5.4 ... | 59" in the bottom margin on every page.
            val isCaption = caption.containsMatchIn(text)
            if (!isCaption && (block.rect.t < 0.055f || block.rect.b > 0.945f) && words(block) <= 16 && text.length <= 120) {
                hardDrop[i] = true; continue
            }
            if (isCaption || numberedHeading.containsMatchIn(text) || listItem.containsMatchIn(text)) {
                keep[i] = true; continue
            }
            // A compact label immediately above a Figure/Table caption is almost always text
            // embedded in the illustration, not part of the book's prose.
            val belongsToIllustration = shortLabel(block) && captions.any { cap ->
                val verticalGap = cap.rect.t - block.rect.b
                val overlap = minOf(block.rect.r, cap.rect.r) - maxOf(block.rect.l, cap.rect.l)
                val minWidth = minOf(block.rect.r - block.rect.l, cap.rect.r - cap.rect.l).coerceAtLeast(0.01f)
                val horizontalNear = overlap / minWidth >= -0.35f ||
                    kotlin.math.abs((block.rect.l + block.rect.r - cap.rect.l - cap.rect.r) / 2f) < 0.38f
                verticalGap in 0f..0.19f && horizontalNear
            }
            if (belongsToIllustration) { hardDrop[i] = true; continue }

            // Prose usually forms multi-line blocks. Keep a single-line block only when it has
            // enough linguistic substance to be a real sentence rather than a diagram label.
            keep[i] = when {
                block.lineCount >= 2 && words(block) >= 6 && text.length >= 32 -> true
                // Many technical books use compact single-line rules and explanations.
                words(block) >= 4 && text.length >= 22 -> true
                else -> false
            }
        }

        // Rescue short pieces that are really the tail of a sentence. A wrapped last line such as "مختل می‌کنند."
        // (two words) used to be dropped by the "short label" rule whenever it was not glued to its paragraph,
        // so the reader skipped the end of the sentence and jumped to the next line.
        for (i in blocks.indices) {
            if (keep[i] || hardDrop[i]) continue
            val b = blocks[i]
            val text = b.text.trim()
            val endsSentence = text.last() in ".!?؟۔…:؛"
            var continuation = false
            var k = i - 1
            while (k >= 0 && hardDrop[k]) k--
            if (k >= 0 && keep[k]) {
                val prev = blocks[k]
                val lineH = ((b.rect.b - b.rect.t) / b.lineCount.coerceAtLeast(1)).coerceAtLeast(0.006f)
                val gap = b.rect.t - prev.rect.b
                val overlap = minOf(b.rect.r, prev.rect.r) - maxOf(b.rect.l, prev.rect.l)
                val narrow = minOf(b.rect.r - b.rect.l, prev.rect.r - prev.rect.l).coerceAtLeast(0.01f)
                continuation = gap <= 1.3f * lineH && gap >= -0.5f * lineH && overlap >= 0.3f * narrow
            }
            if (continuation || (endsSentence && words(b) >= 2)) keep[i] = true
        }
        return blocks.filterIndexed { i, _ -> keep[i] }
    }

    private class Seg(val words: List<WordBox>) {
        val l: Float = words.minOf { it.l }
        val r: Float = words.maxOf { it.r }
        val t: Float = words.minOf { it.t }
        val b: Float = words.maxOf { it.b }
        val h: Float get() = (b - t).coerceAtLeast(0.004f)
        val text: String
            get() = BidiSpeechOrder.visualWordsToLogical(words.sortedBy { it.l }.map { it.text })
    }

    private fun buildBlocks(source: PageChars): List<TextBlock> {
        val pc = dropMarginVerticalText(source)
        val words = groupWords(pc)
        if (words.isEmpty()) return emptyList()
        val lines = clusterLines(words)

        // 1) pieces of lines (columns / table cells are separated by a wide horizontal gap)
        val segs = ArrayList<Seg>()
        for (line in lines) {
            var cur = ArrayList<WordBox>()
            var curR = 0f
            val lineSegs = ArrayList<Seg>()
            for (w in line.words) {
                if (cur.isNotEmpty() && w.l - curR > 0.03f) {
                    lineSegs += Seg(cur)
                    cur = ArrayList()
                }
                cur += w
                curR = if (cur.size == 1) w.r else maxOf(curR, w.r)
            }
            if (cur.isNotEmpty()) lineSegs += Seg(cur)
            val lineText = line.text
            val arabicLetters = lineText.count { it.code in 0x0600..0x06FF || it.code in 0x0750..0x077F || it.code in 0xFB50..0xFEFF }
            val latinLetters = lineText.count { it in 'A'..'Z' || it in 'a'..'z' }
            // Multi-column / table-cell fragments on Persian lines are read from right to left.
            segs += if (arabicLetters > latinLetters) lineSegs.sortedByDescending { it.r } else lineSegs.sortedBy { it.l }
        }

        // 2) paragraphs
        val listStart = Regex("""^(\(?\d{1,2}[.)]\s|[•▪◦●]\s?|[\-–]\s)""")
        val markerOnly = Regex("""^(\(?\d{1,2}[.)]|[•▪◦●\-–])$""")
        // Left edge of the text of a list item (after its bullet / number). The bullet itself hangs further left.
        fun hangLeft(first: Seg): Float =
            if (first.words.size > 1 && markerOnly.matches(first.words[0].text)) first.words[1].l else first.l + 0.016f
        fun hangRight(first: Seg): Float =
            if (first.words.size > 1 && markerOnly.matches(first.words.last().text)) first.words[first.words.lastIndex - 1].r else first.r - 0.016f
        val paras = ArrayList<ArrayList<Seg>>()
        for (sg in segs) {
            var target: ArrayList<Seg>? = null
            if (!listStart.containsMatchIn(sg.text)) {
                for (p in paras.asReversed()) {
                    val last = p.last()
                    val gap = sg.t - last.b
                    if (gap > 0.7f * maxOf(last.h, sg.h)) continue             // too far below
                    if (gap < -0.5f * last.h) continue                           // beside it, not below it
                    val overlap = minOf(sg.r, last.r) - maxOf(sg.l, last.l)
                    if (overlap < 0.4f * minOf(sg.r - sg.l, last.r - last.l)) continue
                    if (kotlin.math.abs(sg.h - last.h) > 0.35f * maxOf(sg.h, last.h)) continue   // other font size
                    // A list item has a hanging indent: its wrapped lines start where the item's TEXT starts (right of the
                    // bullet). Comparing with the bullet line used to cut every wrapped bullet into separate paragraphs,
                    // so a tap translated only the last line of it.
                    if (listStart.containsMatchIn(p.first().text)) {
                        val rtlList = p.first().text.any { it.code in 0x0600..0x06FF || it.code in 0x0750..0x077F || it.code in 0xFB50..0xFEFF }
                        if (rtlList) {
                            if (kotlin.math.abs(sg.r - hangRight(p.first())) > 0.012f &&
                                !(p.size > 1 && kotlin.math.abs(sg.r - last.r) <= 0.018f)) continue
                        } else if (kotlin.math.abs(sg.l - hangLeft(p.first())) > 0.012f &&
                            !(p.size > 1 && kotlin.math.abs(sg.l - last.l) <= 0.009f)) continue
                    } else {
                        val rtlLine = sg.text.any { it.code in 0x0600..0x06FF || it.code in 0x0750..0x077F || it.code in 0xFB50..0xFEFF }
                        // Persian paragraphs are right-aligned: compare their right edges, not left edges.
                        if (rtlLine) {
                            if (kotlin.math.abs(sg.r - last.r) > 0.018f) continue
                        } else if (sg.l - last.l > 0.009f) continue
                    }
                    target = p
                    break
                }
            }
            val tp = target
            if (tp != null) tp.add(sg) else paras.add(arrayListOf(sg))
        }

        // 3) text and box of every paragraph
        val out = ArrayList<TextBlock>()
        for (p in paras) {
            val sb = StringBuilder()
            for (sg in p) {
                val t = sg.text
                if (sb.isNotEmpty()) {
                    if (sb.endsWith("-") && t.firstOrNull()?.isLowerCase() == true) sb.setLength(sb.length - 1) else sb.append(' ')
                }
                sb.append(t)
            }
            val text = sb.toString().trim()
            if (text.count { it.isLetter() } < 6) continue
            out += TextBlock(
                text = text,
                rect = NRect(p.minOf { it.l }, p.minOf { it.t }, p.maxOf { it.r }, p.maxOf { it.b }),
                lineCount = p.size,
                wordCount = p.sumOf { it.words.size },
            )
        }
        return out
    }

    private data class WordBox(val text: String, val l: Float, val t: Float, val r: Float, val b: Float) {
        val cx: Float get() = (l + r) / 2f
        val cy: Float get() = (t + b) / 2f
    }

    private data class LineBox(val words: List<WordBox>, val t: Float, val b: Float) {
        val cy: Float get() = (t + b) / 2f
        // PDFium commonly enumerates positioned words in visual left-to-right order, while
        // Persian/Arabic must be reconstructed right-to-left. Keep each word intact (Latin
        // tags such as P&ID are internally LTR) and reverse only the word sequence.
        val text: String
            get() = BidiSpeechOrder.visualWordsToLogical(words.sortedBy { it.l }.map { it.text })
    }

    /**
     * Removes rotated text that runs along the left/right page margin (e.g. the vertical "Downloaded from ... Terms and
     * Conditions" stamp). A run of at least [minRun] consecutive characters, all inside the margin band and each moving
     * mostly vertically from the previous one, is dropped. Only used for the structured/translation text, so the
     * indices used by selection and highlight (pageChars) are untouched.
     */
    private fun dropMarginVerticalText(pc: PageChars, minRun: Int = 8): PageChars {
        val n = minOf(pc.text.length, pc.boxes.size)
        if (n < minRun) return pc
        fun inMargin(b: NRect): Boolean { val cx = (b.l + b.r) / 2f; return cx < 0.08f || cx > 0.92f }
        val drop = BooleanArray(n)
        var runStart = -1
        var runLen = 0
        var prev: NRect? = null
        fun closeRun(endExclusive: Int) {
            if (runStart >= 0 && runLen >= minRun) for (k in runStart until endExclusive) drop[k] = true
            runStart = -1; runLen = 0
        }
        for (i in 0 until n) {
            val b = pc.boxes[i]
            if (b == null || pc.text[i].isWhitespace()) continue // spaces/gaps neither extend nor break a run
            val p = prev
            val vertical = p != null && inMargin(b) && inMargin(p) &&
                kotlin.math.abs(((b.t + b.b) - (p.t + p.b)) / 2f) > kotlin.math.abs(((b.l + b.r) - (p.l + p.r)) / 2f) * 2f &&
                kotlin.math.abs(((b.t + b.b) - (p.t + p.b)) / 2f) > 0.0004f
            if (vertical) {
                if (runStart < 0) { runStart = i - 1; runLen = 1 }
                runLen++
            } else {
                closeRun(i)
            }
            prev = b
        }
        closeRun(n)
        if (drop.none { it }) return pc
        val sb = StringBuilder(n)
        val boxes = ArrayList<NRect?>(n)
        for (i in 0 until n) if (!drop[i]) { sb.append(pc.text[i]); boxes.add(pc.boxes[i]) }
        return PageChars(sb.toString(), boxes.toTypedArray())
    }

    private fun rebuildStructured(source: PageChars): String {
        val pc = dropMarginVerticalText(source)
        val words = groupWords(pc)
        if (words.isEmpty()) return pc.text.trim()
        val allLines = clusterLines(words)
        if (allLines.isEmpty()) return pc.text.trim()
        val lines = allLines.filterNot { line ->
            val text = line.text.trim()
            val wordCount = text.split(Regex("\\s+")).count { it.isNotBlank() }
            (text.length <= 120 && wordCount <= 16 && (line.t < 0.045f || line.b > 0.955f)) ||
                isRunningHeaderOrFooter(line)
        }
        if (lines.isEmpty()) return pc.text.trim()

        val out = ArrayList<String>()
        val heights = lines.map { (it.b - it.t).coerceAtLeast(0.001f) }.sorted()
        val typicalLineHeight = heights[heights.size / 2]
        var i = 0
        while (i < lines.size) {
            val table = tryExtractTable(lines, i)
            if (table != null) {
                out += table.first
                out += ""
                i += table.second
            } else {
                val line = lines[i]
                val value = line.text.trim()
                // PDFium 1.0.19 exposes character geometry and font size, but not a reliable
                // bold-font flag. Larger isolated lines are therefore marked as headings;
                // the translation prompt handles same-size bold headings semantically.
                val headingLike = value.length in 4..120 &&
                    value.count { it.isLetter() } >= 4 &&
                    value.split(Regex("\\s+")).size <= 18 &&
                    (line.b - line.t) >= typicalLineHeight * 1.18f &&
                    value.lastOrNull()?.let { it !in ".,;:!?؟" } == true &&
                    !value.startsWith("|")
                // Section numbers are a reliable structural cue even when the PDF font metadata
                // does not expose bold styling (e.g. 5.4.2.1 Providing Required Flexibility).
                val numberedSection = Regex("""^\d+(?:\.\d+){1,4}\s+\S.{2,110}$""").matches(value)
                // Many technical books use a numbered lead-in followed by a colon and its explanation.
                // Keep the numbered lead-in as a bold standalone title, then start the explanation below it.
                val numberedLead = Regex("""^(\d{1,2}[.)]\s+[^:]{4,110}):\s*(.*)$""").matchEntire(value)
                when {
                    numberedLead != null -> {
                        out += "**${numberedLead.groupValues[1].trim()}**"
                        if (numberedLead.groupValues[2].isNotBlank()) out += numberedLead.groupValues[2].trim()
                        out += ""
                    }
                    headingLike || numberedSection -> {
                        out += "**$value**"
                        out += ""
                    }
                    else -> out += value
                }
                i++
            }
        }
        return out.joinToString("\n").trim()
    }

    /**
     * Running header/footer of a book page, e.g. "30 | 4 General Rules in Drawing of P&IDs" or
     * "4.3 Item Identifiers in P&IDs | 31". The vertical rule between the page number and the title is
     * usually a drawing, not a character, so it shows up only as a wide gap after/before the number.
     * Only lines in the top/bottom 10% of the page whose first or last word is a bare page number
     * followed/preceded by such a gap are dropped.
     */
    private fun isRunningHeaderOrFooter(line: LineBox): Boolean {
        if (!(line.t < 0.10f || line.b > 0.90f)) return false
        val ws = line.words.filter { it.text !in setOf("|", "\u2502", "\u00A6", "\u2223") }
        if (ws.size < 2 || ws.size > 16) return false
        val pageNo = Regex("^(?:\\d{1,4}|[ivxlcdm]{1,6})$", RegexOption.IGNORE_CASE)
        val minGap = 0.012f
        val firstIsNumber = pageNo.matches(ws.first().text) && ws[1].l - ws.first().r > minGap
        val lastIsNumber = pageNo.matches(ws.last().text) && ws.last().l - ws[ws.size - 2].r > minGap
        return firstIsNumber || lastIsNumber
    }

    private fun groupWords(pc: PageChars): List<WordBox> {
        val n = minOf(pc.text.length, pc.boxes.size)
        val words = ArrayList<WordBox>()
        var i = 0
        while (i < n) {
            val ch = pc.text[i]
            val box = pc.boxes[i]
            if (ch.isWhitespace() || box == null) {
                i++
                continue
            }
            val sb = StringBuilder().append(ch)
            var l = box.l
            var t = box.t
            var r = box.r
            var b = box.b
            var j = i + 1
            while (j < n) {
                val c2 = pc.text[j]
                val b2 = pc.boxes[j]
                if (c2.isWhitespace() || b2 == null) break
                val gap = b2.l - r
                val charW = (r - l).coerceAtLeast(0.002f) / sb.length.coerceAtLeast(1)
                if (gap > charW * 1.8f) break
                val midY = (t + b) / 2f
                val otherY = (b2.t + b2.b) / 2f
                if (kotlin.math.abs(otherY - midY) > (b - t).coerceAtLeast(0.005f) * 1.2f) break
                sb.append(c2)
                l = minOf(l, b2.l)
                t = minOf(t, b2.t)
                r = maxOf(r, b2.r)
                b = maxOf(b, b2.b)
                j++
            }
            words += WordBox(BidiSpeechOrder.repairLatinWord(sb.toString(), pc.boxes, i, j), l, t, r, b)
            i = j
        }
        return words
    }

    private fun clusterLines(words: List<WordBox>): List<LineBox> {
        if (words.isEmpty()) return emptyList()
        val sorted = words.sortedWith(compareBy<WordBox> { it.cy }.thenBy { it.l })
        val lines = ArrayList<LineBox>()
        var cur = ArrayList<WordBox>()
        var lineCy = sorted[0].cy
        var lineH = (sorted[0].b - sorted[0].t).coerceAtLeast(0.008f)
        for (w in sorted) {
            if (kotlin.math.abs(w.cy - lineCy) <= lineH * 0.55f) {
                cur += w
                lineCy = cur.map { it.cy }.average().toFloat()
                lineH = cur.map { (it.b - it.t).coerceAtLeast(0.006f) }.average().toFloat()
            } else {
                if (cur.isNotEmpty()) {
                    cur.sortBy { it.l }
                    lines += LineBox(cur.toList(), cur.minOf { it.t }, cur.maxOf { it.b })
                }
                cur = arrayListOf(w)
                lineCy = w.cy
                lineH = (w.b - w.t).coerceAtLeast(0.008f)
            }
        }
        if (cur.isNotEmpty()) {
            cur.sortBy { it.l }
            lines += LineBox(cur.toList(), cur.minOf { it.t }, cur.maxOf { it.b })
        }
        return lines
    }

    /**
     * Detect real multi-column tables only.
     * Continuous prose (even if words span the page width) must NOT become a Markdown table —
     * that was splitting every sentence into fake columns and ruining Google Translate output.
     */
    private fun tryExtractTable(lines: List<LineBox>, start: Int): Pair<String, Int>? {
        if (start >= lines.size) return null
        var j = start
        var caption: String? = null
        val firstText = lines[start].text
        val captionRe = Regex("^(Table|TABLE|table)\\s*\\d", RegexOption.IGNORE_CASE)
        val hasCaption = captionRe.containsMatchIn(firstText)
        if (hasCaption) {
            caption = firstText
            j = start + 1
        }
        val firstProbeLine = j

        val probe = ArrayList<List<WordBox>>()
        val probeLines = ArrayList<LineBox>()
        while (j < lines.size && probe.size < 40) {
            val ln = lines[j]
            // Stop on long narrative lines (typical body paragraph). Under a "Table N" caption the table is certain,
            // so wide cells may hold long lines; the end of the table is then found by the column check below.
            if (ln.words.size >= 10 && ln.text.length > 90 && !(hasCaption && probe.size >= 1)) {
                if (probe.isEmpty()) return null
                break
            }
            if (ln.words.size >= 2) {
                probe += ln.words
                probeLines += ln
                j++
            } else if (ln.words.size == 1 && probe.size >= 2) {
                val only = ln.words[0].text
                if (only.length > 60 || only.endsWith('.')) break
                probe += ln.words
                probeLines += ln
                j++
            } else {
                break
            }
        }
        if (probe.size < 3) return null

        val multi = probe.filter { it.size >= 2 }
        if (multi.size < 3) return null
        val boundaries = inferColumnBoundaries(multi) ?: return null
        // Allow wide engineering tables (up to 8 columns). Boundaries are inferred
        // from recurring whitespace gutters between words across multiple rows.
        if (boundaries.size !in 1..7) return null

        // Prose below the table crosses the column gutters (a word sits on top of a boundary); cell text never does.
        // Cut the table at the first such line (not within the first three rows) and give the rest back as text.
        var used = probe.size
        for (k in 3 until probe.size) {
            val crosses = probe[k].any { w -> boundaries.any { b -> w.l + 0.004f < b && b < w.r - 0.004f } }
            if (crosses) { used = k; break }
        }
        if (used < 3) return null
        if (used < probe.size) {
            j = firstProbeLine + used
        }
        val usedProbe = probe.subList(0, used)
        val usedLines = probeLines.subList(0, used)

        val rows = usedProbe.map { assignToColumns(it, boundaries) }
        val cols = boundaries.size + 1

        // A table must show repeated row structure. Captions help, but are not enough
        // on their own: this avoids turning ordinary paragraphs into fake tables.
        val rich = rows.count { r -> r.count { cell -> cell.isNotBlank() } >= 2 }
        if (rich < 3) return null
        val sparse = rows.count { r -> r.count { it.isBlank() } >= 1 }
        if (!hasCaption && sparse < maxOf(2, rows.size / 4)) return null
        val norm = rows.map { r -> List(cols) { k -> r.getOrElse(k) { "" }.trim() } }
        // Reject if average cell looks like a full sentence fragment (prose split badly)
        val avgCellLen = norm.flatten().filter { it.isNotEmpty() }.map { it.length }.average()
        if (avgCellLen > 45 && !hasCaption) return null

        // A cell that wraps over several visual lines must stay ONE row, not become several rows.
        val finalRows = mergeWrappedRows(norm, usedLines)

        val sb = StringBuilder()
        if (caption != null) sb.append(caption).append("\n\n")
        sb.append("| ").append(finalRows[0].joinToString(" | ")).append(" |\n")
        sb.append("| ").append(List(cols) { "---" }.joinToString(" | ")).append(" |\n")
        for (r in finalRows.drop(1)) {
            sb.append("| ").append(r.joinToString(" | ")).append(" |\n")
        }
        return sb.toString().trimEnd() to (j - start)
    }

    /**
     * Joins visual lines that belong to the same logical table row. If the vertical gaps between lines clearly split
     * into small (inside a row) and large (between rows), the gaps decide; otherwise a line whose first column is
     * empty continues the row above it. The header row is never merged with the next row.
     */
    private fun mergeWrappedRows(rows: List<List<String>>, lines: List<LineBox>): List<List<String>> {
        if (rows.size < 3 || rows.size != lines.size) return rows
        val gaps = (1 until lines.size).map { (lines[it].t - lines[it - 1].b).coerceAtLeast(0f) }
        val lo = gaps.minOrNull() ?: 0f
        val hi = gaps.maxOrNull() ?: 0f
        val useGaps = hi >= lo * 2f + 0.003f
        val cut = (lo + hi) / 2f
        val out = ArrayList<MutableList<String>>()
        for (i in rows.indices) {
            val r = rows[i]
            val startsRow = when {
                i <= 1 || out.isEmpty() -> true
                useGaps -> gaps[i - 1] > cut
                else -> r[0].isNotBlank()
            }
            if (startsRow) {
                out += r.toMutableList()
            } else {
                val prev = out.last()
                for (c in r.indices) {
                    if (r[c].isNotBlank()) prev[c] = if (prev[c].isBlank()) r[c] else prev[c] + " " + r[c]
                }
            }
        }
        return out
    }

    /**
     * Infer stable column gutters from repeated large horizontal gaps in multiple rows.
     * Unlike clustering every word center, this does not mistake each word for a column.
     */
    private fun inferColumnBoundaries(lines: List<List<WordBox>>): List<Float>? {
        if (lines.size < 3) return null
        val gaps = ArrayList<Pair<Float, Int>>()
        for ((rowIndex, row) in lines.withIndex()) {
            val sorted = row.sortedBy { it.l }
            if (sorted.size < 2) continue
            val widths = sorted.map { (it.r - it.l).coerceAtLeast(0.002f) }.sorted()
            val medianWidth = widths[widths.size / 2]
            val threshold = maxOf(0.018f, medianWidth * 1.65f)
            for (i in 0 until sorted.lastIndex) {
                val left = sorted[i]
                val right = sorted[i + 1]
                val gap = right.l - left.r
                if (gap >= threshold) {
                    gaps += ((left.r + right.l) / 2f) to rowIndex
                }
            }
        }
        if (gaps.size < 3) return null
        val sortedGaps = gaps.sortedBy { it.first }
        val clusters = ArrayList<MutableList<Pair<Float, Int>>>()
        for (gap in sortedGaps) {
            val last = clusters.lastOrNull()
            if (last == null || gap.first - last.map { it.first }.average().toFloat() > 0.035f) {
                clusters += mutableListOf(gap)
            } else last += gap
        }
        val minSupport = maxOf(2, (lines.size * 0.18f).toInt())
        val candidates = clusters.filter { cluster ->
            // A gutter must recur in distinct rows, not merely between words in one row.
            cluster.map { it.second }.distinct().size >= minSupport
        }.map { cluster -> cluster.map { it.first }.average().toFloat() }
            .sorted()
        if (candidates.size !in 1..7) return null
        // Merge implausibly close gutters; they are usually gaps within a cell.
        val merged = ArrayList<Float>()
        for (x in candidates) {
            if (merged.isEmpty() || x - merged.last() >= 0.055f) merged += x
            else merged[merged.lastIndex] = (merged.last() + x) / 2f
        }
        return merged.takeIf { it.size in 1..7 }
    }

    private fun assignToColumns(words: List<WordBox>, boundaries: List<Float>): List<String> {
        val cells = Array(boundaries.size + 1) { StringBuilder() }
        for (w in words.sortedBy { it.l }) {
            val column = boundaries.count { w.cx > it }
            if (cells[column].isNotEmpty()) cells[column].append(' ')
            cells[column].append(w.text)
        }
        return cells.map { it.toString().trim() }
    }

    private fun close(o: Any?) {
        try { (o as? AutoCloseable)?.close() } catch (e: Throwable) { /* ignore */ }
    }

    private val methodCache = HashMap<String, List<java.lang.reflect.Method>>() // used under [lock] only

    /** Calls a public method by name and argument count; Kotlin properties show up here as getX() methods too. */
    private fun Any.call(name: String, vararg args: Any?): Any? {
        val key = javaClass.name + "#" + name + "#" + args.size
        val candidates = methodCache.getOrPut(key) { javaClass.methods.filter { it.name == name && it.parameterTypes.size == args.size } }
        val m = candidates.firstOrNull { argsFit(it.parameterTypes, args) }
            ?: throw NoSuchMethodException("${javaClass.simpleName}.$name/${args.size}")
        return m.invoke(this, *args)
    }

    private fun argsFit(types: Array<Class<*>>, args: Array<out Any?>): Boolean = types.indices.all { i ->
        val a = args[i]
        val t = types[i]
        when {
            a == null -> !t.isPrimitive
            else -> (if (t.isPrimitive) t.kotlin.javaObjectType else t).isInstance(a)
        }
    }
}
