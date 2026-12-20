package com.cerniera.collaudo

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.cerniera.kit.Kit
import com.cerniera.kit.px
import com.cerniera.kit.text
import com.cerniera.kit.withAlpha

/**
 * A length of film: the two walks' frames sit on one strip, spliced where one build ends and the next
 * begins (at the crease, on the main screen). Drawn to 35 mm proportions: perforations 2.8 mm across
 * by 2 mm along, every 4.75 mm, cut through to the page behind. The build numbers are its edge print.
 * Film is dark in either light, so what is printed on it uses the Kit's fixed colours.
 */
@SuppressLint("ViewConstructor")
class Film(c: Context, private val down: Boolean = false, private val spliced: Boolean = false) : LinearLayout(c) {
    companion object {
        private const val BASE = 0xFF1B1410.toInt()
        private const val BASE_EDGE = 0xFF2A1F18.toInt()
        /** A frame never exposed: a shade off the film itself. */
        const val UNEXPOSED = 0xFF32261D.toInt()
        private const val ACROSS = 7f
        private const val ALONG = 5f
        private const val PITCH = 12f
        private const val INSET = 4f
        /** What the perforations take from each edge, in dp. */
        const val REBATE = 15
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    init {
        orientation = if (down) VERTICAL else HORIZONTAL
        setWillNotDraw(false)
        val e = c.px(REBATE)
        if (down) setPadding(e, 0, e, 0) else setPadding(0, e, 0, e)
    }

    /** A frame on the strip with its edge print above it. */
    fun cell(print: String, frame: View, weight: Float = 0f): LinearLayout = LinearLayout(context).apply {
        orientation = VERTICAL; gravity = Gravity.CENTER
        addView(context.text(print.uppercase(), 10.5f, Kit.Fixed.CHAMPAGNE, 500).apply { letterSpacing = 0.16f; setPadding(0, context.px(2), 0, context.px(6)) }, LayoutParams(-2, -2))
        addView(frame, LayoutParams(-2, -2))
    }.also {
        addView(it, when {
            weight <= 0f -> LayoutParams(-1, -2)
            down -> LayoutParams(-1, 0, weight)
            else -> LayoutParams(0, -2, weight)
        })
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        // A faint sheen across the strip, as film has where it bows
        p.shader = if (down) LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(BASE_EDGE, BASE, BASE_EDGE), null, Shader.TileMode.CLAMP)
            else LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(BASE_EDGE, BASE, BASE_EDGE), null, Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val w = width.toFloat(); val h = height.toFloat()
        p.style = Paint.Style.FILL; p.alpha = 255
        c.drawRect(0f, 0f, w, h, p)
        val sheen = p.shader; p.shader = null
        val long = if (down) h else w; val wide = if (down) w else h
        // Perforations centred along the strip, so both ends are cut alike
        val n = (long / (PITCH * d)).toInt()
        var at = (long - n * PITCH * d) / 2f + (PITCH - ALONG) * d / 2f
        repeat(n) {
            for (edge in floatArrayOf(INSET * d, wide - (INSET + ACROSS) * d)) {
                if (down) r.set(edge, at, edge + ACROSS * d, at + ALONG * d) else r.set(at, edge, at + ALONG * d, edge + ACROSS * d)
                p.color = Kit.GROUND
                c.drawRoundRect(r, 1.4f * d, 1.4f * d, p)
                // The cut's lit lip
                p.style = Paint.Style.STROKE; p.strokeWidth = 0.6f * d; p.color = withAlpha(Kit.Fixed.CHAMPAGNE, 0.22f)
                c.drawRoundRect(r, 1.4f * d, 1.4f * d, p)
                p.style = Paint.Style.FILL
            }
            at += PITCH * d
        }
        if (spliced) {
            // The splice: one build's film butted to the next
            p.color = Kit.GROUND
            if (down) c.drawRect(0f, h / 2f - 0.75f * d, w, h / 2f + 0.75f * d, p) else c.drawRect(w / 2f - 0.75f * d, 0f, w / 2f + 0.75f * d, h, p)
        }
        p.shader = sheen
    }
}
