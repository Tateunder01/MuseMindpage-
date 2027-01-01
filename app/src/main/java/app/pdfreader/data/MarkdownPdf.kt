package app.pdfreader.data

import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextUtils
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import java.io.File
import java.io.FileOutputStream

/**
 * High-quality, local Markdown-to-PDF generator with clean typography,
 * native BiDi RTL handling (no text overlap), and rich local color accents.
 */
object MarkdownPdf {
    /** Next to every handout PDF: the logical text of each page, used by read-aloud instead of the PDF text layer. */
    const val SPEECH_SIDECAR_SUFFIX = ".speech.json"
    /** Width in pixels the book page is rendered at before a figure/table is cut out of it. */
    const val FIGURE_RENDER_WIDTH = 1200


    // Palette: Modern Teal & Slate for clean, readable study notes
    private const val COLOR_PRIMARY = 0xFF0F766E.toInt()      // Deep Teal for Headings
    private const val COLOR_PRIMARY_LIGHT = 0xFFF0FDFA.toInt()// Mint/Teal background
    private const val COLOR_PRIMARY_BORDER = 0xFF99F6E4.toInt()
    private const val COLOR_ACCENT = 0xFF0D9488.toInt()       // Vibrant Teal for bullets & bars
    private const val COLOR_H2 = 0xFF0369A1.toInt()           // Ocean Blue for Subheadings
    private const val COLOR_TEXT_MAIN = 0xFF334155.toInt()    // Slate 700 for Body
    private const val COLOR_TEXT_BOLD = 0xFF0F172A.toInt()    // Slate 900 for Bolds & Terms
    private const val COLOR_TEXT_MUTED = 0xFF64748B.toInt()   // Slate 500 for Meta/Footer
    private const val COLOR_BORDER = 0xFFE2E8F0.toInt()       // Light Slate border
    private const val COLOR_TABLE_HEADER = 0xFFF1F5F9.toInt() // Table header background
    private const val COLOR_TABLE_ALT = 0xFFF8FAFC.toInt()


    // ---- Text cleanup: the PDF is drawn as plain text, so LaTeX / markdown leftovers would show up literally ----

    private val displayMathRegex = Regex("""\$\$([^$]{1,2000}?)\$\$""")
    private val bracketMathRegex = Regex("""\\\[([\s\S]{1,2000}?)\\\]""")
    private val inlineMathRegex = Regex("""\$(?=\S)([^$\n]{1,200}?)(?<=\S)\$""")
    private val parenMathRegex = Regex("""\\\(([^\n]{1,200}?)\\\)""")
    private val bareFormulaRegex = Regex("""\\(?:d?frac|text|mathrm)\{[^\n]*""")
    private val italicRegex = Regex("""(?<![*\w])\*([^*\n]+)\*(?![*\w])""")
    private val quoteRegex = Regex("""(?m)^[ \t]*>[ \t]?""")

    /** Turns a LaTeX fragment (without its $ signs) into structured Unicode text: see [MathText]. */
    private fun latexToPlain(src: String): String = MathText.toPlain(src)

    private fun looksLikeMath(inner: String): Boolean =
        inner.any { it == '\\' || it == '_' || it == '^' || it == '{' || it == '=' }

    /** A line that is only a short bold phrase ("**9.15 Tank roofs**") is a heading, not a piece of the paragraph above. */
    internal fun isBoldHeadingLine(t: String): Boolean =
        t.length in 5..110 && t.startsWith("**") && t.endsWith("**") && t.indexOf("**", 2) == t.length - 2

    private val trailingHeading = Regex("""^(.+?[.!?؟:؛])\s+(\*\*\d+(?:\.\d+)*[.)]?\s[^*\n]{2,90}\*\*)$""")

    /** "... end of a sentence. **9.15 Tank roofs**": the numbered heading glued to the sentence before it gets its own line. */
    internal fun splitTrailingHeading(line: String): List<String> {
        val m = trailingHeading.find(line.trim()) ?: return listOf(line)
        return listOf(m.groupValues[1], m.groupValues[2])
    }

    private val leftoverMarker = Regex("\\[\\[(figure|table|equation):\\s*([^\\]\\n]{1,20}?)\\s*]]", RegexOption.IGNORE_CASE)

    /** Removes math markers (only where the content really is math) and stray markdown marks that PDF text cannot show. */
    internal fun cleanMarkdown(markdown: String): String {
        var t = markdown.replace("\r\n", "\n")
        // A display equation is its own block; each row of a multi-line equation is a line of its own.
        t = displayMathRegex.replace(t) { m ->
            if (looksLikeMath(m.groupValues[1])) "\n\n" + latexToPlain(m.groupValues[1]).replace("\n", "\n\n") + "\n\n" else m.value
        }
        t = bracketMathRegex.replace(t) { m -> "\n\n" + latexToPlain(m.groupValues[1]).replace("\n", "\n\n") + "\n\n" }
        t = inlineMathRegex.replace(t) { m -> if (looksLikeMath(m.groupValues[1])) latexToPlain(m.groupValues[1]) else m.value }
        t = parenMathRegex.replace(t) { latexToPlain(it.groupValues[1]) }
        t = bareFormulaRegex.replace(t) { latexToPlain(it.value) }   // a formula the model wrote without $ signs
        t = t.replace("`", "")
        // A marker that was never turned into a picture must not be printed as "[[figure: 5.3]]": it becomes a plain reference.
        val fa = t.any { it.code in 0x0600..0x06FF }
        t = leftoverMarker.replace(t) { m ->
            val w = when (m.groupValues[1].lowercase()) {
                "table" -> if (fa) "جدول" else "Table"
                "equation" -> if (fa) "رابطه" else "Equation"
                else -> if (fa) "شکل" else "Figure"
            }
            "($w ${m.groupValues[2].trim()})"
        }
        t = italicRegex.replace(t) { it.groupValues[1] }
        t = quoteRegex.replace(t, "")
        return t
    }

    /** Text size factor of the PDF for the font setting: "medium" 1.0, "large" 1.25, "xlarge" 1.5. */
    fun fontScale(code: String): Float = when (code) {
        "large" -> 1.25f
        "xlarge" -> 1.5f
        else -> 1f
    }

    fun render(markdown: String, outFile: File, title: String = "", rtl: Boolean = true, fontScale: Float = 1f): File {
        outFile.parentFile?.mkdirs()
        val doc = PdfDocument()
        val pageWidth = 595
        val pageHeight = 842
        val margin = 38f
        val contentWidth = (pageWidth - margin * 2).toInt()

        // Critical: Paint.textAlign MUST be LEFT for StaticLayout!
        // StaticLayout controls alignment internally using Layout.Alignment & TextDirectionHeuristics.
        fun paint(size: Float, bold: Boolean = false, colorInt: Int = COLOR_TEXT_MAIN, scaled: Boolean = true): TextPaint =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = if (scaled) size * fontScale else size
                typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
                color = colorInt
                textAlign = Paint.Align.LEFT
            }

        val bodyPaint = paint(10.5f, false, COLOR_TEXT_MAIN)
        val h1Paint = paint(13.5f, true, COLOR_PRIMARY)
        val h2Paint = paint(12f, true, COLOR_H2)
        val metaPaint = paint(8.5f, false, COLOR_TEXT_MUTED)
        val cellPaint = paint(9.5f, false, COLOR_TEXT_MAIN)
        val cellBoldPaint = paint(9.5f, true, COLOR_TEXT_BOLD)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
            color = COLOR_BORDER
        }

        var pageNum = 1
        // What is spoken: the paragraphs of every page in logical order, straight from the markdown. Reading the
        // finished PDF back instead means guessing the order of Persian and English words from glyph positions.
        val speechPages = ArrayList<StringBuilder>()
        fun speak(raw: CharSequence) {
            val t = raw.toString().replace("**", "").replace("\u2066", "").replace("\u2069", "").trim()
            if (t.isEmpty()) return
            while (speechPages.size < pageNum) speechPages.add(StringBuilder())
            speechPages[pageNum - 1].append(t).append("\n\n")
        }
        var page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
        var canvas = page.canvas
        var y = margin

        fun drawPageFooter() {
            val footerY = pageHeight - margin + 14f
            canvas.drawLine(margin, footerY - 8f, margin + contentWidth, footerY - 8f, borderPaint)
            val footerText = if (rtl) "صفحه $pageNum" else "Page $pageNum"
            val numW = metaPaint.measureText(footerText)
            canvas.drawText(footerText, margin + (contentWidth - numW) / 2f, footerY + 2f, metaPaint)
        }

        fun newPage() {
            drawPageFooter()
            doc.finishPage(page)
            pageNum++
            page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
            canvas = page.canvas
            y = margin
        }

        fun ensureSpace(needed: Float) {
            if (y + needed > pageHeight - margin - 20f) {
                newPage()
            }
        }

        // Formats Markdown bold (**word**) into SpannableStringBuilder locally
        fun parseSpannable(source: String): CharSequence {
            val rawText = if (rtl) PageLayoutFix.isolateMeasures(source) else source
            val sb = SpannableStringBuilder()
            var i = 0
            val len = rawText.length
            while (i < len) {
                val boldStart = rawText.indexOf("**", i)
                if (boldStart != -1) {
                    val boldEnd = rawText.indexOf("**", boldStart + 2)
                    if (boldEnd != -1) {
                        // Append text before bold
                        sb.append(rawText.substring(i, boldStart))
                        val spanStart = sb.length
                        val boldWord = rawText.substring(boldStart + 2, boldEnd)
                        sb.append(boldWord)
                        sb.setSpan(StyleSpan(Typeface.BOLD), spanStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.setSpan(ForegroundColorSpan(COLOR_TEXT_BOLD), spanStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        i = boldEnd + 2
                        continue
                    }
                }
                sb.append(rawText.substring(i))
                break
            }
            return sb
        }

        fun drawLayout(text: CharSequence, tp: TextPaint, spacingAfter: Float = 8f, record: Boolean = true) {
            if (text.isBlank()) return
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, tp, contentWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(2f, 1.25f)
                .setIncludePad(false)
                .setTextDirection(if (rtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR)
                .build()

            ensureSpace(layout.height + spacingAfter)
            if (record) speak(text.toString().removePrefix("▪ ").removePrefix("• "))
            canvas.save()
            canvas.translate(margin, y)
            layout.draw(canvas)
            canvas.restore()
            y += layout.height + spacingAfter
        }

        // A figure cut out of the source book: "[[img:<file>|<label>]]"
        fun drawFigure(marker: String) {
            val inner = marker.trim().removePrefix("[[img:").removeSuffix("]]")
            val path = inner.substringBeforeLast('|')
            val label = inner.substringAfterLast('|', "").trim()
            // Older markers carried only the number.
            val caption = if (label.isEmpty()) "" else if (label.first().isDigit()) (if (rtl) "شکل $label" else "Figure $label") else label
            val bmp = try { BitmapFactory.decodeFile(path) } catch (_: Throwable) { null }
            if (bmp == null || bmp.width <= 0 || bmp.height <= 0) {
                // The picture file is missing or unreadable: the reference is kept (never dropped without a trace).
                try { bmp?.recycle() } catch (_: Throwable) { }
                if (caption.isNotEmpty()) drawLayout("($caption)", metaPaint, 8f, record = false)
                return
            }
            // Natural size: a crop that was 1/3 of the book page stays about 1/3 of the width here, so small figures are
            // not blown up. A full-width crop takes 72% of the text width (95% for a table, which needs to stay readable).
            val isTable = label.startsWith("جدول") || label.startsWith("Table", ignoreCase = true)
            val maxW = contentWidth * (if (isTable) 0.95f else 0.72f)
            var w = (bmp.width * maxW / FIGURE_RENDER_WIDTH.toFloat()).coerceIn(contentWidth * 0.40f, maxW)
            var h = bmp.height * w / bmp.width
            // Tall pictures and tables keep more of their size (they used to shrink until the details were unreadable).
            val maxH = pageHeight * (if (isTable) 0.78f else 0.45f)
            if (h > maxH) { w = w * maxH / h; h = maxH }
            // The caption is measured first: picture and caption are one unit and never end up on two pages.
            val capText = if (rtl) PageLayoutFix.isolateMeasures(caption) else caption
            val capLayout = if (caption.isEmpty()) null else StaticLayout.Builder.obtain(capText, 0, capText.length, metaPaint, contentWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER) // centred under its picture
                .setLineSpacing(2f, 1.25f)
                .setIncludePad(false)
                .setTextDirection(if (rtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR)
                .build()
            val capH = (capLayout?.height ?: 0) + 12f
            val room = pageHeight - margin - 20f - y
            // Not enough room left: when most of the picture still fits it is scaled to fit (no near-empty page),
            // otherwise the whole unit moves to the next page.
            if (h + capH + 4f > room && room - capH - 4f >= h * 0.7f) {
                val fit = room - capH - 4f
                w = w * fit / h
                h = fit
            }
            ensureSpace(h + capH + 4f)
            val x = margin + (contentWidth - w) / 2f
            val dst = RectF(x, y, x + w, y + h)
            canvas.drawBitmap(bmp, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
            borderPaint.color = COLOR_BORDER
            borderPaint.strokeWidth = 1f
            canvas.drawRect(dst, borderPaint)
            y += h + 4f
            bmp.recycle()
            if (capLayout != null) {
                canvas.save()
                canvas.translate(margin, y)
                capLayout.draw(canvas)
                canvas.restore()
                y += capLayout.height + 8f
            } else y += 6f
        }

        // Draw an elegant, styled Section Header (## Heading)
        fun drawSectionHeader(headingText: String) {
            val clean = headingText.replace("**", "").trim()
            val textLayout = StaticLayout.Builder.obtain(clean, 0, clean.length, h1Paint, contentWidth - 28)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setTextDirection(if (rtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR)
                .build()

            val cardH = textLayout.height + 14f
            ensureSpace(cardH + 14f)
            speak(clean)

            // Background pill
            val cardRect = RectF(margin, y, margin + contentWidth, y + cardH)
            bgPaint.style = Paint.Style.FILL
            bgPaint.color = COLOR_PRIMARY_LIGHT
            canvas.drawRoundRect(cardRect, 8f, 8f, bgPaint)

            borderPaint.color = COLOR_PRIMARY_BORDER
            borderPaint.strokeWidth = 1f
            canvas.drawRoundRect(cardRect, 8f, 8f, borderPaint)

            // Right accent strip
            bgPaint.color = COLOR_ACCENT
            val stripW = 4f
            val stripRect = if (rtl) {
                RectF(margin + contentWidth - stripW, y, margin + contentWidth, y + cardH)
            } else {
                RectF(margin, y, margin + stripW, y + cardH)
            }
            canvas.drawRoundRect(stripRect, 4f, 4f, bgPaint)

            // Text
            canvas.save()
            val textX = if (rtl) margin + 10f else margin + 14f
            canvas.translate(textX, y + 7f)
            textLayout.draw(canvas)
            canvas.restore()

            y += cardH + 10f
        }

        // Draw Subheading (### Subheading)
        fun drawSubHeader(subText: String) {
            val clean = subText.replace("**", "").trim()
            val text = "▪ $clean"
            drawLayout(text, h2Paint, 6f)
        }

        // Draw Bullet point with colored symbol
        fun drawBullet(bulletText: String) {
            val clean = bulletText.trim()
            val charSeq = parseSpannable(clean)
            val fullText = SpannableStringBuilder("• ").apply {
                setSpan(ForegroundColorSpan(COLOR_ACCENT), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(StyleSpan(Typeface.BOLD), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append(charSeq)
            }
            drawLayout(fullText, bodyPaint, 5f)
        }

        // Numbered item ("1. text"): the number is the marker, no extra bullet in front of it.
        fun drawNumbered(itemText: String) {
            val m = Regex("^(\\d+)[.)]\\s+(.*)$").find(itemText.trim())
            val num = m?.groupValues?.get(1) ?: ""
            val body = m?.groupValues?.get(2) ?: itemText.trim()
            val full = SpannableStringBuilder("$num. ").apply {
                setSpan(ForegroundColorSpan(COLOR_ACCENT), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append(parseSpannable(body))
            }
            drawLayout(full, bodyPaint, 5f)
        }

        // Draw Table with colored header and clean borders
        fun drawTable(rows: List<List<String>>) {
            if (rows.isEmpty()) return
            val grid = MarkdownTables.resolve(rows)
            val cols = rows.maxOf { it.size }.coerceAtLeast(1)
            val pad = 5f
            // Allocate width by actual cell content instead of forcing every column
            // to the same width. This is important for engineering tables where a
            // short tag column sits beside long descriptions/specifications.
            val rawWeights = FloatArray(cols) { c ->
                val widest = grid.maxOf { gr ->
                    val cell = gr[c]
                    if (cell.covered || cell.colSpan > 1) 0f
                    else cellPaint.measureText(cell.text.replace("**", "").trim()).coerceAtMost(contentWidth * 0.72f)
                }
                widest.coerceAtLeast(42f)
            }
            val totalWeight = rawWeights.sum().coerceAtLeast(1f)
            val colWidths = FloatArray(cols) { c ->
                (contentWidth * rawWeights[c] / totalWeight).coerceAtLeast(contentWidth * 0.10f)
            }
            val widthScale = contentWidth / colWidths.sum().coerceAtLeast(1f)
            for (c in colWidths.indices) colWidths[c] *= widthScale
            fun columnLeft(c: Int): Float = colWidths.take(c).sum()
            fun spanWidth(c: Int, span: Int): Float = (c until minOf(cols, c + span)).sumOf { colWidths[it].toDouble() }.toFloat()

            // A cell that is part of a merged cell has no layout; a merged cell is as wide as all the columns it spans.
            fun layoutsOf(rowIdx: Int, isHeader: Boolean): Pair<List<StaticLayout?>, Float> {
                var rowH = 18f
                val layouts = mutableListOf<StaticLayout?>()
                val tp = if (isHeader) cellBoldPaint else cellPaint
                for (c in 0 until cols) {
                    val cell = grid[rowIdx][c]
                    if (cell.covered) { layouts += null; continue }
                    val cellContent = parseSpannable(cell.text)
                    val cellW = (spanWidth(c, cell.colSpan) - pad * 2).toInt().coerceAtLeast(20)
                    val lay = StaticLayout.Builder.obtain(cellContent, 0, cellContent.length, tp, cellW)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setTextDirection(if (rtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR)
                        .setIncludePad(false)
                        .build()
                    layouts += lay
                    // a cell that spans several rows does not force the height of its first row
                    if (cell.rowSpan == 1) rowH = maxOf(rowH, lay.height + pad * 2)
                }
                return layouts to rowH
            }

            fun paintRow(layouts: List<StaticLayout?>, rowH: Float, isHeader: Boolean, rowIdx: Int) {
                bgPaint.style = Paint.Style.FILL
                bgPaint.color = when {
                    isHeader -> COLOR_TABLE_HEADER
                    rowIdx % 2 == 1 -> COLOR_TABLE_ALT
                    else -> Color.WHITE
                }
                canvas.drawRect(margin, y, margin + contentWidth, y + rowH, bgPaint)
                borderPaint.color = COLOR_BORDER
                for (c in 0 until cols) {
                    val cell = grid[rowIdx][c]
                    if (cell.coveredLeft) continue // drawn by the merged cell to its left
                    val w = spanWidth(c, cell.colSpan)
                    val x = if (rtl) margin + contentWidth - columnLeft(c) - w else margin + columnLeft(c)
                    val lay = layouts[c]
                    if (lay != null) {
                        canvas.save()
                        canvas.translate(x + pad, y + pad)
                        lay.draw(canvas)
                        canvas.restore()
                    }
                    if (c > 0) {
                        val edge = if (rtl) x + w else x
                        canvas.drawLine(edge, y, edge, y + rowH, borderPaint)
                    }
                    // no line inside a cell that spans several rows
                    if (!cell.covered) canvas.drawLine(x, y, x + w, y, borderPaint)
                    val below = if (rowIdx + 1 < grid.size) grid[rowIdx + 1][c] else null
                    if (below == null || !(below.covered && !below.coveredLeft)) canvas.drawLine(x, y + rowH, x + w, y + rowH, borderPaint)
                }
                y += rowH
            }

            val limit = { pageHeight - margin - 20f }
            val (headLayouts, headH) = layoutsOf(0, true)
            for ((rowIdx, row) in rows.withIndex()) {
                val isHeader = (rowIdx == 0)
                val (layouts, rowH) = if (isHeader) headLayouts to headH else layoutsOf(rowIdx, false)
                val spoken = row.map { it.replace("**", "").trim() }.filter { it.isNotEmpty() && it != "<" && it != "^" }.joinToString("، ")
                if (isHeader) {
                    // The header is never left alone at the bottom of a page: it needs room for the first row too.
                    val nextH = if (rows.size > 1) layoutsOf(1, false).second else 0f
                    ensureSpace(rowH + nextH + 2f)
                    speak(spoken)
                    paintRow(layouts, rowH, true, rowIdx)
                    continue
                }
                if (y + rowH + 2f > limit()) {
                    // The table goes on the next page: the header row is repeated there (a row is never cut in half).
                    newPage()
                    if (headH + rowH + 2f <= limit() - y) paintRow(headLayouts, headH, true, 0)
                }
                speak(spoken)
                paintRow(layouts, rowH, false, rowIdx)
            }
            y += 12f
        }

        // Top Banner / Header Card on Page 1
        if (title.isNotBlank()) {
            val mainTitle = title.substringBefore('\n').trim()
            val subTitle = title.substringAfter('\n', "").trim()

            val bannerH = 56f
            val bannerRect = RectF(margin, y, margin + contentWidth, y + bannerH)

            // Gradient / Solid Teal Banner
            bgPaint.style = Paint.Style.FILL
            bgPaint.color = COLOR_PRIMARY
            canvas.drawRoundRect(bannerRect, 10f, 10f, bgPaint)

            val titleTextPaint = paint(14f, true, Color.WHITE, scaled = false)
            val subTextPaint = paint(9f, false, 0xFFCCFBF1.toInt(), scaled = false)

            val titleLayout = StaticLayout.Builder.obtain(mainTitle, 0, mainTitle.length, titleTextPaint, contentWidth - 24)
                .setMaxLines(1)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setTextDirection(if (rtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR)
                .build()

            canvas.save()
            canvas.translate(margin + 12f, y + 10f)
            titleLayout.draw(canvas)
            canvas.restore()

            if (subTitle.isNotBlank()) {
                val subLayout = StaticLayout.Builder.obtain(subTitle, 0, subTitle.length, subTextPaint, contentWidth - 24)
                    .setMaxLines(1)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setTextDirection(if (rtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR)
                    .build()
                canvas.save()
                canvas.translate(margin + 12f, y + 32f)
                subLayout.draw(canvas)
                canvas.restore()
            }

            y += bannerH + 16f
        }

        val lines = cleanMarkdown(PageLayoutFix.tidy(markdown)).split("\n")
        val para = StringBuilder()
        val tableBuf = mutableListOf<List<String>>()

        fun flushPara() {
            val t = para.toString().trim()
            if (t.isNotEmpty()) {
                drawLayout(parseSpannable(t), bodyPaint, 8f)
            }
            para.clear()
        }

        fun flushTable() {
            if (tableBuf.isNotEmpty()) {
                drawTable(tableBuf.toList())
                tableBuf.clear()
            }
        }

        fun isTableRow(s: String): Boolean {
            val t = s.trim()
            return t.startsWith("|") && t.indexOf('|', startIndex = 1) >= 0
        }

        fun isTableSep(s: String): Boolean =
            s.trim().matches(Regex("^\\|?[\\s:-]+\\|([\\s:-]+\\|)*[\\s:-]*\\|?$"))

        // Split only on unescaped pipes so a literal pipe inside a translated cell
        // does not create a phantom column.
        fun parseRow(s: String): List<String> {
            val raw = s.trim().removePrefix("|").removeSuffix("|")
            val cells = ArrayList<String>()
            val cell = StringBuilder()
            var escaped = false
            for (ch in raw) {
                when {
                    escaped -> { cell.append(ch); escaped = false }
                    ch == '\\' -> escaped = true
                    ch == '|' -> { cells += cell.toString().trim(); cell.clear() }
                    else -> cell.append(ch)
                }
            }
            if (escaped) cell.append('\\')
            cells += cell.toString().trim()
            return cells
        }

        for (raw in lines.flatMap { splitTrailingHeading(it) }) {
            val line = raw.trimEnd()
            val t = line.trim()

            if (isTableRow(t)) {
                if (!isTableSep(t)) {
                    flushPara()
                    tableBuf += parseRow(t)
                }
                continue
            }

            // Not a table line, flush pending table
            if (tableBuf.isNotEmpty()) {
                flushTable()
            }

            when {
                t.isEmpty() -> flushPara()
                t.startsWith("[[img:") && t.endsWith("]]") -> {
                    flushPara()
                    drawFigure(t)
                }
                t.startsWith("### ") -> {
                    flushPara()
                    drawSubHeader(t.removePrefix("### "))
                }
                t.startsWith("## ") -> {
                    flushPara()
                    drawSectionHeader(t.removePrefix("## "))
                }
                t.startsWith("# ") -> {
                    flushPara()
                    drawSectionHeader(t.removePrefix("# "))
                }
                t.startsWith("#### ") || t.startsWith("##### ") || t.startsWith("###### ") -> {
                    flushPara()
                    drawSubHeader(t.trimStart('#').trim())
                }
                t.startsWith("- ") || t.startsWith("* ") || t.startsWith("+ ") || t.startsWith("• ") -> {
                    flushPara()
                    drawBullet(t.drop(2))
                }
                t.matches(Regex("^\\d+[.)]\\s+.+")) -> {
                    flushPara()
                    drawNumbered(t)
                }
                isBoldHeadingLine(t) -> {
                    flushPara()
                    drawSubHeader(t)
                }
                t.startsWith("---") -> {
                    flushPara()
                    ensureSpace(16f)
                    borderPaint.color = COLOR_BORDER
                    canvas.drawLine(margin, y + 4f, margin + contentWidth, y + 4f, borderPaint)
                    y += 12f
                }
                else -> {
                    if (para.isNotEmpty()) para.append(' ')
                    para.append(t)
                }
            }
        }
        flushPara()
        flushTable()

        drawPageFooter()
        doc.finishPage(page)
        FileOutputStream(outFile).use { doc.writeTo(it) }
        try {
            while (speechPages.size < pageNum) speechPages.add(StringBuilder())
            val arr = org.json.JSONArray()
            for (sb in speechPages) arr.put(sb.toString().trim())
            File(outFile.path + SPEECH_SIDECAR_SUFFIX).writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Exception) { }
        doc.close()
        return outFile
    }
}
