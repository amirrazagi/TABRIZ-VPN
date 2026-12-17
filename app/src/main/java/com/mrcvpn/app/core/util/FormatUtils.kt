package com.mrcvpn.app.core.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow

/** Locale-aware formatting helpers shared by UI and the VPN notification. */
object FormatUtils {

    fun bytes(value: Long, locale: Locale = Locale.getDefault()): String {
        if (value < 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = value.toDouble()
        var idx = 0
        while (v >= 1024 && idx < units.lastIndex) {
            v /= 1024
            idx++
        }
        val formatted = if (idx == 0) {
            value.toString()
        } else if (v >= 100) {
            String.format(locale, "%.0f", v)
        } else {
            String.format(locale, "%.1f", v)
        }
        return "$formatted ${units[idx]}"
    }

    fun speed(bytesPerSecond: Long, locale: Locale = Locale.getDefault()): String =
        "${bytes(bytesPerSecond, locale)}/s"

    /** 3723000 -> "1:02:03" (or "02:03" under an hour). */
    fun durationHms(millis: Long): String {
        if (millis < 0) return "0:00"
        val totalSec = millis / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }

    /** Human duration for totals, e.g. "3 h 12 m". */
    fun durationHuman(millis: Long, locale: Locale = Locale.getDefault()): String {
        if (millis <= 0) return "0"
        val totalMin = millis / 60000
        val d = totalMin / (24 * 60)
        val h = (totalMin % (24 * 60)) / 60
        val m = totalMin % 60
        val parts = mutableListOf<String>()
        if (d > 0) parts += String.format(locale, "%d d", d)
        if (h > 0) parts += String.format(locale, "%d h", h)
        if (m > 0 || parts.isEmpty()) parts += String.format(locale, "%d min", m)
        return parts.joinToString(" ")
    }

    fun dateTime(epochMs: Long, locale: Locale = Locale.getDefault()): String {
        if (epochMs <= 0) return ""
        return SimpleDateFormat.getDateTimeInstance(
            SimpleDateFormat.MEDIUM, SimpleDateFormat.SHORT, locale
        ).format(Date(epochMs))
    }

    fun date(epochMs: Long, locale: Locale = Locale.getDefault()): String {
        if (epochMs <= 0) return ""
        return SimpleDateFormat.getDateInstance(SimpleDateFormat.MEDIUM, locale)
            .format(Date(epochMs))
    }

    /**
     * Parses a `subscription-userinfo` response header, e.g.
     * `upload=123; download=456; total=10737418240; expire=1893456000`.
     * Returns null when nothing recognisable is present. Values are bytes
     * (expire is epoch seconds) exactly as sent by the panel.
     */
    fun parseUserInfo(header: String?): com.mrcvpn.app.core.model.SubUserInfo? {
        if (header.isNullOrBlank()) return null
        val values = mutableMapOf<String, Long>()
        for (part in header.split(";")) {
            val kv = part.trim().split("=", limit = 2)
            if (kv.size != 2) continue
            val key = kv[0].trim().lowercase()
            val num = kv[1].trim().toLongOrNull() ?: continue
            values[key] = num
        }
        if (values.isEmpty()) return null
        return com.mrcvpn.app.core.model.SubUserInfo(
            upload = values["upload"],
            download = values["download"],
            total = values["total"],
            expire = values["expire"],
        )
    }

    fun pingLabel(pingMs: Int?): String = pingMs?.takeIf { it >= 0 }?.toString() ?: "—"

    fun log10Safe(value: Double): Double = if (value <= 0) 0.0 else log10(value)
    fun pow10(exp: Double): Double = 10.0.pow(exp)
}
