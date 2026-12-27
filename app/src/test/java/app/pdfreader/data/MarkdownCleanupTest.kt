package app.pdfreader.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownCleanupTest {
    @Test
    fun latexFormulaBecomesPlainText() {
        val out = MarkdownPdf.cleanMarkdown("نسبت \$\\text{TDR} = \\frac{Q_{Normal}}{Q_{Low}}\$ است")
        assertTrue(out, out.contains("TDR = Q_Normal / Q_Low"))
        assertFalse(out, out.contains("\\frac"))
    }

    @Test
    fun currencyAmountsAreLeftAlone() {
        val src = "It costs \$5 or \$10 in total."
        assertEquals(src, MarkdownPdf.cleanMarkdown(src))
    }

    @Test
    fun backticksAndQuoteMarksAreRemoved() {
        val out = MarkdownPdf.cleanMarkdown("> use `Subject + Verb` here")
        assertEquals("use Subject + Verb here", out)
    }

    @Test
    fun markerThatWasNeverResolvedIsNotPrintedRaw() {
        val out = MarkdownPdf.cleanMarkdown("متن\n[[figure: 5.3]]\n[[table: 2.1]]")
        assertFalse(out, out.contains("[["))
        assertTrue(out, out.contains("(شکل 5.3)"))
        assertTrue(out, out.contains("(جدول 2.1)"))
        assertEquals("text (Equation 7)", MarkdownPdf.cleanMarkdown("text [[equation: 7]]"))
    }

    @Test
    fun pictureMarkersAreLeftForTheDrawingCode() {
        val src = "[[img:/data/x/fig_5.jpg|شکل 5.3]]"
        assertEquals(src, MarkdownPdf.cleanMarkdown(src))
    }

    @Test
    fun boldLineOnItsOwnIsAHeading() {
        assertTrue(MarkdownPdf.isBoldHeadingLine("**9.15 سقف مخزن**"))
        assertTrue(!MarkdownPdf.isBoldHeadingLine("**عنوان:** جمله‌ای که ادامه دارد"))
        assertTrue(!MarkdownPdf.isBoldHeadingLine("**الف** و **ب**"))
        assertTrue(!MarkdownPdf.isBoldHeadingLine("متن **ضخیم**"))
    }

    @Test
    fun numberedHeadingGluedToASentenceGetsItsOwnLine() {
        val parts = MarkdownPdf.splitTrailingHeading("آنها را نشان می‌دهیم. **9.16 سقف مخازن**")
        assertEquals(listOf("آنها را نشان می‌دهیم.", "**9.16 سقف مخازن**"), parts)
        // an ordinary bold word at the end of a sentence stays where it is
        assertEquals(1, MarkdownPdf.splitTrailingHeading("این یک جمله است. **مهم**").size)
    }
}
