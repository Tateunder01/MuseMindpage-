package app.pdfreader.ai

import app.pdfreader.tts.NRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TableRowsTest {
    private fun seg(text: String, l: Float, t: Float, r: Float) = FigureCrop.Segment(text, NRect(l, t, r, t + 0.01f))

    @Test
    fun textOnlyTableRowsStopAtTheNextHeading() {
        val cap = FigureCrop.Caption(seg("Table 8.1 Different types of equipment care.", 0.1f, 0.30f, 0.6f), true, "8.1")
        val segs = listOf(
            cap.segment,
            seg("In-line", 0.39f, 0.33f, 0.45f), seg("Off-line", 0.60f, 0.33f, 0.66f),
            seg("In-place", 0.10f, 0.36f, 0.16f), seg("By Process group", 0.39f, 0.36f, 0.52f), seg("By Mechanical group", 0.60f, 0.36f, 0.74f),
            seg("In-workshop", 0.10f, 0.39f, 0.18f), seg("Not applicable", 0.39f, 0.39f, 0.50f), seg("By Mechanical group", 0.60f, 0.39f, 0.74f),
            seg("8.3 Care of equipment in place and in-line", 0.10f, 0.47f, 0.60f),
        )
        val r = FigureCrop.tableRows(segs, cap, 0.01f)
        assertNotNull(r)
        assertEquals(0.33f, r!!.t, 0.0001f)
        assertEquals(0.40f, r.b, 0.0001f)
    }

    @Test
    fun proseUnderACaptionIsNotATable() {
        val cap = FigureCrop.Caption(seg("Table 8.1 Care.", 0.1f, 0.30f, 0.3f), true, "8.1")
        val segs = listOf(cap.segment, seg("A long sentence that runs across the page", 0.1f, 0.33f, 0.9f))
        assertNull(FigureCrop.tableRows(segs, cap, 0.01f))
    }
}
