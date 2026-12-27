package app.pdfreader.ai

import app.pdfreader.tts.NRect

/**
 * Finds the captions of a typed page and the picture that belongs to each. What is printed on the page minus the
 * running text is the pictures (with their labels); every picture belongs to the closest caption. Works for
 * captions below, above or beside the picture, and for figures standing side by side or next to a text column.
 */
object FigureCrop {
    /** One run of text on one line (a column gap ends it). Coordinates are fractions of the page. */
    class Segment(val text: String, val rect: NRect)

    class Caption(val segment: Segment, val isTable: Boolean, val label: String)

    class Box(val l: Int, val t: Int, val r: Int, val b: Int) {
        val w get() = r - l
        val h get() = b - t
        fun union(o: Box) = Box(minOf(l, o.l), minOf(t, o.t), maxOf(r, o.r), maxOf(b, o.b))
        fun gapX(o: Box) = maxOf(0, o.l - r, l - o.r)
        fun gapY(o: Box) = maxOf(0, o.t - b, t - o.b)
    }

    private val captionRx = Regex("(?i)^(figure|fig\\.?|table|tab\\.?|شکل|جدول)\\s*(\\d+(?:[.\\-–]\\d+)*)")
    private val verbRx = Regex("(?i)^[\\s\\u2003.:–—-]*((shows?|illustrates?|depicts?|presents?|lists?|summari[sz]es?|provides?|describes?|gives?)|(is|are|and)\\b)")
    private val labelStartRx = Regex("(?i)^(figure|fig\\.|table|tab\\.|شکل|جدول)\\d")
    private val headRx = Regex("^\\d{1,4}\\b|\\b\\d{1,4}$|\\|")

    fun digits(t: String): String = buildString(t.length) {
        for (c in t) append(if (c.isDigit()) '0' + c.digitToInt() else c)
    }

    /** Typical glyph height of the page (fraction of its height). */
    fun glyphHeight(boxes: Array<NRect?>): Float {
        val hs = boxes.mapNotNull { it?.let { b -> b.b - b.t } }.filter { it > 0f }.sorted()
        return if (hs.isEmpty()) 0.01f else hs[hs.size / 2]
    }

    /**
     * [aspect] is page height / page width. Lines are found by the running mean of the glyph centres (a start
     * anchored at the first glyph cuts through a line); a line is cut into segments at column gaps, and in front of
     * a caption label that follows another column on the same line. A wide gap (the em space after "Figure 8.1")
     * is kept in the text as \u2003: it tells a caption from a sentence that merely starts with "Table 8.1".
     */
    fun segments(text: String, boxes: Array<NRect?>, aspect: Float): List<Segment> {
        val h = glyphHeight(boxes)
        class Glyph(val c: Char, val box: NRect)
        val glyphs = ArrayList<Glyph>()
        for (i in 0 until minOf(text.length, boxes.size)) {
            val b = boxes[i] ?: continue
            if (!text[i].isWhitespace()) glyphs.add(Glyph(text[i], b))
        }
        glyphs.sortBy { it.box.t + it.box.b }
        val lines = ArrayList<ArrayList<Glyph>>()
        val means = ArrayList<Float>()
        for (g in glyphs) {
            val y = (g.box.t + g.box.b) / 2f
            var best = -1
            var bd = h * 0.55f
            for (i in maxOf(0, lines.size - 8) until lines.size) {
                val d = kotlin.math.abs(means[i] - y)
                if (d <= bd) { best = i; bd = d }
            }
            if (best < 0) { lines.add(arrayListOf(g)); means.add(y) }
            else { lines[best].add(g); means[best] = means[best] + (y - means[best]) / lines[best].size }
        }
        val out = ArrayList<Segment>()
        for (line in lines) {
            line.sortBy { it.box.l }
            val sb = StringBuilder()
            var l = 1f
            var t = 1f
            var r = 0f
            var b = 0f
            fun flush() {
                if (sb.isNotEmpty()) out.add(Segment(sb.toString(), NRect(l, t, r, b)))
                sb.setLength(0)
                l = 1f; t = 1f; r = 0f; b = 0f
            }
            for ((gi, g) in line.withIndex()) {
                val gap = g.box.l - r
                val ahead = digits(buildString { for (k in gi until minOf(line.size, gi + 9)) append(line[k].c) })
                val startsLabel = labelStartRx.containsMatchIn(ahead)
                if (sb.isNotEmpty() && (gap > h * aspect * 1.9f || (startsLabel && gap > h * aspect * 0.45f))) flush()
                else if (sb.isNotEmpty() && gap > h * aspect * 0.75f) sb.append('\u2003')
                else if (sb.isNotEmpty() && gap > h * aspect * 0.22f) sb.append(' ')
                sb.append(g.c)
                l = minOf(l, g.box.l); t = minOf(t, g.box.t); r = maxOf(r, g.box.r); b = maxOf(b, g.box.b)
            }
            flush()
        }
        return out.sortedBy { it.rect.t }
    }

    /**
     * "Figure 6.7 Good and bad ..." is a caption; "Figure 6.7 shows ..." and a line that ends a sentence with
     * "Table 8.2." are not. A caption has a real title, and either the wide gap after its number or air above/below it
     * (running text is leaded evenly).
     */
    fun captions(segments: List<Segment>): List<Caption> {
        val hs = segments.map { it.rect.b - it.rect.t }.sorted()
        val lh = if (hs.isEmpty()) 0.01f else hs[hs.size / 2]
        val out = ArrayList<Caption>()
        for (s in segments) {
            val text = digits(s.text.trim())
            val m = captionRx.find(text) ?: continue
            val rest = text.substring(m.range.last + 1)
            if (verbRx.containsMatchIn(rest)) continue
            if (rest.count { it.isLetter() } < 3) continue
            val wide = rest.firstOrNull() == '\u2003'
            var above: Float? = null
            var below: Float? = null
            for (o in segments) {
                if (o === s) continue
                if (minOf(o.rect.r, s.rect.r) - maxOf(o.rect.l, s.rect.l) <= 0f && kotlin.math.abs(o.rect.l - s.rect.l) > 0.02f) continue
                if (o.rect.b <= s.rect.t + 0.001f) { val d = s.rect.t - o.rect.b; if (above == null || d < above) above = d }
                else if (o.rect.t >= s.rect.b - 0.001f) { val d = o.rect.t - s.rect.b; if (below == null || d < below) below = d }
            }
            val lead = 0.75f * lh
            val airy = above == null || above > lead || below == null || below > lead
            if (!(wide || airy)) continue
            val word = m.groupValues[1].lowercase()
            out.add(
                Caption(
                    withWrappedLines(s, segments),
                    word.startsWith("tab") || word == "جدول",
                    m.groupValues[2].replace('-', '.').replace('–', '.'),
                ),
            )
        }
        return out
    }

    /** A caption that wraps: the lines directly under it, with the same left edge, are part of it. */
    private fun withWrappedLines(first: Segment, all: List<Segment>): Segment {
        val height = first.rect.b - first.rect.t
        var l = first.rect.l
        var r = first.rect.r
        var b = first.rect.b
        var text = first.text
        var lines = 0
        for (s in all) {
            if (lines >= 3) break
            if (s.rect.t < b - height * 0.3f || s.rect.t - b > height * 0.9f) continue
            if (kotlin.math.abs(s.rect.l - first.rect.l) > 0.012f || captionRx.containsMatchIn(digits(s.text))) continue
            l = minOf(l, s.rect.l)
            r = maxOf(r, s.rect.r)
            b = s.rect.b
            text += " " + s.text
            lines++
        }
        return Segment(text, NRect(l, first.rect.t, r, b))
    }

    /**
     * The rows of a table that stands under its [caption], found from the text alone: lines with two or more cells
     * (a column gap splits a line into segments), plus short single cells that wrap a row. Stops at the first running
     * text, heading or blank stretch. Returns the box of those rows (without the caption) or null.
     */
    fun tableRows(segments: List<Segment>, caption: Caption, glyph: Float): app.pdfreader.tts.NRect? {
        val cap = caption.segment.rect
        val below = segments.filter { s ->
            s.rect.t >= cap.b - 0.002f && s.rect.b < 0.94f &&
                !(s.rect.l >= cap.l - 0.005f && s.rect.r <= cap.r + 0.005f && s.rect.t <= cap.b + 0.002f)
        }.sortedBy { (it.rect.t + it.rect.b) / 2f }
        val lines = ArrayList<ArrayList<Segment>>()
        var lineY = -1f
        for (s in below) {
            val y = (s.rect.t + s.rect.b) / 2f
            if (lines.isEmpty() || y - lineY > glyph * 0.7f) { lines.add(ArrayList()); lineY = y }
            lines.last().add(s)
        }
        var l = 1f; var t = 1f; var r = 0f; var b = 0f
        var prevBottom = cap.b
        var rows = 0
        var multi = 0
        for (line in lines) {
            val top = line.minOf { it.rect.t }
            val bottom = line.maxOf { it.rect.b }
            if (top - prevBottom > glyph * (if (rows == 0) 4f else 2.6f)) break
            val cells = line.size
            val width = line.maxOf { it.rect.r } - line.minOf { it.rect.l }
            val words = line.sumOf { s -> s.text.split(' ').count { it.isNotBlank() } }
            if (cells >= 2) {
                if (captions(line).isNotEmpty()) break
            } else {
                // A lone line: only a short wrapped cell directly under a row belongs to the table.
                if (multi == 0 || width >= 0.3f || words >= 8 || top - prevBottom > glyph * 1.6f) break
            }
            if (cells >= 2) multi++
            rows++
            for (s in line) { l = minOf(l, s.rect.l); t = minOf(t, s.rect.t); r = maxOf(r, s.rect.r); b = maxOf(b, s.rect.b) }
            prevBottom = bottom
        }
        if (multi < 2 || rows < 2) return null
        return app.pdfreader.tts.NRect(l, t, r, b)
    }

    /** A horizontal rule printed on the page: pixel rows [y0, y1), from x0 to x1. */
    class Rule(val y0: Int, val y1: Int, val x0: Int, val x1: Int)

    /**
     * Pixel box [l, t, r, b] of the table whose [cap]tion stands on top of it: the caption and the chain of equally
     * wide rules below it (top rule, rule under the header, closing rule). The chain stops at another caption and at
     * running text, so the box never reaches into the next paragraph or the next table. Null when the table has no rules.
     */
    fun tableRegion(
        cap: Caption, caps: List<Caption>, bodies: List<NRect>, rules: List<Rule>, w: Int, h: Int, glyphPx: Float,
    ): IntArray? {
        val ct = cap.segment.rect.t * h
        val cb = cap.segment.rect.b * h
        val cl = cap.segment.rect.l * w
        val first = rules.firstOrNull { it.y0 >= cb - 3 && it.y0 - cb <= glyphPx * 7 && it.x0 <= cl + 0.03f * w }
            ?: return tableRegionAbove(cap, caps, bodies, rules, w, h, glyphPx)
        val chain = arrayListOf(first)
        val others = caps.filter { it !== cap }.map { it.segment.rect }
        val tw = first.x1 - first.x0
        for (r in rules) {
            val last = chain.last()
            if (r.y0 <= last.y1 + 4) continue
            if (kotlin.math.abs(r.x0 - first.x0) > 10 || kotlin.math.abs(r.x1 - first.x1) > 10) continue
            if (others.any { it.t * h >= last.y1 && it.t * h <= r.y0 && it.r * w > first.x0 && it.l * w < first.x1 }) break
            val inside = bodies.filter { it.t * h > last.y1 && it.b * h < r.y0 && it.r * w > first.x0 && it.l * w < first.x1 }
            // Running text: lines sticking out of the table, or a stack of full-width lines (a paragraph).
            if (inside.any { it.l * w < first.x0 - 10 || it.r * w > first.x1 + 10 }) break
            val wide = inside.filter { (it.r - it.l) * w > 0.8f * tw }.sortedBy { it.t }
            if ((0 until wide.size - 1).any { wide[it + 1].t - wide[it].b < 0.8f * glyphPx / h }) break
            if (r.y0 - first.y1 > 0.8f * h) break
            chain.add(r)
        }
        if (chain.size < 2) return null
        val x0 = minOf(first.x0.toFloat(), cap.segment.rect.l * w, chain.minOf { it.x0 }.toFloat())
        val x1 = maxOf(first.x1.toFloat(), cap.segment.rect.r * w, chain.maxOf { it.x1 }.toFloat())
        return intArrayOf(x0.toInt(), ct.toInt(), x1.toInt(), chain.last().y1)
    }

    /** The same for a table whose caption stands BELOW it: the chain of equally wide rules above the caption. */
    private fun tableRegionAbove(
        cap: Caption, caps: List<Caption>, bodies: List<NRect>, rules: List<Rule>, w: Int, h: Int, glyphPx: Float,
    ): IntArray? {
        val ct = cap.segment.rect.t * h
        val cb = cap.segment.rect.b * h
        val cl = cap.segment.rect.l * w
        val last = rules.lastOrNull { it.y1 <= ct + 3 && ct - it.y1 <= glyphPx * 7 && it.x0 <= cl + 0.03f * w } ?: return null
        val chain = arrayListOf(last)
        val others = caps.filter { it !== cap }.map { it.segment.rect }
        val tw = last.x1 - last.x0
        for (r in rules.reversed()) {
            val lowest = chain.last()
            if (r.y1 >= lowest.y0 - 4) continue
            if (kotlin.math.abs(r.x0 - last.x0) > 10 || kotlin.math.abs(r.x1 - last.x1) > 10) continue
            if (others.any { it.b * h <= lowest.y0 && it.b * h >= r.y1 && it.r * w > last.x0 && it.l * w < last.x1 }) break
            val inside = bodies.filter { it.t * h > r.y1 && it.b * h < lowest.y0 && it.r * w > last.x0 && it.l * w < last.x1 }
            if (inside.any { it.l * w < last.x0 - 10 || it.r * w > last.x1 + 10 }) break
            val wide = inside.filter { (it.r - it.l) * w > 0.8f * tw }.sortedBy { it.t }
            if ((0 until wide.size - 1).any { wide[it + 1].t - wide[it].b < 0.8f * glyphPx / h }) break
            if (last.y1 - r.y0 > 0.8f * h) break
            chain.add(r)
        }
        if (chain.size < 2) return null
        val top = chain.last()
        val x0 = minOf(last.x0.toFloat(), cap.segment.rect.l * w, chain.minOf { it.x0 }.toFloat())
        val x1 = maxOf(last.x1.toFloat(), cap.segment.rect.r * w, chain.maxOf { it.x1 }.toFloat())
        return intArrayOf(x0.toInt(), top.y0, x1.toInt(), cb.toInt())
    }

    /** Connected pieces of [ink]; cells up to [reach] apart count as connected. */
    private fun components(ink: BooleanArray, cols: Int, rows: Int, reach: Int): List<Box> {
        val seen = BooleanArray(ink.size)
        val parts = ArrayList<Box>()
        val stack = IntArray(ink.size)
        for (start in ink.indices) {
            if (!ink[start] || seen[start]) continue
            var top = 0
            stack[top++] = start
            seen[start] = true
            var l = cols; var t = rows; var r = 0; var b = 0
            while (top > 0) {
                val c = stack[--top]
                val x = c % cols
                val y = c / cols
                l = minOf(l, x); t = minOf(t, y); r = maxOf(r, x + 1); b = maxOf(b, y + 1)
                for (yy in maxOf(0, y - reach)..minOf(rows - 1, y + reach)) {
                    for (xx in maxOf(0, x - reach)..minOf(cols - 1, x + reach)) {
                        val d = yy * cols + xx
                        if (ink[d] && !seen[d]) { seen[d] = true; stack[top++] = d }
                    }
                }
            }
            parts.add(Box(l, t, r, b))
        }
        return parts
    }

    /**
     * The picture of every figure caption in [figCaps] (grid cells). [ink] has body text, captions and tables already
     * cleared. A piece of ink belongs to the nearest caption BELOW it, unless text, another caption or a table lies in
     * between; only a piece with no caption below goes to a caption above it. [capBoxes] are all captions of the page
     * (the same objects as in [figCaps]). Returns the pictures without their captions (null where nothing was found).
     */
    fun findFigures(
        ink: BooleanArray, cols: Int, rows: Int, figCaps: List<Box>,
        bodyBoxes: List<Box>, tableBoxes: List<Box>, capBoxes: List<Box>,
    ): List<Box?> {
        val parts = components(ink, cols, rows, maxOf(2, cols / 75))
        val blockers = bodyBoxes + tableBoxes + capBoxes
        fun blocked(top: Box, bottom: Box, self: Box): Boolean {
            for (bx in blockers) {
                if (bx === self) continue
                if (bx.t >= top.b - 1 && bx.b <= bottom.t + 1 && minOf(bx.r, top.r) > maxOf(bx.l, top.l)) return true
            }
            return false
        }
        fun cost(p: Box, i: Int): Int? {
            val c = figCaps[i]
            val ov = maxOf(0, minOf(p.r, c.r) - maxOf(p.l, c.l))
            val aside = if (ov * 2 >= minOf(p.w, c.w)) 0 else cols / 12
            if (c.t >= p.b - 2) {
                if (blocked(p, c, c)) return null
                return p.gapY(c) + p.gapX(c) * 2 + aside
            }
            if (c.b <= p.t + 2) {
                if (blocked(c, p, c)) return null
                return p.gapY(c) + p.gapX(c) * 2 + aside + rows / 3
            }
            return null
        }
        // (index, cost) of the owner: captions below first, a caption above only when none lies below.
        fun owner(p: Box): Pair<Int, Int> {
            var best = -1; var bc = Int.MAX_VALUE
            var above = -1; var ac = Int.MAX_VALUE
            for (i in figCaps.indices) {
                val c = cost(p, i) ?: continue
                if (figCaps[i].t >= p.b - 2) { if (c < bc) { bc = c; best = i } } else if (c < ac) { ac = c; above = i }
            }
            return if (best >= 0) best to bc else above to ac
        }
        val result = ArrayList<Box?>()
        for (i in figCaps.indices) {
            var found: Box? = null
            for (p in parts) {
                if (p.h < rows / 25 || p.w < cols / 12) continue
                val (o, c) = owner(p)
                if (o != i || c > rows * 3 / 4) continue
                found = found?.union(p) ?: p
            }
            var picture: Box? = found
            val start = found
            if (start != null) {
                // Add its small pieces (labels, arrow heads) that lie close by.
                var cur: Box = start
                val join = cols / 20
                var changed = true
                while (changed) {
                    changed = false
                    for (p in parts) {
                        if (p.gapX(cur) > join || p.gapY(cur) > join || owner(p).first != i) continue
                        val u = cur.union(p)
                        if (u.l != cur.l || u.t != cur.t || u.r != cur.r || u.b != cur.b) { cur = u; changed = true }
                    }
                }
                picture = cur
            }
            result.add(picture)
        }
        return result
    }

    /** Running text, headings of a text column and the running head: everything that is certainly not a picture. */
    fun bodyText(segments: List<Segment>, captions: List<Caption>, h: Float): List<NRect> {
        val free = segments.filter { s ->
            captions.none { c ->
                s.rect.l >= c.segment.rect.l - 0.005f && s.rect.r <= c.segment.rect.r + 0.005f &&
                    s.rect.t >= c.segment.rect.t - 0.002f && s.rect.b <= c.segment.rect.b + 0.002f
            }
        }
        val body = free.filter { s ->
            s.rect.r - s.rect.l >= 0.28f && s.text.split(' ').count { it.isNotBlank() } >= 6
        }.toMutableList()
        var changed = true
        while (changed) {
            changed = false
            for (s in free) {
                if (s in body) continue
                val joins = body.any { p ->
                    val near = maxOf(0f, p.rect.t - s.rect.b, s.rect.t - p.rect.b) <= h * 6f
                    // Short last lines and headings share the left edge of their column.
                    val aligned = near && kotlin.math.abs(s.rect.l - p.rect.l) < 0.015f
                    val onLine = kotlin.math.abs((s.rect.t + s.rect.b) - (p.rect.t + p.rect.b)) / 2f < h * 0.7f
                    val sameLine = onLine && s.rect.l > p.rect.r && s.rect.l - p.rect.r < 0.05f
                    // The bullet or number in front of a text line belongs to it.
                    val bullet = onLine && s.rect.r <= p.rect.l + 0.002f && p.rect.l - s.rect.r < 0.04f && s.text.trim().length <= 3
                    aligned || sameLine || bullet
                }
                if (joins) { body.add(s); changed = true }
            }
        }
        val out = body.mapTo(ArrayList()) { it.rect }
        // Running head, together with the bar often printed next to the page number.
        for (s in free) {
            if (s.rect.t < 0.12f && headRx.containsMatchIn(digits(s.text.trim()))) {
                out.add(NRect(s.rect.l, (s.rect.t - h * 2f).coerceAtLeast(0f), s.rect.r, s.rect.b + h * 2f))
            }
        }
        return out
    }

    /**
     * [ink] is a grid (width [cols], height [rows]) of the printed cells with body text, captions and page
     * margins already cleared. [captions] are all captions of the page in grid cells; [target] is an index
     * into it. Returns the picture (without the caption) or null.
     */
    fun find(
        ink: BooleanArray, cols: Int, rows: Int, captions: List<Box>, target: Int,
        captionAbove: List<Boolean> = emptyList(),
    ): Box? {
        if (target !in captions.indices || ink.size != cols * rows) return null
        // Connected pieces; cells up to [reach] apart count as connected.
        val reach = maxOf(2, cols / 75)
        val seen = BooleanArray(ink.size)
        val parts = ArrayList<Box>()
        val stack = IntArray(ink.size)
        for (start in ink.indices) {
            if (!ink[start] || seen[start]) continue
            var top = 0
            stack[top++] = start
            seen[start] = true
            var l = cols; var t = rows; var r = 0; var b = 0
            while (top > 0) {
                val c = stack[--top]
                val x = c % cols
                val y = c / cols
                l = minOf(l, x); t = minOf(t, y); r = maxOf(r, x + 1); b = maxOf(b, y + 1)
                for (yy in maxOf(0, y - reach)..minOf(rows - 1, y + reach)) {
                    for (xx in maxOf(0, x - reach)..minOf(cols - 1, x + reach)) {
                        val d = yy * cols + xx
                        if (ink[d] && !seen[d]) { seen[d] = true; stack[top++] = d }
                    }
                }
            }
            parts.add(Box(l, t, r, b))
        }
        fun distance(p: Box, c: Box, above: Boolean): Int {
            // A figure has its caption under it, a table on top: a picture on the wrong side is taken only if nothing else claims it.
            val below = if (above) (if (p.b <= c.t) rows / 4 else 0) else (if (p.t >= c.b) rows / 4 else 0)
            val overlap = maxOf(0, minOf(p.r, c.r) - maxOf(p.l, c.l))
            val aside = if (overlap * 2 >= minOf(p.w, c.w)) 0 else cols / 12
            return p.gapY(c) + p.gapX(c) * 2 + below + aside
        }
        fun above(i: Int) = captionAbove.getOrElse(i) { false }
        fun owner(p: Box) = captions.indices.minByOrNull { distance(p, captions[it], above(it)) } ?: -1
        var found: Box? = null
        for (p in parts) {
            // Specks, rules and bullets alone are not pictures.
            if (p.h < rows / 25 || p.w < cols / 12) continue
            if (owner(p) != target || distance(p, captions[target], above(target)) > rows / 2) continue
            found = found?.union(p) ?: p
        }
        var picture = found ?: return null
        // Add its small pieces (labels, arrow heads) that lie close by.
        val join = cols / 20
        var changed = true
        while (changed) {
            changed = false
            for (p in parts) {
                if (p.gapX(picture) > join || p.gapY(picture) > join || owner(p) != target) continue
                val u = picture.union(p)
                if (u.l != picture.l || u.t != picture.t || u.r != picture.r || u.b != picture.b) {
                    picture = u
                    changed = true
                }
            }
        }
        return picture
    }

    /**
     * Does [region] hold drawings (symbols, pictures)? [ink] must have all text, including every table cell, cleared.
     * Thin rules and the frame of a grid are not drawings.
     */
    fun hasDrawings(ink: BooleanArray, cols: Int, rows: Int, region: Box): Boolean {
        val l = region.l.coerceIn(0, cols); val r = region.r.coerceIn(0, cols)
        val t = region.t.coerceIn(0, rows); val b = region.b.coerceIn(0, rows)
        if (r - l < 4 || b - t < 4) return false
        val seen = BooleanArray(ink.size)
        val stack = IntArray(ink.size)
        val regionArea = (r - l).toLong() * (b - t)
        var drawings = 0
        for (y0 in t until b) for (x0 in l until r) {
            val start = y0 * cols + x0
            if (!ink[start] || seen[start]) continue
            var top = 0
            stack[top++] = start
            seen[start] = true
            var bl = x0; var bt = y0; var br = x0 + 1; var bb = y0 + 1
            var count = 0
            while (top > 0) {
                val c = stack[--top]
                val x = c % cols
                val y = c / cols
                count++
                bl = minOf(bl, x); bt = minOf(bt, y); br = maxOf(br, x + 1); bb = maxOf(bb, y + 1)
                for (yy in maxOf(t, y - 1)..minOf(b - 1, y + 1)) for (xx in maxOf(l, x - 1)..minOf(r - 1, x + 1)) {
                    val d = yy * cols + xx
                    if (ink[d] && !seen[d]) { seen[d] = true; stack[top++] = d }
                }
            }
            val w = br - bl
            val h = bb - bt
            if (w < cols / 60 || h < rows / 60) continue          // specks and thin rules
            if (w > h * 12 || h > w * 12) continue                // long lines
            val area = w.toLong() * h
            if (area * 10 > regionArea && count * 100L < area * 15) continue // the frame of a grid
            drawings++
        }
        return drawings >= 2
    }
}
