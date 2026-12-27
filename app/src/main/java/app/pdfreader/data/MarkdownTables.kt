package app.pdfreader.data

/**
 * Structure of Markdown tables, kept in one place for the translation and the handout:
 *  - merged cells: a cell that holds only "<" is merged with the cell to its left (column span), a cell that holds only
 *    "^" is merged with the cell above it (row span);
 *  - a table that goes on over a page break is joined into one table (a repeated header row is dropped), so the PDF can
 *    draw it as one table and repeat its header row on every page.
 * Pure Kotlin: unit-tested.
 */
internal object MarkdownTables {
    /** One resolved cell. A [covered] cell is part of a merged cell and draws nothing of its own. */
    class Cell(val text: String, val colSpan: Int, val rowSpan: Int, val covered: Boolean, val coveredLeft: Boolean = false)

    fun resolve(rows: List<List<String>>): List<List<Cell>> {
        val n = rows.size
        if (n == 0) return emptyList()
        val cols = rows.maxOf { it.size }.coerceAtLeast(1)
        val ownerR = Array(n) { IntArray(cols) }
        val ownerC = Array(n) { IntArray(cols) }
        for (r in 0 until n) for (c in 0 until cols) {
            val t = rows[r].getOrElse(c) { "" }.trim()
            when {
                t == "<" && c > 0 -> { ownerR[r][c] = ownerR[r][c - 1]; ownerC[r][c] = ownerC[r][c - 1] }
                t == "^" && r > 0 -> { ownerR[r][c] = ownerR[r - 1][c]; ownerC[r][c] = ownerC[r - 1][c] }
                else -> { ownerR[r][c] = r; ownerC[r][c] = c }
            }
        }
        val colSpan = Array(n) { IntArray(cols) { 1 } }
        val rowSpan = Array(n) { IntArray(cols) { 1 } }
        for (r in 0 until n) for (c in 0 until cols) {
            val orr = ownerR[r][c]
            val occ = ownerC[r][c]
            if (orr == r && occ == c) continue
            colSpan[orr][occ] = maxOf(colSpan[orr][occ], c - occ + 1)
            rowSpan[orr][occ] = maxOf(rowSpan[orr][occ], r - orr + 1)
        }
        return List(n) { r ->
            List(cols) { c ->
                val own = ownerR[r][c] == r && ownerC[r][c] == c
                Cell(if (own) rows[r].getOrElse(c) { "" }.trim() else "", colSpan[r][c], rowSpan[r][c], !own, !own && ownerR[r][c] == r)
            }
        }
    }

    private fun isRow(l: String): Boolean {
        val t = l.trim()
        return t.startsWith("|") && t.indexOf('|', 1) >= 0
    }

    private val sepRx = Regex("^\\|?[\\s:-]+\\|([\\s:-]+\\|)*[\\s:-]*\\|?$")
    private fun isSep(l: String) = l.trim().matches(sepRx)

    /** Cells of a row, split on unescaped pipes. */
    fun cells(line: String): List<String> {
        val raw = line.trim().removePrefix("|").removeSuffix("|")
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var esc = false
        for (ch in raw) {
            when {
                esc -> { cur.append(ch); esc = false }
                ch == '\\' -> esc = true
                ch == '|' -> { out += cur.toString().trim(); cur.clear() }
                else -> cur.append(ch)
            }
        }
        if (esc) cur.append('\\')
        out += cur.toString().trim()
        return out
    }

    private fun norm(line: String) = cells(line).joinToString("|") { it.lowercase().replace(Regex("\\s+"), " ").replace("**", "") }

    private val continuedNote = Regex("(?i)^\\W*(?:\\(?\\s*(?:continued|cont\\.?)[^\\n]*|\\(?\\s*ادامه[^\\n]*)\\W*$")

    private fun gapOnly(lines: List<String>, from: Int): Boolean {
        for (k in from until lines.size) if (lines[k].isNotBlank() && !continuedNote.matches(lines[k].trim())) return false
        return true
    }

    /**
     * Joins [next] to the table that [prev] ends with when it is the same table continued over a page break. Returns
     * the joined text, or null when [prev] does not end with a table, [next] does not start with one, or the column
     * counts differ. A header row of [next] that repeats the header of the table is dropped.
     */
    fun continueTable(prev: String, next: String): String? {
        val a = prev.trimEnd().split("\n")
        val b = next.trimStart().split("\n")
        if (a.isEmpty() || b.isEmpty() || !isRow(a.last()) || !isRow(b.first())) return null
        var s = a.size - 1
        while (s > 0 && isRow(a[s - 1])) s--
        var e = 0
        while (e + 1 < b.size && isRow(b[e + 1])) e++
        val first = a[s]
        val block = b.subList(0, e + 1)
        if (cells(first).size != cells(block[0]).size) return null
        val rows = ArrayList<String>()
        for ((k, l) in block.withIndex()) {
            if (k == 0 && norm(l) == norm(first)) continue // repeated header
            if (isSep(l)) continue
            rows += l
        }
        val rest = b.drop(e + 1)
        return (a + rows + rest).joinToString("\n")
    }

    /**
     * Conservative clean-up of a finished text: two tables that follow each other with nothing but blank lines (or a
     * "continued" note) between them, with the same number of columns and the same header row, are one table.
     */
    fun mergeSplitTables(markdown: String): String {
        val lines = markdown.split("\n")
        val out = ArrayList<String>()
        var lastStart = -1
        var lastEnd = -1
        var i = 0
        while (i < lines.size) {
            if (!isRow(lines[i])) { out.add(lines[i]); i++; continue }
            var j = i
            while (j + 1 < lines.size && isRow(lines[j + 1])) j++
            val block = lines.subList(i, j + 1)
            if (lastEnd >= 0 && gapOnly(out, lastEnd + 1) && cells(out[lastStart]).size == cells(block[0]).size &&
                (norm(block[0]) == norm(out[lastStart]) || out.drop(lastEnd + 1).any { continuedNote.matches(it.trim()) })
            ) {
                while (out.size - 1 > lastEnd) out.removeAt(out.size - 1)
                for ((k, l) in block.withIndex()) {
                    if (k == 0 && norm(l) == norm(out[lastStart])) continue
                    if (isSep(l)) continue
                    out.add(l)
                }
                lastEnd = out.size - 1
            } else {
                lastStart = out.size
                out.addAll(block)
                lastEnd = out.size - 1
            }
            i = j + 1
        }
        return out.joinToString("\n")
    }
}
