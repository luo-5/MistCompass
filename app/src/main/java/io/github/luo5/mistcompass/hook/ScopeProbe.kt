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
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Only a version number leaves system_server. No target identifiers or coordinates. */
internal object ScopeProbe : BroadcastReceiver() {

    private val RETRY_DELAYS_MS = longArrayOf(0L, 5_000L, 15_000L, 30_000L)
    private val registered = AtomicBoolean(false)
    private val installScheduled = AtomicBoolean(false)

    @Volatile
    private var statusExecutor: ExecutorService? = null

    private fun getExecutor(): ExecutorService {
        statusExecutor?.let { if (!it.isShutdown) return it }
        synchronized(this) {
            statusExecutor?.let { if (!it.isShutdown) return it }
            val created = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "MistCompass-Status").apply { isDaemon = true }
            }
            statusExecutor = created
            return created
        }
    }

    fun install(context: Context) {
        if (registered.get() || !installScheduled.compareAndSet(false, true)) return
        val appContext = context.applicationContext ?: context
        attemptRegister(appContext, attemptIndex = 0)
    }

    private fun attemptRegister(context: Context, attemptIndex: Int) {
        if (registered.get() || attemptIndex >= RETRY_DELAYS_MS.size) return
        val delayMs = RETRY_DELAYS_MS[attemptIndex]
        Handler(Looper.getMainLooper()).postDelayed({
            if (registered.get()) return@postDelayed
            var ok = false
            SafeReflection.safeRun("ScopeProbe.register") {
                val filter = IntentFilter(ConfigManager.ACTION_CHECK)
                // Signature permission already provided by AndroidX Core in the merged manifest.
                val permission = ConfigManager.MODULE_PACKAGE_NAME + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
                if (Build.VERSION.SDK_INT >= 33) {
                    context.registerReceiver(this, filter, permission, null, Context.RECEIVER_EXPORTED)
                } else {
                    context.registerReceiver(this, filter, permission, null)
                }
                registered.set(true)
                ok = true
            }
            if (!ok) {
                attemptRegister(context, attemptIndex + 1)
            }
        }, delayMs)
    }

    override fun onReceive(context: Context, intent: Intent) {
        SafeReflection.safeRun("ScopeProbe.check") {
            if (!isOrderedBroadcast || intent.action != ConfigManager.ACTION_CHECK) return@safeRun
            resultCode = ConfigManager.PROBE_ACTIVE
            val pending = goAsync()
            try {
                getExecutor().execute {
                    SafeReflection.safeRun("ScopeProbe.read") {
                        try {
                            pending.resultData = ConfigManager.HookConfigStore.readableVersion()?.toString()
                        } finally {
                            pending.finish()
                        }
                    }
                }
            } catch (_: Throwable) {
                pending.finish()
            }
        }
    }
}
