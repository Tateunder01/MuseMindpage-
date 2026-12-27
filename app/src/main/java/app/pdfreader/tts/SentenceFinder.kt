package app.pdfreader.tts

/** The sentence under a tapped point of a PDF page, found from the character positions of the page. */
class SentencePick(val text: String, val top: Float, val bottom: Float)

object SentenceFinder {
    private const val MAX_CHARS = 1500

    /** [x] and [y] are fractions of the page width and height. */
    fun find(text: String, boxes: Array<NRect?>, x: Float, y: Float): SentencePick? {
        val n = minOf(text.length, boxes.size)
        if (n == 0) return null
        // The character under the finger, or the nearest one on the same line.
        var idx = -1
        var best = Float.MAX_VALUE
        for (i in 0 until n) {
            val b = boxes[i] ?: continue
            if (text[i].isWhitespace()) continue
            val h = b.b - b.t
            val dx = maxOf(0f, b.l - x, x - b.r)
            val dy = maxOf(0f, b.t - y, y - b.b)
            if (dy > h * 0.6f || dx > 0.05f) continue
            val d = dx + dy * 3f
            if (d < best) { best = d; idx = i }
        }
        if (idx < 0) return null

        fun nextSolid(from: Int): Char? {
            var i = from
            while (i < n) { if (!text[i].isWhitespace()) return text[i]; i++ }
            return null
        }

        fun terminator(i: Int): Boolean {
            val c = text[i]
            if (c == '!' || c == '?' || c == '\u061F' || c == '\u2026' || c == '\u06D4') return true
            if (c != '.') return false
            val next = text.getOrNull(i + 1) ?: return true
            if (!next.isWhitespace()) return false // 6.7, e.g., URLs
            val after = nextSolid(i + 1) ?: return true
            val prev = text.getOrNull(i - 1)
            if (prev != null && prev.isDigit() && after.isDigit()) return false
            // "Fig. 6", "e.g. this", "Dr. Smith": a short word before the dot, and no capital letter after it.
            var k = i - 1
            while (k >= 0 && text[k].isLetter()) k--
            val wordLen = i - 1 - k
            if (wordLen in 1..3 && text[k + 1].code < 0x0250 && !after.isUpperCase()) return false
            return true
        }

        // A new paragraph: a clear vertical gap, a jump back up (next column) or a bullet.
        fun paragraphBreakBefore(i: Int): Boolean {
            if (i <= 0 || i >= n) return false
            var j = i - 1
            var sawBreak = false
            while (j >= 0 && (text[j].isWhitespace() || boxes[j] == null)) {
                if (text[j] == '\n' || text[j] == '\r') sawBreak = true
                j--
            }
            if (j < 0 || !sawBreak) return false
            val a = boxes[j] ?: return false
            val b = boxes[i] ?: return false
            val h = a.b - a.t
            if (b.t - a.b > h * 0.8f) return true
            if (b.t < a.t - h * 2f) return true
            return text[i] == '\u2022' || text[i] == '\u25AA' || text[i] == '\u25CF'
        }

        var start = 0
        var i = idx
        while (i >= 1) {
            if (i - 1 < idx && terminator(i - 1)) { start = i; break }
            if (paragraphBreakBefore(i)) { start = i; break }
            i--
        }
        var end = n - 1
        i = idx
        while (i < n) {
            if (terminator(i)) { end = i; break }
            if (i + 1 < n && paragraphBreakBefore(i + 1)) { end = i; break }
            i++
        }
        while (start < end && text[start].isWhitespace()) start++
        if (end - start > MAX_CHARS) {
            start = maxOf(start, idx - MAX_CHARS / 2)
            end = minOf(end, idx + MAX_CHARS / 2)
        }

        var top = 1f
        var bottom = 0f
        for (k in start..end) {
            val b = boxes[k] ?: continue
            top = minOf(top, b.t)
            bottom = maxOf(bottom, b.b)
        }
        if (bottom <= top) return null
        val clean = text.substring(start, end + 1)
            .replace(Regex("(?<=\\p{L})-\\s*[\\r\\n]+\\s*(?=\\p{Ll})"), "")
            .replace(Regex("[\\u0002\\u00AD\\u200B\\r\\n]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (clean.count { it.isLetter() } < 2) return null
        return SentencePick(clean, top, bottom)
    }
}
