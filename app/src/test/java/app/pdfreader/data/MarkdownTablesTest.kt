package app.pdfreader.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTablesTest {
    private fun row(vararg c: String) = c.toList()

    @Test
    fun tableWithoutRulingLinesKeepsRowsAndColumns() {
        // what a ruling-free page gives after the model rebuilt it: plain pipe rows, no borders involved
        val rows = listOf(row("Group", "Shown", "Not shown"), row("A", "1", "2"), row("B", "3", "4"))
        val grid = MarkdownTables.resolve(rows)
        assertEquals(3, grid.size)
        assertTrue(grid.all { it.size == 3 })
        assertTrue(grid.flatten().none { it.covered })
        assertEquals("Not shown", grid[0][2].text)
        assertEquals("4", grid[2][2].text)
    }

    @Test
    fun mergedCellsGetSpans() {
        val rows = listOf(
            row("Item", "Pressure", "<", "Notes"),
            row("Pump", "Min", "Max", "^"),
            row("A", "1", "2", "ok"),
        )
        val g = MarkdownTables.resolve(rows)
        assertEquals(2, g[0][1].colSpan)            // "Pressure" spans two columns
        assertTrue(g[0][2].covered && g[0][2].coveredLeft)
        assertEquals(2, g[0][3].rowSpan)            // "Notes" spans two rows
        assertTrue(g[1][3].covered && !g[1][3].coveredLeft)
        assertEquals("", g[1][3].text)
        assertEquals("Min", g[1][1].text)
        assertFalse(g[2][0].covered)
    }

    @Test
    fun tableContinuedOnNextPageIsJoinedAndRepeatedHeaderDropped() {
        val page1 = "Intro\n\n| A | B |\n| --- | --- |\n| 1 | 2 |\n| 3 | 4 |"
        val page2 = "| A | B |\n| --- | --- |\n| 5 | 6 |\n\nText after."
        val joined = MarkdownTables.continueTable(page1, page2)
        assertNotNull(joined)
        val lines = joined!!.split("\n")
        assertEquals(1, lines.count { it.trim() == "| A | B |" })
        assertEquals(1, lines.count { it.contains("---") })
        assertTrue(lines.indexOf("| 5 | 6 |") > lines.indexOf("| 3 | 4 |"))
        assertTrue(joined.endsWith("Text after."))
    }

    @Test
    fun continuationWithoutRepeatedHeaderKeepsEveryRow() {
        val page1 = "| A | B |\n| --- | --- |\n| 1 | 2 |"
        val page2 = "| 3 | 4 |\n| --- | --- |\n| 5 | 6 |"
        val joined = MarkdownTables.continueTable(page1, page2)!!
        val rows = joined.split("\n").filter { !it.contains("---") }
        assertEquals(listOf("| A | B |", "| 1 | 2 |", "| 3 | 4 |", "| 5 | 6 |"), rows)
    }

    @Test
    fun differentTablesAreNotJoined() {
        assertNull(MarkdownTables.continueTable("| A | B |\n| - | - |\n| 1 | 2 |", "| X | Y | Z |\n| - | - | - |\n| 1 | 2 | 3 |"))
        assertNull(MarkdownTables.continueTable("Just text.", "| A | B |\n| - | - |"))
        assertNull(MarkdownTables.continueTable("| A | B |\n| - | - |", "Next page text."))
    }

    @Test
    fun splitTablesInOneTextAreMergedOnlyWhenSafe() {
        val repeated = "| A | B |\n|---|---|\n| 1 | 2 |\n\n(continued)\n\n| A | B |\n|---|---|\n| 3 | 4 |"
        val merged = MarkdownTables.mergeSplitTables(repeated)
        assertEquals(1, merged.split("\n").count { it.trim() == "| A | B |" })
        assertTrue(merged.contains("| 3 | 4 |"))
        assertFalse(merged.contains("continued"))
        // two different tables with a text line between them stay two tables
        val two = "| A | B |\n|---|---|\n| 1 | 2 |\n\nSome text.\n\n| A | B |\n|---|---|\n| 3 | 4 |"
        assertEquals(two, MarkdownTables.mergeSplitTables(two))
        // same columns, different header, no note: not merged
        val other = "| A | B |\n|---|---|\n| 1 | 2 |\n\n| C | D |\n|---|---|\n| 3 | 4 |"
        assertEquals(other, MarkdownTables.mergeSplitTables(other))
    }
}
