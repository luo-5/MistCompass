// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import java.net.URI

/** Parses text only. Links are never opened or resolved. */
object CoordinateTextParser {
    data class Result(val point: LatLng, val reversed: Boolean = false, val wgs84: Boolean = false)

    private const val NUMBER = """[+-]?(?:\d+(?:\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?"""
    private val number = Regex(NUMBER)
    private val pair = Regex("""($NUMBER)(?:\s*[,，;；]\s*|\s+)($NUMBER)""")
    private const val ANGLE = """(\d{1,3})\s*°\s*(\d{1,2})\s*['′]\s*(\d{1,2}(?:\.\d+)?)\s*["″]\s*([NSEW])"""
    private val dms = Regex("""$ANGLE\s*[,，]?\s*$ANGLE""", RegexOption.IGNORE_CASE)
    private val map = Regex("""map=\d{1,2}(?:\.\d+)?/($NUMBER)/($NUMBER)(?:&.*)?""")
    private val geo = Regex("""geo:($NUMBER),($NUMBER)(?:,($NUMBER))?(?:;u=\d+(?:\.\d+)?)?(?:\?.+)?""", RegexOption.IGNORE_CASE)

    fun parse(raw: String): Result? {
        if (raw.length > 4096) return null
        val input = raw.trim()
        pair.matchEntire(input)?.let {
            val (a, b) = it.destructured
            val x = a.toDoubleOrNull() ?: return null
            val y = b.toDoubleOrNull() ?: return null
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
            if (altitude.isNotEmpty() && altitude.toDoubleOrNull()?.isFinite() != true) return null
            return wgs(lat, lng)
        }
        val uri = runCatching { URI(input) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.userInfo != null ||
            uri.host?.lowercase() !in setOf("openstreetmap.org", "www.openstreetmap.org", "osm.org")
        ) return null
        val query = uri.query.orEmpty().split('&').groupBy { it.substringBefore('=') }
        if ("mlat" in query || "mlon" in query) {
            fun marker(key: String) = query[key]?.singleOrNull()?.substringAfter('=', "")
            return wgs(marker("mlat") ?: return null, marker("mlon") ?: return null)
        }
        val (lat, lng) = map.matchEntire(uri.fragment.orEmpty())?.destructured ?: return null
        return wgs(lat, lng)
    }

    private fun wgs(a: String, b: String): Result? {
        if (!number.matches(a) || !number.matches(b)) return null
        val lat = a.toDoubleOrNull() ?: return null
        val lng = b.toDoubleOrNull() ?: return null
        return Result(LatLng(lat, lng), wgs84 = true).takeIf { CoordinateConverter.isValidCoordinate(lat, lng) }
    }
}
