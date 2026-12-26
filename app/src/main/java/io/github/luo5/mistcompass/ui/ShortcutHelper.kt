// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.FavoriteLocationStore
import io.github.luo5.mistcompass.config.FavoriteLocationStore.FavoriteLocation
import io.github.luo5.mistcompass.util.CoordinateConverter

/** Launcher entries use stable favorite IDs. Coordinates never leave the private store. */
object ShortcutHelper {
    const val EXTRA_ID = "io.github.luo5.mistcompass.extra.FAVORITE_ID"

    internal data class Entry(val id: String, val label: String)

    internal fun entries(items: List<FavoriteLocation>): List<Entry> = items.asSequence()
        .filter { it.id.isNotBlank() && it.name.isNotBlank() }
        .filter { CoordinateConverter.isValidCoordinate(it.lat, it.lng) }
        .distinctBy { it.id }
        .take(3)
        .map { Entry(it.id, it.name.trim()) }
        .toList()

    fun refresh(context: Context) {
        runCatching {
            val entries = entries(FavoriteLocationStore.list(context))
                .take(ShortcutManagerCompat.getMaxShortcutCountPerActivity(context).coerceAtLeast(0))
            val existing = ShortcutManagerCompat.getDynamicShortcuts(context).sortedBy { it.rank }
            if (existing.map { Entry(it.id, it.shortLabel.toString()) } == entries) return
            val shortcuts = entries.mapIndexed { rank, entry ->
                val intent = Intent(context, MainActivity::class.java)
                    .setAction(Intent.ACTION_VIEW)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(EXTRA_ID, entry.id)
                ShortcutInfoCompat.Builder(context, entry.id)
                    .setShortLabel(entry.label)
                    .setRank(rank)
                    .setIcon(IconCompat.createWithResource(context, R.drawable.ic_nav_location))
                    .setIntent(intent)
                    .build()
            }
            // A launcher may throttle updates. Retry on the next refresh.
            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
        }
    }
}
