// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import java.util.concurrent.atomic.AtomicReference

/** Readers may race a prefs reload. Expiring one revision must never disable its successor. */
internal class HookSnapshot {
    private val state = AtomicReference(MockConfig())

    fun clear() = state.set(MockConfig())

    fun publish(next: MockConfig) {
        // File metadata can change without a new app save. Don't re-arm an expired version.
        state.updateAndGet { old ->
            if (next.configVersion > 0 && old.configVersion == next.configVersion && !old.enabled && next.enabled)
                old else next
        }
    }

    fun effective(wall: Long, elapsed: Long): MockConfig {
        while (true) {
            val current = state.get()
            if (!current.enabled || !AutoStop.expired(current, wall, elapsed)) return current
            val disabled = current.copy(enabled = false)
            if (state.compareAndSet(current, disabled)) return disabled
        }
    }
}
