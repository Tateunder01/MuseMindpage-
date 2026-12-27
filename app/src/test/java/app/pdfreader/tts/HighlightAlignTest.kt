package app.pdfreader.tts

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class HighlightAlignTest {
    @Test
    fun matchesInsideEachParagraphWhenParagraphCountsAgree() {
        val out = HighlightAlign.map(
            dst = listOf(intArrayOf(10, 10), intArrayOf(20)),
            src = listOf(intArrayOf(12, 8), intArrayOf(25)),
        )
        assertArrayEquals(intArrayOf(0, 1, 2), out)
    }

    @Test
    fun fallsBackToWholePageWhenParagraphCountsDiffer() {
        val out = HighlightAlign.map(
            dst = listOf(intArrayOf(10, 10)),
            src = listOf(intArrayOf(10), intArrayOf(10)),
        )
        assertArrayEquals(intArrayOf(0, 1), out)
    }

    @Test
    fun noSourceMeansNoHighlight() {
        val out = HighlightAlign.map(dst = listOf(intArrayOf(5, 5)), src = emptyList())
        assertArrayEquals(intArrayOf(-1, -1), out)
    }

    @Test
    fun emptySourceParagraphKeepsThePreviousSentence() {
        val out = HighlightAlign.map(
            dst = listOf(intArrayOf(5), intArrayOf(5)),
            src = listOf(intArrayOf(5), IntArray(0)),
        )
        assertArrayEquals(intArrayOf(0, 0), out)
    }
}
