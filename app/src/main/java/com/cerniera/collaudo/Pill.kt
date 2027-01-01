package com.cerniera.collaudo

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import com.cerniera.kit.Kit
import com.cerniera.kit.px
import com.cerniera.kit.rounded
import com.cerniera.kit.text
import com.cerniera.kit.withAlpha

/**
 * The walk's only presence on screen (Concentrato): the app's name, one instruction and a line of
 * five steps, low on the glass, below the crease when the phone is half-folded on its side. It steps
 * out of every picture. Tap: take this shape again. Hold: finish the walk.
 */
class Pill(private val s: AccessibilityService, private val app: String, private val onTap: () -> Unit, private val onHold: () -> Unit,
           private val says: String = "Collaudo. Tap to take this shape again, hold to finish") {
    private val wm = s.getSystemService(WindowManager::class.java)
    private val name = s.text(app.uppercase(), 11f, Kit.CHAMPAGNE, 500).apply { letterSpacing = 0.2f }
    // Two lines at most, short of the edges on the upright cover
    private val ask = s.text("Bring $app to the front", 15f, Kit.INK, 400).apply { maxWidth = s.px(300) }
    private val steps = Steps(s)
    private val root = LinearLayout(s).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(s.px(20), s.px(12), s.px(20), s.px(14))
        addView(name)
        addView(ask, LinearLayout.LayoutParams(-2, -2).apply { topMargin = s.px(2) })
        addView(steps, LinearLayout.LayoutParams(s.px(200), s.px(3)).apply { topMargin = s.px(10) })
        setOnClickListener { onTap() }
        setOnLongClickListener { onHold(); true }
        contentDescription = says
    }
    private var added = false

    init { restyle() }

    fun restyle() {
        root.background = rounded(withAlpha(Kit.GROUND, 0.94f), s.px(22).toFloat(), Kit.HAIRLINE, s.px(1))
        name.setTextColor(Kit.CHAMPAGNE); ask.setTextColor(Kit.INK); steps.invalidate()
    }

    private fun params() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = s.px(88) }

    fun show() {
        if (!added) added = runCatching { wm.addView(root, params()) }.isSuccess
        root.visibility = View.VISIBLE
        root.animate().alpha(1f).setDuration(Kit.SETTLE).setInterpolator(Kit.ease).start()
    }

    /** Out of the picture at once: no fade to be caught half way. */
    fun hide() { root.animate().cancel(); root.alpha = 0f; root.visibility = View.INVISIBLE }

    fun remove() { if (added) runCatching { wm.removeView(root) }; added = false }

    /** [reading]: Fino in fondo is scrolling the shape's lists to their ends; the phone must stay as it is. [timing]: Singhiozzo, the same. */
    fun update(done: Set<Shape>, now: Shape, front: Boolean, missing: List<Shape>, reading: Boolean = false, timing: Boolean = false) {
        ask.text = when {
            timing -> "Hold still: timing its scroll"
            reading -> "Hold still: reading to the end"
            missing.isEmpty() -> "Done"
            !front -> "Bring $app to the front"
            now !in done -> "Hold still: ${now.title.lowercase()}"
            else -> missing.first().ask
        }
        steps.set(done.size, done.size + missing.size)
    }

    /** Cornice: a walk of the home screens says for itself what it is doing. */
    fun home(line: String, done: Int, left: Int) { if (ask.text.toString() != line) ask.text = line; steps.set(done, done + left) }

    /** The line of steps: walked shapes champagne, the rest a hairline. */
    private class Steps(c: Context) : View(c) {
        private var done = 0
        private var total = 5
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun set(d: Int, t: Int) { if (d != done || t != total) { done = d; total = t.coerceAtLeast(1); invalidate() } }

        override fun onDraw(c: Canvas) {
            val gap = context.px(4).toFloat()
            val w = (width - gap * (total - 1)) / total
            val r = height / 2f
            for (i in 0 until total) {
                paint.color = if (i < done) Kit.CHAMPAGNE else Kit.HAIRLINE
                val x = i * (w + gap)
                c.drawRoundRect(x, 0f, x + w, height.toFloat(), r, r, paint)
            }
        }
    }
}
