package com.netfocus.bgmi

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusPill: TextView
    private lateinit var heroCard: LinearLayout
    private lateinit var gameIcon: ImageView
    private lateinit var gameNameText: TextView
    private lateinit var gamePkgText: TextView
    private lateinit var routeBadgeText: TextView
    private lateinit var sessionStatusText: TextView
    private lateinit var btnBoostAndLaunch: Button
    private lateinit var activeButtonsRow: LinearLayout
    private lateinit var btnOpenGameActive: Button
    private lateinit var btnStopFocus: Button
    private lateinit var errorBannerText: TextView

    private lateinit var pingServerLabel: TextView
    private lateinit var btnTestPing: TextView
    private lateinit var pingValueText: TextView
    private lateinit var pingQualityText: TextView
    private lateinit var pingGraphView: PingGraphView
    private lateinit var jitterValueText: TextView
    private lateinit var lossValueText: TextView
    private lateinit var avgPingValueText: TextView

    private lateinit var blockedPacketsText: TextView
    private lateinit var blockedDataText: TextView
    private lateinit var gameTrafficText: TextView

    private lateinit var transportBadgeText: TextView
    private lateinit var signalValueText: TextView
    private lateinit var signalProgressBar: ProgressBar
    private lateinit var linkSpeedText: TextView
    private lateinit var dnsServersText: TextView
    private lateinit var networkWarningBanner: TextView

    private lateinit var switchFirewall: SwitchCompat
    private lateinit var switchWifiLock: SwitchCompat
    private lateinit var switchSquadVoice: SwitchCompat
    private lateinit var switchDnd: SwitchCompat
    private lateinit var switchAutoStop: SwitchCompat

    private lateinit var allowedSummaryText: TextView
    private lateinit var batteryStatusText: TextView

    private lateinit var displayHzBadge: TextView
    private lateinit var deviceTempText: TextView
    private lateinit var freeRamText: TextView
    private lateinit var batteryHealthText: TextView
    private lateinit var thermalWarningBanner: TextView

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pingMonitor by lazy { PingMonitor(this) }
    private var isUpdatingUi = false
    private var pendingLaunchAfterVpn = false
    private var isTestingPing = false
    private var tickCount = 0
    private var networkCallbackRegistered = false

    private val stateListener: () -> Unit = {
        renderState()
    }

    private val uiTicker = object : Runnable {
        override fun run() {
            tickCount++
            if (tickCount % 4 == 0 && !FocusState.isActive) {
                refreshNetworkSnapshot()
                renderDeviceHealth()
            } else if (tickCount % 4 == 0) {
                renderDeviceHealth()
            }
            if (FocusState.isActive) {
                updateSessionLabel()
            }
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            mainHandler.post { refreshNetworkSnapshot() }
        }

        override fun onLost(network: Network) {
            mainHandler.post { refreshNetworkSnapshot() }
        }
    }

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val shouldLaunch = pendingLaunchAfterVpn
        pendingLaunchAfterVpn = false
        if (result.resultCode == Activity.RESULT_OK) {
            startFocusServiceAndOptionallyLaunch(shouldLaunch)
        } else {
            Toast.makeText(
                this,
                "VPN permission denied — background app firewall cannot run without it.",
                Toast.LENGTH_LONG
            ).show()
            renderControls()
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Non-blocking: Focus Mode works even if user declines notifications.
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        FocusPrefs.ensureDefaults(this)

        bindViews()
        wireActions()
        maybeRequestNotificationPermission()
        handleIntentExtras(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) {
            setIntent(intent)
            handleIntentExtras(intent)
        }
    }

    override fun onResume() {
        super.onResume()
        FocusState.addListener(stateListener)
        registerNetworkObserver()
        renderGameHeader()
        renderControls()
        refreshNetworkSnapshot()
        renderDeviceHealth()
        renderState()
        updateBatteryRowLabel()
        mainHandler.removeCallbacks(uiTicker)
        mainHandler.post(uiTicker)
    }

    override fun onPause() {
        super.onPause()
        FocusState.removeListener(stateListener)
        unregisterNetworkObserver()
        mainHandler.removeCallbacks(uiTicker)
    }

    override fun onDestroy() {
        pingMonitor.stop()
        super.onDestroy()
    }

    private fun bindViews() {
        statusPill = findViewById(R.id.statusPill)
        heroCard = findViewById(R.id.heroCard)
        gameIcon = findViewById(R.id.gameIcon)
        gameNameText = findViewById(R.id.gameNameText)
        gamePkgText = findViewById(R.id.gamePkgText)
        routeBadgeText = findViewById(R.id.routeBadgeText)
        sessionStatusText = findViewById(R.id.sessionStatusText)
        btnBoostAndLaunch = findViewById(R.id.btnBoostAndLaunch)
        activeButtonsRow = findViewById(R.id.activeButtonsRow)
        btnOpenGameActive = findViewById(R.id.btnOpenGameActive)
        btnStopFocus = findViewById(R.id.btnStopFocus)
        errorBannerText = findViewById(R.id.errorBannerText)

        pingServerLabel = findViewById(R.id.pingServerLabel)
        btnTestPing = findViewById(R.id.btnTestPing)
        pingValueText = findViewById(R.id.pingValueText)
        pingQualityText = findViewById(R.id.pingQualityText)
        pingGraphView = findViewById(R.id.pingGraphView)
        jitterValueText = findViewById(R.id.jitterValueText)
        lossValueText = findViewById(R.id.lossValueText)
        avgPingValueText = findViewById(R.id.avgPingValueText)

        blockedPacketsText = findViewById(R.id.blockedPacketsText)
        blockedDataText = findViewById(R.id.blockedDataText)
        gameTrafficText = findViewById(R.id.gameTrafficText)

        transportBadgeText = findViewById(R.id.transportBadgeText)
        signalValueText = findViewById(R.id.signalValueText)
        signalProgressBar = findViewById(R.id.signalProgressBar)
        linkSpeedText = findViewById(R.id.linkSpeedText)
        dnsServersText = findViewById(R.id.dnsServersText)
        networkWarningBanner = findViewById(R.id.networkWarningBanner)

        switchFirewall = findViewById(R.id.switchFirewall)
        switchWifiLock = findViewById(R.id.switchWifiLock)
        switchSquadVoice = findViewById(R.id.switchSquadVoice)
        switchDnd = findViewById(R.id.switchDnd)
        switchAutoStop = findViewById(R.id.switchAutoStop)

        allowedSummaryText = findViewById(R.id.allowedSummaryText)
        batteryStatusText = findViewById(R.id.batteryStatusText)

        displayHzBadge = findViewById(R.id.displayHzBadge)
        deviceTempText = findViewById(R.id.deviceTempText)
        freeRamText = findViewById(R.id.freeRamText)
        batteryHealthText = findViewById(R.id.batteryHealthText)
        thermalWarningBanner = findViewById(R.id.thermalWarningBanner)
    }

    private fun wireActions() {
        findViewById<ImageButton>(R.id.btnHeaderApps).setOnClickListener {
            startActivity(Intent(this, AppWhitelistActivity::class.java))
        }
        findViewById<ImageButton>(R.id.btnHeaderSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<TextView>(R.id.btnChangeGame).setOnClickListener {
            showGamePickerDialog()
        }

        btnBoostAndLaunch.setOnClickListener {
            activateFocusAndLaunch(launchGame = true)
        }
        btnOpenGameActive.setOnClickListener {
            launchTargetGameOrPrompt()
        }
        btnStopFocus.setOnClickListener {
            BgmiFocusVpnService.stop(this)
            Toast.makeText(this, "Focus Mode stopped. All apps restored.", Toast.LENGTH_SHORT).show()
        }

        btnTestPing.setOnClickListener {
            runManualPingTest()
        }

        switchFirewall.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            FocusPrefs.setFirewallEnabled(this, isChecked)
            if (FocusState.isActive) {
                val prepareIntent = if (isChecked) VpnService.prepare(this) else null
                if (prepareIntent != null) {
                    pendingLaunchAfterVpn = false
                    vpnPermissionLauncher.launch(prepareIntent)
                } else {
                    BgmiFocusVpnService.reapply(this)
                }
            }
            renderControls()
        }

        switchWifiLock.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            FocusPrefs.setWifiLockEnabled(this, isChecked)
            BgmiFocusVpnService.reapply(this)
        }

        switchSquadVoice.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            FocusPrefs.setSquadVoiceEnabled(this, isChecked)
            BgmiFocusVpnService.reapply(this)
            renderControls()
            Toast.makeText(
                this,
                if (isChecked) "Discord & WhatsApp allowed during BGMI." else "Squad voice apps will be blocked during BGMI.",
                Toast.LENGTH_SHORT
            ).show()
        }

        switchDnd.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            if (isChecked) {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (!nm.isNotificationPolicyAccessGranted) {
                    isUpdatingUi = true
                    switchDnd.isChecked = false
                    isUpdatingUi = false
                    Toast.makeText(this, "Grant Do Not Disturb access first.", Toast.LENGTH_LONG).show()
                    try {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                    } catch (_: Exception) {
                    }
                    return@setOnCheckedChangeListener
                }
            }
            FocusPrefs.setDndEnabled(this, isChecked)
        }

        switchAutoStop.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            if (isChecked && !BgmiFocusVpnService.hasUsageStatsPermission(this)) {
                isUpdatingUi = true
                switchAutoStop.isChecked = false
                isUpdatingUi = false
                Toast.makeText(
                    this,
                    "Enable Usage Access for BGMI NetFocus to auto-stop after closing BGMI.",
                    Toast.LENGTH_LONG
                ).show()
                BgmiFocusVpnService.openUsageAccessSettings(this)
                return@setOnCheckedChangeListener
            }
            FocusPrefs.setAutoStopEnabled(this, isChecked)
        }

        findViewById<LinearLayout>(R.id.rowManageApps).setOnClickListener {
            startActivity(Intent(this, AppWhitelistActivity::class.java))
        }
        findViewById<LinearLayout>(R.id.rowPrivateDns).setOnClickListener {
            setupPrivateDnsShortcut()
        }
        findViewById<LinearLayout>(R.id.rowBatteryOpt).setOnClickListener {
            requestBatteryExemption()
        }
        findViewById<LinearLayout>(R.id.rowNetworkSettings).setOnClickListener {
            openNetworkSettings()
        }

        findViewById<TextView>(R.id.btnAimTrainer).setOnClickListener {
            startActivity(Intent(this, AimTrainerActivity::class.java))
        }
        findViewById<TextView>(R.id.btnSensitivityLab).setOnClickListener {
            startActivity(Intent(this, SensitivityActivity::class.java))
        }
        findViewById<TextView>(R.id.btnDisplayHzSettings).setOnClickListener {
            Toast.makeText(
                this,
                "Choose 120 Hz / High Refresh Rate, then select Smooth + Ultra Extreme in BGMI.",
                Toast.LENGTH_LONG
            ).show()
            try {
                startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun handleIntentExtras(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_AUTO_START_FOCUS, false) == true) {
            intent.removeExtra(EXTRA_AUTO_START_FOCUS)
            activateFocusAndLaunch(launchGame = false)
        }
    }

    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun activateFocusAndLaunch(launchGame: Boolean) {
        if (FocusPrefs.isFirewallEnabled(this)) {
            val vpnIntent = VpnService.prepare(this)
            if (vpnIntent != null) {
                pendingLaunchAfterVpn = launchGame
                vpnPermissionLauncher.launch(vpnIntent)
                return
            }
        }
        startFocusServiceAndOptionallyLaunch(launchGame)
    }

    private fun startFocusServiceAndOptionallyLaunch(launchGame: Boolean) {
        BgmiFocusVpnService.start(this)
        Toast.makeText(this, "Focus Mode activated!", Toast.LENGTH_SHORT).show()
        if (launchGame) {
            btnBoostAndLaunch.isEnabled = false
            mainHandler.postDelayed({
                btnBoostAndLaunch.isEnabled = true
                launchTargetGameOrPrompt()
            }, 450L)
        }
    }

    private fun launchTargetGameOrPrompt() {
        val targetPkg = FocusPrefs.getTargetPackage(this)
        val launchIntent = packageManager.getLaunchIntentForPackage(targetPkg)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                startActivity(launchIntent)
            } catch (e: Exception) {
                Toast.makeText(this, "Unable to launch game: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        } else {
            AlertDialog.Builder(this, R.style.AlertDialog_Dark)
                .setTitle("BGMI Not Found")
                .setMessage("Package '$targetPkg' is not installed on this device. You can open the Play Store or pick another game to focus on.")
                .setPositiveButton("Open Play Store") { _, _ ->
                    openPlayStore(targetPkg)
                }
                .setNeutralButton("Pick Game") { _, _ ->
                    showGamePickerDialog()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun openPlayStore(pkg: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")))
        } catch (_: Exception) {
            try {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/apps/details?id=$pkg")
                    )
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun showGamePickerDialog() {
        val loadingDialog = AlertDialog.Builder(this, R.style.AlertDialog_Dark)
            .setMessage("Scanning installed games & apps...")
            .setCancelable(false)
            .show()

        Thread {
            val pm = packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val apps = pm.queryIntentActivities(launcherIntent, 0)
                .mapNotNull { ri ->
                    val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                    if (pkg == packageName) return@mapNotNull null
                    val label = ri.loadLabel(pm)?.toString() ?: pkg
                    Pair(label, pkg)
                }
                .distinctBy { it.second }
                .sortedWith(
                    compareByDescending<Pair<String, String>> {
                        FocusPrefs.KNOWN_GAME_PACKAGES.contains(it.second)
                    }.thenBy { it.first.lowercase() }
                )

            mainHandler.post {
                loadingDialog.dismiss()
                if (isFinishing || isDestroyed) return@post
                if (apps.isEmpty()) {
                    Toast.makeText(this, "No launchable apps found.", Toast.LENGTH_SHORT).show()
                    return@post
                }
                val labels = apps.map { (name, pkg) ->
                    if (FocusPrefs.KNOWN_GAME_PACKAGES.contains(pkg)) "★ $name" else name
                }.toTypedArray()
                val currentPkg = FocusPrefs.getTargetPackage(this)
                val checkedIdx = apps.indexOfFirst { it.second == currentPkg }.coerceAtLeast(-1)

                AlertDialog.Builder(this, R.style.AlertDialog_Dark)
                    .setTitle("Select Target Game")
                    .setSingleChoiceItems(labels, checkedIdx) { dialog, which ->
                        val chosen = apps[which]
                        FocusPrefs.setTargetPackage(this, chosen.second)
                        FocusState.activeTargetPackage = chosen.second
                        if (FocusState.isActive) {
                            BgmiFocusVpnService.reapply(this)
                        }
                        renderGameHeader()
                        Toast.makeText(this, "Target locked: ${chosen.first}", Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }.start()
    }

    private fun runManualPingTest() {
        if (isTestingPing) return
        isTestingPing = true
        btnTestPing.text = "..."
        if (!FocusState.isActive) {
            FocusState.clearPingStats()
        }
        pingMonitor.resetDnsCache()
        pingMonitor.runBurst(samples = 6) {
            mainHandler.post {
                isTestingPing = false
                btnTestPing.text = getString(R.string.btn_test_ping)
            }
        }
    }

    private fun setupPrivateDnsShortcut() {
        val hostname = "1dot1dot1dot1.cloudflare-dns.com"
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Private DNS", hostname))
            Toast.makeText(
                this,
                "Copied '$hostname'. Open Private DNS -> Provider hostname -> Paste & Save.",
                Toast.LENGTH_LONG
            ).show()
        } catch (_: Exception) {
        }
        try {
            startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    private fun requestBatteryExemption() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "Battery is already unrestricted for BGMI NetFocus!", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    private fun openNetworkSettings() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startActivity(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
            } else {
                startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
            }
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    private fun registerNetworkObserver() {
        if (networkCallbackRegistered) return
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.registerDefaultNetworkCallback(networkCallback)
            networkCallbackRegistered = true
        } catch (_: Exception) {
        }
    }

    private fun unregisterNetworkObserver() {
        if (!networkCallbackRegistered) return
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {
        } finally {
            networkCallbackRegistered = false
        }
    }

    private fun refreshNetworkSnapshot() {
        FocusState.networkSnapshot = NetworkDiagnostics.captureSnapshot(this)
        renderNetworkCard(FocusState.networkSnapshot)
    }

    private fun renderDeviceHealth() {
        val health = DevicePerformance.captureHealth(this)
        val disp = health.display
        displayHzBadge.text = if (disp.supports120Hz) {
            "${disp.currentHz}/${disp.maxHz} Hz"
        } else {
            "${disp.currentHz} Hz"
        }
        val hzOk = disp.currentHz >= 115
        displayHzBadge.setBackgroundResource(
            if (hzOk) R.drawable.bg_status_active else R.drawable.bg_status_standby
        )
        displayHzBadge.setTextColor(
            ContextCompat.getColor(
                this,
                if (hzOk) R.color.accent_emerald else if (disp.supports120Hz) R.color.accent_amber else R.color.accent_cyan
            )
        )

        deviceTempText.text = String.format(java.util.Locale.US, "%.1f°C", health.batteryTempC)
        deviceTempText.setTextColor(
            ContextCompat.getColor(
                this,
                when {
                    health.batteryTempC >= 41f -> R.color.accent_crimson
                    health.batteryTempC >= 37f -> R.color.accent_amber
                    else -> R.color.accent_emerald
                }
            )
        )

        freeRamText.text = String.format(java.util.Locale.US, "%.1f GB", health.availRamGb)
        batteryHealthText.text = if (health.batteryPercent >= 0) {
            "${health.batteryPercent}%${if (health.isCharging) " ⚡" else ""}"
        } else {
            "--"
        }

        if (health.warnings.isNotEmpty()) {
            thermalWarningBanner.visibility = View.VISIBLE
            thermalWarningBanner.text = health.warnings.joinToString("\n• ", prefix = "• ")
        } else {
            thermalWarningBanner.visibility = View.GONE
        }
    }

    private fun renderGameHeader() {
        val targetPkg = FocusPrefs.getTargetPackage(this)
        gamePkgText.text = targetPkg
        val installed = FocusPrefs.isPackageInstalled(this, targetPkg)
        if (installed) {
            try {
                val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    packageManager.getApplicationInfo(
                        targetPkg,
                        PackageManager.ApplicationInfoFlags.of(0)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    packageManager.getApplicationInfo(targetPkg, 0)
                }
                val label = packageManager.getApplicationLabel(appInfo).toString()
                val icon = packageManager.getApplicationIcon(appInfo)
                gameNameText.text = label
                gameIcon.setImageDrawable(icon)
                btnOpenGameActive.text = "OPEN ${label.uppercase().take(12)}"
                btnBoostAndLaunch.text = "BOOST & LAUNCH ${label.uppercase().take(12)}"
            } catch (_: Exception) {
                gameNameText.text = "BGMI"
                gameIcon.setImageResource(R.drawable.ic_game_fallback)
            }
            routeBadgeText.text = "DIRECT ROUTE • 0 ms VPN OVERHEAD"
            routeBadgeText.setTextColor(ContextCompat.getColor(this, R.color.accent_cyan))
        } else {
            gameNameText.text = "BGMI (Not Installed)"
            gameIcon.setImageResource(R.drawable.ic_game_fallback)
            btnBoostAndLaunch.text = "BOOST & SELECT / INSTALL BGMI"
            btnOpenGameActive.text = "SELECT GAME"
            routeBadgeText.text = "Tap Switch to pick an installed game"
            routeBadgeText.setTextColor(ContextCompat.getColor(this, R.color.accent_amber))
        }
    }

    private fun renderControls() {
        isUpdatingUi = true
        switchFirewall.isChecked = FocusPrefs.isFirewallEnabled(this)
        switchWifiLock.isChecked = FocusPrefs.isWifiLockEnabled(this)
        switchSquadVoice.isChecked = FocusPrefs.isSquadVoiceEnabled(this)
        switchDnd.isChecked = FocusPrefs.isDndEnabled(this)
        switchAutoStop.isChecked = FocusPrefs.isAutoStopEnabled(this)
        isUpdatingUi = false

        val safeText = if (FocusPrefs.isSafeCoreEnabled(this)) "Safe Core ON" else "Ultra Strict"
        val customCount = FocusPrefs.getUserAllowedPackages(this).size
        val voiceText = if (FocusPrefs.isSquadVoiceEnabled(this)) " • Squad Voice ON" else ""
        allowedSummaryText.text = "$safeText$voiceText • $customCount custom allowed"

        pingServerLabel.text = FocusPrefs.getPingEndpoint(this).label
    }

    private fun updateBatteryRowLabel() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            batteryStatusText.text = "Unrestricted (Protected from background kill)"
            batteryStatusText.setTextColor(ContextCompat.getColor(this, R.color.accent_emerald))
        } else {
            batteryStatusText.text = "Tap to allow unrestricted battery so Focus stays alive"
            batteryStatusText.setTextColor(ContextCompat.getColor(this, R.color.accent_amber))
        }
    }

    private fun updateSessionLabel() {
        val elapsed = System.currentTimeMillis() - FocusState.sessionStartTimeMs
        val mode = if (FocusState.firewallRunning) {
            "Firewall LOCKED • Other apps blocked"
        } else {
            "Low-latency boost active"
        }
        sessionStatusText.text = "$mode • ${FocusState.formatDuration(elapsed)}"
    }

    private fun renderState() {
        val active = FocusState.isActive
        if (active) {
            statusPill.text = if (FocusState.firewallRunning) {
                getString(R.string.status_active)
            } else {
                getString(R.string.status_boost_only)
            }
            statusPill.setBackgroundResource(R.drawable.bg_status_active)
            statusPill.setTextColor(ContextCompat.getColor(this, R.color.accent_emerald))
            heroCard.setBackgroundResource(R.drawable.bg_hero_active)
            btnBoostAndLaunch.visibility = View.GONE
            activeButtonsRow.visibility = View.VISIBLE
            updateSessionLabel()
        } else {
            statusPill.text = getString(R.string.status_standby)
            statusPill.setBackgroundResource(R.drawable.bg_status_standby)
            statusPill.setTextColor(ContextCompat.getColor(this, R.color.accent_cyan))
            heroCard.setBackgroundResource(R.drawable.bg_hero_idle)
            btnBoostAndLaunch.visibility = View.VISIBLE
            activeButtonsRow.visibility = View.GONE
            sessionStatusText.text = "Tap below to block background apps & launch BGMI directly."
        }

        val err = FocusState.lastError
        if (!err.isNullOrBlank()) {
            errorBannerText.visibility = View.VISIBLE
            errorBannerText.text = err
        } else {
            errorBannerText.visibility = View.GONE
        }

        // Ping telemetry
        val curr = FocusState.currentPingMs
        if (curr >= 0) {
            pingValueText.text = curr.toString()
            val (label, colorRes) = when {
                curr <= 45 -> "LOW LATENCY" to R.color.accent_emerald
                curr <= 90 -> "PLAYABLE" to R.color.accent_amber
                else -> "HIGH PING" to R.color.accent_crimson
            }
            pingQualityText.text = label
            val color = ContextCompat.getColor(this, colorRes)
            pingValueText.setTextColor(color)
            pingQualityText.setTextColor(color)
        } else {
            pingValueText.text = "--"
            pingValueText.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
            if (FocusState.pingHistory.isNotEmpty()) {
                pingQualityText.text = "TIMEOUT"
                pingQualityText.setTextColor(ContextCompat.getColor(this, R.color.accent_crimson))
            } else {
                pingQualityText.text = "READY"
                pingQualityText.setTextColor(ContextCompat.getColor(this, R.color.text_muted))
            }
        }

        pingGraphView.setSamples(FocusState.pingHistory)
        jitterValueText.text = if (FocusState.pingHistory.size >= 2) "${FocusState.jitterMs} ms" else "-- ms"
        lossValueText.text = if (FocusState.pingHistory.isNotEmpty()) "${FocusState.packetLossPct} %" else "-- %"
        avgPingValueText.text = if (FocusState.avgPingMs >= 0) "${FocusState.avgPingMs} ms" else "-- ms"

        // Counters
        blockedPacketsText.text = FocusState.blockedPackets.toString()
        blockedDataText.text = FocusState.formatBytes(FocusState.blockedBytes)
        gameTrafficText.text = FocusState.formatBytes(
            FocusState.gameSessionRxBytes + FocusState.gameSessionTxBytes
        )

        renderNetworkCard(FocusState.networkSnapshot)
    }

    private fun renderNetworkCard(snap: NetworkSnapshot) {
        transportBadgeText.text = snap.transportLabel
        val transportColor = if (!snap.isConnected) {
            R.color.accent_crimson
        } else if (snap.transportLabel.contains("2.4")) {
            R.color.accent_amber
        } else {
            R.color.accent_emerald
        }
        transportBadgeText.setTextColor(ContextCompat.getColor(this, transportColor))

        signalValueText.text = if (snap.signalDbm != 0) {
            "${snap.signalPercent}% (${snap.signalDbm} dBm)"
        } else if (snap.isConnected) {
            "Active"
        } else {
            "Offline"
        }
        signalProgressBar.progress = snap.signalPercent

        linkSpeedText.text = when {
            snap.wifiLinkSpeedMbps > 0 -> "${snap.wifiLinkSpeedMbps} Mbps (${snap.wifiFrequencyMhz} MHz)"
            snap.downstreamMbps > 0f -> "${snap.downstreamMbps.toInt()} Mbps est."
            else -> "--"
        }

        dnsServersText.text = if (snap.dnsServers.isNotEmpty()) {
            snap.dnsServers.joinToString(", ")
        } else {
            "--"
        }

        if (snap.warnings.isNotEmpty()) {
            networkWarningBanner.visibility = View.VISIBLE
            networkWarningBanner.text = snap.warnings.joinToString("\n• ", prefix = "• ")
        } else {
            networkWarningBanner.visibility = View.GONE
        }
    }

    companion object {
        const val EXTRA_AUTO_START_FOCUS = "extra_auto_start_focus"
    }
}
