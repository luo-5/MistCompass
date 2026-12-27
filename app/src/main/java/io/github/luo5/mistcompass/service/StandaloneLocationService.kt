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
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.ConfigManager.AppConfigStore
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

/**
 * 独立模式前台定位服务（免 LSPosed、免重启）：
 * 通过 Android 标准 TestProvider 接口周期推送模拟坐标与动态轨迹。
 * 支持热重载配置、通知栏停止同步及权限失效自动清理。
 */
class StandaloneLocationService : Service() {

    private val localized: Context
        get() = androidx.core.content.ContextCompat.getContextForLanguage(this)

    private var scheduledIntervalMs = 0L
    @Volatile private var scheduler: ScheduledExecutorService? = null
    private val activeProviders = CopyOnWriteArrayList<String>()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var lastNoticeMs = 0L
    @Volatile private var lastNotifiedVersion = -1L
    private var session = 0L

    private fun stopRunningEngine() {
        isRunning = false
        val exec = scheduler
        scheduler = null
        exec?.shutdownNow()
        cleanupTestProviders()
    }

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
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
        stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return try {
            handleStart(intent)
        } catch (_: RuntimeException) {
            // Channel creation, notification delivery and provider setup can be denied by a ROM.
            val saved = AppConfigStore.loadPrivate(this)
            if (saved.workMode == ConfigManager.WorkMode.STANDALONE && saved.enabled) {
                AppConfigStore.stopStandalone(this, saved)
            }
            isRunning = false
            stopForegroundAndSelf()
            START_NOT_STICKY
        }
    }

    private fun handleStart(intent: Intent?): Int {
        val action = intent?.action
        if (action == ACTION_TOGGLE_PAUSE || action == ACTION_STOP) {
            val saved = AppConfigStore.load(this)
            val current = StandaloneActions.current(saved, isRunning, session, intent.getLongExtra(EXTRA_SESSION, 0L))
            if (!current) {
                // A notification belonging to a previous service instance is never a start request.
                if (!isRunning) stopSelf()
                return if (isRunning) START_STICKY else START_NOT_STICKY
            }
            if (expired(saved)) {
                stopExpired(saved)
                return START_NOT_STICKY
            }
            if (action == ACTION_TOGGLE_PAUSE) {
                if (saved.isRouteReady()) {
                    val next = Playback.change(saved, System.currentTimeMillis(), SystemClock.elapsedRealtime(),
                        paused = !saved.routePaused)
                    if (AppConfigStore.saveIfCurrent(this, saved.configVersion, next)) {
                        startForegroundSafely(buildNotification(next, null))
                        notifyStateChanged(running = true, enabled = true)
                    }
                }
                return START_STICKY
            }
            if (!AppConfigStore.stopStandalone(this, saved)) {
                return START_STICKY
            }
            stopRunningEngine()
            notifyStateChanged(running = false, enabled = false)
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        val config = ConfigManager.AppConfigStore.load(this)
        if (!config.enabled || config.workMode != ConfigManager.WorkMode.STANDALONE || !config.isCoordinateReady()) {
            startForegroundSafely(buildPlaceholderStopNotification())
            stopRunningEngine()
            notifyStateChanged(running = false, enabled = config.enabled)
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        if (expired(config)) {
            startForegroundSafely(buildPlaceholderStopNotification())
            stopExpired(config, forceStopIfStale = true)
            return START_NOT_STICKY
        }

        if (!isRunning) session = SystemClock.elapsedRealtimeNanos().coerceAtLeast(1L)
        startForegroundSafely(buildNotification(config, null))
        lastNotifiedVersion = config.configVersion

        // 若已在运行且 TestProvider 正常，则直接热刷新配置，避免断流间隙
        if (activeProviders.isEmpty()) {
            setupTestProviders()
        }
        if (activeProviders.isEmpty()) {
            // 未具备模拟位置权限或系统拒绝注册 TestProvider，优雅退出并回滚开关状态
            AppConfigStore.stopStandalone(this, config)
            isRunning = false
            notifyStateChanged(running = false, enabled = false, permissionFailed = true)
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        RecentLocationStore.record(this, config)
        isRunning = true
        RuntimeChanges.notifyUi()
        notifyStateChanged(running = true, enabled = true)
        if (scheduler == null || scheduler?.isShutdown == true || scheduledIntervalMs != config.pushIntervalMs) {
            scheduledIntervalMs = config.pushIntervalMs
            startPushLoop()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        val wasRunning = isRunning
        main.removeCallbacksAndMessages(null)
        val exec = scheduler
        scheduler = null
        exec?.shutdownNow()
        cleanupTestProviders()
        isRunning = false
        RuntimeChanges.notifyUi()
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
                    // API 29–30 Criteria values are the same inlined constants (1 and 1).
                    @Suppress("DEPRECATION", "InlinedApi")
                    lm.addTestProvider(
                        provider,
                        false,
                        false,
                        false,
                        false,
                        true,
                        true,
                        true,
                        ProviderProperties.POWER_USAGE_LOW,
                        ProviderProperties.ACCURACY_FINE
                    )
                }
                providersAttached = true
                if (StandaloneActions.enableProvider(
                        enable = { lm.setTestProviderEnabled(provider, true) },
                        rollback = { lm.removeTestProvider(provider) }
                    )) activeProviders.add(provider)
            } catch (_: Throwable) {
            }
        }
        if (activeProviders.isEmpty()) {
            providersAttached = false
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
            { if (scheduler === exec) pushTick(exec) },
            0L,
            scheduledIntervalMs,
            TimeUnit.MILLISECONDS
        )
    }

    private fun expired(config: MockConfig) =
        AutoStop.expired(config, System.currentTimeMillis(), SystemClock.elapsedRealtime())

    // Serialize with onStartCommand so an old tick cannot stop a newly saved session.
    private fun stopExpired(config: MockConfig, forceStopIfStale: Boolean = false) {
        if (!AppConfigStore.expire(this, config)) {
            if (forceStopIfStale && !isRunning) {
                stopRunningEngine()
                stopForegroundAndSelf()
            }
            return
        }
        stopRunningEngine()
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

    private fun pushTick(owner: ScheduledExecutorService) {
        try {
            if (!isRunning || Thread.currentThread().isInterrupted) return
            val config = AppConfigStore.loadPrivate(this)
            if (!config.enabled || config.workMode != ConfigManager.WorkMode.STANDALONE || !config.isCoordinateReady()) {
                main.post {
                    if (scheduler === owner && AppConfigStore.loadPrivate(this) === config) {
                        stopRunningEngine()
                        stopForegroundAndSelf()
                    }
                }
                return
            }
            if (expired(config)) {
                main.post { if (scheduler === owner && isRunning) stopExpired(config) }
                return
            }
            if (config.pushIntervalMs != scheduledIntervalMs) {
                main.post {
                    if (scheduler === owner && isRunning && scheduledIntervalMs != config.pushIntervalMs) {
                        scheduledIntervalMs = config.pushIntervalMs
                        startPushLoop()
                    }
                }
            }
            val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
            var latestGpsLoc: Location? = null
            var fallbackLoc: Location? = null
            var providerRemoved = false
            for (provider in activeProviders) {
                if (!isRunning || scheduler !== owner || Thread.currentThread().isInterrupted ||
                    AppConfigStore.loadPrivate(this) !== config) return
                val loc = buildStandaloneLocation(provider, config)
                try {
                    lm.setTestProviderLocation(provider, loc)
                    if (provider == LocationManager.GPS_PROVIDER) {
                        latestGpsLoc = loc
                    } else if (fallbackLoc == null) {
                        fallbackLoc = loc
                    }
                } catch (_: SecurityException) {
                    main.post {
                        if (scheduler === owner && isRunning && AppConfigStore.stopStandalone(this, config)) {
                            stopRunningEngine()
                            notifyStateChanged(running = false, enabled = false, permissionFailed = true)
                            stopForegroundAndSelf()
                        }
                    }
                    return
                } catch (_: IllegalArgumentException) {
                    providerRemoved = true
                } catch (_: Throwable) {
                }
            }

            if (providerRemoved && latestGpsLoc == null && fallbackLoc == null) {
                main.post {
                    if (scheduler !== owner || !isRunning) return@post
                    setupTestProviders()
                    if (activeProviders.isEmpty()) {
                        AppConfigStore.stopStandalone(this, config)
                        stopRunningEngine()
                        notifyStateChanged(running = false, enabled = false, permissionFailed = true)
                        stopForegroundAndSelf()
                    }
                }
                return
            }

            val now = SystemClock.elapsedRealtime()
            val notifyLoc = latestGpsLoc ?: fallbackLoc
            val configChanged = config.configVersion != lastNotifiedVersion
            val routeRefreshDue = config.isRouteReady() && !config.routePaused && notifyLoc != null && now - lastNoticeMs >= 5000L
            if (isRunning && !Thread.currentThread().isInterrupted &&
                scheduler === owner && (configChanged || routeRefreshDue)
            ) {
                lastNotifiedVersion = config.configVersion
                if (routeRefreshDue) lastNoticeMs = now
                main.post {
                    if (scheduler === owner && isRunning && AppConfigStore.loadPrivate(this) === config) {
                        runCatching {
                            getSystemService(NotificationManager::class.java)?.notify(
                                NOTIFICATION_ID, buildNotification(config, if (config.isRouteReady()) notifyLoc else null))
                        }
                    }
                }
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

        loc.verticalAccuracyMeters = sample.verticalAccuracyMeters
        loc.speedAccuracyMetersPerSecond = sample.speedAccuracyMps
        loc.bearingAccuracyDegrees = sample.bearingAccuracyDegrees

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
            Intent(this, StandaloneLocationService::class.java).setAction(ACTION_STOP).setIdentifier("standalone-$session").putExtra(EXTRA_SESSION, session),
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
                            .setAction(ACTION_TOGGLE_PAUSE).setIdentifier("standalone-$session").putExtra(EXTRA_SESSION, session),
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
        private const val EXTRA_SESSION = "session"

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
        }
    }
}
