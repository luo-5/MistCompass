// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import java.net.URI

/** Parses text only. Links are never opened or resolved. */
object CoordinateTextParser {
    data class Result(val point: LatLng, val reversed: Boolean = false, val wgs84: Boolean = false)

    private const val MAX_INPUT = 4096
    private const val NUMBER = """[+-]?(?:[0-9]{1,64}(?:\.[0-9]{1,64})?|\.[0-9]{1,64})(?:[eE][+-]?[0-9]{1,4})?"""
    private val number = Regex(NUMBER)
    private val pair = Regex("""($NUMBER)(?:\s*+[,，;；]\s*+|\s++)($NUMBER)""")
    private const val ANGLE = """([0-9]{1,3})\s*+°\s*+([0-9]{1,2})\s*+['′]\s*+([0-9]{1,2}(?:\.[0-9]{1,32})?)\s*+["″]\s*+([NSEW])"""
    private val dms = Regex("""$ANGLE\s*+[,，]?\s*+$ANGLE""", RegexOption.IGNORE_CASE)
    private val map = Regex("""map=[0-9]{1,2}(?:\.[0-9]{1,32})?/($NUMBER)/($NUMBER)(?:&.*)?""")
    private val geo = Regex("""geo:($NUMBER),($NUMBER)(?:,($NUMBER))?(?:;u=[0-9]{1,32}(?:\.[0-9]{1,32})?)?(?:\?.+)?""", RegexOption.IGNORE_CASE)
    private val hosts = setOf("openstreetmap.org", "www.openstreetmap.org", "osm.org")

    fun parse(raw: String): Result? {
        if (raw.length !in 1..MAX_INPUT || '\u0000' in raw || '\uFFFD' in raw) return null
        val input = raw.trim()
        pair.matchEntire(input)?.let {
            val (a, b) = it.destructured
            val x = finite(a) ?: return null
            val y = finite(b) ?: return null
            return when {
                CoordinateConverter.isValidCoordinate(x, y) -> Result(LatLng(x, y))
                CoordinateConverter.isValidCoordinate(y, x) -> Result(LatLng(y, x), reversed = true)
                else -> null
            }
        }
        dms.matchEntire(input)?.let {
            val parts = it.groupValues
            fun degrees(i: Int): Double? {
                val minutes = parts[i + 1].toInt()
                val seconds = parts[i + 2].toDouble()
                if (minutes >= 60 || seconds >= 60) return null
                val sign = if (parts[i + 3].uppercase() in listOf("S", "W")) -1 else 1
                return sign * (parts[i].toInt() + minutes / 60.0 + seconds / 3600.0)
            }
            val firstLat = parts[4].uppercase() in listOf("N", "S")
            if (firstLat == (parts[8].uppercase() in listOf("N", "S"))) return null
            val lat = degrees(if (firstLat) 1 else 5) ?: return null
            val lng = degrees(if (firstLat) 5 else 1) ?: return null
            return Result(LatLng(lat, lng)).takeIf { CoordinateConverter.isValidCoordinate(lat, lng) }
        }
        geo.matchEntire(input)?.let {
            val (lat, lng, altitude) = it.destructured
            if (altitude.isNotEmpty() && finite(altitude) == null) return null
            return wgs(lat, lng)
        }
        val uri = runCatching { URI(input) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.userInfo != null ||
            uri.host?.lowercase() !in hosts
        ) return null
        val query = uri.query.orEmpty()
        if ('\uFFFD' in query || '\uFFFD' in uri.fragment.orEmpty()) return null
        var markerLat: String? = null
        var markerLng: String? = null
        var count = 0
        for (field in query.splitToSequence('&')) {
            if (++count > 64) return null
            when (field.substringBefore('=')) {
                "mlat" -> if (markerLat != null) return null else markerLat = field.substringAfter('=', "")
                "mlon" -> if (markerLng != null) return null else markerLng = field.substringAfter('=', "")
            }
        }
        if (markerLat != null || markerLng != null) return wgs(markerLat ?: return null, markerLng ?: return null)
        val (lat, lng) = map.matchEntire(uri.fragment.orEmpty())?.destructured ?: return null
        return wgs(lat, lng)
    }

    private fun finite(raw: String): Double? =
        raw.takeIf { it.length <= 64 && number.matches(it) }?.toDoubleOrNull()?.takeIf { it.isFinite() }

    private fun wgs(a: String, b: String): Result? {
        val lat = finite(a) ?: return null
        val lng = finite(b) ?: return null
        return Result(LatLng(lat, lng), wgs84 = true).takeIf { CoordinateConverter.isValidCoordinate(lat, lng) }
    }
}
