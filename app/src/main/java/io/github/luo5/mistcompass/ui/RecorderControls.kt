// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.android.material.snackbar.Snackbar
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.RecordingGuard
import io.github.luo5.mistcompass.databinding.ActivityMainBinding
import io.github.luo5.mistcompass.service.TrackRecorderService
import io.github.luo5.mistcompass.util.LatLng
import io.github.luo5.mistcompass.util.TrackRecorderBuffer
import java.util.concurrent.Executor

internal class RecorderControls(
    private val activity: MainActivity,
    private val binding: ActivityMainBinding,
    private val worker: Executor,
    private val deliveries: UiCallbacks,
    acceptRoute: (List<LatLng>) -> Unit
) {
    private val permissions = activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        startIfReady()
    }
    private val save = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/gpx+xml")
    ) { uri ->
        if (uri != null) {
            val points = TrackRecorderService.buffer.snapshot()
            worker.execute {
                val result = runCatching { Documents.write(activity, uri, TrackRecorderBuffer.export(points)) }
                deliveries.post {
                    if (!activity.isDestroyed) message(if (result.isSuccess) R.string.record_saved else R.string.report_failed)
                }
            }
        }
    }

    init {
        binding.recordToggle.setOnClickListener {
            when {
                TrackRecorderService.isRunning -> TrackRecorderService.stop(activity)
                !ConsentDialog.isAccepted(activity) || !RecordingGuard.canStart(activity) -> message(R.string.record_blocked)
                else -> {
                    val needed = mutableListOf<String>()
                    if (!hasLocation()) {
                        needed += Manifest.permission.ACCESS_COARSE_LOCATION
                        needed += Manifest.permission.ACCESS_FINE_LOCATION
                    }
                    if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
                        needed += Manifest.permission.POST_NOTIFICATIONS
                    }
                    if (needed.isEmpty()) startIfReady() else permissions.launch(needed.toTypedArray())
                }
            }
        }
        binding.recordExport.setOnClickListener { save.launch("MistCompass-track.gpx") }
        binding.recordReplay.setOnClickListener {
            val points = TrackRecorderBuffer.forReplay(TrackRecorderService.buffer.snapshot())
            if (points.size >= 2) {
                acceptRoute(points)
                Snackbar.make(binding.root, activity.getString(R.string.record_loaded, points.size), Snackbar.LENGTH_LONG).show()
            }
        }
        render()
    }

    private fun granted(name: String) =
        ContextCompat.checkSelfPermission(activity, name) == PackageManager.PERMISSION_GRANTED

    private fun hasLocation() =
        granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun message(id: Int) = Snackbar.make(binding.root, id, Snackbar.LENGTH_LONG).show()

    private fun startIfReady() {
        when {
            !ConsentDialog.isAccepted(activity) || !RecordingGuard.canStart(activity) -> message(R.string.record_blocked)
            !hasLocation() || !NotificationManagerCompat.from(activity).areNotificationsEnabled() ->
                message(R.string.record_permission)
            else -> runCatching { TrackRecorderService.start(activity) }
                .onFailure { message(R.string.record_permission) }
        }
    }

    fun render() = with(binding) {
        val count = TrackRecorderService.buffer.size
        val running = TrackRecorderService.isRunning
        recordCount.text = activity.getString(R.string.record_ready, count)
        recordToggle.setText(if (running) R.string.record_stop else R.string.record_start)
        recordExport.isEnabled = !running && count >= 1
        recordReplay.isEnabled = !running && count >= 2
    }
}
