// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import android.content.Context
import io.github.luo5.mistcompass.config.ConfigManager.AppConfigStore
import io.github.luo5.mistcompass.service.StandaloneLocationService

/** Admission and writes that can arm a simulation share AppConfigStore's monitor. */
object RecordingGuard {
    @Volatile var active = false
        private set

    internal fun available(enabled: Boolean, running: Boolean, recording: Boolean) =
        !enabled && !running && !recording

    fun canStart(context: Context): Boolean = synchronized(AppConfigStore) {
        available(AppConfigStore.load(context).enabled,
            StandaloneLocationService.isRunning || StandaloneLocationService.providersAttached, active)
    }

    fun tryStart(context: Context): Boolean = synchronized(AppConfigStore) {
        if (!canStart(context)) return false
        active = true
        true
    }

    fun finish() = synchronized(AppConfigStore) { active = false }
}
