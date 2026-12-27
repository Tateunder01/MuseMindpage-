package app.pdfreader.ai

import org.junit.Assert.assertTrue
import org.junit.Test

class HandoutTablePromptTest {
    @Test
    fun distinguishesTableFromNumberedSectionHeading() {
        val prompt = Prompts.buildHandoutChunk(
            ReadingSettings(), 0, 0, 0, 0,
            "5.4.8 Provision for the Future\nTable 5.10\nColumn A    Column B\nItem 1      Item 2",
            0, 1
        ).prompt
        assertTrue(prompt.contains("A numbered section title"))
        assertTrue(prompt.contains("Never replace a text-only table with an image marker"))
        assertTrue(prompt.contains("preserving every row, column"))
    }
}
