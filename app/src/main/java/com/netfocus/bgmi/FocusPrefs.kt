package com.netfocus.bgmi

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

data class PingEndpoint(
    val id: String,
    val label: String,
    val host: String,
    val port: Int
)

object FocusPrefs {

    private const val PREFS_NAME = "bgmi_netfocus_prefs"

    private const val KEY_TARGET_PACKAGE = "target_package"
    private const val KEY_FIREWALL_ENABLED = "firewall_enabled"
    private const val KEY_WIFI_LOCK_ENABLED = "wifi_lock_enabled"
    private const val KEY_SAFE_CORE_ENABLED = "safe_core_enabled"
    private const val KEY_SQUAD_VOICE_ENABLED = "squad_voice_enabled"
    private const val KEY_DND_ENABLED = "dnd_enabled"
    private const val KEY_PREV_DND_FILTER = "prev_dnd_filter"
    private const val KEY_AUTO_STOP_ENABLED = "auto_stop_enabled"
    private const val KEY_TCP_FAST_REJECT = "tcp_fast_reject"
    private const val KEY_PING_SERVER_ID = "ping_server_id"
    private const val KEY_CUSTOM_PING_HOST = "custom_ping_host"
    private const val KEY_CUSTOM_PING_PORT = "custom_ping_port"
    private const val KEY_ALLOWED_PACKAGES = "allowed_packages"
    private const val KEY_PRESET_INITIALIZED = "preset_initialized"
    private const val KEY_AIM_BEST_SCORE = "aim_best_score"

    const val DEFAULT_BGMI_PACKAGE = "com.pubg.imobile"

    val KNOWN_GAME_PACKAGES: List<String> = listOf(
        "com.pubg.imobile",       // BGMI (India)
        "com.pubg.krmobile",      // PUBG Mobile KR
        "com.tencent.ig",         // PUBG Mobile Global
        "com.vng.pubgmobile",     // PUBG Mobile VNG
        "com.rekoo.pubgm"         // PUBG Mobile TW
    )

    // Keeps cellular/IMS calling, SMS, captive portal checks, and BGMI Play login functional.
    val SAFE_CORE_PACKAGES: Set<String> = setOf(
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.android.phone",
        "com.android.server.telecom",
        "com.android.providers.telephony",
        "com.google.android.dialer",
        "com.samsung.android.dialer",
        "com.google.android.ims",
        "com.android.mms",
        "com.google.android.apps.messaging",
        "com.android.systemui",
        "com.android.captiveportallogin",
        "com.google.android.captiveportallogin",
        "com.android.networkstack",
        "com.google.android.networkstack"
    )

    val SQUAD_VOICE_PACKAGES: Set<String> = setOf(
        "com.discord",
        "com.whatsapp",
        "com.whatsapp.w4b"
    )

    val PING_ENDPOINTS: List<PingEndpoint> = listOf(
        PingEndpoint("cloudflare", "Cloudflare India (1.1.1.1)", "1.1.1.1", 443),
        PingEndpoint("aws_mumbai", "AWS Mumbai (ap-south-1)", "dynamodb.ap-south-1.amazonaws.com", 443),
        PingEndpoint("google", "Google DNS (8.8.8.8)", "8.8.8.8", 53),
        PingEndpoint("quad9", "Quad9 (9.9.9.9)", "9.9.9.9", 53)
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun ensureDefaults(context: Context) {
        val p = prefs(context)
        if (!p.getBoolean(KEY_PRESET_INITIALIZED, false)) {
            val detected = detectInstalledGame(context)
            p.edit()
                .putString(KEY_TARGET_PACKAGE, detected)
                .putBoolean(KEY_FIREWALL_ENABLED, true)
                .putBoolean(KEY_WIFI_LOCK_ENABLED, true)
                .putBoolean(KEY_SAFE_CORE_ENABLED, true)
                .putBoolean(KEY_SQUAD_VOICE_ENABLED, false)
                .putBoolean(KEY_DND_ENABLED, false)
                .putBoolean(KEY_AUTO_STOP_ENABLED, false)
                .putBoolean(KEY_TCP_FAST_REJECT, true)
                .putString(KEY_PING_SERVER_ID, "cloudflare")
                .putBoolean(KEY_PRESET_INITIALIZED, true)
                .apply()
        }
    }

    fun isPackageInstalled(context: Context, packageName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun detectInstalledGame(context: Context): String {
        for (pkg in KNOWN_GAME_PACKAGES) {
            if (isPackageInstalled(context, pkg)) {
                return pkg
            }
        }
        return DEFAULT_BGMI_PACKAGE
    }

    fun getTargetPackage(context: Context): String {
        val saved = prefs(context).getString(KEY_TARGET_PACKAGE, null)
        return if (!saved.isNullOrBlank()) saved else detectInstalledGame(context)
    }

    fun setTargetPackage(context: Context, pkg: String) {
        prefs(context).edit().putString(KEY_TARGET_PACKAGE, pkg.trim()).apply()
    }

    fun isFirewallEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FIREWALL_ENABLED, true)

    fun setFirewallEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_FIREWALL_ENABLED, enabled).apply()
    }

    fun isWifiLockEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_WIFI_LOCK_ENABLED, true)

    fun setWifiLockEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_WIFI_LOCK_ENABLED, enabled).apply()
    }

    fun isSafeCoreEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SAFE_CORE_ENABLED, true)

    fun setSafeCoreEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SAFE_CORE_ENABLED, enabled).apply()
    }

    fun isSquadVoiceEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SQUAD_VOICE_ENABLED, false)

    fun setSquadVoiceEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SQUAD_VOICE_ENABLED, enabled).apply()
    }

    fun isDndEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DND_ENABLED, false)

    fun setDndEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DND_ENABLED, enabled).apply()
    }

    fun getPreviousDndFilter(context: Context): Int =
        prefs(context).getInt(KEY_PREV_DND_FILTER, -1)

    fun setPreviousDndFilter(context: Context, filter: Int) {
        prefs(context).edit().putInt(KEY_PREV_DND_FILTER, filter).apply()
    }

    fun isAutoStopEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_STOP_ENABLED, false)

    fun setAutoStopEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_STOP_ENABLED, enabled).apply()
    }

    fun isTcpFastRejectEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_TCP_FAST_REJECT, true)

    fun setTcpFastRejectEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_TCP_FAST_REJECT, enabled).apply()
    }

    fun getPingServerId(context: Context): String =
        prefs(context).getString(KEY_PING_SERVER_ID, "cloudflare") ?: "cloudflare"

    fun setPingServerId(context: Context, id: String) {
        prefs(context).edit().putString(KEY_PING_SERVER_ID, id).apply()
    }

    fun getCustomPingHost(context: Context): String =
        prefs(context).getString(KEY_CUSTOM_PING_HOST, "") ?: ""

    fun getCustomPingPort(context: Context): Int =
        prefs(context).getInt(KEY_CUSTOM_PING_PORT, 443).coerceIn(1, 65535)

    fun setCustomPingEndpoint(context: Context, host: String, port: Int) {
        prefs(context).edit()
            .putString(KEY_PING_SERVER_ID, "custom")
            .putString(KEY_CUSTOM_PING_HOST, host.trim())
            .putInt(KEY_CUSTOM_PING_PORT, port.coerceIn(1, 65535))
            .apply()
    }

    fun getPingEndpoint(context: Context): PingEndpoint {
        val id = getPingServerId(context)
        if (id == "custom") {
            val host = getCustomPingHost(context)
            val port = getCustomPingPort(context)
            if (host.isNotBlank()) {
                return PingEndpoint("custom", "Custom ($host:$port)", host, port)
            }
        }
        return PING_ENDPOINTS.firstOrNull { it.id == id } ?: PING_ENDPOINTS.first()
    }

    fun getUserAllowedPackages(context: Context): Set<String> {
        val saved = prefs(context).getStringSet(KEY_ALLOWED_PACKAGES, null)
        return saved?.toSet() ?: emptySet()
    }

    fun setUserAllowedPackages(context: Context, packages: Set<String>) {
        // Store a fresh copy because Android mutates returned StringSet references otherwise.
        prefs(context).edit().putStringSet(KEY_ALLOWED_PACKAGES, HashSet(packages)).apply()
    }

    fun setPackageAllowed(context: Context, packageName: String, allowed: Boolean) {
        val updated = getUserAllowedPackages(context).toMutableSet()
        if (allowed) {
            updated.add(packageName)
        } else {
            updated.remove(packageName)
        }
        setUserAllowedPackages(context, updated)
    }

    fun computeEffectiveAllowedSet(context: Context): Set<String> {
        val result = mutableSetOf<String>()
        result.add(context.packageName)
        result.add(getTargetPackage(context))
        if (isSafeCoreEnabled(context)) {
            result.addAll(SAFE_CORE_PACKAGES)
        }
        if (isSquadVoiceEnabled(context)) {
            result.addAll(SQUAD_VOICE_PACKAGES)
        }
        result.addAll(getUserAllowedPackages(context))
        return result
    }

    fun getAimBestScore(context: Context): Int =
        prefs(context).getInt(KEY_AIM_BEST_SCORE, 0)

    fun setAimBestScore(context: Context, score: Int) {
        if (score > getAimBestScore(context)) {
            prefs(context).edit().putInt(KEY_AIM_BEST_SCORE, score).apply()
        }
    }
}
