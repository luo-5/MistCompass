// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.service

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
import io.github.luo5.mistcompass.config.TileDecision
import io.github.luo5.mistcompass.ui.ConsentDialog
import io.github.luo5.mistcompass.ui.MainActivity

class MistCompassTileService : TileService() {
    private val handler = Handler(Looper.getMainLooper())

    // Observe foreground service startup, notification actions and expiry only while visible.
    private val refresh = object : Runnable {
        override fun run() {
            update()
            handler.postDelayed(this, 2000L)
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        handler.removeCallbacks(refresh)
        refresh.run()
    }

    override fun onStopListening() {
        handler.removeCallbacks(refresh)
        super.onStopListening()
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresh)
        super.onDestroy()
    }

    private fun update(): TileDecision {
        val accepted = ConsentDialog.isAccepted(this)
        val config = AppConfigStore.load(this)
        val standalone = config.workMode == WorkMode.STANDALONE
        val decision = TileDecision.decide(
            config, accepted, StandaloneLocationService.isRunning,
            standalone || AppConfigStore.isWorldReadableAvailable(this),
            AutoStop.expired(config, System.currentTimeMillis(), SystemClock.elapsedRealtime())
        )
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
        return decision
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { toggle() } else toggle()
    }

    private fun toggle() {
        val decision = update()
        if (decision == TileDecision.OPEN_APP || decision == TileDecision.UNAVAILABLE ||
            !runCatching { SimulationControl.setEnabled(this, decision == TileDecision.START) }.getOrDefault(false)
        ) {
            val intent = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
        update()
    }
}
