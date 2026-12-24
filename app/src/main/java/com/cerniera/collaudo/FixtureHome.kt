package com.cerniera.collaudo

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RemoteViews
import com.cerniera.kit.Cornice
import com.cerniera.kit.CorniceRules
import com.cerniera.kit.FamilyRules
import com.cerniera.kit.Family
import com.cerniera.kit.Grammar
import com.cerniera.kit.Kit
import com.cerniera.kit.WidgetBudget
import com.cerniera.kit.px

/**
 * The emulator's stand-in for a launcher (debug builds only, `--es walk fixture-home`), for Cornice: home pages side
 * by side, each hosting real widgets through AppWidgetHost as a launcher does. The first page holds Collaudo's own
 * [FixtureWidget], with one of each fault, and beside it a clean one; the pages after it hold every family widget installed.
 * The shell must first allow it to host (`appwidget grantbind`).
 */
class FixtureHome : Activity() {
    private lateinit var host: AppWidgetHost
    private val hung = ArrayList<Pair<Int, AppWidgetProviderInfo>>()

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Kit.follow(this)
        host = AppWidgetHost(this, HOST)
        // Left from an earlier page: a launcher that forgot them would leave them placed for ever
        host.appWidgetIds.forEach { host.deleteAppWidgetId(it) }
        val m = AppWidgetManager.getInstance(this)
        @Suppress("DEPRECATION")
        val all = m.installedProviders.filter { FamilyRules.isFamily(it.provider.packageName) }.sortedBy { it.provider.packageName != packageName }
        for (info in all) for (n in 0 until if (info.provider.packageName == packageName) 2 else 1) {
            val id = host.allocateAppWidgetId()
            if (m.bindAppWidgetIdIfAllowed(id, info.provider)) hung += id to info else { Log.e("Collaudo", "not allowed to host ${info.provider}"); host.deleteAppWidgetId(id) }
        }
        // The second of Collaudo's own is the clean one
        hung.filter { it.second.provider.packageName == packageName }.getOrNull(1)?.let { FixtureWidget.clean(this, it.first) }
        lay()
    }

    companion object {
        private const val HOST = 7171
        fun forget(c: Context) { runCatching { AppWidgetHost(c, HOST).deleteHost() } }
    }

    override fun onStart() { super.onStart(); host.startListening() }
    override fun onStop() { super.onStop(); runCatching { host.stopListening() } }
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); Kit.follow(this); lay() }

    /** The room the pages were last laid for: a change that leaves it alone (the emulator sends many) leaves them where they are. */
    private var laid = 0 to 0
    private var page = 0

    /** Two widgets a page, one above the other, or side by side where the page is wide. */
    private fun lay() {
        val d = resources.displayMetrics
        if (laid == d.widthPixels to d.heightPixels) return
        laid = d.widthPixels to d.heightPixels
        Log.i("Collaudo", "test home laid for $laid")
        val pageW = d.widthPixels; val wide = d.widthPixels > d.heightPixels
        // Laid again (the main screen's taskbar comes and goes), it stays on the page it was on
        val pages = Pages(this) { page = it }.apply { setBackgroundColor(Kit.GROUND) }
        hung.chunked(2).forEach { two ->
            val sheet = LinearLayout(this).apply { orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL; setPadding(px(20), px(40), px(20), px(24)) }
            val w = if (wide) (pageW - px(56)) / 2 else pageW - px(40)
            val h = if (wide) minOf(px(220), d.heightPixels - px(110)) else px(200)
            two.forEach { (id, info) ->
                val v = host.createView(applicationContext, id, info).apply { setPadding(0, 0, 0, 0) }
                v.updateAppWidgetSize(Bundle(), listOf(SizeF(w / d.density, h / d.density)))
                sheet.addView(v, LinearLayout.LayoutParams(w, h).apply { if (wide) marginEnd = px(16) else bottomMargin = px(16) })
            }
            pages.addView(sheet, FrameLayout.LayoutParams(-1, -1))
        }
        pages.show(page.coerceIn(0, (pages.childCount - 1).coerceAtLeast(0)))
        setContentView(pages)
    }

    /** The home pages, one in view at a time, turned through accessibility as a launcher's are. */
    private class Pages(c: Context, private val turned: (Int) -> Unit) : FrameLayout(c) {
        private var at = 0
        fun show(n: Int) { at = n; turned(n); for (i in 0 until childCount) getChildAt(i).visibility = if (i == n) View.VISIBLE else View.INVISIBLE }
        override fun getAccessibilityClassName(): CharSequence = "com.cerniera.collaudo.ViewPager"
        override fun onInitializeAccessibilityNodeInfo(i: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(i)
            i.isScrollable = childCount > 1
            if (at < childCount - 1) i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
            if (at > 0) i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        }
        override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean {
            val to = when (action) { AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> at + 1; AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> at - 1; else -> return super.performAccessibilityAction(action, args) }
            if (to !in 0 until childCount) return false
            show(to); sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED)
            return true
        }
    }
}

/** The widget with one of each fault, drawn and handed over exactly as the family's are. */
class FixtureWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = ids.forEach { draw(c, it) }
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle) = draw(c, id)

    companion object {
        private fun prefs(c: Context) = c.getSharedPreferences("fixture-widget", Context.MODE_PRIVATE)
        fun clean(c: Context, id: Int) { prefs(c).edit().putInt("clean", id).commit(); draw(c, id) }

        fun draw(c: Context, id: Int) {
            val m = AppWidgetManager.getInstance(c)
            val clean = prefs(c).getInt("clean", -1) == id
            // Within Android's cap on a widget's pictures, as the family's are: a refusal is drawn again smaller
            WidgetBudget.send(c, m, id) { views(c, m, id, clean, c.resources.displayMetrics.density * Math.sqrt(WidgetBudget.scale(c).toDouble()).toFloat()) }
        }

        private fun views(c: Context, m: AppWidgetManager, id: Int, clean: Boolean, d: Float): RemoteViews {
            val views = LinkedHashMap<SizeF, RemoteViews>()
            for (s in Family.sizes(m, id)) {
                val b = Bitmap.createBitmap((s.width * d).toInt(), (s.height * d).toInt(), Bitmap.Config.ARGB_8888)
                val cv = Cornice.canvas(b).apply { scale(d, d); drawColor(Kit.Fixed.VISCONTI_GROUND) }
                val p = Grammar.primary(c, 1f, Kit.Fixed.IVORY)
                cv.drawText("Fine words", 16f, 30f, p)
                if (!clean) {
                    // One run of words over another
                    cv.drawText("Thursday", 16f, 66f, p)
                    cv.drawText("Showers", 40f, 70f, p)
                    // Off the right edge
                    cv.drawText("Running on", s.width - 40f, 100f, p)
                    // Broken inside a word, and ending early on a whole one
                    cv.drawText(Grammar.fit("Unquestionably", p, 70f), 16f, 130f, p)
                    cv.drawText(Grammar.wrap("Dinner at the harbour with everyone", p, 150f, 1).first(), 16f, 160f, p)
                }
                val rv = RemoteViews(c.packageName, R.layout.fixture_widget)
                rv.setImageViewBitmap(R.id.face, b)
                Cornice.hang(c, rv, id, s, "Test widget", Cornice.part("face", b, d, CorniceRules.Fit.CENTER))
                views[s] = rv
            }
            return if (views.size == 1) views.values.first() else RemoteViews(views)
        }
    }
}
