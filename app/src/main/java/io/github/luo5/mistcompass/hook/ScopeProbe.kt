// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.hook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.util.SafeReflection

/** Only a version number leaves system_server. No target identifiers or coordinates. */
internal object ScopeProbe : BroadcastReceiver() {
    fun install(context: Context) {
        // Wait until the system main loop starts processing messages.
        Handler(Looper.getMainLooper()).post {
            SafeReflection.safeRun("ScopeProbe.register") {
                val filter = IntentFilter(ConfigManager.ACTION_CHECK)
                // Signature permission already provided by AndroidX Core in the merged manifest.
                val permission = ConfigManager.MODULE_PACKAGE_NAME + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
                if (Build.VERSION.SDK_INT >= 33) {
                    context.registerReceiver(this, filter, permission, null, Context.RECEIVER_EXPORTED)
                } else {
                    context.registerReceiver(this, filter, permission, null)
                }
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        SafeReflection.safeRun("ScopeProbe.check") {
            if (!isOrderedBroadcast || intent.action != ConfigManager.ACTION_CHECK) return@safeRun
            resultCode = ConfigManager.PROBE_ACTIVE
            val pending = goAsync()
            Thread({
                SafeReflection.safeRun("ScopeProbe.read") {
                    try {
                        pending.resultData = ConfigManager.HookConfigStore.readableVersion()?.toString()
                    } finally {
                        pending.finish()
                    }
                }
            }, "MistCompass-Status").start()
        }
    }
}
