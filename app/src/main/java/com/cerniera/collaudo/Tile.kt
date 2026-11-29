package com.cerniera.collaudo

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile as QsTile
import android.service.quicksettings.TileService

/**
 * The quick tile: with any app in front, pull down the shade and tap it to walk that app. Tapped
 * during a walk, it finishes the walk. With the service off, it opens Collaudo to switch it on.
 */
class Tile : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val t = qsTile ?: return
        val p = Probe.live
        t.state = if (p?.walking == true) QsTile.STATE_ACTIVE else QsTile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = when {
            p == null -> "Service off"
            p.walking -> "Hold the pill to finish"
            else -> "Walk the app in front"
        }
        t.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val p = Probe.live
        if (p == null) { open(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return }
        if (p.walking) { p.end(save = true); onStartListening(); return }
        val pkg = p.frontApp()
        val launch = pkg?.let { packageManager.getLaunchIntentForPackage(it) }
        if (pkg == null || launch == null) { open(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return }
        p.begin(pkg)
        // Back to the app, with the shade closed
        open(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun open(i: Intent) {
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else startActivityAndCollapse(i)
    }
}
