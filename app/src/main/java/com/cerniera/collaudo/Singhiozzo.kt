package com.cerniera.collaudo

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** One list glided down and back, as its frames came. */
data class Glide(
    val box: Box,
    val sideways: Boolean,
    val frames: Int,
    /** Frames that came late. */
    val late: Int,
    /** How late the worst of them was, in ms. */
    val worst: Float,
    /** Ms of lateness for each second of movement: what the eye adds up. */
    val hitch: Float,
    /** The screen's rate at the time, or 0 if it wasn't told. */
    val hz: Int,
    /** The screenful the worst frame came on, from 1. */
    val deep: Int,
) {
    val stutters get() = hitch > Singhiozzo.STUTTER_MS
}

/**
 * How a shape moved. [glides] is empty where nothing scrolls; [why] says why nothing could be timed. [turn]: how long
 * the app took to draw itself again on being folded or turned into this shape, in ms, where that was seen.
 */
data class Timing(val glides: List<Glide>, val turn: Int? = null, val why: String? = null) {
    val timed get() = why == null
    val slowTurn get() = turn != null && turn > Singhiozzo.SLOW_TURN_MS
}

/**
 * Singhiozzo, "a hiccup" (1 Jan 2027): a walk times frames as well as checking layout, and flags any shape that
 * stutters. The app times itself, through the Kit ([com.cerniera.kit.Singhiozzo]); what its frames mean is decided
 * here, in plain Kotlin tested on the build machine.
 *
 * **Scrolling flags a shape**: each list in front is glided down and back, and its lateness added up. A shape is
 * flagged only if it stutters twice running, and the better of the two is kept, so one interruption from elsewhere on
 * the phone is never a fault. **A slow fold or turn is only said**, on a line of its own: most apps draw everything
 * afresh then (Mechack's choice, 1 Jan 2027).
 */
object Singhiozzo {
    /** Lateness a second above which scrolling is flagged. Apple's line for its own apps: under 5 good, over 10 plainly seen. */
    const val STUTTER_MS = 10f
    /** A frame this little late is the clock's own grain. */
    const val GRAIN_NS = 1_000_000L
    /** Less movement than this can't be judged. */
    const val LEAST_NS = 300_000_000L
    /** An estimate, to settle on the Fold: longer than this to draw a new shape is seen as a pause. */
    const val SLOW_TURN_MS = 400
    /** A frame begun this close to the app being told of a new shape may be the one that drew it. */
    const val NEAR_NS = 1_000_000_000L
    const val KEY = "Stutter:Scrolling"

    /**
     * Judges one glide from what the app gave: [frames] three numbers to a frame (due, took, allowed), [where] two to
     * a step (when, how far down), in ns and px. Null when there is too little to judge.
     */
    fun judge(box: Box, sideways: Boolean, frames: LongArray, where: LongArray, hz: Float): Glide? {
        val n = frames.size / 3
        if (n == 0) return null
        var late = 0; var sum = 0L; var worst = 0L; var worstAt = 0L
        var from = Long.MAX_VALUE; var to = 0L
        for (i in 0 until n) {
            val due = frames[i * 3]; val took = frames[i * 3 + 1]; val over = took - frames[i * 3 + 2]
            if (due < from) from = due
            if (due + took > to) to = due + took
            if (over <= GRAIN_NS) continue
            late++; sum += over
            if (over > worst) { worst = over; worstAt = due }
        }
        val span = to - from
        if (span < LEAST_NS) return null
        val tall = max(1, if (sideways) box.w else box.h)
        val far = (0 until where.size / 2).minByOrNull { abs(where[it * 2] - worstAt) }?.let { where[it * 2 + 1] } ?: 0L
        return Glide(box, sideways, n, late, worst / 1e6f, sum / 1e6f / (span / 1e9f), hz.roundToInt(), if (late == 0) 1 else (far / tall).toInt() + 1)
    }

    /** The same lists glided twice: the better of each. A list met only once is kept as it was. */
    fun better(a: List<Glide>, b: List<Glide>): List<Glide> = a.mapIndexed { i, g -> b.getOrNull(i)?.takeIf { it.box == g.box && it.hitch < g.hitch } ?: g }

    /**
     * How long the app took to draw itself after it was told of the new shape, in ms: from each time it was told to
     * the end of the first frame finished after it, the longest of them. Android can also resize the app's window, and
     * have it drawn, before it tells the app (build 113): so the longest frame begun close to the telling counts too.
     * Null where it was never told (half-folding alone changes nothing for an app).
     */
    fun turn(changes: LongArray, frames: LongArray): Int? {
        val all = (0 until frames.size / 3).map { frames[it * 3] to frames[it * 3 + 1] }
        return changes.toList().flatMap { c ->
            listOfNotNull(all.map { (due, took) -> due + took }.filter { it > c }.minOrNull()?.let { it - c },
                all.filter { (due, _) -> abs(due - c) < NEAR_NS }.maxOfOrNull { (_, took) -> took })
        }.maxOrNull()?.let { (it / 1e6).roundToInt() }
    }

    /** What to look at in a shape: its glides that stutter, the worst as the same fault in every shape. */
    fun findings(t: Timing): List<Finding> = t.glides.filter { it.stutters }.sortedByDescending { it.hitch }.mapIndexed { i, g ->
        Finding(Kind.STUTTER, if (i == 0) KEY else "$KEY#${i + 1}", if (g.sideways) "Scrolling sideways" else "Scrolling", g.box, words(g), bad = g.hitch)
    }

    fun words(g: Glide) = "${g.late} of ${g.frames} frames late, the worst by ${g.worst.roundToInt()} ms" + if (g.deep > 1) ", about ${g.deep} screenfuls down" else ""

    /** The lines for under a shape's frame, each with whether it asks to be looked at. */
    fun lines(t: Timing): List<Pair<String, Boolean>> {
        val out = ArrayList<Pair<String, Boolean>>()
        out += when {
            t.why != null -> t.why to false
            t.glides.isEmpty() -> "Nothing here scrolls, so there was no movement to time" to false
            t.glides.any { it.stutters } -> "Stutters as it scrolls" to true
            else -> "Scrolls smoothly" to false
        }
        if (t.slowTurn) out += "Slow into this shape: ${seconds(t.turn!!)} before it was drawn again" to true
        return out
    }

    /** For The numbers. */
    fun numbers(t: Timing): String = buildList {
        t.why?.let { add(it) }
        t.glides.forEach { g -> add("${if (g.sideways) "Sideways" else "Scrolling"}: ${words(g)}. ${"%.1f".format(java.util.Locale.UK, g.hitch)} ms late a second" + (if (g.hz > 0) ", at ${g.hz} Hz" else "")) }
        t.turn?.let { add("Drawn again $it ms after the app was told of this shape") }
    }.joinToString("\n")

    private fun seconds(ms: Int) = if (ms < 1000) "$ms ms" else "%.1f s".format(java.util.Locale.UK, ms / 1000f)
}
