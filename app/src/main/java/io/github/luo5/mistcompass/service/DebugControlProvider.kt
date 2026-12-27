// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.service

import android.app.ForegroundServiceStartNotAllowedException
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import io.github.luo5.mistcompass.config.AutoStop
import io.github.luo5.mistcompass.config.ConfigManager.AppConfigStore
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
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
        // Authorize before any parsing so unauthorized callers always get SecurityException.
        synchronized(AppConfigStore) {
            DebugControlDispatcher.authorize(uid, ConsentDialog.isAccepted(app), DebugControlSettings.enabled(app))
        }
        // Only use the app's own permissions for settings and foreground-service operations.
        val identity = Binder.clearCallingIdentity()
        return try {
            execute(uid, method, arg, extras)
        } catch (se: SecurityException) {
            throw se
        } catch (_: RuntimeException) {
            // Parsing failures and framework exceptions can carry raw arguments.
            Bundle().apply { putBoolean("ok", false) }
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    private fun execute(uid: Int, method: String, arg: String?, extras: Bundle?): Bundle {
        val app = requireNotNull(context).applicationContext
        // Perform envelope and GPX/Base64 validation outside AppConfigStore lock to avoid blocking the main thread.
        DebugControlDispatcher.checkEnvelope(method, extras?.size() ?: 0, arg)
        val fields = mutableMapOf<String, String>()
        if (extras != null) {
            for (key in extras.keySet()) {
                @Suppress("DEPRECATION")
                val value = extras.get(key)
                fields[key] = DebugControlDispatcher.pointField(key, value)
            }
        }
        val wall = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        val snapshot = AppConfigStore.load(app)
        val expiredSnapshot = AutoStop.expired(snapshot, wall, elapsed)
        val baseSnapshot = if (expiredSnapshot) snapshot.copy(enabled = false) else snapshot
        // Heavy parsing (e.g. up to 64 KiB Base64 + SAX GPX) runs lock-free here.
        val prepared = DebugControlDispatcher.prepare(method, fields, arg, baseSnapshot, wall, elapsed)

        return synchronized(AppConfigStore) {
            // Re-verify opt-in & consent inside lock before mutating state.
            DebugControlDispatcher.authorize(uid, ConsentDialog.isAccepted(app), DebugControlSettings.enabled(app))
            val current = AppConfigStore.load(app)
            val expired = AutoStop.expired(current, wall, elapsed)
            val saved = if (expired) current.copy(enabled = false) else current
            val next = if (current.configVersion == snapshot.configVersion) {
                prepared
            } else {
                DebugControlDispatcher.prepare(method, fields, arg, saved, wall, elapsed)
            }

            if (expired && StandaloneLocationService.isRunning) {
                StandaloneLocationService.stop(app)
                FloatingJoystickService.stop(app)
            }

            var errorCode: String? = null
            val ok = when (method) {
                "get_status" -> true
                "start" -> {
                    val started = try {
                        SimulationControl.setEnabled(app, true)
                    } catch (e: RuntimeException) {
                        if (Build.VERSION.SDK_INT >= 31 && e is ForegroundServiceStartNotAllowedException) {
                            errorCode = "foreground_required"
                        }
                        false
                    }
                    if (!started && errorCode == null && next.workMode == WorkMode.STANDALONE &&
                        Build.VERSION.SDK_INT >= 31 && !StandaloneLocationService.isRunning
                    ) {
                        errorCode = "foreground_or_permission_required"
                    }
                    started
                }
                "stop" -> SimulationControl.setEnabled(app, false)
                "set_point", "set_route_gpx" -> {
                    val savedOk = AppConfigStore.save(app, next)
                    if (savedOk && method == "set_route_gpx") {
                        FloatingJoystickService.stop(app)
                    }
                    savedOk
                }
                else -> false
            }
            Bundle().apply {
                putBoolean("ok", ok)
                if (errorCode != null) putString("error", errorCode)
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
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor = throw SecurityException()
    override fun getType(uri: Uri): String = throw SecurityException()
    override fun insert(uri: Uri, values: ContentValues?): Uri = throw SecurityException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw SecurityException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?,
                        selectionArgs: Array<out String>?): Int = throw SecurityException()
}
