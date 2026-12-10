package com.cerniera.collaudo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fino in fondo's plain parts: what counts as new lower down, which row is brought into view, where a list ends. */
class FondoTest {
    private val window = Box(0, 0, 1080, 2520)
    private val list = Fondo.Scroller("list", Box(0, 200, 1080, 2400), sideways = false)

    private fun node(id: Int, key: String, box: Box, parent: Int = -1, edge: Boolean = false, tappable: Boolean = true) =
        Node(id, parent, key, key, box, window, tappable = tappable, hasText = tappable, atScrollEdge = edge)

    private fun finding(kind: Kind, key: String) = Finding(kind, key, key, Box(0, 0, 10, 10), "")

    @Test fun aFaultFoundAtRestIsNotCountedAgainLowerDown() {
        val seen = HashSet<String>()
        Fondo.remember(listOf(finding(Kind.SMALL, "toggle")), seen)
        val fresh = Fondo.fresh(listOf(finding(Kind.SMALL, "toggle"), finding(Kind.CUT, "toggle"), finding(Kind.CUT, "row9")), seen, page = 3)
        assertEquals(listOf(Kind.CUT to "toggle", Kind.CUT to "row9"), fresh.map { it.kind to it.key })
        assertTrue(fresh.all { it.page == 3 })
        // And not again on the next screenful
        assertTrue(Fondo.fresh(listOf(finding(Kind.CUT, "row9")), seen, page = 4).isEmpty())
    }

    @Test fun listsThatScrollDownComeFirstLargestFirst() {
        val strip = Fondo.Scroller("strip", Box(0, 300, 1080, 500), sideways = true)
        val pane = Fondo.Scroller("pane", Box(0, 200, 540, 2400), sideways = false)
        assertEquals(listOf("list", "pane", "strip"), Fondo.order(listOf(strip, pane, list)).map { it.key })
        assertTrue(Fondo.order(List(10) { Fondo.Scroller("l$it", Box(0, 0, 100, 100 + it), false) }).size == Fondo.MAX_LISTS)
    }

    @Test fun theRowCutByTheTopEdgeIsBroughtIntoView() {
        val edges = listOf(
            Fondo.Edge("content", Box(0, 200, 1080, 2400), "list"),   // the list's own content, both edges
            Fondo.Edge("row", Box(0, 200, 1080, 260), "list"),        // a row cut by the top
            Fondo.Edge("label", Box(40, 200, 400, 240), "list"),      // its words
            Fondo.Edge("bottom", Box(0, 2340, 1080, 2400), "list"),   // a row cut by the bottom
            Fondo.Edge("other", Box(0, 200, 1080, 300), "pane"),      // another list's
        )
        assertEquals("row", Fondo.lead(edges, list)?.key)
        assertNull(Fondo.lead(edges.filter { it.key == "bottom" || it.key == "content" }, list))
    }

    @Test fun sidewaysTheStartEdgeLeads() {
        val strip = Fondo.Scroller("strip", Box(0, 300, 1080, 500), sideways = true)
        val edges = listOf(Fondo.Edge("chip", Box(0, 320, 120, 480), "strip"), Fondo.Edge("end", Box(1000, 320, 1080, 480), "strip"))
        assertEquals("chip", Fondo.lead(edges, strip)?.key)
    }

    @Test fun aRowBroughtIntoViewIsCheckedInFull() {
        val nodes = listOf(
            node(0, "list", list.box, tappable = false),
            node(1, "row", Box(0, 200, 1080, 360), parent = 0, edge = true, tappable = false),
            node(2, "toggle", Box(900, 200, 1000, 260), parent = 1, edge = true),
            node(3, "next", Box(0, 2340, 1080, 2400), parent = 0, edge = true),
        )
        val out = Fondo.whole(nodes, "row")
        assertEquals(listOf(false, false, false, true), out.map { it.atScrollEdge })
        // And the checks see the small toggle that the edge used to hide
        val found = Rules.check(out, emptyList(), window, 2.625f)
        assertTrue(found.any { it.kind == Kind.SMALL && it.key == "toggle" })
        assertFalse(Rules.check(nodes, emptyList(), window, 2.625f).any { it.key == "toggle" })
    }

    @Test fun aListThatDidNotMoveHasEnded() {
        val a = listOf(node(0, "r1", Box(0, 300, 1080, 400)), node(1, "header", Box(0, 0, 1080, 150)))
        assertEquals(setOf("r1@0,300"), Fondo.inView(a, list.box))
        assertEquals(Fondo.inView(a, list.box), Fondo.inView(a.reversed(), list.box))
        // Rows that read alike, moved up a little: not the end
        val moved = listOf(node(0, "r1", Box(0, 250, 1080, 350)))
        assertFalse(Fondo.inView(a, list.box) == Fondo.inView(moved, list.box))
    }

    @Test fun aWalkWithPagesSurvivesBeingSavedAndRead() {
        val shot = Shot(Shape.COVER_TURNED, "cover-turned.jpg", 2520, 1080, 2.625f, listOf(Finding(Kind.SMALL, "sw", "Switch", Box(1, 2, 3, 4), "30 × 30 dp", page = 2)),
            mapOf("a" to Box(0, 0, 1, 1)), null, listOf(Page(2, "cover-turned-2.jpg", mapOf("sw" to Box(1, 2, 3, 4)), "list")), Lower(4, 1))
        val run = Run(1L, "com.cerniera.taskbar", "Fold Taskbar", 153, "0.1.153", listOf(shot), emptyMap())
        val back = Runs.read(Runs.write(run).toString())
        assertEquals(run, back)
        assertEquals("cover-turned-2.jpg", back.shots[0].picture(2))
        assertEquals(1, back.shots[0].findings(2).size)
    }

    @Test fun aShapeNotReadToTheEndIsNotClean() {
        val clean = Shot(Shape.MAIN_UP, "m.jpg", 1, 1, 1f, emptyList(), emptyMap(), lower = Lower(3, 1))
        val cut = clean.copy(shape = Shape.MAIN_TURNED, lower = Lower(1, 1, "Stopped reading lower down: the phone changed shape", interrupted = true))
        assertEquals(listOf(Shape.MAIN_UP), Run(1L, "p", "t", 1, null, listOf(clean, cut), emptyMap()).clean)
    }
}
