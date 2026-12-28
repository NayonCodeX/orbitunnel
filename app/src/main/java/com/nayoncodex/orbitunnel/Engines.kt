package com.nayoncodex.orbitunnel

import com.jcraft.jsch.SocketFactory
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Real transport engines for SSH (authorized servers only):
 *  - ssl:           SSH inside a TLS connection (SNI = server.sni or host)
 *  - http / proxy:  SSH through an HTTP CONNECT proxy you configure
 *  - websocket:     SSH inside a WebSocket (RFC 6455 client, binary frames)
 * Xray protocols already support TLS/WebSocket natively in the core.
 * Payload templates are config-only (see Payload.kt) and never sent.
 */
object Engines {

    fun socketFactoryFor(server: ServerConfig, timeoutMs: Int): SocketFactory? =
        when (server.injectMethod.lowercase().trim()) {
            "", "direct" -> null
            "ssl", "tls" -> TlsSocketFactory(server.sni.ifBlank { server.host }, timeoutMs)
            "http", "proxy", "http-connect", "connect" -> {
                require(server.proxyHost.isNotBlank() && server.proxyPort in 1..65535) {
                    "HTTP CONNECT-এর জন্য Proxy Host/Port দিন"
                }
                HttpConnectSocketFactory(server.proxyHost, server.proxyPort, timeoutMs)
            }
            "websocket", "ws" -> WebSocketSocketFactory(
                server.hostHeader.ifBlank { server.host },
                server.path.ifBlank { "/" },
                server.security.equals("tls", true) || server.port == 443,
                server.sni.ifBlank { server.host },
                timeoutMs
            )
            "payload" -> throw IllegalStateException(
                "Payload মোড শুধু কনফিগ/প্রিভিউ — OrbiTunnel payload পাঠায় না"
            )
            else -> throw IllegalStateException("অজানা Inject Method: ${server.injectMethod}")
        }

    fun describe(server: ServerConfig): String =
        when (server.injectMethod.lowercase().trim()) {
            "", "direct" -> "Direct"
            "ssl", "tls" -> "SSH over SSL/TLS"
            "http", "proxy", "http-connect", "connect" -> "SSH over HTTP CONNECT"
            "websocket", "ws" -> "SSH over WebSocket"
            "payload" -> "Payload (শুধু কনফিগ)"
            else -> server.injectMethod
        }
}

/** TLS-wrapped socket with SNI + hostname verification (system trust store). */
class TlsSocketFactory(
    private val sni: String,
    private val timeoutMs: Int
) : SocketFactory {
    override fun createSocket(host: String, port: Int): Socket {
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val socket = factory.createSocket() as SSLSocket
        socket.connect(InetSocketAddress(host, port), timeoutMs)
        socket.soTimeout = timeoutMs
        val params: SSLParameters = socket.sslParameters
        if (sni.isNotBlank() && !sni.all { it.isDigit() || it == '.' }) {
            params.serverNames = listOf(SNIHostName(sni))
        }
        params.endpointIdentificationAlgorithm = "HTTPS"
        socket.sslParameters = params
        socket.startHandshake()
        socket.soTimeout = 0
        LogStore.add("SSL/TLS হ্যান্ডশেক হয়েছে (${socket.session.protocol}, SNI $sni)")
        return socket
    }

    override fun getInputStream(socket: Socket): InputStream = socket.getInputStream()
    override fun getOutputStream(socket: Socket): OutputStream = socket.getOutputStream()
}

/** HTTP CONNECT tunnel through a user-configured proxy. */
class HttpConnectSocketFactory(
    private val proxyHost: String,
    private val proxyPort: Int,
    private val timeoutMs: Int
) : SocketFactory {
    override fun createSocket(host: String, port: Int): Socket {
        val socket = Socket()
        socket.connect(InetSocketAddress(proxyHost, proxyPort), timeoutMs)
        socket.soTimeout = timeoutMs
        val out = socket.getOutputStream()
        val request = "CONNECT $host:$port HTTP/1.1\r\nHost: $host:$port\r\n" +
            "Proxy-Connection: keep-alive\r\nUser-Agent: OrbiTunnel/1.2.0\r\n\r\n"
        out.write(request.toByteArray(Charsets.US_ASCII))
        out.flush()
        val statusLine = readLine(socket.getInputStream())
            ?: throw IllegalStateException("HTTP CONNECT: প্রক্সি সাড়া দেয়নি")
        // Drain remaining headers.
        while (true) {
            val line = readLine(socket.getInputStream()) ?: break
            if (line.isEmpty()) break
        }
        val code = statusLine.split(" ").getOrNull(1)?.toIntOrNull() ?: 0
        if (code !in 200..299) {
            try { socket.close() } catch (_: Exception) {}
            throw IllegalStateException("HTTP CONNECT ব্যর্থ: $statusLine")
        }
        socket.soTimeout = 0
        LogStore.add("HTTP CONNECT হয়েছে ($proxyHost:$proxyPort → $host:$port)")
        return socket
    }

    private fun readLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b < 0) return if (buf.size() == 0) null else buf.toString("US-ASCII")
            if (prev == '\r'.code && b == '\n'.code) {
                val bytes = buf.toByteArray()
                return String(bytes, 0, bytes.size - 1, Charsets.US_ASCII)
            }
            buf.write(b)
            prev = b
            if (buf.size() > 8192) throw IllegalStateException("HTTP CONNECT: হেডার অনেক বড়")
        }
    }

    override fun getInputStream(socket: Socket): InputStream = socket.getInputStream()
    override fun getOutputStream(socket: Socket): OutputStream = socket.getOutputStream()
}

/**
 * Minimal RFC 6455 WebSocket client presented as a Socket for JSch.
 * Binary frames, client masking, ping->pong, fragmentation reassembly.
 */
class WebSocketSocketFactory(
    private val hostHeader: String,
    private val path: String,
    private val useTls: Boolean,
    private val sni: String,
    private val timeoutMs: Int
) : SocketFactory {
    override fun createSocket(host: String, port: Int): Socket {
        val raw: Socket = if (useTls) {
            TlsSocketFactory(sni, timeoutMs).createSocket(host, port)
        } else {
            Socket().apply { connect(InetSocketAddress(host, port), timeoutMs) }
        }
        raw.soTimeout = timeoutMs
        val keyBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val key = Base64.getEncoder().encodeToString(keyBytes)
        val request = "GET $path HTTP/1.1\r\nHost: $hostHeader\r\n" +
            "Upgrade: websocket\r\nConnection: Upgrade\r\n" +
            "Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n" +
            "User-Agent: OrbiTunnel/1.2.0\r\n\r\n"
        raw.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
        raw.getOutputStream().flush()
        val headers = readHeaders(raw.getInputStream())
        if (!headers.startsWith("HTTP/1.1 101") && !headers.startsWith("HTTP/1.0 101")) {
            try { raw.close() } catch (_: Exception) {}
            throw IllegalStateException(
                "WebSocket আপগ্রেড ব্যর্থ: ${headers.lineSequence().firstOrNull() ?: "সাড়া নেই"}"
            )
        }
        val expectedAccept = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1")
                .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII))
        )
        val accept = headers.lineSequence()
            .firstOrNull { it.startsWith("Sec-WebSocket-Accept:", true) }
            ?.substringAfter(":")?.trim()
        if (accept != expectedAccept) {
            try { raw.close() } catch (_: Exception) {}
            throw IllegalStateException("WebSocket Accept যাচাই ব্যর্থ")
        }
        raw.soTimeout = 0
        LogStore.add("WebSocket কানেক্ট হয়েছে ($host:$port$path${if (useTls) ", TLS" else ""})")
        return WsSocket(raw)
    }

    private fun readHeaders(input: InputStream): String {
        val buf = ByteArrayOutputStream()
        val end = byteArrayOf(13, 10, 13, 10)
        var matched = 0
        while (buf.size() < 16384) {
            val b = input.read()
            if (b < 0) break
            buf.write(b)
            matched = if (b.toByte() == end[matched]) matched + 1 else if (b == 13) 1 else 0
            if (matched == 4) break
        }
        return buf.toString("US-ASCII")
    }

    override fun getInputStream(socket: Socket): InputStream = socket.getInputStream()
    override fun getOutputStream(socket: Socket): OutputStream = socket.getOutputStream()
}

/** Socket facade over WebSocket binary frames. */
class WsSocket(private val raw: Socket) : Socket() {
    private val pipeIn = PipedInputStream(64 * 1024)
    private val pipeOut = PipedOutputStream(pipeIn)
    @Volatile private var closed = false
    private val writeLock = Any()
    private val random = SecureRandom()

    private val reader = Thread({
        try {
            val input = raw.getInputStream()
            while (!closed) {
                val frame = readFrame(input) ?: break
                when (frame.opcode) {
                    0x1, 0x2, 0x0 -> { pipeOut.write(frame.payload); pipeOut.flush() }
                    0x9 -> sendFrame(0xA, frame.payload) // ping -> pong
                    0x8 -> break
                }
            }
        } catch (_: Exception) {
        } finally {
            try { pipeOut.close() } catch (_: Exception) {}
        }
    }, "orbitunnel-ws-reader").apply { isDaemon = true; start() }

    private data class Frame(val opcode: Int, val payload: ByteArray)

    private fun readFrame(input: InputStream): Frame? {
        val b0 = input.read(); if (b0 < 0) return null
        val b1 = input.read(); if (b1 < 0) return null
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var len = (b1 and 0x7F).toLong()
        if (len == 126L) {
            len = ((readByte(input) shl 8) or readByte(input)).toLong()
        } else if (len == 127L) {
            len = 0
            repeat(8) { len = (len shl 8) or readByte(input).toLong() }
        }
        if (len < 0 || len > 16 * 1024 * 1024) return null
        val mask = if (masked) ByteArray(4) { readByte(input).toByte() } else null
        val payload = ByteArray(len.toInt())
        var read = 0
        while (read < payload.size) {
            val n = input.read(payload, read, payload.size - read)
            if (n < 0) return null
            read += n
        }
        if (mask != null) {
            for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
        }
        return Frame(opcode, payload)
    }

    private fun readByte(input: InputStream): Int {
        val b = input.read()
        if (b < 0) throw java.io.EOFException()
        return b
    }

    private fun sendFrame(opcode: Int, payload: ByteArray) {
        synchronized(writeLock) {
            val out = raw.getOutputStream()
            val mask = ByteArray(4).also { random.nextBytes(it) }
            val header = ByteArrayOutputStream()
            header.write(0x80 or opcode)
            when {
                payload.size < 126 -> header.write(0x80 or payload.size)
                payload.size <= 0xFFFF -> {
                    header.write(0x80 or 126)
                    header.write(payload.size shr 8); header.write(payload.size)
                }
                else -> {
                    header.write(0x80 or 127)
                    for (i in 7 downTo 0) header.write((payload.size.toLong() shr (i * 8)).toInt())
                }
            }
            header.write(mask)
            out.write(header.toByteArray())
            val masked = ByteArray(payload.size) {
                (payload[it].toInt() xor mask[it % 4].toInt()).toByte()
            }
            out.write(masked)
            out.flush()
        }
    }

    private val wsOut = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()))
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (closed) throw java.io.IOException("WebSocket বন্ধ")
            // Chunk to keep frames modest for small phones.
            var pos = off
            val end = off + len
            while (pos < end) {
                val chunk = minOf(16 * 1024, end - pos)
                sendFrame(0x2, b.copyOfRange(pos, pos + chunk))
                pos += chunk
            }
        }
        override fun flush() {}
        override fun close() = this@WsSocket.close()
    }

    override fun getInputStream(): InputStream = pipeIn
    override fun getOutputStream(): OutputStream = wsOut
    override fun getInetAddress(): InetAddress? = raw.inetAddress
    override fun getPort(): Int = raw.port
    override fun getLocalAddress(): InetAddress? = raw.localAddress
    override fun getLocalPort(): Int = raw.localPort
    override fun isConnected(): Boolean = !closed && raw.isConnected
    override fun isClosed(): Boolean = closed
    override fun setSoTimeout(timeout: Int) { raw.soTimeout = timeout }
    override fun getSoTimeout(): Int = raw.soTimeout
    override fun setTcpNoDelay(on: Boolean) { raw.tcpNoDelay = on }
    override fun getTcpNoDelay(): Boolean = raw.tcpNoDelay
    override fun setKeepAlive(on: Boolean) { raw.keepAlive = on }
    override fun shutdownInput() { try { pipeIn.close() } catch (_: Exception) {} }
    override fun shutdownOutput() {
        try { sendFrame(0x8, ByteArray(0)) } catch (_: Exception) {}
    }
    override fun close() {
        if (closed) return
        closed = true
        try { sendFrame(0x8, ByteArray(0)) } catch (_: Exception) {}
        try { pipeOut.close() } catch (_: Exception) {}
        try { raw.close() } catch (_: Exception) {}
    }
}
