package com.nayoncodex.orbitunnel

/**
 * Builds an Xray-core JSON config from a saved server (pure, unit-testable).
 * Inbound: local SOCKS5 (UDP on) that hev-socks5-tunnel feeds from the TUN.
 * Outbound: the chosen proxy; private/LAN ranges go direct.
 */
object XrayConfig {

    fun build(server: ServerConfig, socksPort: Int, dns: String): String {
        require(server.protocol != Protocol.SSH) { "SSH uses SshCore" }
        val dnsServer = dns.trim().ifBlank { "8.8.8.8" }
        return """
        {
          "log": {"loglevel": "warning"},
          "dns": {"servers": [${Logic.jsonString(dnsServer)}, "1.1.1.1"], "queryStrategy": "UseIPv4"},
          "inbounds": [{
            "tag": "socks-in", "port": $socksPort, "listen": "127.0.0.1",
            "protocol": "socks", "settings": {"auth": "noauth", "udp": true},
            "sniffing": {"enabled": true, "destOverride": ["http", "tls", "quic"]}
          }],
          "outbounds": [
            ${outbound(server)},
            {"tag": "direct", "protocol": "freedom", "settings": {"domainStrategy": "UseIPv4"}},
            {"tag": "block", "protocol": "blackhole", "settings": {}}
          ],
          "routing": {
            "domainStrategy": "IPIfNonMatch",
            "rules": [
              {"type": "field", "ip": ["10.0.0.0/8","172.16.0.0/12","192.168.0.0/16","127.0.0.0/8","169.254.0.0/16","::1/128","fc00::/7","fe80::/10"], "outboundTag": "direct"},
              {"type": "field", "port": "53", "outboundTag": "proxy"}
            ]
          }
        }
        """.trimIndent()
    }

    private fun outbound(s: ServerConfig): String {
        val settings = when (s.protocol) {
            Protocol.TROJAN -> """
                "servers": [{"address": ${q(s.host)}, "port": ${s.port},
                             "password": ${q(s.password)}}]
            """.trimIndent()
            Protocol.VLESS -> """
                "vnext": [{"address": ${q(s.host)}, "port": ${s.port},
                           "users": [{"id": ${q(s.password)}, "encryption": "none"
                                      ${if (s.flow.isNotBlank()) ", \"flow\": ${q(s.flow)}" else ""}}]}]
            """.trimIndent()
            Protocol.VMESS -> """
                "vnext": [{"address": ${q(s.host)}, "port": ${s.port},
                           "users": [{"id": ${q(s.password)}, "alterId": ${s.alterId},
                                      "security": "auto"}]}]
            """.trimIndent()
            Protocol.SHADOWSOCKS -> """
                "servers": [{"address": ${q(s.host)}, "port": ${s.port},
                             "method": ${q(s.encryptionMethod.ifBlank { "aes-256-gcm" })},
                             "password": ${q(s.password)}}]
            """.trimIndent()
            Protocol.SSH -> error("unreachable")
        }
        val protocolName = when (s.protocol) {
            Protocol.TROJAN -> "trojan"
            Protocol.VLESS -> "vless"
            Protocol.VMESS -> "vmess"
            Protocol.SHADOWSOCKS -> "shadowsocks"
            Protocol.SSH -> "ssh"
        }
        return """
            {"tag": "proxy", "protocol": "$protocolName",
             "settings": {$settings},
             "streamSettings": ${streamSettings(s)},
             "mux": {"enabled": false}}
        """.trimIndent()
    }

    private fun streamSettings(s: ServerConfig): String {
        val network = s.network.lowercase().ifBlank { "tcp" }
        val security = s.security.lowercase().ifBlank {
            when (s.protocol) {
                Protocol.TROJAN -> "tls"
                Protocol.SHADOWSOCKS -> "none"
                else -> if (s.port == 443) "tls" else "none"
            }
        }
        val parts = mutableListOf<String>()
        parts.add("\"network\": ${q(network)}")
        parts.add("\"security\": ${q(security)}")
        when (network) {
            "ws" -> parts.add(
                "\"wsSettings\": {\"path\": ${q(s.path.ifBlank { "/" })}" +
                    (if (s.hostHeader.isNotBlank())
                        ", \"headers\": {\"Host\": ${q(s.hostHeader)}}" else "") + "}"
            )
            "grpc" -> parts.add(
                "\"grpcSettings\": {\"serviceName\": ${q(s.serviceName)}, \"multiMode\": false}"
            )
            "xhttp" -> parts.add(
                "\"xhttpSettings\": {\"path\": ${q(s.path.ifBlank { "/" })}" +
                    (if (s.hostHeader.isNotBlank()) ", \"host\": ${q(s.hostHeader)}" else "") +
                    ", \"mode\": \"auto\"}"
            )
            "httpupgrade" -> parts.add(
                "\"httpupgradeSettings\": {\"path\": ${q(s.path.ifBlank { "/" })}" +
                    (if (s.hostHeader.isNotBlank()) ", \"host\": ${q(s.hostHeader)}" else "") + "}"
            )
            "tcp" -> parts.add("\"tcpSettings\": {\"header\": {\"type\": \"none\"}}")
            else -> throw IllegalArgumentException("অজানা ট্রান্সপোর্ট: $network")
        }
        val serverName = s.sni.ifBlank { s.hostHeader }.ifBlank { s.host }
        when (security) {
            "tls" -> parts.add(
                "\"tlsSettings\": {\"serverName\": ${q(serverName)}, " +
                    "\"allowInsecure\": ${s.allowInsecure}" +
                    (if (s.fingerprint.isNotBlank())
                        ", \"fingerprint\": ${q(s.fingerprint)}" else "") + "}"
            )
            "reality" -> {
                require(s.publicKey.isNotBlank()) { "REALITY public key নেই" }
                parts.add(
                    "\"realitySettings\": {\"serverName\": ${q(serverName)}, " +
                        "\"fingerprint\": ${q(s.fingerprint.ifBlank { "chrome" })}, " +
                        "\"publicKey\": ${q(s.publicKey)}, \"shortId\": ${q(s.shortId)}}"
                )
            }
            "none" -> {}
            else -> throw IllegalArgumentException("অজানা security: $security")
        }
        return "{" + parts.joinToString(", ") + "}"
    }

    private fun q(v: String): String = Logic.jsonString(v)

    /** hev-socks5-tunnel YAML config feeding TUN -> local SOCKS5. */
    fun hevConfig(socksPort: Int): String = """
        tunnel:
          mtu: 8500
          ipv4: 198.18.0.1
          icmp: 'off'
        socks5:
          port: $socksPort
          address: 127.0.0.1
          udp: 'udp'
        misc:
          log-level: warn
    """.trimIndent() + "\n"
}
