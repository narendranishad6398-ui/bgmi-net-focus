package com.netfocus.bgmi

import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class FocusTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileState()
    }

    override fun onClick() {
        super.onClick()
        if (FocusState.isActive) {
            BgmiFocusVpnService.stop(this)
            syncTileState()
            return
        }

        val needsVpnConsent = FocusPrefs.isFirewallEnabled(this) && VpnService.prepare(this) != null
        if (needsVpnConsent) {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(MainActivity.EXTRA_AUTO_START_FOCUS, true)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this,
                    201,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } else {
            BgmiFocusVpnService.start(this)
            syncTileState()
        }
    }

    private fun syncTileState() {
        val tile = qsTile ?: return
        if (FocusState.isActive) {
            tile.state = Tile.STATE_ACTIVE
            tile.label = getString(R.string.tile_label_active)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val ping = if (FocusState.currentPingMs >= 0) "${FocusState.currentPingMs} ms" else "Active"
                tile.subtitle = ping
            }
        } else {
            tile.state = Tile.STATE_INACTIVE
            tile.label = getString(R.string.tile_label)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = "Standby"
            }
        }
        tile.updateTile()
    }
}
