// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import io.github.luo5.mistcompass.config.FavoriteLocationStore.FavoriteLocation

/** A visible row may predate the last asynchronous ListAdapter diff. */
internal data class FavoriteEdit(
    val id: String,
    val pinned: Boolean? = null,
    val tags: List<String>? = null
) {
    fun applyTo(latest: List<FavoriteLocation>): FavoriteLocation? {
        val item = latest.firstOrNull { it.id == id } ?: return null
        return item.copy(pinned = pinned ?: item.pinned, tags = tags ?: item.tags)
    }
}
