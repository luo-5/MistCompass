// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode

/** App-process only. The store is the sole writer; hooks have a separate, reloadable cache. */
internal class ConfigSnapshot {
    @Volatile private var published: MockConfig? = null

    fun current(): MockConfig? = published

    fun publish(config: MockConfig) {
        published = config
    }

    /** A newer scrubbed marker means the app exited between the two preference writes. */
    fun recover(local: MockConfig, shared: MockConfig): MockConfig {
        if (shared.configVersion < local.configVersion ||
            shared.configVersion == local.configVersion && shared.updatedAt <= local.updatedAt
        ) return local
        return if (shared.workMode == WorkMode.LSPOSED && shared.enabled) shared
        else local.copy(enabled = false, configVersion = shared.configVersion, updatedAt = shared.updatedAt)
    }

    /** Fail safe if storing a permission/expiry stop failed. Never cancel a newer run. */
    fun stopLocally(expected: Long): Boolean {
        val current = published ?: return false
        if (current.workMode != WorkMode.STANDALONE || current.configVersion != expected) return false
        publish(current.copy(enabled = false, joystickSpeed = 0f, joystickElapsed = 0))
        return true
    }

    fun accepts(expected: Long, enabled: Boolean, recording: Boolean) =
        published?.configVersion == expected && !(enabled && recording)
}
