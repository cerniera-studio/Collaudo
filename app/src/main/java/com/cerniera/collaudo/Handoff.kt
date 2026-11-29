package com.cerniera.collaudo

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Hands each walk of a Cerniera app to Officina, which shows it on the app's bench and ticks the
 * matching lines of its "Shapes" checklist. An explicit broadcast with Collaudo's identity shared
 * (Android 14+), so Officina can check it came from Collaudo: every app has its own signing key, so a
 * signature permission can't be used. Nothing leaves the phone.
 */
object Handoff {
    const val OFFICINA = "com.cerniera.officina"
    const val ACTION = "com.cerniera.officina.COLLAUDO"

    fun enabled(c: Context) = c.getSharedPreferences("collaudo", Context.MODE_PRIVATE).getBoolean("handoff", true)
    fun setEnabled(c: Context, on: Boolean) = c.getSharedPreferences("collaudo", Context.MODE_PRIVATE).edit().putBoolean("handoff", on).apply()

    fun send(c: Context, run: Run) {
        if (Build.VERSION.SDK_INT < 34 || !enabled(c)) return
        val i = Intent(ACTION).setClassName(OFFICINA, "$OFFICINA.CollaudoResult")
            .putExtra("package", run.pkg)
            .putExtra("version", run.version)
            .putExtra("at", run.id)
            .putExtra("walked", run.shots.filter { it.picture != null }.map { it.shape.key }.toTypedArray())
            .putExtra("clean", run.clean.map { it.key }.toTypedArray())
            .putExtra("faults", run.faults)
        val options = BroadcastOptions.makeBasic().apply { setShareIdentityEnabled(true) }
        runCatching { c.sendBroadcast(i, null, options.toBundle()) }
    }
}
