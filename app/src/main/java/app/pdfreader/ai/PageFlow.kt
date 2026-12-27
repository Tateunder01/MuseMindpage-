package app.pdfreader.ai

/**
 * Sentences that run over a page break. Reading aloud and translation treat pages as separate units; these helpers
 * move the first (unfinished) sentence of a page onto the end of the previous page so that each unit is complete.
 * Everything here is local text logic (no AI).
 */
object PageFlow {
    private const val ENDERS = ".!?؟؛…:)»\"”’]"
    private val BULLET = Regex("^(?:[•▪■●◦\\-–—*]\\s|\\(?[0-9\\u0660-\\u0669\\u06F0-\\u06F9]{1,3}[.)]\\s|\\(?[A-Za-z][.)]\\s)")
    private val CAPTION = Regex("(?i)^(?:figure|fig\\.?|table|tab\\.?|شکل|جدول)\\s*[0-9\\u0660-\\u0669\\u06F0-\\u06F9]")
    private val ABBREV = setOf(
        "fig", "figs", "eq", "eqs", "no", "nos", "vs", "e.g", "i.e", "cf", "approx", "dr", "mr", "mrs", "ms", "prof",
        "st", "sec", "ch", "vol", "al", "ref", "refs", "min", "max", "temp",
    )
    private val CONNECT = setOf(
        "the", "a", "an", "of", "to", "in", "on", "at", "for", "and", "or", "but", "with", "by", "from", "as", "that",
        "which", "is", "are", "be", "been", "was", "were", "this", "these", "those", "its", "their", "than", "into",
        "between", "per", "via", "while", "when", "if", "not", "also", "can", "may", "should", "will", "would",
    )

    private fun lastLine(t: String): String = t.trimEnd().lines().lastOrNull()?.trim().orEmpty()

    /** The page's text stops in the middle of a sentence (no closing punctuation after running text). */
    fun endsOpen(text: String): Boolean {
        val last = lastLine(text)
        if (last.length < 18) return false
        if (last.startsWith("|") || last.startsWith("#") || last.startsWith("[[")) return false
        if (last.startsWith("**") && last.endsWith("**")) return false
        if (CAPTION.containsMatchIn(last)) return false
        if (last.last() in ENDERS) return false
        return last.split(Regex("\\s+")).size >= 4
    }

    /** [next] begins with the rest of the sentence that [prev] left open (and not with a heading, list item, table or caption). */
    fun startsContinuation(prev: String, next: String): Boolean {
        val lines = next.trimStart().lines()
        val first = lines.firstOrNull()?.trim().orEmpty()
        if (first.isEmpty()) return false
        if (first.startsWith("|") || first.startsWith("#") || first.startsWith("[[")) return false
        if (first.startsWith("**")) return false
        if (BULLET.containsMatchIn(first) || CAPTION.containsMatchIn(first)) return false
        val second = lines.getOrNull(1)
        // a short line followed by a blank line is a heading
        if (second != null && second.isBlank() && first.split(Regex("\\s+")).size <= 7 && first.last() !in ENDERS) return false
        val firstLetter = first.firstOrNull { it.isLetter() } ?: return false
        val prevLast = lastLine(prev)
        if (firstLetter in 'A'..'Z' || firstLetter in 'a'..'z') {
            if (firstLetter.isLowerCase()) return true
            val pe = prevLast.lastOrNull() ?: return false
            if (pe == ',' || pe == '-' || pe == '–' || pe == ';') return true
            val lastWord = prevLast.split(Regex("\\s+")).lastOrNull().orEmpty().trim(',', ';').lowercase()
            return lastWord in CONNECT
        }
        // Arabic script and other scripts have no capitals: the open tail plus plain running text is the signal.
        return true
    }

    private fun isAbbreviation(t: String, dot: Int): Boolean {
        var s = dot
        while (s > 0 && !t[s - 1].isWhitespace()) s--
        val w = t.substring(s, dot).trim('(', '"', '“', '«').lowercase()
        if (w.isEmpty()) return false
        if (w.length == 1 && w[0].isLetter()) return true
        return w in ABBREV
    }

    /**
     * The first sentence (or fragment) of [next], exactly as it stands at the start of the text (leading blanks included),
     * or null when no sensible end can be found within the first paragraph.
     */
    fun headFragment(next: String): String? {
        val t = next.trimStart()
        val offset = next.length - t.length
        val para = t.indexOf("\n\n").let { if (it < 0) t.length else it }
        val limit = minOf(para, 900)
        var i = 0
        while (i < limit) {
            val c = t[i]
            if (c == '.' || c == '!' || c == '?' || c == '؟' || c == '…' || c == '؛') {
                val n = t.getOrNull(i + 1)
                if (n == null || n.isWhitespace() || n in "\"”»)’]") {
                    if (c == '.' && isAbbreviation(t, i)) { i++; continue }
                    var end = i + 1
                    while (end < t.length && t[end] in "\"”»)’]") end++
                    return next.substring(0, offset + end)
                }
            }
            i++
        }
        // No sentence end in the first paragraph: the whole paragraph belongs to the unfinished sentence (if it is short).
        return if (para <= 900) next.substring(0, offset + para).takeIf { it.isNotBlank() } else null
    }

    /** Appends [head] to [tail]; a word split by a hyphen at the page break is joined again. */
    fun glue(tail: String, head: String): String {
        val a = tail.trimEnd()
        val h = head.trim()
        if (h.isEmpty()) return a
        if (a.length >= 2 && a.endsWith("-") && a[a.length - 2].isLetter() && h.first().isLowerCase()) return a.dropLast(1) + h
        return "$a $h"
    }
}
