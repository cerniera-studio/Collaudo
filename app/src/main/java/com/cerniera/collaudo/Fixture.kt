package com.cerniera.collaudo

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.cerniera.kit.Kit
import com.cerniera.kit.px
import com.cerniera.kit.rounded
import com.cerniera.kit.text

/**
 * The emulator's test page (debug builds only, opened by MainActivity's `--es walk fixture`): one of
 * each fault Collaudo looks for, and one clean button, so the walk can be proved to find them all.
 *
 * Its second edition is the next build, for Riscontro: the tiny target is put right, a new small one
 * (Reset) appears, and the long words are reworded in the same place, which must not read as new.
 */
class Fixture : Activity() {
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Kit.follow(this)
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val root = FrameLayout(this).apply { setBackgroundColor(Kit.GROUND) }
        fun button(words: String) = text(words, 15f, Kit.INK, 500).apply {
            gravity = Gravity.CENTER
            background = rounded(Kit.RAISED, px(14).toFloat())
            isClickable = true
            setOnClickListener {}
        }
        fun at(v: View, x: Int, y: Int, w: Int, h: Int, g: Int = Gravity.TOP or Gravity.START) =
            root.addView(v, FrameLayout.LayoutParams(px(w), px(h), g).apply { leftMargin = px(x); topMargin = px(y) })

        // Under the status bar: drawn edge to edge with no inset
        at(button("Under the bar").apply { tag = "bar" }, 24, 0, 200, 40)
        val second = intent.getIntExtra("edition", 1) == 2
        // Too small to tap, and in the second edition put right
        val tiny = if (second) 48 else 24
        at(View(this).apply { background = rounded(Kit.CHAMPAGNE, px(12).toFloat()); isClickable = true; contentDescription = "Tiny"; setOnClickListener {} }, 40, 140, tiny, tiny)
        if (second) at(button("Reset"), 130, 144, 100, 36)
        // Half off the right edge: laid out 220 dp wide, about 110 shows
        root.addView(button("Half off the edge"), FrameLayout.LayoutParams(px(220), px(56), Gravity.TOP or Gravity.END).apply { topMargin = px(200); rightMargin = -px(110) })
        // Words in a box too short for them
        at(TextView(this).apply {
            text = (if (second) "Reworded, they still run on" else "These words run on") + " well past the two lines the box has room for, so the last of them can never be seen, " +
                "whichever way round the phone is held and however wide the window grows."
            textSize = 15f; setTextColor(Kit.INK)
        }, 24, 280, 300, 44)
        // Two buttons on top of each other
        at(button("First"), 24, 360, 160, 56)
        at(button("Second"), 90, 380, 160, 56)
        // And one that is fine
        at(button("Fine"), 24, 480, 200, 56)
        setContentView(root)
    }
}
