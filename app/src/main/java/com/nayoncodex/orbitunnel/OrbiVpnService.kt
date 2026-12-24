package com.nayoncodex.orbitunnel

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import kotlin.concurrent.thread

/**
 * Runs the tunnel core in the foreground.
 *
 * Honest scope (v1): the SSH core opens a real encrypted SSH session and a
 * local SOCKS5 proxy (127.0.0.1). The VpnService permission flow is wired so
 * system-wide TUN routing can be added with a native core later; until then
 * we deliberately do NOT establish a TUN interface, because a TUN without a
 * packet forwarder would black-hole the phone's traffic.
 */
class OrbiVpnService : VpnService() {

    @Volatile private var core: TunnelCore? = null
    @Volatile private var worker: Thread? = null
    @Volatile private var stopRequested = false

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
                    newCore.connect(server, prefs.socksPort, prefs)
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
                    // Watchdog: if the session drops, reconnect or report.
                    while (!stopRequested && newCore.isAlive) {
                        Thread.sleep(2_000)
                    }
                    if (!stopRequested) {
                        LogStore.add("টানেল সংযোগ ছিন্ন হয়েছে")
                        lastError = "সংযোগ ছিন্ন হয়েছে"
                        try { newCore.disconnect() } catch (_: Exception) {}
                        if (attempt < maxAttempts) {
                            TunnelManager.update(
                                TunnelStatus(TunnelState.CONNECTING, server = server, message = "আবার কানেক্ট হচ্ছে…")
                            )
                            Thread.sleep(3_000)
                        }
                    }
                } catch (e: Exception) {
                    lastError = e.message ?: "কানেক্ট ব্যর্থ"
                    LogStore.add("ত্রুটি: $lastError")
                    try { core?.disconnect() } catch (_: Exception) {}
                    if (!stopRequested && attempt < maxAttempts &&
                        server.protocol == Protocol.SSH
                    ) {
                        TunnelManager.update(
                            TunnelStatus(TunnelState.CONNECTING, server = server, message = "আবার চেষ্টা হচ্ছে ($attempt/$maxAttempts)…")
                        )
                        try { Thread.sleep(3_000) } catch (_: InterruptedException) {}
                    } else {
                        break
                    }
                }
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
        try { core?.disconnect() } catch (_: Exception) {}
        core = null
        super.onDestroy()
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
