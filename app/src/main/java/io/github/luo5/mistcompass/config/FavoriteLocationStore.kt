// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.ui.ShortcutHelper
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 常用地点收藏夹本地存储（仅在模块 App 进程使用，不依赖 Xposed API）。
 */
object FavoriteLocationStore {

    private const val PREFS_NAME = "mistcompass_favorites"
    private const val KEY_FAVORITES_JSON = "favorites_json"
    private const val KEY_INITIALIZED = "favorites_initialized"

    data class FavoriteLocation(
        val id: String,
        val name: String,
        val lat: Double,
        val lng: Double,
        val coordSystem: ConfigManager.CoordSystem,
        val createdAt: Long
    )

    fun list(context: Context): List<FavoriteLocation> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_INITIALIZED, false)) {
            val seeded = defaultFavorites(context)
            saveList(context, seeded, publish = false)
            return seeded
        }
        val raw = prefs.getString(KEY_FAVORITES_JSON, "[]") ?: "[]"
        return parseJson(context, raw)
    }

    fun add(
        context: Context,
        name: String,
        lat: Double,
        lng: Double,
        coordSystem: ConfigManager.CoordSystem
    ): FavoriteLocation {
        require(io.github.luo5.mistcompass.util.CoordinateConverter.isValidCoordinate(lat, lng)) {
            "Invalid favorite coordinate: ($lat, $lng)"
        }
        val cleanName = name.trim().ifEmpty { context.getString(R.string.unnamed_location) }
        val item = FavoriteLocation(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            lat = lat,
            lng = lng,
            coordSystem = coordSystem,
            createdAt = System.currentTimeMillis()
        )
        val current = list(context).toMutableList()
        current.add(0, item)
        saveList(context, current)
        return item
    }

    fun delete(context: Context, id: String) {
        val current = list(context).filterNot { it.id == id }
        saveList(context, current)
    }

    fun clear(context: Context) {
        saveList(context, emptyList())
    }

    private fun saveList(context: Context, items: List<FavoriteLocation>, publish: Boolean = true) {
        val array = JSONArray()
        for (item in items) {
            if (!io.github.luo5.mistcompass.util.CoordinateConverter.isValidCoordinate(item.lat, item.lng)) {
                continue
            }
            try {
                val obj = JSONObject()
                    .put("id", item.id)
                    .put("name", item.name)
                    .put("lat", item.lat)
                    .put("lng", item.lng)
                    .put("coordSystem", item.coordSystem.name)
                    .put("createdAt", item.createdAt)
                array.put(obj)
            } catch (_: Throwable) {
                continue
            }
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_INITIALIZED, true)
            .putString(KEY_FAVORITES_JSON, array.toString())
            .apply()
        if (publish) ShortcutHelper.refresh(context)
    }

    private fun parseJson(context: Context, raw: String): List<FavoriteLocation> {
        val result = ArrayList<FavoriteLocation>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                val name = when (id) {
                    "preset-beijing-tiananmen" -> context.getString(R.string.preset_beijing)
                    "preset-shanghai-oriental-pearl" -> context.getString(R.string.preset_shanghai)
                    "preset-shenzhen-civic-center" -> context.getString(R.string.preset_shenzhen)
                    else -> obj.optString("name").ifBlank { context.getString(R.string.unnamed_location) }
                }
                val lat = obj.optDouble("lat", Double.NaN)
                val lng = obj.optDouble("lng", Double.NaN)
                if (!lat.isFinite() || !lng.isFinite()) continue
                val cs = try {
                    ConfigManager.CoordSystem.valueOf(obj.optString("coordSystem", ConfigManager.CoordSystem.GCJ02.name))
                } catch (_: Throwable) {
                    ConfigManager.CoordSystem.GCJ02
                }
                val createdAt = obj.optLong("createdAt", 0L)
                result.add(FavoriteLocation(id, name, lat, lng, cs, createdAt))
            }
        } catch (_: Throwable) {
        }
        return result
    }

    private fun defaultFavorites(context: Context): List<FavoriteLocation> {
        val now = System.currentTimeMillis()
        return listOf(
            FavoriteLocation(
                id = "preset-beijing-tiananmen",
                name = context.getString(R.string.preset_beijing),
                lat = 39.908823,
                lng = 116.397470,
                coordSystem = ConfigManager.CoordSystem.GCJ02,
                createdAt = now
            ),
            FavoriteLocation(
                id = "preset-shanghai-oriental-pearl",
                name = context.getString(R.string.preset_shanghai),
                lat = 31.239663,
                lng = 121.499763,
                coordSystem = ConfigManager.CoordSystem.GCJ02,
                createdAt = now
            ),
            FavoriteLocation(
                id = "preset-shenzhen-civic-center",
                name = context.getString(R.string.preset_shenzhen),
                lat = 22.543527,
                lng = 114.057939,
                coordSystem = ConfigManager.CoordSystem.GCJ02,
                createdAt = now
            )
        )
    }
}
