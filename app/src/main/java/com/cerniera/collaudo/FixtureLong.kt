package com.cerniera.collaudo

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.cerniera.kit.Kit
import com.cerniera.kit.px
import com.cerniera.kit.rounded
import com.cerniera.kit.text
import java.io.File

/**
 * The emulator's test page for Fino in fondo (debug builds only, opened by MainActivity's
 * `--es walk fixture-long`): a long list of clean rows, with two faults far below the first
 * screenful in every shape (words in a box too short for them, and a tap target too small at the
 * very end). At rest nothing is wrong; read to the end, both must be found, no clean row flagged,
 * and the list must be back at the top afterwards (files/fixture-scroll.txt).
 *
 * With `--ez hiccup true` it also hesitates as it scrolls, for Singhiozzo to catch: about one frame in
 * ten held up for a tenth of a second.
 */
class FixtureLong : Activity() {
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        Kit.follow(this)
        window.statusBarColor = Kit.GROUND
        window.navigationBarColor = Kit.GROUND
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(24), px(16), px(24), px(40)) }
        fun row(words: String) = text(words, 15f, Kit.INK, 500).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(16), 0, px(16), 0)
            background = rounded(Kit.RAISED, px(14).toFloat())
            isClickable = true
            setOnClickListener {}
        }
        for (i in 1..30) {
            list.addView(row("Row $i"), LinearLayout.LayoutParams(-1, px(56)).apply { topMargin = px(8) })
            // Far down: words in a box too short for them
            if (i == 24) list.addView(TextView(this).apply {
                text = "Deep down, these words run on well past the two lines the box has room for, so the last of them can never be seen, " +
                    "whichever way round the phone is held and however wide the window grows."
                textSize = 15f; setTextColor(Kit.INK)
            }, LinearLayout.LayoutParams(px(300), px(44)).apply { topMargin = px(12) })
        }
        // At the very end: a tap target too small
        list.addView(View(this).apply {
            background = rounded(Kit.CHAMPAGNE, px(12).toFloat()); isClickable = true; contentDescription = "Tiny at the end"; setOnClickListener {}
        }, LinearLayout.LayoutParams(px(24), px(24)).apply { topMargin = px(16) })

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Kit.GROUND)
            addView(list)
            val hiccup = intent.getBooleanExtra("hiccup", false); var steps = 0
            // Where the list stands, for the test: it must be back at the top when the walk ends
            setOnScrollChangeListener { _, _, y, _, _ -> if (hiccup && ++steps % 10 == 0) Thread.sleep(100); runCatching { File(filesDir, "fixture-scroll.txt").writeText(y.toString()) } }
        }
        // Kept off the bars by the frame around the list (the list itself has no padding to clip at)
        val root = FrameLayout(this).apply {
            setBackgroundColor(Kit.GROUND)
            addView(scroll, FrameLayout.LayoutParams(-1, -1))
            setOnApplyWindowInsetsListener { v, i ->
                val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, b.bottom); WindowInsets.CONSUMED
            }
        }
        setContentView(root)
    }
}
