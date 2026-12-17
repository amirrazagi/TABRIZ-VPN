package com.mrcvpn.app.core.singbox

import com.mrcvpn.app.core.model.AppSettings
import com.mrcvpn.app.core.model.ServerConfig
import com.mrcvpn.app.core.model.ServerProtocol
import com.mrcvpn.app.core.model.TransportType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SingBoxConfigBuilderTest {

    private fun vless(id: Long = 1, name: String = "DE One") = ServerConfig(
        id = id,
        name = name,
        protocol = ServerProtocol.VLESS,
        server = "de.example.com",
        port = 443,
        uuid = "11111111-2222-3333-4444-555555555555",
        flow = "xtls-rprx-vision",
        network = TransportType.TCP,
        tlsEnabled = true,
        sni = "www.microsoft.com",
        realityPublicKey = "RKP",
        realityShortId = "ab12",
        fingerprint = "chrome",
    )

    @Test
    fun buildsFullConfigWithSelectorAndTun() {
        val selected = vless()
        val other = vless(id = 2, name = "NL Two").copy(server = "nl.example.com")
        val json = SingBoxConfigBuilder.build(
            allConfigs = listOf(selected, other),
            selected = selected,
            settings = AppSettings(),
            ownPackageName = "com.mrcvpn.app",
        )
        val root = JSONObject(json)

        val outbounds = root.getJSONArray("outbounds")
        var selector: JSONObject? = null
        var foundVless: JSONObject? = null
        for (i in 0 until outbounds.length()) {
            val ob = outbounds.getJSONObject(i)
            when (ob.getString("type")) {
                "selector" -> selector = ob
                "vless" -> if (foundVless == null) foundVless = ob
            }
        }
        assertTrue("selector must exist", selector != null)
        assertEquals("proxy", selector!!.getString("tag"))
        assertEquals(2, selector.getJSONArray("outbounds").length())
        assertTrue(foundVless != null)
        assertEquals("xtls-rprx-vision", foundVless!!.getString("flow"))
        val tls = foundVless.getJSONObject("tls")
        assertTrue(tls.getBoolean("enabled"))
        assertEquals("RKP", tls.getJSONObject("reality").getString("public_key"))

        val tun = root.getJSONArray("inbounds").getJSONObject(0)
        assertEquals("tun", tun.getString("type"))
        assertEquals(1400, tun.getInt("mtu"))
        assertTrue(tun.getJSONArray("address").length() >= 2)

        val dns = root.getJSONObject("dns")
        assertEquals("remote", dns.getString("final"))
        val remote = dns.getJSONArray("servers").let { arr ->
            (0 until arr.length()).map { arr.getJSONObject(it) }
                .first { it.optString("tag") == "remote" }
        }
        assertEquals("proxy", remote.getString("detour"))

        val experimental = root.getJSONObject("experimental")
        assertTrue(experimental.has("clash_api"))
    }

    @Test
    fun killSwitchSetsStrictRouteAndDropsSplitExclusions() {
        val selected = vless()
        val settings = AppSettings(
            killSwitch = true,
            splitMode = "exclude",
            splitPackages = setOf("com.example.browser"),
        )
        val json = SingBoxConfigBuilder.build(
            listOf(selected), selected, settings, "com.mrcvpn.app"
        )
        val tun = JSONObject(json).getJSONArray("inbounds").getJSONObject(0)
        assertTrue(tun.getBoolean("strict_route"))
        assertFalse(tun.has("exclude_package"))

        val splitSettings = AppSettings(
            splitMode = "exclude",
            splitPackages = setOf("com.example.browser"),
        )
        val json2 = SingBoxConfigBuilder.build(
            listOf(selected), selected, splitSettings, "com.mrcvpn.app"
        )
        val tun2 = JSONObject(json2).getJSONArray("inbounds").getJSONObject(0)
        assertTrue(tun2.has("exclude_package"))
        assertEquals(
            "com.example.browser",
            tun2.getJSONArray("exclude_package").getString(0)
        )
    }

    @Test
    fun ipv6DisabledOmitsV6TunAddress() {
        val selected = vless()
        val json = SingBoxConfigBuilder.build(
            listOf(selected), selected, AppSettings(enableIpv6 = false), "com.mrcvpn.app"
        )
        val tun = JSONObject(json).getJSONArray("inbounds").getJSONObject(0)
        assertEquals(1, tun.getJSONArray("address").length())
    }

    @Test
    fun wireGuardEndpointBuilt() {
        val wg = ServerConfig(
            id = 7,
            name = "WG",
            protocol = ServerProtocol.WIREGUARD,
            server = "wg.example.com",
            port = 51820,
            wgPrivateKey = "PRIV",
            wgPeerPublicKey = "PUB",
            wgLocalAddress = "10.0.0.2/32",
        )
        val json = SingBoxConfigBuilder.build(listOf(wg), wg, AppSettings(), "com.mrcvpn.app")
        val outbounds = JSONObject(json).getJSONArray("outbounds")
        var found: JSONObject? = null
        for (i in 0 until outbounds.length()) {
            val ob = outbounds.getJSONObject(i)
            if (ob.getString("type") == "wireguard") found = ob
        }
        assertTrue(found != null)
        assertEquals("PRIV", found!!.getString("private_key"))
        assertEquals(
            "PUB",
            found.getJSONArray("peers").getJSONObject(0).getString("public_key")
        )
    }

    @Test
    fun openVpnSelectionIsRejected() {
        val ovpn = ServerConfig(
            id = 9,
            name = "OVPN",
            protocol = ServerProtocol.OPENVPN,
            server = "vpn.example.com",
            port = 1194,
        )
        try {
            SingBoxConfigBuilder.build(listOf(ovpn), ovpn, AppSettings(), "com.mrcvpn.app")
            fail("OpenVPN selection must be rejected")
        } catch (e: SingBoxConfigBuilder.BuildException) {
            assertTrue(e.message!!.contains("OpenVPN"))
        }
    }

    @Test
    fun kcpSelectionIsRejected() {
        val kcp = vless(id = 3).copy(network = TransportType.KCP)
        try {
            SingBoxConfigBuilder.build(listOf(kcp), kcp, AppSettings(), "com.mrcvpn.app")
            fail("KCP selection must be rejected")
        } catch (e: SingBoxConfigBuilder.BuildException) {
            assertTrue(e.message!!.contains("KCP", ignoreCase = true))
        }
    }
}
