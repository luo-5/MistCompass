// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import io.github.luo5.mistcompass.config.RestrictedPackages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FormUpdatesTest {
    @Test fun nestedRestorationDoesNotTriggerRouteEditSideEffects() {
        val form = FormUpdates()
        var route = "1,2\n3,4"
        var offset = 6500L
        fun onEndpointTextChanged() {
            if (!form.programmatic) {
                route = ""
                offset = 0L
            }
        }
        form.restoring {
            form.restoring { form.editPackages("org.example.programmatic") }
            onEndpointTextChanged()
        }
        assertEquals("1,2\n3,4", route)
        assertEquals(6500L, offset)
        assertTrue(form.packageSelection(emptySet()).first.isEmpty())
        onEndpointTextChanged()
        assertEquals("", route)
        assertEquals(0L, offset)
    }

    @Test fun interruptedRestorationPreservesTheOuterState() {
        val form = FormUpdates()
        assertThrows(IllegalStateException::class.java) { form.restoring { error("restore") } }
        assertFalse(form.programmatic)
        form.programmatic = true
        form.restoring { }
        assertTrue(form.programmatic)
    }

    @Test fun emptyPendingTextClearsPreviouslySelectedPackagesImmediately() {
        val form = FormUpdates()
        val initial = setOf("org.example.previous")
        assertEquals(initial, form.packageSelection(initial).first)
        form.editPackages("")
        assertEquals(emptySet<String>(), form.packageSelection(initial).first)
        form.editPackages("   ")
        assertTrue(form.packageSelection(initial).first.isEmpty())
    }

    @Test fun latestManualEditWinsBeforeDebounceEvenWhenTheFieldIsHidden() {
        val form = FormUpdates()
        form.editPackages("org.example.old")
        form.editPackages("org.example.new, " + RestrictedPackages.ALL.joinToString(","))
        val (allowed, blocked) = form.packageSelection(setOf("org.example.previous"))
        assertEquals(setOf("org.example.new"), allowed)
        assertEquals(RestrictedPackages.ALL, blocked)
    }

    @Test fun pickerReplacementDiscardsAStaleManualDraft() {
        val form = FormUpdates()
        form.editPackages("org.example.old")
        form.discardPending()
        val picker = setOf("org.example.picked")
        assertEquals(picker, form.packageSelection(picker).first)
    }
}
