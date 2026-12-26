// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.service

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import io.github.luo5.mistcompass.config.AutoStop
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.ConfigManager.AppConfigStore
import io.github.luo5.mistcompass.config.DebugControlDispatcher
import io.github.luo5.mistcompass.config.DebugControlSettings
import io.github.luo5.mistcompass.ui.ConsentDialog

/** Local, explicitly enabled ADB commands only. No tables, files, URI grants or query interface. */
class DebugControlProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val uid = Binder.getCallingUid()
        if (uid != Process.SHELL_UID && uid != Process.ROOT_UID) throw SecurityException()
        val app = requireNotNull(context).applicationContext
        return synchronized(AppConfigStore) {
            DebugControlDispatcher.authorize(uid, ConsentDialog.isAccepted(app), DebugControlSettings.enabled(app))
            // Only use the app's own permissions for settings and foreground-service operations.
            val identity = Binder.clearCallingIdentity()
            try {
                execute(method, arg, extras)
            } catch (_: RuntimeException) {
                // Parsing failures and framework exceptions can carry raw arguments.
                Bundle().apply { putBoolean("ok", false) }
            } finally {
                Binder.restoreCallingIdentity(identity)
            }
        }
    }

    private fun execute(method: String, arg: String?, extras: Bundle?): Bundle {
        val app = requireNotNull(context).applicationContext
        val fields = mutableMapOf<String, String>()
        if (extras != null) {
            require(extras.size() <= 3)
            for (key in extras.keySet()) {
                @Suppress("DEPRECATION")
                val value = extras.get(key)
                require(value is String || value is Number)
                fields[key] = value.toString()
            }
        }
        val wall = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        val current = AppConfigStore.load(app)
        val expired = AutoStop.expired(current, wall, elapsed)
        val saved = if (expired) current.copy(enabled = false) else current
        val next = DebugControlDispatcher.prepare(method, fields, arg, saved, wall, elapsed)
        val ok = when (method) {
            "get_status" -> true
            "start" -> if (next.enabled && (next.workMode == ConfigManager.WorkMode.LSPOSED ||
                StandaloneLocationService.isRunning)) true else SimulationControl.setEnabled(app, true)
            "stop" -> SimulationControl.setEnabled(app, false)
            "set_point", "set_route_gpx" -> AppConfigStore.save(app, next)
            else -> false
        }
        return Bundle().apply {
            putBoolean("ok", ok)
            if (method == "get_status") {
                putBoolean("enabled", next.enabled)
                putString("mode", next.workMode.name)
                putBoolean("standalone_running", StandaloneLocationService.isRunning)
                putBoolean("route", next.usesRoute())
                putBoolean("privacy_offset", next.fuzzyMode.isNotEmpty())
                putInt("selected_count", next.targetPackages.size)
            }
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor = throw SecurityException()
    override fun getType(uri: Uri): String = throw SecurityException()
    override fun insert(uri: Uri, values: ContentValues?): Uri = throw SecurityException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw SecurityException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?,
                        selectionArgs: Array<out String>?): Int = throw SecurityException()
}
