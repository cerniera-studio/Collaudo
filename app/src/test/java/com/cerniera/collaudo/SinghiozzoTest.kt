package com.cerniera.collaudo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Singhiozzo's plain parts: what counts as late, what flags a shape, how long a turn took, and how it is held against the last walk. */
class SinghiozzoTest {
    private val ms = 1_000_000L
    private val box = Box(0, 100, 1000, 1100)
    private val start = 50_000 * ms

    /** A second of frames at 120 a second, each in [took] ms but for those given, allowed [allowed]. */
    private fun frames(n: Int = 120, took: Long = 6, allowed: Long = 12, vararg slow: Pair<Int, Long>): LongArray {
        val odd = slow.toMap()
        return (0 until n).flatMap { i -> listOf(start + i * 1000 * ms / 120, (odd[i] ?: took) * ms, allowed * ms) }.toLongArray()
    }
    /** 2000 px a second straight down. */
    private val where = (0 until 120).flatMap { listOf(start + it * 1000 * ms / 120, it * 2000L / 120) }.toLongArray()
    private fun judge(f: LongArray) = Singhiozzo.judge(box, false, f, where, 120f)

    @Test fun framesOnTimeAreSmooth() {
        val g = judge(frames())!!
        assertEquals(120, g.frames); assertEquals(0, g.late); assertEquals(0f, g.hitch, 0f); assertFalse(g.stutters)
        // A hair over what it was allowed is the clock's grain, not a late frame
        assertEquals(0, judge(frames(took = 13))!!.late)
    }

    @Test fun oneSmallCatchIsNotAStutterButAHeldFrameIs() {
        assertFalse(judge(frames(slow = arrayOf(40 to 20L)))!!.stutters)
        val g = judge(frames(slow = arrayOf(90 to 112L)))!!
        assertTrue(g.stutters); assertEquals(1, g.late); assertEquals(100f, g.worst, 0.01f)
        // 1500 px down a list 1000 px tall: the second screenful
        assertEquals(2, g.deep)
    }

    @Test fun manySmallCatchesAddUp() {
        assertTrue(judge(frames(slow = (0 until 120 step 10).map { it to 16L }.toTypedArray()))!!.stutters)
    }

    @Test fun tooLittleMovementIsNotJudged() {
        assertNull(judge(LongArray(0)))
        assertNull(judge(frames(n = 10)))
    }

    @Test fun theBetterOfTwoGlidesCounts() {
        val bad = judge(frames(slow = arrayOf(90 to 112L)))!!; val good = judge(frames())!!
        assertEquals(listOf(good), Singhiozzo.better(listOf(bad), listOf(good)))
        assertEquals(listOf(good), Singhiozzo.better(listOf(good), listOf(bad)))
        // Another list altogether, or none: what was found first stands
        assertEquals(listOf(bad), Singhiozzo.better(listOf(bad), listOf(good.copy(box = Box(0, 0, 5, 5)))))
        assertEquals(listOf(bad), Singhiozzo.better(listOf(bad), emptyList()))
    }

    @Test fun aTurnIsTimedToTheFirstFrameFinishedAfterIt() {
        // Told at 100 ms; a frame already under way ends before; the next, due at 110, takes 300
        val f = longArrayOf(90 * ms, 8 * ms, 12 * ms, 110 * ms, 300 * ms, 12 * ms, 420 * ms, 8 * ms, 12 * ms)
        assertEquals(310, Singhiozzo.turn(longArrayOf(100 * ms), f))
        // Told twice (a fold is two changes): the longer wait
        assertEquals(310, Singhiozzo.turn(longArrayOf(100 * ms, 415 * ms), f))
        assertNull(Singhiozzo.turn(longArrayOf(), f))
        // Told only once it had all been drawn (build 113): the frame that drew it is the long one just before
        assertEquals(300, Singhiozzo.turn(longArrayOf(900 * ms), f))
        // Nothing drawn anywhere near it: nothing to say
        assertNull(Singhiozzo.turn(longArrayOf(9000 * ms), f))
    }

    @Test fun aSlowTurnIsSaidButFlagsNothing() {
        val t = Timing(listOf(judge(frames())!!), turn = 620)
        assertTrue(Singhiozzo.findings(t).isEmpty())
        assertEquals(listOf("Scrolls smoothly" to false, "Slow into this shape: 620 ms before it was drawn again" to true), Singhiozzo.lines(t))
        assertEquals(1, Singhiozzo.lines(t.copy(turn = 200)).size)
    }

    // ---- Against the last walk ------------------------------------------------------------------

    private fun shot(s: Shape, t: Timing?) = Shot(s, "p.jpg", 1000, 2000, 2f, t?.let { Singhiozzo.findings(it) }.orEmpty(), emptyMap(), lower = Lower(1, 1), timing = t)
    private fun run(build: Long, vararg s: Shot) = Run(build, "com.cerniera.x", "X", build, null, s.toList(), emptyMap())
    private val stutter get() = Timing(listOf(judge(frames(slow = arrayOf(90 to 112L)))!!))
    private val smooth get() = Timing(listOf(judge(frames())!!))

    @Test fun aStutterIsOneFaultInEveryShapeAndHeldAgainstTheLastBuild() {
        val now = run(2, shot(Shape.COVER_UP, stutter), shot(Shape.MAIN_UP, stutter))
        val c = Riscontro.hold(now, run(1, shot(Shape.COVER_UP, smooth), shot(Shape.MAIN_UP, smooth)), emptyList())
        assertEquals(1, c.count(Standing.NEW)); assertEquals(2, c.of(Standing.NEW)[0].spots.size)
        assertEquals(1, Riscontro.hold(run(3, shot(Shape.COVER_UP, smooth)), now, emptyList()).count(Standing.GONE))
        assertTrue(now.clean.isEmpty())
    }

    @Test fun aWalkFromBeforeTimingHasNothingToHoldItAgainst() {
        val old = run(1, shot(Shape.COVER_UP, null)); val now = run(2, shot(Shape.COVER_UP, stutter))
        val c = Riscontro.hold(now, old, emptyList())
        assertEquals(0, c.count(Standing.NEW)); assertEquals(1, c.count(Standing.OPEN))
        assertEquals(listOf("Cover, upright, scrolling: not timed last time"), c.left)
        // And one that couldn't be timed this time isn't cured
        val back = Riscontro.hold(run(3, shot(Shape.COVER_UP, Timing(emptyList(), why = "Not timed: x"))), now, emptyList())
        assertEquals(0, back.count(Standing.GONE)); assertEquals(1, back.left.size)
    }

    @Test fun timingSurvivesBeingSavedAndRead() {
        val r = run(1, shot(Shape.COVER_UP, stutter.copy(turn = 250)), shot(Shape.MAIN_UP, Timing(emptyList(), why = "Not timed: x")), shot(Shape.HALF, null))
        assertEquals(r, Runs.read(Runs.write(r).toString()))
    }
}
