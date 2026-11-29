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
        /** The longest side of a kept picture, in px. */
        const val PICTURE_PX = 1440

        private val WALK_EVENTS = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
            AccessibilityEvent.TYPE_WINDOWS_CHANGED or AccessibilityEvent.TYPE_VIEW_SCROLLED
        private val IDLE_EVENTS = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
    }

    /** One walk in progress. */
    private class Walk(val pkg: String, val title: String, val version: Long, val versionName: String?) {
        val id = System.currentTimeMillis()
        val shots = LinkedHashMap<Shape, Shot>()
        var lastNew = SystemClock.uptimeMillis()
    }

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var walk: Walk? = null
    private var hinge: Hinge? = null
    private var pill: Pill? = null
    private var shape: Shape? = null
    private var shapeAt = 0L
    private var quietSince = 0L
    private var capturing = false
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
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        if (walk != null) { Kit.follow(this); pill?.restyle() }
    }

    override fun onAngle(angle: Float) {}

    // ---- Walking -------------------------------------------------------------------------------

    /** Begins a walk of [pkg]; the caller brings the app to the front. */
    fun begin(pkg: String) {
        end(save = true)
        val pm = packageManager
        val info = runCatching { pm.getPackageInfo(pkg, 0) }.getOrNull()
        val title = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        walk = Walk(pkg, title, info?.longVersionCode ?: 0L, info?.versionName)
        listen(true)
        hinge = Hinge(this, this).also { it.start() }
        shape = null; quietSince = SystemClock.uptimeMillis(); capturing = false; again = false
        pill = Pill(this, title, onTap = { again = true; shapeAt = 0L }, onHold = { end(save = true) }).also { it.show() }
        main.post(ticker)
    }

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
        if (s != shape) { shape = s; shapeAt = now; quietSince = now }
        val front = inFront(w.pkg)
        pill?.update(w.shots.keys, s, front, missing(w))
        if (capturing) return
        if (now - w.lastNew > IDLE_MS) { end(save = true); return }
        val settled = now - shapeAt > TURN_MS && (now - quietSince > QUIET_MS || now - shapeAt > MOVING_MS)
        if (front && settled && (s !in w.shots || again)) { again = false; capture(w, s) }
    }

    /** What still needs walking, in the order asked. Half-folded can't be reached without a hinge. */
    private fun missing(w: Walk) = Shape.entries.filter { it !in w.shots && !(it == Shape.HALF && hinge?.present != true) }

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
        // The pill steps out of the picture
        pill?.hide()
        main.postDelayed({
            if (walk !== w) { capturing = false; return@postDelayed }
            val read = runCatching { read(w.pkg) }.getOrElse { e -> Log.w("Collaudo", "Reading ${w.pkg}", e); null }
            // Nothing read: the app is still coming back after the fold or turn (it relaunches). Not a clean frame: try again once it settles.
            if (read == null || read.nodes.isEmpty()) { capturing = false; quietSince = SystemClock.uptimeMillis(); pill?.show(); return@postDelayed }
            val displayId = appWindows(w.pkg).firstOrNull()?.displayId ?: Display.DEFAULT_DISPLAY
            picture(displayId, attempt = 0) { bmp, why ->
                io.execute {
                    val name = bmp?.let { b -> "${s.key}.jpg".also { save(b, File(Runs.dir(this, w.id), it)) } }
                    val shot = Shot(s, name, read.screen.w, read.screen.h, read.density, Rules.check(read.nodes, read.bars, read.screen, read.density),
                        read.places, why)
                    main.post {
                        if (walk !== w) return@post
                        w.shots[s] = shot; w.lastNew = SystemClock.uptimeMillis()
                        capturing = false
                        pill?.show()
                        buzz(VibrationEffect.EFFECT_TICK)
                        if (missing(w).isEmpty()) end(save = true)
                    }
                }
            }
        }, 260)
    }

    private fun picture(displayId: Int, attempt: Int, done: (Bitmap?, String?) -> Unit) {
        takeScreenshot(displayId, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                val hw = r.hardwareBuffer
                val bmp = runCatching { Bitmap.wrapHardwareBuffer(hw, r.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
                runCatching { hw.close() }
                done(bmp, if (bmp == null) "No picture: it couldn't be read" else null)
            }
            override fun onFailure(code: Int) {
                // Android allows about one picture a second
                if (code == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && attempt < 3) { main.postDelayed({ picture(displayId, attempt + 1, done) }, 1100); return }
                // A screen the app keeps private (FLAG_SECURE) comes back black rather than failing
                done(null, "No picture: Android refused it (code $code)")
            }
        })
    }

    private fun save(b: Bitmap, f: File) {
        val k = PICTURE_PX.toFloat() / maxOf(b.width, b.height)
        val out = if (k < 1f) Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true) else b
        f.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 86, it) }
    }

    // ---- Reading the views ---------------------------------------------------------------------

    private class Read(val nodes: List<Node>, val bars: List<Bar>, val screen: Box, val density: Float, val places: Map<String, Box>)

    @Suppress("DEPRECATION")
    private fun read(pkg: String): Read {
        val d = display()
        val p = Point().also { d?.getRealSize(it) }
        val m = DisplayMetrics().also { d?.getRealMetrics(it) }
        val screen = Box(0, 0, p.x, p.y)
        val density = if (m.density > 0f) m.density else resources.displayMetrics.density
        val all = runCatching { windows }.getOrDefault(emptyList())

        // System bars: the small system windows along an edge (the shade, when pulled down, is not a bar)
        val bars = all.filter { it.type == AccessibilityWindowInfo.TYPE_SYSTEM }.mapNotNull { win ->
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

        val nodes = ArrayList<Node>()
        val places = LinkedHashMap<String, Box>()
        val seen = HashMap<String, Int>()
        var texts = 0; var sizes = 0
        for (win in all.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }) {
            val root = win.root ?: continue
            if (root.packageName?.toString() != pkg) continue
            val wr = Rect().also { win.getBoundsInScreen(it) }
            val window = Box(wr.left, wr.top, wr.right, wr.bottom)
            fun visit(n: AccessibilityNodeInfo, parent: Int, depth: Int, scroller: Box?, across: Boolean) {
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
                nodes += Node(id, parent, key, label, box, window, tappable, text != null, laidOut, textCut, edge)
                if ((tappable || text != null) && !box.empty && places.size < 400) places[key] = box
                val scrolls = n.isScrollable && !box.empty
                val inner = if (scrolls) box else scroller
                // A strip that scrolls sideways (HorizontalScrollView, a pager, a horizontal list)
                val sideways = if (scrolls) cls.contains("Horizontal") || cls.contains("Pager") || n.collectionInfo?.let { it.columnCount > 1 && it.rowCount <= 1 } == true else across
                for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, id, depth + 1, inner, sideways) }
            }
            visit(root, -1, 0, null, false)
        }
        return Read(nodes, bars, screen, density, places)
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

    /** Ends the walk. With [save] and at least one frame, the walk is kept, handed to Officina and shown. */
    fun end(save: Boolean) {
        val w = walk ?: return
        walk = null
        main.removeCallbacks(ticker)
        hinge?.stop(); val hadHinge = hinge?.present == true; hinge = null
        pill?.remove(); pill = null
        listen(false)
        if (!save || w.shots.isEmpty()) return
        val missed = Shape.entries.filter { it !in w.shots }.associateWith { s ->
            if (s == Shape.HALF && !hadHinge) "This phone reports no hinge" else "Not reached before the walk ended"
        }
        val run = Run(w.id, w.pkg, w.title, w.version, w.versionName, Shape.entries.mapNotNull { w.shots[it] }, missed)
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
