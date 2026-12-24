package com.cerniera.collaudo

import android.appwidget.AppWidgetManager
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.cerniera.kit.Cornice
import com.cerniera.kit.CorniceRules
import com.cerniera.kit.FamilyRules
import java.io.File

/**
 * Cornice (24 Dec 2026): a walk of the home screens. In each of the four shapes every family widget that comes to
 * rest on the screen is photographed where it hangs and its words are checked ([Hang]). Collaudo turns the home
 * pages itself where the launcher lets it, and otherwise asks for a swipe; the cards of a widget stack are read as
 * they come round. A shape is done when every widget its launcher holds has been read, or on a tap when some of
 * them belong to another screen; turning the phone keeps what was read.
 *
 * Which widget is on show, and at which size, is read from the marker its picture carries, never guessed. Its words
 * come from the app that drew it. Runs on the main thread but for asking the apps.
 */
internal class HomeWalk(private val p: Probe, private val w: Probe.Walk, private val homes: Set<String>, private val last: Run?) {

    /** A widget as the launcher shows it now. [parts]: the views within it that show pictures, each with the list it is a row of. */
    private class Seen(val pkg: String, val box: Box, val tag: CorniceRules.Tag?, val parts: List<Triple<String, Box, Box?>>) {
        /** By its marker; an unmarked one (a build from before Cornice) by its app and place. */
        val key get() = tag?.let { "${it.id}" } ?: "$pkg@$box"
    }

    private companion object {
        /** At rest this long before it is read: a stack's card or a page caught mid-turn is no widget. */
        const val REST_MS = 700L
        /** A widget with nothing in it yet may only be waiting for its app to draw it: blank after this long, it is blank. */
        const val BLANK_MS = 6000L
        /** With nothing new for this long, the next page is turned to. */
        const val TURN_AFTER_MS = 1600L
        const val MAX_TURNS = 30
        /** Times in a row a page may fail to turn before that is taken for the end. */
        const val MISSES = 3
    }

    private var shape: Shape? = null
    private val read = LinkedHashMap<String, Hung>()
    private val findings = ArrayList<Finding>()
    private val pages = ArrayList<Page>()
    private var first: Pair<String?, Map<String, Box>>? = null
    private val notes = LinkedHashSet<String>()
    private var restedAt = HashMap<String, Pair<Box, Long>>()
    private var newAt = 0L
    /** Every widget a launcher holds: its number, and its name in the picker. Null until the apps have answered. */
    @Volatile private var placed: Map<Int, String>? = null
    private var asked = false
    private var expected: Set<Int> = emptySet()
    private var onward = true
    private var turns = 0
    private var spent = false
    private var misses = 0
    /** What the page held when it was last turned: the same again, and the launcher only said it had turned. */
    private var turnedFrom: Set<String>? = null
    private var busy = false
    private var again = false
    private var enough = false

    val builds: Map<String, Long> by lazy { apps().associate { pkg -> name(pkg) to build(pkg) } }

    private fun name(pkg: String) = runCatching { p.packageManager.let { it.getApplicationLabel(it.getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg.substringAfterLast('.'))
    private fun build(pkg: String) = runCatching { p.packageManager.getPackageInfo(pkg, 0).longVersionCode }.getOrDefault(0L)

    /** The family's apps on the phone whose widgets say their words. */
    private fun apps(): List<String> = runCatching {
        @Suppress("DEPRECATION")
        p.packageManager.getInstalledPackages(0).map { it.packageName }
            .filter { FamilyRules.isFamily(it) && p.packageManager.resolveContentProvider(Cornice.authority(it), 0) != null }
            // Collaudo's own test widget counts only on the test page
            .filter { it != p.packageName || p.packageName in homes }
    }.getOrDefault(emptyList())

    /** Family apps with a widget on offer whose build is from before Cornice: named even if their widgets are never come upon. */
    private val speakers: Set<String> by lazy { apps().toSet() }
    private val dumb: List<String> by lazy {
        runCatching { AppWidgetManager.getInstance(p).installedProviders.map { it.provider.packageName }.distinct() }.getOrDefault(emptyList())
            .filter { FamilyRules.isFamily(it) && it !in speakers && it != p.packageName }.map { name(it) }.sorted()
    }
    private fun old(app: String) = "this build doesn’t say its words yet, so update $app"

    fun tapped() { if (shape != null && shape in w.shots) again = true else enough = true }

    fun step(s: Shape, now: Long) {
        if (s != shape) {
            // What was read before the phone was turned is kept
            if (read.isNotEmpty()) keep()
            if (!p.live(w)) return
            clear(s, now)
        }
        if (busy) return
        if (!asked) { asked = true; p.io.execute { placed = ask() } }
        val missing = p.missing(w)
        val front = home() != null
        if (s == Shape.HALF) { p.pill?.home("Open the phone flat, or close it", w.shots.size, missing.size); return }
        if (s in w.shots) {
            if (!again) { p.pill?.home(missing.firstOrNull()?.ask ?: "Done", w.shots.size, missing.size); return }
            w.shots.remove(s); clear(s, now)
        }
        if (!front) { p.pill?.home("Go to your home screen", w.shots.size, missing.size); return }
        val all = placed
        if (all == null || !p.settled(now) || p.barInTheWay(w, s, now)) { p.pill?.home("Hold still: ${s.title.lowercase()}", w.shots.size, missing.size); return }
        if (newAt == 0L) { newAt = now; expected = Hang.expected(all.keys, s, last) }

        val seen = look()
        // Where each has been, and since when: one that has moved starts its rest again
        val rest = HashMap<String, Pair<Box, Long>>()
        seen.forEach { v -> val was = restedAt[v.key]; rest[v.key] = if (was != null && was.first == v.box) was else v.box to now }
        restedAt = rest
        val fresh = seen.filter { it.key !in read }
        val ready = fresh.filter { now - rest.getValue(it.key).second >= if (it.tag == null && it.pkg in speakers) BLANK_MS else REST_MS }
        val left = expected.filter { "$it" !in read }
        // Told that's all, with something on the page that never comes to rest: no waiting for it
        if (enough && ready.isEmpty() && read.isNotEmpty()) return keep()
        if (ready.isNotEmpty()) {
            // One picture for the page: wait for the rest of it to settle too
            if (ready.size < fresh.size && now - newAt < BLANK_MS + REST_MS) return
            p.pill?.home("Hold still: reading ${ready.size} widget${if (ready.size == 1) "" else "s"}", w.shots.size, missing.size)
            return capture(s, ready.map { it.key }.toSet())
        }
        if (fresh.isNotEmpty()) { newAt = now; return }
        if (enough || (left.isEmpty() && (read.isNotEmpty() || now - newAt > TURN_AFTER_MS))) {
            if (read.isEmpty()) return bare(s, now)
            return keep()
        }
        if (!spent && now - newAt > TURN_AFTER_MS) {
            p.trace(s, "home: this page holds ${seen.joinToString(", ") { "${it.key} at ${it.box}" }.ifEmpty { "nothing" }}; read ${read.keys}")
            newAt = now
            val here = seen.map { it.key }.toSet()
            // Said to have turned, but the same widgets are here: marked ones only, as two from before Cornice in one
            // place on two pages can't be told apart
            val stuck = turnedFrom != null && here.isNotEmpty() && here == turnedFrom && seen.all { it.tag != null }
            turnedFrom = null
            when (if (stuck) Turn.MISSED else turn()) {
                Turn.TURNED -> { if (!stuck) misses = 0; turnedFrom = here; p.touched() }
                Turn.END -> last(s)
                // A launcher busy after a fold can be deaf for a moment: asked again before this end is believed
                Turn.MISSED -> if (++misses >= MISSES) last(s)
            }
            return
        }
        val count = "${expected.size - left.size} of ${expected.size}"
        p.pill?.home(if (spent) "$count widgets read. Swipe to another page, or tap if that’s all" else "Reading your widgets: $count", w.shots.size, missing.size)
    }

    private fun clear(s: Shape, now: Long) {
        shape = s; read.clear(); findings.clear(); pages.clear(); first = null; notes.clear(); restedAt = HashMap()
        newAt = 0L; onward = true; turns = 0; spent = false; misses = 0; turnedFrom = null; again = false; enough = false; size = null
        // Asked again in each shape: a launcher may keep another set of widgets for each screen
        asked = false
        p.trace(s, "home: looking")
    }

    /** A home screen with none of the family's widgets on it: photographed, and said, so it never passes for clean. */
    private fun bare(s: Shape, now: Long) {
        busy = true
        p.pill?.hide()
        p.main.postDelayed({
            p.picture(Display.DEFAULT_DISPLAY, 0) { bmp, why ->
                p.io.execute {
                    val name = bmp?.let { b -> "${s.key}.jpg".also { p.save(b, File(Runs.dir(p, w.id), it)) } }
                    p.main.post { busy = false; first = name to emptyMap(); notes += why ?: "No Cerniera widgets were found on this screen"; if (p.live(w)) keep(even = true) }
                }
            }
        }, 260)
    }

    /** The shape is done: what was read joins the walk. */
    fun keep(even: Boolean = false) {
        val s = shape ?: return
        if (read.isEmpty() && !even) return
        val (screen, density) = p.screen()
        val names = placed.orEmpty()
        val unmet = expected.filter { "$it" !in read }.map { names[it] ?: "widget $it" }
        read.values.filter { !it.spoke }.groupBy { it.why!! }.forEach { (why, l) -> notes += "${l.map { it.title }.distinct().joinToString(", ")}: $why" }
        dumb.forEach { a -> if (notes.none { it.endsWith(old(a)) }) notes += "$a: ${old(a)}" }
        if (unmet.isNotEmpty()) notes += "Not met on this screen: ${unmet.joinToString(", ")}"
        // The screen this shape was walked on, even when the phone has already been turned
        val (sw, sh) = size ?: (screen.w to screen.h)
        val shot = Shot(s, first?.first, sw, sh, sizeDensity ?: density, findings.toList(), first?.second.orEmpty(), notes.joinToString("\n").ifBlank { null },
            pages.toList(), hung = read.values.toList())
        p.trace(s, "home: ${read.size} widgets on ${pages.size + 1} pages, ${findings.size} to look at" + if (unmet.isEmpty()) "" else "; not met: $unmet")
        read.clear()
        p.taken(w, s, shot)
    }
    private var size: Pair<Int, Int>? = null
    private var sizeDensity: Float? = null

    // ---- One page ------------------------------------------------------------------------------

    private fun capture(s: Shape, keys: Set<String>) {
        busy = true
        p.pill?.hide()
        fun drop(why: String) { p.trace(s, "home: $why"); busy = false; restedAt = HashMap(); p.pill?.show() }
        p.main.postDelayed({
            if (!p.live(w)) { busy = false; return@postDelayed }
            // As it is with the pill gone, and again once photographed: what moved meanwhile is left for the next look
            val before = look().filter { it.key in keys }
            if (before.isEmpty() || p.currentShape() != s) return@postDelayed drop("moved before the picture")
            p.picture(Display.DEFAULT_DISPLAY, 0) { bmp, why ->
                val after = look().associateBy { it.key }
                val still = before.filter { b -> after[b.key]?.box == b.box }
                if (!p.live(w)) { busy = false; return@picture }
                if (still.isEmpty() || p.currentShape() != s) return@picture drop("moved during the picture")
                val (screen, density) = p.screen()
                size = screen.w to screen.h; sizeDensity = density
                val n = if (first == null) 0 else pages.size + 1
                p.io.execute {
                    val name = bmp?.let { b -> (if (n == 0) "${s.key}.jpg" else "${s.key}-$n.jpg").also { p.save(b, File(Runs.dir(p, w.id), it)) } }
                    val hung = LinkedHashMap<String, Hung>(); val found = ArrayList<Finding>(); val places = LinkedHashMap<String, Box>()
                    for (v in still) {
                        val spoken = v.tag?.let { said(v.pkg, it) }
                        val title = spoken?.title?.ifBlank { null } ?: v.tag?.let { placed?.get(it.id) } ?: name(v.pkg)
                        val missing = when {
                            v.tag == null && v.pkg in speakers -> "nothing has been drawn in it"
                            v.tag == null -> old(name(v.pkg))
                            spoken == null -> "its words weren’t there to read"
                            else -> null
                        }
                        val h = Hung(v.tag?.let { Hang.key(title, it.id) } ?: "${title.replace(':', ' ')}·", title, v.box, n, missing)
                        hung[v.key] = h
                        places[h.key] = v.box
                        if (spoken == null) continue
                        val parts = spoken.parts.associateBy { it.view }
                        val words = v.parts.flatMap { (view, box, list) -> parts[view]?.let { Hang.lay(it, box, density, list) }.orEmpty() }
                        val f = Hang.check(h, words, density)
                        found += f
                        f.forEach { places[it.key] = it.box }
                        p.trace(s, "home: ${h.key} ${v.tag?.size} at ${v.box}, ${words.size} words in ${v.parts.map { it.first }.filter { it in parts }}, ${f.size} to look at")
                    }
                    p.main.post {
                        if (!p.live(w)) { busy = false; return@post }
                        // A shape taken with the phone already turned again belongs to the shape it was taken in, which is still this one's
                        if (shape == s) {
                            if (n == 0) first = name to places else pages += Page(n, name, places, "home")
                            why?.let { notes += it }
                            // Blank when first come upon, and drawn since. One that stays blank is still named: its number is never met
                            still.filter { it.tag != null }.forEach { read.remove("${it.pkg}@${it.box}") }
                            read.putAll(hung); findings += found
                        }
                        busy = false; newAt = SystemClock.uptimeMillis(); w.lastNew = newAt
                        p.pill?.show()
                    }
                }
            }
        }, 260)
    }

    // ---- What hangs there ----------------------------------------------------------------------

    /** Every family widget wholly on the screen, from the launcher's own views. Of two in one place, the one on top. */
    private fun look(): List<Seen> {
        val (screen, density) = p.screen()
        val out = ArrayList<Seen>()
        val windows = runCatching { p.windows }.getOrDefault(emptyList()).filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        for (win in windows) { val root = win.root ?: continue; if (root.packageName?.toString() in homes) walk(root, out, 0) }
        val whole = out.filter { it.box.w > 20 * density && it.box.h > 20 * density && screen.contains(it.box, 2) }
        return whole.filterIndexed { i, a -> whole.drop(i + 1).none { b -> a.box.intersect(b.box).area > a.box.area / 2 } }.distinctBy { it.key }
    }

    /**
     * The launcher's own view, when the home screen is in front: the active window, or else the topmost app's, as
     * Android can name no window active for a while after a fold.
     */
    private fun home(): AccessibilityNodeInfo? {
        p.rootInActiveWindow?.let { r -> if (r.packageName?.toString() in homes) return r }
        return runCatching { p.windows }.getOrDefault(emptyList()).filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .maxByOrNull { it.layer }?.root?.takeIf { it.packageName?.toString() in homes }
    }

    private fun box(n: AccessibilityNodeInfo) = Rect().also { n.getBoundsInScreen(it) }.let { Box(it.left, it.top, it.right, it.bottom) }

    private fun walk(n: AccessibilityNodeInfo, out: MutableList<Seen>, depth: Int) {
        if (depth > 40) return
        val id = n.viewIdResourceName
        if (id != null && id.endsWith(":id/root")) {
            val pkg = id.substringBefore(':')
            if (FamilyRules.isFamily(pkg)) {
                if (!n.isVisibleToUser) return
                var tag: CorniceRules.Tag? = null
                val parts = ArrayList<Triple<String, Box, Box?>>()
                fun within(v: AccessibilityNodeInfo, list: Box?, row: Int, d: Int) {
                    if (d > 12) return
                    val kids = (0 until v.childCount).mapNotNull { v.getChild(it) }
                    // A row's own marker says which row it is; the widget's says which widget
                    val mark = kids.firstOrNull { it.viewIdResourceName == "$pkg:id/cornice" }?.let { CorniceRules.untag(it.contentDescription?.toString()) }
                    if (mark != null && mark.row < 0) tag = mark
                    val at = if (mark != null && mark.row >= 0) mark.row else row
                    for (k in kids) {
                        val name = k.viewIdResourceName?.substringAfter(":id/") ?: ""
                        if (name == "cornice") continue
                        val b = box(k)
                        if (name.isNotEmpty() && k.isVisibleToUser && !b.empty) parts += Triple(CorniceRules.inRow(name, at), b, list)
                        within(k, if (k.isScrollable || k.className?.toString()?.endsWith("ListView") == true) b else list, at, d + 1)
                    }
                }
                within(n, null, -1, 0)
                out += Seen(pkg, box(n), tag, parts)
                return
            }
        }
        for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, out, depth + 1) }
    }

    private enum class Turn { TURNED, END, MISSED }

    /** No further this way: back the other way, or, that done too, no more turning. */
    private fun last(s: Shape) {
        misses = 0
        p.trace(s, if (onward) "home: that was the last page this way" else "home: no more pages")
        if (onward) onward = false else spent = true
    }

    /** Turns to the next home page, there and then back, where the launcher offers it. */
    private fun turn(): Turn {
        val s = shape ?: return Turn.MISSED
        if (turns++ >= MAX_TURNS) { onward = false; return Turn.END }
        val (screen, _) = p.screen()
        fun pager(n: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
            if (depth > 30 || n.viewIdResourceName?.endsWith(":id/root") == true) return null
            val cls = n.className?.toString().orEmpty()
            val sideways = cls.contains("Pager") || cls.contains("Workspace") || cls.contains("PagedView") || cls.contains("Horizontal") ||
                n.actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id || it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_RIGHT.id ||
                    it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id || it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_LEFT.id }
            if (n.isScrollable && n.isVisibleToUser && sideways && box(n).w >= screen.w * 0.6f) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { c -> pager(c, depth + 1)?.let { return it } }
            return null
        }
        val root = home() ?: return Turn.MISSED
        val view = pager(root, 0)
        if (view == null || !runCatching { view.refresh() }.getOrDefault(false)) { p.trace(s, "home: ${root.packageName} offers no page to turn"); return Turn.MISSED }
        val way = if (onward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        // At its last page a launcher stops offering to go further
        if (view.actionList.none { it.id == way }) return Turn.END
        return if (runCatching { view.performAction(way) }.getOrDefault(false)) { p.trace(s, "home: turned ${if (onward) "on" else "back"} a page"); Turn.TURNED }
            else { p.trace(s, "home: the page wouldn't turn"); Turn.MISSED }
    }

    // ---- Asking the apps -----------------------------------------------------------------------

    private fun ask(): Map<Int, String> {
        val out = LinkedHashMap<Int, String>()
        for (pkg in apps()) runCatching {
            p.contentResolver.query(Uri.parse("content://${Cornice.authority(pkg)}/placed"), null, null, null, null)?.use { while (it.moveToNext()) out[it.getInt(0)] = it.getString(1) }
        }.onFailure { Log.w("Collaudo", "Asking $pkg for its widgets", it) }
        return out
    }

    private fun said(pkg: String, tag: CorniceRules.Tag): CorniceRules.Said? = runCatching {
        p.contentResolver.query(Uri.parse("content://${Cornice.authority(pkg)}/words/${tag.id}/${tag.size}"), null, null, null, null)?.use { if (it.moveToFirst()) CorniceRules.read(it.getString(0)) else null }
    }.onFailure { Log.w("Collaudo", "Asking $pkg for widget ${tag.id}", it) }.getOrNull()
}
