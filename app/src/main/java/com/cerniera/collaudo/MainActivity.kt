package com.cerniera.collaudo

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.cerniera.kit.Card
import com.cerniera.kit.Crash
import com.cerniera.kit.Fit
import com.cerniera.kit.Fold
import com.cerniera.kit.Kit
import com.cerniera.kit.Row
import com.cerniera.kit.Screen
import com.cerniera.kit.Sheet
import com.cerniera.kit.Toggle
import com.cerniera.kit.Tier
import com.cerniera.kit.endValue
import com.cerniera.kit.eyebrow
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
 * apps and walks on the left, the chosen walk's contact sheet and frame on the right.
 */
class MainActivity : Activity() {
    companion object {
        const val OPEN_RUN = "com.cerniera.collaudo.OPEN_RUN"

        /** Apps Mechack has retired: never offered. */
        private val RETIRED = setOf("ferro", "giano", "curva", "ribalta", "finestra", "settimana", "trafila")
        private val FAMILY = listOf("com.cerniera.", "com.fergusonconsultancy.")
        private val DAY = SimpleDateFormat("d MMM, HH:mm", Locale.UK)

        val NOTES = listOf(
            "One strip of film" to "The five shapes are one strip of film. Choose a fault and the same view is ringed in every other frame where it appears, so one bug reads as one bug, not five.",
            "While it walks" to "During a walk the screen holds only the app's name, one instruction and a line of five steps, low on the glass. It steps out of every picture. The findings wait until the walk ends.",
            "The numbers" to "Each frame shows only its outlines. Sizes, boxes and densities stay folded under The numbers until you open them.",
            "To the end" to "Once a shape is taken at rest, every list in it is scrolled to its end a screenful at a time, and each screenful is checked, so rows lower down are never missed. Hold still while the pill says so; the list goes back to the top before the next shape. A screenful with something new keeps its picture; choose its fault to see it. It can be switched off in the Workshop.",
            "What it checks" to "Cut off: a view past its window or the screen, drawn smaller than it was laid out, or text whose end isn't on screen. Under a bar: words or a tap target more than a third under a system bar. Too small to tap: under 48 dp, unless a larger tap target around it catches the near miss. Taps overlap: two tap targets sharing a quarter of the smaller.",
        )
    }

    private lateinit var content: FrameLayout
    private var runs: List<Run> = emptyList()
    private var chosen: Long? = null
    private var shape: Shape? = null
    private var focusKey: String? = null
    /** The screenful shown large: 0 at rest, else one lower down (Fino in fondo). */
    private var page = 0
    /** A walk opened by hand (or by its end): shown in a sheet when narrow. */
    private var opened = false
    private var sheet: Sheet? = null
    private var left: ScrollView? = null
    private var right: ScrollView? = null
    private var sheetScroll: View? = null
    /** Each sheet knows its generation, so closing an old one while a new one opens changes nothing. */
    private var sheetGen = 0
    /** Where the chosen walk is drawn (the sheet's body or the right pane), rebuilt alone on a tap. */
    private var resultsBox: LinearLayout? = null
    private var resultsH = 0
    private var shownRun: Run? = null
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
            focusKey = b.getString("focus")
            page = b.getInt("page")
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
        focusKey?.let { out.putString("focus", it) }
        out.putInt("page", page)
        out.putBoolean("opened", opened)
    }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); Kit.follow(this); render() }

    private fun take(i: Intent?) {
        i ?: return
        i.getLongExtra(OPEN_RUN, -1L).takeIf { it > 0 }?.let { chosen = it; shape = null; focusKey = null; page = 0; opened = true }
        if (!debug) return
        i.getStringExtra("open")?.let { if (it == "latest") { chosen = Runs.all(this).firstOrNull()?.id; opened = chosen != null } }
        i.getStringExtra("walk")?.let { what ->
            val p = Probe.live ?: return@let
            if (what == "fixture") { p.begin(packageName); startActivity(Intent(this, Fixture::class.java)) }
            else if (what == "fixture-long") { p.begin(packageName); startActivity(Intent(this, FixtureLong::class.java)) }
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
        val launch = packageManager.getLaunchIntentForPackage(pkg) ?: return
        sheet?.dismiss()
        p.begin(pkg)
        startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun askService() {
        Sheet.show(this, "Switch on the service", action = "Open" to { s ->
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
        sheetGen++; sheet?.dismiss(); sheet = null; sheetScroll = null; resultsBox = null; shownRun = null
        signature = state()
        window.statusBarColor = Kit.GROUND; window.navigationBarColor = Kit.GROUND
        content.removeAllViews()
        runs = Runs.all(this)
        if (chosen != null && runs.none { it.id == chosen }) { chosen = null; opened = false }
        val wide = Fit.twoPanes(this)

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

        screen.section("Walk an app", Tier.APP)
        val apps = Card(this)
        val list = candidates()
        if (list.isEmpty()) apps.row(Row(this, "No Cerniera apps found", "Install one from Officina"))
        list.forEach { a ->
            val last = runs.firstOrNull { it.pkg == a.pkg }
            val sub = "Build ${a.version}" + (last?.let { "\nLast walk: build ${it.version}, " + verdict(it).lowercase() } ?: "")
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
            val lamp = endValue(if (r.faults == 0) "Clean" else "${r.faults}", if (r.faults == 0) Kit.GOOD else Kit.ROSSO)
            walks.row(Row(this, "${r.title} · build ${r.version}", "${r.shots.size} of 5 shapes · ${DAY.format(Date(r.id))}", lamp) { choose(r.id) })
        }
        screen.add(walks)

        screen.section("Workshop", Tier.APP)
        screen.add(Card(this).apply {
            row(Row(this@MainActivity, "Hand results to Officina", "Officina shows each walk on the app's bench and ticks the matching shape checks",
                Toggle(this@MainActivity, Handoff.enabled(this@MainActivity)) { Handoff.setEnabled(this@MainActivity, it) }))
            row(Row(this@MainActivity, "Read every list to the end", "In each shape, scrolls every list a screenful at a time and checks each one, not only what shows at rest",
                Toggle(this@MainActivity, toTheEnd(this@MainActivity)) { setToTheEnd(this@MainActivity, it) }))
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
            if (run != null) { results(run, pane, resultsH); resultsBox = pane; shownRun = run }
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
    }

    private fun choose(id: Long) {
        chosen = id; shape = null; focusKey = null; page = 0; opened = true
        val run = runs.firstOrNull { it.id == id } ?: return
        if (Fit.twoPanes(this)) { shownRun = run; refresh() } else showSheet(run)
    }

    /** Narrow: the walk rises in a sheet. */
    private fun showSheet(run: Run) {
        val gen = ++sheetGen
        sheet?.dismiss()
        resultsH = (resources.displayMetrics.heightPixels * 0.5f).toInt()
        sheet = Sheet.show(this, run.title, onClose = { if (gen == sheetGen) { sheet = null; sheetScroll = null; resultsBox = null; shownRun = null; opened = false } }) { s ->
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            results(run, box, resultsH, titled = false)
            s.body.addView(box)
            resultsBox = box; shownRun = run
            parts["results"] = box
            sheetScroll = s.body.parent as? View
        }
    }

    /** A tap inside the walk (a frame, a fault): only the walk is drawn again, so nothing else moves. */
    private fun refresh() {
        val box = resultsBox; val run = shownRun
        if (box == null || run == null) { render(); return }
        box.removeAllViews()
        results(run, box, resultsH, titled = sheet == null)
    }

    private fun verdict(r: Run): String = when {
        r.shots.isEmpty() -> "Nothing walked"
        r.faults == 0 -> "Clean in every shape walked"
        else -> "${r.faults} to look at in ${r.shots.count { it.findings.isNotEmpty() }} of ${r.shots.size} shapes"
    }

    /** One walk: its verdict, the five frames as a strip of film, the chosen frame large and what was found in it. */
    private fun results(run: Run, into: LinearLayout, frameH: Int, titled: Boolean = true) {
        val dir = Runs.dir(this, run.id)
        val pick = shape?.let { run.shot(it) } ?: run.shots.firstOrNull { it.findings.isNotEmpty() } ?: run.shots.firstOrNull()
        if (titled) into.addView(text(run.title, 34f, Kit.INK, displayFace = true))
        into.addView(text("Build ${run.version} · walked ${DAY.format(Date(run.id))}", 13.5f, Kit.MUTED).apply { setPadding(px(2), px(2), 0, 0) })
        into.addView(text(verdict(run), 15f, if (run.faults == 0) Kit.GOOD else Kit.ROSSO, 500).apply { setPadding(px(2), px(10), 0, px(14)) })

        // The strip of film: every shape, walked or not
        val strip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        Shape.entries.forEach { s ->
            val shot = run.shot(s)
            val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            val thumb = FrameView(this, dir, shot, px(120)).apply {
                focus = focusKey; chosen = shot != null && shot === pick
                if (shot != null) setOnClickListener { shape = s; this@MainActivity.page = 0; refresh() }
            }
            cell.addView(thumb, LinearLayout.LayoutParams(px(if (s == Shape.COVER_UP) 56 else 92), -2))
            val n = shot?.findings?.size
            cell.addView(text(s.title.replace(", ", "\n"), 10.5f, if (shot === pick) Kit.INK else Kit.MUTED).apply { gravity = Gravity.CENTER; setPadding(0, px(6), 0, 0) })
            cell.addView(View(this).apply { background = rounded(when { n == null -> Kit.HAIRLINE; n == 0 -> Kit.GOOD; else -> Kit.ROSSO }, px(3).toFloat()) },
                LinearLayout.LayoutParams(px(6), px(6)).apply { topMargin = px(4) })
            strip.addView(cell, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(12) })
        }
        into.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip) })

        if (pick == null) return
        into.addView(eyebrow(pick.shape.title).apply { setPadding(px(4), px(22), 0, px(10)) })
        // Fino in fondo: a fault lower down shows the screenful it was found on
        val shown = if (pick.picture(page) != null || page == 0) page else 0
        val frame = FrameView(this, dir, pick, frameH, page = shown).apply {
            focus = focusKey
            onTapFinding = { f -> focusKey = if (focusKey == f.key) null else f.key; refresh() }
        }
        into.addView(frame, LinearLayout.LayoutParams(-1, -2))
        lowerLine(pick, shown)?.let { into.addView(text(it, 13f, if (pick.lower?.interrupted == true) Kit.WARN else Kit.MUTED).apply { setPadding(px(4), px(8), px(4), 0) }) }
        pick.note?.let { into.addView(text(it, 13f, Kit.WARN).apply { setPadding(px(4), px(8), px(4), 0) }) }

        val found = Card(this)
        if (pick.findings.isEmpty()) found.row(Row(this, "Nothing found", "Nothing cut off, under a bar or too small to tap"))
        pick.findings.forEach { f ->
            // Membrane: where else the same view is at fault
            val elsewhere = run.shots.filter { it !== pick && it.findings.any { o -> o.key == f.key && o.kind == f.kind } }.map { it.shape.title.lowercase() }
            val sub = f.detail + (if (f.page > 0) "\nLower down: screenful ${f.page + 1}" else "") + (if (elsewhere.isNotEmpty()) "\nAlso in: " + elsewhere.joinToString(", ") else "")
            val dot = View(this).apply { background = rounded(if (f.kind.serious) Kit.ROSSO else Kit.CHAMPAGNE, px(4).toFloat()) }
            val r = Row(this, "${f.kind.word} · ${f.label}", sub) {
                val off = focusKey == f.key
                focusKey = if (off) null else f.key; this@MainActivity.page = if (off) 0 else f.page; refresh()
            }
            if (f.key == focusKey) r.titleView.setTextColor(Kit.CHAMPAGNE)
            found.row(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(dot, LinearLayout.LayoutParams(px(8), px(8)).apply { marginStart = px(16) })
                addView(r, LinearLayout.LayoutParams(0, -2, 1f))
            })
        }
        into.addView(found, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(14) })

        if (run.missed.isNotEmpty()) into.addView(text("Not walked: " + run.missed.entries.joinToString("; ") { "${it.key.title.lowercase()} (${it.value.lowercase()})" },
            13f, Kit.MUTED).apply { setPadding(px(4), px(12), px(4), 0) })

        // Giulietta: the numbers stay folded away
        into.addView(Fold(this, "The numbers", "Boxes and sizes in dp").apply {
            val d = pick.density
            fun dp(px: Int) = (px / d + 0.5f).toInt()
            val lines = buildString {
                append("Screen ${dp(pick.screenW)} × ${dp(pick.screenH)} dp at ${"%.2f".format(Locale.UK, d)}× (${pick.screenW} × ${pick.screenH} px)\n")
                pick.lower?.let { append("Read ${it.screens} screenful${if (it.screens == 1) "" else "s"} in ${it.lists} list${if (it.lists == 1) "" else "s"}\n") }
                pick.findings.forEach { f -> append("\n${f.kind.word}: ${f.label}${if (f.page > 0) " (screenful ${f.page + 1})" else ""}\n  ${dp(f.box.l)}, ${dp(f.box.t)} to ${dp(f.box.r)}, ${dp(f.box.b)} dp · ${f.key}\n") }
            }
            body.addView(text(lines.trim(), 12.5f, Kit.MUTED).apply { setTextIsSelectable(true) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(14) })

        into.addView(primary("Walk again") { walk(run.pkg) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(18) })
        into.addView(primary("Share the report", filled = false) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report(run)), "Share the report"))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10) })
    }

    /** Plain words, to paste into a chat. */
    private fun report(r: Run) = buildString {
        append("${r.title}, build ${r.version}, walked on the Fold (Collaudo, ${DAY.format(Date(r.id))})\n")
        append(verdict(r)).append('\n')
        Shape.entries.forEach { s ->
            val shot = r.shot(s)
            append('\n').append(s.title).append(": ")
            when {
                shot == null -> append("not walked (${r.missed[s]?.lowercase() ?: "skipped"})\n")
                shot.findings.isEmpty() -> append("clean${shot.note?.let { " ($it)" } ?: ""}${lowerWords(shot)}\n")
                else -> {
                    append("${shot.findings.size} to look at${lowerWords(shot)}\n")
                    shot.findings.forEach { append("· ${it.kind.word}: ${it.label} (${it.detail}${if (it.page > 0) ", lower down" else ""})\n") }
                }
            }
        }
    }

    /** Under the large frame: which screenful it is, and how far down the shape was read. */
    private fun lowerLine(shot: Shot, shown: Int): String? {
        val l = shot.lower ?: return null
        val read = if (l.screens <= 1) "Every list fitted on screen" else "Read to the end: ${l.screens} screenfuls in ${l.lists} list${if (l.lists == 1) "" else "s"}"
        val where = if (shown > 0) "Screenful ${shown + 1}, lower down. " else ""
        return where + read + (l.stopped?.let { ". $it" } ?: "")
    }

    private fun lowerWords(shot: Shot): String = shot.lower?.let { l ->
        when {
            l.interrupted -> "; ${l.stopped?.lowercase() ?: "not read to the end"}"
            l.screens > 1 -> "; ${l.screens} screenfuls read"
            else -> ""
        }
    } ?: ""

    private fun forget() {
        Sheet.show(this, "Forget the walks", action = "Forget" to { s -> Runs.forget(this); chosen = null; opened = false; s.dismiss(); render() }) { s ->
            s.body.addView(text("Every walk and its pictures are deleted from the phone. What Officina was handed stays on its benches.", 14f, Kit.MUTED))
        }
    }

    /**
     * Where the parts that must be in view ended up, for the shapes and windows tests: files/layout.json,
     * boxes in window coordinates, origin where the view starts, and the display's rotation.
     */
    private fun record(root: View, parts: Map<String, View?>, wide: Boolean) {
        val write = object : ViewTreeObserver.OnGlobalLayoutListener, Runnable {
            // Again once a sheet has finished rising: its rise moves it without a new layout
            override fun run() = write()
            override fun onGlobalLayout() {
                // A layout that has been drawn over stops recording (the window's observer outlives it)
                if (!root.isAttachedToWindow) { content.viewTreeObserver.removeOnGlobalLayoutListener(this); return }
                root.removeCallbacks(this); root.postDelayed(this, 900)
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
