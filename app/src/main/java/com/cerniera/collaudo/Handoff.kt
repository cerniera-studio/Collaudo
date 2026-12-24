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
 *
 * Riscontro (20 Dec 2026): a shape clean but for what was set aside is sent apart from the plainly
 * clean ones, with how many, and so is what changed since the last build. Setting a finding aside (or
 * bringing it back) hands the app's newest walk over again.
 */
object Handoff {
    const val OFFICINA = "com.cerniera.officina"
    const val ACTION = "com.cerniera.officina.COLLAUDO"

    fun enabled(c: Context) = c.getSharedPreferences("collaudo", Context.MODE_PRIVATE).getBoolean("handoff", true)
    fun setEnabled(c: Context, on: Boolean) = c.getSharedPreferences("collaudo", Context.MODE_PRIVATE).edit().putBoolean("handoff", on).apply()

    fun send(c: Context, run: Run) {
        // The home screens hold several apps' widgets, so they belong on no one app's bench
        if (Build.VERSION.SDK_INT < 34 || !enabled(c) || run.home) return
        val held = Riscontro.compare(run, Runs.all(c), Judgements.all(c))
        val aside = held.cleanButAside.entries.toList()
        val i = Intent(ACTION).setClassName(OFFICINA, "$OFFICINA.CollaudoResult")
            .putExtra("package", run.pkg)
            .putExtra("version", run.version)
            .putExtra("at", run.id)
            .putExtra("walked", run.shots.filter { it.picture != null }.map { it.shape.key }.toTypedArray())
            .putExtra("clean", run.clean.map { it.key }.toTypedArray())
            .putExtra("aside", aside.map { it.key.key }.toTypedArray())
            .putExtra("asideCounts", aside.map { it.value }.toIntArray())
            .putExtra("change", held.since?.let { held.words + ", " + it } ?: "")
            .putExtra("faults", held.asking)
        val options = BroadcastOptions.makeBasic().apply { setShareIdentityEnabled(true) }
        runCatching { c.sendBroadcast(i, null, options.toBundle()) }
    }

    /** The app's newest walk again, after a judgement changed what counts as clean. */
    fun again(c: Context, pkg: String) { Runs.all(c).firstOrNull { it.pkg == pkg }?.let { send(c, it) } }
}
