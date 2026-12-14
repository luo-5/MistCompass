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
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.ui.MainActivity
import io.github.luo5.mistcompass.util.CoordinateConverter
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 独立模式前台定位服务（免 LSPosed、免重启）：
 * 通过 Android 标准 TestProvider 接口周期推送模拟坐标与动态轨迹。
 * 支持热重载配置、通知栏停止同步及权限失效自动清理。
 */
class StandaloneLocationService : Service() {

    private var scheduler: ScheduledExecutorService? = null
    private val activeProviders = ArrayList<String>()
    private val tickCounter = AtomicInteger(0)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            val cfg = ConfigManager.AppConfigStore.load(this)
            if (cfg.enabled) {
                ConfigManager.AppConfigStore.save(this, cfg.copy(enabled = false))
            }
            isRunning = false
            notifyStateChanged(running = false, enabled = false)
            stopSelf()
            return START_NOT_STICKY
        }

        val config = ConfigManager.AppConfigStore.load(this)
        if (!config.enabled || config.workMode != ConfigManager.WorkMode.STANDALONE || !config.isCoordinateReady()) {
            isRunning = false
            notifyStateChanged(running = false, enabled = config.enabled)
            stopSelf()
            return START_NOT_STICKY
        }

        ensureNotificationChannel()
        val notification = buildNotification(config, null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        // 若已在运行且 TestProvider 正常，则直接热刷新配置，避免断流间隙
        if (activeProviders.isEmpty()) {
            setupTestProviders()
        }
        if (activeProviders.isEmpty()) {
            // 未具备模拟位置权限或系统拒绝注册 TestProvider，优雅退出并回滚开关状态
            ConfigManager.AppConfigStore.save(this, config.copy(enabled = false))
            isRunning = false
            notifyStateChanged(running = false, enabled = false, permissionFailed = true)
            stopSelf()
            return START_NOT_STICKY
        }

        isRunning = true
        notifyStateChanged(running = true, enabled = true)
        if (scheduler == null || scheduler?.isShutdown == true) {
            startPushLoop()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        val wasRunning = isRunning
        isRunning = false
        scheduler?.shutdownNow()
        scheduler = null
        cleanupTestProviders()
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
            1000L,
            TimeUnit.MILLISECONDS
        )
    }

    private fun pushTick() {
        try {
            val config = ConfigManager.AppConfigStore.load(this)
            if (!config.enabled || config.workMode != ConfigManager.WorkMode.STANDALONE || !config.isCoordinateReady()) {
                stopSelf()
                return
            }
            val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
            var latestGpsLoc: Location? = null
            for (provider in activeProviders.toList()) {
                val loc = buildStandaloneLocation(provider, config)
                try {
                    lm.setTestProviderLocation(provider, loc)
                    if (provider == LocationManager.GPS_PROVIDER) {
                        latestGpsLoc = loc
                    }
                } catch (_: SecurityException) {
                    // 运行期间被撤销了模拟位置权限，立刻干净退出
                    ConfigManager.AppConfigStore.save(this, config.copy(enabled = false))
                    isRunning = false
                    notifyStateChanged(running = false, enabled = false, permissionFailed = true)
                    stopSelf()
                    return
                } catch (_: Throwable) {
                }
            }

            // 每 5 秒在动态轨迹模式下刷新一次状态栏实时坐标
            val tick = tickCounter.incrementAndGet()
            if (config.isRouteReady() && latestGpsLoc != null && tick % 5 == 0) {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.notify(NOTIFICATION_ID, buildNotification(config, latestGpsLoc))
            }
        } catch (_: Throwable) {
        }
    }

    private fun buildStandaloneLocation(provider: String, config: MockConfig): Location {
        val loc = Location(provider)
        val rng = ThreadLocalRandom.current()

        if (config.isRouteReady()) {
            val elapsedSec = ((System.currentTimeMillis() - config.routeStartTimeMs).coerceAtLeast(0L)) / 1000.0
            val pt = CoordinateConverter.interpolateRoutePosition(
                config.routeStartWgsLat,
                config.routeStartWgsLng,
                config.routeEndWgsLat,
                config.routeEndWgsLng,
                config.routeSpeedMps,
                elapsedSec,
                config.routeLoopMode
            )
            val jittered = CoordinateConverter.applyRandomJitter(
                pt.lat,
                pt.lng,
                config.jitterMeters.coerceAtMost(1.2)
            )
            loc.latitude = jittered.lat
            loc.longitude = jittered.lng
            loc.speed = if (pt.speedMps > 0f) pt.speedMps * (0.95f + rng.nextFloat() * 0.10f) else 0.0f
            loc.bearing = pt.bearingDegrees
        } else {
            val jittered = CoordinateConverter.applyRandomJitter(
                config.wgs84Lat,
                config.wgs84Lng,
                config.jitterMeters
            )
            loc.latitude = jittered.lat
            loc.longitude = jittered.lng
            loc.speed = 0.0f
            loc.bearing = 0.0f
        }

        val accMin = config.accuracyMinMeters
        val accMax = config.accuracyMaxMeters.coerceAtLeast(accMin)
        val accuracy = if (accMax > accMin) accMin + rng.nextFloat() * (accMax - accMin) else accMin
        loc.accuracy = accuracy
        loc.altitude = config.altitudeMeters + (rng.nextDouble() - 0.5) * 0.6
        loc.time = System.currentTimeMillis()
        loc.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            loc.verticalAccuracyMeters = (accuracy * 1.2f).coerceAtLeast(3.0f)
            loc.speedAccuracyMetersPerSecond = if (loc.speed > 0f) 0.5f else 0.1f
            loc.bearingAccuracyDegrees = if (loc.speed > 0f) 8.0f else 15.0f
        }

        if (provider == LocationManager.GPS_PROVIDER) {
            loc.extras = Bundle().apply { putInt("satellites", rng.nextInt(9, 16)) }
        }
        return loc
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "位置模拟服务状态",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "独立模式下持续向系统提供测试位置信息"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(config: MockConfig, liveLoc: Location?): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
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
                    "轨迹仿真中 · %.5f, %.5f (%.1f m/s)",
                    liveLoc.latitude,
                    liveLoc.longitude,
                    liveLoc.speed
                )
            } else {
                String.format(Locale.US, "轨迹仿真中 · %.1f m/s", config.routeSpeedMps)
            }
        } else {
            String.format(Locale.US, "WGS-84: %.5f, %.5f", config.wgs84Lat, config.wgs84Lng)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nav_location)
            .setContentTitle("晨雾罗盘 · 独立模式运行中")
            .setContentText(content)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "停止", stopIntent)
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

        const val ACTION_STOP = "io.github.luo5.mistcompass.action.STOP_STANDALONE"
        const val ACTION_STATE_CHANGED = "io.github.luo5.mistcompass.action.STANDALONE_STATE_CHANGED"
        const val EXTRA_RUNNING = "extra_running"
        const val EXTRA_ENABLED = "extra_enabled"
        const val EXTRA_PERMISSION_FAILED = "extra_permission_failed"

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
