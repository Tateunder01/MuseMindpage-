package app.pdfreader.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTableParsingTest {
    @Test
    fun preservesEmptyCellsAndColumnPositions() {
        val blocks = parseAiContentBlocks(
            """| Utility | Surge container | Note |
               | --- | --- | --- |
               | Utility air (UA) | | No dedicated container |
            """.trimIndent()
        )
        val table = blocks.filterIsInstance<AiContentBlock.Table>().single()
        assertEquals(3, table.rows.size)
        assertEquals(listOf("Utility air (UA)", "", "No dedicated container"), table.rows[1])
        assertEquals(3, table.rows[0].size)
    }

    @Test
    fun skipsMarkdownSeparatorRow() {
        val blocks = parseAiContentBlocks("| A | B |\n| :--- | ---: |\n| x | y |")
        val table = blocks.filterIsInstance<AiContentBlock.Table>().single()
        assertEquals(2, table.rows.size)
        assertTrue(table.rows.all { it.size == 2 })
    }
}
