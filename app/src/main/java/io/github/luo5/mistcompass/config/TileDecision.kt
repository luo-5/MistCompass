// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode

enum class TileDecision {
    OPEN_APP, UNAVAILABLE, START, STOP;

    companion object {
        fun decide(
            config: MockConfig,
            accepted: Boolean,
            standaloneRunning: Boolean,
            worldReadable: Boolean,
            expired: Boolean
        ): TileDecision {
            // An unavailable tile cannot be tapped. Keep consent reachable via an inactive tile.
            if (!accepted) return OPEN_APP
            val standalone = config.workMode == WorkMode.STANDALONE
            if (!standalone && !worldReadable) return UNAVAILABLE
            if (config.enabled && !expired && (!standalone || standaloneRunning)) return STOP
            return START
        }
    }
}
