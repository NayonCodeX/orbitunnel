package com.nayoncodex.orbitunnel

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.cert.X509Certificate
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Honest diagnostics: every check really runs; failures say why.
 * UDPGW here is a reachability/lifecycle check only — UDP traffic itself
 * already rides the TUN -> SOCKS5 path (hev udp:'udp').
 */
object Diagnostics {

    data class Check(val name: String, val ok: Boolean, val detail: String)

    /** Blocking; call from a background thread. */
    fun run(server: ServerConfig?, timeoutMs: Int = 6000): List<Check> {
        val checks = mutableListOf<Check>()

        // Native cores present?
        checks += try {
            Class.forName("libv2ray.Libv2ray")
            Check("Xray নেটিভ কোর", true, "লোড হয়েছে")
        } catch (_: Throwable) {
            Check("Xray নেটিভ কোর", false, "পাওয়া যায়নি (CI বিল্ডে আসে)")
        }
        checks += try {
            System.loadLibrary("hev-socks5-tunnel")
            Check("TUN কোর (hev)", true, "লোড হয়েছে")
        } catch (_: Throwable) {
            Check("TUN কোর (hev)", false, "এই ডিভাইসে লোড হয়নি")
        }

        if (server == null) {
            checks += Check("সার্ভার", false, "কোনো সার্ভার বাছা নেই")
            return checks
        }

        val validation = Logic.validate(server)
        checks += Check(
            "কনফিগ যাচাই", validation == null,
            validation ?: "${server.name} • ${server.protocol.label} • ${Engines.describe(server)}"
        )

        // DNS resolution
        val resolved = try {
            val addr = InetAddress.getByName(server.host)
            checks += Check("DNS রেজল্ভ", true, "${server.host} → ${addr.hostAddress}")
            addr
        } catch (e: Exception) {
            checks += Check("DNS রেজল্ভ", false, e.message ?: "ব্যর্থ")
            null
        }

        // TCP reachability + latency
        if (resolved != null) {
            val started = System.currentTimeMillis()
            try {
                Socket().use { it.connect(InetSocketAddress(resolved, server.port), timeoutMs) }
                val ms = System.currentTimeMillis() - started
                checks += Check("TCP পৌঁছানো", true, Logic.latencyLabel(ms))
            } catch (e: Exception) {
                checks += Check("TCP পৌঁছানো", false, e.message ?: "ব্যর্থ")
            }
        }

        // TLS handshake (Trojan / ssl inject / tls security)
        val wantsTls = server.protocol == Protocol.TROJAN ||
            server.injectMethod.lowercase() in setOf("ssl", "tls") ||
            server.security.equals("tls", true)
        if (wantsTls && resolved != null) {
            checks += tlsCheck(server, resolved, timeoutMs)
        }

        // HTTP CONNECT proxy probe
        if (server.injectMethod.lowercase() in setOf("http", "proxy", "http-connect", "connect")) {
            checks += try {
                HttpConnectSocketFactory(server.proxyHost, server.proxyPort, timeoutMs)
                    .createSocket(server.host, server.port).use { }
                Check("HTTP CONNECT প্রক্সি", true, "${server.proxyHost}:${server.proxyPort} কাজ করছে")
            } catch (e: Exception) {
                Check("HTTP CONNECT প্রক্সি", false, e.message ?: "ব্যর্থ")
            }
        }

        // WebSocket upgrade probe
        if (server.injectMethod.lowercase() in setOf("websocket", "ws") ||
            server.network.equals("ws", true)) {
            checks += try {
                WebSocketSocketFactory(
                    server.hostHeader.ifBlank { server.host },
                    server.path.ifBlank { "/" },
                    server.security.equals("tls", true) || server.port == 443,
                    server.sni.ifBlank { server.host }, timeoutMs
                ).createSocket(server.host, server.port).use { }
                Check("WebSocket আপগ্রেড", true, "101 Switching Protocols পেয়েছে")
            } catch (e: Exception) {
                Check("WebSocket আপগ্রেড", false, e.message ?: "ব্যর্থ")
            }
        }

        // Payload template (preview only)
        if (server.payload.isNotBlank()) {
            val result = Payload.preview(
                server.payload, server.host, server.port, server.protocol.label)
            checks += Check("Payload টেমপ্লেট", result.ok, result.message)
        }

        // UDPGW reachability (TCP probe of the gateway port)
        if (server.udpGwPort > 0) {
            checks += udpGwCheck(server, timeoutMs)
        }

        return checks
    }

    private fun tlsCheck(server: ServerConfig, addr: InetAddress, timeoutMs: Int): Check {
        return try {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val socket = factory.createSocket() as SSLSocket
            socket.connect(InetSocketAddress(addr, server.port), timeoutMs)
            socket.soTimeout = timeoutMs
            val sni = server.sni.ifBlank { server.host }
            val params = socket.sslParameters
            if (!sni.all { it.isDigit() || it == '.' }) {
                params.serverNames = listOf(SNIHostName(sni))
            }
            params.endpointIdentificationAlgorithm = "HTTPS"
            socket.sslParameters = params
            socket.startHandshake()
            val cert = socket.session.peerCertificates.firstOrNull() as? X509Certificate
            val expiry = cert?.notAfter?.let {
                java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(it)
            } ?: "?"
            val proto = socket.session.protocol
            socket.close()
            Check("SSL/TLS হ্যান্ডশেক", true, "$proto • সার্টিফিকেট মেয়াদ $expiry")
        } catch (e: Exception) {
            Check("SSL/TLS হ্যান্ডশেক", false, e.message ?: "ব্যর্থ")
        }
    }

    /** UDPGW gateway reachability; lifecycle monitored while connected. */
    fun udpGwCheck(server: ServerConfig, timeoutMs: Int = 5000): Check {
        val started = System.currentTimeMillis()
        return try {
            Socket().use {
                it.connect(InetSocketAddress(server.host, server.udpGwPort), timeoutMs)
            }
            val ms = System.currentTimeMillis() - started
            Check("UDPGW গেটওয়ে", true, "${server.host}:${server.udpGwPort} পৌঁছানো যায় ($ms ms)")
        } catch (e: Exception) {
            Check("UDPGW গেটওয়ে", false,
                "${server.host}:${server.udpGwPort} পৌঁছানো যাচ্ছে না — UDP TUN পথেই যাবে")
        }
    }
}
