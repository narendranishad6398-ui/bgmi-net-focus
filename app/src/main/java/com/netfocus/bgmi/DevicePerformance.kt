package com.netfocus.bgmi

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.view.Display
import kotlin.math.roundToInt

data class DisplaySnapshot(
    val currentHz: Int,
    val maxHz: Int,
    val supportedHz: List<Int>,
    val supports120Hz: Boolean,
    val supports90Hz: Boolean
)

data class DeviceHealthSnapshot(
    val display: DisplaySnapshot,
    val batteryPercent: Int,
    val batteryTempC: Float,
    val isCharging: Boolean,
    val availRamGb: Float,
    val totalRamGb: Float,
    val freeStorageGb: Float,
    val warnings: List<String>
)

object DevicePerformance {

    fun captureHealth(activity: Activity): DeviceHealthSnapshot {
        val display = captureDisplayInfo(activity)

        // Sticky battery broadcast (no permission required)
        val batteryIntent = try {
            activity.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Exception) {
            null
        }
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val batteryTempC = tempTenths / 10f
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        // Memory info
        val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val availRamGb = memInfo.availMem / (1024f * 1024f * 1024f)
        val totalRamGb = memInfo.totalMem / (1024f * 1024f * 1024f)

        // Storage headroom
        val freeStorageGb = try {
            val stat = StatFs(Environment.getDataDirectory().path)
            stat.availableBytes / (1024f * 1024f * 1024f)
        } catch (_: Exception) {
            0f
        }

        val warnings = mutableListOf<String>()
        if (display.supports120Hz && display.currentHz < 110) {
            warnings.add("Display supports 120 Hz, currently at ${display.currentHz} Hz. Switch to High Refresh Rate in Display Settings.")
        } else if (!display.supports120Hz && display.maxHz > 0) {
            warnings.add("Hardware screen max is ${display.maxHz} Hz. Smooth FPS above hardware Hz is limited by the display panel.")
        }
        if (batteryTempC >= 41.0f) {
            warnings.add("Device is warm (${batteryTempC}°C) — thermal throttling can drop FPS sharply.")
        }
        if (isCharging) {
            warnings.add("Charging while gaming increases heat and can drop FPS from 120 to 60.")
        }
        if (availRamGb > 0f && availRamGb < 1.2f) {
            warnings.add(String.format(java.util.Locale.US, "Low free RAM (%.1f GB) — close heavy background apps before launching.", availRamGb))
        }
        if (freeStorageGb > 0f && freeStorageGb < 4.0f) {
            warnings.add(String.format(java.util.Locale.US, "Low storage (%.1f GB free) — keep 5+ GB free for smooth shaders.", freeStorageGb))
        }

        return DeviceHealthSnapshot(
            display = display,
            batteryPercent = batteryPct,
            batteryTempC = batteryTempC,
            isCharging = isCharging,
            availRamGb = availRamGb,
            totalRamGb = totalRamGb,
            freeStorageGb = freeStorageGb,
            warnings = warnings
        )
    }

    private fun captureDisplayInfo(activity: Activity): DisplaySnapshot {
        val display: Display? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay
        }

        val activeMode = display?.mode
        val currentHz = activeMode?.refreshRate?.roundToInt() ?: 60
        val hzSet = sortedSetOf<Int>()
        hzSet.add(currentHz)
        display?.supportedModes?.forEach { mode ->
            val hz = mode.refreshRate.roundToInt()
            if (hz > 0) hzSet.add(hz)
        }
        val list = hzSet.toList()
        val maxHz = list.maxOrNull() ?: currentHz
        return DisplaySnapshot(
            currentHz = currentHz,
            maxHz = maxHz,
            supportedHz = list,
            supports120Hz = maxHz >= 115,
            supports90Hz = maxHz >= 85
        )
    }
}
