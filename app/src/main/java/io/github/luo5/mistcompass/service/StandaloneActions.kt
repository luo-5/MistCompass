// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.service

import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode

internal object StandaloneActions {
    /** addTestProvider succeeded but the permission may be revoked before enable. */
    inline fun enableProvider(enable: () -> Unit, rollback: () -> Unit): Boolean = try {
        enable()
        true
    } catch (_: RuntimeException) {
        runCatching(rollback)
        false
    }

    fun current(c: MockConfig, running: Boolean, session: Long, actionSession: Long) =
        running && session > 0 && actionSession == session && c.enabled && c.workMode == WorkMode.STANDALONE
}
