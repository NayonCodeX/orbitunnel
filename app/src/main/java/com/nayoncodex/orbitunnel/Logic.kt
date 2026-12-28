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
    val lockHash: String = "",           // SHA-256(salt:password) when config locked
    // Xray transport fields (v1.1.0 native core)
    val network: String = "tcp",         // tcp | ws | grpc | xhttp | httpupgrade
    val path: String = "",               // ws/xhttp path
    val hostHeader: String = "",         // ws/xhttp Host header
    val serviceName: String = "",        // grpc serviceName
    val security: String = "",           // tls | none | reality (blank = default per protocol)
    val flow: String = "",               // VLESS flow e.g. xtls-rprx-vision
    val alterId: Int = 0,                // VMess alterId
    val fingerprint: String = "",        // uTLS fingerprint e.g. chrome
    val publicKey: String = "",          // REALITY public key
    val shortId: String = "",            // REALITY short id
    val allowInsecure: Boolean = false,
    // v1.2.0 premium: favorites + measured latency + usage history
    val favorite: Boolean = false,
    val lastLatencyMs: Long = -1L,       // -1 = not measured yet
    val lastConnectedAt: Long = 0L,      // epoch ms, 0 = never
    val connectCount: Int = 0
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
        if (!isValidHost(server.host)) return "হোস্ট ঠিকমতো দিন (ডোমেইন বা IP)"
        if (server.network.lowercase() !in setOf("tcp", "ws", "grpc", "xhttp", "httpupgrade")) {
            return "Network tcp/ws/grpc/xhttp হতে হবে"
        }
        if (server.security.lowercase() !in setOf("", "tls", "none", "reality")) {
            return "Security tls/none/reality হতে হবে"
        }
        if (server.security.equals("reality", true) && server.publicKey.isBlank()) {
            return "REALITY public key দিন"
        }
        if (server.path.isNotBlank() && !server.path.startsWith("/")) return "Path / দিয়ে শুরু করুন"
        if (server.customDns.isNotBlank() && !isValidHost(server.customDns.trim())) {
            return "Custom DNS ঠিকমতো দিন"
        }
        if (server.sni.isNotBlank() && !isValidHost(server.sni.trim())) return "SNI ঠিকমতো দিন"
        if (server.alterId !in 0..65535) return "alterId ঠিক দিন"
        if (server.protocol == Protocol.SHADOWSOCKS && server.encryptionMethod.isNotBlank() &&
            server.encryptionMethod.lowercase() !in SS_METHODS) {
            return "Shadowsocks method ঠিক বাছুন (যেমন aes-256-gcm)"
        }
        if (server.proxyPort !in 0..65535) return "প্রক্সি পোর্ট ঠিক দিন"
        if (server.udpGwPort !in 0..65535) return "UDPGW পোর্ট ঠিক দিন"
        if (server.expiryDate.isNotBlank() && parseExpiry(server.expiryDate) == null) {
            return "মেয়াদের তারিখ yyyy-MM-dd ফরম্যাটে দিন"
        }
        return null
    }

    fun isNewer(remoteCode: Int, localCode: Int): Boolean = remoteCode > localCode

    val SS_METHODS = setOf(
        "aes-128-gcm", "aes-256-gcm", "chacha20-ietf-poly1305",
        "2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm",
        "2022-blake3-chacha20-poly1305", "none"
    )

    /** Domain name or IPv4/IPv6 literal, no scheme/port/spaces. */
    fun isValidHost(host: String): Boolean {
        val h = host.trim()
        if (h.isEmpty() || h.length > 253) return false
        if (h.any { it.isWhitespace() || it == '/' || it == '@' }) return false
        if (h.contains(":")) { // IPv6 literal (brackets optional)
            val inner = h.trim('[', ']')
            return inner.count { it == ':' } >= 2 &&
                inner.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' || it == ':' || it == '.' }
        }
        if (h.all { it.isDigit() || it == '.' }) { // IPv4
            val parts = h.split(".")
            return parts.size == 4 && parts.all { (it.toIntOrNull() ?: -1) in 0..255 }
        }
        return h.split(".").all { label ->
            label.isNotEmpty() && label.length <= 63 &&
                label.all { it.isLetterOrDigit() || it == '-' || it == '_' } &&
                !label.startsWith("-") && !label.endsWith("-")
        }
    }

    /** Exponential reconnect backoff: 3s, 6s, 12s, capped 30s. attempt starts at 1. */
    fun reconnectDelayMs(attempt: Int): Long =
        minOf(30_000L, 3_000L shl (attempt - 1).coerceIn(0, 4))

    /** Favorites first, then lowest measured latency, then name. */
    fun sortServers(servers: List<ServerConfig>): List<ServerConfig> =
        servers.sortedWith(
            compareByDescending<ServerConfig> { it.favorite }
                .thenBy { if (it.lastLatencyMs < 0) Long.MAX_VALUE else it.lastLatencyMs }
                .thenBy { it.name.lowercase() }
        )

    fun latencyLabel(ms: Long): String = when {
        ms < 0 -> "পিং হয়নি"
        ms < 100 -> "$ms ms • দ্রুত"
        ms < 300 -> "$ms ms • ভালো"
        else -> "$ms ms • ধীর"
    }

    /** Scrubs credentials from log text (share links, password=, UUIDs in links). */
    fun redactSecrets(text: String): String {
        var out = text
        out = out.replace(Regex("(?i)(trojan|vless|vmess|ss)://[^\\s]+"), "$1://***")
        out = out.replace(Regex("(?i)(password|passwd|pwd|uuid|token|secret)\\s*[:=]\\s*[^\\s,;]+"), "$1=***")
        return out
    }

    // ---------- connection history (pure encode/decode) ----------
    data class HistoryEntry(val atMs: Long, val serverName: String, val result: String)

    fun historyToText(entries: List<HistoryEntry>): String =
        entries.takeLast(50).joinToString("\n") {
            "${it.atMs}\t${it.serverName.replace("\t", " ").replace("\n", " ")}\t${it.result.replace("\t", " ").replace("\n", " ")}"
        }

    fun historyFromText(text: String): List<HistoryEntry> =
        text.lines().mapNotNull { line ->
            val parts = line.split("\t")
            if (parts.size < 3) null
            else parts[0].toLongOrNull()?.let { HistoryEntry(it, parts[1], parts[2]) }
        }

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
            sb.append("\"lockHash\": ").append(jsonString(s.lockHash)).append(", ")
            sb.append("\"network\": ").append(jsonString(s.network)).append(", ")
            sb.append("\"path\": ").append(jsonString(s.path)).append(", ")
            sb.append("\"hostHeader\": ").append(jsonString(s.hostHeader)).append(", ")
            sb.append("\"serviceName\": ").append(jsonString(s.serviceName)).append(", ")
            sb.append("\"security\": ").append(jsonString(s.security)).append(", ")
            sb.append("\"flow\": ").append(jsonString(s.flow)).append(", ")
            sb.append("\"alterId\": ").append(s.alterId).append(", ")
            sb.append("\"fingerprint\": ").append(jsonString(s.fingerprint)).append(", ")
            sb.append("\"publicKey\": ").append(jsonString(s.publicKey)).append(", ")
            sb.append("\"shortId\": ").append(jsonString(s.shortId)).append(", ")
            sb.append("\"allowInsecure\": ").append(s.allowInsecure).append(", ")
            sb.append("\"favorite\": ").append(s.favorite).append(", ")
            sb.append("\"lastLatencyMs\": ").append(s.lastLatencyMs).append(", ")
            sb.append("\"lastConnectedAt\": ").append(s.lastConnectedAt).append(", ")
            sb.append("\"connectCount\": ").append(s.connectCount)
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
                lockHash = str("lockHash"),
                network = str("network").ifBlank { "tcp" },
                path = str("path"),
                hostHeader = str("hostHeader"),
                serviceName = str("serviceName"),
                security = str("security"),
                flow = str("flow"),
                alterId = intField(map, "alterId"),
                fingerprint = str("fingerprint"),
                publicKey = str("publicKey"),
                shortId = str("shortId"),
                allowInsecure = map["allowInsecure"] == true,
                favorite = map["favorite"] == true,
                lastLatencyMs = (map["lastLatencyMs"] as? Number)?.toLong() ?: -1L,
                lastConnectedAt = (map["lastConnectedAt"] as? Number)?.toLong() ?: 0L,
                connectCount = intField(map, "connectCount")
            )
            if (server.host.isNotBlank()) result.add(server)
        }
        return result
    }


    // ---------- Share links: trojan:// vless:// vmess:// ss:// ----------

    /** Parses one share link per line; returns servers found (possibly empty). */
    fun parseShareLinks(text: String): List<ServerConfig> =
        text.lines().mapNotNull { parseShareLink(it.trim()) }

    fun parseShareLink(link: String): ServerConfig? {
        val lower = link.lowercase()
        return try {
            when {
                lower.startsWith("trojan://") -> parseUriLink(link, Protocol.TROJAN)
                lower.startsWith("vless://") -> parseUriLink(link, Protocol.VLESS)
                lower.startsWith("vmess://") -> parseVmessLink(link)
                lower.startsWith("ss://") -> parseSsLink(link)
                else -> null
            }
        } catch (e: Exception) { null }
    }

    private fun urlDecode(s: String): String =
        java.net.URLDecoder.decode(s, "UTF-8")

    private fun parseUriLink(link: String, protocol: Protocol): ServerConfig? {
        val uri = java.net.URI(link)
        val host = uri.host ?: return null
        val password = urlDecode(uri.rawUserInfo ?: return null)
        val name = uri.rawFragment?.let { urlDecode(it) }?.ifBlank { null } ?: host
        val q = mutableMapOf<String, String>()
        uri.rawQuery?.split("&")?.forEach { pair ->
            val kv = pair.split("=", limit = 2)
            if (kv.size == 2) q[kv[0].lowercase()] = urlDecode(kv[1])
        }
        val type = (q["type"] ?: "tcp").lowercase()
        return ServerConfig(
            name = name, host = host,
            port = if (uri.port > 0) uri.port else 443,
            password = password, protocol = protocol,
            sni = q["sni"] ?: "",
            network = when (type) { "websocket" -> "ws"; else -> type },
            path = q["path"] ?: "",
            hostHeader = q["host"] ?: "",
            serviceName = q["servicename"] ?: "",
            security = (q["security"] ?: "").lowercase(),
            flow = q["flow"] ?: "",
            fingerprint = q["fp"] ?: "",
            publicKey = q["pbk"] ?: "",
            shortId = q["sid"] ?: "",
            allowInsecure = q["allowinsecure"] == "1" || q["allowinsecure"] == "true"
        )
    }

    private fun parseVmessLink(link: String): ServerConfig? {
        val b64 = link.substringAfter("://").trim()
        val json = String(base64DecodeLoose(b64), Charsets.UTF_8)
        val map = JsonParser(json).parse() as? Map<*, *> ?: return null
        fun str(k: String) = (map[k] as? String)?.trim() ?: ""
        val host = str("add"); if (host.isBlank()) return null
        val net = str("net").lowercase().ifBlank { "tcp" }
        return ServerConfig(
            name = str("ps").ifBlank { host }, host = host,
            port = str("port").toIntOrNull() ?: 443,
            password = str("id"), protocol = Protocol.VMESS,
            sni = str("sni"),
            network = when (net) { "websocket" -> "ws"; else -> net },
            path = str("path"), hostHeader = str("host"),
            serviceName = if (net == "grpc") str("path") else "",
            security = str("tls").lowercase(),
            alterId = str("aid").toIntOrNull() ?: 0,
            fingerprint = str("fp")
        )
    }

    private fun parseSsLink(link: String): ServerConfig? {
        var rest = link.substringAfter("://")
        val name = rest.substringAfter("#", "").let {
            if (it.isBlank()) "" else urlDecode(it)
        }
        rest = rest.substringBefore("#").substringBefore("?")
        val (method, password, host, port) = if (rest.contains("@")) {
            val userInfo = rest.substringBeforeLast("@")
            val hostPort = rest.substringAfterLast("@")
            val decoded = if (userInfo.contains(":")) urlDecode(userInfo)
                else String(base64DecodeLoose(userInfo), Charsets.UTF_8)
            val m = decoded.substringBefore(":")
            val pw = decoded.substringAfter(":", "")
            val h = hostPort.substringBeforeLast(":").trim('[', ']')
            val p = hostPort.substringAfterLast(":").toIntOrNull() ?: 8388
            listOf(m, pw, h, p.toString())
        } else {
            val decoded = String(base64DecodeLoose(rest), Charsets.UTF_8)
            // method:password@host:port
            val at = decoded.lastIndexOf("@"); if (at < 0) return null
            val cred = decoded.substring(0, at); val hp = decoded.substring(at + 1)
            listOf(cred.substringBefore(":"), cred.substringAfter(":", ""),
                hp.substringBeforeLast(":").trim('[', ']'),
                (hp.substringAfterLast(":").toIntOrNull() ?: 8388).toString())
        }
        if (host.isBlank() || password.isEmpty()) return null
        return ServerConfig(
            name = name.ifBlank { host }, host = host, port = port.toInt(),
            password = password, protocol = Protocol.SHADOWSOCKS,
            encryptionMethod = method.ifBlank { "aes-256-gcm" },
            security = "none"
        )
    }

    fun base64DecodeLoose(s: String): ByteArray {
        var t = s.trim().replace('-', '+').replace('_', '/')
        while (t.length % 4 != 0) t += "="
        return java.util.Base64.getDecoder().decode(t)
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
