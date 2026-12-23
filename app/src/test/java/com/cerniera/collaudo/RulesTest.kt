package com.cerniera.collaudo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    private val screen = Box(0, 0, 1080, 2520)
    private val window = Box(0, 0, 1080, 2520)
    private val bars = listOf(Bar("status bar", Box(0, 0, 1080, 80)), Bar("navigation bar", Box(0, 2440, 1080, 2520)))
    private val d = 2.625f // the cover screen's density, about 420 dpi

    private fun node(id: Int, box: Box, parent: Int = -1, tappable: Boolean = false, text: Boolean = false,
                     laidOut: Pair<Int, Int>? = null, textCut: Pair<Int, Int>? = null, edge: Boolean = false) =
        Node(id, parent, "k$id", "n$id", box, window, tappable, text, laidOut, textCut, edge)

    private fun kinds(vararg n: Node) = Rules.check(n.toList(), bars, screen, d).map { it.kind to it.key }

    @Test fun cleanRowPasses() {
        assertTrue(kinds(node(0, Box(0, 200, 1080, 400), tappable = true, text = true)).isEmpty())
    }

    @Test fun aScrimUnderASheetIsNoOverlap() {
        // A wordless tap target filling the window, with a sheet's row and its Close on top
        assertTrue(kinds(node(0, window, tappable = true), node(1, Box(0, 1800, 1080, 1960), tappable = true, text = true),
            node(2, Box(0, 1640, 1080, 1800), tappable = true)).isEmpty())
    }

    @Test fun twoButtonsOnTopOfEachOtherStillOverlap() {
        assertEquals(listOf(Kind.OVERLAP to "k0"), kinds(node(0, Box(0, 300, 540, 500), tappable = true, text = true),
            node(1, Box(100, 300, 640, 500), tappable = true, text = true)))
    }

    @Test fun leavingTheWindowIsCut() {
        assertEquals(listOf(Kind.CUT to "k0"), kinds(node(0, Box(900, 300, 1300, 500))))
    }

    @Test fun clippedByItsParentIsCut() {
        // Laid out 200 dp wide, only 100 dp shows
        assertEquals(listOf(Kind.CUT to "k0"), kinds(node(0, Box(800, 300, 1080, 500), tappable = true, laidOut = 525 to 200)))
    }

    @Test fun aFewPixelsShortIsNotCut() {
        assertTrue(kinds(node(0, Box(0, 300, 520, 500), tappable = true, laidOut = 525 to 200)).isEmpty())
    }

    @Test fun textWhoseEndIsMissingIsCut() {
        val f = Rules.check(listOf(node(0, Box(0, 300, 1080, 400), text = true, textCut = 40 to 120)), bars, screen, d)
        assertEquals(Kind.CUT, f.single().kind)
        assertTrue(f.single().detail.contains("40 of 120"))
    }

    @Test fun wordsUnderTheStatusBar() {
        assertEquals(listOf(Kind.BAR to "k0"), kinds(node(0, Box(40, 10, 400, 90), text = true)))
    }

    @Test fun aBackgroundUnderTheBarIsFine() {
        assertTrue(kinds(node(0, Box(0, 0, 1080, 600))).isEmpty())
    }

    @Test fun aSmallTargetIsFlagged() {
        val f = Rules.check(listOf(node(0, Box(100, 300, 163, 363), tappable = true)), bars, screen, d)
        assertEquals(Kind.SMALL, f.single().kind)
        assertEquals("24 × 24 dp, under 48 dp", f.single().detail)
    }

    @Test fun aSmallToggleInsideItsRowIsForgiven() {
        assertTrue(kinds(node(0, Box(0, 300, 1080, 500), tappable = true), node(1, Box(900, 360, 1000, 420), parent = 0, tappable = true)).isEmpty())
    }

    @Test fun twoTargetsOnTopOfEachOther() {
        val k = kinds(node(0, Box(100, 600, 500, 800), tappable = true), node(1, Box(200, 650, 600, 850), tappable = true))
        assertEquals(listOf(Kind.OVERLAP to "k0"), k)
    }

    @Test fun aChildInsideItsParentIsNotAnOverlap() {
        assertTrue(kinds(node(0, Box(0, 600, 1080, 900), tappable = true), node(1, Box(100, 650, 600, 850), parent = 0, tappable = true)).isEmpty())
    }

    @Test fun aCutTargetIsNotAlsoCalledSmall() {
        assertEquals(listOf(Kind.CUT to "k0"), kinds(node(0, Box(1050, 300, 1100, 340), tappable = true)))
    }

    @Test fun aRowHalfScrolledOutOfItsListIsFine() {
        assertTrue(kinds(node(0, Box(0, 2300, 1080, 2400), tappable = true, text = true, laidOut = 1080 to 300, textCut = 10 to 40, edge = true)).isEmpty())
    }

    // 11 Dec 2026: a list row passing under the status bar lower down is mid-scroll, not a fault
    @Test fun lowerDownARowUnderTheStatusBarIsFine() {
        val row = Node(0, -1, "k0", "Phone", Box(0, 20, 1080, 180), window, true, true, inList = true)
        assertTrue(Rules.check(listOf(row), bars, screen, d, lower = true).isEmpty())
    }

    @Test fun atRestARowUnderTheStatusBarIsStillAFault() {
        val row = Node(0, -1, "k0", "Phone", Box(0, 20, 1080, 180), window, true, true, inList = true)
        assertEquals(listOf(Kind.BAR), Rules.check(listOf(row), bars, screen, d).map { it.kind })
    }

    @Test fun lowerDownARowUnderTheNavigationBarIsStillAFault() {
        val row = Node(0, -1, "k0", "Last", Box(0, 2380, 1080, 2520), window, true, true, inList = true)
        assertEquals(listOf(Kind.BAR), Rules.check(listOf(row), bars, screen, d, lower = true).map { it.kind })
    }

    @Test fun lowerDownWordsOutsideAListUnderTheStatusBarAreStillAFault() {
        val title = Node(0, -1, "k0", "Title", Box(40, 10, 400, 90), window, false, true)
        assertEquals(listOf(Kind.BAR), Rules.check(listOf(title), bars, screen, d, lower = true).map { it.kind })
    }

    // 11 Dec 2026: half-folded, the display turned before the app's window followed
    @Test fun aWindowOffTheScreenIsAMisreadNotACut() {
        val turned = Box(0, 0, 2520, 1080)
        val root = Node(0, -1, "k0", "FrameLayout", turned, turned, false, false)
        assertTrue(Rules.check(listOf(root), emptyList(), screen, d).isEmpty())
    }


    // ---- The main screen's taskbar, left on the cover (23 Dec 2026), in the emulator's sizes

    private fun taskbar(w: Int, h: Int, tall: Int) = Bar("taskbar", Box(0, h - tall, w, h))

    @Test fun aTaskbarOnTheCoverIsLeftBehind() {
        assertTrue(Rules.leftBehind(listOf(taskbar(1920, 823, 105)), Box(0, 0, 1920, 823), 2f))
        assertTrue(Rules.leftBehind(listOf(taskbar(823, 1920, 105)), Box(0, 0, 823, 1920), 2f))
    }

    @Test fun onTheMainScreenItBelongs() {
        assertFalse(Rules.leftBehind(listOf(taskbar(1503, 1568, 105)), Box(0, 0, 1503, 1568), 1.75f))
        assertFalse(Rules.leftBehind(listOf(taskbar(1568, 1503, 105)), Box(0, 0, 1568, 1503), 1.75f))
    }

    @Test fun theCoversOwnBarsAreNotWaitedFor() =
        assertFalse(Rules.leftBehind(listOf(Bar("status bar", Box(0, 0, 1920, 48)), Bar("navigation bar", Box(0, 775, 1920, 823))), Box(0, 0, 1920, 823), 2f))
}
