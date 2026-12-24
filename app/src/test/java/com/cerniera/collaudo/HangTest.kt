package com.cerniera.collaudo

import com.cerniera.kit.CorniceRules
import com.cerniera.kit.CorniceRules.Fit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cornice: a widget's words laid where the launcher shows them, and what is found wrong with them. */
class HangTest {
    private fun word(t: String, l: Float, top: Float, r: Float, b: Float) = CorniceRules.Word(t, l, top, r, b)
    private fun part(fit: Fit, vararg w: CorniceRules.Word) = CorniceRules.Part("face", 200, 100, 2f, fit, w.toList())
    private val widget = Hung(Hang.key("Weather · Forecast", 42), "Weather · Forecast", Box(100, 100, 500, 300), 0)
    private fun said(t: String, l: Int, top: Int, r: Int, b: Int) = Said(t, Box(l, top, r, b), Box(l, top, r, b))
    private fun check(vararg w: Said) = Hang.check(widget, w.toList(), 2f)

    @Test fun `words land where the picture is shown`() {
        val w = word("Rain", 20f, 10f, 60f, 30f)
        assertEquals(Box(140, 120, 220, 160), Hang.lay(part(Fit.CENTER, w), Box(100, 100, 500, 300), 2f).single().box)
        // A box of another shape: scaled evenly and centred, or stretched, as the view does it
        assertEquals(Box(120, 160, 160, 180), Hang.lay(part(Fit.CENTER, w), Box(100, 100, 300, 300), 2f).single().box)
        assertEquals(Box(120, 120, 160, 160), Hang.lay(part(Fit.STRETCH, w), Box(100, 100, 300, 300), 2f).single().box)
        assertEquals(Box(130, 115, 190, 145), Hang.lay(part(Fit.EXACT, w), Box(100, 100, 500, 300), 3f).single().box)
    }

    @Test fun `a row half scrolled away is laid from its foot, and its lost words are no fault`() {
        val row = part(Fit.START, word("10:00", 0f, 10f, 40f, 30f), word("Dentist", 0f, 60f, 80f, 80f))
        val list = Box(100, 100, 300, 600)
        val top = Hang.lay(row, Box(100, 100, 300, 150), 2f, list)
        assertEquals(listOf("Dentist"), top.map { it.text })
        assertEquals(Box(100, 110, 180, 130), top.single().box)
        assertEquals(listOf("10:00"), Hang.lay(row, Box(100, 550, 300, 600), 2f, list).map { it.text })
        assertTrue(Hang.check(widget.copy(box = Box(100, 100, 300, 600)), Hang.lay(row, Box(100, 100, 300, 140), 2f, list), 2f).isEmpty())
    }

    @Test fun `words apart, and words that only touch, are clean`() {
        assertTrue(check(said("19°", 120, 120, 200, 180), said("Today", 220, 120, 300, 140)).isEmpty())
        assertTrue(check(said("19", 120, 120, 200, 180), said("°", 198, 120, 210, 140)).isEmpty())
    }

    @Test fun `words over words are found once, both named`() {
        val f = check(said("Thursday", 120, 120, 240, 150), said("Showers", 200, 130, 300, 160)).single()
        assertEquals(Kind.COLLIDE, f.kind)
        assertEquals("Weather · Forecast: “Thursday” and “Showers”", f.label)
        assertEquals(Box(120, 120, 300, 160), f.box)
        assertEquals("Weather · Forecast·42", Hang.widgetOf(f.key))
    }

    @Test fun `words may cross on a book's jacket, but not with the widget's own`() {
        val d = said("D", 120, 120, 240, 220).copy(art = true); val title = said("A Long Read", 130, 140, 230, 170).copy(art = true)
        assertTrue(check(d, title).isEmpty())
        assertEquals(1, check(title, said("9 min left", 200, 150, 300, 180)).size)
    }

    @Test fun `past the frame, by how much and on which side`() {
        val f = check(said("Running on", 420, 120, 540, 150)).single()
        assertEquals(Kind.PAST, f.kind); assertEquals("runs 20 dp past the right edge", f.detail); assertEquals(33f, f.bad, 1f)
        assertTrue(check(said("Just in", 420, 120, 501, 150)).isEmpty())
        // Cut away by the picture itself, well inside the frame
        assertEquals("runs 10 dp past the bottom edge", check(Said("Half", Box(120, 120, 200, 160), Box(120, 120, 200, 140))).single().detail)
        assertEquals("none of it can be seen", check(Said("Gone", Box(120, 120, 200, 160), Box(120, 120, 120, 120))).single().detail)
    }

    @Test fun `cut inside a word is a fault, ending on a whole word a remark`() {
        val broken = check(said("Meeting wi…", 120, 120, 240, 140).copy(full = "Meeting with Sam", mid = true)).single()
        assertEquals(Kind.SHORT, broken.kind); assertTrue(broken.kind.serious)
        val early = check(said("Meeting with…", 120, 120, 240, 140).copy(full = "Meeting with Sam")).single()
        assertEquals(Kind.EARLY, early.kind); assertFalse(early.kind.serious)
        // A title whose own last mark is an ellipsis
        assertTrue(check(said("To be continued…", 120, 120, 240, 140)).isEmpty())
    }

    @Test fun `an app's findings belong to no widget`() {
        assertNull(Hang.widgetOf("com.cerniera.nodo:id/done")); assertNull(Hang.widgetOf("Button:Pay · now")); assertNull(Hang.widgetOf("Button"))
    }

    private fun shot(s: Shape, vararg h: Hung, f: List<Finding> = emptyList(), note: String? = null) = Shot(s, "${s.key}.jpg", 1000, 2000, 2f, f, emptyMap(), note, hung = h.toList())
    private fun run(id: Long, vararg s: Shot, version: Long = 10) = Run(id, Hang.PKG, Hang.TITLE, version, null, s.toList(), emptyMap(), builds = mapOf("Nodo" to version))

    @Test fun `each screen looks for its own widgets, and for any not met before`() {
        fun h(id: Int) = Hung(Hang.key("Nodo", id), "Nodo", Box(0, 0, 9, 9), 0)
        val last = run(1, shot(Shape.COVER_UP, h(1), h(2)), shot(Shape.MAIN_UP, h(3)))
        assertEquals(setOf(1, 2, 4), Hang.expected(listOf(1, 2, 3, 4), Shape.COVER_UP, last))
        assertEquals(setOf(3, 4), Hang.expected(listOf(1, 2, 3, 4), Shape.MAIN_UP, last))
        assertEquals(setOf(1, 2, 3, 4), Hang.expected(listOf(1, 2, 3, 4), Shape.MAIN_TURNED, last))
        assertEquals(setOf(1, 2), Hang.expected(listOf(1, 2), Shape.COVER_UP, null))
    }

    @Test fun `a walk of the home screens is kept and read back`() {
        val r = run(5, shot(Shape.COVER_UP, widget, widget.copy(key = "Nodo·", why = "update Nodo"), f = check(said("Running on", 420, 120, 540, 150))))
        assertEquals(r, Runs.read(Runs.write(r).toString()))
        assertEquals(4, r.shapes.size); assertTrue(r.clean.isEmpty())
    }

    @Test fun `a fault met on another page is still there, though its words have changed`() {
        val a = check(said("Rain from 3", 420, 120, 540, 150))
        val b = Hang.check(widget.copy(page = 2), listOf(said("Rain from 4", 420, 120, 542, 150)), 2f)
        val c = Riscontro.compare(run(2, shot(Shape.COVER_UP, widget.copy(page = 2), f = b)), listOf(run(1, shot(Shape.COVER_UP, widget, f = a), version = 9)), emptyList())
        assertEquals(1, c.count(Standing.STILL)); assertEquals(1, c.entries.size)
    }

    @Test fun `a widget not read this time isn't called mended, nor one not read last time new`() {
        val bad = check(said("Running on", 420, 120, 540, 150))
        val other = Hung(Hang.key("Nodo", 7), "Nodo", Box(0, 0, 9, 9), 0)
        val gone = Riscontro.compare(run(2, shot(Shape.COVER_UP, other)), listOf(run(1, shot(Shape.COVER_UP, widget, f = bad))), emptyList())
        assertEquals(0, gone.count(Standing.GONE)); assertTrue(gone.left.single().contains("Weather · Forecast not read this time"))
        val new = Riscontro.compare(run(2, shot(Shape.COVER_UP, widget, f = bad)), listOf(run(1, shot(Shape.COVER_UP, other))), emptyList())
        assertEquals(1, new.count(Standing.OPEN)); assertEquals(0, new.count(Standing.NEW))
        val mended = Riscontro.compare(run(2, shot(Shape.COVER_UP, widget)), listOf(run(1, shot(Shape.COVER_UP, widget, f = bad))), emptyList())
        assertEquals(1, mended.count(Standing.GONE))
    }

    @Test fun `nothing found is not clean when a widget went unread`() {
        val r = run(1, shot(Shape.COVER_UP, widget, note = "Not met on this screen: Nodo"))
        assertTrue(r.gaps); assertEquals("nothing found in the widgets read", Riscontro.compare(r, emptyList(), emptyList()).words)
        assertFalse(run(1, shot(Shape.COVER_UP, widget)).gaps)
    }
}
