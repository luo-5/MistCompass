// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.RestrictedPackages

/** Android view restoration and explicit form binding can run nested text watchers. */
internal class FormUpdates {
    var programmatic = false

    fun restoring(block: () -> Unit) {
        val previous = programmatic
        programmatic = true
        try {
            block()
        } finally {
            programmatic = previous
        }
    }

    // Null means untouched. An empty string is an explicit request to clear the scope.
    private var pending: String? = null

    fun editPackages(text: String) {
        if (!programmatic) pending = text
    }

    fun discardPending() {
        pending = null
    }

    fun packageSelection(current: Set<String>): Pair<Set<String>, Set<String>> =
        RestrictedPackages.filterAllowed(pending?.let(ConfigManager::parseTargetPackages) ?: current)
}
