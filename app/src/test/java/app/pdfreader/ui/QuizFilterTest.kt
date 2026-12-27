package app.pdfreader.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class QuizFilterTest {
    private val mc = QuizItem.Mc("q1", listOf("a", "b"), 0, "e")
    private val essay = QuizItem.Essay("q2", "a")

    @Test fun mcOnlyDropsEssayQuestions() {
        assertEquals(listOf<QuizItem>(mc), filterQuizKind(listOf(mc, essay), "mc"))
    }

    @Test fun essayOnlyDropsMultipleChoice() {
        assertEquals(listOf<QuizItem>(essay), filterQuizKind(listOf(mc, essay), "essay"))
    }

    @Test fun bothKeepsAllAndLimitApplies() {
        assertEquals(listOf<QuizItem>(mc), filterQuizKind(listOf(mc, essay), "both", 1))
    }

    @Test
    fun essayVerdictIsReadFromTheModelsAnswer() {
        val v = parseEssayVerdict("VERDICT: PARTIAL\nThe first point is right, but the cost is missing.")
        assertEquals("PARTIAL", v?.level)
        assertEquals("The first point is right, but the cost is missing.", v?.feedback)
        assertEquals("CORRECT", parseEssayVerdict("**VERDICT:** correct\nGood.")?.level)
        assertNull(parseEssayVerdict("The answer looks fine to me."))
    }

    @Test
    fun persianQuizNumbersUsePersianDigits() {
        assertEquals("۱ از ۳", quizNum(true, "1 از 3"))
        assertEquals("۶٫۷ از ۲۰", quizNum(true, "6.7 از 20"))
        assertEquals("۳۳٪", quizNum(true, "33%"))
        assertEquals("1 / 3 · 6.7 / 20", quizNum(false, "1 / 3 · 6.7 / 20"))
        // a full stop between words is not a decimal sign
        assertEquals("تمام شد. ۲ مورد", quizNum(true, "تمام شد. 2 مورد"))
    }
}
