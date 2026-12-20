package com.cerniera.collaudo

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.LruCache
import android.view.MotionEvent
import android.view.View
import com.cerniera.kit.Kit
import com.cerniera.kit.px
import com.cerniera.kit.withAlpha
import java.io.File

/**
 * One frame of a walk: the picture, with each fault outlined where it sits, in the colour of where it
 * stands against the walk before ([tint]). The view in focus is ringed in ivory in every frame where
 * it appears, so one fault can be followed through all five shapes, and from build to build (Membrane).
 * Sized to the width it is given, at the picture's own proportions, no taller than [maxH].
 */
class FrameView(c: Context, private val dir: File, val shot: Shot?, private val maxH: Int, private val outlines: Boolean = true,
                /** The screenful shown: 0 at rest, else one lower down a list (Fino in fondo). */
                val page: Int = 0,
                /** A shape that wasn't walked keeps the proportions of this one, its pair in the other walk. */
                private val like: Shot? = null,
                private val shape: Shape? = shot?.shape,
                private val tint: (Finding) -> Int = { if (it.kind.serious) Kit.ROSSO else Kit.CHAMPAGNE }) : View(c) {
    var focus: String? = null
        set(v) { field = v; invalidate() }
    var chosen = false
        set(v) { field = v; invalidate() }
    var onTapFinding: ((Finding) -> Unit)? = null
    /** How far the ring has closed on the view in focus: it lands from a little outside (1 is landed). */
    private var landed = 1f

    /** The ring closes on the view in focus, in every frame showing it at once. */
    fun land() {
        landed = 0f
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Kit.GLIDE; interpolator = Kit.ease
            addUpdateListener { landed = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private val bmp: Bitmap? = shot?.picture(page)?.let { load(File(dir, it), maxH) }
    private val findings: List<Finding> = shot?.findings(page).orEmpty()
    private val places: Map<String, Box> = shot?.places(page).orEmpty()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val frame = RectF()

    init {
        contentDescription = shot?.let { "${it.shape.title}${if (page > 0) ", screenful ${page + 1}" else ""}: " + if (it.findings.isEmpty()) "nothing found" else "${it.findings.size} found" } ?: "${shape?.title ?: "This shape"}: not walked"
    }

    private fun ratio(): Float = (shot ?: like)?.let { it.screenH.toFloat() / it.screenW.coerceAtLeast(1) } ?: when (shape) {
        // Never walked in either build: the Fold 8 Ultra's own proportions
        Shape.COVER_TURNED -> 0.43f; Shape.MAIN_UP, Shape.HALF -> 1.04f; Shape.MAIN_TURNED -> 0.96f; else -> 2.33f
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        var h = (w * ratio()).toInt()
        var ww = w
        if (h > maxH) { h = maxH; ww = (maxH / ratio()).toInt() }
        if (MeasureSpec.getMode(widthSpec) != MeasureSpec.EXACTLY) setMeasuredDimension(ww, h) else setMeasuredDimension(w, h)
    }

    /** Where the screen is drawn inside the view, centred. */
    private fun place() {
        val r = ratio()
        var fw = width.toFloat(); var fh = fw * r
        if (fh > height) { fh = height.toFloat(); fw = fh / r }
        frame.set((width - fw) / 2f, (height - fh) / 2f, (width + fw) / 2f, (height + fh) / 2f)
    }

    override fun onDraw(c: Canvas) {
        place()
        val radius = context.px(if (frame.width() > context.px(200)) 18 else 10).toFloat()
        clip.reset(); clip.addRoundRect(frame, radius, radius, Path.Direction.CW)
        c.save(); c.clipPath(clip)
        paint.style = Paint.Style.FILL; paint.color = Film.UNEXPOSED
        c.drawRect(frame, paint)
        bmp?.let { c.drawBitmap(it, null, frame, Paint(Paint.FILTER_BITMAP_FLAG)) }
        val s = shot
        if (s != null && outlines) {
            val k = frame.width() / s.screenW.coerceAtLeast(1)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = context.px(if (frame.width() > context.px(200)) 2 else 1).toFloat().coerceAtLeast(1f)
            for (f in findings) {
                paint.color = tint(f)
                c.drawRect(frame.left + f.box.l * k, frame.top + f.box.t * k, frame.left + f.box.r * k, frame.top + f.box.b * k, paint)
            }
            focus?.let { key ->
                places[key]?.let { b ->
                    val line = paint.strokeWidth * 2f
                    val pad = context.px(3) + context.px(22) * (1f - landed)
                    // Ivory on a dark edge, so the ring shows on a light app as on a dark one
                    for ((color, width) in listOf(withAlpha(0x140F0B, 0.85f * landed) to line * 2f, withAlpha(Kit.Fixed.IVORY, landed) to line)) {
                        paint.color = color; paint.strokeWidth = width
                        c.drawRoundRect(frame.left + b.l * k - pad, frame.top + b.t * k - pad, frame.left + b.r * k + pad, frame.top + b.b * k + pad, pad, pad, paint)
                    }
                }
            }
        }
        if (s == null || bmp == null) {
            paint.style = Paint.Style.FILL; paint.color = withAlpha(Kit.Fixed.CHAMPAGNE, 0.6f); paint.typeface = Kit.sans(context, 450)
            paint.textAlign = Paint.Align.CENTER; paint.textSize = minOf(context.px(11).toFloat(), frame.width() / 6f)
            c.drawText(if (s == null) "Not walked" else "No picture", frame.centerX(), frame.centerY(), paint)
        }
        c.restore()
        // The frame in view carries a champagne edge
        paint.style = Paint.Style.STROKE; paint.strokeWidth = context.px(1).toFloat()
        paint.color = if (chosen) Kit.CHAMPAGNE else Kit.HAIRLINE
        c.drawRoundRect(frame, radius, radius, paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val s = shot
        val tap = onTapFinding
        if (s == null || tap == null || !outlines) return super.onTouchEvent(e)
        if (e.action == MotionEvent.ACTION_DOWN) return true
        if (e.action != MotionEvent.ACTION_UP) return true
        place()
        val k = frame.width() / s.screenW.coerceAtLeast(1)
        val x = (e.x - frame.left) / k; val y = (e.y - frame.top) / k
        val slop = context.px(12) / k
        // The smallest fault under the finger
        findings.filter { x >= it.box.l - slop && x <= it.box.r + slop && y >= it.box.t - slop && y <= it.box.b + slop }
            .minByOrNull { it.box.area }?.let { tap(it); performClick() }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    companion object {
        private val cache = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap) = value.byteCount
        }

        /** The picture at about the size it is shown, kept for the next draw. */
        fun load(f: File, maxH: Int): Bitmap? {
            val key = "${f.path}@${maxH / 64}"
            cache.get(key)?.let { return it }
            if (!f.exists()) return null
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, o)
            var sample = 1
            while (o.outHeight / (sample * 2) >= maxH) sample *= 2
            return runCatching { BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) }.getOrNull()?.also { cache.put(key, it) }
        }
    }
}
