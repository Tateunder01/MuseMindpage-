package app.pdfreader.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class PersianPolishTest {
    @Test
    fun joinsMiPrefixWithHalfSpace() {
        assertEquals("می\u200Cشود و نمی\u200Cتوان", PersianPolish.polish("می شود و نمی توان"))
    }

    @Test
    fun suffixesGetHalfSpaceOnlyAfterJoiningLetters() {
        // "کتاب" joins to the next letter -> half-space; "نیرو" ends in a non-joiner -> written together.
        assertEquals("کتاب\u200Cها و نیروها", PersianPolish.polish("کتاب ها و نیرو ها"))
        assertEquals("خانه\u200Cی بزرگ", PersianPolish.polish("خانه ی بزرگ"))
    }

    @Test
    fun usesPersianPunctuationInsidePersianText() {
        assertEquals("خالی است، بله", PersianPolish.polish("خالی است, بله"))
    }

    @Test
    fun leavesLatinTextAndTablesAlone() {
        assertEquals("Pump, valve; filter?", PersianPolish.polish("Pump, valve; filter?"))
        val row = "| می شود | a, b |"
        assertEquals(row, PersianPolish.polish(row))
    }

    @Test
    fun isIdempotent() {
        val once = PersianPolish.polish("پمپ ها می توانند کار کنند, بله")
        assertEquals(once, PersianPolish.polish(once))
    }

    @Test
    fun onlyAppliesToPersianTarget() {
        assertEquals("می شود", PersianPolish.polishIfPersian("می شود", "en"))
    }
}
