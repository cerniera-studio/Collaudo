package com.cerniera.collaudo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Riscontro: what is new, gone and still there between two walks, and what stays set aside. */
class RiscontroTest {
    private val d = 2f
    private val toEnd = Lower(3, 1)
    private fun small(key: String, x: Int, y: Int, w: Int = 80, h: Int = 80, page: Int = 0) =
        Finding(Kind.SMALL, key, key.substringAfter(':').ifBlank { "View" }, Box(x, y, x + w, y + h), "${w / 2} × ${h / 2} dp, under 48 dp", page, Rules.short(Box(x, y, x + w, y + h), d))
    private fun cut(key: String, x: Int, y: Int, bad: Float = 20f, w: Int = 400, h: Int = 60, page: Int = 0) =
        Finding(Kind.CUT, key, key.substringAfter(':'), Box(x, y, x + w, y + h), "shows ${100 - bad.toInt()}%", page, bad)
    private fun shot(s: Shape, vararg f: Finding, lower: Lower? = toEnd, density: Float = d) = Shot(s, "p.jpg", 1000, 2000, density, f.toList(), emptyMap(), lower = lower)
    private fun run(id: Long, build: Long, vararg s: Shot, pkg: String = "app") = Run(id, pkg, "App", build, null, s.toList(), emptyMap())
    private fun Compared.keys(s: Standing) = of(s).map { it.key }

    @Test fun newGoneAndStillThere() {
        val then = run(1, 60, shot(Shape.COVER_UP, small("Button:Reset", 0, 100), small("Button:Use", 0, 300)))
        val now = run(2, 61, shot(Shape.COVER_UP, small("Button:Use", 0, 300), small("Button:Choose", 0, 900)))
        val c = Riscontro.compare(now, listOf(now, then), emptyList())
        assertEquals(listOf("Button:Choose"), c.keys(Standing.NEW))
        assertEquals(listOf("Button:Reset"), c.keys(Standing.GONE))
        assertEquals(listOf("Button:Use"), c.keys(Standing.STILL))
        assertEquals("1 new, 1 gone, 1 still there", c.words)
        assertEquals("since build 60", c.since)
        assertEquals(2, c.asking)
    }

    @Test fun oneFaultInFiveShapesIsOne() {
        val now = run(2, 61, *Shape.entries.map { shot(it, small("Button:Reset", 0, 100)) }.toTypedArray())
        val then = run(1, 60, *Shape.entries.map { shot(it) }.toTypedArray())
        val c = Riscontro.compare(now, listOf(now, then), emptyList())
        assertEquals(1, c.count(Standing.NEW))
        assertEquals(Shape.entries.toList(), c.entries.single().shapes)
        assertEquals("40 × 40 dp, under 48 dp", c.entries.single().detail)
    }

    @Test fun heldAgainstTheLastWalkOfAnOlderBuild() {
        val a = run(1, 59); val b = run(2, 60, shot(Shape.COVER_UP)); val c = run(3, 61, shot(Shape.COVER_UP)); val e = run(4, 61, shot(Shape.COVER_UP)); val other = run(5, 1, shot(Shape.COVER_UP), pkg = "other")
        val all = listOf(a, b, c, e, other)
        assertEquals(2L, Riscontro.before(e, all)?.id)
        // No older build was walked: the walk before, of the same build
        assertEquals(3L, Riscontro.before(e, listOf(c, e))?.id)
        assertEquals("since the walk before", Riscontro.compare(e, listOf(c, e), emptyList()).since)
        assertNull(Riscontro.before(b, all))
    }

    @Test fun theFirstWalkJustSaysWhatToLookAt() {
        val c = Riscontro.compare(run(1, 60, shot(Shape.COVER_UP, small("Button:Reset", 0, 0))), emptyList(), emptyList())
        assertEquals("1 to look at", c.words); assertTrue(c.left.isEmpty()); assertNull(c.since)
        assertEquals("clean in every shape walked", Riscontro.compare(run(1, 60, shot(Shape.COVER_UP)), emptyList(), emptyList()).words)
    }

    @Test fun aClockOrARewordedButtonIsStillTheSameView() {
        val then = run(1, 60, shot(Shape.COVER_UP, cut("TextView:14:02", 100, 100), small("Button:Reset", 0, 600)))
        val now = run(2, 61, shot(Shape.COVER_UP, cut("TextView:09:41", 102, 100), small("Button:Reset all", 0, 600, 84)))
        val c = Riscontro.compare(now, listOf(then), emptyList())
        assertEquals("2 still there", c.words)
        assertEquals("14:02", c.entries.first().wasCalled)
    }

    @Test fun anIdIsNeverMatchedByPlaceAlone() {
        val then = run(1, 60, shot(Shape.COVER_UP, small("app:id/one", 0, 100)))
        val now = run(2, 61, shot(Shape.COVER_UP, small("app:id/two", 0, 100)))
        assertEquals("1 new, 1 gone", Riscontro.compare(now, listOf(then), emptyList()).words)
    }

    @Test fun viewsThatReadAlikeArePairedByPlace() {
        // Three switches; the first is put right, so the others are numbered one lower
        val then = run(1, 60, shot(Shape.COVER_UP, small("Toggle:Switch", 800, 100), small("Toggle:Switch#2", 800, 300), small("Toggle:Switch#3", 800, 500)))
        val now = run(2, 61, shot(Shape.COVER_UP, small("Toggle:Switch", 800, 300), small("Toggle:Switch#2", 800, 500)))
        val c = Riscontro.compare(now, listOf(then), emptyList())
        assertEquals("1 gone, 2 still there", c.words)
        assertEquals(100, c.of(Standing.GONE).single().spots.single().was!!.box.t)
    }

    @Test fun aWordlessViewIsKnownOnlyByItsPlace() {
        val then = run(1, 60, shot(Shape.COVER_UP, small("View:", 0, 100)))
        assertEquals("1 still there", Riscontro.compare(run(2, 61, shot(Shape.COVER_UP, small("View:#2", 0, 104))), listOf(then), emptyList()).words)
        assertEquals("1 new, 1 gone", Riscontro.compare(run(2, 61, shot(Shape.COVER_UP, small("View:", 0, 900))), listOf(then), emptyList()).words)
    }

    @Test fun aNamedViewThatMovedIsStillThereAndAnotherDisplaySizeMovesNothing() {
        val then = run(1, 60, shot(Shape.COVER_UP, small("Button:Reset", 0, 100), small("View:", 400, 400)))
        val now = run(2, 61, shot(Shape.COVER_UP, small("Button:Reset", 0, 1500, 120, 120), small("View:", 600, 600, 120, 120), density = 3f))
        assertEquals("2 still there", Riscontro.compare(now, listOf(then), emptyList()).words)
    }

    @Test fun smallerThanLastTimeIsWorse() {
        val then = run(1, 60, shot(Shape.COVER_UP, small("Button:Reset", 0, 100, 80, 80)))
        assertTrue(Riscontro.compare(run(2, 61, shot(Shape.COVER_UP, small("Button:Reset", 0, 100, 60, 80))), listOf(then), emptyList()).entries.single().worse)
        assertFalse(Riscontro.compare(run(2, 61, shot(Shape.COVER_UP, small("Button:Reset", 0, 100, 79, 80))), listOf(then), emptyList()).entries.single().worse)
        // A walk kept from before badness was measured still has its sizes
        val old = run(1, 60, shot(Shape.COVER_UP, small("Button:Reset", 0, 100).copy(bad = Float.NaN)))
        assertTrue(Riscontro.compare(run(2, 61, shot(Shape.COVER_UP, small("Button:Reset", 0, 100, 60, 80))), listOf(old), emptyList()).entries.single().worse)
    }

    @Test fun aShapeNotWalkedBothTimesIsLeftOutAndSaysSo() {
        val then = run(1, 60, shot(Shape.COVER_UP), shot(Shape.MAIN_UP, small("Button:Use", 0, 0)))
        val now = run(2, 61, shot(Shape.COVER_UP), shot(Shape.HALF, small("Button:Reset", 0, 0)))
        val c = Riscontro.compare(now, listOf(then), emptyList())
        assertEquals("1 not compared", c.words)
        assertEquals(listOf("Main screen, upright: not walked this time", "Half-folded: not walked last time"), c.left)
        assertEquals(1, c.asking)
    }

    @Test fun lowerDownIsComparedOnlyWhereBothWereReadToTheEnd() {
        val cutShort = Lower(1, 1, "Stopped", interrupted = true)
        val then = run(1, 60, shot(Shape.COVER_UP, small("Button:Deep", 0, 100, page = 2)))
        val now = run(2, 61, shot(Shape.COVER_UP, small("Button:Top", 0, 100), lower = cutShort))
        val c = Riscontro.compare(now, listOf(then), emptyList())
        assertEquals("1 new", c.words)
        assertTrue(c.left.single().contains("can't be called gone"))
        val back = Riscontro.compare(run(3, 62, shot(Shape.COVER_UP, small("Button:Deep", 0, 100, page = 2))), listOf(now), emptyList())
        assertEquals("1 gone, 1 not compared", back.words)
    }

    private fun aside(reason: Reason, r: Run, words: String = ""): List<Judged> {
        val c = Riscontro.hold(r, null, emptyList())
        return Riscontro.judge(c.entries.first(), r, reason, words, 99, emptyList())
    }

    @Test fun setAsideStaysQuietUntilItGetsWorse() {
        val r = run(1, 60, shot(Shape.COVER_UP, small("Button:Reset", 0, 100)))
        val j = aside(Reason.FALSE_ALARM, r, " wraps normally ")
        assertEquals("False alarm: wraps normally", j.single().says)
        val same = Riscontro.compare(run(2, 61, shot(Shape.COVER_UP, small("Button:Reset", 0, 140))), listOf(r), j)
        assertEquals("nothing else to look at, 1 set aside", same.words); assertEquals(0, same.asking)
        val worse = Riscontro.compare(run(2, 61, shot(Shape.COVER_UP, small("Button:Reset", 0, 100, 60, 60))), listOf(r), j)
        assertEquals("1 came back", worse.words)
        assertEquals("Worse than when set aside as false alarm: was 40 × 40 dp, under 48 dp", worse.entries.single().whys.single())
    }

    @Test fun setAsideComesBackInAnotherShape() {
        val r = run(1, 60, shot(Shape.COVER_UP, small("Button:Reset", 0, 100)), shot(Shape.MAIN_UP))
        val c = Riscontro.compare(run(2, 61, shot(Shape.COVER_UP, small("Button:Reset", 0, 100)), shot(Shape.MAIN_UP, small("Button:Reset", 0, 100))), listOf(r), aside(Reason.MEANT, r))
        assertEquals("1 came back, 1 set aside", c.words)
        assertEquals(listOf(Shape.MAIN_UP), c.of(Standing.BACK).single().shapes)
    }

    @Test fun laterComesBackOnTheNextBuild() {
        val r = run(1, 60, shot(Shape.COVER_UP, small("Button:Reset", 0, 100))); val j = aside(Reason.LATER, r)
        assertEquals(1, Riscontro.compare(run(2, 60, shot(Shape.COVER_UP, small("Button:Reset", 0, 100))), listOf(r), j).count(Standing.ASIDE))
        assertEquals("Put off on build 60", Riscontro.compare(run(2, 61, shot(Shape.COVER_UP, small("Button:Reset", 0, 100))), listOf(r), j).of(Standing.BACK).single().whys.single())
    }

    @Test fun settingOneSwitchAsideDoesNotHideTheOthers() {
        val r = run(1, 60, shot(Shape.COVER_UP, small("Toggle:Switch", 800, 300)))
        val now = run(2, 61, shot(Shape.COVER_UP, small("Toggle:Switch", 800, 100), small("Toggle:Switch#2", 800, 300)))
        val c = Riscontro.compare(now, listOf(r), aside(Reason.MEANT, r))
        // The one judged is the one in its place, though it is numbered differently now
        assertEquals(300, c.of(Standing.ASIDE).single().spots.single().now!!.box.t)
        assertEquals(1, c.asking)
    }

    @Test fun oneSetAsideThatStopsIsNotARepair() {
        val r = run(1, 60, shot(Shape.COVER_UP, small("Button:Reset", 0, 100)))
        assertEquals("clean in every shape walked", Riscontro.compare(run(2, 61, shot(Shape.COVER_UP)), listOf(r), aside(Reason.FALSE_ALARM, r)).words)
    }

    @Test fun aShapeCleanButForWhatWasSetAsideIsNeverPlainlyClean() {
        val r = run(1, 60, shot(Shape.COVER_UP, small("Button:Reset", 0, 100)), shot(Shape.MAIN_UP), shot(Shape.MAIN_TURNED, small("Button:Reset", 0, 100), small("Button:Use", 0, 500)))
        val c = Riscontro.hold(r, null, aside(Reason.MEANT, r))
        assertEquals(mapOf(Shape.COVER_UP to 1), c.cleanButAside)
        assertEquals(listOf(Shape.MAIN_UP), r.clean)
    }

    @Test fun judgingAgainReplacesTheOldJudgementAndKeepsShapesNotWalked() {
        val r = run(1, 60, shot(Shape.COVER_UP, small("Button:Reset", 0, 100)), shot(Shape.HALF, small("Button:Reset", 0, 100)))
        val j = aside(Reason.MEANT, r)
        val now = run(2, 61, shot(Shape.COVER_UP, small("Button:Reset", 0, 100, 60, 60)))
        val c = Riscontro.compare(now, listOf(r), j)
        val again = Riscontro.judge(c.entries.first(), now, Reason.FALSE_ALARM, "", 100, j)
        assertEquals(1, again.size)
        assertEquals(setOf(Shape.HALF, Shape.COVER_UP), again.single().marks.keys)
        assertEquals(1, Riscontro.compare(now, listOf(r), again).count(Standing.ASIDE))
    }

    @Test fun everyAppKeepsTheWalksItIsHeldAgainst() {
        // Fourteen apps walked twice, then one app walked four more times on one build
        var id = 0L
        val runs = ArrayList<Run>()
        for (round in 1L..2L) for (a in 1..14) runs += run(++id, round, pkg = "app$a", s = arrayOf(shot(Shape.COVER_UP)))
        repeat(4) { runs += run(++id, 3, pkg = "app1", s = arrayOf(shot(Shape.COVER_UP))) }
        val kept = Riscontro.keep(runs, 24)
        for (a in 1..14) {
            val own = runs.filter { it.pkg == "app$a" }
            val last = own.maxBy { it.id }
            assertTrue(last.id in kept); assertTrue(Riscontro.before(last, own)!!.id in kept)
        }
        assertEquals(29, kept.size)
        assertEquals(24, Riscontro.keep((1L..40L).map { run(it, it, shot(Shape.COVER_UP)) }, 24).size)
    }

    @Test fun walksAndJudgementsSurviveBeingSavedAndRead() {
        val r = run(1, 60, shot(Shape.COVER_UP, small("Button:Reset", 0, 100), cut("TextView:x", 0, 0).copy(bad = Float.NaN))).copy(by = 46)
        assertEquals(r, Runs.read(Runs.write(r).toString()))
        val j = aside(Reason.LATER, r, "after Christmas")
        assertEquals(j, Judgements.read(Judgements.write(j).toString()))
    }
}
