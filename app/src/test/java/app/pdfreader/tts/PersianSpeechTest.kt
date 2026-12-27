package app.pdfreader.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PersianSpeechTest {
    @Test
    fun spellsAcronymsAndAmpersand() {
        assertEquals("نمودار پی اند آی دی", PersianSpeech.prepare("نمودار P&ID"))
        assertEquals("پمپ بی اف دبلیو", PersianSpeech.prepare("پمپ BFW"))
    }


    @Test
    fun keepsTechnicalAcronymsInTheirOriginalLetterOrder() {
        assertEquals("شناسه پی ان آی دی", PersianSpeech.prepare("شناسه PNID"))
        assertEquals("کد آی اف آر", PersianSpeech.prepare("کد IFR"))
    }

    @Test
    fun spellsEquipmentTags() {
        assertEquals("پمپ پی ۱۲۵ ای", PersianSpeech.prepare("پمپ P-125A"))
    }

    @Test
    fun readsNumbersAndSymbolsInPersian() {
        assertEquals("فشار ۳ ممیز ۵ و ۲۰ درصد", PersianSpeech.prepare("فشار 3.5 و 20%"))
        assertEquals("بخش ۴، ۳، ۳", PersianSpeech.prepare("بخش 4.3.3"))
    }

    @Test
    fun dropsMarkdownAndLinks() {
        val out = PersianSpeech.prepare("**عنوان**\nمتن https://example.org/x ادامه")
        assertFalse(out.contains("*"))
        assertFalse(out.contains("http"))
        assertEquals("عنوان متن ادامه", out)
    }

    @Test
    fun styleDirectionIsNotEmpty() {
        assertFalse(PersianSpeech.styleDirection().isBlank())
    }

    @Test
    fun fixesSwappedAmpersandAcronymFromPdfium() {
        assertEquals("نمودار پی اند آی دی", PersianSpeech.prepare("نمودار ID&P"))
        assertEquals("نمودار پی اند آی دی", PersianSpeech.prepare("نمودار P&ID"))
    }

    @Test
    fun spellsAcronymsGluedToPersianSuffixAndPlurals() {
        assertEquals("پی اند آی دی\u200cها", PersianSpeech.prepare("P&IDها"))
        assertEquals("پی اند آی دی\u200cها", PersianSpeech.prepare("P&IDs"))
        assertEquals("نقشه\u200cهای پی اند آی دی", PersianSpeech.prepare("نقشه\u200cهای P&ID"))
    }

    @Test
    fun fixesFullyReversedAmpersandAcronym() {
        assertEquals("پی اند آی دی", PersianSpeech.prepare("DI&P"))
    }
}
