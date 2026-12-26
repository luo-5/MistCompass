// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.RecordingGuard
import io.github.luo5.mistcompass.ui.ConsentDialog
import io.github.luo5.mistcompass.ui.MainActivity
import io.github.luo5.mistcompass.util.LatLng
import io.github.luo5.mistcompass.util.TrackRecorderBuffer

/** A user-started session. Nothing is persisted until the user exports the buffer. */
class TrackRecorderService : Service(), LocationListener {
    private val main = Handler(Looper.getMainLooper())
    private val notifications by lazy { requireNotNull(getSystemService(NotificationManager::class.java)) }
    private val locations by lazy { requireNotNull(getSystemService(LocationManager::class.java)) }
    private var ownsGuard = false
    private var stopping = false
    private var coarse = false
    private var provider = ""
    private var lastFixNanos = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != START || stopping) {
            endSession()
            return START_NOT_STICKY
        }
        if (ownsGuard) return START_NOT_STICKY
        try {
            coarse = !granted(Manifest.permission.ACCESS_FINE_LOCATION)
            val text = ContextCompat.getContextForLanguage(this)
            val title = text.getString(R.string.recorder_title)
            notifications.createNotificationChannel(NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW))
            check(authorized())
            provider = when {
                !coarse && locations.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                locations.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                else -> error("No location provider")
            }
            ownsGuard = RecordingGuard.tryStart(this)
            check(ownsGuard)
            showNotification(title, text)
            lastFixNanos = SystemClock.elapsedRealtimeNanos()
            locations.requestLocationUpdates(provider, 1000L, 0f, this, mainLooper)
            // All callbacks use the main looper. A failed start leaves the previous recording intact.
            buffer.clear()
            isRunning = true
            main.postDelayed(watchdog, 1000L)
        } catch (_: RuntimeException) {
            endSession()
            val text = ContextCompat.getContextForLanguage(this).getString(R.string.recorder_failed)
            Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        }
        return START_NOT_STICKY
    }

    private fun showNotification(title: String, text: Context) {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), flags)
        val stop = PendingIntent.getService(this, 0,
            Intent(this, TrackRecorderService::class.java).setAction(STOP), flags)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_nav_location)
            .setContentTitle(title)
            .setContentText(text.getString(R.string.recorder_running))
            .setContentIntent(open)
            .setDeleteIntent(stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, text.getString(R.string.notification_stop), stop)
            .build()
        startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun authorized(): Boolean =
        ConsentDialog.isAccepted(this) &&
            granted(if (coarse) Manifest.permission.ACCESS_COARSE_LOCATION else Manifest.permission.ACCESS_FINE_LOCATION) &&
            (Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)) &&
            notifications.areNotificationsEnabled() &&
            (notifications.getNotificationChannel(CHANNEL)?.importance ?: NotificationManager.IMPORTANCE_NONE) >
                NotificationManager.IMPORTANCE_NONE

    // Revocation can silence the provider completely, so callbacks alone cannot detect it.
    private val watchdog = object : Runnable {
        override fun run() {
            if (!isRunning || stopping) return
            val ready = runCatching { authorized() && locations.isProviderEnabled(provider) }.getOrDefault(false)
            if (ready) main.postDelayed(this, 1000L) else endSession()
        }
    }

    @Suppress("DEPRECATION")
    override fun onLocationChanged(location: Location) {
        if (stopping || !isRunning || location.provider != provider) return
        try {
            if (!authorized()) return endSession()
            val mock = if (Build.VERSION.SDK_INT >= 31) location.isMock else location.isFromMockProvider
            val stamp = location.elapsedRealtimeNanos
            if (mock || !location.hasAccuracy() || stamp <= lastFixNanos || stamp > SystemClock.elapsedRealtimeNanos()) return
            val point = LatLng(location.latitude, location.longitude)
            if (buffer.add(point, location.accuracy, coarse)) lastFixNanos = stamp
            if (buffer.size >= TrackRecorderBuffer.MAX_POINTS) endSession()
        } catch (_: RuntimeException) {
            endSession()
        }
    }

    override fun onProviderDisabled(provider: String) {
        if (this.provider == provider) endSession()
    }

    override fun onProviderEnabled(provider: String) = Unit

    @Deprecated("Required on Android 10")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    override fun onTaskRemoved(rootIntent: Intent?) = endSession()

    private fun endSession() {
        stopping = true
        isRunning = false
        main.removeCallbacksAndMessages(null)
        stopSelf()
    }

    override fun onDestroy() {
        stopping = true
        isRunning = false
        main.removeCallbacksAndMessages(null)
        if (ownsGuard) {
            runCatching { locations.removeUpdates(this) }
            RecordingGuard.finish()
            ownsGuard = false
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val START = "io.github.luo5.mistcompass.action.START_RECORDING"
        private const val STOP = "io.github.luo5.mistcompass.action.STOP_RECORDING"
        private const val CHANNEL = "mistcompass_recorder"
        private const val NOTIFICATION = 1201

        val buffer = TrackRecorderBuffer()

        @Volatile
        var isRunning = false
            private set

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, TrackRecorderService::class.java).setAction(START))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TrackRecorderService::class.java))
        }
    }
}
