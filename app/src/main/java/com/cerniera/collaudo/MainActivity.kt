package com.cerniera.collaudo

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Insets
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.cerniera.kit.Card
import com.cerniera.kit.Crash
import com.cerniera.kit.Fit
import com.cerniera.kit.Fold
import com.cerniera.kit.Hinge
import com.cerniera.kit.Kit
import com.cerniera.kit.Row
import com.cerniera.kit.Screen
import com.cerniera.kit.Segmented
import com.cerniera.kit.Sheet
import com.cerniera.kit.Toggle
import com.cerniera.kit.Tier
import com.cerniera.kit.endValue
import com.cerniera.kit.eyebrow
import com.cerniera.kit.field
import com.cerniera.kit.pressable
import com.cerniera.kit.primary
import com.cerniera.kit.px
import com.cerniera.kit.rounded
import com.cerniera.kit.text
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CollaudoApp : Application() {
    override fun onCreate() { super.onCreate(); Crash.install(this, "Collaudo") }
}

/** An app Collaudo can walk: a Cerniera app on the phone. */
data class Candidate(val pkg: String, val title: String, val version: Long)

/**
 * Collaudo (29 Nov 2026): the acceptance test a car gets before it leaves the factory, for the
 * Cerniera apps on the real Fold. Choose an app; Collaudo opens it and asks for each shape in turn
 * (cover and main, upright and turned, half-folded), photographs it in each, and flags what is cut
 * off, under a bar or too small to tap. The result goes to Officina, which ticks its checklist.
 *
 * Upright on the cover: one column, a walk's results in a sheet. Anywhere at least 600 dp wide: the
 * apps and walks on the left, the newest walk on the right; a walk that is opened takes the whole
 * window, laid to the crease ([page]).
 */
class MainActivity : Activity() {
    companion object {
        const val OPEN_RUN = "com.cerniera.collaudo.OPEN_RUN"

        /** Apps Mechack has retired: never offered. */
        private val RETIRED = setOf("ferro", "giano", "curva", "ribalta", "finestra", "settimana", "trafila")
        private val FAMILY = listOf("com.cerniera.", "com.fergusonconsultancy.")
        private val DAY = SimpleDateFormat("d MMM, HH:mm", Locale.UK)

        val NOTES = listOf(
            "Against the last one" to "Each walk is held against the last walk of the same app on an older build, shape by shape, and opens on what changed: new, gone, still there. A fault is counted once, however many shapes it is in. A shape not walked both times is left out, and says so. A view with no id is known by its words, then by its place, so a reworded button is still the same button.",
            "Set aside" to "Hold a finding to set it aside as meant, a false alarm, or for later. It stays quiet until it gets worse or turns up in another shape; later ends with the next build. Officina is told a shape is clean with what was set aside, never plainly clean. Everything set aside is in the Workshop.",
            "One strip of film" to "The two builds share one strip of film, and so do the five shapes. Choose a fault and the same view is ringed in every frame where it appears, then and now, so one bug reads as one bug, not five.",
            "While it walks" to "During a walk the screen holds only the app's name, one instruction and a line of five steps, low on the glass. It steps out of every picture. The findings wait until the walk ends.",
            "The numbers" to "Each frame shows only its outlines. Sizes, boxes and densities stay folded under The numbers until you open them.",
            "To the end" to "Once a shape is taken at rest, every list in it is scrolled to its end a screenful at a time, and each screenful is checked, so rows lower down are never missed. Hold still while the pill says so; the list goes back to the top before the next shape. A screenful with something new keeps its picture; choose its fault to see it. It can be switched off in the Workshop.",
            "How it moves" to "Last in each shape, the app scrolls its own lists down and back at the pace of a brisk flick, and times every frame it draws. A shape that stutters is flagged, but only if it stutters twice running, so a hiccup from elsewhere on the phone is no fault. A slow fold or turn into the shape is said on a line of its own and flags nothing. Android lets no app time another, so each does it for itself and tells Collaudo alone; one not yet on this Kit says Not timed.",
            "Your home screens" to "The first row walks the widgets themselves: every Cerniera widget where it hangs on your home screens, cover and main, upright and turned, with your own music, diary and weather in it. Collaudo turns the pages where the launcher lets it, and otherwise asks for a swipe; the cards of a stack are read as they come round. When a screen has no more to show, tap the pill. Each widget says where its own words landed, and tells Collaudo alone. Red: words that collide, run past the frame, or break off inside a word. Champagne: a long title that ends early on a whole word, as it is meant to.",
            "What it checks" to "Cut off: a view past its window or the screen, drawn smaller than it was laid out, or text whose end isn't on screen. Under a bar: words or a tap target more than a third under a system bar. Too small to tap: under 48 dp, unless a larger tap target around it catches the near miss. Taps overlap: two tap targets sharing a quarter of the smaller.",
        )
    }

    private lateinit var content: FrameLayout
    private var runs: List<Run> = emptyList()
    private var chosen: Long? = null
    private var shape: Shape? = null
    /** The finding in focus, by [Entry.id]: null until one is chosen (the walk picks the first), "" for none. */
    private var focus: String? = null
    /** Cornice: the home page on show in that shape, when no finding is in focus. */
    private var leaf = 0
    /** One frame at a time (the cover): the build before is on show, not this one. */
    private var seeThen = false
    /** The folded lines opened: still there, gone, set aside. */
    private val leaves = HashSet<Standing>()
    /** What was set aside, and each walk held against the one before it, worked out once per drawing. */
    private var judged: List<Judged> = emptyList()
    private val heldRuns = HashMap<Long, Compared>()
    private var asking: Ask? = null
    private var askSheet: Sheet? = null
    private var askGen = 0
    private var homeStale = false
    /** A sheet from the list itself (the service, the Workshop), for Back to close. */
    private var plainSheet: Sheet? = null
    /** True while a tap's redraw lets the ring close on the view in focus. */
    private var land = false
    /** A walk opened by hand (or by its end): in a sheet when narrow, over the whole window when wide. */
    private var opened = false
    private var sheet: Sheet? = null
    private var left: ScrollView? = null
    private var right: ScrollView? = null
    private var sheetScroll: View? = null
    /** Each sheet knows its generation, so closing an old one while a new one opens changes nothing. */
    private var sheetGen = 0
    /** Where the chosen walk is drawn, each with what fills it, so a tap redraws the walk alone. */
    private val regions = ArrayList<Pair<LinearLayout, (LinearLayout) -> Unit>>()
    private var resultsH = 0
    private var parts = linkedMapOf<String, View?>()
    private var signature = ""

    private val debug get() = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        if (Crash.show(this, "Collaudo")) return
        Kit.follow(this)
        content = FrameLayout(this)
        setContentView(content)
        saved?.let { b ->
            chosen = b.getLong("chosen", -1L).takeIf { it > 0 }
            shape = b.getString("shape")?.let { Shape.byKey(it) }
            focus = b.getString("focus")
            seeThen = b.getBoolean("then")
            leaf = b.getInt("leaf")
            b.getStringArrayList("leaves")?.forEach { n -> Standing.entries.firstOrNull { it.name == n }?.let { leaves += it } }
            opened = b.getBoolean("opened")
        }
        // A test hook may run only on a fresh start, so a rebuild can never stand in for the real thing
        if (saved == null) take(intent)
        render()
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); take(i); render() }

    // Back from the walk, the Share sheet or Settings: drawn again only if something changed
    override fun onResume() { super.onResume(); if (state() != signature) render() }

    private fun state() = "${Probe.live != null}/${Probe.live?.walking}/${Runs.all(this).joinToString(",") { it.id.toString() }}/${candidates().size}"


    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        chosen?.let { out.putLong("chosen", it) }
        shape?.let { out.putString("shape", it.key) }
        focus?.let { out.putString("focus", it) }
        out.putBoolean("then", seeThen)
        out.putInt("leaf", leaf)
        out.putStringArrayList("leaves", ArrayList(leaves.map { it.name }))
        out.putBoolean("opened", opened)
    }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); Kit.follow(this); render() }

    private fun take(i: Intent?) {
        i ?: return
        i.getLongExtra(OPEN_RUN, -1L).takeIf { it > 0 }?.let { chosen = it; fresh(); opened = true }
        if (!debug) return
        i.getStringExtra("open")?.let { if (it == "latest") { chosen = Runs.all(this).firstOrNull()?.id; opened = chosen != null } }
        // Cornice's test widget, switched on by the app itself (the shell may not), well before it is wanted
        if (i.getBooleanExtra("fixture-widget", false)) packageManager.setComponentEnabledSetting(android.content.ComponentName(this, FixtureWidget::class.java),
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED, android.content.pm.PackageManager.DONT_KILL_APP)
        i.getStringExtra("walk")?.let { what ->
            val p = Probe.live ?: return@let
            // The real launcher after the test page: the page's widgets are let go first
            if (what == Hang.PKG) FixtureHome.forget(this)
            if (what == "stop") { p.end(save = true); return@let }
            if (what == "fixture") {
                p.begin(packageName, asBuild = i.getIntExtra("as-build", 0).takeIf { it > 0 }?.toLong())
                startActivity(Intent(this, Fixture::class.java).putExtra("edition", i.getIntExtra("edition", 1)))
            }
            else if (what == "fixture-home") { p.beginHome(stand = packageName); startActivity(Intent(this, FixtureHome::class.java)) }
            else if (what == "fixture-long") { p.begin(packageName); startActivity(Intent(this, FixtureLong::class.java).putExtra("hiccup", i.getBooleanExtra("hiccup", false))) }
            else walk(what)
        }
    }

    // ---- What there is ------------------------------------------------------------------------

    private fun candidates(): List<Candidate> {
        val pm = packageManager
        val launchers = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        return launchers.map { it.activityInfo.packageName }.distinct()
            .filter { p -> p != packageName && FAMILY.any { p.startsWith(it) } && p.substringAfterLast('.') !in RETIRED }
            .mapNotNull { p ->
                runCatching {
                    Candidate(p, pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString(), pm.getPackageInfo(p, 0).longVersionCode)
                }.getOrNull()
            }
            .sortedBy { it.title.lowercase() }
    }

    private fun walk(pkg: String) {
        val p = Probe.live
        if (p == null) { askService(); return }
        if (pkg == Hang.PKG) {
            sheet?.dismiss()
            p.beginHome()
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val launch = packageManager.getLaunchIntentForPackage(pkg) ?: return
        sheet?.dismiss()
        p.begin(pkg)
        startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun askService() {
        plainSheet = Sheet.show(this, "Switch on the service", onClose = { plainSheet = null }, action = "Open" to { s ->
            s.dismiss(); runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }) { s ->
            s.body.addView(text("Collaudo reads where an app's views sit, and takes one picture per shape, through an accessibility service. Android asks once. In Installed apps, choose Collaudo and switch it on.\n\nOutside a walk it reads nothing, and nothing leaves the phone except the result Collaudo hands to Officina.", 14f, Kit.MUTED))
        }
    }

    // ---- Drawing -------------------------------------------------------------------------------

    private fun render() {
        if (!::content.isInitialized) return
        val keepLeft = left?.scrollY ?: 0
        val keepRight = right?.scrollY ?: 0
        val keepSheet = sheetScroll?.scrollY ?: 0
        sheetGen++; dropSheets(); sheet = null; sheetScroll = null; regions.clear(); homeStale = false
        // A question half answered rises again in the new shape, with what was typed
        val question = asking; askGen++; askSheet = null; asking = null
        signature = state()
        window.statusBarColor = Kit.GROUND; window.navigationBarColor = Kit.GROUND
        // The bars' icons in ink by day, ivory by night
        val ink = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (Kit.dark) 0 else ink, ink)
        content.removeAllViews()
        runs = Runs.all(this); judged = Judgements.all(this); heldRuns.clear()
        if (chosen != null && runs.none { it.id == chosen }) { chosen = null; opened = false }
        val wide = Fit.twoPanes(this)
        if (wide && opened) runs.firstOrNull { it.id == chosen }?.let { run ->
            parts = linkedMapOf(); left = null; right = null
            val root = page(run)
            content.addView(root)
            record(root, parts, wide)
            left?.let { v -> v.post { v.scrollTo(0, keepLeft) } }
            right?.let { v -> v.post { v.scrollTo(0, keepRight) } }
            question?.let { askAside(it) }
            return
        }

        val screen = Screen(this, "Collaudo", "Cerniera studio")
        val probe = Probe.live
        screen.status.set(when {
            probe == null -> "Service off"
            probe.walking -> "Walking"
            else -> "Ready"
        }, if (probe == null) Kit.WARN else Kit.MUTED)
        // Access first, as in every Cerniera app (29 Nov 2026): only while the service is off
        if (probe == null) screen.section("Access", Tier.ACCESS)
        if (probe == null) screen.add(Card(this).apply {
            row(Row(this@MainActivity, "Switch on the service", "Android asks once. Collaudo reads the screen only during a walk.", endValue("Open  ›", Kit.CHAMPAGNE)) { askService() })
        })

        screen.section("Walk", Tier.APP)
        val apps = Card(this)
        val list = candidates()
        // Cornice (24 Dec 2026): the widgets where they hang, before any one app
        runs.firstOrNull { it.home }.let { last ->
            apps.row(Row(this, Hang.TITLE, "Every Cerniera widget as it hangs, with your own music, diary and weather" + (last?.let { "\nLast walk: ${DAY.format(Date(it.id))}, " + held(it).words } ?: ""),
                endValue("Walk  ›", Kit.CHAMPAGNE)) { walk(Hang.PKG) })
        }
        if (list.isEmpty()) apps.row(Row(this, "No Cerniera apps found", "Install one from Officina"))
        list.forEach { a ->
            val last = runs.firstOrNull { it.pkg == a.pkg }
            val sub = "Build ${a.version}" + (last?.let { "\nLast walk: build ${it.version}, " + held(it).words } ?: "")
            apps.row(Row(this, a.title, sub, endValue("Walk  ›", Kit.CHAMPAGNE)) { walk(a.pkg) })
        }
        screen.add(apps)
        screen.add(text("Collaudo opens the app and asks for each shape in turn. Tap its pill to take a shape again; hold it to finish. For any other app, add Collaudo's tile to quick settings and tap it with the app in front.", 13f, Kit.MUTED).apply { setPadding(px(4), px(10), px(4), 0) })

        // How it works (30 Nov 2026): folded, straight after the list of apps to walk, which must stay
        // in view in every shape (on the turned cover a row above it pushed it off the screen). It used
        // to sit at the foot inside the doctrine card; the doctrine itself now lives on the site only.
        screen.add(howItWorks("The film, a walk and what it checks", NOTES), px(18))

        screen.section("Walks", Tier.APP)
        val walks = Card(this)
        if (runs.isEmpty()) walks.row(Row(this, "No walks yet", "Each walk is kept here with its pictures"))
        runs.take(16).forEach { r ->
            val c = held(r)
            val lead = c.then == null || c.count(Standing.NEW) + c.count(Standing.BACK) > 0
            val lamp = endValue(if (c.asking == 0) (if (r.gaps) "Part read" else "Clean") else "${c.asking}", if (c.asking == 0) (if (r.gaps) Kit.WARN else Kit.GOOD) else if (lead) Kit.ROSSO else Kit.CHAMPAGNE)
            walks.row(Row(this, if (r.home) r.title else "${r.title} · build ${r.version}", "${r.shots.size} of ${r.shapes.size} shapes · ${DAY.format(Date(r.id))}\n" + c.words.replaceFirstChar { it.uppercase() } + (c.since?.let { " $it" } ?: ""), lamp) { choose(r.id) })
        }
        screen.add(walks)

        screen.section("Workshop", Tier.APP)
        screen.add(Card(this).apply {
            row(Row(this@MainActivity, "Hand results to Officina", "Officina shows each walk on the app's bench and ticks the matching shape checks",
                Toggle(this@MainActivity, Handoff.enabled(this@MainActivity)) { Handoff.setEnabled(this@MainActivity, it) }))
            row(Row(this@MainActivity, "Read every list to the end", "In each shape, scrolls every list a screenful at a time and checks each one, not only what shows at rest",
                Toggle(this@MainActivity, toTheEnd(this@MainActivity)) { setToTheEnd(this@MainActivity, it) }))
            row(Row(this@MainActivity, "Time every scroll", "In each shape, the app scrolls its lists and times its own frames, and a shape that stutters is flagged",
                Toggle(this@MainActivity, timeFrames(this@MainActivity)) { setTimeFrames(this@MainActivity, it) }))
            row(Row(this@MainActivity, "Set aside", if (judged.isEmpty()) "Nothing yet. Hold a finding in a walk to set it aside" else "${judged.size} finding${if (judged.size == 1) "" else "s"} in ${judged.map { it.pkg }.distinct().size.let { if (it == 1) "1 app" else "$it apps" }}", endValue("Open  ›", Kit.CHAMPAGNE)) { showAside() })
            row(Row(this@MainActivity, "Accessibility service", if (probe == null) "Off" else "On; it reads only during a walk", endValue("Open  ›", Kit.CHAMPAGNE)) {
                runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            })
            if (runs.isNotEmpty()) row(Row(this@MainActivity, "Forget the walks", "Deletes every walk and its pictures from the phone", endValue("›", Kit.CHAMPAGNE)) { forget() })
        })
        screen.add(text("Version " + runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrDefault("?"), 12f, Kit.MUTED).apply { setPadding(px(4), px(16), 0, px(24)) })

        left = screen.root
        right = null
        parts = linkedMapOf("apps" to apps, "first-app" to apps.getChildAt(0), "walks" to walks)
        val run = runs.firstOrNull { it.id == chosen } ?: if (wide) runs.firstOrNull() else null

        if (!wide) {
            content.addView(screen.root)
            if (run != null && opened) showSheet(run)
            record(screen.root, parts, wide)
        } else {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(Kit.GROUND)
                setOnApplyWindowInsetsListener { v, i ->
                    val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(b.left, b.top, b.right, b.bottom); WindowInsets.CONSUMED
                }
            }
            row.addView(screen.root, LinearLayout.LayoutParams(0, -1, 1f))
            val pane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(10), px(28), px(24), px(40)) }
            resultsH = (resources.displayMetrics.heightPixels * 0.55f).toInt()
            if (run != null) region(pane) { column(run, it, resultsH) }
            else pane.addView(text("Walk an app and its five frames appear here.", 15f, Kit.MUTED).apply { setPadding(px(4), px(60), px(4), 0) })
            val sv = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(pane) }
            right = sv
            // The walk takes the larger share on the main screen
            row.addView(sv, LinearLayout.LayoutParams(0, -1, if (Fit.width(this) == Fit.Size.EXPANDED) 1.4f else 1f))
            content.addView(row)
            parts["results"] = pane
            record(row, parts, wide)
        }
        left?.post { left?.scrollTo(0, keepLeft) }
        right?.post { right?.scrollTo(0, keepRight) }
        sheetScroll?.post { sheetScroll?.scrollTo(0, keepSheet) }
        question?.let { askAside(it) }
    }

    /** Back steps out of what is open, a layer at a time, before it leaves Collaudo. */
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onBackPressed() {
        val q = askSheet; val s = sheet; val o = plainSheet
        when {
            o != null -> o.dismiss()
            q != null -> q.dismiss()
            s != null -> s.dismiss()
            opened && Fit.twoPanes(this) -> closeWalk()
            else -> super.onBackPressed()
        }
    }

    /** The sheets that belong to the drawing (the walk, the question), with the views each one laid over it. */
    private val sheetViews = ArrayList<View>()
    private val host: ViewGroup get() = findViewById(android.R.id.content)

    private fun laid(show: () -> Sheet): Sheet {
        val n = host.childCount
        return show().also { for (i in n until host.childCount) sheetViews += host.getChildAt(i) }
    }

    /**
     * Takes them away at once, for a new drawing. Not by lowering them: a fold is several changes in a
     * moment, and a sheet told to lower before it has risen rose anyway, and stayed under the new one.
     */
    private fun dropSheets() {
        sheetViews.forEach { it.animate().withEndAction(null).cancel(); host.removeView(it) }
        sheetViews.clear()
    }

    private fun choose(id: Long) {
        chosen = id; fresh(); opened = true
        val run = runs.firstOrNull { it.id == id } ?: return
        if (Fit.twoPanes(this)) render() else showSheet(run)
    }

    /** A walk opens on what changed, with nothing chosen by hand yet. */
    private fun fresh() { shape = null; focus = null; leaf = 0; seeThen = false; leaves.clear() }

    /** Narrow: the walk rises in a sheet. */
    private fun showSheet(run: Run) {
        val gen = ++sheetGen
        sheet?.dismiss()
        regions.clear()
        resultsH = (resources.displayMetrics.heightPixels * 0.5f).toInt()
        sheet = laid { Sheet.show(this, run.title, onClose = {
            if (gen == sheetGen) { sheet = null; sheetScroll = null; regions.clear(); opened = false; if (homeStale) render() }
        }) { s ->
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            region(box) { column(run, it, resultsH, titled = false) }
            s.body.addView(box)
            parts["results"] = box
            sheetScroll = s.body.parent as? View
        } }
    }

    // ---- A walk, held against the one before (Riscontro, 20 Dec 2026) --------------------------

    private fun held(run: Run): Compared = heldRuns.getOrPut(run.id) { Riscontro.compare(run, runs, judged) }

    /** A part of the walk on screen, drawn again in place when something in it is tapped. */
    private fun region(box: LinearLayout, fill: (LinearLayout) -> Unit) { regions += box to fill; fill(box) }

    private fun refresh(landing: Boolean = false) {
        if (regions.isEmpty()) { render(); return }
        land = landing
        regions.toList().forEach { (box, fill) -> box.removeAllViews(); fill(box) }
        land = false
    }

    private fun buildName(run: Run, other: Run?) = if (run.home || (other != null && other.version == run.version)) (if (other != null && run.id < other.id) "Walk before" else "This walk") else "Build ${run.version}"

    /** The finding in focus: the one tapped, or, when the walk opens, the first that asks to be looked at. */
    private fun focused(c: Compared): Entry? = focus.let { f -> if (f == null) c.entries.firstOrNull { it.standing.asks && it.standing != Standing.STILL } else c.entries.firstOrNull { it.id == f } }

    /** The shape on show: the one tapped, or the first the finding in focus is in. */
    private fun shown(c: Compared): Shape? = shape?.takeIf { s -> c.run.shot(s) != null || c.then?.shot(s) != null }
        ?: focused(c)?.shapes?.firstOrNull()
        ?: c.run.shots.firstOrNull { it.findings.isNotEmpty() }?.shape ?: c.run.shots.firstOrNull()?.shape

    private fun tone(s: Standing, k: Kind) = when (s) {
        Standing.NEW, Standing.BACK -> Kit.ROSSO
        Standing.STILL -> Kit.CHAMPAGNE
        Standing.GONE -> Kit.GOOD
        Standing.ASIDE -> Kit.MUTED
        Standing.OPEN -> if (k.serious) Kit.ROSSO else Kit.CHAMPAGNE
    }

    private fun heading(run: Run, c: Compared, into: LinearLayout, back: Boolean, size: Float = 34f) {
        val name = text(run.title, size, Kit.INK, displayFace = true)
        if (back) into.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(text("‹", 30f, Kit.CHAMPAGNE, 300).apply {
                gravity = Gravity.CENTER; contentDescription = "Back to the walks"; isClickable = true; pressable()
                setOnClickListener { closeWalk() }
            }, LinearLayout.LayoutParams(px(48), px(48)).apply { marginStart = -px(16) })
            addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        }) else into.addView(name)
        into.addView(text(dated(run, c), 13.5f, Kit.MUTED).apply { setPadding(px(2), px(2), 0, 0) })
    }

    /** The widget apps and their builds: "Fold Widgets 221, Nodo 135". */
    private fun builds(run: Run) = run.builds.entries.joinToString(", ") { "${it.key} ${it.value}" }

    private fun dated(run: Run, c: Compared) = (if (run.home) builds(run).let { if (it.isEmpty()) "" else "$it\n" } + DAY.format(Date(run.id)) else "Build ${run.version} · ${DAY.format(Date(run.id))}") + (c.then?.let {
        "\nAgainst " + (if (run.home || it.version == run.version) "the walk before" else "build ${it.version}") + " · ${DAY.format(Date(it.id))}"
    } ?: if (run.home) "\nThe first walk of the home screens kept here" else "\nThe first walk of this app kept here")

    /** The counts, and nothing that is nought: after a good build, one number. */
    private fun counts(c: Compared, into: LinearLayout, size: Float = 44f, gap: Float = 26f) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        fun one(n: Int, word: String, color: Int) {
            if (n == 0) return
            row.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                contentDescription = "$n $word"
                addView(text("$n", size, color, displayFace = true))
                addView(text(word, 12.5f, Kit.MUTED, 450).apply { setPadding(px(1), px(2), 0, 0) })
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(gap) })
        }
        if (c.then == null) one(c.asking, "to look at", Kit.ROSSO) else {
            one(c.count(Standing.NEW), "new", Kit.ROSSO)
            one(c.count(Standing.BACK), "came back", Kit.ROSSO)
            one(c.count(Standing.GONE), "gone", Kit.GOOD)
            one(c.count(Standing.STILL), "still there", Kit.INK)
            one(c.count(Standing.OPEN), "not compared", Kit.INK)
        }
        if (row.childCount == 0) row.addView(text(if (c.run.shots.isEmpty()) "Nothing walked" else if (c.count(Standing.ASIDE) > 0) "Nothing else to look at" else if (c.run.gaps) "Part read" else "Clean", size * 0.7f, if (c.run.gaps) Kit.WARN else Kit.GOOD, displayFace = true))
        into.addView(row)
        parts["counts"] = row
    }

    /** What the counts can't say: what was left out of the comparison, and whether Collaudo itself changed between the walks. */
    private fun caveats(c: Compared, into: LinearLayout) {
        val lines = ArrayList(c.left)
        val t = c.then
        if (t != null && c.run.by > 0 && t.by != c.run.by) lines += "Collaudo itself changed between these walks" + (if (t.by > 0) " (build ${t.by}, then ${c.run.by})" else "") +
            ", so a check that changed may account for some of this"
        if (lines.isNotEmpty()) into.addView(text(lines.joinToString("\n"), 13f, Kit.MUTED).apply { setPadding(px(4), px(14), px(4), 0) })
    }

    /** Everything found: what asks to be looked at open, the rest folded to a line each. [inline]: the chosen one's frame opens beneath it. */
    private fun findings(c: Compared, into: LinearLayout, inline: ((LinearLayout) -> Unit)? = null) {
        var first = true
        fun rows(card: Card, list: List<Entry>) = list.forEach { e ->
            val v = finding(c, e)
            if (first) { parts["first-finding"] = v; first = false }
            card.row(if (inline != null && focused(c)?.id == e.id) LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(v); inline(this) } else v)
        }
        for (s in listOf(Standing.NEW, Standing.BACK, Standing.OPEN)) {
            val list = c.of(s)
            if (list.isEmpty()) continue
            into.addView(eyebrow(if (c.then == null) "To look at" else s.word).apply { setPadding(px(4), px(18), 0, px(8)) })
            into.addView(Card(this).also { rows(it, list) }, LinearLayout.LayoutParams(-1, -2))
        }
        for (s in listOf(Standing.STILL, Standing.GONE, Standing.ASIDE)) {
            val list = c.of(s)
            if (list.isEmpty()) continue
            val worse = list.count { it.worse }
            val sub = when (s) {
                Standing.STILL -> if (worse > 0) "$worse worse than before" else "No worse than before"
                Standing.GONE -> "Found ${if (c.run.home || c.then?.version == c.run.version) "in the walk before" else "in build ${c.then?.version}"}, not this time"
                else -> list.map { it.judged?.says }.distinct().singleOrNull() ?: list.mapNotNull { it.judged?.reason }.groupBy { it }.entries.joinToString(", ") { "${it.value.size} ${it.key.word.lowercase()}" }
            }
            val open = s in leaves || focused(c)?.standing == s
            val card = Card(this)
            card.row(Row(this, "${list.size} ${s.word.lowercase()}", sub, text("›", 22f, Kit.MUTED, 300).apply { rotation = if (open) 270f else 90f }) {
                if (open) { leaves -= s; if (focused(c)?.standing == s) focus = "" } else leaves += s
                refresh()
            })
            if (open) rows(card, list)
            into.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(14) })
            parts["leaf-${s.name.lowercase()}"] = card.getChildAt(0)
        }
        if (c.asking > 0) into.addView(text("Hold a finding to set it aside.", 13f, Kit.MUTED).apply { setPadding(px(4), px(12), px(4), 0) })
    }

    /** One finding: what and where, and what changed about it. Tap to see it in both builds; hold to set it aside. */
    private fun finding(c: Compared, e: Entry): View {
        val walked = c.run.shots.map { it.shape }
        val at = shown(c)?.let { e.at(it) } ?: e.spots.first()
        val f = (at.now ?: at.was)!!
        val lines = ArrayList<String>()
        lines += (e.detail ?: f.detail) + if (f.page > 0) (if (c.run.home) ", page ${f.page + 1}" else ", lower down (screenful ${f.page + 1})") else ""
        lines += if (walked.size > 1 && e.shapes.containsAll(walked)) "In every shape walked" else e.shapes.joinToString(", ") { it.plain }.replaceFirstChar { it.uppercase() }
        if (e.worse) e.spots.first { it.worse }.let { lines += "Worse: was ${it.was!!.detail}" }
        e.wasCalled?.let { lines += "Was called “$it”" }
        if (e.standing == Standing.BACK) lines += e.whys
        if (e.standing == Standing.ASIDE) e.judged?.let { lines += it.says }
        val on = focused(c)?.id == e.id
        val r = Row(this, "${e.kind.word} · ${e.label}", lines.joinToString("\n")) {
            if (on) focus = "" else { focus = e.id; seeThen = e.standing == Standing.GONE; if (shape !in e.shapes) shape = e.shapes.first() }
            refresh(landing = !on)
        }
        if (on) r.titleView.setTextColor(Kit.CHAMPAGNE)
        if (e.standing != Standing.GONE) {
            r.setOnLongClickListener { it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); askAside(Ask(c.run.id, e.id, e.judged?.reason ?: Reason.MEANT, e.judged?.words ?: "")); true }
            r.accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, if (e.standing == Standing.ASIDE) "Change or bring back" else "Set aside"))
                }
            }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(View(this@MainActivity).apply { background = rounded(tone(e.standing, e.kind), px(4).toFloat()) }, LinearLayout.LayoutParams(px(8), px(8)).apply { marginStart = px(16) })
            addView(r, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    /** One build's frame of the shape on show, with the view in focus ringed. The same view is ringed in the other build's. */
    private fun frame(c: Compared, s: Shape, old: Boolean, maxH: Int): FrameView {
        val run = if (old) c.then!! else c.run
        val shot = run.shot(s); val pair = (if (old) c.run else c.then)?.shot(s)
        val e = focused(c); val spot = e?.at(s)
        val mine = if (old) spot?.was else spot?.now
        val page = (mine?.page ?: leaf.takeIf { run.home && !old && e == null } ?: 0).takeIf { it == 0 || shot?.picture(it) != null } ?: 0
        // Every finding of the walk before wears the colour of what became of it
        val was = if (old) c.entries.flatMap { x -> x.spots.filter { it.shape == s }.mapNotNull { p -> p.was?.let { it to x.standing } } } else emptyList()
        return FrameView(this, Runs.dir(this, run.id), shot, maxH, page = page, like = pair, shape = s,
            tint = { f -> if (old) was.firstOrNull { it.first === f }?.let { tone(it.second, f.kind) } ?: Kit.MUTED else tone(c.standing(s, f), f.kind) }).apply {
            focus = mine?.key ?: (if (old) spot?.now else spot?.was)?.key ?: e?.key
            onTapFinding = { f ->
                c.entries.firstOrNull { x -> x.at(s)?.let { (if (old) it.was else it.now) === f } == true }?.let { hit ->
                    this@MainActivity.focus = if (e?.id == hit.id) "" else hit.id; shape = s; seeThen = old; refresh(landing = e?.id != hit.id)
                }
            }
            if (land) land()
        }
    }

    /** What to say under the frames: how far down the shape was read, and why a frame shows something else. */
    private fun captions(c: Compared, s: Shape): List<Pair<String, Int>> {
        val shot = c.run.shot(s) ?: return emptyList()
        val spot = focused(c)?.at(s)
        val out = ArrayList<Pair<String, Int>>()
        if (c.run.home) {
            val read = shot.hung.orEmpty().count { it.spoke }; val on = shot.pages.size + 1
            if (read > 0) out += "$read widget${if (read == 1) "" else "s"} read" + (if (on > 1) " on $on pages" else "") to Kit.MUTED
            shot.note?.let { out += it to Kit.WARN }
            return out
        }
        if (spot != null && spot.now == null && (spot.was?.page ?: 0) > 0) out += "Clean lower down this time, so no picture was kept of it: this build shows the shape at rest." to Kit.MUTED
        if (spot != null && spot.was == null && (spot.now?.page ?: 0) > 0 && c.then?.shot(s) != null) out += "Clean lower down last time, so no picture was kept of it: the build before shows the shape at rest." to Kit.MUTED
        lowerLine(shot)?.let { out += it to if (shot.lower?.interrupted == true) Kit.WARN else Kit.MUTED }
        shot.timing?.let { t -> Singhiozzo.lines(t).forEach { (w, asks) -> out += w to if (asks) Kit.WARN else Kit.MUTED } }
        shot.note?.let { out += it to Kit.WARN }
        return out
    }

    private fun caption(c: Compared, s: Shape, into: LinearLayout) = captions(c, s).forEach { (w, color) -> into.addView(text(w, 13f, color).apply { setPadding(px(4), px(8), px(4), 0) }) }

    /** On the cover: one frame as large as it can be, and a switch between the two builds. */
    private fun viewer(c: Compared, into: LinearLayout, maxH: Int) {
        val s = shown(c) ?: return
        val both = c.run.shot(s) != null && c.then?.shot(s) != null
        val film = Film(this)
        fun fill(old: Boolean) {
            film.removeAllViews()
            val run = if (old) c.then!! else c.run
            film.cell("${buildName(run, if (old) c.run else c.then)} · ${s.title}", frame(c, s, old, maxH))
        }
        if (both) into.addView(Segmented(this, listOf(buildName(c.then!!, c.run), buildName(c.run, c.then)), if (seeThen) 0 else 1) { seeThen = it == 0; land = true; fill(seeThen); land = false },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10); bottomMargin = px(10) })
        fill(old = if (both) seeThen else c.run.shot(s) == null)
        into.addView(film, LinearLayout.LayoutParams(-1, -2).apply { if (!both) topMargin = px(10) })
        parts["frame"] = film
        caption(c, s, into)
    }

    /** The strip of film: every shape of this walk, walked or not, with a lamp for how it stands. */
    private fun strip(c: Compared, into: LinearLayout) {
        val dir = Runs.dir(this, c.run.id)
        val pick = shown(c); val e = focused(c)
        val film = Film(this).apply { setPadding(px(12), paddingTop, px(12), paddingBottom) }
        val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val lamps = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(px(12), px(8), px(12), 0) }
        // Of the home screens every page has its frame; of an app, every shape
        val home = c.run.home
        c.run.shapes.flatMap { s -> (0..(if (home) c.run.shot(s)?.pages?.size ?: 0 else 0)).map { s to it } }.forEach { (s, pg) ->
            val shot = c.run.shot(s)
            val w = px(if (s == Shape.COVER_UP) 56 else 92)
            val on = s == pick && (!home || pg == (e?.at(s)?.now?.page ?: leaf))
            fun go() { shape = s; if (home) { leaf = pg; focus = "" }; refresh() }
            film.addView(FrameView(this, dir, shot, px(120), page = pg, like = c.then?.shot(s), shape = s, tint = { f -> tone(c.standing(s, f), f.kind) }).apply {
                focus = e?.at(s)?.now?.key ?: e?.key; chosen = on
                if (shot != null || c.then?.shot(s) != null) setOnClickListener { go() }
                if (land) land()
            }, LinearLayout.LayoutParams(w, -2).apply { marginEnd = px(12); gravity = Gravity.CENTER_VERTICAL })
            val here = (if (home) shot?.findings(pg) else shot?.findings).orEmpty().map { c.standing(s, it) }
            val lamp = when {
                shot == null -> Kit.HAIRLINE
                here.any { it == Standing.NEW || it == Standing.BACK } || (c.then == null && here.any { it.asks }) -> Kit.ROSSO
                here.any { it.asks } -> Kit.CHAMPAGNE
                // Nothing found, but not every widget here was read
                shot.hung?.filter { it.page == pg }?.let { l -> l.isEmpty() || l.any { !it.spoke } } == true -> Kit.WARN
                else -> Kit.GOOD
            }
            lamps.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                addView(View(this@MainActivity).apply { background = rounded(lamp, px(3).toFloat()) }, LinearLayout.LayoutParams(px(6), px(6)))
                addView(text(s.title.replace(", ", "\n") + (if (pg > 0) " · ${pg + 1}" else ""), 10.5f, if (on) Kit.INK else Kit.MUTED).apply { gravity = Gravity.CENTER; setPadding(0, px(6), 0, 0) })
            }, LinearLayout.LayoutParams(w, -2).apply { marginEnd = px(12) })
        }
        row.addView(film, LinearLayout.LayoutParams(-2, -2)); row.addView(lamps)
        into.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(18) })
        parts["strip"] = film
    }

    private fun foot(c: Compared, into: LinearLayout) {
        val run = c.run
        if (run.missed.isNotEmpty()) into.addView(text("Not walked: " + run.missed.entries.joinToString("; ") { "${it.key.plain} (${it.value.lowercase()})" },
            13f, Kit.MUTED).apply { setPadding(px(4), px(12), px(4), 0) })

        // Giulietta: the numbers stay folded away
        val pick = shown(c)?.let { run.shot(it) }
        if (pick != null) into.addView(Fold(this, "The numbers", "Boxes and sizes in dp, frames in ms").apply {
            val d = pick.density
            fun dp(px: Int) = (px / d + 0.5f).toInt()
            val lines = buildString {
                append("${pick.shape.title}: ${dp(pick.screenW)} × ${dp(pick.screenH)} dp at ${"%.2f".format(Locale.UK, d)}× (${pick.screenW} × ${pick.screenH} px)\n")
                pick.lower?.let { append("Read ${it.screens} screenful${if (it.screens == 1) "" else "s"} in ${it.lists} list${if (it.lists == 1) "" else "s"}\n") }
                pick.timing?.let { append(Singhiozzo.numbers(it)).append('\n') }
                pick.hung?.forEach { h -> append("\n${h.title}: ${dp(h.box.w)} × ${dp(h.box.h)} dp at ${dp(h.box.l)}, ${dp(h.box.t)}${if (h.page > 0) ", page ${h.page + 1}" else ""}") }
                if (!pick.hung.isNullOrEmpty()) append("\n")
                pick.findings.forEach { f -> append("\n${c.standing(pick.shape, f).word}. ${f.kind.word}: ${f.label}${if (f.page > 0) " (${if (pick.hung != null) "page" else "screenful"} ${f.page + 1})" else ""}\n  ${dp(f.box.l)}, ${dp(f.box.t)} to ${dp(f.box.r)}, ${dp(f.box.b)} dp · ${f.key}\n") }
            }
            body.addView(text(lines.trim(), 12.5f, Kit.MUTED).apply { setTextIsSelectable(true) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(14) })

        into.addView(primary("Walk again") { walk(run.pkg) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(18) })
        into.addView(primary("Share the report", filled = false) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report(c)), "Share the report"))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10) })
    }

    /** One column: the cover held upright, a narrow window, and the pane beside the list of apps. */
    private fun column(run: Run, into: LinearLayout, frameH: Int, titled: Boolean = true) {
        val c = held(run)
        if (titled) heading(run, c, into, back = false) else into.addView(text(dated(run, c), 13.5f, Kit.MUTED).apply { setPadding(px(2), px(2), 0, 0) })
        counts(c, into); into.getChildAt(into.childCount - 1).setPadding(px(2), px(14), 0, 0)
        // The finding chosen opens its frame right beneath itself
        findings(c, into) { box -> box.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(12), 0, px(12), px(14)); viewer(c, this, frameH) }) }
        strip(c, into)
        if (focused(c) == null) viewer(c, into, frameH)
        caveats(c, into)
        foot(c, into)
        note(c)
    }

    private fun closeWalk() { opened = false; render() }

    /**
     * A walk opened in a wide window takes all of it, laid to the crease: on the main screen upright, the
     * build before on the left of it and this one on the right; turned (and half-folded on its side), the
     * build before above it and this one below. The turned cover has the counts and the frame on one side
     * and the findings on the other.
     */
    private fun page(run: Run): View {
        regions.clear()
        val c0 = held(run)
        val turned = Hinge.unfolded(this) && (display?.rotation ?: 0) % 2 == 1 && !isInMultiWindowMode
        // From Android 15 the window runs under the bars; before it, Android has already kept clear of them
        val bars = if (Build.VERSION.SDK_INT < 35) Insets.NONE else
            windowManager.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val (_, hdp) = Fit.dp(this)
        val winH = px(hdp)
        val side = px(20)
        fun box(fill: (LinearLayout) -> Unit) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also { region(it, fill) }
        fun scroll(v: View, l: Int, t: Int, r: Int, b: Int) = ScrollView(this).apply { isVerticalScrollBarEnabled = false; clipToPadding = false; setPadding(l, t, r, b); addView(v) }
        fun half() = LinearLayout.LayoutParams(0, -1, 1f)
        fun across(v: LinearLayout.() -> Unit) = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false; v() }

        // Both builds' frames on one strip, spliced at the crease
        fun pair(c: Compared, down: Boolean, maxH: Int): Film {
            val s = shown(c)
            val film = Film(this, down, spliced = c.then != null)
            if (s != null) {
                if (c.then != null) film.cell("${buildName(c.then, c.run)} · ${s.title}", frame(c, s, true, maxH), 1f).also { parts["then"] = it }
                film.cell("${buildName(c.run, c.then)} · ${s.title}", frame(c, s, false, maxH), 1f).also { parts["now"] = it }
            }
            return film
        }

        return when {
            Fit.shortAndWide(this) -> across {
                setBackgroundColor(Kit.GROUND)
                val l = box { b ->
                    val c = held(run)
                    // The name and the counts side by side, so the frame fits whole beneath them
                    b.addView(across {
                        addView(LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; heading(run, c, this, back = true, size = 28f) }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; counts(c, this, 34f, gap = 16f) }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.BOTTOM })
                    })
                    viewer(c, b, (winH - bars.top - bars.bottom - px(246)).coerceAtLeast(px(120))); strip(c, b); caveats(c, b)
                }
                val r = box { b -> val c = held(run); findings(c, b); foot(c, b); note(c) }
                addView(scroll(l, bars.left + side, bars.top + px(8), px(14), bars.bottom + px(20)), half())
                addView(scroll(r, px(14), bars.top + px(8), bars.right + side, bars.bottom + px(20)).also { this@MainActivity.right = it }, half())
            }
            turned -> across {
                setBackgroundColor(Kit.GROUND)
                // The strip runs the whole height, its splice on the crease; each half keeps clear of the bar at its end
                val gate = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
                region(gate) { b ->
                    val film = pair(held(run), down = true, maxH = winH / 2 - maxOf(bars.top, bars.bottom) - px(44))
                    film.getChildAt(0)?.setPadding(0, bars.top, 0, 0)
                    film.getChildAt(film.childCount - 1)?.let { it.setPadding(0, it.paddingTop, 0, bars.bottom) }
                    b.addView(film, LinearLayout.LayoutParams(-1, -1))
                }
                addView(gate, LinearLayout.LayoutParams(0, -1, 0.9f).apply { marginStart = bars.left + px(12) })
                val r = box { b ->
                    val c = held(run)
                    heading(run, c, b, back = true); counts(c, b); b.getChildAt(b.childCount - 1).setPadding(px(2), px(14), 0, 0)
                    shown(c)?.let { caption(c, it, b) }
                    findings(c, b); strip(c, b); caveats(c, b); foot(c, b); note(c)
                }
                addView(scroll(r, px(22), bars.top + px(20), bars.right + side, bars.bottom + px(28)).also { this@MainActivity.right = it }, half())
            }
            else -> LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Kit.GROUND); setPadding(0, bars.top + px(16), 0, 0)
                addView(across {
                    addView(box { b -> heading(run, held(run), b, back = true) }.apply { setPadding(bars.left + side, 0, px(14), px(14)) }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(box { b -> counts(held(run), b) }.apply { setPadding(px(18), 0, bars.right + side, px(14)); gravity = Gravity.BOTTOM }, LinearLayout.LayoutParams(0, -1, 1f))
                })
                // One height whatever the shape, so nothing below moves as the shapes are tapped through
                val frameH = (winH * 0.34f).toInt()
                val gate = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
                region(gate) { b -> b.addView(pair(held(run), down = false, maxH = frameH).apply { minimumHeight = frameH + px(54); gravity = Gravity.CENTER_VERTICAL }) }
                addView(gate)
                addView(across {
                    val l = box { b -> findings(held(run), b) }
                    val r = box { b -> val c = held(run); shown(c)?.let { caption(c, it, b) }; strip(c, b); caveats(c, b); foot(c, b); note(c) }
                    addView(scroll(l, bars.left + side, 0, px(14), bars.bottom + px(28)).also { this@MainActivity.left = it }, half())
                    addView(scroll(r, px(14), 0, bars.right + side, bars.bottom + px(28)).also { this@MainActivity.right = it }, half())
                }, LinearLayout.LayoutParams(-1, 0, 1f))
            }
        }.also { parts["results"] = it; if (c0.run.shots.isEmpty()) parts.remove("now") }
    }

    // ---- Setting aside --------------------------------------------------------------------------

    /** The question a held finding asks, kept through a turn or fold with what has been typed. */
    private data class Ask(val run: Long, val entry: String, var reason: Reason, var words: String)

    private fun askAside(q: Ask) {
        val run = runs.firstOrNull { it.id == q.run } ?: return
        val e = held(run).entries.firstOrNull { it.id == q.entry } ?: return
        asking = q
        val gen = ++askGen
        askSheet?.dismiss()
        askSheet = laid { Sheet.show(this, if (e.standing == Standing.ASIDE) "Set aside" else "Set it aside", onClose = { if (gen == askGen) { asking = null; askSheet = null } },
            action = (if (e.standing == Standing.ASIDE) "Keep" else "Set aside") to { s -> judge(Riscontro.judge(e, run, q.reason, q.words, System.currentTimeMillis(), judged), run.pkg); s.dismiss() }) { s ->
            s.body.addView(text("${e.kind.word} · ${e.label}", 16f, Kit.INK, 500))
            s.body.addView(text((e.detail ?: e.spots.first().let { (it.now ?: it.was)!!.detail }) + "\n" + e.shapes.joinToString(", ") { it.plain }.replaceFirstChar { it.uppercase() }, 13.5f, Kit.MUTED).apply { setPadding(0, px(4), 0, px(16)) })
            val means = text(q.reason.means, 13.5f, Kit.MUTED).apply { setPadding(px(4), px(10), px(4), px(16)); minLines = 2 }
            s.body.addView(Segmented(this, Reason.entries.map { it.word }, q.reason.ordinal) { q.reason = Reason.entries[it]; means.text = q.reason.means })
            s.body.addView(means)
            s.body.addView(field("In a few words, if it helps", q.words).apply {
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(t: Editable?) { q.words = t?.toString() ?: "" }
                })
            })
            s.body.addView(text("It also comes back if it turns up in another shape." + if (run.home) "" else " Officina is told the shape is clean with what was set aside, never plainly clean.", 13f, Kit.MUTED).apply { setPadding(px(4), px(14), px(4), 0) })
            if (e.standing == Standing.ASIDE) s.body.addView(primary("Bring it back", filled = false) { judge(judged.filter { it.id != e.judged?.id }, run.pkg); s.dismiss() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(16) })
            aboveKeyboard(s)
            s.body.post { parts["judge"] = (s.body.parent.parent as? View)?.let { button(it, if (e.standing == Standing.ASIDE) "Keep" else "Set aside") } }
        } }
    }

    /** The button in a sheet's head, for the shapes test. */
    private fun button(v: View, word: String): View? = when {
        v is TextView && v.isClickable && v.text.toString() == word -> v
        v is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { button(v.getChildAt(it), word) }
        else -> null
    }

    /** The sheet stands on the keyboard, not behind it. */
    private fun aboveKeyboard(s: Sheet) {
        val foot = s.body.paddingBottom
        s.body.setOnApplyWindowInsetsListener { v, i ->
            val k = i.getInsets(WindowInsets.Type.ime()).bottom
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, foot + k); i
        }
        s.body.post { s.body.requestApplyInsets() }
    }

    /** A judgement made or taken back: kept, shown, and the app's newest walk handed to Officina again. */
    private fun judge(list: List<Judged>, pkg: String) {
        judged = list
        Judgements.save(this, list)
        heldRuns.clear(); focus = ""
        val c = applicationContext
        Thread { Handoff.again(c, pkg) }.start()
        // The list of apps and walks behind a sheet is drawn again once the sheet closes
        if (sheet != null || (opened && Fit.twoPanes(this))) { homeStale = true; refresh() } else { asking = null; render() }
    }

    /** Workshop: everything set aside, in every app. */
    private fun showAside() {
        plainSheet = Sheet.show(this, "Set aside", onClose = { plainSheet = null }) { s ->
            fun fill() {
                s.body.removeAllViews()
                if (judged.isEmpty()) s.body.addView(text("Nothing is set aside. Hold a finding in a walk to set it aside, with a reason.", 14f, Kit.MUTED))
                judged.groupBy { it.title.ifBlank { it.pkg } }.toSortedMap().forEach { (title, list) ->
                    s.body.addView(eyebrow(title).apply { setPadding(px(4), px(14), 0, px(8)) })
                    val card = Card(this)
                    list.sortedByDescending { it.id }.forEach { j ->
                        val last = runs.firstOrNull { it.pkg == j.pkg }
                        val unseen = last != null && last.id > j.id && held(last).entries.none { it.judged?.id == j.id }
                        val sub = "${j.says}\n${if (j.pkg == Hang.PKG) "" else "Build ${j.build}, "}${DAY.format(Date(j.id))}" + (if (unseen) "\nNot found in its last walk" else "")
                        card.row(Row(this, "${j.kind.word} · ${j.label}", sub, endValue("Bring back", Kit.CHAMPAGNE)) { judge(judged.filter { it.id != j.id }, j.pkg); fill() })
                    }
                    s.body.addView(card)
                }
            }
            fill()
        }
    }

    // ---- In words ------------------------------------------------------------------------------

    /** Plain words, to paste into a chat: what that build changed first, then how each shape was walked. */
    private fun report(c: Compared) = buildString {
        val r = c.run
        append("${r.title}, ${if (r.home) builds(r) else "build ${r.version}"}, walked on the Fold (Collaudo, ${DAY.format(Date(r.id))})\n")
        c.then?.let { append(if (r.home || it.version == r.version) "Against the walk before, ${DAY.format(Date(it.id))}\n" else "Against build ${it.version}, walked ${DAY.format(Date(it.id))}\n") }
        append(if (r.home) "${c.words.replaceFirstChar { it.uppercase() }}\n" else "Build ${r.version}: ${c.words}\n")
        for (s in Standing.entries) {
            val list = c.of(s)
            if (list.isEmpty()) continue
            append('\n').append(if (c.then == null && s == Standing.OPEN) "To look at" else s.word).append('\n')
            list.forEach { e ->
                append("· ${e.kind.word}: ${e.label}")
                val d = e.detail
                if (d != null) append(" ($d); ${e.shapes.joinToString(", ") { it.plain }}")
                else append("; " + e.spots.joinToString(", ") { "${it.shape.plain} (${(it.now ?: it.was)!!.detail})" })
                if (e.spots.any { ((it.now ?: it.was)!!.page) > 0 }) append(if (r.home) "; on a further page" else "; lower down")
                if (e.worse) append("; worse, was ${e.spots.first { it.worse }.was!!.detail}")
                e.wasCalled?.let { append("; was called \"$it\"") }
                if (s == Standing.BACK) append("; ${e.whys.joinToString("; ").replaceFirstChar { it.lowercase() }}")
                if (s == Standing.ASIDE) e.judged?.let { append("; ${it.says}") }
                append('\n')
            }
        }
        if (c.left.isNotEmpty()) { append("\nLeft out of the comparison\n"); c.left.forEach { append("· $it\n") } }
        append("\nShapes\n")
        r.shapes.forEach { s ->
            val shot = r.shot(s)
            append("· ${s.title}: ")
            append(when {
                shot == null -> "not walked (${r.missed[s]?.lowercase() ?: "skipped"})"
                shot.findings.isEmpty() -> "${if (shot.hung?.none { it.spoke } == true) "nothing read" else "clean"}${shot.note?.let { " ($it)" } ?: ""}${lowerWords(shot)}"
                s in c.cleanButAside -> "clean, ${c.cleanButAside[s]} set aside${lowerWords(shot)}"
                else -> "${shot.findings.count { c.standing(s, it).asks }} to look at${lowerWords(shot)}"
            })
            shot?.timing?.let { t -> Singhiozzo.lines(t).forEach { (w, _) -> append("; ").append(w.replaceFirstChar { it.lowercase() }) } }
            append('\n')
        }
    }

    /** How far down the shape was read. */
    private fun lowerLine(shot: Shot): String? {
        val l = shot.lower ?: return null
        if (l.lists == 0) return l.stopped
        val read = if (l.screens <= 1) "Every list fitted on screen" else "Read to the end: ${l.screens} screenfuls in ${l.lists} list${if (l.lists == 1) "" else "s"}"
        return read + (l.stopped?.let { ". $it" } ?: "")
    }

    /** Debug builds: what the walk on screen says, for the emulator test. */
    private fun note(c: Compared) {
        if (!debug) return
        fun names(s: Standing) = org.json.JSONArray(c.of(s).map { "${it.kind.name} ${it.label}" })
        val o = org.json.JSONObject().put("run", c.run.id).put("build", c.run.version).put("then", c.then?.version ?: 0).put("words", c.words).put("asking", c.asking)
            .put("left", org.json.JSONArray(c.left)).put("focus", focused(c)?.id ?: "").put("shape", shown(c)?.key ?: "")
            .put("aside", org.json.JSONObject().apply { c.cleanButAside.forEach { (s, n) -> put(s.key, n) } })
        Standing.entries.forEach { o.put(it.name, names(it)) }
        runCatching { java.io.File(filesDir, "riscontro.json").writeText(o.put("report", report(c)).toString()) }
    }

    private fun lowerWords(shot: Shot): String = shot.lower?.let { l ->
        when {
            l.interrupted -> "; ${l.stopped?.lowercase() ?: "not read to the end"}"
            l.screens > 1 -> "; ${l.screens} screenfuls read"
            else -> ""
        }
    } ?: ""

    private fun forget() {
        plainSheet = Sheet.show(this, "Forget the walks", onClose = { plainSheet = null }, action = "Forget" to { s -> Runs.forget(this); chosen = null; opened = false; s.dismiss(); render() }) { s ->
            s.body.addView(text("Every walk and its pictures are deleted from the phone, so the next walk of each app has nothing to be held against. What you set aside is kept, and so is what Officina was handed.", 14f, Kit.MUTED))
        }
    }

    /**
     * Where the parts that must be in view ended up, for the shapes and windows tests: files/layout.json,
     * boxes in window coordinates, origin where the view starts, and the display's rotation.
     */
    private fun record(root: View, parts: Map<String, View?>, wide: Boolean) {
        val write = object : ViewTreeObserver.OnGlobalLayoutListener, Runnable {
            // Again once a sheet has finished rising: its rise moves it without a new layout
            // (and once more well after it: on a slow emulator the rise itself came after the first look, build 101)
            override fun run() { write(); if (!twice) { twice = true; root.postDelayed(this, 2500) } }
            private var twice = false
            override fun onGlobalLayout() {
                // A layout that has been drawn over stops recording (the window's observer outlives it)
                if (!root.isAttachedToWindow) { content.viewTreeObserver.removeOnGlobalLayoutListener(this); return }
                root.removeCallbacks(this); twice = false; root.postDelayed(this, 900)
                write()
            }
            fun write() {
                if (root.height <= 0 || !root.isAttachedToWindow) return
                fun box(v: View): String { val p = IntArray(2); v.getLocationInWindow(p); return "[${p[0]}, ${p[1]}, ${p[0] + v.width}, ${p[1] + v.height}]" }
                val inset = root.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())
                val o = IntArray(2).also { root.getLocationInWindow(it) }
                val boxes = parts.entries.filter { it.value != null && it.value!!.height > 0 && it.value!!.isAttachedToWindow }
                    .joinToString(", ") { "\"${it.key}\": ${box(it.value!!)}" }
                val json = "{\"wide\": $wide, \"rotation\": ${display?.rotation ?: 0}, \"origin\": [${o[0]}, ${o[1]}], \"view\": [${root.width}, ${root.height}], " +
                    "\"insets\": [${inset?.left ?: 0}, ${inset?.top ?: 0}, ${inset?.right ?: 0}, ${inset?.bottom ?: 0}], \"chosen\": ${chosen ?: -1}, \"parts\": {$boxes}}"
                runCatching { java.io.File(filesDir, "layout.json").writeText(json) }
            }
        }
        root.viewTreeObserver.addOnGlobalLayoutListener(write)
    }
}

/** How it works (30 Nov 2026): a folded card of plain notes, near the top of the page. */
fun android.content.Context.howItWorks(sub: String, notes: List<Pair<String, String>>): android.view.View =
    com.cerniera.kit.Fold(this, "How it works", sub).apply {
        val ctx = this@howItWorks
        notes.forEachIndexed { i, (name, words) ->
            body.addView(ctx.text(name, 15f, Kit.INK, 500), android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.px(if (i == 0) 2 else 14) })
            body.addView(ctx.text(words, 13.5f, Kit.MUTED, 400), android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.px(3) })
        }
    }
