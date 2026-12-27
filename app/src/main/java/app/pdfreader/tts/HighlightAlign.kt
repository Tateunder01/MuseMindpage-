package app.pdfreader.tts

/**
 * Chooses, for every sentence of the TRANSLATED text that is spoken, the sentence of the SOURCE page it should
 * highlight. Translated and source sentences rarely correspond one to one, so the match is made by position.
 *
 * Both sides are given as paragraphs, each paragraph a list of sentence lengths. When the number of paragraphs is the
 * same on both sides (the usual case: the translator keeps paragraph boundaries) every sentence is matched only inside
 * its own paragraph, so an error can never grow beyond one paragraph. Otherwise the match is made over the whole page.
 * Only the text that is really spoken takes part: tables and diagram labels are not in the source list, so they can
 * no longer be picked.
 */
object HighlightAlign {
    /** Index (in the flattened source sentences) for every flattened translated sentence; -1 when there is no source. */
    fun map(
        dst: List<IntArray>,
        src: List<IntArray>,
        dstKeys: List<Set<String>> = emptyList(),
        srcKeys: List<Set<String>> = emptyList(),
    ): IntArray {
        val dstCount = dst.sumOf { it.size }
        val srcCount = src.sumOf { it.size }
        val out = IntArray(dstCount) { -1 }
        if (dstCount == 0 || srcCount == 0) return out

        if (dst.size == src.size) {
            var di = 0
            var srcBase = 0
            for (p in dst.indices) {
                val d = dst[p]
                val s = src[p]
                if (s.isEmpty()) {
                    // Nothing to point at in this paragraph: stay on the previous source sentence.
                    for (k in d.indices) out[di++] = (srcBase - 1).coerceAtLeast(0)
                    continue
                }
                val local = match(d, s, slice(dstKeys, di, d.size), slice(srcKeys, srcBase, s.size))
                for (k in d.indices) out[di++] = srcBase + local[k]
                srcBase += s.size
            }
            return out
        }
        return match(
            dst.flatMap { it.toList() }.toIntArray(), src.flatMap { it.toList() }.toIntArray(),
            slice(dstKeys, 0, dstCount), slice(srcKeys, 0, srcCount),
        )
    }

    /** Numbers and Latin terms survive translation: they tie a translated sentence to its source sentence. */
    fun keys(sentence: String): Set<String> {
        val ascii = String(CharArray(sentence.length) { i ->
            val c = sentence[i]
            when {
                c.isDigit() -> '0' + c.digitToInt()
                c == '\u066B' -> '.'
                else -> c.lowercaseChar()
            }
        })
        return Regex("[a-z0-9]+(?:[.&/-][a-z0-9]+)*").findAll(ascii)
            .map { it.value }.filter { it.length >= 2 || it[0].isDigit() }.toSet()
    }

    private fun slice(k: List<Set<String>>, from: Int, size: Int): List<Set<String>> =
        if (from + size <= k.size) k.subList(from, from + size) else emptyList()

    /** Order-preserving best match by position and shared anchors; plain position match when nothing is shared. */
    private fun match(d: IntArray, s: IntArray, dk: List<Set<String>>, sk: List<Set<String>>): IntArray {
        val shared = dk.size == d.size && sk.size == s.size && dk.any { a -> sk.any { b -> a.any { it in b } } }
        if (!shared || d.isEmpty() || s.isEmpty()) return byShare(d, s)
        val dTotal = d.sumOf { it + 1 }.toDouble()
        val sTotal = s.sumOf { it + 1 }.toDouble()
        val sEnd = DoubleArray(s.size)
        var acc = 0
        for (j in s.indices) { acc += s[j] + 1; sEnd[j] = acc / sTotal }
        // A key found in many source sentences says little.
        val freq = HashMap<String, Int>()
        for (set in sk) for (k in set) freq[k] = (freq[k] ?: 0) + 1
        val back = Array(d.size) { IntArray(s.size) }
        var prev = DoubleArray(s.size)
        var dAcc = 0
        for (i in d.indices) {
            val mid = (dAcc + (d[i] + 1) / 2.0) / dTotal
            dAcc += d[i] + 1
            val cur = DoubleArray(s.size)
            var bestJ = 0
            for (j in s.indices) {
                if (prev[j] < prev[bestJ]) bestJ = j
                val lo = if (j == 0) 0.0 else sEnd[j - 1]
                val off = maxOf(0.0, lo - mid, mid - sEnd[j]) * 4.0 + kotlin.math.abs(mid - (lo + sEnd[j]) / 2.0)
                var bonus = 0.0
                for (k in dk[i]) if (k in sk[j]) bonus += 0.6 / (freq[k] ?: 1)
                cur[j] = prev[bestJ] + off * 3.0 - minOf(bonus, 1.5)
                back[i][j] = bestJ
            }
            prev = cur
        }
        var j = 0
        for (q in s.indices) if (prev[q] < prev[j]) j = q
        val out = IntArray(d.size)
        for (i in d.indices.reversed()) { out[i] = j; j = back[i][j] }
        return out
    }

    /** Position-by-share match: the middle of each translated sentence, as a share of the whole, picks the source sentence. */
    private fun byShare(d: IntArray, s: IntArray): IntArray {
        val srcCum = LongArray(s.size)
        var acc = 0L
        for (q in s.indices) { acc += s[q] + 1; srcCum[q] = acc }
        val dstTotal = d.sumOf { it + 1 }.coerceAtLeast(1)
        var dstAcc = 0
        return IntArray(d.size) { i ->
            val mid = (dstAcc + (d[i] + 1) / 2.0) / dstTotal
            dstAcc += d[i] + 1
            var j = s.lastIndex
            for (q in s.indices) {
                if (srcCum[q].toDouble() / acc >= mid) { j = q; break }
            }
            j
        }
    }
}
