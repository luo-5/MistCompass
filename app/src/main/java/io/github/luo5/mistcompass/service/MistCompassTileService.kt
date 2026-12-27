// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.AutoStop
import io.github.luo5.mistcompass.config.ConfigManager.AppConfigStore
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.RunSchedule
import io.github.luo5.mistcompass.config.TileDecision
import io.github.luo5.mistcompass.ui.ConsentDialog
import io.github.luo5.mistcompass.ui.MainActivity

class MistCompassTileService : TileService() {
    private val handler = Handler(Looper.getMainLooper())

    @Volatile private var listening = false
    private val refresh = Runnable { if (listening) update() }
    private val changed: () -> Unit = {
        if (listening) {
            handler.removeCallbacks(refresh)
            handler.post(refresh)
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        listening = true
        RuntimeChanges.add(changed)
        update()
    }

    private fun detach() {
        listening = false
        RuntimeChanges.remove(changed)
        handler.removeCallbacksAndMessages(null)
    }

    override fun onStopListening() {
        detach()
        super.onStopListening()
    }

    override fun onDestroy() {
        detach()
        super.onDestroy()
    }

    private fun decide(config: MockConfig, accepted: Boolean) = TileDecision.decide(
        config, accepted, StandaloneLocationService.isRunning,
        config.workMode == WorkMode.STANDALONE || AppConfigStore.isWorldReadableAvailable(this),
        AutoStop.expired(config, System.currentTimeMillis(), SystemClock.elapsedRealtime())
    )

    private fun update(optimisticStandaloneActive: Boolean = false) {
        val accepted = ConsentDialog.isAccepted(this)
        val config = AppConfigStore.load(this)
        val standalone = config.workMode == WorkMode.STANDALONE
        val decision = if (optimisticStandaloneActive && standalone && config.enabled && accepted) {
            TileDecision.STOP
        } else {
            decide(config, accepted)
        }
        val localized = ContextCompat.getContextForLanguage(this)
        qsTile?.apply {
            label = localized.getString(R.string.tile_label)
            subtitle = localized.getString(when {
                !accepted -> R.string.consent_title
                decision == TileDecision.UNAVAILABLE -> R.string.status_prefs_warn_title
                standalone -> R.string.mode_standalone
                else -> R.string.mode_lsposed
            })
            state = when (decision) {
                TileDecision.STOP -> Tile.STATE_ACTIVE
                TileDecision.UNAVAILABLE -> Tile.STATE_UNAVAILABLE
                else -> Tile.STATE_INACTIVE
            }
            updateTile()
        }
        handler.removeCallbacks(refresh)
        if (listening && decision == TileDecision.STOP) {
            RunSchedule.deadline(config, System.currentTimeMillis(), SystemClock.elapsedRealtime())
                ?.let { handler.postDelayed(refresh, it.coerceAtLeast(1)) }
        }
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { toggle() } else toggle()
    }

    // The PendingIntent overload is unavailable on Android 10–13.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun openLegacy(intent: Intent) = startActivityAndCollapse(intent)

    private fun toggle() {
        var startedStandalone = false
        var startAttempted = false
        val handled = runCatching {
            synchronized(AppConfigStore) {
                val cfg = AppConfigStore.load(this)
                val decision = decide(cfg, ConsentDialog.isAccepted(this))
                startAttempted = decision == TileDecision.START
                val ok = decision != TileDecision.OPEN_APP && decision != TileDecision.UNAVAILABLE &&
                    SimulationControl.setEnabled(this, decision == TileDecision.START)
                startedStandalone = ok && decision == TileDecision.START && cfg.workMode == WorkMode.STANDALONE
                ok
            }
        }.getOrDefault(false)
        if (!handled) {
            val intent = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_TILE_START_REQUEST, startAttempted)
            runCatching {
                if (Build.VERSION.SDK_INT >= 34) {
                    startActivityAndCollapse(
                        PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    )
                } else openLegacy(intent)
            }
        }
        update(optimisticStandaloneActive = startedStandalone)
    }
}
