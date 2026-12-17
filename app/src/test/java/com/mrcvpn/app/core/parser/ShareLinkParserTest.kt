package com.mrcvpn.app.core.parser

import com.mrcvpn.app.core.model.ServerProtocol
import com.mrcvpn.app.core.model.TransportType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareLinkParserTest {

    @Test
    fun vlessWithRealityAndWs() {
        val link = "vless://11111111-2222-3333-4444-555555555555@de.example.com:443" +
            "?encryption=none&security=reality&type=ws&host=cdn.example.com&path=%2Fray" +
            "&sni=www.microsoft.com&fp=chrome&pbk=ABCkey&sid=ab12&flow=xtls-rprx-vision#Germany%20DE"
        val cfg = ShareLinkParser.parseOne(link)
        assertNotNull(cfg)
        cfg!!
        assertEquals(ServerProtocol.VLESS, cfg.protocol)
        assertEquals("de.example.com", cfg.server)
        assertEquals(443, cfg.port)
        assertEquals("11111111-2222-3333-4444-555555555555", cfg.uuid)
        assertEquals(TransportType.WS, cfg.network)
        assertEquals("cdn.example.com", cfg.wsHost)
        assertEquals("/ray", cfg.wsPath)
        assertTrue(cfg.tlsEnabled)
        assertEquals("ABCkey", cfg.realityPublicKey)
        assertEquals("ab12", cfg.realityShortId)
        assertEquals("Germany DE", cfg.name)
    }

    @Test
    fun vmessBase64Json() {
        val json = """{"v":"2","ps":"NL Test","add":"nl.example.com","port":"8443",""" +
            """"id":"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee","aid":0,"scy":"auto",""" +
            """"net":"tcp","type":"none","host":"","path":"","tls":"tls","sni":"nl.example.com"}"""
        val encoded = java.util.Base64.getEncoder()
            .encodeToString(json.toByteArray(Charsets.UTF_8))
        val cfg = ShareLinkParser.parseOne("vmess://$encoded")
        assertNotNull(cfg)
        cfg!!
        assertEquals(ServerProtocol.VMESS, cfg.protocol)
        assertEquals("nl.example.com", cfg.server)
        assertEquals(8443, cfg.port)
        assertEquals("NL Test", cfg.name)
        assertTrue(cfg.tlsEnabled)
    }

    @Test
    fun trojanDefaultsToTls() {
        val cfg = ShareLinkParser.parseOne(
            "trojan://s3cret@tr.example.com:443?sni=tr.example.com#Trojan%20Server"
        )
        assertNotNull(cfg)
        assertEquals(ServerProtocol.TROJAN, cfg!!.protocol)
        assertEquals("s3cret", cfg.password)
        assertTrue(cfg.tlsEnabled)
    }

    @Test
    fun shadowsocksSip002PlainUserInfo() {
        val cfg = ShareLinkParser.parseOne(
            "ss://aes-256-gcm:passw0rd@ss.example.com:8388#SS%20One"
        )
        assertNotNull(cfg)
        cfg!!
        assertEquals(ServerProtocol.SHADOWSOCKS, cfg.protocol)
        assertEquals("aes-256-gcm", cfg.method)
        assertEquals("passw0rd", cfg.password)
        assertEquals(8388, cfg.port)
    }

    @Test
    fun shadowsocksBase64UserInfo() {
        val cred = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("chacha20-ietf-poly1305:p@ss".toByteArray(Charsets.UTF_8))
        val cfg = ShareLinkParser.parseOne("ss://$cred@ss2.example.com:8389#Two")
        assertNotNull(cfg)
        assertEquals("chacha20-ietf-poly1305", cfg!!.method)
        assertEquals("p@ss", cfg.password)
    }

    @Test
    fun shadowsocksPluginV2rayPluginBecomesWs() {
        val cfg = ShareLinkParser.parseOne(
            "ss://aes-128-gcm:pw@ss3.example.com:443?plugin=v2ray-plugin%3Bmode%3Dwebsocket%3Bhost%3Dcdn.example.com%3Bpath%3D%252Fws#Plug"
        )
        assertNotNull(cfg)
        assertEquals(TransportType.WS, cfg!!.network)
        assertEquals("cdn.example.com", cfg.wsHost)
    }

    @Test
    fun hysteria2AndTuicAndWireguardAndSocks() {
        val hy = ShareLinkParser.parseOne(
            "hysteria2://pw@hy.example.com:8443?sni=hy.example.com&insecure=1&obfs=salamander&obfs-password=obpw#Hy2"
        )
        assertNotNull(hy)
        assertEquals(ServerProtocol.HYSTERIA2, hy!!.protocol)
        assertTrue(hy.insecure)
        assertEquals("salamander", hy.obfsType)
        assertEquals("obpw", hy.obfsPassword)

        val tuic = ShareLinkParser.parseOne(
            "tuic://11111111-2222-3333-4444-555555555555:tuicpw@tu.example.com:443?sni=tu.example.com&congestion_control=bbr#TUIC"
        )
        assertNotNull(tuic)
        assertEquals(ServerProtocol.TUIC, tuic!!.protocol)
        assertEquals("bbr", tuic.congestionControl)

        val wg = ShareLinkParser.parseOne(
            "wireguard://PRIVkey@wg.example.com:51820?address=10.0.0.2%2F32&publickey=PUBkey&presharedkey=PSK#WG"
        )
        assertNotNull(wg)
        assertEquals(ServerProtocol.WIREGUARD, wg!!.protocol)
        assertEquals("PRIVkey", wg.wgPrivateKey)
        assertEquals("PUBkey", wg.wgPeerPublicKey)
        assertEquals("10.0.0.2/32", wg.wgLocalAddress)

        val socks = ShareLinkParser.parseOne("socks5://user:pass@socks.example.com:1080#S")
        assertNotNull(socks)
        assertEquals(ServerProtocol.SOCKS5, socks!!.protocol)
        assertEquals("user", socks.username)
    }

    @Test
    fun invalidLinksReturnNull() {
        assertNull(ShareLinkParser.parseOne("not-a-link"))
        assertNull(ShareLinkParser.parseOne("vless://missing-host"))
        assertNull(ShareLinkParser.parseOne(""))
        assertNull(ShareLinkParser.parseOne("unknownproto://x@y:1"))
    }

    @Test
    fun roundTripVlessTrojanSs() {
        val vless = ShareLinkParser.parseOne(
            "vless://11111111-2222-3333-4444-555555555555@v.example.com:443?security=tls&type=ws&host=h.example.com&path=%2Fp&sni=s.example.com#Round%20Trip"
        )!!
        val rebuilt = ShareLinkParser.toShareLink(vless)
        assertNotNull(rebuilt)
        val reparsed = ShareLinkParser.parseOne(rebuilt!!)
        assertNotNull(reparsed)
        assertEquals(vless.uuid, reparsed!!.uuid)
        assertEquals(vless.server, reparsed.server)
        assertEquals(TransportType.WS, reparsed.network)
        assertEquals("h.example.com", reparsed.wsHost)

        val trojan = ShareLinkParser.parseOne(
            "trojan://pw123@t.example.com:443?sni=t.example.com#Tr"
        )!!
        val trojanRebuilt = ShareLinkParser.toShareLink(trojan)!!
        assertEquals("pw123", ShareLinkParser.parseOne(trojanRebuilt)?.password)

        val ss = ShareLinkParser.parseOne(
            "ss://aes-256-gcm:mypass@ss.example.com:9999#Ss"
        )!!
        val ssRebuilt = ShareLinkParser.toShareLink(ss)!!
        val ssReparsed = ShareLinkParser.parseOne(ssRebuilt)
        assertEquals("aes-256-gcm", ssReparsed?.method)
        assertEquals("mypass", ssReparsed?.password)
    }

    @Test
    fun ipv6HostWithPort() {
        val cfg = ShareLinkParser.parseOne(
            "vless://11111111-2222-3333-4444-555555555555@[2001:db8::1]:443?security=none&type=tcp#V6"
        )
        assertNotNull(cfg)
        assertEquals("2001:db8::1", cfg!!.server)
        assertEquals(443, cfg.port)
    }
}
