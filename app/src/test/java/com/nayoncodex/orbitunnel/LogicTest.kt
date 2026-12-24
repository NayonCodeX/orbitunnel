package com.nayoncodex.orbitunnel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {

    private fun sshServer() = ServerConfig(
        name = "SG-1", host = "sg.example.com", port = 22,
        username = "user1", password = "secret", protocol = Protocol.SSH
    )

    @Test fun validation() {
        assertNull(Logic.validate(sshServer()))
        assertNotNull(Logic.validate(sshServer().copy(name = "")))
        assertNotNull(Logic.validate(sshServer().copy(host = "a b.com")))
        assertNotNull(Logic.validate(sshServer().copy(port = 0)))
        assertNotNull(Logic.validate(sshServer().copy(port = 70000)))
        assertNotNull(Logic.validate(sshServer().copy(username = "")))
        assertNotNull(Logic.validate(sshServer().copy(password = "")))
        assertNull(Logic.validate(sshServer().copy(
            protocol = Protocol.TROJAN, username = "", port = 443)))
        assertNull(Logic.validate(sshServer().copy(
            protocol = Protocol.VMESS, username = "", password = "uuid-1", port = 443)))
        assertNull(Logic.validate(sshServer().copy(
            protocol = Protocol.VLESS, username = "", password = "uuid-1", port = 443)))
        assertNull(Logic.validate(sshServer().copy(
            protocol = Protocol.SHADOWSOCKS, username = "", port = 8388,
            encryptionMethod = "aes-256-gcm")))
        assertNotNull(Logic.validate(sshServer().copy(expiryDate = "31-01-2027")))
        assertNotNull(Logic.validate(sshServer().copy(udpGwPort = 99999)))
    }

    @Test fun jsonRoundtripAllFields() {
        val server = sshServer().copy(
            sni = "cdn.example.com",
            encryptionMethod = "aes-256-gcm",
            slowDnsNs = "ns.example.com",
            slowDnsServer = "8.8.8.8",
            payload = "GET http://[host]/ HTTP/1.1[crlf]\nHost: \"x\"",
            proxyHost = "proxy.example.com",
            proxyPort = 8080,
            injectMethod = "proxy",
            udpGwPort = 7300,
            customDns = "1.1.1.1",
            expiryDate = "2027-01-31",
            note = "বাংলা নোট"
        )
        val json = Logic.serversToJson(listOf(server), includePasswords = true)
        val parsed = Logic.serversFromJson(json)
        assertEquals(1, parsed.size)
        assertEquals(server, parsed[0])

        val noPassword = Logic.serversFromJson(
            Logic.serversToJson(listOf(server), includePasswords = false))
        assertEquals("", noPassword[0].password)
    }

    @Test fun jsonImportForms() {
        assertEquals(1, Logic.serversFromJson(
            """[{"name":"A","host":"h.com","port":22,"username":"u","password":"p"}]""").size)
        assertEquals(1, Logic.serversFromJson(
            """{"name":"A","host":"h.com","username":"u","password":"p"}""").size)
        assertTrue(Logic.serversFromJson("not json").isEmpty())
        assertTrue(Logic.serversFromJson("""{"servers":[]}""").isEmpty())
        // default ports per protocol
        val trojan = Logic.serversFromJson(
            """[{"host":"h.com","password":"p","protocol":"Trojan"}]""")
        assertEquals(443, trojan[0].port)
        assertEquals(Protocol.TROJAN, trojan[0].protocol)
    }

    @Test fun mergeDedupes() {
        val a = sshServer()
        val b = sshServer().copy(id = "other", name = "Copy")
        val c = sshServer().copy(id = "third", host = "other.example.com")
        val merged = Logic.mergeServers(listOf(a), listOf(b, c))
        assertEquals(2, merged.size)
    }

    @Test fun expiry() {
        val now = Logic.parseExpiry("2027-01-01")!!
        assertEquals(30L, Logic.daysLeft("2027-01-31", now))
        assertFalse(Logic.isExpired("2027-01-31", now))
        assertTrue(Logic.isExpired("2026-12-01", now))
        assertNull(Logic.daysLeft("", now))
        assertNull(Logic.parseExpiry("2027-13-01"))
        assertNull(Logic.parseExpiry("hello"))
    }

    @Test fun configLockPassword() {
        val hash = Logic.newLockHash("mypassword")
        assertTrue(Logic.verifyLock(hash, "mypassword"))
        assertFalse(Logic.verifyLock(hash, "wrong"))
        assertFalse(Logic.verifyLock("", "mypassword"))
    }

    @Test fun lockedExportRoundtrip() {
        val json = Logic.serversToJson(listOf(sshServer()), includePasswords = true)
        val locked = Logic.lockExport(json, "lockpass")
        assertTrue(Logic.isLockedExport(locked))
        assertFalse(locked.contains("secret"))
        assertEquals(json, Logic.unlockExport(locked, "lockpass"))
        assertNull(Logic.unlockExport(locked, "wrongpass"))
        assertNull(Logic.unlockExport("garbage", "lockpass"))
    }

    @Test fun socksTargetParsing() {
        // IPv4 1.2.3.4:443
        val ipv4 = byteArrayOf(1, 1, 2, 3, 4, 0x01, 0xBB.toByte())
        val t1 = Logic.parseSocksTarget(ipv4, 0)!!
        assertEquals("1.2.3.4", t1.host)
        assertEquals(443, t1.port)

        // Domain example.com:80
        val domain = "example.com".toByteArray()
        val req = byteArrayOf(3, domain.size.toByte()) + domain + byteArrayOf(0, 80)
        val t2 = Logic.parseSocksTarget(req, 0)!!
        assertEquals("example.com", t2.host)
        assertEquals(80, t2.port)

        // IPv6 ::1 port 53
        val ipv6 = ByteArray(19)
        ipv6[0] = 4; ipv6[16] = 1; ipv6[17] = 0; ipv6[18] = 53
        val t3 = Logic.parseSocksTarget(ipv6, 0)!!
        assertEquals(53, t3.port)
        assertTrue(t3.host.endsWith(":1"))

        assertNull(Logic.parseSocksTarget(byteArrayOf(1, 1, 2), 0))
        assertNull(Logic.parseSocksTarget(byteArrayOf(9, 1, 2, 3), 0))
    }

    @Test fun formatting() {
        assertEquals("00:00:00", Logic.formatDuration(0))
        assertEquals("00:27:43", Logic.formatDuration(27 * 60_000L + 43_000L))
        assertEquals("01:02:03", Logic.formatDuration(3_723_000))
        assertEquals("0 B", Logic.formatBytes(0))
        assertEquals("1.0 KB", Logic.formatBytes(1024))
        assertEquals("1.5 MB", Logic.formatBytes(1572864))
        assertEquals("0 B/s", Logic.formatSpeed(0))
        assertTrue(Logic.isNewer(2, 1))
        assertFalse(Logic.isNewer(1, 1))
    }
}
