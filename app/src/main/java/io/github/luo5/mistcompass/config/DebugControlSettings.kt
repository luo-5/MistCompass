// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import android.content.Context

/** Deliberately outside the simulation configuration and its import/export path. */
object DebugControlSettings {
    private fun prefs(context: Context) =
        context.getSharedPreferences("debug_control", Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean("opt_in", false)

    fun setEnabled(context: Context, value: Boolean) = synchronized(ConfigManager.AppConfigStore) {
        prefs(context).edit().putBoolean("opt_in", value).commit()
    }
}
