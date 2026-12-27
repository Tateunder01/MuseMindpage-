package app.pdfreader.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class FigureMarkersTest {
    @Test
    fun keepsFigureNameAndDropsImageLines() {
        val src = "پاراگراف اول\n[[figure: 3.2]]\nپاراگراف دوم\n[[img:/x/a.jpg|3.2]]\nپایان"
        assertEquals("پاراگراف اول\n(شکل 3.2)\nپاراگراف دوم\nپایان", stripFigureMarkers(src))
    }

    @Test
    fun removesMarkerWrittenAtTheEndOfASentence() {
        assertEquals("این مورد ضروری است. (شکل 6.52)", stripFigureMarkers("این مورد ضروری است. [[figure: 6.52]]"))
    }

    @Test
    fun tableMarkerKeepsTableName() {
        assertEquals("این جدول مهم است. (جدول 6.1)", stripFigureMarkers("این جدول مهم است. [[table: 6.1]]"))
    }
}
