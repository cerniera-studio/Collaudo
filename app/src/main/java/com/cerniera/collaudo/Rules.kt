package com.cerniera.collaudo

import kotlin.math.max
import kotlin.math.min

/** A rectangle in screen pixels. */
data class Box(val l: Int, val t: Int, val r: Int, val b: Int) {
    val w get() = r - l
    val h get() = b - t
    val empty get() = w <= 0 || h <= 0
    val area: Long get() = if (empty) 0L else w.toLong() * h
    fun intersect(o: Box) = Box(max(l, o.l), max(t, o.t), min(r, o.r), min(b, o.b))
    fun contains(o: Box, slack: Int = 0) = o.l >= l - slack && o.t >= t - slack && o.r <= r + slack && o.b <= b + slack
    override fun toString() = "[$l, $t, $r, $b]"
}

/**
 * One view of the app under test, as the accessibility service read it. Boxes are on screen, already
 * clipped by the view's parents (that is how Android reports them), so a view cut off by its parent is
 * found by comparing its box with the size it was laid out at, and text by which characters are shown.
 */
data class Node(
    val id: Int,
    /** Index of the parent in the same list, or -1. */
    val parent: Int,
    /** The same view in another shape has the same key: its resource id, else its class and words. */
    val key: String,
    val label: String,
    val box: Box,
    /** The window the view belongs to. */
    val window: Box,
    val tappable: Boolean,
    val hasText: Boolean,
    /** The width and height the view was laid out at, in px, where its layout gave a fixed size. */
    val laidOut: Pair<Int, Int>? = null,
    /** Text only: (shown, total) non-blank characters, set when the last ones are not on screen. */
    val textCut: Pair<Int, Int>? = null,
    /** At the edge of a scrolling list it belongs to: partly scrolled out of view, which is no fault. */
    val atScrollEdge: Boolean = false,
    /** Inside a scrolling list. Lower down, such a view passing under the status bar is mid-scroll, not a fault. */
    val inList: Boolean = false,
)

enum class Kind(val word: String, val serious: Boolean) {
    CUT("Cut off", true),
    BAR("Under a bar", true),
    SMALL("Too small to tap", false),
    OVERLAP("Taps overlap", false),
    // Singhiozzo: late frames as a list is scrolled
    STUTTER("Stutters", true),
    // Cornice: a widget's words, as they hang on the home screen
    COLLIDE("Words collide", true),
    PAST("Past the frame", true),
    SHORT("Cut short", true),
    EARLY("Ends early", false);

    companion object { fun of(name: String) = entries.firstOrNull { it.name == name } ?: CUT }
}

/**
 * [page] is the screenful it was found on: 0 at rest, then 1, 2, … lower down a list (Fino in fondo).
 * [bad] is how bad it is, for holding one walk against another (Riscontro): for a small tap target the
 * dp it falls short by, for a stutter the ms of lateness a second, for anything else the share of it, in percent, that is cut, covered or shared.
 * NaN in walks kept from before it was measured.
 */
data class Finding(val kind: Kind, val key: String, val label: String, val box: Box, val detail: String, val page: Int = 0, val bad: Float = Float.NaN)

/** A system bar on screen: "status bar", "navigation bar" or "taskbar". */
data class Bar(val name: String, val box: Box)

/**
 * Collaudo's four checks, kept free of Android so they are tested on the build machine.
 *
 * - **Cut off:** a view that leaves its window or the screen; a view drawn smaller than it was laid
 *   out (its parent clips it); text whose last characters are not on screen. A view at the edge of
 *   the list it scrolls in is only partly scrolled into view, so only the first test applies to it.
 * - **Under a bar:** words or a tap target with more than a third of itself under a system bar.
 * - **Too small to tap:** a tap target under 48 dp either way, unless a larger tap target around it
 *   catches the near miss (a Toggle inside its Row).
 * - **Taps overlap:** two tap targets, neither inside the other, sharing a quarter of the smaller.
 */
object Rules {
    const val MIN_TAP_DP = 48f
    /** A clipped view must lose this share of its laid-out size before it counts as cut off. */
    const val CLIP_SHARE = 0.1f
    const val BAR_SHARE = 1f / 3f
    const val OVERLAP_SHARE = 0.25f
    /** A wordless tap target covering this much of its window is a scrim, left out of the overlap check. */
    const val SCRIM_SHARE = 0.9f

    /** Android gives a taskbar only to screens at least this wide at their narrowest: the main screen, never the cover. */
    const val TASKBAR_MIN_DP = 600f

    /**
     * A taskbar on a screen too small to have one: the main screen's, not yet taken away after the fold
     * (23 Dec 2026). It lay over the foot of the turned cover for some seconds while the launcher caught up,
     * and whatever was beneath it read as under a bar in one walk and not in the next.
     */
    fun leftBehind(bars: List<Bar>, screen: Box, density: Float): Boolean =
        min(screen.w, screen.h) / density < TASKBAR_MIN_DP && bars.any { it.name == "taskbar" }

    /** How far a tap target falls short of 48 dp, both ways together, in dp. */
    fun short(b: Box, density: Float) = max(0f, MIN_TAP_DP - b.w / density) + max(0f, MIN_TAP_DP - b.h / density)

    /** The share of [whole] that [part] leaves uncovered, in percent. */
    private fun lost(part: Float, whole: Float) = if (whole <= 0f) 0f else (100f * (1f - part / whole)).coerceIn(0f, 100f)

    /**
     * [lower]: a screenful lower down a list (Fino in fondo), not the shape at rest. There, rows of an
     * edge-to-edge list scroll up under the status bar as they leave, as on any phone: only at rest is
     * something under the status bar a fault.
     */
    fun check(nodes: List<Node>, bars: List<Bar>, screen: Box, density: Float, lower: Boolean = false): List<Finding> {
        val out = ArrayList<Finding>()
        val minTap = (MIN_TAP_DP * density).toInt() - 1
        fun dp(px: Int) = (px / density + 0.5f).toInt()
        val cut = HashSet<Int>()

        for (n in nodes) {
            if (n.box.empty) continue
            // Leaves its window or the screen
            val leaves = when {
                !n.window.contains(n.box, 2) -> "reaches past its window (${dp(n.window.w)} × ${dp(n.window.h)} dp)"
                // Only when its window is on the screen: a window off the screen is a misread (the display
                // turned or folded before the app's windows followed, seen half-folded on the Fold, 11 Dec 2026)
                !screen.contains(n.box, 2) && screen.contains(n.window, 2) -> "reaches past the edge of the screen"
                else -> null
            }
            // Drawn smaller than it was laid out: its parent clips it
            val clipped = n.laidOut?.takeIf { !n.atScrollEdge }?.let { (lw, lh) ->
                when {
                    lw > 0 && n.box.w < lw - max(2f, lw * CLIP_SHARE) -> "shows ${dp(n.box.w)} of its ${dp(lw)} dp width"
                    lh > 0 && n.box.h < lh - max(2f, lh * CLIP_SHARE) -> "shows ${dp(n.box.h)} of its ${dp(lh)} dp height"
                    else -> null
                }
            }
            val words = n.textCut?.takeIf { !n.atScrollEdge }?.let { (shown, total) -> if (shown == 0) "none of its words are on screen" else "shows $shown of $total characters: check the end" }
            (leaves ?: clipped ?: words)?.let {
                val bad = when {
                    leaves != null -> lost(n.box.intersect(n.window).intersect(screen).area.toFloat(), n.box.area.toFloat())
                    clipped != null -> n.laidOut!!.let { (lw, lh) -> max(if (lw > 0) lost(n.box.w.toFloat(), lw.toFloat()) else 0f, if (lh > 0) lost(n.box.h.toFloat(), lh.toFloat()) else 0f) }
                    else -> n.textCut!!.let { (shown, total) -> lost(shown.toFloat(), total.toFloat()) }
                }
                out += Finding(Kind.CUT, n.key, n.label, n.box, it, bad = bad); cut += n.id
            }
        }

        for (n in nodes) {
            if (n.box.empty || !(n.tappable || n.hasText)) continue
            val bar = bars.firstOrNull { b ->
                n.box.intersect(b.box).area > n.box.area * BAR_SHARE && !(lower && n.inList && b.name == "status bar")
            } ?: continue
            out += Finding(Kind.BAR, n.key, n.label, n.box, "under the ${bar.name}", bad = 100f * n.box.intersect(bar.box).area / n.box.area)
        }

        val byId = nodes.associateBy { it.id }
        fun ancestors(n: Node) = generateSequence(byId[n.parent]) { byId[it.parent] }
        for (n in nodes) {
            if (!n.tappable || n.box.empty || n.id in cut || n.atScrollEdge) continue
            if (n.box.w >= minTap && n.box.h >= minTap) continue
            if (ancestors(n).any { it.tappable && it.box.w >= minTap && it.box.h >= minTap }) continue
            out += Finding(Kind.SMALL, n.key, n.label, n.box, "${dp(n.box.w)} × ${dp(n.box.h)} dp, under ${MIN_TAP_DP.toInt()} dp", bad = short(n.box, density))
        }

        // A scrim (29 Nov 2026): a wordless tap target filling its window, laid behind a sheet or panel
        // so a tap outside closes it. Everything on top of it shares its area by design.
        fun scrim(n: Node) = !n.hasText && n.box.area >= n.window.area * SCRIM_SHARE
        val taps = nodes.filter { it.tappable && !it.box.empty && !scrim(it) }
        val related = HashMap<Int, Set<Int>>()
        fun line(n: Node) = related.getOrPut(n.id) { ancestors(n).map { it.id }.toSet() }
        val flagged = HashSet<Int>()
        for (i in taps.indices) for (j in i + 1 until taps.size) {
            val a = taps[i]; val b = taps[j]
            if (a.id in line(b) || b.id in line(a)) continue
            val shared = a.box.intersect(b.box).area
            if (shared <= 0 || shared < min(a.box.area, b.box.area) * OVERLAP_SHARE) continue
            if (a.id in flagged) continue
            flagged += a.id
            out += Finding(Kind.OVERLAP, a.key, a.label, a.box, "shares ${100 * shared / min(a.box.area, b.box.area)}% with \"${b.label}\"", bad = 100f * shared / min(a.box.area, b.box.area))
        }
        return out
    }
}
