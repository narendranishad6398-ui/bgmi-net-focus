package com.netfocus.bgmi

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.telephony.TelephonyManager

object NetworkDiagnostics {

    fun captureSnapshot(context: Context): NetworkSnapshot {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return NetworkSnapshot(transportLabel = "Unavailable")
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

        val isBatterySaver = pm?.isPowerSaveMode == true
        val isDataSaver = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        } else {
            false
        }

        val activeNetwork = findBestNonVpnNetwork(cm) ?: cm.activeNetwork
        if (activeNetwork == null) {
            return NetworkSnapshot(
                isConnected = false,
                transportLabel = "Offline",
                isBatterySaverOn = isBatterySaver,
                isDataSaverOn = isDataSaver,
                warnings = listOf("No active internet connection detected.")
            )
        }

        val caps = cm.getNetworkCapabilities(activeNetwork)
        val linkProps = cm.getLinkProperties(activeNetwork)
        val dnsServers = linkProps?.dnsServers?.mapNotNull { it.hostAddress }?.take(3) ?: emptyList()
        val downstreamMbps = (caps?.linkDownstreamBandwidthKbps ?: 0) / 1000f

        var isWifi = false
        var freqMhz = 0
        var linkSpeedMbps = 0
        var signalDbm = 0
        var signalPct = 0
        var transportLabel = "Connected"
        val warnings = mutableListOf<String>()

        if (caps != null) {
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                    isWifi = true
                    val wifiInfo = extractWifiInfo(caps, wm)
                    if (wifiInfo != null) {
                        freqMhz = wifiInfo.frequency
                        linkSpeedMbps = wifiInfo.linkSpeed.coerceAtLeast(0)
                        signalDbm = wifiInfo.rssi
                        signalPct = calculateWifiPercent(signalDbm)
                    }
                    transportLabel = when {
                        freqMhz >= 5925 -> "Wi-Fi 6 GHz"
                        freqMhz >= 4900 -> "Wi-Fi 5 GHz"
                        freqMhz in 2400..2500 -> "Wi-Fi 2.4 GHz"
                        else -> "Wi-Fi"
                    }
                    if (freqMhz in 2400..2500) {
                        warnings.add("2.4 GHz Wi-Fi detected — switch to 5 GHz if available for lower ping spikes.")
                    }
                    if (signalDbm in -120..-76) {
                        warnings.add("Weak Wi-Fi signal ($signalDbm dBm) — move closer to the router.")
                    }
                }
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                    transportLabel = detectCellularGeneration(context)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val dbm = caps.signalStrength
                        if (dbm != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) {
                            signalDbm = dbm
                            signalPct = ((dbm + 120) * 100 / 55).coerceIn(0, 100)
                            if (dbm < -108) {
                                warnings.add("Weak mobile signal ($dbm dBm) — ping spikes are likely.")
                            }
                        }
                    }
                }
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> {
                    transportLabel = "Ethernet"
                    signalPct = 100
                }
                else -> {
                    transportLabel = "Active"
                }
            }
        }

        if (isBatterySaver) {
            warnings.add("Battery Saver is ON — turn it OFF so network & CPU stay at full speed.")
        }
        if (isDataSaver) {
            warnings.add("Data Saver is ON — turn it OFF for unrestricted gaming traffic.")
        }

        return NetworkSnapshot(
            isConnected = true,
            transportLabel = transportLabel,
            isWifi = isWifi,
            wifiFrequencyMhz = freqMhz,
            wifiLinkSpeedMbps = linkSpeedMbps,
            signalDbm = signalDbm,
            signalPercent = signalPct,
            downstreamMbps = downstreamMbps,
            dnsServers = dnsServers,
            isBatterySaverOn = isBatterySaver,
            isDataSaverOn = isDataSaver,
            warnings = warnings
        )
    }

    /**
     * Finds the underlying physical network so diagnostics remain accurate even while
     * the local sinkhole VPN is active.
     */
    @Suppress("DEPRECATION")
    private fun findBestNonVpnNetwork(cm: ConnectivityManager): Network? {
        return try {
            for (net in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                ) {
                    return net
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun extractWifiInfo(caps: NetworkCapabilities, wm: WifiManager?): WifiInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val info = caps.transportInfo as? WifiInfo
            if (info != null && info.frequency > 0) {
                return info
            }
        }
        return try {
            wm?.connectionInfo
        } catch (_: Exception) {
            null
        }
    }

    private fun calculateWifiPercent(rssiDbm: Int): Int {
        if (rssiDbm <= -100) return 0
        if (rssiDbm >= -50) return 100
        return 2 * (rssiDbm + 100)
    }

    private fun detectCellularGeneration(context: Context): String {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            ?: return "Mobile Data"
        return try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                tm.dataNetworkType
            } else {
                @Suppress("DEPRECATION")
                tm.networkType
            }
            when (type) {
                TelephonyManager.NETWORK_TYPE_NR -> "Mobile 5G"
                TelephonyManager.NETWORK_TYPE_LTE -> "Mobile 4G LTE"
                TelephonyManager.NETWORK_TYPE_HSPAP,
                TelephonyManager.NETWORK_TYPE_HSPA,
                TelephonyManager.NETWORK_TYPE_HSDPA,
                TelephonyManager.NETWORK_TYPE_HSUPA,
                TelephonyManager.NETWORK_TYPE_UMTS -> "Mobile 3G"
                else -> "Mobile Data"
            }
        } catch (_: SecurityException) {
            "Mobile Data"
        } catch (_: Exception) {
            "Mobile Data"
        }
    }

    fun getUidTrafficPair(context: Context, packageName: String): Pair<Long, Long>? {
        return try {
            val uid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getApplicationInfo(
                    packageName,
                    PackageManager.ApplicationInfoFlags.of(0)
                ).uid
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getApplicationInfo(packageName, 0).uid
            }
            val rx = TrafficStats.getUidRxBytes(uid)
            val tx = TrafficStats.getUidTxBytes(uid)
            if (rx == TrafficStats.UNSUPPORTED.toLong() || tx == TrafficStats.UNSUPPORTED.toLong()) {
                null
            } else {
                Pair(rx, tx)
            }
        } catch (_: Exception) {
            null
        }
    }
}
