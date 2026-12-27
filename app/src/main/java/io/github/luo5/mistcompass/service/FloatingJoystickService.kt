// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.AutoStop
import io.github.luo5.mistcompass.config.ConfigManager.AppConfigStore
import io.github.luo5.mistcompass.config.ConfigManager.CoordSystem
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import io.github.luo5.mistcompass.ui.ConsentDialog
import io.github.luo5.mistcompass.ui.JoystickView
import io.github.luo5.mistcompass.ui.MainActivity
import io.github.luo5.mistcompass.util.ForegroundSession
import io.github.luo5.mistcompass.util.JoystickMotion
import io.github.luo5.mistcompass.util.JoystickKinematics.Step
import io.github.luo5.mistcompass.util.LatLng
import io.github.luo5.mistcompass.util.RootShellHelper
import java.util.concurrent.Executors

class FloatingJoystickService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var worker = Executors.newSingleThreadExecutor()
    private lateinit var windows: WindowManager
    private lateinit var layout: LayoutParams
    private var overlay: JoystickView? = null
    private var collapsed = false
    private var collapsedEnd = false
    private var dragX = 0
    private var lastUiModeNight = -1

    private lateinit var mode: WorkMode
    @Volatile private var expectedVersion = -1L
    private var writerToken = Any()
    @Volatile private var closing = false
    private var motion: JoystickMotion? = null
    private val runtimeObserver: () -> Unit = {
        main.post {
            if (!closing && overlay != null && !allowed(this, AppConfigStore.load(this))) {
                endSession()
            }
        }
    }

    private var session = createSession()

    private fun createSession() = ForegroundSession(
        authorized = { allowed(this, AppConfigStore.load(this)) },
        promote = ::showNotification,
        attach = ::beginSession,
        detach = ::removeOverlay,
        demote = { stopForeground(STOP_FOREGROUND_REMOVE) },
        publish = {
            isRunning = it
            RuntimeChanges.notifyUi()
        }
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != START) {
            endSession()
            return START_NOT_STICKY
        }
        if (session.isClosed) {
            closing = false
            collapsed = false
            collapsedEnd = false
            writerToken = Any()
            if (worker.isShutdown) worker = Executors.newSingleThreadExecutor()
            session = createSession()
        }
        if (!session.start()) endSession()
        return START_NOT_STICKY
    }

    private fun beginSession() {
        val saved = synchronized(AppConfigStore) {
            val current = AppConfigStore.load(this)
            check(allowed(this, current))
            latestWriter = writerToken
            current
        }
        mode = saved.workMode
        expectedVersion = saved.configVersion
        lastUiModeNight = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val initial = Step(LatLng(saved.wgs84Lat, saved.wgs84Lng), saved.joystickSpeed, saved.joystickBearing)
        motion = JoystickMotion(initial, ::scheduleTick, ::sync)
        attachOverlay()
        RuntimeChanges.add(runtimeObserver)
        motion?.start()
    }

    private fun showNotification() {
        val local = ContextCompat.getContextForLanguage(this)
        val title = local.getString(R.string.joystick_title)
        val channel = NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW)
        requireNotNull(getSystemService(NotificationManager::class.java)).createNotificationChannel(channel)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), flags)
        val close = PendingIntent.getService(this, 0,
            Intent(this, FloatingJoystickService::class.java).setAction(CLOSE), flags)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_nav_location)
            .setContentTitle(title)
            .setContentText(local.getString(R.string.joystick_running))
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, local.getString(R.string.close), close)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION, notification)
        }
    }

    private fun attachOverlay() {
        val host = if (Build.VERSION.SDK_INT >= 30) {
            val display = requireNotNull(getSystemService(DisplayManager::class.java)).getDisplay(Display.DEFAULT_DISPLAY)
            createDisplayContext(requireNotNull(display)).createWindowContext(LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        } else this
        windows = requireNotNull(host.getSystemService(WindowManager::class.java))
        layout = LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            y = (72 * resources.displayMetrics.density).toInt()
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
            if (Build.VERSION.SDK_INT >= 30) {
                setFitInsetsTypes(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                setFitInsetsIgnoringVisibility(true)
            }
        }
        val local = ContextCompat.getContextForLanguage(host)
        val view = JoystickView(ContextThemeWrapper(local, R.style.Theme_MistCompass))
        view.onClose = ::endSession
        view.onMotion = { active -> motion?.change(active, SystemClock.elapsedRealtime()) }
        view.onDrag = { dx, dy -> reposition(dx, dy) }
        view.onCollapse = { mini ->
            collapsed = mini
            val maxX = (displayWidth() - view.width).coerceAtLeast(0)
            if (mini) {
                dragX = layout.x + view.width / 2
                collapsedEnd = dragX >= maxX / 2
            } else {
                dragX = if (collapsedEnd) maxX else 0
            }
        }
        view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> main.post { reposition() } }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                if (!closing && overlay === v) main.post { if (!closing) endSession() }
            }
        })
        windows.addView(view, layout)
        overlay = view
    }

    @Suppress("DEPRECATION")
    private fun displayWidth(): Int {
        return if (Build.VERSION.SDK_INT >= 30) {
            val metrics = windows.currentWindowMetrics
            val bars = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            metrics.bounds.width() - bars.left - bars.right
        } else {
            Point().also { windows.defaultDisplay.getSize(it) }.x
        }
    }

    @Suppress("DEPRECATION")
    private fun reposition(dx: Int = 0, dy: Int = 0) {
        val view = overlay ?: return
        if (!view.isAttachedToWindow || view.width == 0) return
        try {
            // x and y are relative to the window's inset-adjusted frame.
            val size = if (Build.VERSION.SDK_INT >= 30) {
                val metrics = windows.currentWindowMetrics
                val bars = metrics.windowInsets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                Point(metrics.bounds.width() - bars.left - bars.right,
                    metrics.bounds.height() - bars.top - bars.bottom)
            } else {
                Point().also { windows.defaultDisplay.getSize(it) }
            }
            val maxX = (size.x - view.width).coerceAtLeast(0)
            val maxY = (size.y - view.height).coerceAtLeast(0)
            val deltaX = if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) -dx else dx
            if (dx != 0) {
                dragX = (dragX + deltaX).coerceIn(0, maxX)
                if (collapsed) collapsedEnd = dragX >= maxX / 2
            } else if (!collapsed) {
                dragX = dragX.coerceIn(0, maxX)
            }
            val x = if (!collapsed) dragX else if (collapsedEnd) maxX else 0
            val y = (layout.y + dy).coerceIn(0, maxY)
            if (layout.x != x || layout.y != y) {
                layout.x = x
                layout.y = y
                windows.updateViewLayout(view, layout)
            }
        } catch (_: RuntimeException) {
            endSession()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val night = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (night != lastUiModeNight) {
            lastUiModeNight = night
            overlay?.applyTheme(ContextThemeWrapper(ContextCompat.getContextForLanguage(this), R.style.Theme_MistCompass))
        }
        main.post { reposition() }
    }

    private val tick = Runnable {
        val view = overlay
        if (view == null || !view.isAttachedToWindow) {
            endSession()
            return@Runnable
        }
        motion?.tick(SystemClock.elapsedRealtime(), view.dx, view.dy, view.gear)
    }

    private fun scheduleTick(delay: Long?) {
        main.removeCallbacks(tick)
        if (delay != null && !closing) main.postDelayed(tick, delay)
    }

    // The single writer owns expectedVersion after startup. No queued sample can
    // overwrite a stop, a mode change or a new location chosen in another screen.
    private fun sync(sample: Step?) {
        val context = applicationContext
        worker.execute {
            val valid = runCatching {
                synchronized(AppConfigStore) {
                    if (latestWriter !== writerToken || (closing && sample?.speed != 0f)) return@execute
                    val current = AppConfigStore.load(context)
                    if (current.configVersion != expectedVersion || current.workMode != mode ||
                        !allowed(context, current)
                    ) return@synchronized false
                    if (sample == null) return@synchronized true
                    val next = current.copy(
                        coordSystem = CoordSystem.WGS84, inputLat = sample.point.lat, inputLng = sample.point.lng,
                        wgs84Lat = sample.point.lat, wgs84Lng = sample.point.lng,
                        // Both the main point and the saved route inputs share this CRS.
                        routeStartInputLat = current.routeStartWgsLat, routeStartInputLng = current.routeStartWgsLng,
                        routeEndInputLat = current.routeEndWgsLat, routeEndInputLng = current.routeEndWgsLng,
                        joystickSpeed = sample.speed, joystickBearing = sample.bearing,
                        joystickElapsed = SystemClock.elapsedRealtime()
                    )
                    if (!AppConfigStore.save(context, next)) return@synchronized false
                    expectedVersion = AppConfigStore.loadPrivate(context).configVersion
                    true
                }
            }.getOrDefault(false)
            if (!valid) {
                expectedVersion = -1L
                if (!closing) main.post { if (!closing) endSession() }
            }
        }
    }

    private fun removeOverlay() {
        closing = true
        RuntimeChanges.remove(runtimeObserver)
        main.removeCallbacksAndMessages(null)
        motion?.close()
        motion = null
        worker.shutdown()
        val view = overlay ?: return
        overlay = null
        windows.removeViewImmediate(view)
    }

    private fun endSession() {
        session.close()
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) = endSession()

    override fun onDestroy() {
        session.close()
        super.onDestroy()
    }

    companion object {
        // Compared under the AppConfigStore lock. A late write cannot cross into a new session.
        private var latestWriter: Any? = null
        private const val START = "io.github.luo5.mistcompass.action.START_JOYSTICK"
        private const val CHANNEL = "mistcompass_joystick"
        private const val NOTIFICATION = 1101
        private const val CLOSE = "io.github.luo5.mistcompass.action.CLOSE_JOYSTICK"

        @Volatile
        var isRunning = false
            private set

        private fun allowed(context: Context, config: MockConfig): Boolean =
            config.enabled && config.isCoordinateReady() && !config.routeEnabled && config.fuzzyMode.isEmpty() &&
                ConsentDialog.isAccepted(context) && Settings.canDrawOverlays(context) &&
                !AutoStop.expired(config, System.currentTimeMillis(), SystemClock.elapsedRealtime()) &&
                when (config.workMode) {
                    WorkMode.STANDALONE -> StandaloneLocationService.isRunning &&
                        RootShellHelper.hasMockLocationPermission(context)
                    WorkMode.LSPOSED -> AppConfigStore.isWorldReadableAvailable(context)
                }

        fun start(context: Context) {
            check(allowed(context, AppConfigStore.load(context)))
            context.startService(Intent(context, FloatingJoystickService::class.java).setAction(START))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingJoystickService::class.java))
        }
    }
}
