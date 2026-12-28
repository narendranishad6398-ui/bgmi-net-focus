package com.netfocus.bgmi

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.provider.Settings
import android.service.quicksettings.TileService
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import androidx.core.app.NotificationCompat
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

class BgmiFocusVpnService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null
    private var sinkholeThread: Thread? = null
    private val sinkholeRunning = AtomicBoolean(false)

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var pingMonitor: PingMonitor? = null

    private var baseGameRx: Long = -1L
    private var baseGameTx: Long = -1L
    private var sawTargetForeground: Boolean = false
    private var lastTargetSeenMs: Long = 0L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val statsTicker = object : Runnable {
        override fun run() {
            if (!FocusState.isActive) return
            updateTelemetryTick()
            mainHandler.postDelayed(this, TICK_INTERVAL_MS)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopFocusSession()
                return START_NOT_STICKY
            }
            ACTION_REAPPLY -> {
                if (FocusState.isActive) {
                    applyFirewallRules()
                    applyWifiLock()
                    pingMonitor?.resetDnsCache()
                    FocusState.notifyChanged()
                    updateNotification()
                }
                return START_STICKY
            }
            ACTION_START, null -> {
                startFocusSession()
                return START_STICKY
            }
        }
        return START_STICKY
    }

    override fun onRevoke() {
        stopFocusSession()
        super.onRevoke()
    }

    override fun onDestroy() {
        teardownInternals()
        super.onDestroy()
    }

    private fun startFocusSession() {
        val targetPkg = FocusPrefs.getTargetPackage(this)
        if (!FocusState.isActive) {
            FocusState.resetSessionCounters(targetPkg)
            FocusState.clearPingStats()
            sawTargetForeground = false
            lastTargetSeenMs = System.currentTimeMillis()
            val startTraffic = NetworkDiagnostics.getUidTrafficPair(this, targetPkg)
            baseGameRx = startTraffic?.first ?: -1L
            baseGameTx = startTraffic?.second ?: -1L
        } else {
            FocusState.activeTargetPackage = targetPkg
        }

        FocusState.isActive = true
        startForegroundCompat(buildNotification())

        applyWakeLock()
        applyWifiLock()
        applyDndIfEnabled()
        applyFirewallRules()

        if (pingMonitor == null) {
            pingMonitor = PingMonitor(this)
        }
        pingMonitor?.resetDnsCache()
        pingMonitor?.startContinuous(1500L)

        mainHandler.removeCallbacks(statsTicker)
        mainHandler.postDelayed(statsTicker, 1000L)

        FocusState.networkSnapshot = NetworkDiagnostics.captureSnapshot(this)
        FocusState.notifyChanged()
        requestTileRefresh()
    }

    private fun stopFocusSession() {
        teardownInternals()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (_: Exception) {
        }
        stopSelf()
    }

    private fun teardownInternals() {
        mainHandler.removeCallbacks(statsTicker)
        stopSinkhole()
        pingMonitor?.stop()
        pingMonitor = null
        releaseWifiLock()
        releaseWakeLock()
        restoreDndIfChanged()

        FocusState.isActive = false
        FocusState.firewallRunning = false
        FocusState.wifiLockHeld = false
        FocusState.notifyChanged()
        requestTileRefresh()
    }

    private fun applyFirewallRules() {
        if (!FocusPrefs.isFirewallEnabled(this)) {
            stopSinkhole()
            FocusState.firewallRunning = false
            FocusState.lastError = null
            return
        }

        if (VpnService.prepare(this) != null) {
            stopSinkhole()
            FocusState.firewallRunning = false
            FocusState.lastError = "VPN permission required for background firewall."
            return
        }

        // Stop old tunnel before rebuilding so new bypass rules apply cleanly
        stopSinkhole()

        try {
            val builder = Builder()
                .setSession("BGMI NetFocus")
                .setMtu(1500)
                .addAddress("10.215.173.1", 30)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("10.215.173.2")
                .addAddress("fd00:215:173::1", 126)
                .addRoute("::", 0)
                .setBlocking(false)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }

            val launchMain = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val configurePending = PendingIntent.getActivity(
                this,
                100,
                launchMain,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.setConfigureIntent(configurePending)

            // CRITICAL: BGMI and allowed apps completely bypass the VPN interface.
            // Zero VPN latency overhead, original IP, zero proxy/VPN ban risk.
            val allowedPackages = FocusPrefs.computeEffectiveAllowedSet(this)
            for (pkg in allowedPackages) {
                try {
                    builder.addDisallowedApplication(pkg)
                } catch (_: PackageManager.NameNotFoundException) {
                    // Package not installed on this device; safely skip.
                }
            }

            val pfd = builder.establish()
            if (pfd == null) {
                FocusState.firewallRunning = false
                FocusState.lastError = "Could not start local firewall interface."
                return
            }

            vpnInterface = pfd
            FocusState.firewallRunning = true
            FocusState.lastError = null
            startSinkholeLoop(pfd)
        } catch (e: Exception) {
            stopSinkhole()
            FocusState.firewallRunning = false
            FocusState.lastError = e.message ?: "Firewall failed to start."
        }
    }

    private fun startSinkholeLoop(pfd: ParcelFileDescriptor) {
        sinkholeRunning.set(true)
        val fastReject = FocusPrefs.isTcpFastRejectEnabled(this)

        sinkholeThread = Thread({
            val output = FileOutputStream(pfd.fileDescriptor)
            val readBuffer = ByteArray(32767)
            val rstBuffer = ByteArray(PacketSinkhole.RST_PACKET_SIZE)

            val pollFd = StructPollfd().apply {
                fd = pfd.fileDescriptor
                events = OsConstants.POLLIN.toShort()
            }
            val pollArray = arrayOf(pollFd)

            var localPackets = 0L
            var localBytes = 0L
            var localRst = 0L
            var lastSyncMs = System.currentTimeMillis()
            var rstWindowStartMs = lastSyncMs
            var rstInWindow = 0

            while (sinkholeRunning.get() && !Thread.currentThread().isInterrupted) {
                try {
                    pollFd.revents = 0
                    val ready = Os.poll(pollArray, 250)
                    if (ready <= 0) {
                        val now = System.currentTimeMillis()
                        if (now - lastSyncMs >= 1000L && (localPackets > 0L || localRst > 0L)) {
                            FocusState.blockedPackets += localPackets
                            FocusState.blockedBytes += localBytes
                            FocusState.tcpRstSent += localRst
                            localPackets = 0L
                            localBytes = 0L
                            localRst = 0L
                            lastSyncMs = now
                        }
                        continue
                    }

                    if ((pollFd.revents.toInt() and (OsConstants.POLLERR or OsConstants.POLLHUP)) != 0) {
                        break
                    }

                    while (sinkholeRunning.get()) {
                        val len = try {
                            Os.read(pfd.fileDescriptor, readBuffer, 0, readBuffer.size)
                        } catch (e: ErrnoException) {
                            if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EWOULDBLOCK) {
                                break
                            }
                            throw e
                        }
                        if (len <= 0) break

                        localPackets++
                        localBytes += len.toLong()

                        if (fastReject && PacketSinkhole.buildTcpRstForSyn(readBuffer, len, rstBuffer)) {
                            val nowRst = System.currentTimeMillis()
                            if (nowRst - rstWindowStartMs >= 1000L) {
                                rstWindowStartMs = nowRst
                                rstInWindow = 0
                            }
                            if (rstInWindow < MAX_RST_PER_SEC) {
                                try {
                                    output.write(rstBuffer, 0, PacketSinkhole.RST_PACKET_SIZE)
                                    rstInWindow++
                                    localRst++
                                } catch (_: Exception) {
                                    // Non-fatal if TUN rejects write while closing
                                }
                            }
                        }

                        val now = System.currentTimeMillis()
                        if (now - lastSyncMs >= 1000L) {
                            FocusState.blockedPackets += localPackets
                            FocusState.blockedBytes += localBytes
                            FocusState.tcpRstSent += localRst
                            localPackets = 0L
                            localBytes = 0L
                            localRst = 0L
                            lastSyncMs = now
                        }
                    }
                } catch (_: InterruptedException) {
                    break
                } catch (_: Exception) {
                    if (!sinkholeRunning.get()) break
                    try {
                        Thread.sleep(50L)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }

            // Flush remaining counts cleanly
            FocusState.blockedPackets += localPackets
            FocusState.blockedBytes += localBytes
            FocusState.tcpRstSent += localRst
        }, "BgmiSinkholeThread").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopSinkhole() {
        sinkholeRunning.set(false)
        val t = sinkholeThread
        sinkholeThread = null
        try {
            t?.interrupt()
            t?.join(450L)
        } catch (_: Exception) {
        }
        try {
            vpnInterface?.close()
        } catch (_: Exception) {
        }
        vpnInterface = null
    }

    private fun applyWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "com.netfocus.bgmi:FocusWakeLock"
            ).apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L) // 6-hour safety ceiling
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    private fun applyWifiLock() {
        if (!FocusPrefs.isWifiLockEnabled(this)) {
            releaseWifiLock()
            return
        }
        if (wifiLock?.isHeld == true) {
            FocusState.wifiLockHeld = true
            return
        }
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "com.netfocus.bgmi:LowLatencyWifiLock").apply {
                setReferenceCounted(false)
                acquire()
            }
            FocusState.wifiLockHeld = true
        } catch (_: Exception) {
            FocusState.wifiLockHeld = false
        }
    }

    private fun releaseWifiLock() {
        try {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        } catch (_: Exception) {
        }
        wifiLock = null
        FocusState.wifiLockHeld = false
    }

    private fun applyDndIfEnabled() {
        if (!FocusPrefs.isDndEnabled(this)) return
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.isNotificationPolicyAccessGranted) {
                if (FocusPrefs.getPreviousDndFilter(this) == -1) {
                    FocusPrefs.setPreviousDndFilter(this, nm.currentInterruptionFilter)
                }
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            }
        } catch (_: Exception) {
        }
    }

    private fun restoreDndIfChanged() {
        val prev = FocusPrefs.getPreviousDndFilter(this)
        if (prev == -1) return
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.isNotificationPolicyAccessGranted) {
                nm.setInterruptionFilter(prev)
            }
        } catch (_: Exception) {
        } finally {
            FocusPrefs.setPreviousDndFilter(this, -1)
        }
    }

    private fun updateTelemetryTick() {
        // Refresh BGMI live traffic stats
        val targetPkg = FocusState.activeTargetPackage
        val currentTraffic = NetworkDiagnostics.getUidTrafficPair(this, targetPkg)
        if (currentTraffic != null) {
            if (baseGameRx < 0L || baseGameTx < 0L) {
                baseGameRx = currentTraffic.first
                baseGameTx = currentTraffic.second
            } else {
                FocusState.gameSessionRxBytes = (currentTraffic.first - baseGameRx).coerceAtLeast(0L)
                FocusState.gameSessionTxBytes = (currentTraffic.second - baseGameTx).coerceAtLeast(0L)
            }
        }

        FocusState.networkSnapshot = NetworkDiagnostics.captureSnapshot(this)
        updateNotification()
        FocusState.notifyChanged()

        // Optional Auto-Stop when BGMI is closed
        if (FocusPrefs.isAutoStopEnabled(this) && hasUsageStatsPermission(this)) {
            checkAutoStopCondition(targetPkg)
        }
    }

    private fun checkAutoStopCondition(targetPkg: String) {
        val now = System.currentTimeMillis()
        val fgPkg = queryForegroundPackage(now)
        if (fgPkg == targetPkg) {
            sawTargetForeground = true
            lastTargetSeenMs = now
            return
        }
        if (sawTargetForeground && (now - lastTargetSeenMs > AUTO_STOP_AFTER_EXIT_MS)) {
            stopFocusSession()
        } else if (!sawTargetForeground && (now - FocusState.sessionStartTimeMs > AUTO_STOP_NEVER_OPENED_MS)) {
            stopFocusSession()
        }
    }

    private fun queryForegroundPackage(nowMs: Long): String? {
        return try {
            val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
            val events = usm.queryEvents(nowMs - 15_000L, nowMs)
            val event = UsageEvents.Event()
            var latestPkg: String? = null
            var latestTime = 0L
            val fgEventType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                UsageEvents.Event.ACTIVITY_RESUMED
            } else {
                @Suppress("DEPRECATION")
                UsageEvents.Event.MOVE_TO_FOREGROUND
            }
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == fgEventType && event.timeStamp >= latestTime) {
                    latestTime = event.timeStamp
                    latestPkg = event.packageName
                }
            }
            latestPkg
        } catch (_: Exception) {
            null
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildNotification())
        } catch (_: Exception) {
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val openAppPending = PendingIntent.getActivity(
            this,
            10,
            openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, BgmiFocusVpnService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            11,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val pingText = if (FocusState.currentPingMs >= 0) "${FocusState.currentPingMs} ms" else "Measuring"
        val title = if (FocusState.firewallRunning) {
            "BGMI Focus Locked • $pingText"
        } else {
            "BGMI Boost Active • $pingText"
        }

        val savedText = FocusState.formatBytes(FocusState.blockedBytes)
        val content = "Jitter ${FocusState.jitterMs} ms • Blocked ${FocusState.blockedPackets} pkts ($savedText)"

        val builder = NotificationCompat.Builder(this, BgmiFocusApp.CHANNEL_FOCUS_STATUS)
            .setSmallIcon(R.drawable.ic_focus_tile)
            .setContentTitle(title)
            .setContentText(content)
            .setContentIntent(openAppPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)

        val launchGame = packageManager.getLaunchIntentForPackage(FocusState.activeTargetPackage)
        if (launchGame != null) {
            val openGamePending = PendingIntent.getActivity(
                this,
                12,
                launchGame,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(0, getString(R.string.notif_action_open_game), openGamePending)
        }

        builder.addAction(0, getString(R.string.notif_action_stop), stopPending)
        return builder.build()
    }

    private fun requestTileRefresh() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                TileService.requestListeningState(
                    this,
                    ComponentName(this, FocusTileService::class.java)
                )
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        const val ACTION_START = "com.netfocus.bgmi.action.START"
        const val ACTION_STOP = "com.netfocus.bgmi.action.STOP"
        const val ACTION_REAPPLY = "com.netfocus.bgmi.action.REAPPLY"

        private const val NOTIFICATION_ID = 4401
        private const val TICK_INTERVAL_MS = 2000L
        private const val MAX_RST_PER_SEC = 400
        private const val AUTO_STOP_AFTER_EXIT_MS = 60_000L
        private const val AUTO_STOP_NEVER_OPENED_MS = 90_000L

        fun start(context: Context) {
            val intent = Intent(context, BgmiFocusVpnService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun reapply(context: Context) {
            if (!FocusState.isActive) return
            val intent = Intent(context, BgmiFocusVpnService::class.java).apply {
                action = ACTION_REAPPLY
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, BgmiFocusVpnService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun hasUsageStatsPermission(context: Context): Boolean {
            return try {
                val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    appOps.unsafeCheckOpNoThrow(
                        android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                        android.os.Process.myUid(),
                        context.packageName
                    )
                } else {
                    @Suppress("DEPRECATION")
                    appOps.checkOpNoThrow(
                        android.app.AppOpsManager.OPSTR_GET_USAGE_STATS,
                        android.os.Process.myUid(),
                        context.packageName
                    )
                }
                mode == android.app.AppOpsManager.MODE_ALLOWED
            } catch (_: Exception) {
                false
            }
        }

        fun openUsageAccessSettings(context: Context) {
            try {
                val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (_: Exception) {
            }
        }
    }
}
