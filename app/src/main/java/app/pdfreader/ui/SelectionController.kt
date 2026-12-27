package app.pdfreader.ui

import app.pdfreader.ui.l10n.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.pdfreader.tts.NRect
import app.pdfreader.tts.PageChars
import app.pdfreader.tts.PdfiumTextEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** A point in page fractions. */
class NPoint(val x: Float, val y: Float)

/** A selected range of characters [a]..[b] (inclusive) on one page. */
class Sel(val page: Int, val a: Int, val b: Int)

/** Pure helpers that turn character boxes into words, lines and text. */
object TextPick {
    /** The character nearest to the point (page fractions), or -1 when nothing is within [tol]. */
    fun charAt(pc: PageChars, nx: Float, ny: Float, tol: Float): Int {
        var best = -1
        var bestD = Float.MAX_VALUE
        for (i in pc.boxes.indices) {
            val r = pc.boxes[i] ?: continue
            if (r.r <= r.l && r.b <= r.t) continue
            val dx = when {
                nx < r.l -> r.l - nx
                nx > r.r -> nx - r.r
                else -> 0f
            }
            val dy = when {
                ny < r.t -> r.t - ny
                ny > r.b -> ny - r.b
                else -> 0f
            }
            val d = dx * dx + dy * dy
            if (d < bestD) {
                bestD = d
                best = i
                if (d == 0f) break
            }
        }
        return if (best >= 0 && bestD <= tol * tol) best else -1
    }

    /** The word (run of non-space characters) around character [i]. */
    fun word(pc: PageChars, i: Int): IntRange {
        val t = pc.text
        if (t.isEmpty()) return i..i
        var c = i.coerceIn(0, t.length - 1)
        if (t[c].isWhitespace()) {
            c = when {
                c + 1 < t.length && !t[c + 1].isWhitespace() -> c + 1
                c - 1 >= 0 && !t[c - 1].isWhitespace() -> c - 1
                else -> return c..c
            }
        }
        var s = c
        var e = c
        while (s > 0 && !t[s - 1].isWhitespace()) s--
        while (e < t.length - 1 && !t[e + 1].isWhitespace()) e++
        return s..e
    }

    /** One rectangle per text line covered by the range. */
    fun rects(pc: PageChars, a: Int, b: Int): List<NRect> {
        val out = ArrayList<NRect>()
        var l = 0f
        var t = 0f
        var r = 0f
        var bt = 0f
        var open = false
        val last = minOf(b, pc.boxes.size - 1)
        for (i in maxOf(a, 0)..last) {
            val x = pc.boxes[i] ?: continue
            val ch = pc.text.getOrNull(i)
            if (ch == null || ch.code < 32 || ch == '\uFFFE' || ch == '\uFFFF') continue
            if (x.r <= x.l || x.b <= x.t) continue
            if (!open) {
                l = x.l; t = x.t; r = x.r; bt = x.b
                open = true
                continue
            }
            val cy = (x.t + x.b) / 2f
            val cur = (t + bt) / 2f
            if ((cy >= t && cy <= bt) || (cur >= x.t && cur <= x.b)) {
                l = minOf(l, x.l); r = maxOf(r, x.r); t = minOf(t, x.t); bt = maxOf(bt, x.b)
            } else {
                out += NRect(l, t, r, bt)
                l = x.l; t = x.t; r = x.r; bt = x.b
            }
        }
        if (open) out += NRect(l, t, r, bt)
        return out
    }

    fun text(pc: PageChars, a: Int, b: Int): String {
        val len = pc.text.length
        val from = a.coerceIn(0, len)
        val to = (b + 1).coerceIn(from, len)
        return pc.text.substring(from, to).replace(Regex("\\s+"), " ").trim()
    }
}

/**
 * Text selection on the PDF pages: long-press selects a word, dragging extends the selection.
 * Page text positions are read once per page from the PDF's text layer (scanned PDFs have none).
 */
class SelectionController(
    private val engine: PdfiumTextEngine,
    private val uri: String,
    private val scope: CoroutineScope,
    private val onMessage: (String) -> Unit,
) {
    var sel by mutableStateOf<Sel?>(null)
        private set

    private val cache = HashMap<Int, PageChars?>() // main thread only
    private var anchorA = 0
    private var anchorB = 0
    private var loading = false

    private suspend fun chars(page: Int): PageChars? {
        if (cache.containsKey(page)) return cache[page]
        val pc = engine.pageChars(uri, page)
        if (pc != null) cache[page] = pc
        return pc
    }

    fun begin(page: Int, nx: Float, ny: Float) {
        if (loading) return
        loading = true
        scope.launch {
            try {
                val pc = chars(page)
                if (pc == null) {
                    onMessage(engine.lastError ?: tr("انتخاب متن برای این صفحه ممکن نیست", "Text cannot be selected on this page"))
                    return@launch
                }
                val i = TextPick.charAt(pc, nx, ny, 0.02f)
                if (i < 0) {
                    onMessage(tr("برای انتخاب، روی خود متن نگه دارید", "Press and hold on the text itself to select"))
                    return@launch
                }
                val w = TextPick.word(pc, i)
                anchorA = w.first
                anchorB = w.last
                sel = Sel(page, anchorA, anchorB)
            } finally {
                loading = false
            }
        }
    }

    fun extend(page: Int, nx: Float, ny: Float) {
        val cur = sel ?: return
        if (page != cur.page) return
        val pc = cache[page] ?: return
        val j = TextPick.charAt(pc, nx, ny, 0.06f)
        if (j < 0) return
        val a = minOf(anchorA, j)
        val b = maxOf(anchorB, j)
        if (a != cur.a || b != cur.b) sel = Sel(page, a, b)
    }

    fun clear() { sel = null }

    /** Bottom-center of the first and the last selected character: where the two drag handles are drawn. */
    fun handles(): Pair<NPoint, NPoint>? {
        val s = sel ?: return null
        val pc = cache[s.page] ?: return null
        var first: NRect? = null
        var a = s.a
        while (a <= s.b && a < pc.boxes.size && first == null) { first = pc.boxes[a]; a++ }
        var last: NRect? = null
        var b = minOf(s.b, pc.boxes.size - 1)
        while (b >= s.a && last == null) { last = pc.boxes[b]; b-- }
        if (first == null || last == null) return null
        return NPoint((first.l + first.r) / 2f, first.b) to NPoint((last.l + last.r) / 2f, last.b)
    }

    /** 1 = start handle, 2 = end handle, 0 = the point is not on a handle. Tolerance is generous (finger size). */
    fun grab(page: Int, nx: Float, ny: Float, aspect: Float): Int {
        val s = sel ?: return 0
        if (s.page != page) return 0
        val (h1, h2) = handles() ?: return 0
        fun dist(p: NPoint): Float {
            val dx = (p.x - nx)
            val dy = (p.y - ny) * aspect // aspect = page height / width, makes the distance isotropic
            return kotlin.math.sqrt(dx * dx + dy * dy)
        }
        val d1 = dist(h1)
        val d2 = dist(h2)
        val tol = 0.07f
        return when {
            d1 <= tol && d1 <= d2 -> 1
            d2 <= tol -> 2
            else -> 0
        }
    }

    /** Moves one handle to the character under the finger. */
    fun moveHandle(which: Int, page: Int, nx: Float, ny: Float) {
        val cur = sel ?: return
        if (page != cur.page) return
        val pc = cache[page] ?: return
        val j = TextPick.charAt(pc, nx, ny - 0.012f, 0.08f) // the finger is below the glyphs it points at
        if (j < 0) return
        val ns = if (which == 1) Sel(page, minOf(j, cur.b), cur.b) else Sel(page, cur.a, maxOf(j, cur.a))
        sel = ns
        anchorA = ns.a
        anchorB = ns.b
    }

    fun rects(): List<NRect> {
        val s = sel ?: return emptyList()
        val pc = cache[s.page] ?: return emptyList()
        return TextPick.rects(pc, s.a, s.b)
    }

    fun text(): String {
        val s = sel ?: return ""
        val pc = cache[s.page] ?: return ""
        return TextPick.text(pc, s.a, s.b)
    }
}
