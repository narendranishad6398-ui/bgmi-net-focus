package com.netfocus.bgmi

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class BgmiFocusApp : Application() {

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        FocusPrefs.ensureDefaults(this)
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_FOCUS_STATUS,
                getString(R.string.channel_focus_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.channel_focus_desc)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_FOCUS_STATUS = "bgmi_focus_status_channel"
    }
}
