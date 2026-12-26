// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.service

import android.content.Context
import android.os.SystemClock
import io.github.luo5.mistcompass.config.AutoStop
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.ConfigManager.AppConfigStore
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import io.github.luo5.mistcompass.ui.ConsentDialog
import io.github.luo5.mistcompass.util.RootShellHelper

object SimulationControl {
    fun setEnabled(context: Context, enabled: Boolean): Boolean = synchronized(AppConfigStore) {
        if (enabled && !ConsentDialog.isAccepted(context)) return false
        val saved = ConfigManager.normalizeConfig(AppConfigStore.load(context))
        val standalone = saved.workMode == WorkMode.STANDALONE
        if (enabled && standalone && !RootShellHelper.hasMockLocationPermission(context)) return false
        if (enabled && !standalone && !saved.globalMode && saved.targetPackages.isEmpty() && saved.policies.isEmpty()) return false
        val wall = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        val draft = if (enabled) saved.copy(enabled = true, routePaused = false, routeOffsetMs = 0L,
            routeStartTimeMs = wall, routeStartElapsedMs = elapsed) else saved.copy(enabled = false)
        val next = AutoStop.arm(draft, saved.copy(enabled = false), wall, elapsed)
        if (!AppConfigStore.save(context, next)) return false
        try {
            if (enabled && standalone) StandaloneLocationService.start(context)
            else StandaloneLocationService.stop(context)
            true
        } catch (_: RuntimeException) {
            AppConfigStore.save(context, next.copy(enabled = false))
            false
        }
    }
}
