// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import io.github.luo5.mistcompass.config.ConfigManager.CoordSystem
import io.github.luo5.mistcompass.config.FavoriteLocationStore.FavoriteLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FavoriteEditTest {
    private val item = FavoriteLocation("a", "A", 1.0, 2.0, CoordSystem.WGS84, 10L)

    @Test fun pinAndTagActionsFromTheSameVisibleRowComposeInEitherOrder() {
        val pin = FavoriteEdit(item.id, pinned = true)
        val tags = FavoriteEdit(item.id, tags = listOf("park"))
        val expected = item.copy(pinned = true, tags = listOf("park"))
        val first = requireNotNull(pin.applyTo(listOf(item)))
        val second = requireNotNull(tags.applyTo(listOf(item)))
        assertEquals(expected, tags.applyTo(listOf(first)))
        assertEquals(expected, pin.applyTo(listOf(second)))
    }

    @Test fun explicitEmptyTagsAndUnpinAreNotConfusedWithAnUnchangedField() {
        val current = item.copy(pinned = true, tags = listOf("park"))
        assertEquals(current.copy(tags = emptyList()), FavoriteEdit("a", tags = emptyList()).applyTo(listOf(current)))
        assertEquals(current.copy(pinned = false), FavoriteEdit("a", pinned = false).applyTo(listOf(current)))
    }

    @Test fun staleClickCannotEditAnotherRowOrRestoreADeletedOne() {
        assertNull(FavoriteEdit("removed", pinned = true).applyTo(listOf(item)))
    }
}
