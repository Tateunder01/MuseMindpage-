package app.pdfreader.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextQualityReflowTest {
    @Test
    fun joinsWrappedBulletLinesAndKeepsBulletsApart() {
        val src = listOf(
            "The following guidelines are helpful when deciding the name for a piece of equipment:",
            "\u2022 The equipment names are rarely longer than five words. An acronym can be used if necessary, for example, BFW",
            "pump rather than boiler feedwater pump.",
            "\u2022 The equipment names are chosen generally based on their service (e.g. sales oil tank) or position (e.g. flotation vessel",
            "discharge pump) or both (e.g. disposal water injection pump).",
        ).joinToString("\n")
        val parts = TextQuality.reflowForTranslation(src).split("\n\n")
        assertEquals(3, parts.size)
        assertTrue(parts[1].startsWith("\u2022 The equipment names are rarely"))
        assertTrue(parts[1].endsWith("BFW pump rather than boiler feedwater pump."))
        assertTrue(parts[2].endsWith("disposal water injection pump)."))
    }

    @Test
    fun keepsHeadingsAndTablesSeparate() {
        val src = "**4.3.4 Technical Information**\nTechnical information is information about an item on the P&ID. The number and nature of the\ninformation required.\n| a | b |\n| --- | --- |"
        val out = TextQuality.reflowForTranslation(src)
        assertTrue(out.startsWith("**4.3.4 Technical Information**\n\nTechnical information"))
        assertTrue(out.contains("| a | b |"))
        assertTrue(out.contains("the information required."))
    }

    @Test
    fun rejoinsHyphenatedWord() {
        val out = TextQuality.reflowForTranslation("Process instru-\nmentation is shown on the sheet.")
        assertEquals("Process instrumentation is shown on the sheet.", out)
    }

    @Test
    fun removesWatermarkFragmentButKeepsOrdinaryUrls() {
        val cleaned = TextQuality.translationLayoutCleanup("for example, BFW tps://onlinel\nSee https://example.org/guide for details.")
        assertFalse(cleaned.contains("onlinel"))
        assertTrue(cleaned.contains("BFW"))
        assertTrue(cleaned.contains("https://example.org/guide"))
    }

    @Test
    fun dropsRunningHeaderWithoutBar() {
        val src = "30 4 General Rules in Drawing of P&IDs\nThe equipment names are rarely longer than five words."
        val cleaned = TextQuality.translationLayoutCleanup(src)
        assertFalse(cleaned.contains("General Rules"))
        assertTrue(cleaned.contains("rarely longer"))
    }
}
