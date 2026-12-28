package com.nayoncodex.orbitunnel

import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

enum class TunnelState { DISCONNECTED, CONNECTING, CONNECTED, DISCONNECTING, ERROR }

data class TunnelStatus(
    val state: TunnelState = TunnelState.DISCONNECTED,
    val server: ServerConfig? = null,
    val message: String = "",
    val connectedSinceMs: Long = 0L,
    val socksPort: Int = 0
)

/** Shared observable status (service writes, UI reads). */
object TunnelManager {
    @Volatile
    var status: TunnelStatus = TunnelStatus()
        private set

    private val listeners = mutableSetOf<(TunnelStatus) -> Unit>()

    @Synchronized
    fun update(status: TunnelStatus) {
        this.status = status
        listeners.toList().forEach { it(status) }
    }

    @Synchronized
    fun addListener(listener: (TunnelStatus) -> Unit) { listeners.add(listener) }

    @Synchronized
    fun removeListener(listener: (TunnelStatus) -> Unit) { listeners.remove(listener) }
}

/**
 * Pluggable tunnel core. SSH runs on JSch; Trojan/VMess/VLESS/Shadowsocks run
 * on the native Xray core (AndroidLibXrayLite libv2ray.aar, LGPL-3.0).
 * Both expose a local SOCKS5 proxy; OrbiVpnService feeds the system TUN into
 * it via hev-socks5-tunnel, so the whole phone is routed.
 */
interface TunnelCore {
    val protocol: Protocol
    /** Blocking connect; throws with a user-readable message on failure. */
    fun connect(server: ServerConfig, socksPort: Int, prefs: Prefs, context: android.content.Context, timeoutMs: Int = 20_000)
    fun disconnect()
    val isAlive: Boolean
}

fun coreFor(protocol: Protocol): TunnelCore = when (protocol) {
    Protocol.SSH -> SshCore()
    Protocol.TROJAN, Protocol.VMESS, Protocol.VLESS, Protocol.SHADOWSOCKS ->
        XrayCore(protocol)
}

/** Native Xray core via libv2ray (AndroidLibXrayLite). */
class XrayCore(override val protocol: Protocol) : TunnelCore {
    @Volatile private var controller: libv2ray.CoreController? = null
    private val running = AtomicBoolean(false)

    override val isAlive: Boolean
        get() = running.get() && controller?.isRunning == true

    override fun connect(
        server: ServerConfig, socksPort: Int, prefs: Prefs,
        context: android.content.Context, timeoutMs: Int
    ) {
        disconnect()
        val dns = server.customDns.ifBlank { prefs.customDns }
        val config = try {
            XrayConfig.build(server, socksPort, dns)
        } catch (e: Exception) {
            throw IllegalStateException("কনফিগ তৈরি ব্যর্থ: ${e.message}")
        }
        LogStore.add("${protocol.label} কোর চালু হচ্ছে: ${server.endpoint()} (${server.network})")
        try {
            val envDir = java.io.File(context.filesDir, "xray").apply { mkdirs() }
            libv2ray.Libv2ray.initCoreEnv(envDir.absolutePath, "")
            LogStore.add("Xray কোর ভার্সন: ${libv2ray.Libv2ray.checkVersionX()}")
            val ctrl = libv2ray.Libv2ray.newCoreController(object : libv2ray.CoreCallbackHandler {
                override fun startup(): Long = 0
                override fun shutdown(): Long = 0
                override fun onEmitStatus(code: Long, message: String?): Long {
                    if (!message.isNullOrBlank()) LogStore.add("Xray: $message")
                    return 0
                }
            })
            controller = ctrl
            ctrl.startLoop(config, 0)
        } catch (e: UnsatisfiedLinkError) {
            throw IllegalStateException("নেটিভ কোর লোড হয়নি এই ডিভাইসে: ${e.message}")
        } catch (e: Exception) {
            try { controller?.stopLoop() } catch (_: Exception) {}
            controller = null
            throw IllegalStateException("${protocol.label} কানেক্ট ব্যর্থ: ${e.message}")
        }
        // Wait until the local SOCKS inbound actually accepts (bounded by timeout).
        val deadline = System.currentTimeMillis() + timeoutMs
        var socksReady = false
        while (System.currentTimeMillis() < deadline) {
            if (controller?.isRunning != true) break
            try {
                java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", socksPort), 500) }
                socksReady = true; break
            } catch (_: Exception) { Thread.sleep(250) }
        }
        if (!socksReady) {
            try { controller?.stopLoop() } catch (_: Exception) {}
            controller = null
            throw IllegalStateException("${protocol.label} কোর সময়মতো চালু হয়নি — সার্ভার/নেটওয়ার্ক দেখুন")
        }
        if (controller?.isRunning != true) {
            controller = null
            throw IllegalStateException("${protocol.label} কোর চালু হয়নি — সার্ভার তথ্য দেখুন")
        }
        running.set(true)
        LogStore.add("${protocol.label} কানেক্ট হয়েছে। SOCKS5: 127.0.0.1:$socksPort")
    }

    override fun disconnect() {
        running.set(false)
        try { controller?.stopLoop() } catch (_: Exception) {}
        controller = null
    }
}

/** TOFU host-key check: first connect pins the fingerprint, changes are rejected. */
private class TofuHostKeyRepository(
    private val prefs: Prefs,
    private val host: String,
    private val port: Int
) : HostKeyRepository {
    @Volatile var rejected: Boolean = false
        private set

    override fun check(host: String?, key: ByteArray?): Int {
        if (key == null) return HostKeyRepository.NOT_INCLUDED
        val fingerprint = fingerprint(key)
        val saved = prefs.hostFingerprint(this.host, port)
        return when {
            saved.isEmpty() -> {
                prefs.saveHostFingerprint(this.host, port, fingerprint)
                LogStore.add("হোস্ট কী পিন করা হয়েছে: ${fingerprint.take(24)}…")
                HostKeyRepository.OK
            }
            saved == fingerprint -> HostKeyRepository.OK
            else -> {
                rejected = true
                LogStore.add("সতর্কতা: হোস্ট কী বদলে গেছে — কানেকশন আটকানো হয়েছে")
                HostKeyRepository.CHANGED
            }
        }
    }

    override fun add(hostkey: HostKey?, ui: UserInfo?) {}
    override fun remove(host: String?, type: String?) {}
    override fun remove(host: String?, type: String?, key: ByteArray?) {}
    override fun getKnownHostsRepositoryID(): String = "orbitunnel-tofu"
    override fun getHostKey(): Array<HostKey> = emptyArray()
    override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()

    companion object {
        fun fingerprint(key: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(key)
            return digest.joinToString(":") { "%02x".format(it) }
        }
    }
}

class SshCore : TunnelCore {
    override val protocol: Protocol = Protocol.SSH

    @Volatile private var session: Session? = null
    @Volatile private var socksServer: Socks5Server? = null
    private val running = AtomicBoolean(false)

    override val isAlive: Boolean
        get() = running.get() && session?.isConnected == true

    override fun connect(server: ServerConfig, socksPort: Int, prefs: Prefs, context: android.content.Context, timeoutMs: Int) {
        disconnect()
        LogStore.add("SSH কানেক্ট হচ্ছে: ${server.username}@${server.endpoint()} (${Engines.describe(server)})")
        val jsch = JSch()
        val repository = TofuHostKeyRepository(prefs, server.host, server.port)
        jsch.hostKeyRepository = repository
        val newSession = jsch.getSession(server.username, server.host, server.port)
        Engines.socketFactoryFor(server, timeoutMs)?.let { newSession.setSocketFactory(it) }
        newSession.setPassword(server.password)
        newSession.setConfig("StrictHostKeyChecking", "yes")
        newSession.setConfig("PreferredAuthentications", "password")
        newSession.setConfig("ConnectTimeout", timeoutMs.toString())
        newSession.serverAliveInterval = 30_000
        newSession.serverAliveCountMax = 3
        try {
            newSession.connect(timeoutMs)
        } catch (e: Exception) {
            try { newSession.disconnect() } catch (_: Exception) {}
            if (repository.rejected) {
                throw IllegalStateException("সার্ভারের হোস্ট কী বদলে গেছে — নিরাপত্তার জন্য আটকানো হয়েছে")
            }
            throw IllegalStateException("SSH কানেক্ট ব্যর্থ: ${friendlySshError(e)}")
        }
        session = newSession
        running.set(true)
        try {
            val socks = Socks5Server(socksPort) { host, port -> openChannel(host, port) }
            socks.start()
            socksServer = socks
        } catch (e: Exception) {
            disconnect()
            throw IllegalStateException("SOCKS5 পোর্ট $socksPort খোলা যায়নি — সেটিংসে পোর্ট বদলান")
        }
        LogStore.add("SSH কানেক্ট হয়েছে। SOCKS5 প্রক্সি: 127.0.0.1:$socksPort")
    }

    private fun openChannel(host: String, port: Int): Pair<InputStream, OutputStream> {
        val current = session ?: throw IllegalStateException("SSH সেশন নেই")
        if (!current.isConnected) throw IllegalStateException("SSH সেশন বন্ধ")
        val channel = current.openChannel("direct-tcpip") as ChannelDirectTCPIP
        channel.setHost(host)
        channel.setPort(port)
        channel.setOrgIPAddress("127.0.0.1")
        channel.setOrgPort(0)
        val input = channel.inputStream
        val output = channel.outputStream
        channel.connect(10_000)
        return input to output
    }

    override fun disconnect() {
        running.set(false)
        try { socksServer?.stop() } catch (_: Exception) {}
        socksServer = null
        try { session?.disconnect() } catch (_: Exception) {}
        session = null
    }

    private fun friendlySshError(e: Exception): String {
        val msg = e.message ?: e.javaClass.simpleName
        return when {
            msg.contains("Auth fail", ignoreCase = true) -> "ইউজারনেম/পাসওয়ার্ড ভুল"
            msg.contains("timeout", ignoreCase = true) -> "সময় শেষ — হোস্ট/পোর্ট দেখুন"
            msg.contains("UnknownHost", ignoreCase = true) -> "হোস্ট পাওয়া যায়নি"
            msg.contains("Connection refused", ignoreCase = true) -> "সার্ভার কানেকশন নিচ্ছে না (পোর্ট দেখুন)"
            else -> msg
        }
    }
}

/** Minimal SOCKS5 server (no-auth, CONNECT) forwarding through SSH channels. */
class Socks5Server(
    private val port: Int,
    private val opener: (String, Int) -> Pair<InputStream, OutputStream>
) {
    @Volatile private var serverSocket: ServerSocket? = null
    private val running = AtomicBoolean(false)

    fun start() {
        val socket = ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"))
        serverSocket = socket
        running.set(true)
        thread(name = "orbitunnel-socks", isDaemon = true) {
            while (running.get()) {
                try {
                    val client = socket.accept()
                    thread(name = "orbitunnel-socks-client", isDaemon = true) {
                        handle(client)
                    }
                } catch (e: Exception) {
                    if (running.get()) LogStore.add("SOCKS accept ত্রুটি: ${e.message}")
                }
            }
        }
    }

    fun stop() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
    }

    private fun handle(client: Socket) {
        try {
            client.soTimeout = 15_000
            val input = client.getInputStream()
            val output = client.getOutputStream()
            // Greeting: VER, NMETHODS, METHODS...
            val ver = input.read()
            if (ver != 5) { client.close(); return }
            val nMethods = input.read()
            if (nMethods < 0) { client.close(); return }
            val methods = ByteArray(nMethods)
            if (!readFully(input, methods)) { client.close(); return }
            output.write(byteArrayOf(5, 0)) // no auth
            output.flush()
            // Request: VER, CMD, RSV, ATYP, ADDR, PORT
            val header = ByteArray(4)
            if (!readFully(input, header)) { client.close(); return }
            if (header[0].toInt() != 5 || header[1].toInt() != 1) { // only CONNECT
                reply(output, 7); client.close(); return
            }
            val rest = readSocksAddress(input, header[3].toInt() and 0xFF)
            if (rest == null) { reply(output, 8); client.close(); return }
            val target = Logic.parseSocksTarget(byteArrayOf(header[3]) + rest, 0)
            if (target == null) { reply(output, 1); client.close(); return }
            val (remoteIn, remoteOut) = try {
                opener(target.host, target.port)
            } catch (e: Exception) {
                reply(output, 5); client.close(); return
            }
            reply(output, 0)
            client.soTimeout = 0
            val up = thread(name = "orbitunnel-pipe-up", isDaemon = true) {
                pipe(input, remoteOut)
                try { remoteOut.close() } catch (_: Exception) {}
            }
            pipe(remoteIn, output)
            try { client.close() } catch (_: Exception) {}
            try { remoteIn.close() } catch (_: Exception) {}
            up.join(2_000)
        } catch (e: Exception) {
            try { client.close() } catch (_: Exception) {}
        }
    }

    private fun readSocksAddress(input: InputStream, atyp: Int): ByteArray? {
        return when (atyp) {
            1 -> ByteArray(6).takeIf { readFully(input, it) }
            4 -> ByteArray(18).takeIf { readFully(input, it) }
            3 -> {
                val len = input.read()
                if (len <= 0) return null
                val buf = ByteArray(1 + len + 2)
                buf[0] = len.toByte()
                if (!readFully(input, buf, 1, len + 2)) return null
                buf
            }
            else -> null
        }
    }

    private fun reply(output: OutputStream, code: Int) {
        // VER, REP, RSV, ATYP=IPv4, 0.0.0.0, port 0
        output.write(byteArrayOf(5, code.toByte(), 0, 1, 0, 0, 0, 0, 0, 0))
        output.flush()
    }

    private fun readFully(input: InputStream, buf: ByteArray, offset: Int = 0, length: Int = buf.size): Boolean {
        var read = 0
        while (read < length) {
            val n = input.read(buf, offset + read, length - read)
            if (n < 0) return false
            read += n
        }
        return true
    }

    private fun pipe(from: InputStream, to: OutputStream) {
        val buffer = ByteArray(16 * 1024)
        try {
            while (true) {
                val n = from.read(buffer)
                if (n < 0) break
                to.write(buffer, 0, n)
                to.flush()
            }
        } catch (_: Exception) {
            // peer closed
        }
    }
}
