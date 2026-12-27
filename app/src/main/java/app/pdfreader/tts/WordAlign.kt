package app.pdfreader.tts

/**
 * Finds which words of the page each spoken sentence covers. ALL sentences are aligned with the page together
 * (weighted longest common subsequence: words that agree together with their neighbours count most), so a
 * sentence is highlighted as a whole, even when some of its words differ (hyphenation, cleanup, numbers), and
 * it does not leak into the next sentence.
 */
object WordAlign {
    private const val MAX_GAP = 8

    /** For every sentence the indices of the page words to highlight (empty when it is not on the page). */
    fun align(page: List<String>, sentences: List<List<String>>): List<List<Int>> {
        val spoken = sentences.flatten()
        val n = spoken.size
        val m = page.size
        val none = sentences.map { emptyList<Int>() }
        if (n == 0 || m == 0 || n.toLong() * m > 6_000_000L) return none

        fun same(i: Int, j: Int) = i in 0 until n && j in 0 until m && spoken[i] == page[j]
        fun weight(i: Int, j: Int): Int {
            if (!same(i, j)) return 0
            var near = 0
            if (same(i - 1, j - 1)) near++
            if (same(i + 1, j + 1)) near++
            // A short word alone ("the", "و") proves nothing.
            if (near == 0 && spoken[i].length < 4) return 0
            return spoken[i].length + 6 * near
        }

        val w = m + 1
        val score = IntArray((n + 1) * w)
        for (i in 1..n) for (j in 1..m) {
            var best = maxOf(score[(i - 1) * w + j], score[i * w + j - 1])
            val v = weight(i - 1, j - 1)
            if (v > 0) best = maxOf(best, score[(i - 1) * w + j - 1] + v)
            score[i * w + j] = best
        }
        val at = IntArray(n) { -1 }
        var i = n
        var j = m
        while (i > 0 && j > 0) {
            val v = weight(i - 1, j - 1)
            if (v > 0 && score[i * w + j] == score[(i - 1) * w + j - 1] + v) {
                at[i - 1] = j - 1
                i--
                j--
            } else if (score[i * w + j] == score[(i - 1) * w + j]) i-- else j--
        }

        // Per sentence: keep the dense groups of matches and fill them completely.
        val out = ArrayList<MutableList<Int>>()
        val missingHead = IntArray(sentences.size)
        val missingTail = IntArray(sentences.size)
        var base = 0
        for ((s, words) in sentences.withIndex()) {
            val local = (0 until words.size).filter { at[base + it] >= 0 }
            val hits = local.map { at[base + it] }
            val picked = ArrayList<Int>()
            if (hits.isNotEmpty() && hits.size * 10 >= words.size * 3) {
                val groups = ArrayList<MutableList<Int>>()
                for (h in hits) {
                    if (groups.isEmpty() || h - groups.last().last() > MAX_GAP) groups.add(mutableListOf(h))
                    else groups.last().add(h)
                }
                val biggest = groups.maxOf { it.size }
                for (g in groups) if (g.size == biggest || g.size >= 3) for (p in g.first()..g.last()) picked.add(p)
                missingHead[s] = local.first()
                missingTail[s] = words.size - 1 - local.last()
            }
            out.add(picked)
            base += words.size
        }

        // Words between two neighbouring sentences belong to the end of the first or the start of the second.
        val found = out.indices.filter { out[it].isNotEmpty() }
        for (k in 0 until found.size - 1) {
            val a = found[k]
            val b = found[k + 1]
            if (b != a + 1) continue
            val from = out[a].last() + 1
            val to = out[b].first() - 1
            val gap = to - from + 1
            if (gap <= 0 || gap > missingTail[a] + missingHead[b] + 2) continue
            val toFirst = if (missingHead[b] == 0) gap else minOf(gap, missingTail[a])
            for (p in from until from + toFirst) out[a].add(p)
            out[b].addAll(0, (from + toFirst..to).toList())
        }
        if (found.isNotEmpty()) {
            val first = found.first()
            val head = minOf(missingHead[first], out[first].first(), 6)
            if (head > 0) out[first].addAll(0, (out[first].first() - head until out[first].first()).toList())
            val last = found.last()
            val tail = minOf(missingTail[last], m - 1 - out[last].last(), 6)
            val end = out[last].last()
            for (p in end + 1..end + tail) out[last].add(p)
        }
        return out
    }
}
