package app.pdfreader.tts

/**
 * Reconstructs logical reading order from PDFium's left-to-right visual word order.
 * For RTL text, reverse the order of RTL word runs, but never reverse the words
 * inside an LTR run (technical terms such as "revision block" and "P&ID").
 */
internal object BidiSpeechOrder {
    private enum class Dir { RTL, LTR, NEUTRAL }

    fun visualWordsToLogical(words: List<String>): String {
        if (words.isEmpty()) return ""
        val dirs = words.map(::direction).toMutableList()
        // Numbers and punctuation inherit the nearest script direction. Prefer the
        // preceding visual word; this keeps a numeric marker attached to its RTL phrase.
        for (i in dirs.indices) {
            if (dirs[i] != Dir.NEUTRAL) continue
            val before = (i - 1 downTo 0).firstOrNull { dirs[it] != Dir.NEUTRAL }
            val after = (i + 1 until dirs.size).firstOrNull { dirs[it] != Dir.NEUTRAL }
            dirs[i] = when {
                before != null -> dirs[before]
                after != null -> dirs[after]
                else -> Dir.LTR
            }
        }
        data class Run(val dir: Dir, val words: MutableList<String>)
        val runs = mutableListOf<Run>()
        words.forEachIndexed { index, word ->
            val dir = dirs[index]
            val last = runs.lastOrNull()
            if (last == null || last.dir != dir) runs += Run(dir, mutableListOf(word))
            else last.words += word
        }
        return runs.asReversed().flatMap { run ->
            if (run.dir == Dir.RTL) run.words.asReversed() else run.words
        }.joinToString(" ")
    }

    /**
     * PDFium reorders text inside Persian lines per bidi segment. A neutral symbol between two Latin runs
     * ("&" in "P&ID", "-" in "P-125A") is treated as part of the RTL line, so the Latin pieces swap places and the
     * word comes out as "ID&P" / "125A-P". For a token made only of Latin letters, digits and symbols the real order is
     * simply left-to-right on the page, so the characters of [start, end) are put back in the order of their boxes.
     */
    internal fun repairLatinWord(word: String, boxes: Array<NRect?>, start: Int, end: Int): String {
        if (end - start < 3 || word.length != end - start) return word
        if (word.any { Character.getDirectionality(it).let { d ->
                d == Character.DIRECTIONALITY_RIGHT_TO_LEFT || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC } }) return word
        if (word.none { it in 'A'..'Z' || it in 'a'..'z' }) return word
        val idx = (start until end).toList()
        if (idx.any { boxes.getOrNull(it) == null }) return word
        val ordered = idx.sortedBy { (boxes[it]!!.l + boxes[it]!!.r) / 2f }
        val sb = StringBuilder(word.length)
        for (k in ordered) sb.append(word[k - start])
        return fixMirroredBrackets(sb.toString())
    }

    /** ")P&ID(" -> "(P&ID)" when a mirrored bracket pair wraps the whole token. */
    private fun fixMirroredBrackets(w: String): String {
        if (w.length < 3) return w
        val pairs = mapOf(')' to '(', ']' to '[', '}' to '{')
        val open = pairs[w.first()] ?: return w
        return if (w.last() == open && w.substring(1, w.length - 1).none { it in "()[]{}" }) {
            open.toString() + w.substring(1, w.length - 1) + w.first()
        } else w
    }

    private fun direction(word: String): Dir {
        var rtl = 0
        var ltr = 0
        word.forEach { ch ->
            when (Character.getDirectionality(ch)) {
                Character.DIRECTIONALITY_RIGHT_TO_LEFT,
                Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> rtl++
                Character.DIRECTIONALITY_LEFT_TO_RIGHT -> ltr++
            }
        }
        return when {
            rtl > ltr -> Dir.RTL
            ltr > 0 -> Dir.LTR
            else -> Dir.NEUTRAL
        }
    }
}
