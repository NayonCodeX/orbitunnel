package com.nayoncodex.orbitunnel

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import kotlin.concurrent.thread

/**
 * Runs the tunnel core in the foreground and routes the whole phone through
 * it: TUN interface -> hev-socks5-tunnel -> local SOCKS5 -> SSH/Xray core.
 * Our own package is excluded from the TUN so core sockets never loop.
 */
class OrbiVpnService : VpnService() {

    @Volatile private var core: TunnelCore? = null
    @Volatile private var tunFd: android.os.ParcelFileDescriptor? = null
    @Volatile private var worker: Thread? = null
    @Volatile private var stopRequested = false
    @Volatile private var networkChanged = false
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                disconnect(userInitiated = true)
                return START_NOT_STICKY
            }
            ACTION_CONNECT -> {
                val serverId = intent.getStringExtra(EXTRA_SERVER_ID) ?: ""
                connect(serverId)
            }
        }
        return START_STICKY
    }

    private fun connect(serverId: String) {
        if (worker?.isAlive == true) return
        stopRequested = false
        val prefs = Prefs(this)
        val server = ServerStore(this).load().firstOrNull { it.id == serverId }
        if (server == null) {
            TunnelManager.update(TunnelStatus(TunnelState.ERROR, message = "সার্ভার পাওয়া যায়নি"))
            stopSelf()
            return
        }
        startForeground(NOTIFICATION_ID, buildNotification("কানেক্ট হচ্ছে… ${server.name}"))
        TunnelManager.update(
            TunnelStatus(TunnelState.CONNECTING, server = server, message = "কানেক্ট হচ্ছে…")
        )
        worker = thread(name = "orbitunnel-core") {
            val maxAttempts = if (prefs.autoReconnect) 3 else 1
            var attempt = 0
            var lastError: String? = null
            while (!stopRequested && attempt < maxAttempts) {
                attempt++
                try {
                    val newCore = coreFor(server.protocol)
                    core = newCore
                    newCore.connect(server, prefs.socksPort, prefs, this, prefs.connectTimeoutSec * 1000)
                    startTun(server, prefs)
                    lastError = null
                    TunnelManager.update(
                        TunnelStatus(
                            state = TunnelState.CONNECTED,
                            server = server,
                            message = "কানেক্ট হয়েছে",
                            connectedSinceMs = System.currentTimeMillis(),
                            socksPort = prefs.socksPort
                        )
                    )
                    updateNotification("কানেক্টেড — ${server.name} (${server.protocol.label})")
                    recordSuccess(server)
                    registerNetworkCallback()
                    if (server.udpGwPort > 0) {
                        // UDPGW lifecycle check (UDP itself rides TUN->SOCKS5).
                        val check = Diagnostics.udpGwCheck(server)
                        LogStore.add("${check.name}: ${check.detail}")
                    }
                    // Watchdog: if the session drops, reconnect or report.
                    while (!stopRequested && !networkChanged && newCore.isAlive && tunAlive()) {
                        Thread.sleep(2_000)
                    }
                    if (!stopRequested) {
                        LogStore.add(if (networkChanged) "নেটওয়ার্ক বদলেছে — আবার কানেক্ট হচ্ছে" else "টানেল সংযোগ ছিন্ন হয়েছে")
                        networkChanged = false
                        lastError = "সংযোগ ছিন্ন হয়েছে"
                        try { newCore.disconnect() } catch (_: Exception) {}
                        if (attempt < maxAttempts) {
                            TunnelManager.update(
                                TunnelStatus(TunnelState.CONNECTING, server = server, message = "আবার কানেক্ট হচ্ছে…")
                            )
                            Thread.sleep(Logic.reconnectDelayMs(attempt))
                        }
                    }
                } catch (e: Exception) {
                    lastError = e.message ?: "কানেক্ট ব্যর্থ"
                    LogStore.add("ত্রুটি: $lastError")
                    try { core?.disconnect() } catch (_: Exception) {}
                    stopTun()
                    if (!stopRequested && attempt < maxAttempts) {
                        TunnelManager.update(
                            TunnelStatus(TunnelState.CONNECTING, server = server, message = "আবার চেষ্টা হচ্ছে ($attempt/$maxAttempts)…")
                        )
                        try { Thread.sleep(Logic.reconnectDelayMs(attempt)) } catch (_: InterruptedException) {}
                    } else {
                        break
                    }
                }
            }
            unregisterNetworkCallback()
            if (!stopRequested && lastError != null) {
                HistoryStore(this).add(server.name, "ব্যর্থ: $lastError")
            }
            if (!stopRequested) {
                TunnelManager.update(
                    TunnelStatus(
                        state = if (lastError == null) TunnelState.DISCONNECTED else TunnelState.ERROR,
                        server = server,
                        message = lastError ?: "বন্ধ হয়েছে"
                    )
                )
            }
            stopTun()
            core = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun disconnect(userInitiated: Boolean) {
        stopRequested = true
        TunnelManager.update(
            TunnelManager.status.copy(state = TunnelState.DISCONNECTING, message = "বন্ধ হচ্ছে…")
        )
        thread(name = "orbitunnel-stop") {
            stopTun()
            try { core?.disconnect() } catch (_: Exception) {}
            core = null
            if (userInitiated) LogStore.add("ব্যবহারকারী টানেল বন্ধ করেছেন")
            TunnelManager.update(TunnelStatus(TunnelState.DISCONNECTED, message = "বন্ধ"))
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onRevoke() {
        // System revoked VPN permission (another VPN app took over).
        LogStore.add("সিস্টেম VPN অনুমতি ফিরিয়ে নিয়েছে")
        disconnect(userInitiated = false)
        super.onRevoke()
    }

    override fun onDestroy() {
        stopRequested = true
        unregisterNetworkCallback()
        stopTun()
        try { core?.disconnect() } catch (_: Exception) {}
        core = null
        super.onDestroy()
    }


    /** Persists last-connected time/count + history entry on real success. */
    private fun recordSuccess(server: ServerConfig) {
        try {
            val store = ServerStore(this)
            val updated = store.load().map {
                if (it.id == server.id) it.copy(
                    lastConnectedAt = System.currentTimeMillis(),
                    connectCount = it.connectCount + 1
                ) else it
            }
            store.save(updated)
            HistoryStore(this).add(server.name, "কানেক্ট হয়েছে (${server.protocol.label})")
        } catch (_: Exception) {}
    }

    /**
     * Watches underlying (non-VPN) networks; a change while connected
     * restarts the tunnel instead of leaving a dead session.
     */
    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        try {
            val cm = getSystemService(ConnectivityManager::class.java) ?: return
            val callback = object : ConnectivityManager.NetworkCallback() {
                private var first = true
                override fun onAvailable(network: Network) {
                    if (first) { first = false; return }
                    if (!stopRequested && TunnelManager.status.state == TunnelState.CONNECTED) {
                        networkChanged = true
                    }
                }
                override fun onLost(network: Network) {
                    if (!stopRequested && TunnelManager.status.state == TunnelState.CONNECTED) {
                        networkChanged = true
                    }
                }
            }
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .build()
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
        } catch (_: Exception) {}
    }

    private fun unregisterNetworkCallback() {
        try {
            val cm = getSystemService(ConnectivityManager::class.java)
            networkCallback?.let { cm?.unregisterNetworkCallback(it) }
        } catch (_: Exception) {}
        networkCallback = null
    }

    private fun tunAlive(): Boolean = try {
        tunFd != null && hev.htproxy.TProxyService.TProxyIsRunning()
    } catch (e: Throwable) { false }

    /** Establishes TUN and starts hev-socks5-tunnel feeding the local SOCKS5. */
    private fun startTun(server: ServerConfig, prefs: Prefs) {
        stopTun()
        val dns = server.customDns.ifBlank { prefs.customDns }.ifBlank { "8.8.8.8" }
        val builder = Builder()
            .setSession("OrbiTunnel — ${server.name}")
            .setMtu(8500)
            .addAddress("198.18.0.1", 32)
            .addRoute("0.0.0.0", 0)
            .addDnsServer(dns)
        try { builder.addDisallowedApplication(packageName) } catch (_: Exception) {}
        val fd = builder.establish()
            ?: throw IllegalStateException("VPN TUN তৈরি হয়নি — অনুমতি আবার দিন")
        tunFd = fd
        val configFile = java.io.File(filesDir, "hev.yml")
        configFile.writeText(XrayConfig.hevConfig(prefs.socksPort))
        val started = try {
            hev.htproxy.TProxyService.TProxyStartService(configFile.absolutePath, fd.fd)
        } catch (e: Throwable) {
            throw IllegalStateException("TUN কোর লোড হয়নি এই ডিভাইসে: ${e.message}")
        }
        if (!started) {
            stopTun()
            throw IllegalStateException("TUN ফরওয়ার্ডার চালু হয়নি")
        }
        LogStore.add("TUN চালু — পুরো ফোনের ট্রাফিক টানেলে যাচ্ছে (DNS $dns)")
    }

    private fun stopTun() {
        try { hev.htproxy.TProxyService.TProxyStopService() } catch (_: Throwable) {}
        try { tunFd?.close() } catch (_: Exception) {}
        tunFd = null
    }

    private fun buildNotification(text: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "OrbiTunnel", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, OrbiVpnService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        return builder
            .setContentTitle("OrbiTunnel")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_orbit)
            .setContentIntent(openIntent)
            .addAction(
                Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_power),
                    "বন্ধ করুন", stopIntent
                ).build()
            )
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    companion object {
        const val ACTION_CONNECT = "com.nayoncodex.orbitunnel.CONNECT"
        const val ACTION_DISCONNECT = "com.nayoncodex.orbitunnel.DISCONNECT"
        const val EXTRA_SERVER_ID = "server_id"
        private const val CHANNEL_ID = "orbitunnel"
        private const val NOTIFICATION_ID = 42
    }
}
