package com.mrcvpn.app.core.parser

import com.mrcvpn.app.core.util.FormatUtils
import com.mrcvpn.app.vpn.VpnStateBus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class CountryAndFormatTest {

    @Test
    fun flagEmojiDetection() {
        // 🇩🇪 Frankfurt | 🇳🇱 Amsterdam
        val de = CountryDetector.detectFromName("🇩🇪 Frankfurt")
        assertEquals("DE", de)
        val nl = CountryDetector.detectFromName("🇳🇱 Amsterdam")
        assertEquals("NL", nl)
    }

    @Test
    fun keywordAndCodeDetection() {
        assertEquals("DE", CountryDetector.detectFromName("Germany · Frankfurt"))
        assertEquals("NL", CountryDetector.detectFromName("[NL] Amsterdam"))
        assertEquals("FI", CountryDetector.detectFromName("FI | Helsinki"))
        assertEquals("DE", CountryDetector.detectFromName("DE-Frankfurt 01"))
    }

    @Test
    fun unknownNameReturnsNull() {
        // "Server 01" must not be misread as a country code.
        assertNull(CountryDetector.detectFromName("Server 01"))
    }

    @Test
    fun formatsBytes() {
        assertEquals("0 B", FormatUtils.bytes(0, Locale.US))
        assertEquals("512 B", FormatUtils.bytes(512, Locale.US))
        assertEquals("1.0 KB", FormatUtils.bytes(1024, Locale.US))
        assertEquals("1.5 MB", FormatUtils.bytes(1_572_864, Locale.US))
    }

    @Test
    fun durationHms() {
        assertEquals("00:00", FormatUtils.durationHms(0))
        assertEquals("01:05", FormatUtils.durationHms(65_000))
        assertEquals("1:02:03", FormatUtils.durationHms(3_723_000))
    }

    @Test
    fun parsesSubscriptionUserInfo() {
        val info = FormatUtils.parseUserInfo(
            "upload=111; download=222; total=333333; expire=1893456000"
        )
        assertEquals(111L, info?.upload)
        assertEquals(222L, info?.download)
        assertEquals(333333L, info?.total)
        assertEquals(1893456000L, info?.expire)
        assertNull(FormatUtils.parseUserInfo(""))
        assertNull(FormatUtils.parseUserInfo(null))
    }

    @Test
    fun sanitizeRedactsSecrets() {
        val out = VpnStateBus.sanitize(
            "fetch https://user:supersecret@example.com/sub/token123 failed password=hunter2 uuid=abcd-1234"
        )
        assertFalse(out.contains("supersecret"))
        assertFalse(out.contains("hunter2"))
        assertFalse(out.contains("abcd-1234"))
        assertTrue(out.contains("***"))
        assertTrue(out.contains("example.com"))
    }
}
