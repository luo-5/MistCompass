// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import android.content.Context
import io.github.luo5.mistcompass.config.ConfigManager.CoordSystem
import io.github.luo5.mistcompass.util.MapTileValidator
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/** The built-in OSM layer is outside the editable list. A null selection always means OSM. */
class TileSourceStore internal constructor(
    private val read: () -> String?,
    private val write: (String) -> Unit
) {
    data class Source(val name: String, val url: String, val crs: CoordSystem)
    private data class Catalog(val sources: List<Source>, val active: String?)

    constructor(context: Context) : this(
        { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) },
        { data -> context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, data).remove("custom_tile_url").remove("custom_tile_crs").apply() }
    ) {
        if (read() == null) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val url = prefs.getString("custom_tile_url", null).orEmpty().trim()
            val crs = CoordSystem.entries.find { it.name == prefs.getString("custom_tile_crs", null) } ?: CoordSystem.WGS84
            if (MapTileValidator.isValidCustomTemplate(url)) {
                val host = runCatching { URI(url.replace("{s}", "a")
                    .replace("{x}", "0").replace("{y}", "0").replace("{z}", "0")).host }.getOrNull()
                val source = Source(host?.take(48).orEmpty(), url, crs)
                if (valid(source)) commit(listOf(source), null)
            }
        }
    }

    private fun valid(s: Source) = s.name.length in 1..48 &&
        s.name.isNotBlank() && s.name == s.name.trim() && s.name.none(Char::isISOControl) &&
        s.name.lowercase() !in setOf("osm", "openstreetmap") &&
        s.url.length <= 2048 && MapTileValidator.isValidCustomTemplate(s.url)

    private fun load(): Catalog {
        val empty = Catalog(emptyList(), null)
        val saved = read()?.takeIf { it.length <= 256 * 1024 } ?: return empty
        return runCatching {
            val json = JSONObject(saved)
            val entries = json.getJSONArray("sources")
            val items = linkedMapOf<String, Source>()
            for (i in 0 until minOf(MAX, entries.length())) {
                val row = entries.optJSONObject(i) ?: continue
                val crs = CoordSystem.entries.find { it.name == row.opt("crs") } ?: continue
                val s = Source(row.optString("name"), row.optString("url"), crs)
                if (valid(s)) items[s.name] = s
            }
            Catalog(items.values.toList(), json.optString("active").takeIf { it in items })
        }.getOrDefault(empty)
    }

    private fun commit(sources: List<Source>, selected: String?) {
        val array = JSONArray()
        for (s in sources) array.put(JSONObject().put("name", s.name).put("url", s.url).put("crs", s.crs.name))
        write(JSONObject().put("sources", array).put("active", selected.orEmpty()).toString())
    }

    fun list(): List<Source> = load().sources
    fun selected(): Source? = load().run { sources.find { it.name == active } }

    fun select(name: String?): Boolean {
        val sources = list()
        if (name != null && sources.none { it.name == name }) return false
        commit(sources, name)
        return true
    }

    fun save(source: Source): Boolean {
        if (!valid(source)) return false
        val items = list().filterNot { it.name == source.name }
        if (items.size >= MAX) return false
        commit(items + source, source.name)
        return true
    }

    fun delete(name: String) {
        val catalog = load()
        commit(catalog.sources.filterNot { it.name == name }, catalog.active?.takeUnless { it == name })
    }

    private companion object {
        const val MAX = 12
        const val PREFS = "mistcompass_map_prefs"
        const val KEY = "tile_catalog"
    }
}
