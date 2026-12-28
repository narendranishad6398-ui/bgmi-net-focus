package com.netfocus.bgmi

import android.os.Handler
import android.os.Looper
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.abs

data class NetworkSnapshot(
    val isConnected: Boolean = false,
    val transportLabel: String = "Checking...",
    val isWifi: Boolean = false,
    val wifiFrequencyMhz: Int = 0,
    val wifiLinkSpeedMbps: Int = 0,
    val signalDbm: Int = 0,
    val signalPercent: Int = 0,
    val downstreamMbps: Float = 0f,
    val dnsServers: List<String> = emptyList(),
    val isBatterySaverOn: Boolean = false,
    val isDataSaverOn: Boolean = false,
    val warnings: List<String> = emptyList()
)

object FocusState {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val pingLock = Any()
    private val pingWindow = ArrayDeque<Int>(32)
    private const val MAX_PING_SAMPLES = 30

    @Volatile
    var isActive: Boolean = false

    @Volatile
    var firewallRunning: Boolean = false

    @Volatile
    var wifiLockHeld: Boolean = false

    @Volatile
    var activeTargetPackage: String = FocusPrefs.DEFAULT_BGMI_PACKAGE

    @Volatile
    var sessionStartTimeMs: Long = 0L

    @Volatile
    var blockedPackets: Long = 0L

    @Volatile
    var blockedBytes: Long = 0L

    @Volatile
    var tcpRstSent: Long = 0L

    @Volatile
    var gameSessionRxBytes: Long = 0L

    @Volatile
    var gameSessionTxBytes: Long = 0L

    @Volatile
    var currentPingMs: Int = -1

    @Volatile
    var avgPingMs: Int = -1

    @Volatile
    var minPingMs: Int = -1

    @Volatile
    var maxPingMs: Int = -1

    @Volatile
    var jitterMs: Int = 0

    @Volatile
    var packetLossPct: Int = 0

    @Volatile
    var pingHistory: List<Int> = emptyList()

    @Volatile
    var lastError: String? = null

    @Volatile
    var networkSnapshot: NetworkSnapshot = NetworkSnapshot()

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun notifyChanged() {
        mainHandler.post {
            for (listener in listeners) {
                listener.invoke()
            }
        }
    }

    fun resetSessionCounters(targetPackage: String) {
        activeTargetPackage = targetPackage
        sessionStartTimeMs = System.currentTimeMillis()
        blockedPackets = 0L
        blockedBytes = 0L
        tcpRstSent = 0L
        gameSessionRxBytes = 0L
        gameSessionTxBytes = 0L
        lastError = null
        notifyChanged()
    }

    fun clearPingStats() {
        synchronized(pingLock) {
            pingWindow.clear()
            pingHistory = emptyList()
            currentPingMs = -1
            avgPingMs = -1
            minPingMs = -1
            maxPingMs = -1
            jitterMs = 0
            packetLossPct = 0
        }
        notifyChanged()
    }

    fun recordPingSample(rttMs: Int) {
        synchronized(pingLock) {
            if (pingWindow.size >= MAX_PING_SAMPLES) {
                pingWindow.removeFirst()
            }
            pingWindow.addLast(rttMs)
            val snapshot = pingWindow.toList()
            pingHistory = snapshot
            currentPingMs = rttMs

            val total = snapshot.size
            val valid = snapshot.filter { it >= 0 }
            val lost = total - valid.size
            packetLossPct = if (total > 0) ((lost * 100f) / total).toInt() else 0

            if (valid.isNotEmpty()) {
                avgPingMs = valid.average().toInt()
                minPingMs = valid.minOrNull() ?: -1
                maxPingMs = valid.maxOrNull() ?: -1
            } else {
                avgPingMs = -1
                minPingMs = -1
                maxPingMs = -1
            }

            var diffSum = 0L
            var diffCount = 0
            for (i in 1 until snapshot.size) {
                val prev = snapshot[i - 1]
                val curr = snapshot[i]
                if (prev >= 0 && curr >= 0) {
                    diffSum += abs(curr - prev)
                    diffCount++
                }
            }
            jitterMs = if (diffCount > 0) (diffSum / diffCount).toInt() else 0
        }
        notifyChanged()
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    fun formatDuration(elapsedMs: Long): String {
        val totalSec = (elapsedMs / 1000L).coerceAtLeast(0L)
        val hrs = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hrs > 0L) {
            String.format(Locale.US, "%02d:%02d:%02d", hrs, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }
}
