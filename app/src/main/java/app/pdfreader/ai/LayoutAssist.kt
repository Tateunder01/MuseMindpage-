package app.pdfreader.ai

import app.pdfreader.tts.NRect

/**
 * AI help for cutting figures, tables and equations out of a page.
 *
 * The cut is always made locally first (see [FigureCrop] and PageTextService). Only a cut whose confidence is low
 * (or that could not be made at all) is shown to a vision model: ONE small picture per page, with every wanted item of
 * that page in the same request, and the answer is a few numbers. The answer is checked and then snapped to the real
 * ink of the page, so a slightly wrong model box still gives a clean cut.
 *
 * Everything in here is pure (no Android classes) so it can be unit-tested.
 */
object LayoutAssist {
    /** An item to find on a page: kind is "figure", "table" or "equation"; [label] like "3.4". */
    class Want(val kind: String, val label: String)

    /** The model's answer for one item: box as fractions of the page (l, t, r, b). */
    class Found(val kind: String, val label: String, val box: FloatArray)

    /** Most pages that may be shown to the AI in one job: a hard stop for the API usage. */
    const val MAX_PAGES_PER_JOB = 30

    /** Requests kept free for items the page list missed, when a long range does not fit into [MAX_PAGES_PER_JOB]. */
    const val DISCOVER_RESERVE = 6

    /** Width of the picture sent to the model: enough to see captions and rules, small enough to be cheap. */
    const val IMAGE_WIDTH = 1280
    const val JPEG_QUALITY = 72

    fun prompt(wants: List<Want>): String {
        val list = wants.joinToString("\n") { "- ${it.kind} ${it.label}" }
        return """
            The image is ONE page of a book. Locate these items on the page:
            $list

            For each item give the tight bounding box that contains the WHOLE item and nothing else:
            - figure: the complete drawing / photo / diagram with all its labels and legend, AND its caption line(s) ("Figure N ...").
            - table: the caption ("Table N ..."), the header, EVERY row down to the closing rule, and a note/source line directly under it.
            - equation: the full equation (all its lines, fractions and indices) together with its number "(N)".
            Be TIGHT: the box starts at the first line/pixel of the item and ends at its last one. The paragraph of body text
            right above or right below the item is NOT part of it: leave it out, even if it is very close.
            Never include paragraphs of body text, running headers/footers or page numbers.
            If an item is not on this page, answer found=false for it.

            Coordinates: integers 0..1000, order [ymin, xmin, ymax, xmax], measured from the top-left corner of the image.
            OUTPUT: only a JSON array, nothing else, for example:
            [{"kind":"figure","label":"3.4","found":true,"box":[120,80,520,930]}]
        """.trimIndent()
    }

    /** Every numbered figure, table and equation of the page, with its box (used at 100 %). */
    fun promptAll(): String = """
        The image is ONE page of a book. List EVERY numbered figure, numbered table and numbered equation on this page.
        - label = the number of its caption: "Figure 9.5 ..." -> 9.5, "Table 9.2 ..." -> 9.2, an equation "(5.3)" -> 5.3.
          The caption can be printed inside the picture. Items with no number, and a table that merely continues from the previous page without its own caption, are left out.
        - box = the tight bounding box of the WHOLE item:
          figure: the complete drawing / photo / diagram with all labels and legend AND its caption line(s);
          table: caption, header, EVERY row down to the closing rule, and a note/source line directly under it;
          equation: all its lines together with its number.
        Be TIGHT: the paragraph of body text right above or right below an item is NOT part of it, even if it is very close.
        Never include paragraphs of body text, running headers/footers or page numbers. A text box or small drawing that merely stands next to or below a table is not part of the table.

        Coordinates: integers 0..1000, order [ymin, xmin, ymax, xmax], from the top-left corner of the image.
        OUTPUT: only a JSON array, nothing else; an empty array [] when the page has none. Example:
        [{"kind":"figure","label":"9.5","found":true,"box":[120,80,520,930]},{"kind":"table","label":"9.2","found":true,"box":[540,60,900,940]}]
    """.trimIndent()

    private val objectRx = Regex("\\{[^{}]*\\}")
    private val kindRx = Regex("\"kind\"\\s*:\\s*\"([^\"]+)\"")
    private val labelRx = Regex("\"label\"\\s*:\\s*\"?([^\",}\\s]+)\"?")
    private val foundFalseRx = Regex("\"found\"\\s*:\\s*false")
    private val boxRx = Regex("\"(?:box|box_2d|bbox)\"\\s*:\\s*\\[([^\\]]*)]")

    /** Reads the model's JSON answer. Anything that does not look right is left out. */
    fun parse(text: String): List<Found> {
        val out = ArrayList<Found>()
        for (m in objectRx.findAll(text)) {
            val obj = m.value
            if (foundFalseRx.containsMatchIn(obj)) continue
            val kind = kindRx.find(obj)?.groupValues?.get(1)?.trim()?.lowercase() ?: continue
            if (kind != "figure" && kind != "table" && kind != "equation") continue
            val label = labelRx.find(obj)?.groupValues?.get(1)?.let { normalizeLabel(it) } ?: continue
            val nums = boxRx.find(obj)?.groupValues?.get(1)
                ?.split(',')?.mapNotNull { it.trim().toFloatOrNull() } ?: continue
            if (nums.size != 4) continue
            val box = toFractions(nums) ?: continue
            out.add(Found(kind, label, box))
        }
        return out
    }

    /** "۳-۴" / "3–4" / "(3.4)" → "3.4". */
    fun normalizeLabel(raw: String): String = buildString {
        for (c in raw.trim().trim('(', ')')) {
            append(
                when (c.code) {
                    in 0x0660..0x0669 -> '0' + (c.code - 0x0660)
                    in 0x06F0..0x06F9 -> '0' + (c.code - 0x06F0)
                    '-'.code, '\u2013'.code, '\u2014'.code -> '.'
                    else -> c
                },
            )
        }
    }

    /** [ymin, xmin, ymax, xmax] in 0..1000 (or already 0..1) → (l, t, r, b) fractions, or null when it makes no sense. */
    fun toFractions(n: List<Float>): FloatArray? {
        if (n.size != 4) return null
        // Already fractions (0..1 with decimals) or the usual 0..1000 integers.
        val k = if (n.all { it in 0f..1f } && n.any { it % 1f != 0f }) 1f else 1000f
        val t = n[0] / k
        val l = n[1] / k
        val b = n[2] / k
        val r = n[3] / k
        return sanitize(floatArrayOf(l, t, r, b))
    }

    /** A box must be inside the page, not tiny and not the whole page. */
    fun sanitize(f: FloatArray): FloatArray? {
        val l = f[0].coerceIn(0f, 1f)
        val t = f[1].coerceIn(0f, 1f)
        val r = f[2].coerceIn(0f, 1f)
        val b = f[3].coerceIn(0f, 1f)
        if (r - l < 0.04f || b - t < 0.012f) return null
        if ((r - l) * (b - t) > 0.92f) return null
        return floatArrayOf(l, t, r, b)
    }

    /** Intersection over union of two boxes (l, t, r, b), 0..1. */
    fun iou(a: FloatArray, b: FloatArray): Float {
        val iw = minOf(a[2], b[2]) - maxOf(a[0], b[0])
        val ih = minOf(a[3], b[3]) - maxOf(a[1], b[1])
        if (iw <= 0f || ih <= 0f) return 0f
        val inter = iw * ih
        val union = (a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - inter
        return if (union <= 0f) 0f else inter / union
    }

    /** Share of [box] (l, t, r, b) that is covered by the [rects] (running text), 0..1. Rects are assumed not to overlap much. */
    fun coveredShare(box: FloatArray, rects: List<NRect>): Float {
        val area = (box[2] - box[0]) * (box[3] - box[1])
        if (area <= 0f) return 0f
        var sum = 0f
        for (q in rects) {
            val iw = minOf(box[2], q.r) - maxOf(box[0], q.l)
            val ih = minOf(box[3], q.b) - maxOf(box[1], q.t)
            if (iw > 0f && ih > 0f) sum += iw * ih
        }
        return (sum / area).coerceIn(0f, 1f)
    }

    /**
     * Confidence (0..100) of a local cut from what can be measured about it. [via] says how the cut was found:
     * "layout" (caption + rules / ink analysis, the reliable path), "ink" (ink only), "text" (text-layout fallback).
     * [edgeInk] is the share of dark pixels on each edge band (l, t, r, b): ink on the edge means the cut goes
     * through the drawing. Returns the score and the reasons that lowered it.
     */
    fun score(
        via: String, area: Float, edgeInk: FloatArray, textShare: Float, isEquation: Boolean,
    ): Pair<Int, List<String>> {
        var s = 100
        val why = ArrayList<String>()
        when (via) {
            "text" -> { s -= 25; why += "text-layout fallback" }
            "ink" -> { s -= 12; why += "no rules / caption anchor" }
        }
        if (area > 0.75f) { s -= 35; why += "covers most of the page" }
        else if (area < 0.004f) { s -= 40; why += "tiny" }
        val cuts = edgeInk.count { it > 0.012f }
        if (cuts > 0) { s -= minOf(2, cuts) * 20; why += "ink on the edge" }
        if (!isEquation) {
            if (textShare > 0.5f) { s -= 45; why += "mostly running text" }
            else if (textShare > 0.2f) { s -= 30; why += "contains running text" }
        }
        return s.coerceIn(0, 100) to why
    }

    /** Result of the picture check: [ok], and in words why not. */
    class CropVerdict(val ok: Boolean, val reason: String)

    /**
     * Visual QA of a finished crop ([inkShare] = share of non-white pixels, 0..1): a blank box, a tiny one or an absurdly
     * thin / stretched sliver is never put into a document. Equations are naturally wide and low, tables wide, figures not.
     */
    fun checkCrop(kind: String, width: Int, height: Int, inkShare: Float): CropVerdict {
        if (width < 24 || height < 16) return CropVerdict(false, "crop too small (${width}x$height)")
        if (inkShare < 0.0015f) return CropVerdict(false, "crop is blank (no ink)")
        val aspect = maxOf(width, height).toFloat() / minOf(width, height)
        val limit = when (kind) { "equation" -> 30f; "table" -> 16f; else -> 10f }
        if (aspect > limit) return CropVerdict(false, "crop is extremely thin or stretched (${width}x$height)")
        return CropVerdict(true, "ok")
    }

    /**
     * Which pages of a range are shown to the AI in this run. Pages already answered ([isCached]) are free and always
     * included; of the others, pages in [priority] (a caption in the text layer) come first, then the rest, up to
     * [budget]. Returns (pages to ask, in page order) and (pages left for the next run).
     */
    fun planDiscovery(pages: List<Int>, priority: Set<Int>, isCached: (Int) -> Boolean, budget: Int): Pair<List<Int>, List<Int>> {
        val free = pages.filter(isCached)
        val fresh = pages.filter { !isCached(it) }
        val ranked = fresh.filter { it in priority } + fresh.filter { it !in priority }
        val n = budget.coerceAtLeast(0)
        return (free + ranked.take(n)).sorted() to ranked.drop(n).sorted()
    }

    /** True when the model's whole answer is an empty JSON array (a real "nothing on this page"), not a broken answer. */
    fun isEmptyAnswer(text: String): Boolean =
        text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim().matches(Regex("^\\[\\s*]$"))

    /** Result of [completeBox]: the (possibly grown) box [l, t, r, b] and whether no side cuts through content any more. */
    class Completed(val box: IntArray, val complete: Boolean)

    /** A side cuts through a drawing when there is printed content just inside it AND just outside it (outside = null at the page edge). */
    fun sideCuts(inner: Float, outer: Float?): Boolean = outer != null && inner > 0.01f && outer > 0.01f

    /**
     * Visual completeness check against the real page. [inkAt] gives the share of printed pixels of a strip
     * (x0, y0, x1, y1), [textShareAt] the share of a strip that is running text. A side that cuts through content is
     * moved outwards (steps of 2 % of the page, at most 10 % in total, never into running text) until the content is
     * whole. [complete] is false when a side still cuts through content afterwards: such a cut must not be used.
     * [guardText]: text lines count as "running text" that is never entered. For a TABLE this is off: its cells are text
     * too (a long explanation column looks like a paragraph), so a cut through a row must still be grown.
     */
    fun completeBox(
        box: IntArray, w: Int, h: Int,
        inkAt: (Int, Int, Int, Int) -> Float, textShareAt: (Int, Int, Int, Int) -> Float,
        maxGrowFrac: Float = 0.10f, guardText: Boolean = true,
    ): Completed {
        val band = 3
        val b = box.copyOf()
        val stepX = maxOf(6, (w * 0.02f).toInt())
        val stepY = maxOf(6, (h * 0.02f).toInt())
        val limX = (w * maxGrowFrac).toInt()
        val limY = (h * maxGrowFrac).toInt()
        fun strips(side: Int): Pair<IntArray, IntArray?> = when (side) {
            0 -> intArrayOf(b[0], b[1], b[0] + band, b[3]) to (if (b[0] - band >= 0) intArrayOf(b[0] - band, b[1], b[0], b[3]) else null)
            1 -> intArrayOf(b[0], b[1], b[2], b[1] + band) to (if (b[1] - band >= 0) intArrayOf(b[0], b[1] - band, b[2], b[1]) else null)
            2 -> intArrayOf(b[2] - band, b[1], b[2], b[3]) to (if (b[2] + band <= w) intArrayOf(b[2], b[1], b[2] + band, b[3]) else null)
            else -> intArrayOf(b[0], b[3] - band, b[2], b[3]) to (if (b[3] + band <= h) intArrayOf(b[0], b[3], b[2], b[3] + band) else null)
        }
        fun cuts(side: Int): Boolean {
            val (inn, outside) = strips(side)
            val outer = outside?.let { if (guardText && textShareAt(it[0], it[1], it[2], it[3]) > 0.5f) 0f else inkAt(it[0], it[1], it[2], it[3]) }
            return sideCuts(inkAt(inn[0], inn[1], inn[2], inn[3]), outer)
        }
        for (round in 0 until 8) {
            var moved = false
            for (side in 0 until 4) {
                if (!cuts(side)) continue
                val g = intArrayOf(b[0], b[1], b[2], b[3])
                when (side) {
                    0 -> g[0] = b[0] - stepX
                    1 -> g[1] = b[1] - stepY
                    2 -> g[2] = b[2] + stepX
                    else -> g[3] = b[3] + stepY
                }
                if (g[0] < 0 || g[1] < 0 || g[2] > w || g[3] > h) continue
                if (box[0] - g[0] > limX || g[2] - box[2] > limX || box[1] - g[1] > limY || g[3] - box[3] > limY) continue
                // the strip that would be taken in must not be running text
                val strip = when (side) {
                    0 -> intArrayOf(g[0], b[1], b[0], b[3])
                    1 -> intArrayOf(b[0], g[1], b[2], b[1])
                    2 -> intArrayOf(b[2], b[1], g[2], b[3])
                    else -> intArrayOf(b[0], b[3], b[2], g[3])
                }
                if (guardText && textShareAt(strip[0], strip[1], strip[2], strip[3]) > 0.5f) continue
                b[side] = g[side]
                moved = true
            }
            if (!moved) break
        }
        return Completed(b, (0 until 4).none { cuts(it) })
    }
}
