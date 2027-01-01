package com.cerniera.collaudo

import android.content.Context
import android.os.Bundle
import android.util.Log
import com.cerniera.kit.Singhiozzo as Wire

/** Singhiozzo is on unless switched off in Collaudo's Workshop. */
fun timeFrames(c: Context) = c.getSharedPreferences("collaudo", Context.MODE_PRIVATE).getBoolean("time-frames", true)
fun setTimeFrames(c: Context, on: Boolean) = c.getSharedPreferences("collaudo", Context.MODE_PRIVATE).edit().putBoolean("time-frames", on).apply()

/** Collaudo's end of the Kit's timer in the app under test. Every call waits for the app, so never on the main thread. */
class Metronome(private val c: Context, private val pkg: String) {
    private companion object { const val AHEAD_MS = 1000L }

    /** What the last turn was worked out from, for the trace. */
    @Volatile var heard = ""
        private set

    /** The app has the timer: it is on a Kit that carries it, and isn't Google Play's version. */
    val there: Boolean get() = runCatching { c.packageManager.resolveContentProvider(Wire.authority(pkg), 0) != null }.getOrDefault(false)

    /**
     * Held loosely (an unstable client): were the app to close while it answers, Android would otherwise close Collaudo
     * with it, as one that depends on it.
     */
    private fun ask(what: String, extras: Bundle? = null): Bundle? = runCatching {
        c.contentResolver.acquireUnstableContentProviderClient(Wire.authority(pkg))?.use { it.call(what, null, extras) }
    }.onFailure { Log.w("Collaudo", "Timing $pkg: $what", it) }.getOrNull()

    fun arm() { if (there) ask(Wire.ARM) }
    fun stop() { if (there) ask(Wire.STOP) }

    /** How long the app took to draw itself in a shape reached between these two times, in ms of uptime. */
    fun turn(from: Long, to: Long): Int? {
        if (from <= 0L) return null
        // The app can be told of a turn before Android's own rotation, which is what Collaudo watches, says so
        val b = ask(Wire.READ, Bundle().apply { putLong(Wire.FROM, (from - AHEAD_MS) * 1_000_000L); putLong(Wire.TO, to * 1_000_000L) }) ?: return null
        val told = b.getLongArray(Wire.CHANGES) ?: return null; val frames = b.getLongArray(Wire.FRAMES) ?: return null
        heard = "told ${told.size} times, ${frames.size / 3} frames in ${to - from + AHEAD_MS} ms"
        return Singhiozzo.turn(told, frames)
    }

    /** Every list in front glided once, or null when the app gave nothing or a glide was cut short. */
    fun glide(): List<Glide>? {
        val b = ask(Wire.GLIDE) ?: return null
        return (0 until b.getInt(Wire.COUNT)).map { i ->
            val g = b.getBundle("$i") ?: return null
            if (g.getBoolean(Wire.CUT)) return null
            val r = g.getIntArray(Wire.BOX) ?: return null
            Singhiozzo.judge(Box(r[0], r[1], r[2], r[3]), g.getBoolean(Wire.SIDEWAYS), g.getLongArray(Wire.FRAMES) ?: LongArray(0), g.getLongArray(Wire.WHERE) ?: LongArray(0), g.getFloat(Wire.HZ)) ?: return null
        }
    }
}
