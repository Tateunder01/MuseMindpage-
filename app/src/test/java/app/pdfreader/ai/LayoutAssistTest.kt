package app.pdfreader.ai

import app.pdfreader.tts.NRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutAssistTest {
    @Test
    fun parsesModelAnswer() {
        val text = """
            ```json
            [{"kind":"figure","label":"3.4","found":true,"box":[100,50,500,950]},
             {"kind":"table","label":"۲-۱","found":true,"box":[520,40,800,960]},
             {"kind":"equation","label":"5.3","found":false,"box":[0,0,0,0]}]
            ```
        """.trimIndent()
        val r = LayoutAssist.parse(text)
        assertEquals(2, r.size)
        assertEquals("figure", r[0].kind)
        assertEquals("3.4", r[0].label)
        // [ymin, xmin, ymax, xmax] -> (l, t, r, b)
        assertEquals(0.05f, r[0].box[0], 1e-4f)
        assertEquals(0.10f, r[0].box[1], 1e-4f)
        assertEquals(0.95f, r[0].box[2], 1e-4f)
        assertEquals(0.50f, r[0].box[3], 1e-4f)
        assertEquals("2.1", r[1].label)
    }

    @Test
    fun rejectsNonsenseBoxes() {
        assertNull(LayoutAssist.sanitize(floatArrayOf(0f, 0f, 1f, 1f)))          // the whole page
        assertNull(LayoutAssist.sanitize(floatArrayOf(0.1f, 0.1f, 0.12f, 0.5f))) // too narrow
        assertNotNull(LayoutAssist.sanitize(floatArrayOf(0.1f, 0.2f, 0.9f, 0.6f)))
        assertTrue(LayoutAssist.parse("not json at all").isEmpty())
        assertTrue(LayoutAssist.parse("""[{"kind":"figure","label":"1.1","box":[1,2,3]}]""").isEmpty())
    }

    @Test
    fun fractionsAreAccepted() {
        val r = LayoutAssist.parse("""[{"kind":"figure","label":"1.1","box":[0.1,0.2,0.5,0.9]}]""")
        assertEquals(1, r.size)
        assertEquals(0.2f, r[0].box[0], 1e-4f)
        assertEquals(0.1f, r[0].box[1], 1e-4f)
    }

    @Test
    fun scoreDropsForBadCuts() {
        val clean = floatArrayOf(0f, 0f, 0f, 0f)
        assertEquals(100, LayoutAssist.score("layout", 0.2f, clean, 0f, false).first)
        assertTrue(LayoutAssist.score("text", 0.2f, clean, 0f, false).first < 80)
        assertTrue(LayoutAssist.score("layout", 0.2f, floatArrayOf(0.05f, 0f, 0.05f, 0f), 0f, false).first < 80)
        assertTrue(LayoutAssist.score("layout", 0.2f, clean, 0.6f, false).first < 60)
        // running text inside an equation box is normal
        assertEquals(100, LayoutAssist.score("layout", 0.05f, clean, 0.6f, true).first)
        assertTrue(LayoutAssist.score("layout", 0.9f, clean, 0f, false).first <= 65)
    }

    @Test
    fun geometryHelpers() {
        val a = floatArrayOf(0.1f, 0.1f, 0.5f, 0.5f)
        assertEquals(1f, LayoutAssist.iou(a, a), 1e-4f)
        assertEquals(0f, LayoutAssist.iou(a, floatArrayOf(0.6f, 0.6f, 0.9f, 0.9f)), 1e-4f)
        val text = listOf(NRect(0.1f, 0.1f, 0.5f, 0.3f))
        assertEquals(0.5f, LayoutAssist.coveredShare(a, text), 1e-3f)
    }

    @Test
    fun promptListsEveryItemOnce() {
        val p = LayoutAssist.prompt(listOf(LayoutAssist.Want("figure", "3.4"), LayoutAssist.Want("table", "2.1")))
        assertTrue(p.contains("- figure 3.4"))
        assertTrue(p.contains("- table 2.1"))
        assertTrue(p.contains("ymin, xmin, ymax, xmax"))
    }

    @Test
    fun cropCheckRejectsBlankTinyAndStretchedPictures() {
        assertTrue(LayoutAssist.checkCrop("figure", 800, 500, 0.05f).ok)
        assertTrue(!LayoutAssist.checkCrop("figure", 800, 500, 0.0f).ok)          // white box
        assertTrue(!LayoutAssist.checkCrop("figure", 10, 400, 0.2f).ok)           // sliver
        assertTrue(!LayoutAssist.checkCrop("figure", 1200, 40, 0.2f).ok)          // far too wide for a figure
        assertTrue(LayoutAssist.checkCrop("equation", 1000, 60, 0.1f).ok)        // an equation is naturally low
        assertTrue(LayoutAssist.checkCrop("table", 1100, 120, 0.1f).ok)
        assertTrue(!LayoutAssist.checkCrop("table", 1100, 40, 0.1f).ok)           // 27:1 is not a table
        assertTrue(!LayoutAssist.checkCrop("figure", 800, 10, 0.2f).ok)           // too low
    }

    @Test
    fun longRangeIsProcessedInStagesWithoutLosingPages() {
        val pages = (0 until 80).toList()
        val priority = setOf(5, 6, 70, 71)
        val cached = setOf(0, 1, 2)
        val (ask, left) = LayoutAssist.planDiscovery(pages, priority, { it in cached }, budget = 24)
        // cached pages are free and always included
        assertTrue(ask.containsAll(cached))
        // pages with a caption come first, before the plain ones
        assertTrue(ask.containsAll(priority))
        assertEquals(cached.size + 24, ask.size)
        // nothing is dropped silently: every page is either asked or reported as left for the next run
        assertEquals(pages.toSet(), (ask + left).toSet())
        assertTrue(ask.intersect(left.toSet()).isEmpty())
        assertEquals(ask.sorted(), ask)
        assertEquals(left.sorted(), left)
        // a second run (everything asked so far is answered) moves on to the pages that were left
        val (ask2, left2) = LayoutAssist.planDiscovery(pages, priority, { it in ask }, budget = 24)
        assertTrue(ask2.containsAll(ask))
        assertTrue(left2.size < left.size)
        // a zero budget asks only what is already stored
        val (ask3, _) = LayoutAssist.planDiscovery(pages, priority, { it in cached }, budget = 0)
        assertEquals(cached.toList(), ask3)
    }

    @Test
    fun emptyAnswerIsTellApartFromBrokenAnswer() {
        assertTrue(LayoutAssist.isEmptyAnswer("[]"))
        assertTrue(LayoutAssist.isEmptyAnswer("```json\n[ ]\n```"))
        assertTrue(!LayoutAssist.isEmptyAnswer(""))
        assertTrue(!LayoutAssist.isEmptyAnswer("I could not find anything"))
        assertTrue(!LayoutAssist.isEmptyAnswer("""[{"kind":"figure","label":"1.1","box":[1,2,3,4]}]"""))
    }

    // ---- Visual QA scenarios: the page is simulated as one drawing rectangle with a given ink density ----
    private fun page(drawing: IntArray?, density: Float): (Int, Int, Int, Int) -> Float = { x0, y0, x1, y1 ->
        if (drawing == null) 0f else {
            val iw = minOf(x1, drawing[2]) - maxOf(x0, drawing[0])
            val ih = minOf(y1, drawing[3]) - maxOf(y0, drawing[1])
            val area = ((x1 - x0) * (y1 - y0)).coerceAtLeast(1)
            if (iw <= 0 || ih <= 0) 0f else density * (iw * ih).toFloat() / area
        }
    }
    private val noText: (Int, Int, Int, Int) -> Float = { _, _, _, _ -> 0f }

    @Test
    fun completeCutIsAcceptedAsIs() {
        val d = intArrayOf(200, 200, 700, 500)
        val r = LayoutAssist.completeBox(intArrayOf(190, 190, 710, 510), 1000, 1000, page(d, 0.3f), noText)
        assertTrue(r.complete)
        assertEquals(listOf(190, 190, 710, 510), r.box.toList())
    }

    @Test
    fun incompleteCutThroughADiagramIsGrownUntilWhole() {
        val d = intArrayOf(200, 200, 700, 500)   // the cut stops at x = 600 and y = 400: labels and arrows are lost
        val r = LayoutAssist.completeBox(intArrayOf(190, 190, 600, 400), 1000, 1000, page(d, 0.3f), noText)
        assertTrue(r.complete)
        assertTrue(r.box[2] >= 700 && r.box[3] >= 500)
        assertTrue(r.box[0] <= 200 && r.box[1] <= 200)
    }

    @Test
    fun paleDiagramIsStillRecognisedAsCutThrough() {
        val d = intArrayOf(200, 200, 700, 500)
        val r = LayoutAssist.completeBox(intArrayOf(190, 190, 600, 510), 1000, 1000, page(d, 0.03f), noText)
        assertTrue(r.complete)
        assertTrue(r.box[2] >= 700)
        assertTrue(LayoutAssist.checkCrop("figure", 500, 300, 0.01f).ok)   // pale but not blank
    }

    @Test
    fun cutThatWouldNeedAHugeGrowthIsRejectedNotAccepted() {
        val d = intArrayOf(100, 100, 900, 800)
        val r = LayoutAssist.completeBox(intArrayOf(100, 100, 300, 300), 1000, 1000, page(d, 0.3f), noText)
        assertTrue(!r.complete)   // only part of a big drawing: never put into a document
    }

    @Test
    fun growthNeverEntersRunningText() {
        val d = intArrayOf(200, 200, 700, 500)
        val text: (Int, Int, Int, Int) -> Float = { _, y0, _, _ -> if (y0 >= 400) 1f else 0f }
        val r = LayoutAssist.completeBox(intArrayOf(190, 190, 710, 400), 1000, 1000, page(d, 0.3f), text)
        assertTrue(r.box[3] <= 400)
    }

    @Test
    fun whiteImageIsRejectedEvenWhenTheSizeIsFine() {
        val r = LayoutAssist.completeBox(intArrayOf(100, 100, 600, 400), 1000, 1000, page(null, 0f), noText)
        assertTrue(r.complete)                                          // nothing cuts through anything
        assertTrue(!LayoutAssist.checkCrop("figure", 500, 300, 0f).ok)  // but a blank picture is never accepted
    }

    @Test
    fun tableCutThroughARowIsGrownEvenThoughItsCellsLookLikeText() {
        // A table whose explanation column looks like running text: the whole page area is "text".
        val d = intArrayOf(100, 100, 900, 700)
        val allText: (Int, Int, Int, Int) -> Float = { _, _, _, _ -> 1f }
        val cutThroughRow = intArrayOf(90, 300, 910, 450)
        // as a figure the text guard keeps the box where it is (it must never swallow paragraphs) ...
        val guarded = LayoutAssist.completeBox(cutThroughRow, 1000, 1000, page(d, 0.3f), allText)
        assertEquals(300, guarded.box[1])
        // ... as a table the cut through the rows at top and bottom is not accepted silently: it grows (or is refused)
        val table = LayoutAssist.completeBox(cutThroughRow, 1000, 1000, page(d, 0.3f), allText, guardText = false)
        assertTrue(table.box[1] < 300 && table.box[3] > 450)
    }
}
