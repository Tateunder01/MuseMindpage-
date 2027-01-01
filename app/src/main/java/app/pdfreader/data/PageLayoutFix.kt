package app.pdfreader.data

/** Deterministic clean-ups around figures, tables, headings and right-to-left text. */
object PageLayoutFix {
    private val CAPTION_SOURCE = Regex("(?i)^\\s*\\**\\s*(table|figure|fig\\.|شکل|جدول)\\s*[0-9۰-۹]+([.\\-–][0-9۰-۹]+)*")
    private val TERMINAL = ".!?؟۔"

    private fun labelish(line: String): Boolean {
        val t = line.trim()
        return t.isEmpty() || (t.length < 60 && t.last() !in TERMINAL &&
            !t.startsWith("- ") && !t.startsWith("• ") && !Regex("^\\d+[.)]\\s").containsMatchIn(t))
    }

    private fun headingish(line: String): Boolean {
        val t = line.trim()
        return t.isEmpty() || t.startsWith("#") || (t.startsWith("**") && t.endsWith("**")) ||
            Regex("^[0-9۰-۹]+(?:[.٫][0-9۰-۹]+)+\\s+\\S").containsMatchIn(t)
    }

    /**
     * Moves only a caption cluster that sits at the very top/bottom of a page's text away from that edge, so a
     * sentence running over the page break is seen and joined. Nothing is removed, only reordered. A short
     * continuation fragment next to the caption is not treated as a label: moving it would break the sentence
     * this is meant to save.
     */
    fun floatEdges(text: String): String {
        var lines = text.trim().lines()
        if (lines.size < 3) return text.trim()

        // Bottom: caption + its labels after an open-ended last body line.
        val bottomCaption = (maxOf(0, lines.size - 8) until lines.size)
            .lastOrNull { CAPTION_SOURCE.containsMatchIn(lines[it].trim()) }
        if (bottomCaption != null && bottomCaption > 0 &&
            lines.drop(bottomCaption + 1).all { labelish(it) }
        ) {
            val body = lines.take(bottomCaption)
            val lastBody = body.lastOrNull { it.isNotBlank() }?.trim().orEmpty()
            val openEnded = lastBody.isNotEmpty() && lastBody.last() !in TERMINAL + ":؛" &&
                !lastBody.startsWith("#") && !lastBody.startsWith("|") && !lastBody.startsWith("[[")
            if (openEnded) {
                val at = body.indexOfLast { it.isBlank() } + 1
                lines = body.take(at) + lines.drop(bottomCaption) + "" + body.drop(at)
            }
        }

        // Top: optional heading/labels, caption, then its labels, before the first body paragraph.
        val topCaption = (0 until minOf(8, lines.size))
            .firstOrNull { CAPTION_SOURCE.containsMatchIn(lines[it].trim()) }
        if (topCaption != null) {
            val before = lines.take(topCaption)
            val beforeSafe = before.all { line ->
                val t = line.trim()
                headingish(t) || (labelish(t) && t.firstOrNull()?.isLowerCase() != true &&
                    t.substringBefore(' ') !in setOf("و", "که", "را", "به", "از", "در", "با", "برای", "این", "آن"))
            }
            var end = topCaption + 1
            while (end < lines.size && labelish(lines[end])) end++
            if (beforeSafe && end < lines.size) {
                val rest = lines.drop(end)
                val at = rest.indexOfFirst { it.isBlank() }.let { if (it < 0) rest.size else it }
                lines = rest.take(at) + "" + lines.take(end) + rest.drop(at)
            }
        }
        return lines.joinToString("\n").trim()
    }

    private val NUMBERED_BOLD = Regex("^\\*\\*\\s*([0-9۰-۹]+(?:[.٫][0-9۰-۹]+)+\\s+[^*]{2,90}?)\\s*\\*\\*\\s*:?\\s*(.*)$")
    private val SENTENCE = Regex(
        "(?<![\\u0600-\\u06FF\\u200C])(است|هستند|کند|کنند|شود|شوند|دهد|دارد)(?![\\u0600-\\u06FF])" +
            "|\\b(is|are|shows?|lists?|summarizes?|gives?|presents?)\\b"
    )
    private fun latinDigits(t: String) = String(CharArray(t.length) { n -> val c = t[n]; if (c in '۰'..'۹') '0' + (c - '۰') else c })
    private val IMAGE = Regex("^\\[\\[img:(.+)\\|([^|\\]]+)]]$")

    /** Applied to a finished translation or handout just before it is laid out. */
    fun tidy(markdown: String): String {
        val hasPictures = markdown.contains("[[img:")
        val out = ArrayList<String>()
        for (line in markdown.lines()) {
            val t = line.trim()
            val heading = NUMBERED_BOLD.find(t)
            val cells = t.split(" | ").map { it.trim() }
            // Cells/labels of a pictured table written out as "a | b | c". Real prose that merely
            // contains pipes (long cells, sentence punctuation) is kept.
            val pipeRow = hasPictures && !t.startsWith("|") && cells.size >= 3 && t.length <= 180 &&
                cells.count { it.isNotEmpty() } >= 2 && cells.all { it.length <= 48 } &&
                cells.none { c -> c.any { it in "!?؟۔" } || (c.endsWith(".") && c.dropLast(1).any { it.isLetter() }) }
            when {
                // "11.6.2 Title" in bold with its text on the same line becomes a subheading and a paragraph.
                heading != null -> {
                    out += ""
                    out += "### " + heading.groupValues[1]
                    out += ""
                    if (heading.groupValues[2].isNotBlank()) out += heading.groupValues[2]
                }
                pipeRow -> Unit
                else -> out += line
            }
        }
        // A caption line next to its picture becomes the picture's own caption, centred under it.
        var i = 0
        while (i < out.size) {
            val img = IMAGE.find(out[i].trim())
            if (img != null) {
                val name = img.groupValues[2].trim()
                val starts = Regex("^[\\s*«(]*" + Regex.escape(name) + "(?![0-9]|\\.[0-9])")
                // A caption stands alone and has no verb; "Table 2 shows …" is a sentence and stays in the text.
                val at = (i - 3..i + 3).firstOrNull { k ->
                    if (k == i || k !in out.indices) return@firstOrNull false
                    val l = latinDigits(out[k].trim())
                    val alone = (k == 0 || out[k - 1].isBlank() || k - 1 == i) && (k == out.lastIndex || out[k + 1].isBlank() || k + 1 == i)
                    l.length <= 110 && alone && starts.containsMatchIn(l) && !SENTENCE.containsMatchIn(l) && (k > i || l.startsWith("**"))
                }
                if (at != null) {
                    val caption = out[at].replace("*", "").replace("|", " ").replace("]", ")").replace("«", "").replace("»", "").trim()
                    out[i] = "[[img:${img.groupValues[1]}|$caption]]"
                    out.removeAt(at)
                    if (at < i) i--
                }
            }
            i++
        }
        return out.joinToString("\n")
    }

    private val NUMBER = "[0-9۰-۹]+(?:[.,٫][0-9۰-۹]+)*(?:\\s?[-–]\\s?[0-9۰-۹]+(?:[.,٫][0-9۰-۹]+)*)?"
    private val UNIT = "(?:°[CF]|[kMG]?Pa[ga]?|psi[ga]?|m?bar[ga]?|[kMG]?Wh?|hp|rpm|[kM]?Hz|%|٪|cSt|cP|" +
        "[mck]?m(?:[²³23])?|[mk]g|ft|in|L|m)(?:\\s?/\\s?[a-zA-Z]+[²³]?|\\s[hs]⁻¹)?"
    private val MEASURE = Regex(
        "(?<![A-Za-z0-9\\u2066])(?:(?:[<>≤≥~±]\\s?)?$NUMBER\\s?$UNIT|$UNIT\\s?$NUMBER)(?![A-Za-z])"
    )

    /** Keeps "3000 kPag" (and a source-order "kPag 3000") in that order inside a right-to-left line. */
    fun isolateMeasures(text: String): String =
        if (text.none { it in '\u0600'..'\u06FF' }) text else MEASURE.replace(text) { "\u2066" + it.value + "\u2069" }
}
