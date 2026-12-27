package app.pdfreader.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartHighlightTest {
    @Test
    fun parsesScoreFirstAnswerWithEscapes() {
        val raw = """[{"score":5,"text":"The \"flash\" point is 40 °C."},{"score":2,"text":"Pumps are tagged P-125A."}]"""
        val out = SmartHighlightParser.parse(raw)!!
        assertEquals(2, out.size)
        assertEquals(5, out[0].score)
        assertEquals("The \"flash\" point is 40 °C.", out[0].text)
        assertEquals(2, out[1].score)
    }

    @Test
    fun acceptsTextFirstOrderAndCodeFences() {
        val raw = "```json\n[{\"text\":\"Relief valves protect the vessel.\",\"score\":4}]\n```"
        val out = SmartHighlightParser.parse(raw)!!
        assertEquals(1, out.size)
        assertEquals(4, out[0].score)
        assertEquals("Relief valves protect the vessel.", out[0].text)
    }

    @Test
    fun bracesInsideTextDoNotBreakParsing() {
        val raw = """[{"score":4,"text":"Use {x} and [y] in the formula."}]"""
        assertEquals("Use {x} and [y] in the formula.", SmartHighlightParser.parse(raw)!![0].text)
    }

    @Test
    fun emptyArrayMeansNoPassagesAndGarbageMeansUnreadable() {
        assertEquals(0, SmartHighlightParser.parse("[]")!!.size)
        assertNull(SmartHighlightParser.parse("Sorry, I cannot do that."))
    }

    @Test
    fun normalizationIgnoresSpacingHyphenationPunctuationAndLigatures() {
        assertEquals("sufficientsupposed", SmartHighlightParser.norm("su\uFB03cient sup-\nposed!"))
        assertEquals(SmartHighlightParser.norm("می‌شود"), SmartHighlightParser.norm("می شود"))
    }

    @Test
    fun pageTextContainsAnExactExcerptEvenWhenItSpansLines() {
        val page = SmartHighlightParser.norm("A relief valve is installed to protect\nthe vessel from over-\npressure.")
        assertTrue(page.contains(SmartHighlightParser.norm("protect the vessel from overpressure")))
        assertTrue(!page.contains(SmartHighlightParser.norm("protect the vessel from underpressure")))
    }

    @Test
    fun colorsAreTranslucentAndDistinctPerImportance() {
        val colors = (1..5).map { SmartHighlightColors.color(it) }
        for (c in colors) {
            val alpha = (c ushr 24) and 0xFF
            assertTrue("alpha $alpha", alpha in 0x40..0x80)
        }
        assertEquals(5, colors.toSet().size)
        assertNotNull(SmartHighlightColors.color(99))
        assertEquals(SmartHighlightColors.color(5), SmartHighlightColors.color(99))
    }
}
