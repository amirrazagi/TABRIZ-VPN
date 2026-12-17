package com.mrcvpn.app.core.parser

import com.mrcvpn.app.core.model.ServerProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionBodyParserTest {

    @Test
    fun plainLines() {
        val body = """
            # comment
            vless://11111111-2222-3333-4444-555555555555@a.example.com:443?security=tls&type=tcp#One
            trojan://pw@b.example.com:443#Two
        """.trimIndent()
        val parsed = SubscriptionBodyParser.parse(body, "Plain")
        assertEquals(2, parsed.configs.size)
    }

    @Test
    fun base64Body() {
        val plain = "ss://aes-256-gcm:pw@c.example.com:8388#C1\n" +
            "ss://aes-256-gcm:pw@d.example.com:8388#C2"
        val encoded = java.util.Base64.getMimeEncoder().encodeToString(plain.toByteArray())
        val parsed = SubscriptionBodyParser.parse(encoded, "B64")
        assertEquals(2, parsed.configs.size)
        assertEquals(ServerProtocol.SHADOWSOCKS, parsed.configs.first().protocol)
    }

    @Test
    fun singBoxJson() {
        val body = """
            {
              "outbounds": [
                {
                  "type": "vless",
                  "tag": "DE Frankfurt",
                  "server": "de.example.com",
                  "server_port": 443,
                  "uuid": "11111111-2222-3333-4444-555555555555",
                  "transport": {"type": "ws", "path": "/ray", "headers": {"Host": "cdn.example.com"}},
                  "tls": {"enabled": true, "server_name": "de.example.com",
                          "utls": {"enabled": true, "fingerprint": "chrome"}}
                },
                {"type": "direct", "tag": "direct"},
                {"type": "selector", "tag": "proxy", "outbounds": ["DE Frankfurt"]}
              ]
            }
        """.trimIndent()
        val parsed = SubscriptionBodyParser.parse(body, "SB")
        assertEquals(1, parsed.configs.size)
        val cfg = parsed.configs.first()
        assertEquals("DE Frankfurt", cfg.name)
        assertEquals("cdn.example.com", cfg.wsHost)
        assertEquals("/ray", cfg.wsPath)
        assertEquals("chrome", cfg.fingerprint)
    }

    @Test
    fun wireGuardEndpointJson() {
        val body = """
            {"outbounds":[
              {"type":"wireguard","tag":"WG DE","private_key":"PRIV",
               "address":["10.0.0.2/32"],
               "peers":[{"server":"wg.example.com","server_port":51820,"public_key":"PUB","allowed_ips":["0.0.0.0/0"]}]}
            ]}
        """.trimIndent()
        val parsed = SubscriptionBodyParser.parse(body, "WGJson")
        assertEquals(1, parsed.configs.size)
        assertEquals("PRIV", parsed.configs.first().wgPrivateKey)
        assertEquals("PUB", parsed.configs.first().wgPeerPublicKey)
    }

    @Test
    fun xrayJson() {
        val body = """
            {
              "outbounds": [
                {
                  "protocol": "vless",
                  "tag": "Xray DE",
                  "settings": {
                    "vnext": [{"address": "de.example.com", "port": 443,
                               "users": [{"id": "11111111-2222-3333-4444-555555555555", "flow": "xtls-rprx-vision"}]}]
                  },
                  "streamSettings": {
                    "network": "tcp", "security": "reality",
                    "realitySettings": {"serverName": "www.microsoft.com", "publicKey": "RKP", "shortId": "ab12", "fingerprint": "chrome"}
                  }
                }
              ]
            }
        """.trimIndent()
        val parsed = SubscriptionBodyParser.parse(body, "Xray")
        assertEquals(1, parsed.configs.size)
        val cfg = parsed.configs.first()
        assertEquals(ServerProtocol.VLESS, cfg.protocol)
        assertEquals("RKP", cfg.realityPublicKey)
        assertEquals("xtls-rprx-vision", cfg.flow)
    }

    @Test
    fun clashYaml() {
        val body = """
            mixed-port: 7890
            proxies:
              - name: "DE Clash"
                type: vless
                server: de.example.com
                port: 443
                uuid: 11111111-2222-3333-4444-555555555555
                network: ws
                tls: true
                udp: true
                ws-opts:
                  path: /clash-ws
                  headers:
                    Host: cdn.example.com
              - name: "SS One"
                type: ss
                server: ss.example.com
                port: 8388
                cipher: aes-256-gcm
                password: sspw
            proxy-groups:
              - name: GROUP
                type: select
                proxies: ["DE Clash"]
        """.trimIndent()
        val parsed = SubscriptionBodyParser.parse(body, "Clash")
        assertEquals(2, parsed.configs.size)
        val vless = parsed.configs.first()
        assertEquals("DE Clash", vless.name)
        assertEquals("/clash-ws", vless.wsPath)
        assertEquals("cdn.example.com", vless.wsHost)
        assertEquals(ServerProtocol.SHADOWSOCKS, parsed.configs[1].protocol)
        assertEquals("aes-256-gcm", parsed.configs[1].method)
    }

    @Test
    fun wireGuardIni() {
        val body = """
            [Interface]
            PrivateKey = PRIVkey==
            Address = 10.0.0.2/32
            MTU = 1280

            [Peer]
            PublicKey = PUBkey==
            Endpoint = wg.example.com:51820
            AllowedIPs = 0.0.0.0/0
        """.trimIndent()
        val parsed = SubscriptionBodyParser.parse(body, "WG INI")
        assertEquals(1, parsed.configs.size)
        val cfg = parsed.configs.first()
        assertEquals(ServerProtocol.WIREGUARD, cfg.protocol)
        assertEquals("wg.example.com", cfg.server)
        assertEquals(1280, cfg.wgMtu)
    }

    @Test
    fun openVpnDetectedAsNonConnectable() {
        val body = """
            client
            dev tun
            proto udp
            remote vpn.example.com 1194
            resolv-retry infinite
        """.trimIndent()
        val parsed = SubscriptionBodyParser.parse(body, "MyVPN")
        assertEquals(1, parsed.configs.size)
        assertEquals(ServerProtocol.OPENVPN, parsed.configs.first().protocol)
        assertEquals(false, parsed.configs.first().isConnectable)
    }

    @Test
    fun htmlEmbeddedLinks() {
        val body = """
            <html><body>
            <a href="vless://11111111-2222-3333-4444-555555555555@de.example.com:443?security=tls&type=tcp#Embedded">connect</a>
            <p>trojan://pw@tr.example.com:443#Second</p>
            </body></html>
        """.trimIndent()
        val parsed = SubscriptionBodyParser.parse(body, "Web")
        assertEquals(2, parsed.configs.size)
        assertEquals("Embedded", parsed.configs.first().name)
    }

    @Test
    fun urlEncodedBody() {
        val link = "vless://11111111-2222-3333-4444-555555555555@de.example.com:443?security=tls&type=tcp#Enc"
        val encoded = java.net.URLEncoder.encode(link, "UTF-8")
        val parsed = SubscriptionBodyParser.parse(encoded, "Enc")
        assertEquals(1, parsed.configs.size)
        assertEquals(ServerProtocol.VLESS, parsed.configs.first().protocol)
    }

    @Test
    fun garbageReturnsEmpty() {
        assertTrue(SubscriptionBodyParser.parse("hello world", "G").configs.isEmpty())
        assertTrue(SubscriptionBodyParser.parse("", "E").configs.isEmpty())
    }
}
