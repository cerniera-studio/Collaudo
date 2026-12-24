package com.cerniera.collaudo

import com.cerniera.kit.CorniceRules
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One widget as it hung on the home screen when it was read. */
data class Hung(
    /** "Weather · Forecast·42": its name in the picker and its number, which is its own on the whole phone. */
    val key: String,
    val title: String,
    val box: Box,
    /** The home page (or turn of a stack) it was read on: 0 for the first picture of the shape. */
    val page: Int,
    /** Why its words couldn't be checked, or null when they were. */
    val why: String? = null,
) {
    val spoke get() = why == null
}

/** One run of a widget's words, where it stands on the screen. [shown] is as much of [box] as can be seen. */
data class Said(val text: String, val box: Box, val shown: Box, val full: String? = null, val mid: Boolean = false,
                /** In a list's row half scrolled out of view, which is no fault. */
                val scrolling: Boolean = false,
                /** On something pictured in the widget (a book's jacket), where words may cross by design. */
                val art: Boolean = false)

/**
 * Cornice ("a frame; the moulding a picture hangs in", 24 Dec 2026): the family's widgets checked as they hang on
 * the home screens, with the real music, diary and weather in them. A widget is a picture, so its words are what
 * the app that drew it says they are (the Kit's Cornice), laid here where the launcher really shows that picture.
 *
 * - **Words collide:** two runs of words whose ink overlaps by more than [TOUCH_DP] both ways. (Not two on one book's
 *   jacket, a picture whose words may cross by design; one of those and one of the widget's own still counts.)
 * - **Past the frame:** ink more than [PAST_DP] beyond the widget's own edge, or cut away before it reached the glass.
 * - **Cut short:** shortened part way through a word ("Meeting wi…").
 * - **Ends early:** shortened between words ("Meeting with…"), which is how a long title is meant to end; less serious.
 *
 * Plain Kotlin, tested on the build machine. The walk itself is in [HomeWalk].
 */
object Hang {
    /** The home screens, as a walk's "app". */
    const val PKG = "home-screens"
    const val TITLE = "Home screens"

    /** Ink's bounds are rounded out by up to a dp each side: less than this is only touching. The widgets' own test uses the same. */
    const val TOUCH_DP = 1.5f
    const val PAST_DP = 1f

    fun key(title: String, id: Int) = "${title.replace(':', ' ')}·$id"
    /** The widget a finding belongs to, from its key; null for a finding in an app. */
    fun widgetOf(key: String): String? = key.substringBefore(':', "").takeIf { '·' in it }
    fun idOf(key: String): Int? = key.substringAfterLast('·', "").toIntOrNull()

    /**
     * The words of [part] on the screen, where the view showing it sits at [node]. A scaled picture's words are
     * scaled with it. [list]: the scrolling list the view is a row of; Android reports a row half scrolled away by the
     * part still in view, so one touching the list's top is laid from its foot.
     */
    fun lay(part: CorniceRules.Part, node: Box, density: Float, list: Box? = null): List<Said> {
        if (part.w <= 0 || part.h <= 0 || node.empty) return emptyList()
        var sx = 1f; var sy = 1f; var ox = node.l.toFloat(); var oy = node.t.toFloat()
        when (part.fit) {
            CorniceRules.Fit.STRETCH -> { sx = node.w / part.w.toFloat(); sy = node.h / part.h.toFloat() }
            CorniceRules.Fit.EXACT -> { sx = density / part.density; sy = sx }
            CorniceRules.Fit.START -> { sx = node.w / part.w.toFloat(); sy = sx }
            CorniceRules.Fit.CENTER -> {
                sx = min(node.w / part.w.toFloat(), node.h / part.h.toFloat()); sy = sx
                ox += (node.w - part.w * sx) / 2; oy += (node.h - part.h * sy) / 2
            }
        }
        val tall = part.h * sy
        val short = list != null && node.h < tall - 2
        if (short && node.t <= list!!.t + 2) oy = node.b - tall
        fun box(l: Float, t: Float, r: Float, b: Float) = Box((ox + l * sx).roundToInt(), (oy + t * sy).roundToInt(), (ox + r * sx).roundToInt(), (oy + b * sy).roundToInt())
        return part.words.map { w ->
            Said(w.text, box(w.l, w.t, w.r, w.b), box(w.sl, w.st, w.sr, w.sb).intersect(node), w.full, w.mid, short, w.art)
        // A row's words wholly scrolled away are not on the screen at all
        }.filter { !(it.scrolling && it.shown.empty) }
    }

    fun check(widget: Hung, words: List<Said>, density: Float): List<Finding> {
        val out = ArrayList<Finding>()
        val used = HashMap<String, Int>()
        fun dp(px: Int) = max(1, (px / density).roundToInt())
        fun quote(s: String) = "“" + s.replace('\n', ' ').let { if (it.length > 42) it.take(41).trimEnd() + "…" else it } + "”"
        fun add(kind: Kind, w: Said, words: String, detail: String, bad: Float, box: Box = w.box) {
            val base = "${widget.key}:${w.text.replace('\n', ' ').take(40)}"
            val n = (used["${kind.name}|$base"] ?: 0) + 1; used["${kind.name}|$base"] = n
            out += Finding(kind, if (n == 1) base else "$base#$n", "${widget.title}: $words", box, detail, widget.page, bad)
        }
        val past = (PAST_DP * density).roundToInt()
        val touch = TOUCH_DP * density

        for (w in words) {
            if (w.box.empty) continue
            // What can be seen of it: let through by the picture and inside the widget's frame
            val seen = w.shown.intersect(widget.box)
            val over = if (w.scrolling) emptyList() else listOf("left" to seen.l - w.box.l, "top" to seen.t - w.box.t, "right" to w.box.r - seen.r, "bottom" to w.box.b - seen.b)
            if (!w.scrolling && seen.empty) add(Kind.PAST, w, quote(w.text), "none of it can be seen", 100f)
            else over.maxByOrNull { it.second }?.takeIf { it.second > past }?.let { (side, by) ->
                add(Kind.PAST, w, quote(w.text), "runs ${dp(by)} dp past the $side edge", 100f * (1f - seen.area.toFloat() / w.box.area))
            }
            if (w.full != null) {
                val kept = w.text.trimEnd('…').length
                val lost = (100f * (1f - kept / w.full.length.coerceAtLeast(1).toFloat())).coerceIn(0f, 100f)
                if (w.mid) add(Kind.SHORT, w, quote(w.text), "breaks off inside a word of ${quote(w.full)}", lost)
                else add(Kind.EARLY, w, quote(w.text), "stands for ${quote(w.full)}", lost)
            }
        }

        // Each run is named once, with the one it runs into most
        val told = HashSet<Int>()
        for (i in words.indices) {
            val a = words[i].shown.intersect(widget.box)
            if (a.empty) continue
            var worst = -1; var most = 0f
            for (j in words.indices) {
                if (j == i || (j < i && j in told) || (words[i].art && words[j].art)) continue
                val b = words[j].shown.intersect(widget.box); val o = a.intersect(b)
                if (o.empty || o.w <= touch || o.h <= touch) continue
                val share = 100f * o.area / min(a.area, b.area)
                if (share > most) { most = share; worst = j }
            }
            if (worst < 0 || i in told) continue
            told += i; told += worst
            val b = words[worst]
            val o = a.intersect(b.shown)
            add(Kind.COLLIDE, words[i], "${quote(words[i].text)} and ${quote(b.text)}", "run into each other over ${dp(o.w)} × ${dp(o.h)} dp", most,
                Box(min(words[i].box.l, b.box.l), min(words[i].box.t, b.box.t), max(words[i].box.r, b.box.r), max(words[i].box.b, b.box.b)))
        }
        return out.sortedBy { !it.kind.serious }
    }

    /**
     * The widgets to look for in [shape], by number, out of every one a launcher holds ([placed]). A widget the last
     * walk met only in other shapes belongs to another screen's layout; one never met is looked for everywhere.
     */
    fun expected(placed: Collection<Int>, shape: Shape, last: Run?): Set<Int> {
        if (last?.shot(shape) == null) return placed.toSet()
        fun met(s: Shot) = s.hung.orEmpty().mapNotNull { idOf(it.key) }.toSet()
        val here = met(last.shot(shape)!!)
        val elsewhere = last.shots.filter { it.shape != shape }.flatMap { met(it) }.toSet()
        return placed.filter { it in here || it !in elsewhere }.toSet()
    }
}
