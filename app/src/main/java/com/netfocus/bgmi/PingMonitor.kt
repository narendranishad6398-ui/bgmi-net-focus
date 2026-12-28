package com.netfocus.bgmi

import android.content.Context
import android.os.SystemClock
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Low-overhead TCP handshake ping monitor.
 * Because this app is bypassed from the local sinkhole VPN, probes measure the
 * exact direct network route used by BGMI.
 */
class PingMonitor(private val context: Context) {

    private var executor: ScheduledExecutorService? = null
    private var future: ScheduledFuture<*>? = null
    private var cachedHost: String = ""
    private var cachedAddress: InetAddress? = null

    @Synchronized
    fun startContinuous(intervalMs: Long = 1500L) {
        stop()
        executor = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "BgmiPingThread").apply { isDaemon = true }
        }
        future = executor?.scheduleWithFixedDelay(
            {
                try {
                    val endpoint = FocusPrefs.getPingEndpoint(context)
                    val rtt = probeTcpRttMs(endpoint.host, endpoint.port, 1800)
                    FocusState.recordPingSample(rtt)
                } catch (_: Throwable) {
                    FocusState.recordPingSample(-1)
                }
            },
            150L,
            intervalMs,
            TimeUnit.MILLISECONDS
        )
    }

    fun runBurst(samples: Int = 5, onDone: (() -> Unit)? = null) {
        val thread = Thread({
            val endpoint = FocusPrefs.getPingEndpoint(context)
            repeat(samples) { idx ->
                val rtt = probeTcpRttMs(endpoint.host, endpoint.port, 1800)
                FocusState.recordPingSample(rtt)
                if (idx < samples - 1) {
                    try {
                        Thread.sleep(280L)
                    } catch (_: InterruptedException) {
                        return@Thread
                    }
                }
            }
            onDone?.invoke()
        }, "BgmiPingBurst")
        thread.isDaemon = true
        thread.start()
    }

    @Synchronized
    fun stop() {
        try {
            future?.cancel(true)
        } catch (_: Exception) {
        }
        future = null
        try {
            executor?.shutdownNow()
        } catch (_: Exception) {
        }
        executor = null
    }

    @Synchronized
    fun resetDnsCache() {
        cachedHost = ""
        cachedAddress = null
    }

    private fun resolveAddress(host: String): InetAddress? {
        if (host == cachedHost && cachedAddress != null) {
            return cachedAddress
        }
        return try {
            val addr = InetAddress.getByName(host)
            cachedHost = host
            cachedAddress = addr
            addr
        } catch (_: Exception) {
            null
        }
    }

    private fun probeTcpRttMs(host: String, port: Int, timeoutMs: Int): Int {
        val address = resolveAddress(host) ?: return -1
        var socket: Socket? = null
        return try {
            socket = Socket()
            val startNs = SystemClock.elapsedRealtimeNanos()
            socket.connect(InetSocketAddress(address, port), timeoutMs)
            val elapsedMs = (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000.0
            elapsedMs.roundToInt().coerceAtLeast(1)
        } catch (_: Exception) {
            -1
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {
            }
        }
    }
}
