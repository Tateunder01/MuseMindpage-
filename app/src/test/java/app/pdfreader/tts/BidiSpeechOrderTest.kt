package app.pdfreader.tts

import org.junit.Assert.assertEquals
import org.junit.Test

class BidiSpeechOrderTest {
    @Test fun preservesEnglishWordOrderInsidePersianLine() {
        // PDFium visual order: English run appears on the left, Persian on the right.
        assertEquals("۳.۲ بلوک ویرایش revision block)", BidiSpeechOrder.visualWordsToLogical(
            listOf("revision", "block)", "ویرایش", "بلوک", "۳.۲")
        ))
    }

    @Test fun reversesPersianButNotLatinAcronym() {
        assertEquals("P&ID نمودار", BidiSpeechOrder.visualWordsToLogical(
            listOf("نمودار", "P&ID")
        ))
    }

    @Test fun leavesPureEnglishUnchanged() {
        assertEquals("legend sheets", BidiSpeechOrder.visualWordsToLogical(listOf("legend", "sheets")))
    }

    private fun boxesFor(n: Int, order: List<Int>): Array<NRect?> {
        // order[k] = horizontal slot of the k-th character in PDFium's stream
        return Array(n) { k -> NRect(order[k] * 0.01f, 0f, order[k] * 0.01f + 0.01f, 0.01f) }
    }

    @Test fun restoresLatinWordWhenPdfiumSwapsAroundAmpersand() {
        // Stream order "ID&P" but on the page it reads P & I D from left to right.
        val boxes = boxesFor(4, listOf(2, 3, 1, 0))
        assertEquals("P&ID", BidiSpeechOrder.repairLatinWord("ID&P", boxes, 0, 4))
    }

    @Test fun restoresMirroredBracketsAroundLatinToken() {
        // Stream: ")ID&P(" ; visual slots left-to-right: "(" 0, P 1, & 2, I 3, D 4, ")" 5.
        val boxes = boxesFor(6, listOf(0, 3, 4, 2, 1, 5))
        assertEquals("(P&ID)", BidiSpeechOrder.repairLatinWord(")ID&P(", boxes, 0, 6))
    }

    @Test fun leavesPersianWordsAlone() {
        val boxes = boxesFor(3, listOf(0, 1, 2))
        assertEquals("نمو", BidiSpeechOrder.repairLatinWord("نمو", boxes, 0, 3))
    }
}
