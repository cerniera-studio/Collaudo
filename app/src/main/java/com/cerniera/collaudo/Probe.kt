package com.cerniera.collaudo

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.cerniera.kit.Hinge
import com.cerniera.kit.Kit
import java.io.File

import java.util.concurrent.Executors

/** Fino in fondo is on unless switched off in Collaudo's Workshop. */
fun toTheEnd(c: android.content.Context) = c.getSharedPreferences("collaudo", android.content.Context.MODE_PRIVATE).getBoolean("to-the-end", true)
fun setToTheEnd(c: android.content.Context, on: Boolean) = c.getSharedPreferences("collaudo", android.content.Context.MODE_PRIVATE).edit().putBoolean("to-the-end", on).apply()

/**
 * Collaudo's accessibility service. Idle until a walk begins: then it follows the app under test
 * through the shapes, and in each new shape, once the app has settled, reads where every view sits,
 * takes one picture, runs [Rules] and fills a step of the pill. It gives up the extra events again
 * when the walk ends. Nothing is read outside a walk.
 */
class Probe : AccessibilityService(), Hinge.Listener {

    companion object {
        @Volatile var live: Probe? = null
            private set

        /** The app settles when nothing has changed for this long after a new shape... */
        const val QUIET_MS = 1200L
        /** ...or, for apps that never stop moving (live previews), this long after it. */
        const val MOVING_MS = 3500L
        /** Never sooner than this after a shape change: the turn's own animation. */
        const val TURN_MS = 900L
        /** A walk with nothing new for this long ends by itself. */
        const val IDLE_MS = 10 * 60_000L
        /** After a scroll lower down a list: read once nothing has moved for this long, or after the longest wait. */
        const val READ_QUIET_MS = 300L
        const val READ_MAX_MS = 2000L
        /** Settles to wait for an app that has stepped out of front (relaunching) before reading stops. */
        const val AWAY_TRIES = 4
        /** Times a shape is taken again when the app relaunches during its reading. */
        const val RETAKES = 3
        const val STALE_TRIES = 6
        /** The longest wait for the main screen's taskbar to leave the cover. If it is still there then, it belongs there. */
        const val BAR_WAIT_MS = 20_000L
        /** Singhiozzo: the app is left quite alone for this long before its frames are timed. */
        const val HUSH_MS = 500L
        /** The longest side of a kept picture, in px. */
        const val PICTURE_PX = 1440

        private val WALK_EVENTS = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
            AccessibilityEvent.TYPE_WINDOWS_CHANGED or AccessibilityEvent.TYPE_VIEW_SCROLLED
        private val IDLE_EVENTS = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
    }

    /** One walk in progress. */
    internal class Walk(val pkg: String, val title: String, val version: Long, val versionName: String?) {
        val id = System.currentTimeMillis()
        val shots = LinkedHashMap<Shape, Shot>()
        /** Fino in fondo: shapes taken again because the app relaunched while its lists were read. */
        val retakes = HashMap<Shape, Int>()
        var lastNew = SystemClock.uptimeMillis()
        /** This phone does keep a taskbar on its small screen: waited for once, then read as any other bar. */
        var barStays = false
        /** Cornice: a walk of the home screens, not of an app. */
        var home: HomeWalk? = null
        /** Singhiozzo: the timer in the app under test, or null when frames aren't timed. */
        var metronome: Metronome? = null
    }

    internal val main = Handler(Looper.getMainLooper())
    internal val io = Executors.newSingleThreadExecutor()
    private var walk: Walk? = null
    private var hinge: Hinge? = null
    internal var pill: Pill? = null
    private var shape: Shape? = null
    private var shapeAt = 0L
    private var quietSince = 0L
    private var capturing = false
    /** Since when the main screen's taskbar has been in the way on this shape, or 0. */
    private var barSince = 0L
    /** Reads in a row that came mid-relaunch: after [STALE_TRIES] the frame is taken as it is. */
    private var staleTries = 0
    /** Fino in fondo: reading lower down the lists of the shape just taken. */
    private var reading = false
    /** When the app under test last reported a list scrolling. */
    private var scrolledAt = 0L
    /** Singhiozzo: the app is timing its frames, so nothing may be asked of it: every question is answered on the thread being timed. */
    private var timing = false
    /** When the shape before this one was last seen, or 0 in the first shape: the fold or turn came after it. */
    private var turnFrom = 0L
    private var steppedAt = 0L
    /** One shape to take again when the pill is tapped. */
    private var again = false

    val walking get() = walk != null
    val target get() = walk?.pkg

    override fun onServiceConnected() {
        live = this
        Kit.follow(this)
        listen(false)
    }

    override fun onUnbind(intent: Intent?): Boolean { end(save = true); live = null; return super.onUnbind(intent) }
    override fun onDestroy() { end(save = true); live = null; super.onDestroy() }
    override fun onInterrupt() {}

    private fun listen(walking: Boolean) {
        runCatching { serviceInfo = serviceInfo.apply { eventTypes = if (walking) WALK_EVENTS else IDLE_EVENTS } }
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val w = walk ?: return
        if (e.packageName?.toString() == w.pkg || e.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) quietSince = SystemClock.uptimeMillis()
        if (e.packageName?.toString() == w.pkg && e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) scrolledAt = SystemClock.uptimeMillis()
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        if (walk != null) { Kit.follow(this); pill?.restyle() }
    }

    override fun onAngle(angle: Float) {}

    // ---- Walking -------------------------------------------------------------------------------

    /** Begins a walk of [pkg]; the caller brings the app to the front. [asBuild] is for the emulator's test page only. */
    fun begin(pkg: String, asBuild: Long? = null) {
        end(save = true)
        val pm = packageManager
        val info = runCatching { pm.getPackageInfo(pkg, 0) }.getOrNull()
        val title = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        walk = Walk(pkg, title, asBuild ?: info?.longVersionCode ?: 0L, info?.versionName)
        listen(true)
        hinge = Hinge(this, this).also { it.start() }
        shape = null; quietSince = SystemClock.uptimeMillis(); capturing = false; reading = false; again = false; timing = false; turnFrom = 0L; steppedAt = 0L
        if (timeFrames(this)) Metronome(this, pkg).let { m -> walk?.metronome = m; io.execute { m.arm() } }
        pill = Pill(this, title, onTap = { again = true; shapeAt = 0L }, onHold = { end(save = true) }).also { it.show() }
        main.post(ticker)
    }

    /**
     * Cornice: begins a walk of the home screens; the caller brings the home screen to the front. [stand]: the
     * emulator's stand-in for a launcher, a page of Collaudo's own.
     */
    fun beginHome(stand: String? = null) {
        end(save = true)
        val homes = if (stand != null) setOf(stand) else runCatching {
            packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), android.content.pm.PackageManager.MATCH_ALL).map { it.activityInfo.packageName }.toSet()
        }.getOrDefault(emptySet())
        val w = Walk(Hang.PKG, Hang.TITLE, 0L, null)
        w.home = HomeWalk(this, w, homes, Runs.all(this).firstOrNull { it.home })
        walk = w
        listen(true)
        hinge = Hinge(this, this).also { it.start() }
        shape = null; quietSince = SystemClock.uptimeMillis(); capturing = false; reading = false; again = false; timing = false; turnFrom = 0L; steppedAt = 0L
        pill = Pill(this, Hang.TITLE, onTap = { w.home?.tapped() }, onHold = { end(save = true) }, says = "Collaudo. Tap when a screen’s widgets are all read, hold to finish").also { it.show() }
        main.post(ticker)
    }

    /** Still the walk in progress. */
    internal fun live(w: Walk) = walk === w
    /** Something was done that will take a moment to settle. */
    internal fun touched() { quietSince = SystemClock.uptimeMillis() }
    internal fun settled(now: Long) = now - shapeAt > TURN_MS && (now - quietSince > QUIET_MS || now - shapeAt > MOVING_MS)

    private val ticker = object : Runnable {
        override fun run() {
            val w = walk ?: return
            runCatching { step(w) }.onFailure { Log.w("Collaudo", "During a walk", it) }
            if (walk != null) main.postDelayed(this, 400)
        }
    }

    private fun step(w: Walk) {
        val now = SystemClock.uptimeMillis()
        val s = currentShape()
        if (s != shape) { turnFrom = if (shape == null) 0L else steppedAt; shape = s; shapeAt = now; quietSince = now; barSince = 0L }
        steppedAt = now
        if (timing) return
        w.home?.let { if (now - w.lastNew > IDLE_MS) end(save = true) else it.step(s, now); return }
        val front = inFront(w.pkg)
        pill?.update(w.shots.keys, s, front, missing(w), reading)
        if (capturing) return
        if (now - w.lastNew > IDLE_MS) { end(save = true); return }
        if (front && settled(now) && (s !in w.shots || again) && !barInTheWay(w, s, now)) { again = false; capture(w, s) }
    }

    /**
     * True while the main screen's taskbar still lies on the cover after a fold ([Rules.leftBehind]): the
     * launcher takes it away in its own time. Once it has gone the app settles afresh, as its room has changed.
     */
    internal fun barInTheWay(w: Walk, s: Shape, now: Long): Boolean {
        if (w.barStays) return false
        val (screen, density) = screen()
        if (!Rules.leftBehind(bars(runCatching { windows }.getOrDefault(emptyList()), screen, density), screen, density)) {
            if (barSince == 0L) return false
            trace(s, "the main screen's taskbar has gone, after ${now - barSince} ms")
            barSince = 0L; shapeAt = now; quietSince = now
            return true
        }
        if (barSince == 0L) { barSince = now; trace(s, "waiting for the main screen's taskbar to leave") }
        if (now - barSince < BAR_WAIT_MS) return true
        trace(s, "a taskbar is still here after ${now - barSince} ms: it belongs to this screen")
        w.barStays = true; barSince = 0L
        return false
    }

    /** What still needs walking, in the order asked. Half-folded can't be reached without a hinge. */
    internal fun missing(w: Walk) = Run.shapesOf(w.pkg).filter { it !in w.shots && !(it == Shape.HALF && hinge?.present != true) }

    private fun display(): Display? = getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)

    fun currentShape(): Shape {
        val turned = (display()?.rotation ?: 0) % 2 == 1
        return Shape.of(Hinge.unfolded(this), turned, hinge?.angle ?: Float.NaN)
    }

    private fun appWindows(pkg: String): List<AccessibilityWindowInfo> =
        runCatching { windows }.getOrDefault(emptyList()).filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root?.packageName?.toString() == pkg }

    private fun inFront(pkg: String) = appWindows(pkg).any { it.isFocused || it.isActive } ||
        rootInActiveWindow?.packageName?.toString() == pkg

    /** The app in front, for the quick tile: the top application window that isn't the launcher, the shade or Collaudo. */
    fun frontApp(): String? {
        val home = runCatching {
            packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        }.getOrNull()
        val skip = setOf(packageName, "com.android.systemui", home)
        return runCatching { windows }.getOrDefault(emptyList())
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }
            .firstNotNullOfOrNull { it.root?.packageName?.toString()?.takeIf { p -> p !in skip } }
    }

    // ---- One frame -----------------------------------------------------------------------------

    private fun capture(w: Walk, s: Shape) {
        capturing = true
        trace(s, "taking the shape at rest")
        // The app has settled in the new shape: whatever it drew to get here, it drew before now
        val turnedTo = SystemClock.uptimeMillis()
        // The pill steps out of the picture
        pill?.hide()
        main.postDelayed({
            if (walk !== w) { capturing = false; return@postDelayed }
            val read = runCatching { read(w.pkg) }.getOrElse { e -> Log.w("Collaudo", "Reading ${w.pkg}", e); trace(s, "reading failed: $e"); null }
            if (read != null && read.nodes.isEmpty()) trace(s, "nothing read: ${appWindows(w.pkg).size} windows of the app, ${runCatching { windows.size }.getOrDefault(-1)} in all, front ${inFront(w.pkg)}")
            // Nothing read, or read mid-relaunch: the app is still coming back after the fold, turn or resize. Not a clean frame: try again once it settles.
            val stale = read != null && read.stale && staleTries < STALE_TRIES
            if (read != null && read.stale) {
                staleTries++
                val root = read.nodes.firstOrNull { it.parent == -1 && (!it.window.contains(it.box, 2) || !read.screen.contains(it.window, 2)) }
                trace(s, "read mid-relaunch ($staleTries): root ${root?.box} in window ${root?.window} on screen ${read.screen}" + if (stale) "" else "; taken as it is")
            } else staleTries = 0
            if (read == null || read.nodes.isEmpty() || stale) { capturing = false; quietSince = SystemClock.uptimeMillis(); pill?.show(); return@postDelayed }
            val displayId = appWindows(w.pkg).firstOrNull()?.displayId ?: Display.DEFAULT_DISPLAY
            picture(displayId, attempt = 0) { bmp, why ->
                io.execute {
                    val name = bmp?.let { b -> "${s.key}.jpg".also { save(b, File(Runs.dir(this, w.id), it)) } }
                    val shot = Shot(s, name, read.screen.w, read.screen.h, read.density, Rules.check(read.nodes, read.bars, read.screen, read.density),
                        read.places, why)
                    main.post {
                        if (walk !== w) return@post
                        pill?.show()
                        val lists = Fondo.order(read.lists)
                        when {
                            !toTheEnd(this) -> time(w, s, shot, turnedTo)
                            // Nothing here scrolls, so at rest is all there is: read to the end, for Riscontro
                            lists.isEmpty() -> time(w, s, shot.copy(lower = Lower(1, 0)), turnedTo)
                            else -> lower(Reading(w, s, shot, read.nodes, ArrayDeque(lists), read.handles, turnedTo))
                        }
                    }
                }
            }
        }, 260)
    }

    /** The shape is done: its frame joins the walk. */
    internal fun taken(w: Walk, s: Shape, shot: Shot) {
        if (walk !== w) return
        w.shots[s] = shot; w.lastNew = SystemClock.uptimeMillis()
        trace(s, "taken, ${shot.findings.size} to look at")
        capturing = false; reading = false
        pill?.show()
        buzz(VibrationEffect.EFFECT_TICK)
        if (missing(w).isEmpty() && !ending) end(save = true)
    }

    // ---- Singhiozzo: its frames timed ----------------------------------------------------------

    /**
     * The last thing done in a shape: the app glides its own lists and times the frames (the Kit), while Collaudo
     * keeps quite still. A glide that stutters is made again, and the better of the two counts. [turnedTo]: when
     * the app had settled in this shape.
     */
    private fun time(w: Walk, s: Shape, shot: Shot, turnedTo: Long) {
        val m = w.metronome ?: return taken(w, s, shot)
        if (walk !== w) return
        fun done(t: Timing) {
            t.glides.forEach { trace(s, "glided ${it.box}: ${Singhiozzo.words(it)}, ${it.hitch} ms a second at ${it.hz} Hz") }
            trace(s, "timed: ${t.glides.size} lists, turn ${t.turn} (${m.heard}), ${t.why ?: "nothing in the way"}")
            val found = Singhiozzo.findings(t)
            taken(w, s, shot.copy(timing = t, findings = shot.findings + found, places = shot.places + found.associate { it.key to it.box }))
        }
        if (!m.there) return done(Timing(emptyList(), why = "Not timed: this build of ${w.title} is on a Kit from before Singhiozzo"))
        if (shot.lower?.interrupted == true || currentShape() != s) return done(Timing(emptyList(), why = "Not timed: the phone changed shape, or ${w.title} left the front"))
        val from = turnFrom
        timing = true; reading = true
        pill?.show()
        pill?.update(w.shots.keys, s, true, missing(w), reading = true, timing = true)
        // Nor may the app be made to report each scroll to Collaudo
        listen(false)
        main.postDelayed({
            io.execute {
                val turn = m.turn(from, turnedTo)
                val first = m.glide()
                val glides = if (first != null && first.any { it.stutters }) Singhiozzo.better(first, m.glide() ?: first) else first
                main.post {
                    timing = false
                    if (walk !== w) return@post
                    listen(true); quietSince = SystemClock.uptimeMillis()
                    done(when {
                        currentShape() != s -> Timing(emptyList(), turn, "Not timed: the phone changed shape")
                        glides == null -> Timing(emptyList(), turn, "Not timed: ${w.title} didn’t finish its scroll")
                        else -> Timing(glides, turn)
                    })
                }
            }
        }, HUSH_MS)
    }

    // ---- Fino in fondo: every list to the end ------------------------------------------------

    /** One shape being read lower down. */
    private inner class Reading(val w: Walk, val s: Shape, val rest: Shot, val restNodes: List<Node>, val queue: ArrayDeque<Fondo.Scroller>, val handles: Map<String, AccessibilityNodeInfo>, val turnedTo: Long) {
        val seen = HashSet<String>().also { Fondo.remember(rest.findings, it) }
        val found = ArrayList(rest.findings)
        val pages = ArrayList<Page>()
        var screens = 1
        var lists = 0
        var stopped: String? = null
        var interrupted = false
        /** Times in a row the app wasn't in front: a fold or resize relaunches it, so it is gone for a moment. */
        var away = 0
    }

    /** Debug builds: what reading lower down did, step by step, in files/fondo-trace.txt for the emulator test. */
    private fun trace(d: Reading, line: String) = trace(d.s, line)

    internal fun trace(s: Shape, line: String) {
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        runCatching {
            val f = File(filesDir, "fondo-trace.txt")
            // Every build Officina installs is a debug build: kept small on the phone
            if (f.length() > 64_000) f.delete()
            f.appendText("${s.key}: $line\n")
        }
    }

    /**
     * Still the same walk, the same shape, the app in front. Says why not, and stops reading, otherwise.
     * An app out of front is waited for ([AWAY_TRIES] settles) before giving up: [wait] runs then instead.
     */
    private fun still(d: Reading, wait: (() -> Unit)? = null): Boolean {
        if (walk !== d.w) return false
        val front = inFront(d.w.pkg)
        if (front) d.away = 0
        val why = when {
            currentShape() != d.s -> "Stopped reading lower down: the phone changed shape"
            !front && wait != null && d.away < AWAY_TRIES -> { d.away++; settle(d, scrolling = false, then = wait); return false }
            !front -> "Stopped reading lower down: ${d.w.title} left the front"
            else -> return true
        }
        if (d.stopped == null) d.stopped = why
        d.interrupted = true
        return false
    }

    private fun lower(d: Reading) {
        reading = true
        pill?.update(d.w.shots.keys, d.s, true, missing(d.w), reading = true)
        nextList(d)
    }

    private fun nextList(d: Reading) {
        if (walk !== d.w) return
        var next = d.queue.removeFirstOrNull()
        while (next != null && d.handles[next.key] == null) next = d.queue.removeFirstOrNull()
        val list = next
        val handle = list?.let { d.handles[it.key] }
        if (list != null && handle != null && !d.interrupted) {
            val ok = still(d) { d.queue.addFirst(list); nextList(d) }
            // Waiting for the app to come back to the front, or the walk has ended
            if (!ok && !d.interrupted) return
        }
        if (list == null || handle == null || d.interrupted) {
            val shot = d.rest.copy(findings = d.found, pages = d.pages, lower = Lower(d.screens, d.lists, d.stopped, d.interrupted))
            return time(d.w, d.s, shot, d.turnedTo)
        }
        d.lists++
        trace(d, "list ${list.key} at ${list.box}, ${Fondo.inView(d.restNodes, list.box).size} views at rest")
        forward(d, list, handle, 0, Fondo.inView(d.restNodes, list.box))
    }

    /** One screenful further down [list]; [n] screenfuls of it read so far, [before] what the last one held. */
    private fun forward(d: Reading, list: Fondo.Scroller, handle: AccessibilityNodeInfo, n: Int, before: Set<String>, renewed: Boolean = false) {
        if (walk !== d.w) return
        if (!still(d) { forward(d, list, handle, n, before, renewed) }) { if (d.interrupted) back(d, list, handle, n); return }
        if (n >= Fondo.MAX_SCREENS) { d.stopped = d.stopped ?: "Stopped after ${Fondo.MAX_SCREENS} screenfuls of one list"; return back(d, list, handle, n) }
        // The view the list was read from may be gone: an app relaunched by a fold or a resize can still
        // be drawing its first view tree when the shape is read at rest. Then find the list again by key.
        if (!renewed && !runCatching { handle.refresh() }.getOrDefault(false)) {
            // The app relaunched since the shape was read at rest (a fold, a resize), so that frame is of
            // views that are gone: the whole shape is taken again once the app settles, a few times at most
            val times = d.w.retakes[d.s] ?: 0
            if (times < RETAKES) {
                trace(d, "screenful $n: the list's view had gone; the shape is taken again")
                d.w.retakes[d.s] = times + 1
                capturing = false; reading = false
                val now = SystemClock.uptimeMillis(); shapeAt = now; quietSince = now
                pill?.show()
                return
            }
            // Let the relaunch finish first
            settle(d, scrolling = false) {
                val r = runCatching { read(d.w.pkg) }.getOrNull()
                val again = r?.lists?.firstOrNull { it.key == list.key }
                val h = again?.let { r.handles[it.key] }
                trace(d, "screenful $n: the list's view had gone; found again: ${again != null && h != null}")
                if (again != null && h != null) forward(d, again, h, n, Fondo.inView(r.nodes, again.box), renewed = true) else back(d, list, handle, n)
            }
            return
        }
        val moved = runCatching { handle.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) }.getOrDefault(false)
        if (!moved) { trace(d, "screenful $n: it scrolls no further"); return back(d, list, handle, n) }
        settle(d, scrolling = true) {
            val r = runCatching { read(d.w.pkg) }.getOrNull() ?: return@settle back(d, list, handle, n + 1)
            // The row cut by the list's top edge, brought fully into view so no row falls between two screenfuls
            val lead = Fondo.lead(r.edges, r.lists.firstOrNull { it.key == list.key } ?: list)
            val shown = lead != null && runCatching {
                r.handles[lead.key]?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
            }.getOrNull() == true
            if (!shown) screenful(d, list, handle, n + 1, r, null, before)
            else settle(d, scrolling = true) { screenful(d, list, handle, n + 1, runCatching { read(d.w.pkg) }.getOrNull() ?: r, lead?.key, before) }
        }
    }

    /** Checks one screenful lower down; keeps a picture of it only if something new was found there. */
    private fun screenful(d: Reading, was: Fondo.Scroller, handle: AccessibilityNodeInfo, n: Int, r: Read, whole: String?, before: Set<String>, tries: Int = 0) {
        if (walk !== d.w) return
        // Turned or left while the list scrolled: this screenful belongs to no shape
        if (!still(d)) return back(d, was, handle, n)
        // Where the list is now: its window can still be settling (a taskbar's inset arriving late)
        val list = r.lists.firstOrNull { it.key == was.key } ?: was
        val now = Fondo.inView(r.nodes, list.box)
        trace(d, "screenful $n: list at ${list.box}, ${now.size} views, ${if (now == before) "the same as before" else "moved"}, ${r.edges.size} at edges, whole ${whole ?: "none"}")
        // Nothing new in the list: read once more after a pause (a slow scroll, an app still relaunching); still nothing, it's the end
        if (now == before || now.isEmpty() || r.stale) {
            if (tries >= 1) return back(d, list, handle, n)
            return settle(d, scrolling = false) { screenful(d, list, handle, n, runCatching { read(d.w.pkg) }.getOrNull() ?: r, whole, before, tries + 1) }
        }
        val page = d.screens++
        val nodes = whole?.let { Fondo.whole(r.nodes, it) } ?: r.nodes
        val fresh = Fondo.fresh(Rules.check(nodes, r.bars, r.screen, r.density, lower = true), d.seen, page)
        if (fresh.isEmpty()) return forward(d, list, handle, n, now)
        pill?.hide()
        main.postDelayed({
            if (walk !== d.w) return@postDelayed
            val displayId = appWindows(d.w.pkg).firstOrNull()?.displayId ?: Display.DEFAULT_DISPLAY
            picture(displayId, attempt = 0) { bmp, _ ->
                io.execute {
                    val name = bmp?.let { b -> "${d.s.key}-$page.jpg".also { save(b, File(Runs.dir(this, d.w.id), it)) } }
                    main.post {
                        if (walk !== d.w) return@post
                        pill?.show()
                        d.pages += Page(page, name, r.places, list.key.substringAfterLast('/'))
                        d.found += fresh
                        forward(d, list, handle, n, now)
                    }
                }
            }
        }, 260)
    }

    /** Back to the top of [list], so the next shape starts at rest, then the next list. */
    private fun back(d: Reading, list: Fondo.Scroller, handle: AccessibilityNodeInfo, n: Int, left: Int = n * 2 + 4) {
        if (walk !== d.w) return
        val moved = left > 0 && runCatching { handle.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) }.getOrDefault(false)
        if (moved) main.postDelayed({ back(d, list, handle, n, left - 1) }, 160)
        else settle(d, scrolling = false) { nextList(d) }
    }

    /**
     * Waits for the app to stop moving: after a scroll, until the list has reported scrolling and then
     * been quiet a moment (a smooth scroll takes a few hundred ms); otherwise a quiet moment. At most
     * [READ_MAX_MS] either way, for apps that never go quiet or lists that report nothing.
     */
    private fun settle(d: Reading, scrolling: Boolean, then: () -> Unit) {
        val start = SystemClock.uptimeMillis()
        quietSince = start
        val tick = object : Runnable {
            override fun run() {
                if (walk !== d.w) return
                val now = SystemClock.uptimeMillis()
                val began = !scrolling || scrolledAt >= start
                if ((began && now - quietSince >= READ_QUIET_MS) || now - start >= READ_MAX_MS) then() else main.postDelayed(this, 80)
            }
        }
        main.postDelayed(tick, READ_QUIET_MS)
    }

    internal fun picture(displayId: Int, attempt: Int, done: (Bitmap?, String?) -> Unit) {
        takeScreenshot(displayId, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                val hw = r.hardwareBuffer
                val bmp = runCatching { Bitmap.wrapHardwareBuffer(hw, r.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
                runCatching { hw.close() }
                done(bmp, if (bmp == null) "No picture: it couldn't be read" else null)
            }
            override fun onFailure(code: Int) {
                // Android allows about one picture a second; and for a moment after a fold it can have no screen to take one of
                if (attempt < 3 && (code == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT || code == AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY ||
                    code == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR)) { main.postDelayed({ picture(displayId, attempt + 1, done) }, 1100); return }
                // A screen the app keeps private (FLAG_SECURE) comes back black rather than failing
                done(null, "No picture: Android refused it (code $code)")
            }
        })
    }

    internal fun save(b: Bitmap, f: File) {
        val k = PICTURE_PX.toFloat() / maxOf(b.width, b.height)
        val out = if (k < 1f) Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true) else b
        f.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 86, it) }
    }

    // ---- Reading the views ---------------------------------------------------------------------

    private class Read(
        val nodes: List<Node>, val bars: List<Bar>, val screen: Box, val density: Float, val places: Map<String, Box>,
        /** Fino in fondo: the lists in view, the views at their edges, and the handles to scroll them by. */
        val lists: List<Fondo.Scroller> = emptyList(), val edges: List<Fondo.Edge> = emptyList(),
        val handles: Map<String, AccessibilityNodeInfo> = emptyMap(),
    ) {
        /**
         * Read mid-relaunch: an app's root reaching past its own window means the window already has
         * the new shape and the views are still the old ones (seen on the emulator's resize, 10 Dec 2026).
         * Likewise an app window reaching past the screen: the display has turned or folded and the app's
         * windows haven't followed yet (half-folded on the Fold, 11 Dec 2026).
         */
        val stale get() = nodes.any { it.parent == -1 && (!it.window.contains(it.box, 2) || !screen.contains(it.window, 2)) }
    }

    /** The screen in this shape, in px, and its density. */
    @Suppress("DEPRECATION")
    internal fun screen(): Pair<Box, Float> {
        val d = display()
        val p = Point().also { d?.getRealSize(it) }
        val m = DisplayMetrics().also { d?.getRealMetrics(it) }
        return Box(0, 0, p.x, p.y) to if (m.density > 0f) m.density else resources.displayMetrics.density
    }

    /** System bars: the small system windows along an edge (the shade, when pulled down, is not a bar). */
    private fun bars(all: List<AccessibilityWindowInfo>, screen: Box, density: Float): List<Bar> =
        all.filter { it.type == AccessibilityWindowInfo.TYPE_SYSTEM }.mapNotNull { win ->
            val r = Rect().also { win.getBoundsInScreen(it) }
            val b = Box(r.left, r.top, r.right, r.bottom)
            when {
                b.empty -> null
                b.h < screen.h / 5 && b.t <= screen.t + 2 -> Bar("status bar", b)
                b.h < screen.h / 5 && b.b >= screen.b - 2 -> Bar(if (b.h > 48 * density) "taskbar" else "navigation bar", b)
                b.w < screen.w / 5 && (b.l <= 2 || b.r >= screen.r - 2) -> Bar("navigation bar", b)
                else -> null
            }
        }

    private fun read(pkg: String): Read {
        val (screen, density) = screen()
        val all = runCatching { windows }.getOrDefault(emptyList())
        val bars = bars(all, screen, density)

        val nodes = ArrayList<Node>()
        val places = LinkedHashMap<String, Box>()
        val lists = ArrayList<Fondo.Scroller>()
        val edges = ArrayList<Fondo.Edge>()
        val handles = HashMap<String, AccessibilityNodeInfo>()
        val seen = HashMap<String, Int>()
        var texts = 0; var sizes = 0
        for (win in all.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }) {
            val root = win.root ?: continue
            if (root.packageName?.toString() != pkg) continue
            val wr = Rect().also { win.getBoundsInScreen(it) }
            val window = Box(wr.left, wr.top, wr.right, wr.bottom)
            fun visit(n: AccessibilityNodeInfo, parent: Int, depth: Int, scroller: Box?, scrollerKey: String?, across: Boolean) {
                if (nodes.size >= 500 || depth > 48 || !n.isVisibleToUser) return
                val r = Rect().also { n.getBoundsInScreen(it) }
                val box = Box(r.left, r.top, r.right, r.bottom)
                val text = n.text?.toString()?.takeIf { it.isNotBlank() }
                val desc = n.contentDescription?.toString()?.takeIf { it.isNotBlank() }
                val tappable = n.isEnabled && (n.isClickable || n.isLongClickable || n.isCheckable)
                val cls = n.className?.toString()?.substringAfterLast('.') ?: "View"
                val idName = n.viewIdResourceName
                val base = idName ?: "$cls:${(text ?: desc ?: "").take(40)}"
                val count = (seen[base] ?: 0) + 1; seen[base] = count
                val key = if (count == 1) base else "$base#$count"
                val label = (text ?: desc ?: idName?.substringAfterLast('/') ?: cls).replace('\n', ' ').take(60)

                var laidOut: Pair<Int, Int>? = null
                if ((tappable || text != null) && sizes < 120 && n.availableExtraData.contains(AccessibilityNodeInfo.EXTRA_DATA_RENDERING_INFO_KEY)) {
                    sizes++
                    if (n.refreshWithExtraData(AccessibilityNodeInfo.EXTRA_DATA_RENDERING_INFO_KEY, Bundle()))
                        n.extraRenderingInfo?.layoutSize?.let { s -> if (s.width > 0 || s.height > 0) laidOut = s.width to s.height }
                }
                var textCut: Pair<Int, Int>? = null
                if (text != null && texts < 80 && n.availableExtraData.contains(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY)) {
                    texts++
                    textCut = cut(n, text)
                }
                // Partly scrolled out of its list: touching the list's own edge, in the way the list scrolls
                val edge = scroller != null && if (across) box.l <= scroller.l + 2 || box.r >= scroller.r - 2 else box.t <= scroller.t + 2 || box.b >= scroller.b - 2
                val id = nodes.size
                nodes += Node(id, parent, key, label, box, window, tappable, text != null, laidOut, textCut, edge, inList = scroller != null)
                if ((tappable || text != null) && !box.empty && places.size < 400) places[key] = box
                if (edge && scrollerKey != null && edges.size < 200) { edges += Fondo.Edge(key, box, scrollerKey); handles[key] = n }
                val scrolls = n.isScrollable && !box.empty
                val inner = if (scrolls) box else scroller
                // A strip that scrolls sideways (HorizontalScrollView, a pager, a horizontal list)
                val sideways = if (scrolls) cls.contains("Horizontal") || cls.contains("Pager") || n.collectionInfo?.let { it.columnCount > 1 && it.rowCount <= 1 } == true else across
                if (scrolls && lists.size < 24) { lists += Fondo.Scroller(key, box, sideways); handles[key] = n }
                for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, id, depth + 1, inner, if (scrolls) key else scrollerKey, sideways) }
            }
            visit(root, -1, 0, null, null, false)
        }
        return Read(nodes, bars, screen, density, places, lists, edges, handles)
    }

    /** Asks the text where each character is drawn. Returns (shown, total) when the last non-blank characters aren't on screen. */
    @Suppress("DEPRECATION")
    private fun cut(n: AccessibilityNodeInfo, text: String): Pair<Int, Int>? {
        val len = minOf(text.length, 600)
        val args = Bundle().apply {
            putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX, 0)
            putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH, len)
        }
        if (!n.refreshWithExtraData(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY, args)) return null
        val raw = if (Build.VERSION.SDK_INT >= 33) n.extras.getParcelableArray(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY, RectF::class.java)
            else n.extras.getParcelableArray(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY)
        // A lone symbol (the Kit Fold's chevron "›", turned 90°) has no words to cut: Android gives a turned
        // view's characters no place on screen, so it read as "none of its words are on screen" in every app
        if (text.none { it.isLetterOrDigit() }) return null
        val rects = raw ?: return null
        var total = 0; var shown = 0; var lastShown = true
        for (i in 0 until minOf(len, rects.size)) {
            if (text[i].isWhitespace()) continue
            total++
            val r = rects[i] as? RectF
            val on = r != null && !r.isEmpty
            if (on) shown++
            lastShown = on
        }
        // Only text cut at its end counts: a gap in the middle is more likely the reader than the layout
        return if (total > 0 && !lastShown) shown to total else null
    }

    // ---- Ending --------------------------------------------------------------------------------

    private var ending = false

    /** Ends the walk. With [save] and at least one frame, the walk is kept, handed to Officina and shown. */
    fun end(save: Boolean) {
        val w = walk ?: return
        // What was read of the home screen in this shape is kept, though more of it was still to come
        w.home?.let { if (!ending) { ending = true; try { it.keep() } finally { ending = false }; if (walk == null) return } }
        walk = null; timing = false
        w.metronome?.let { m -> io.execute { m.stop() } }
        main.removeCallbacks(ticker)
        hinge?.stop(); val hadHinge = hinge?.present == true; hinge = null
        pill?.remove(); pill = null
        listen(false)
        if (!save || w.shots.isEmpty()) return
        val missed = Run.shapesOf(w.pkg).filter { it !in w.shots }.associateWith { s ->
            if (s == Shape.HALF && !hadHinge) "This phone reports no hinge" else "Not reached before the walk ended"
        }
        val builds = w.home?.builds.orEmpty()
        val run = Run(w.id, w.pkg, w.title, if (w.home != null) builds.values.sum() else w.version, w.versionName, Shape.entries.mapNotNull { w.shots[it] }, missed,
            by = runCatching { packageManager.getPackageInfo(packageName, 0).longVersionCode }.getOrDefault(0L), builds = builds)
        buzz(VibrationEffect.EFFECT_HEAVY_CLICK)
        io.execute {
            runCatching { Runs.save(this, run) }.onFailure { Log.w("Collaudo", "Saving a walk", it) }
            Handoff.send(this, run)
            main.post {
                runCatching {
                    startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.OPEN_RUN, run.id)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                }
            }
        }
    }

    private fun buzz(effect: Int) {
        runCatching { getSystemService(VibratorManager::class.java)?.defaultVibrator?.vibrate(VibrationEffect.createPredefined(effect)) }
    }
}
