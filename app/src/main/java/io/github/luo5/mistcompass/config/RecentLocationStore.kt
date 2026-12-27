// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import android.content.Context
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.util.CoordinateConverter
import io.github.luo5.mistcompass.util.LatLng
import java.util.Locale

object RecentLocationStore {
    private const val LIMIT = 15
    private const val KEY = "wgs84"
    private fun prefs(context: Context) = context.getSharedPreferences("recent_locations", Context.MODE_PRIVATE)

    private fun key(point: LatLng) = String.format(Locale.US, "%.6f,%.6f", point.lat, point.lng)

    internal fun clean(raw: String, newest: LatLng? = null): List<LatLng> {
        val stored = raw.lineSequence().mapNotNull { row ->
            val fields = row.split(',', limit = 3)
            if (fields.size != 2) return@mapNotNull null
            val lat = fields[0].toDoubleOrNull() ?: return@mapNotNull null
            val lng = fields[1].toDoubleOrNull() ?: return@mapNotNull null
            LatLng(lat, lng)
        }
        return (sequenceOf(newest).filterNotNull() + stored)
            .filter { CoordinateConverter.isValidCoordinate(it.lat, it.lng) }
            .distinctBy(::key).take(LIMIT).toList()
    }

    private fun raw(context: Context) = prefs(context).all[KEY] as? String ?: ""
    fun list(context: Context) = clean(raw(context))

    @Synchronized
    fun record(context: Context, config: MockConfig) {
        if (config.fuzzyMode.isNotEmpty()) return
        if (!config.enabled) return
        val point = if (config.isRouteReady()) LatLng(config.routeStartWgsLat, config.routeStartWgsLng)
            else LatLng(config.wgs84Lat, config.wgs84Lng)
        val updated = clean(raw(context), point)
        prefs(context).edit().putString(KEY, updated.joinToString("\n", transform = ::key)).apply()
    }

    @Synchronized
    fun clear(context: Context) = prefs(context).edit().clear().apply()
}
