package com.nayoncodex.orbitunnel

import java.util.UUID

enum class Protocol(val label: String) {
    SSH("SSH"), TROJAN("Trojan"), VMESS("VMess"), VLESS("VLESS"), SHADOWSOCKS("Shadowsocks");

    companion object {
        fun fromName(name: String?): Protocol =
            values().firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) } ?: SSH
    }
}

data class ServerConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val host: String,
    val port: Int,
    val username: String = "",
    val password: String = "",
    val protocol: Protocol = Protocol.SSH,
    val sni: String = "",
    val note: String = "",
    // Advanced / tunnel-app fields (stored + import/export; core use varies)
    val encryptionMethod: String = "",   // Shadowsocks cipher
    val slowDnsNs: String = "",          // SlowDNS nameserver (NS)
    val slowDnsServer: String = "",      // SlowDNS DNS server IP
    val payload: String = "",            // HTTP inject payload template
    val proxyHost: String = "",          // inject proxy host
    val proxyPort: Int = 0,              // inject proxy port
    val injectMethod: String = "",       // e.g. direct / proxy / ssl
    val udpGwPort: Int = 0,              // UDPGW port (e.g. 7300)
    val customDns: String = "",          // custom DNS server
    val expiryDate: String = "",         // yyyy-MM-dd, empty = no expiry
    val lockHash: String = ""            // SHA-256(salt:password) when config locked
) {
    fun endpoint(): String = "$host:$port"
    fun defaultPort(): Int = when (protocol) {
        Protocol.SSH -> 22
        Protocol.TROJAN, Protocol.VMESS, Protocol.VLESS, Protocol.SHADOWSOCKS -> 443
    }
    val isLocked: Boolean get() = lockHash.isNotBlank()
}

object Logic {

    /** Returns a Bengali error message, or null when the config is valid. */
    fun validate(server: ServerConfig): String? {
        if (server.name.isBlank()) return "সার্ভারের নাম দিন"
        if (server.host.isBlank()) return "হোস্ট / IP দিন"
        if (server.host.any { it.isWhitespace() }) return "হোস্টে স্পেস থাকতে পারবে না"
        if (server.port !in 1..65535) return "পোর্ট 1–65535 এর মধ্যে দিন"
        when (server.protocol) {
            Protocol.SSH -> {
                if (server.username.isBlank()) return "SSH ইউজারনেম দিন"
                if (server.password.isEmpty()) return "SSH পাসওয়ার্ড দিন"
            }
            Protocol.TROJAN -> if (server.password.isEmpty()) return "Trojan পাসওয়ার্ড দিন"
            Protocol.VMESS -> if (server.password.isBlank()) return "VMess UUID দিন"
            Protocol.VLESS -> if (server.password.isBlank()) return "VLESS UUID দিন"
            Protocol.SHADOWSOCKS -> if (server.password.isEmpty()) return "Shadowsocks পাসওয়ার্ড দিন"
        }
        if (server.proxyPort !in 0..65535) return "প্রক্সি পোর্ট ঠিক দিন"
        if (server.udpGwPort !in 0..65535) return "UDPGW পোর্ট ঠিক দিন"
        if (server.expiryDate.isNotBlank() && parseExpiry(server.expiryDate) == null) {
            return "মেয়াদের তারিখ yyyy-MM-dd ফরম্যাটে দিন"
        }
        return null
    }

    fun isNewer(remoteCode: Int, localCode: Int): Boolean = remoteCode > localCode

    fun formatDuration(ms: Long): String {
        if (ms < 0) return "00:00:00"
        val totalSec = ms / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return "%02d:%02d:%02d".format(h, m, s)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 0) return "0 B"
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var i = -1
        while (value >= 1024 && i < units.lastIndex) {
            value /= 1024; i++
        }
        return "%.1f %s".format(value, units[i])
    }

    /** bytes/sec -> human speed, e.g. "1.2 MB/s" */
    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0) return "0 B/s"
        return formatBytes(bytesPerSec) + "/s"
    }

    fun maskPassword(password: String): String =
        if (password.isEmpty()) "—" else "•".repeat(minOf(password.length, 10))

    /** Parses yyyy-MM-dd to epoch ms (UTC midnight), or null. */
    fun parseExpiry(date: String): Long? {
        val parts = date.trim().split("-")
        if (parts.size != 3) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val d = parts[2].toIntOrNull() ?: return null
        if (y !in 2020..2100 || m !in 1..12 || d !in 1..31) return null
        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
        cal.isLenient = false
        return try {
            cal.clear(); cal.set(y, m - 1, d)
            cal.timeInMillis
        } catch (e: Exception) { null }
    }

    /** Whole days left until expiry (negative = expired), null when no expiry. */
    fun daysLeft(expiryDate: String, nowMs: Long): Long? {
        val expiry = parseExpiry(expiryDate) ?: return null
        val dayMs = 24L * 3600_000L
        // Expiry date itself is the last valid day (0 = expires today).
        val todayUtc = Math.floorDiv(nowMs, dayMs) * dayMs
        return Math.floorDiv(expiry - todayUtc, dayMs)
    }

    fun isExpired(expiryDate: String, nowMs: Long): Boolean =
        (daysLeft(expiryDate, nowMs) ?: 1L) < 0

    // ---------- Config lock (password) ----------

    fun lockHashFor(password: String, salt: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$salt:$password".toByteArray(Charsets.UTF_8))
        return salt + ":" + digest.joinToString("") { "%02x".format(it) }
    }

    fun newLockHash(password: String): String {
        val saltBytes = ByteArray(8)
        java.security.SecureRandom().nextBytes(saltBytes)
        val salt = saltBytes.joinToString("") { "%02x".format(it) }
        return lockHashFor(password, salt)
    }

    fun verifyLock(lockHash: String, password: String): Boolean {
        val salt = lockHash.substringBefore(":", "")
        if (salt.isEmpty()) return false
        return lockHashFor(password, salt) == lockHash
    }

    /**
     * Password-locked export: AES-256-GCM with PBKDF2 key.
     * Format: ORBILOCK1.<b64 salt>.<b64 iv>.<b64 cipher>
     */
    fun lockExport(plainJson: String, password: String): String {
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            javax.crypto.Cipher.ENCRYPT_MODE, deriveKey(password, salt),
            javax.crypto.spec.GCMParameterSpec(128, iv)
        )
        val encrypted = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        val enc = java.util.Base64.getUrlEncoder().withoutPadding()
        return "ORBILOCK1." + enc.encodeToString(salt) + "." +
            enc.encodeToString(iv) + "." + enc.encodeToString(encrypted)
    }

    /** Returns decrypted JSON, or null on wrong password / bad format. */
    fun unlockExport(locked: String, password: String): String? {
        val parts = locked.trim().split(".")
        if (parts.size != 4 || parts[0] != "ORBILOCK1") return null
        return try {
            val dec = java.util.Base64.getUrlDecoder()
            val salt = dec.decode(parts[1]); val iv = dec.decode(parts[2])
            val data = dec.decode(parts[3])
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                javax.crypto.Cipher.DECRYPT_MODE, deriveKey(password, salt),
                javax.crypto.spec.GCMParameterSpec(128, iv)
            )
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (e: Exception) { null }
    }

    fun isLockedExport(text: String): Boolean = text.trim().startsWith("ORBILOCK1.")

    private fun deriveKey(password: String, salt: ByteArray): javax.crypto.SecretKey {
        val spec = javax.crypto.spec.PBEKeySpec(password.toCharArray(), salt, 60_000, 256)
        val factory = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return javax.crypto.spec.SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    /** Dedupe key: same protocol+host+port+username counts as the same server. */
    fun dedupeKey(server: ServerConfig): String =
        "${server.protocol.name}|${server.host.lowercase()}|${server.port}|${server.username.lowercase()}"

    fun mergeServers(existing: List<ServerConfig>, incoming: List<ServerConfig>): List<ServerConfig> {
        val seen = existing.map { dedupeKey(it) }.toMutableSet()
        val result = existing.toMutableList()
        for (server in incoming) {
            if (validate(server) != null) continue
            if (seen.add(dedupeKey(server))) result.add(server)
        }
        return result
    }

    // ---------- JSON (own minimal implementation: unit-testable, no org.json stub) ----------

    fun serversToJson(servers: List<ServerConfig>, includePasswords: Boolean): String {
        val sb = StringBuilder()
        sb.append("{\n  \"app\": \"OrbiTunnel\",\n  \"version\": 1,\n  \"servers\": [")
        servers.forEachIndexed { index, s ->
            if (index > 0) sb.append(",")
            sb.append("\n    {")
            sb.append("\"id\": ").append(jsonString(s.id)).append(", ")
            sb.append("\"name\": ").append(jsonString(s.name)).append(", ")
            sb.append("\"host\": ").append(jsonString(s.host)).append(", ")
            sb.append("\"port\": ").append(s.port).append(", ")
            sb.append("\"username\": ").append(jsonString(s.username)).append(", ")
            sb.append("\"password\": ").append(jsonString(if (includePasswords) s.password else "")).append(", ")
            sb.append("\"protocol\": ").append(jsonString(s.protocol.name)).append(", ")
            sb.append("\"sni\": ").append(jsonString(s.sni)).append(", ")
            sb.append("\"note\": ").append(jsonString(s.note)).append(", ")
            sb.append("\"encryptionMethod\": ").append(jsonString(s.encryptionMethod)).append(", ")
            sb.append("\"slowDnsNs\": ").append(jsonString(s.slowDnsNs)).append(", ")
            sb.append("\"slowDnsServer\": ").append(jsonString(s.slowDnsServer)).append(", ")
            sb.append("\"payload\": ").append(jsonString(s.payload)).append(", ")
            sb.append("\"proxyHost\": ").append(jsonString(s.proxyHost)).append(", ")
            sb.append("\"proxyPort\": ").append(s.proxyPort).append(", ")
            sb.append("\"injectMethod\": ").append(jsonString(s.injectMethod)).append(", ")
            sb.append("\"udpGwPort\": ").append(s.udpGwPort).append(", ")
            sb.append("\"customDns\": ").append(jsonString(s.customDns)).append(", ")
            sb.append("\"expiryDate\": ").append(jsonString(s.expiryDate)).append(", ")
            sb.append("\"lockHash\": ").append(jsonString(s.lockHash))
            sb.append("}")
        }
        if (servers.isNotEmpty()) sb.append("\n  ")
        sb.append("]\n}")
        return sb.toString()
    }

    /**
     * Parses exported config. Accepts our object form, a bare array, or a single
     * server object. Invalid entries are skipped; returns empty list on bad JSON.
     */
    fun serversFromJson(text: String): List<ServerConfig> {
        val root = try {
            JsonParser(text).parse()
        } catch (e: Exception) {
            return emptyList()
        }
        val items: List<Any?> = when (root) {
            is Map<*, *> -> when (val servers = root["servers"]) {
                is List<*> -> servers
                else -> listOf(root)
            }
            is List<*> -> root
            else -> return emptyList()
        }
        val result = mutableListOf<ServerConfig>()
        for (item in items) {
            val map = item as? Map<*, *> ?: continue
            fun str(key: String): String = (map[key] as? String)?.trim() ?: ""
            fun intField(m: Map<*, *>, key: String): Int = when (val v = m[key]) {
                is Number -> v.toInt()
                is String -> v.trim().toIntOrNull() ?: 0
                else -> 0
            }
            val port = when (val p = map["port"]) {
                is Number -> p.toInt()
                is String -> p.trim().toIntOrNull() ?: 0
                else -> 0
            }
            val protocol = Protocol.fromName(str("protocol"))
            val server = ServerConfig(
                id = str("id").ifBlank { UUID.randomUUID().toString() },
                name = str("name").ifBlank { str("host") },
                host = str("host"),
                port = if (port in 1..65535) port else when (protocol) {
                    Protocol.SSH -> 22
                    else -> 443
                },
                username = str("username"),
                password = (map["password"] as? String) ?: "",
                protocol = protocol,
                sni = str("sni"),
                note = str("note"),
                encryptionMethod = str("encryptionMethod"),
                slowDnsNs = str("slowDnsNs"),
                slowDnsServer = str("slowDnsServer"),
                payload = str("payload"),
                proxyHost = str("proxyHost"),
                proxyPort = intField(map, "proxyPort"),
                injectMethod = str("injectMethod"),
                udpGwPort = intField(map, "udpGwPort"),
                customDns = str("customDns"),
                expiryDate = str("expiryDate"),
                lockHash = str("lockHash")
            )
            if (server.host.isNotBlank()) result.add(server)
        }
        return result
    }

    fun jsonString(value: String): String {
        val sb = StringBuilder("\"")
        for (c in value) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c.code < 0x20) sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        return sb.append('"').toString()
    }

    // ---------- SOCKS5 request parsing (pure, testable) ----------

    data class SocksTarget(val host: String, val port: Int, val bytesConsumed: Int)

    /**
     * Parses a SOCKS5 CONNECT request body after VER/CMD/RSV:
     * ATYP(1) + address + port(2). Returns null when incomplete/unsupported.
     */
    fun parseSocksTarget(data: ByteArray, offset: Int): SocksTarget? {
        if (data.size < offset + 1) return null
        return when (data[offset].toInt() and 0xFF) {
            1 -> { // IPv4
                if (data.size < offset + 7) return null
                val ip = (1..4).joinToString(".") { (data[offset + it].toInt() and 0xFF).toString() }
                val port = ((data[offset + 5].toInt() and 0xFF) shl 8) or (data[offset + 6].toInt() and 0xFF)
                SocksTarget(ip, port, 7)
            }
            3 -> { // domain
                if (data.size < offset + 2) return null
                val len = data[offset + 1].toInt() and 0xFF
                if (len == 0 || data.size < offset + 2 + len + 2) return null
                val host = String(data, offset + 2, len, Charsets.UTF_8)
                val pOff = offset + 2 + len
                val port = ((data[pOff].toInt() and 0xFF) shl 8) or (data[pOff + 1].toInt() and 0xFF)
                SocksTarget(host, port, 2 + len + 2)
            }
            4 -> { // IPv6
                if (data.size < offset + 19) return null
                val groups = (0 until 8).map { g ->
                    val hi = data[offset + 1 + g * 2].toInt() and 0xFF
                    val lo = data[offset + 2 + g * 2].toInt() and 0xFF
                    ((hi shl 8) or lo).toString(16)
                }
                val port = ((data[offset + 17].toInt() and 0xFF) shl 8) or (data[offset + 18].toInt() and 0xFF)
                SocksTarget(groups.joinToString(":"), port, 19)
            }
            else -> null
        }
    }
}

/** Minimal JSON parser: objects, arrays, strings, numbers, booleans, null. */
class JsonParser(private val text: String) {
    private var pos = 0

    fun parse(): Any? {
        val value = readValue()
        skipWs()
        if (pos != text.length) throw IllegalArgumentException("trailing data")
        return value
    }

    private fun skipWs() {
        while (pos < text.length && text[pos].isWhitespace()) pos++
    }

    private fun readValue(): Any? {
        skipWs()
        if (pos >= text.length) throw IllegalArgumentException("unexpected end")
        return when (text[pos]) {
            '{' -> readObject()
            '[' -> readArray()
            '"' -> readString()
            't' -> { expect("true"); true }
            'f' -> { expect("false"); false }
            'n' -> { expect("null"); null }
            else -> readNumber()
        }
    }

    private fun expect(word: String) {
        if (!text.startsWith(word, pos)) throw IllegalArgumentException("bad literal")
        pos += word.length
    }

    private fun readObject(): Map<String, Any?> {
        pos++ // {
        val map = mutableMapOf<String, Any?>()
        skipWs()
        if (pos < text.length && text[pos] == '}') { pos++; return map }
        while (true) {
            skipWs()
            val key = readString()
            skipWs()
            if (pos >= text.length || text[pos] != ':') throw IllegalArgumentException("expected :")
            pos++
            map[key] = readValue()
            skipWs()
            if (pos >= text.length) throw IllegalArgumentException("unterminated object")
            when (text[pos]) {
                ',' -> pos++
                '}' -> { pos++; return map }
                else -> throw IllegalArgumentException("expected , or }")
            }
        }
    }

    private fun readArray(): List<Any?> {
        pos++ // [
        val list = mutableListOf<Any?>()
        skipWs()
        if (pos < text.length && text[pos] == ']') { pos++; return list }
        while (true) {
            list.add(readValue())
            skipWs()
            if (pos >= text.length) throw IllegalArgumentException("unterminated array")
            when (text[pos]) {
                ',' -> pos++
                ']' -> { pos++; return list }
                else -> throw IllegalArgumentException("expected , or ]")
            }
        }
    }

    private fun readString(): String {
        if (pos >= text.length || text[pos] != '"') throw IllegalArgumentException("expected string")
        pos++
        val sb = StringBuilder()
        while (pos < text.length) {
            val c = text[pos++]
            when (c) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (pos >= text.length) throw IllegalArgumentException("bad escape")
                    when (val e = text[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > text.length) throw IllegalArgumentException("bad unicode")
                            sb.append(text.substring(pos, pos + 4).toInt(16).toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("bad escape $e")
                    }
                }
                else -> sb.append(c)
            }
        }
        throw IllegalArgumentException("unterminated string")
    }

    private fun readNumber(): Number {
        val start = pos
        while (pos < text.length && text[pos] in "-+0123456789.eE") pos++
        if (start == pos) throw IllegalArgumentException("bad value")
        val raw = text.substring(start, pos)
        return raw.toLongOrNull() ?: raw.toDoubleOrNull()
            ?: throw IllegalArgumentException("bad number")
    }
}
