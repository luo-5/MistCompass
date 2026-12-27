// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.service

import android.content.Context
import android.os.SystemClock
import io.github.luo5.mistcompass.config.AutoStop
import io.github.luo5.mistcompass.config.RecordingGuard
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.AppConfigStore
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import io.github.luo5.mistcompass.ui.ConsentDialog
import io.github.luo5.mistcompass.util.RootShellHelper

object SimulationControl {
    internal fun transition(
        saved: MockConfig, enabled: Boolean, accepted: Boolean, recording: Boolean, mockAllowed: Boolean,
        wall: Long, elapsed: Long
    ): MockConfig? {
        if (!enabled) return saved.copy(enabled = false, joystickSpeed = 0f, joystickElapsed = 0)
        if (!accepted || recording) return null
        if (saved.workMode == WorkMode.STANDALONE && !mockAllowed) return null
        if (saved.workMode == WorkMode.LSPOSED && !saved.globalMode &&
            saved.targetPackages.isEmpty() && saved.policies.isEmpty()) return null
        // A repeated start must not extend the timer or reset a paused route.
        if (saved.enabled && !AutoStop.expired(saved, wall, elapsed)) return saved
        val draft = saved.copy(enabled = true, routePaused = false, routeOffsetMs = 0L,
            routeStartTimeMs = wall, routeStartElapsedMs = elapsed, joystickSpeed = 0f, joystickElapsed = 0L)
        return AutoStop.arm(draft, saved.copy(enabled = false), wall, elapsed)
    }

    fun setEnabled(context: Context, enabled: Boolean): Boolean = synchronized(AppConfigStore) {
        val saved = AppConfigStore.load(context)
        val standalone = saved.workMode == WorkMode.STANDALONE
        val next = transition(saved, enabled, ConsentDialog.isAccepted(context), RecordingGuard.active,
            !enabled || !standalone || RootShellHelper.hasMockLocationPermission(context),
            System.currentTimeMillis(), SystemClock.elapsedRealtime()) ?: return false
        if (next === saved && (!standalone || StandaloneLocationService.isRunning)) return true
        if (!AppConfigStore.saveIfCurrent(context, saved.configVersion, next)) return false
        try {
            if (enabled && standalone) {
                StandaloneLocationService.start(context)
            } else {
                StandaloneLocationService.stop(context)
                if (!enabled) FloatingJoystickService.stop(context)
            }
            true
        } catch (_: RuntimeException) {
            if (!saved.enabled) {
                AppConfigStore.save(context, next.copy(enabled = false))
            }
            false
        }
    }
}
