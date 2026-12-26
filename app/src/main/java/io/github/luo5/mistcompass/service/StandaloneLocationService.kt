// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.Playback
import io.github.luo5.mistcompass.config.AutoStop
import io.github.luo5.mistcompass.config.RecentLocationStore
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.ui.MainActivity
import io.github.luo5.mistcompass.util.MockLocationFactory
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 独立模式前台定位服务（免 LSPosed、免重启）：
 * 通过 Android 标准 TestProvider 接口周期推送模拟坐标与动态轨迹。
 * 支持热重载配置、通知栏停止同步及权限失效自动清理。
 */
class StandaloneLocationService : Service() {

    private val localized: Context
        get() = androidx.core.content.ContextCompat.getContextForLanguage(this)

    private var scheduledIntervalMs = 0L
    private var scheduler: ScheduledExecutorService? = null
    private val activeProviders = CopyOnWriteArrayList<String>()
    private val tickCounter = AtomicInteger(0)

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafely(notification: Notification) {
        ensureNotificationChannel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildPlaceholderStopNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nav_location)
            .setContentTitle(localized.getString(R.string.notification_stopping))
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun stopForegroundAndSelf() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (_: Throwable) {
        }
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_TOGGLE_PAUSE) {
            val saved = ConfigManager.AppConfigStore.load(this)
            if (isRunning && saved.enabled && saved.workMode == ConfigManager.WorkMode.STANDALONE &&
                saved.isRouteReady() && !expired(saved)
            ) {
                val next = Playback.change(saved, System.currentTimeMillis(), SystemClock.elapsedRealtime(),
                    paused = !saved.routePaused)
                if (ConfigManager.AppConfigStore.save(this, next)) {
                    startForegroundSafely(buildNotification(next, null))
                    notifyStateChanged(running = true, enabled = true)
                }
                return START_STICKY
            }
        }

        if (intent?.action == ACTION_STOP) {
            startForegroundSafely(buildPlaceholderStopNotification())
            val cfg = ConfigManager.AppConfigStore.load(this)
            if (cfg.enabled) {
                ConfigManager.AppConfigStore.save(this, cfg.copy(enabled = false))
            }
            isRunning = false
            notifyStateChanged(running = false, enabled = false)
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        val config = ConfigManager.AppConfigStore.load(this)
        if (!config.enabled || config.workMode != ConfigManager.WorkMode.STANDALONE || !config.isCoordinateReady()) {
            startForegroundSafely(buildPlaceholderStopNotification())
            isRunning = false
            notifyStateChanged(running = false, enabled = config.enabled)
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        if (expired(config)) {
            startForegroundSafely(buildPlaceholderStopNotification())
            stopExpired(config)
            return START_NOT_STICKY
        }

        startForegroundSafely(buildNotification(config, null))

        // 若已在运行且 TestProvider 正常，则直接热刷新配置，避免断流间隙
        if (activeProviders.isEmpty()) {
            setupTestProviders()
        }
        if (activeProviders.isEmpty()) {
            // 未具备模拟位置权限或系统拒绝注册 TestProvider，优雅退出并回滚开关状态
            ConfigManager.AppConfigStore.save(this, config.copy(enabled = false))
            isRunning = false
            notifyStateChanged(running = false, enabled = false, permissionFailed = true)
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        RecentLocationStore.record(this, config)
        isRunning = true
        notifyStateChanged(running = true, enabled = true)
        if (scheduler == null || scheduler?.isShutdown == true || scheduledIntervalMs != config.pushIntervalMs) {
            scheduledIntervalMs = config.pushIntervalMs
            startPushLoop()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        val wasRunning = isRunning
        val exec = scheduler
        scheduler = null
        exec?.shutdownNow()
        try {
            exec?.awaitTermination(300, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        cleanupTestProviders()
        isRunning = false
        (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancel(NOTIFICATION_ID)
        if (wasRunning) {
            val cfg = ConfigManager.AppConfigStore.load(this)
            notifyStateChanged(running = false, enabled = cfg.enabled)
        }
        super.onDestroy()
    }

    private fun setupTestProviders() {
        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        cleanupTestProviders()

        val targets = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        for (provider in targets) {
            try {
                try {
                    lm.removeTestProvider(provider)
                } catch (_: Throwable) {
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val props = ProviderProperties.Builder()
                        .setHasAltitudeSupport(true)
                        .setHasSpeedSupport(true)
                        .setHasBearingSupport(true)
                        .setPowerUsage(ProviderProperties.POWER_USAGE_LOW)
                        .setAccuracy(ProviderProperties.ACCURACY_FINE)
                        .build()
                    lm.addTestProvider(provider, props)
                } else {
                    @Suppress("DEPRECATION")
                    lm.addTestProvider(
                        provider,
                        false,
                        false,
                        false,
                        false,
                        true,
                        true,
                        true,
                        POWER_LOW_LEGACY,
                        ACCURACY_FINE_LEGACY
                    )
                }
                providersAttached = true
                lm.setTestProviderEnabled(provider, true)
                activeProviders.add(provider)
            } catch (_: Throwable) {
            }
        }
    }

    private fun cleanupTestProviders() {
        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val toRemove = if (activeProviders.isNotEmpty()) {
            activeProviders.toList()
        } else {
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        }
        for (provider in toRemove) {
            try {
                lm.setTestProviderEnabled(provider, false)
            } catch (_: Throwable) {
            }
            try {
                lm.removeTestProvider(provider)
            } catch (_: Throwable) {
            }
        }
        activeProviders.clear()
        providersAttached = false
    }

    private fun startPushLoop() {
        scheduler?.shutdownNow()
        val exec = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "MistCompass-Standalone").apply { isDaemon = true }
        }
        scheduler = exec
        exec.scheduleWithFixedDelay(
            { pushTick() },
            0L,
            scheduledIntervalMs,
            TimeUnit.MILLISECONDS
        )
    }

    private fun expired(config: MockConfig) =
        AutoStop.expired(config, System.currentTimeMillis(), SystemClock.elapsedRealtime())

    // Serialize with onStartCommand so an old tick cannot stop a newly saved session.
    private fun stopExpired(config: MockConfig) {
        if (ConfigManager.AppConfigStore.loadPrivate(this).configVersion != config.configVersion) return
        ConfigManager.AppConfigStore.expire(this, config)
        isRunning = false
        cleanupTestProviders()
        notifyStateChanged(running = false, enabled = false)
        stopForegroundAndSelf()
        runCatching {
            val lctx = localized
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_nav_location)
                .setContentTitle(lctx.getString(R.string.app_name))
                .setContentText(lctx.getString(R.string.auto_restored))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID + 1, notification)
        }
    }

    private fun pushTick() {
        try {
            if (!isRunning || Thread.currentThread().isInterrupted) return
            val config = ConfigManager.AppConfigStore.loadPrivate(this)
            if (!config.enabled || config.workMode != ConfigManager.WorkMode.STANDALONE || !config.isCoordinateReady()) {
                isRunning = false
                stopForegroundAndSelf()
                return
            }
            if (expired(config)) {
                android.os.Handler(mainLooper).post {
                    if (isRunning) stopExpired(config)
                }
                return
            }
            val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
            var latestGpsLoc: Location? = null
            var fallbackLoc: Location? = null
            for (provider in activeProviders.toList()) {
                if (!isRunning || Thread.currentThread().isInterrupted) return
                val loc = buildStandaloneLocation(provider, config)
                try {
                    lm.setTestProviderLocation(provider, loc)
                    if (provider == LocationManager.GPS_PROVIDER) {
                        latestGpsLoc = loc
                    } else if (fallbackLoc == null) {
                        fallbackLoc = loc
                    }
                } catch (_: SecurityException) {
                    // 运行期间被撤销了模拟位置权限，立刻干净退出
                    ConfigManager.AppConfigStore.save(this, config.copy(enabled = false))
                    isRunning = false
                    notifyStateChanged(running = false, enabled = false, permissionFailed = true)
                    stopForegroundAndSelf()
                    return
                } catch (_: Throwable) {
                }
            }

            // 每 5 秒在动态轨迹模式下刷新一次状态栏实时坐标（优先 GPS，回退首个成功推送的 provider）
            val tick = tickCounter.incrementAndGet()
            val notifyLoc = latestGpsLoc ?: fallbackLoc
            if (isRunning && !Thread.currentThread().isInterrupted &&
                config.isRouteReady() && notifyLoc != null && tick % 5 == 0
            ) {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.notify(NOTIFICATION_ID, buildNotification(config, notifyLoc))
            }
        } catch (_: Throwable) {
        }
    }

    private fun buildStandaloneLocation(provider: String, config: MockConfig): Location {
        val loc = Location(provider)
        val elapsedRouteSec = MockLocationFactory.computeElapsedRouteSeconds(
            config = config,
            nowWallMs = System.currentTimeMillis(),
            nowElapsedMs = SystemClock.elapsedRealtime()
        )
        val sample = MockLocationFactory.computeSample(provider, config, elapsedRouteSec,
            nowElapsedMs = SystemClock.elapsedRealtime())

        loc.latitude = sample.latitude
        loc.longitude = sample.longitude
        loc.speed = sample.speedMps
        loc.bearing = sample.bearingDegrees
        loc.accuracy = sample.accuracyMeters
        loc.altitude = sample.altitudeMeters
        loc.time = System.currentTimeMillis()
        loc.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            loc.verticalAccuracyMeters = sample.verticalAccuracyMeters
            loc.speedAccuracyMetersPerSecond = sample.speedAccuracyMps
            loc.bearingAccuracyDegrees = sample.bearingAccuracyDegrees
        }

        if (sample.satellites != null) {
            loc.extras = Bundle().apply { putInt("satellites", sample.satellites) }
        }
        return loc
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                localized.getString(R.string.notification_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = localized.getString(R.string.notification_description)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(config: MockConfig, liveLoc: Location?): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, StandaloneLocationService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val content = if (config.isRouteReady()) {
            if (liveLoc != null) {
                String.format(
                    Locale.US,
                    localized.getString(R.string.notification_live),
                    liveLoc.latitude,
                    liveLoc.longitude,
                    liveLoc.speed
                )
            } else {
                String.format(Locale.US, localized.getString(R.string.notification_speed),
                    if (config.routePaused) 0f else config.routeSpeedMps * config.routeRate)
            }
        } else {
            String.format(Locale.US, "WGS-84: %.5f, %.5f", config.wgs84Lat, config.wgs84Lng)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nav_location)
            .setContentTitle(localized.getString(R.string.notification_running))
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .apply {
                if (config.isRouteReady()) {
                    val toggle = PendingIntent.getService(this@StandaloneLocationService, 2,
                        Intent(this@StandaloneLocationService, StandaloneLocationService::class.java)
                            .setAction(ACTION_TOGGLE_PAUSE),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    addAction(0, localized.getString(if (config.routePaused) R.string.route_resume else R.string.route_pause), toggle)
                }
            }
            .addAction(0, localized.getString(R.string.notification_stop), stopIntent)
            .build()
    }

    private fun notifyStateChanged(
        running: Boolean,
        enabled: Boolean,
        permissionFailed: Boolean = false
    ) {
        val intent = Intent(ACTION_STATE_CHANGED).apply {
            setPackage(packageName)
            putExtra(EXTRA_RUNNING, running)
            putExtra(EXTRA_ENABLED, enabled)
            putExtra(EXTRA_PERMISSION_FAILED, permissionFailed)
        }
        sendBroadcast(intent)
    }

    companion object {
        private const val CHANNEL_ID = "mistcompass_mock_channel"
        private const val NOTIFICATION_ID = 1001
        private const val POWER_LOW_LEGACY = 1
        private const val ACCURACY_FINE_LEGACY = 1

        const val ACTION_TOGGLE_PAUSE = "io.github.luo5.mistcompass.action.TOGGLE_PAUSE"
        const val ACTION_STOP = "io.github.luo5.mistcompass.action.STOP_STANDALONE"
        const val ACTION_STATE_CHANGED = "io.github.luo5.mistcompass.action.STANDALONE_STATE_CHANGED"
        const val EXTRA_RUNNING = "extra_running"
        const val EXTRA_ENABLED = "extra_enabled"
        const val EXTRA_PERMISSION_FAILED = "extra_permission_failed"

        // stopService can return before onDestroy removes the test providers.
        @Volatile
        var providersAttached = false
            private set

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, StandaloneLocationService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, StandaloneLocationService::class.java))
            isRunning = false
        }
    }
}
