// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import io.github.luo5.mistcompass.service.FloatingJoystickService
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.ProfileStore
import io.github.luo5.mistcompass.config.BackupCodec
import io.github.luo5.mistcompass.config.RunSchedule
import io.github.luo5.mistcompass.config.ConfigManager.AppConfigStore
import io.github.luo5.mistcompass.service.RuntimeChanges
import io.github.luo5.mistcompass.config.Playback
import io.github.luo5.mistcompass.util.GpxKmlCodec
import io.github.luo5.mistcompass.util.PolylineRouteEngine
import io.github.luo5.mistcompass.config.AutoStop
import io.github.luo5.mistcompass.config.RecentLocationStore
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.ConfigManager.CoordSystem
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import io.github.luo5.mistcompass.config.FavoriteLocationStore
import io.github.luo5.mistcompass.config.RestrictedPackages
import io.github.luo5.mistcompass.databinding.ActivityMainBinding
import io.github.luo5.mistcompass.service.StandaloneLocationService
import io.github.luo5.mistcompass.util.CoordinateTextParser
import io.github.luo5.mistcompass.util.CoordinateConverter
import io.github.luo5.mistcompass.util.LatLng
import io.github.luo5.mistcompass.util.MockLocationFactory
import io.github.luo5.mistcompass.util.RootShellHelper
import io.github.luo5.mistcompass.util.RouteLoopMode
import com.google.android.material.chip.Chip
import com.google.android.material.snackbar.Snackbar
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var companion: StatusCompanion

    private var currentRouteStartTimeMs: Long = 0L
    private var currentRouteStartElapsedMs: Long = 0L
    private var pendingStandaloneStart: Boolean = false
    private var activeCoordSystem: CoordSystem = CoordSystem.GCJ02
    private var lastSavedConfig: MockConfig = MockConfig()
    private val selectedPackages = LinkedHashSet<String>()
    private var hasUnsavedChanges: Boolean = false
    private val formUpdates = FormUpdates()
    private var isProgrammaticUpdate by formUpdates::programmatic
    private var pendingPackageParseRunnable: Runnable? = null
    private val bgExecutor = Executors.newSingleThreadExecutor()

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted && !isFinishing && !isDestroyed) {
            Snackbar.make(
                binding.root,
                getString(R.string.notification_denied),
                Snackbar.LENGTH_LONG
            ).show()
        }
    }

    private val standaloneStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != StandaloneLocationService.ACTION_STATE_CHANGED) return
            if (isFinishing || isDestroyed) return
            val running = intent.getBooleanExtra(
                StandaloneLocationService.EXTRA_RUNNING,
                StandaloneLocationService.isRunning
            )
            val saved = AppConfigStore.load(this@MainActivity)
            val enabled = saved.enabled
            val permFailed = intent.getBooleanExtra(
                StandaloneLocationService.EXTRA_PERMISSION_FAILED,
                false
            )
            val stopped = lastSavedConfig.enabled && !enabled
            lastSavedConfig = saved
            if (!hasUnsavedChanges) syncPlayback(lastSavedConfig)
            if (running) renderRecents()
            if ((!hasUnsavedChanges || stopped) && binding.switchEnableMock.isChecked != enabled) {
                isProgrammaticUpdate = true
                binding.switchEnableMock.isChecked = enabled
                isProgrammaticUpdate = false
            }
            updateModeBadge()
            refreshStatusBadge()
            if (permFailed) {
                companion.setState(StatusCompanion.State.IDLE, getString(R.string.mock_missing), autoRevertMs = 3000L)
                showMockPermissionGuideSnackbar()
            } else if (!running && !enabled) {
                companion.setState(StatusCompanion.State.IDLE, getString(R.string.standalone_stopped), autoRevertMs = 2400L)
            }
        }
    }

    private val uiHandler = Handler(Looper.getMainLooper())
    private val deliveries = UiCallbacks({ uiHandler.post(it) }, { uiHandler.removeCallbacksAndMessages(null) })
    private var resumed = false
    private var edits = 0L
    private val changed: () -> Unit = {
        deliveries.post {
            if (resumed) {
                val latest = AppConfigStore.load(this)
                if (latest.configVersion != lastSavedConfig.configVersion) {
                    if (!hasUnsavedChanges) loadSavedConfig() else {
                        val stopped = lastSavedConfig.enabled && !latest.enabled
                        lastSavedConfig = latest
                        if (stopped) {
                            isProgrammaticUpdate = true
                            binding.switchEnableMock.isChecked = false
                            isProgrammaticUpdate = false
                            updateModeBadge()
                        }
                    }
                }
                recorder.render()
                setJoystickSwitchChecked(FloatingJoystickService.isRunning)
                schedulePreview()
            }
        }
    }

    private fun routeVisible() = binding.tabViewRoute.visibility == View.VISIBLE &&
        binding.switchEnableRoute.isChecked && !playback.routePaused &&
        (lastSavedConfig.workMode == WorkMode.LSPOSED || StandaloneLocationService.isRunning)

    private val routeTicker = Runnable {
        if (resumed) {
            reconcileExpiry()
            if (routeVisible()) updateRoutePreview()
            schedulePreview()
        }
    }

    private fun schedulePreview() {
        uiHandler.removeCallbacks(routeTicker)
        if (!resumed) return
        val serviceOwnsExpiry = lastSavedConfig.workMode == WorkMode.STANDALONE && StandaloneLocationService.isRunning
        val delay = RunSchedule.next(lastSavedConfig, routeVisible(), serviceOwnsExpiry,
            System.currentTimeMillis(), SystemClock.elapsedRealtime()) ?: return
        uiHandler.postDelayed(routeTicker, delay)
    }

    private val mapPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        val lat = data.getDoubleExtra(MapPickerActivity.EXTRA_PICKED_LAT, Double.NaN)
        val lng = data.getDoubleExtra(MapPickerActivity.EXTRA_PICKED_LNG, Double.NaN)
        if (!CoordinateConverter.isValidCoordinate(lat, lng)) return@registerForActivityResult

        val targetField = data.getStringExtra(MapPickerActivity.EXTRA_TARGET_FIELD)
            ?: MapPickerActivity.TARGET_MAIN
        val pickedCrs = try {
            CoordSystem.valueOf(data.getStringExtra(MapPickerActivity.EXTRA_PICKED_COORD_SYSTEM) ?: CoordSystem.GCJ02.name)
        } catch (_: Throwable) {
            CoordSystem.GCJ02
        }

        when (targetField) {
            MapPickerActivity.TARGET_ROUTE_START -> {
                val converted = convertToCurrentCrs(lat, lng, pickedCrs)
                binding.etRouteStartLat.setText(String.format(Locale.US, "%.6f", converted.lat))
                binding.etRouteStartLng.setText(String.format(Locale.US, "%.6f", converted.lng))
            }
            MapPickerActivity.TARGET_ROUTE_END -> {
                val converted = convertToCurrentCrs(lat, lng, pickedCrs)
                binding.etRouteEndLat.setText(String.format(Locale.US, "%.6f", converted.lat))
                binding.etRouteEndLng.setText(String.format(Locale.US, "%.6f", converted.lng))
            }
            else -> {
                val currentCrs = getSelectedCoordSystem()
                if (pickedCrs != currentCrs) {
                    convertRouteEndpoints(currentCrs, pickedCrs)
                    setCoordSystem(pickedCrs)
                }
                binding.etLatitude.setText(String.format(Locale.US, "%.6f", lat))
                binding.etLongitude.setText(String.format(Locale.US, "%.6f", lng))
                updateWgsPreview()
                updateRoutePreview()
            }
        }

        markUnsaved()
        companion.setState(StatusCompanion.State.CODING, getString(R.string.location_received), autoRevertMs = 2500L)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val headerBaseTop = binding.headerContainer.paddingTop
        val navBaseBottom = binding.bottomNavigationView.paddingBottom
        val companionBaseBottom = (binding.statusCompanionContainer.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            binding.headerContainer.setPadding(
                binding.headerContainer.paddingLeft,
                headerBaseTop + bars.top,
                binding.headerContainer.paddingRight,
                binding.headerContainer.paddingBottom
            )
            binding.bottomNavigationView.setPadding(
                binding.bottomNavigationView.paddingLeft,
                binding.bottomNavigationView.paddingTop,
                binding.bottomNavigationView.paddingRight,
                navBaseBottom + bars.bottom
            )
            (binding.statusCompanionContainer.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                val targetBottom = companionBaseBottom + bars.bottom
                if (lp.bottomMargin != targetBottom) {
                    lp.bottomMargin = targetBottom
                    binding.statusCompanionContainer.layoutParams = lp
                }
            }
            insets
        }

        initCompanion()
        setupBottomNavigation()
        setupHeader()
        setupLocationTab()
        setupStrategy()
        setupJoystick()
        setupProfiles()
        binding.geoTools.setOnClickListener { startActivity(Intent(this, GeoToolsActivity::class.java)) }
        setupAutoStop()
        renderRecents()
        setupRouteTab()
        recorder = RecorderControls(this, binding, bgExecutor, deliveries, ::acceptRoute)
        setupAppsTab()
        setupSaveButton()

        loadSavedConfig()
        if (savedInstanceState != null) {
            restoreDraftState(savedInstanceState)
        }
        ContextCompat.registerReceiver(
            this,
            standaloneStateReceiver,
            IntentFilter(StandaloneLocationService.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        companion.setState(StatusCompanion.State.HAPPY, showBubble = false, autoRevertMs = 2500L)
        ConsentDialog.showIfNeeded(this)
        if (savedInstanceState == null) {
            applyShortcut(intent)
            handleTileStartIntent(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyShortcut(intent)
        handleTileStartIntent(intent)
    }

    private fun handleTileStartIntent(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_TILE_START_REQUEST, false)) return
        intent.removeExtra(EXTRA_TILE_START_REQUEST)
        if (!ConsentDialog.isAccepted(this)) return
        val saved = AppConfigStore.load(this)
        if (saved.workMode != WorkMode.STANDALONE) return
        if (!saved.enabled) {
            isProgrammaticUpdate = true
            binding.switchEnableMock.isChecked = true
            isProgrammaticUpdate = false
            saveConfiguration(showFeedback = true)
        } else if (!StandaloneLocationService.isRunning) {
            applyWorkModeRuntime(saved, showFeedback = true)
        }
    }

    private fun applyShortcut(intent: Intent) {
        if (!ConsentDialog.isAccepted(this) || intent.action != Intent.ACTION_VIEW) return
        val id = intent.getStringExtra(ShortcutHelper.EXTRA_ID) ?: return
        val favorite = FavoriteLocationStore.list(this).firstOrNull { it.id == id } ?: return
        runCatching { androidx.core.content.pm.ShortcutManagerCompat.reportShortcutUsed(this, id) }
        binding.bottomNavigationView.selectedItemId = R.id.nav_location
        binding.strategyOptions.check(R.id.strategyFixed)
        applyFavorite(favorite)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_NAV_ID, binding.bottomNavigationView.selectedItemId)
        outState.putBoolean(STATE_UNSAVED, hasUnsavedChanges)
        if (hasUnsavedChanges) {
            outState.putString("path", playback.routePath)
            outState.putString("policies", policyEditor.encoded)
            outState.putFloat("rate", playback.routeRate)
            outState.putBoolean("paused", playback.routePaused)
            outState.putLong("offset", playback.routeOffsetMs)
            outState.putLong("wall", currentRouteStartTimeMs)
            outState.putLong("elapsed", currentRouteStartElapsedMs)
            outState.putString(STATE_WORK_MODE, getSelectedWorkMode().name)
            outState.putBoolean(STATE_ENABLED, binding.switchEnableMock.isChecked)
            outState.putString(STATE_CRS, getSelectedCoordSystem().name)
            outState.putString(STATE_LAT, binding.etLatitude.text?.toString().orEmpty())
            outState.putString(STATE_LNG, binding.etLongitude.text?.toString().orEmpty())
            outState.putBoolean(STATE_ROUTE_ENABLED, binding.switchEnableRoute.isChecked)
            outState.putString(STATE_RS_LAT, binding.etRouteStartLat.text?.toString().orEmpty())
            outState.putString(STATE_RS_LNG, binding.etRouteStartLng.text?.toString().orEmpty())
            outState.putString(STATE_RE_LAT, binding.etRouteEndLat.text?.toString().orEmpty())
            outState.putString(STATE_RE_LNG, binding.etRouteEndLng.text?.toString().orEmpty())
            outState.putFloat(STATE_ROUTE_SPEED, binding.sliderRouteSpeed.value)
            outState.putString(STATE_ROUTE_LOOP, getSelectedRouteLoopMode().name)
            outState.putBoolean(STATE_GLOBAL, binding.switchGlobalMode.isChecked)
            outState.putString(STATE_PKGS, formUpdates.packageSelection(selectedPackages).first.joinToString("\n"))
            outState.putString(STATE_ACC_MIN, binding.etAccuracyMin.text?.toString().orEmpty())
            outState.putString(STATE_ACC_MAX, binding.etAccuracyMax.text?.toString().orEmpty())
            outState.putString(STATE_ALTITUDE, binding.etAltitude.text?.toString().orEmpty())
            outState.putString(STATE_INTERVAL, binding.etPushInterval.text?.toString().orEmpty())
            outState.putString(STATE_JITTER, binding.etJitterMeters.text?.toString().orEmpty())
            outState.putBoolean(STATE_BLOCK_WIFI, binding.switchBlockWifi.isChecked)
            outState.putBoolean(STATE_BLOCK_CELL, binding.switchBlockCell.isChecked)
            outState.putBoolean(STATE_STRIP_MOCK, binding.switchStripMock.isChecked)
            outState.putInt(STATE_STOP_OPTION, binding.stopOptions.checkedRadioButtonId)
            outState.putString(STATE_STOP_CUSTOM, binding.stopCustomMinutes.text?.toString().orEmpty())
            outState.putBoolean(STATE_STOP_AFTER_ROUTE, binding.stopAfterRoute.isChecked)
            outState.putInt(STATE_STRATEGY_OPT, binding.strategyOptions.checkedRadioButtonId)
            outState.putInt(STATE_RADIUS_OPT, binding.radiusOptions.checkedRadioButtonId)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        // EditText restores after onCreate. Re-apply authoritative source (fresh persisted config if clean,
        // or saved draft if dirty) so stale pre-recreation View state never overwrites newer external updates.
        formUpdates.restoring { super.onRestoreInstanceState(savedInstanceState) }
        if (savedInstanceState.getBoolean(STATE_UNSAVED, false)) {
            restoreDraftState(savedInstanceState)
        } else {
            val navId = savedInstanceState.getInt(STATE_NAV_ID, R.id.nav_location)
            loadSavedConfig()
            if (navId == R.id.nav_route || navId == R.id.nav_apps || navId == R.id.nav_location) {
                binding.bottomNavigationView.selectedItemId = navId
            }
        }
        updateModeBadge()
        updateScopeBadge()
        updateWgsPreview()
        updateRoutePreview()
    }

    private fun restoreDraftState(state: Bundle) {
        val navId = state.getInt(STATE_NAV_ID, R.id.nav_location)
        if (navId == R.id.nav_route || navId == R.id.nav_apps || navId == R.id.nav_location) {
            binding.bottomNavigationView.selectedItemId = navId
        }
        if (!state.getBoolean(STATE_UNSAVED, false)) return
        policyEditor.encoded = state.getString("policies").orEmpty()
        playback = playback.copy(routePath = state.getString("path").orEmpty(),
            routePaused = state.getBoolean("paused"), routeOffsetMs = state.getLong("offset"),
            routeRate = state.getFloat("rate", 1f))
        currentRouteStartTimeMs = state.getLong("wall")
        currentRouteStartElapsedMs = state.getLong("elapsed")

        isProgrammaticUpdate = true
        val wm = try {
            WorkMode.valueOf(state.getString(STATE_WORK_MODE, WorkMode.STANDALONE.name))
        } catch (_: Throwable) {
            WorkMode.STANDALONE
        }
        setWorkMode(wm)
        binding.switchEnableMock.isChecked = state.getBoolean(STATE_ENABLED, false)
        val crs = try {
            CoordSystem.valueOf(state.getString(STATE_CRS, CoordSystem.GCJ02.name))
        } catch (_: Throwable) {
            CoordSystem.GCJ02
        }
        setCoordSystem(crs)
        binding.etLatitude.setText(state.getString(STATE_LAT, ""))
        binding.etLongitude.setText(state.getString(STATE_LNG, ""))
        binding.switchEnableRoute.isChecked = state.getBoolean(STATE_ROUTE_ENABLED, false)
        binding.etRouteStartLat.setText(state.getString(STATE_RS_LAT, ""))
        binding.etRouteStartLng.setText(state.getString(STATE_RS_LNG, ""))
        binding.etRouteEndLat.setText(state.getString(STATE_RE_LAT, ""))
        binding.etRouteEndLng.setText(state.getString(STATE_RE_LNG, ""))
        val spd = quantizeSpeed(state.getFloat(STATE_ROUTE_SPEED, 1.4f))
        binding.sliderRouteSpeed.value = spd
        binding.tvSpeedDisplay.text = String.format(Locale.ROOT, "%.1f m/s (%.1f km/h)", spd, spd * 3.6f)
        val loop = try {
            RouteLoopMode.valueOf(state.getString(STATE_ROUTE_LOOP, RouteLoopMode.PING_PONG.name))
        } catch (_: Throwable) {
            RouteLoopMode.PING_PONG
        }
        binding.toggleRouteMode.check(
            when (loop) {
                RouteLoopMode.ONCE -> R.id.btnModeOnce
                RouteLoopMode.LOOP -> R.id.btnModeLoop
                RouteLoopMode.PING_PONG -> R.id.btnModePingPong
            }
        )
        binding.switchGlobalMode.isChecked = state.getBoolean(STATE_GLOBAL, false)
        selectedPackages.clear()
        selectedPackages.addAll(RestrictedPackages.filterAllowed(
            ConfigManager.parseTargetPackages(state.getString(STATE_PKGS, ""))
        ).first)
        syncPackagesToEditText()
        renderSelectedAppChips()
        binding.etAccuracyMin.setText(state.getString(STATE_ACC_MIN, ""))
        binding.etAccuracyMax.setText(state.getString(STATE_ACC_MAX, ""))
        binding.etAltitude.setText(state.getString(STATE_ALTITUDE, ""))
        binding.etPushInterval.setText(state.getString(STATE_INTERVAL, ""))
        binding.etJitterMeters.setText(state.getString(STATE_JITTER, ""))
        binding.switchBlockWifi.isChecked = state.getBoolean(STATE_BLOCK_WIFI, true)
        binding.switchBlockCell.isChecked = state.getBoolean(STATE_BLOCK_CELL, true)
        binding.switchStripMock.isChecked = state.getBoolean(STATE_STRIP_MOCK, false)
        val stopOpt = state.getInt(STATE_STOP_OPTION, R.id.stopOff)
        binding.stopOptions.check(stopOpt)
        binding.stopCustomMinutes.visibility = if (stopOpt == R.id.stopCustom) View.VISIBLE else View.GONE
        binding.stopCustomMinutes.setText(state.getString(STATE_STOP_CUSTOM, ""))
        binding.stopAfterRoute.isChecked = state.getBoolean(STATE_STOP_AFTER_ROUTE, false)
        val stratOpt = state.getInt(STATE_STRATEGY_OPT, -1)
        if (stratOpt != -1) binding.strategyOptions.check(stratOpt)
        val radiusOpt = state.getInt(STATE_RADIUS_OPT, -1)
        if (radiusOpt != -1) binding.radiusOptions.check(radiusOpt)
        isProgrammaticUpdate = false
        markUnsaved()
        updateModeBadge()
        updateScopeBadge()
        updateWgsPreview()
        updateRoutePreview()
    }

    private fun quantizeSpeed(raw: Float): Float {
        val finite = if (raw.isFinite()) raw else 1.4f
        val clamped = finite.coerceIn(0.5f, 30.0f)
        return ((clamped * 10.0f).roundToInt() / 10.0f).coerceIn(0.5f, 30.0f)
    }

    private fun initCompanion() {
        companion = StatusCompanion(
            context = this,
            avatarView = binding.ivCompanionAvatar,
            bubbleView = binding.tvCompanionBubble,
            containerView = binding.statusCompanionContainer
        )
    }

    private fun setupBottomNavigation() {
        binding.bottomNavigationView.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_location -> {
                    binding.tabViewLocation.visibility = View.VISIBLE
                    binding.tabViewRoute.visibility = View.GONE
                    binding.tabViewApps.visibility = View.GONE
                    true
                }
                R.id.nav_route -> {
                    binding.tabViewLocation.visibility = View.GONE
                    binding.tabViewRoute.visibility = View.VISIBLE
                    binding.tabViewApps.visibility = View.GONE
                    updateRoutePreview()
                    true
                }
                R.id.nav_apps -> {
                    binding.tabViewLocation.visibility = View.GONE
                    binding.tabViewRoute.visibility = View.GONE
                    binding.tabViewApps.visibility = View.VISIBLE
                    true
                }
                else -> false
            }.also { schedulePreview() }
        }
    }

    private fun setupHeader() {
        refreshStatusBadge()

        binding.tvStatusBadge.setOnClickListener {
            binding.tvStatusHelp.visibility =
                if (binding.tvStatusHelp.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        binding.btnAbout.setOnClickListener {
            startActivity(Intent(this, AboutActivity::class.java))
        }
    }

    private fun refreshStatusBadge() {
        val mode = getSelectedWorkMode()
        if (mode == WorkMode.STANDALONE) {
            if (StandaloneLocationService.isRunning) {
                binding.tvStatusBadge.setText(R.string.status_standalone_running_title)
                binding.tvStatusBadge.setBackgroundResource(R.drawable.bg_glass_pill)
                binding.tvStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.sky_deep))
            } else {
                binding.tvStatusBadge.setText(R.string.status_standalone_ready_title)
                binding.tvStatusBadge.setBackgroundResource(R.drawable.bg_glass_pill)
                binding.tvStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.sky_dark))
            }
            binding.tvStatusHelp.setText(R.string.status_standalone_desc)
            return
        }

        val prefsOk = AppConfigStore.isWorldReadableAvailable(this)
        if (prefsOk) {
            binding.tvStatusBadge.setText(R.string.status_prefs_ready_title)
            binding.tvStatusBadge.setBackgroundResource(R.drawable.bg_glass_pill)
            binding.tvStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.sky_deep))
            binding.tvStatusHelp.setText(R.string.status_prefs_ready_desc)
        } else {
            binding.tvStatusBadge.setText(R.string.status_prefs_warn_title)
            binding.tvStatusBadge.setBackgroundResource(R.drawable.bg_glass_pill_sakura)
            binding.tvStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.sakura_deep))
            binding.tvStatusHelp.setText(R.string.status_prefs_warn_desc)
        }
    }

    private fun getSelectedWorkMode(): WorkMode {
        return if (binding.toggleWorkMode.checkedButtonId == R.id.btnModeLsposed) {
            WorkMode.LSPOSED
        } else {
            WorkMode.STANDALONE
        }
    }

    private fun setWorkMode(mode: WorkMode) {
        binding.toggleWorkMode.check(
            if (mode == WorkMode.LSPOSED) R.id.btnModeLsposed else R.id.btnModeStandalone
        )
        updateWorkModeUi(mode)
    }

    private fun updateWorkModeUi(mode: WorkMode) {
        val isStandalone = (mode == WorkMode.STANDALONE)
        val lsposedEnabled = !isStandalone
        binding.strategyCircle.isEnabled = lsposedEnabled
        binding.policyCard.visibility = if (lsposedEnabled) View.VISIBLE else View.GONE
        binding.strategyGrid.isEnabled = lsposedEnabled
        if (isStandalone && selectedOffset().isNotEmpty()) binding.strategyOptions.check(R.id.strategyFixed)
        binding.tvWorkModeHint.setText(
            if (isStandalone) R.string.hint_mode_standalone else R.string.hint_mode_lsposed
        )
        binding.tvStandaloneAppsNotice.visibility = if (isStandalone) View.VISIBLE else View.GONE
        binding.switchGlobalMode.isEnabled = lsposedEnabled
        binding.btnSelectApps.isEnabled = lsposedEnabled
        binding.etTargetPackages.isEnabled = lsposedEnabled
        binding.switchBlockWifi.isEnabled = lsposedEnabled
        binding.switchBlockCell.isEnabled = lsposedEnabled
        binding.switchStripMock.isEnabled = lsposedEnabled
        binding.cardScope.alpha = if (lsposedEnabled) 1.0f else 0.65f
        refreshStatusBadge()
        updateScopeBadge()
    }

    private fun selectedOffset() = when (binding.strategyOptions.checkedRadioButtonId) {
        R.id.strategyCircle -> "CIRCLE_ANCHOR"
        R.id.strategyGrid -> "GRID_QUANTIZE"
        else -> ""
    }

    private fun setupStrategy() = with(binding) {
        strategyOptions.setOnCheckedChangeListener { _, id ->
            val privacy = selectedOffset().isNotEmpty()
            radiusLabel.visibility = if (privacy) View.VISIBLE else View.GONE
            radiusOptions.visibility = radiusLabel.visibility
            switchEnableRoute.isChecked = id == R.id.strategyRoute
            if (!isProgrammaticUpdate) {
                markUnsaved()
                updateModeBadge()
            }
        }
        radiusOptions.setOnCheckedChangeListener { _, _ -> if (!isProgrammaticUpdate) markUnsaved() }
    }

    private val overlayPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Settings.canDrawOverlays(this)) startJoystick()
        else setJoystickSwitchChecked(false)
    }

    private fun setJoystickSwitchChecked(checked: Boolean) {
        if (binding.joystick.isChecked == checked) return
        val prev = isProgrammaticUpdate
        isProgrammaticUpdate = true
        binding.joystick.isChecked = checked
        isProgrammaticUpdate = prev
    }

    private fun joystickReady(): Boolean {
        val c = AppConfigStore.load(this)
        return ConsentDialog.isAccepted(this) && c.enabled && !hasUnsavedChanges &&
            !c.routeEnabled && c.fuzzyMode.isEmpty() &&
            !AutoStop.expired(c, System.currentTimeMillis(), SystemClock.elapsedRealtime()) &&
            (c.workMode == WorkMode.LSPOSED || StandaloneLocationService.isRunning)
    }

    private fun startJoystick() {
        val ok = runCatching {
            check(joystickReady() && Settings.canDrawOverlays(this))
            FloatingJoystickService.start(this)
        }.isSuccess
        setJoystickSwitchChecked(ok)
        if (!ok) Snackbar.make(binding.root, R.string.joystick_failed, Snackbar.LENGTH_LONG).show()
    }

    private fun setupJoystick() {
        binding.joystick.setOnCheckedChangeListener { _, isChecked ->
            if (isProgrammaticUpdate) return@setOnCheckedChangeListener
            when {
                !isChecked -> FloatingJoystickService.stop(this)
                !joystickReady() -> {
                    setJoystickSwitchChecked(false)
                    Snackbar.make(binding.root, R.string.joystick_help, Snackbar.LENGTH_LONG).show()
                }
                Settings.canDrawOverlays(this) -> startJoystick()
                else -> runCatching {
                    overlayPermission.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:$packageName")))
                }.onFailure {
                    setJoystickSwitchChecked(false)
                    Snackbar.make(binding.root, R.string.joystick_failed, Snackbar.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun setupAutoStop() {
        binding.stopOptions.setOnCheckedChangeListener { _, id ->
            binding.stopCustomMinutes.visibility = if (id == R.id.stopCustom) View.VISIBLE else View.GONE
            if (!isProgrammaticUpdate) markUnsaved()
        }
        binding.stopCustomMinutes.doAfterTextChanged { if (!isProgrammaticUpdate) markUnsaved() }
        binding.stopAfterRoute.setOnCheckedChangeListener { _, _ -> if (!isProgrammaticUpdate) markUnsaved() }
        binding.clearRecents.setOnClickListener {
            RecentLocationStore.clear(this)
            renderRecents()
        }
    }

    private fun renderRecents() {
        binding.recents.removeAllViews()
        val points = RecentLocationStore.list(this)
        binding.clearRecents.isEnabled = points.isNotEmpty()
        for (point in points) {
            val chip = Chip(this).apply {
                text = String.format(Locale.US, "%.6f, %.6f", point.lat, point.lng)
                setChipBackgroundColorResource(R.color.sky_soft_bg)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.sky_dark))
                setEnsureMinTouchTargetSize(true)
                setOnClickListener {
                    val p = convertToCurrentCrs(point.lat, point.lng, CoordSystem.WGS84)
                    binding.strategyOptions.check(R.id.strategyFixed)
                    binding.etLatitude.setText(String.format(Locale.US, "%.6f", p.lat))
                    binding.etLongitude.setText(String.format(Locale.US, "%.6f", p.lng))
                    saveConfiguration(showFeedback = true)
                }
            }
            binding.recents.addView(chip)
        }
    }

    private fun reconcileExpiry() {
        val cfg = lastSavedConfig
        if (!AutoStop.expired(cfg, System.currentTimeMillis(), SystemClock.elapsedRealtime())) return
        // The running foreground service owns provider cleanup and notification.
        if (cfg.workMode == WorkMode.STANDALONE && StandaloneLocationService.isRunning) return
        if (!AppConfigStore.expire(this, cfg)) {
            val latest = AppConfigStore.load(this)
            if (latest.configVersion != cfg.configVersion) {
                lastSavedConfig = latest
                return
            }
        }
        lastSavedConfig = AppConfigStore.load(this).copy(enabled = false)
        isProgrammaticUpdate = true
        binding.switchEnableMock.isChecked = false
        isProgrammaticUpdate = false
        updateModeBadge()
        refreshStatusBadge()
        Snackbar.make(binding.root, R.string.auto_restored, Snackbar.LENGTH_SHORT).show()
    }

    private val profiles by lazy { ProfileStore.open(applicationContext) }

    private fun editProfiles(edit: ProfileStore.() -> Unit) {
        bgExecutor.execute {
            val result = runCatching { profiles.edit(); profiles.list().keys.toList() }
            deliveries.post {
                if (isDestroyed) return@post
                result.onSuccess { names ->
                    binding.profileList.adapter = android.widget.ArrayAdapter(
                        this, android.R.layout.simple_spinner_dropdown_item, names
                    )
                }.onFailure {
                    Snackbar.make(binding.root, R.string.profiles_failure, Snackbar.LENGTH_LONG).show()
                }
            }
        }
    }

    private val profileExport = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) editProfiles {
            Documents.write(applicationContext, uri, BackupCodec.encode(list()))
            deliveries.post { Snackbar.make(binding.root, R.string.profiles_ok, Snackbar.LENGTH_SHORT).show() }
        }
    }

    private val profileImport = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) editProfiles {
            val result = restore(Documents.read(applicationContext, uri, BackupCodec.MAX_BYTES))
            deliveries.post {
                Snackbar.make(binding.root, getString(R.string.profiles_summary, result.items.size, result.filtered),
                    Snackbar.LENGTH_LONG).show()
            }
        }
    }

    private fun setupProfiles() = with(binding) {
        editProfiles { }
        profileSave.setOnClickListener { saveConfiguration(false, profileName.text.toString()) }
        profileRename.setOnClickListener {
            val name = profileName.text.toString()
            val old = profileList.selectedItem as? String ?: return@setOnClickListener
            editProfiles { rename(old, name) }
        }
        profileDelete.setOnClickListener {
            val old = profileList.selectedItem as? String ?: return@setOnClickListener
            editProfiles { delete(old) }
        }
        profileImport.setOnClickListener { this@MainActivity.profileImport.launch(arrayOf("application/json", "text/plain")) }
        profileExport.setOnClickListener { this@MainActivity.profileExport.launch("MistCompass.json") }
        profileApply.setOnClickListener {
            val revision = edits
            val name = profileList.selectedItem as? String ?: return@setOnClickListener
            editProfiles {
                val selected = list().getValue(name)
                if (!ConsentDialog.isAccepted(applicationContext)) return@editProfiles
                val saved = synchronized(AppConfigStore) {
                    val now = System.currentTimeMillis()
                    val elapsed = SystemClock.elapsedRealtime()
                    val current = AppConfigStore.load(this@MainActivity)
                    val active = current.enabled && !AutoStop.expired(current, now, elapsed)
                    val config = AutoStop.arm(selected.copy(enabled = active,
                        routeStartTimeMs = now, routeStartElapsedMs = elapsed), current, now, elapsed)
                    if (AppConfigStore.save(applicationContext, config)) AppConfigStore.loadPrivate(applicationContext)
                    else null
                }
                deliveries.post {
                    if (saved != null && AppConfigStore.privateVersion(this@MainActivity) == saved.configVersion) {
                        if (edits == revision) loadSavedConfig()
                        applyWorkModeRuntime(saved, true)
                    } else Snackbar.make(root, R.string.msg_save_fail, Snackbar.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun setupLocationTab() {
        binding.switchEnableMock.setOnCheckedChangeListener { _, isChecked ->
            if (!isProgrammaticUpdate) {
                markUnsaved()
                updateModeBadge()
                if (isChecked) {
                    companion.setState(StatusCompanion.State.HAPPY, getString(R.string.simulation_on), autoRevertMs = 2500L)
                }
            }
        }

        binding.btnModeStandalone.setOnClickListener {
            if (!isProgrammaticUpdate) {
                updateWorkModeUi(WorkMode.STANDALONE)
                markUnsaved()
            }
        }
        binding.btnModeLsposed.setOnClickListener {
            if (!isProgrammaticUpdate) {
                updateWorkModeUi(WorkMode.LSPOSED)
                markUnsaved()
            }
        }

        binding.btnCoordGcj02.setOnClickListener {
            handleCoordSystemChange(CoordSystem.GCJ02)
        }
        binding.btnCoordWgs84.setOnClickListener {
            handleCoordSystemChange(CoordSystem.WGS84)
        }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!isProgrammaticUpdate) {
                    markUnsaved()
                    updateWgsPreview()
                }
            }
        }
        binding.etLatitude.addTextChangedListener(watcher)
        binding.etLongitude.addTextChangedListener(watcher)

        binding.btnPickOnMap.setOnClickListener {
            val (lat, lng) = getCurrentInputs()
            val intent = Intent(this, MapPickerActivity::class.java).apply {
                putExtra(MapPickerActivity.EXTRA_INITIAL_LAT, lat)
                putExtra(MapPickerActivity.EXTRA_INITIAL_LNG, lng)
                putExtra(MapPickerActivity.EXTRA_COORD_SYSTEM, getSelectedCoordSystem().name)
                putExtra(MapPickerActivity.EXTRA_TARGET_FIELD, MapPickerActivity.TARGET_MAIN)
            }
            mapPickerLauncher.launch(intent)
        }

        binding.btnPasteCoords.setOnClickListener {
            pasteCoordinatesFromClipboard()
        }

        binding.btnCopyCoords.setOnClickListener {
            val (lat, lng) = getCurrentInputs()
            if (CoordinateConverter.isValidCoordinate(lat, lng)) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val text = String.format(Locale.US, "%.6f, %.6f", lat, lng)
                cm.setPrimaryClip(ClipData.newPlainText("coords", text))
                Snackbar.make(binding.root, getString(R.string.coordinates_copied), Snackbar.LENGTH_SHORT).show()
            }
        }

        binding.btnAddFavorite.setOnClickListener {
            val (lat, lng) = getCurrentInputs()
            if (CoordinateConverter.isValidCoordinate(lat, lng)) {
                FavoritesDialog.promptAddFavorite(this, lat, lng, getSelectedCoordSystem()) {
                    renderFavoriteChips()
                    companion.setState(StatusCompanion.State.SUCCESS, getString(R.string.favorite_added), autoRevertMs = 2500L)
                }
            } else {
                Snackbar.make(binding.root, R.string.msg_invalid_coords, Snackbar.LENGTH_SHORT).show()
            }
        }

        binding.btnManageFavorites.setOnClickListener {
            val (lat, lng) = getCurrentInputs()
            if (!CoordinateConverter.isValidCoordinate(lat, lng)) {
                Snackbar.make(binding.root, R.string.msg_invalid_coords, Snackbar.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            FavoritesDialog.show(
                activity = this,
                currentLat = lat,
                currentLng = lng,
                currentCrs = getSelectedCoordSystem(),
                onApply = { fav ->
                    applyFavorite(fav)
                },
                onSetStart = { fav ->
                    applyFavoriteAsStart(fav)
                },
                onSetEnd = { fav ->
                    applyFavoriteAsEnd(fav)
                },
                onFavoritesChanged = {
                    renderFavoriteChips()
                }
            )
        }

        renderFavoriteChips()
    }

    private lateinit var recorder: RecorderControls

    private var playback = MockConfig()
    private var seeking = false

    private fun acceptRoute(points: List<LatLng>) {
        if (points.size !in 2..2000) {
            Snackbar.make(binding.root, R.string.route_error, Snackbar.LENGTH_LONG).show()
            return
        }
        isProgrammaticUpdate = true
        fun field(p: LatLng) = convertToCurrentCrs(p.lat, p.lng, CoordSystem.WGS84)
        val a = field(points.first())
        val b = field(points.last())
        binding.etRouteStartLat.setText(java.lang.String.valueOf(a.lat))
        binding.etRouteStartLng.setText(java.lang.String.valueOf(a.lng))
        binding.etRouteEndLat.setText(java.lang.String.valueOf(b.lat))
        binding.etRouteEndLng.setText(java.lang.String.valueOf(b.lng))
        binding.switchEnableRoute.isChecked = true
        playback = playback.copy(routePath = PolylineRouteEngine.encode(points), routeOffsetMs = 0, routePaused = false)
        currentRouteStartTimeMs = 0
        currentRouteStartElapsedMs = 0
        isProgrammaticUpdate = false
        markUnsaved()
        updateModeBadge()
        updateRoutePreview()
    }

    private val routeMap = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) acceptRoute(PolylineRouteEngine.decode(
            it.data?.getStringExtra(MapPickerActivity.EXTRA_ROUTE_POINTS).orEmpty()
        ))
    }

    private val routeOpen = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) bgExecutor.execute {
            val points = runCatching { GpxKmlCodec.parse(Documents.read(this, uri, GpxKmlCodec.MAX_BYTES)) }
            deliveries.post { if (!isDestroyed) acceptRoute(points.getOrNull().orEmpty()) }
        }
    }

    private fun draftPoints(): List<LatLng> {
        if (playback.routePath.isNotEmpty()) return PolylineRouteEngine.decode(playback.routePath)
        val points = listOf(
            binding.etRouteStartLat to binding.etRouteStartLng,
            binding.etRouteEndLat to binding.etRouteEndLng
        )
        return points.map { (x, y) ->
            val lat = x.text.toString().toDoubleOrNull() ?: return emptyList()
            val lng = y.text.toString().toDoubleOrNull() ?: return emptyList()
            if (!CoordinateConverter.isValidCoordinate(lat, lng)) return emptyList()
            if (getSelectedCoordSystem() == CoordSystem.WGS84) LatLng(lat, lng)
            else CoordinateConverter.gcj02ToWgs84(lat, lng)
        }
    }

    private fun exportRoute(kml: Boolean) = registerForActivityResult(
        ActivityResultContracts.CreateDocument(if (kml) "application/vnd.google-earth.kml+xml" else "application/gpx+xml")
    ) { uri ->
        if (uri != null) {
            val points = draftPoints()
            bgExecutor.execute {
                val ok = runCatching {
                    Documents.write(this, uri, if (kml) GpxKmlCodec.exportKml(points) else GpxKmlCodec.export(points))
                }.isSuccess
                deliveries.post {
                    if (!isDestroyed) Snackbar.make(binding.root,
                        if (ok) R.string.document_saved else R.string.document_error, Snackbar.LENGTH_SHORT).show()
                }
            }
        }
    }
    private val saveGpx = exportRoute(false)
    private val saveKml = exportRoute(true)

    private fun syncPlayback(config: MockConfig) {
        playback = config
        currentRouteStartTimeMs = config.routeStartTimeMs
        currentRouteStartElapsedMs = config.routeStartElapsedMs
        updateRoutePreview()
        schedulePreview()
    }

    private fun transport(paused: Boolean = playback.routePaused, rate: Float = playback.routeRate, seek: Double? = null) {
        val points = draftPoints()
        if (points.size < 2) return
        val draft = playback.copy(routePath = PolylineRouteEngine.encode(points),
            routeSpeedMps = binding.sliderRouteSpeed.value, routeStartTimeMs = currentRouteStartTimeMs,
            routeStartElapsedMs = currentRouteStartElapsedMs)
        val next = Playback.change(draft, System.currentTimeMillis(), SystemClock.elapsedRealtime(), paused, rate, seek)
            .copy(routePath = playback.routePath)
        if (!hasUnsavedChanges && lastSavedConfig.enabled && lastSavedConfig.usesRoute()) {
            if (AppConfigStore.saveIfCurrent(this, lastSavedConfig.configVersion, next)) {
                lastSavedConfig = AppConfigStore.load(this)
                syncPlayback(lastSavedConfig)
                if (next.workMode == WorkMode.STANDALONE && StandaloneLocationService.isRunning) {
                    startStandaloneServiceSafely(false, "")
                }
            } else Snackbar.make(binding.root, R.string.msg_save_fail, Snackbar.LENGTH_SHORT).show()
        } else {
            syncPlayback(next)
            markUnsaved()
        }
    }

    private fun setupRouteTab() {
        binding.routeDraw.setOnClickListener {
            routeMap.launch(Intent(this, MapPickerActivity::class.java).putExtra(MapPickerActivity.EXTRA_DRAW_ROUTE, true))
        }
        binding.routeImport.setOnClickListener { routeOpen.launch(arrayOf("*/*")) }
        binding.routeExport.setOnClickListener { saveGpx.launch("route.gpx") }
        binding.routeKml.setOnClickListener { saveKml.launch("route.kml") }
        binding.routePair.setOnClickListener {
            playback = playback.copy(routePath = "", routeOffsetMs = 0)
            currentRouteStartTimeMs = 0
            markUnsaved()
            updateRoutePreview()
        }
        binding.routePause.setOnClickListener { transport(paused = !playback.routePaused) }
        binding.routeRate.setOnClickListener {
            val rates = Playback.rates
            transport(rate = rates[(rates.indexOf(playback.routeRate) + 1) % rates.size])
        }
        binding.routeSeek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: android.widget.SeekBar) { seeking = true }
            override fun onProgressChanged(bar: android.widget.SeekBar, progress: Int, user: Boolean) {
                if (user && !seeking) transport(seek = progress / 1000.0)
            }
            override fun onStopTrackingTouch(bar: android.widget.SeekBar) {
                seeking = false
                transport(seek = bar.progress / 1000.0)
            }
        })

        binding.switchEnableRoute.setOnCheckedChangeListener { _, _ ->
            if (binding.switchEnableRoute.isChecked) binding.strategyOptions.check(R.id.strategyRoute)
            else if (binding.strategyRoute.isChecked) binding.strategyOptions.check(R.id.strategyFixed)
            if (!isProgrammaticUpdate) {
                markUnsaved()
                updateModeBadge()
                updateRoutePreview()
            }
        }

        val routeWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!isProgrammaticUpdate) {
                    playback = playback.copy(routePath = "", routeOffsetMs = 0L)
                    currentRouteStartTimeMs = 0
                    markUnsaved()
                    updateRoutePreview()
                }
            }
        }
        binding.etRouteStartLat.addTextChangedListener(routeWatcher)
        binding.etRouteStartLng.addTextChangedListener(routeWatcher)
        binding.etRouteEndLat.addTextChangedListener(routeWatcher)
        binding.etRouteEndLng.addTextChangedListener(routeWatcher)

        binding.btnRouteStartUseCurrent.setOnClickListener {
            val (lat, lng) = getCurrentInputs()
            if (!CoordinateConverter.isValidCoordinate(lat, lng)) {
                Snackbar.make(binding.root, R.string.msg_invalid_coords, Snackbar.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            binding.etRouteStartLat.setText(String.format(Locale.US, "%.6f", lat))
            binding.etRouteStartLng.setText(String.format(Locale.US, "%.6f", lng))
            markUnsaved()
        }

        binding.btnRouteStartPickMap.setOnClickListener {
            val lat = binding.etRouteStartLat.text?.toString()?.toDoubleOrNull() ?: getCurrentInputs().first
            val lng = binding.etRouteStartLng.text?.toString()?.toDoubleOrNull() ?: getCurrentInputs().second
            val endLat = binding.etRouteEndLat.text?.toString()?.toDoubleOrNull() ?: Double.NaN
            val endLng = binding.etRouteEndLng.text?.toString()?.toDoubleOrNull() ?: Double.NaN

            val intent = Intent(this, MapPickerActivity::class.java).apply {
                putExtra(MapPickerActivity.EXTRA_INITIAL_LAT, lat)
                putExtra(MapPickerActivity.EXTRA_INITIAL_LNG, lng)
                putExtra(MapPickerActivity.EXTRA_COORD_SYSTEM, getSelectedCoordSystem().name)
                putExtra(MapPickerActivity.EXTRA_TARGET_FIELD, MapPickerActivity.TARGET_ROUTE_START)
                if (CoordinateConverter.isValidCoordinate(endLat, endLng)) {
                    putExtra(MapPickerActivity.EXTRA_COUNTERPART_LAT, endLat)
                    putExtra(MapPickerActivity.EXTRA_COUNTERPART_LNG, endLng)
                    putExtra(MapPickerActivity.EXTRA_COUNTERPART_CRS, getSelectedCoordSystem().name)
                }
            }
            mapPickerLauncher.launch(intent)
        }

        binding.btnRouteStartFromFav.setOnClickListener {
            val (lat, lng) = getCurrentInputs()
            FavoritesDialog.show(
                activity = this,
                currentLat = lat,
                currentLng = lng,
                currentCrs = getSelectedCoordSystem(),
                onApply = { fav -> applyFavoriteAsStart(fav) },
                onFavoritesChanged = { renderFavoriteChips() }
            )
        }

        binding.btnSwapEndpoints.setOnClickListener {
            val sLat = binding.etRouteStartLat.text?.toString().orEmpty()
            val sLng = binding.etRouteStartLng.text?.toString().orEmpty()
            val eLat = binding.etRouteEndLat.text?.toString().orEmpty()
            val eLng = binding.etRouteEndLng.text?.toString().orEmpty()
            val sLatNum = sLat.toDoubleOrNull() ?: Double.NaN
            val sLngNum = sLng.toDoubleOrNull() ?: Double.NaN
            val eLatNum = eLat.toDoubleOrNull() ?: Double.NaN
            val eLngNum = eLng.toDoubleOrNull() ?: Double.NaN
            if (!CoordinateConverter.isValidCoordinate(sLatNum, sLngNum) ||
                !CoordinateConverter.isValidCoordinate(eLatNum, eLngNum)
            ) {
                Snackbar.make(binding.root, R.string.msg_invalid_route_coords, Snackbar.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            isProgrammaticUpdate = true
            binding.etRouteStartLat.setText(eLat)
            binding.etRouteStartLng.setText(eLng)
            binding.etRouteEndLat.setText(sLat)
            binding.etRouteEndLng.setText(sLng)
            isProgrammaticUpdate = false

            val existingPath = PolylineRouteEngine.decode(playback.routePath)
            val reversedPath = if (existingPath.size >= 2) {
                PolylineRouteEngine.encode(existingPath.reversed())
            } else {
                ""
            }
            playback = playback.copy(routePath = reversedPath, routeOffsetMs = 0L)

            markUnsaved()
            updateRoutePreview()
            Snackbar.make(binding.root, getString(R.string.route_swapped), Snackbar.LENGTH_SHORT).show()
        }

        binding.btnRouteEndUseCurrent.setOnClickListener {
            val (lat, lng) = getCurrentInputs()
            if (!CoordinateConverter.isValidCoordinate(lat, lng)) {
                Snackbar.make(binding.root, R.string.msg_invalid_coords, Snackbar.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            binding.etRouteEndLat.setText(String.format(Locale.US, "%.6f", lat))
            binding.etRouteEndLng.setText(String.format(Locale.US, "%.6f", lng))
            markUnsaved()
        }

        binding.btnRouteEndPickMap.setOnClickListener {
            val lat = binding.etRouteEndLat.text?.toString()?.toDoubleOrNull() ?: getCurrentInputs().first
            val lng = binding.etRouteEndLng.text?.toString()?.toDoubleOrNull() ?: getCurrentInputs().second
            val startLat = binding.etRouteStartLat.text?.toString()?.toDoubleOrNull() ?: Double.NaN
            val startLng = binding.etRouteStartLng.text?.toString()?.toDoubleOrNull() ?: Double.NaN

            val intent = Intent(this, MapPickerActivity::class.java).apply {
                putExtra(MapPickerActivity.EXTRA_INITIAL_LAT, lat)
                putExtra(MapPickerActivity.EXTRA_INITIAL_LNG, lng)
                putExtra(MapPickerActivity.EXTRA_COORD_SYSTEM, getSelectedCoordSystem().name)
                putExtra(MapPickerActivity.EXTRA_TARGET_FIELD, MapPickerActivity.TARGET_ROUTE_END)
                if (CoordinateConverter.isValidCoordinate(startLat, startLng)) {
                    putExtra(MapPickerActivity.EXTRA_COUNTERPART_LAT, startLat)
                    putExtra(MapPickerActivity.EXTRA_COUNTERPART_LNG, startLng)
                    putExtra(MapPickerActivity.EXTRA_COUNTERPART_CRS, getSelectedCoordSystem().name)
                }
            }
            mapPickerLauncher.launch(intent)
        }

        binding.btnRouteEndFromFav.setOnClickListener {
            val (lat, lng) = getCurrentInputs()
            FavoritesDialog.show(
                activity = this,
                currentLat = lat,
                currentLng = lng,
                currentCrs = getSelectedCoordSystem(),
                onApply = { fav -> applyFavoriteAsEnd(fav) },
                onFavoritesChanged = { renderFavoriteChips() }
            )
        }

        binding.sliderRouteSpeed.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                markUnsaved()
            }
            val kmh = value * 3.6f
            binding.tvSpeedDisplay.text = String.format(Locale.ROOT, "%.1f m/s (%.1f km/h)", value, kmh)
            updateRoutePreview()
        }

        binding.chipSpeedWalk.setOnClickListener { binding.sliderRouteSpeed.value = 1.4f; markUnsaved() }
        binding.chipSpeedJog.setOnClickListener { binding.sliderRouteSpeed.value = 2.8f; markUnsaved() }
        binding.chipSpeedBike.setOnClickListener { binding.sliderRouteSpeed.value = 4.5f; markUnsaved() }
        binding.chipSpeedDrive.setOnClickListener { binding.sliderRouteSpeed.value = 12.0f; markUnsaved() }

        binding.btnModePingPong.setOnClickListener { markUnsaved(); updateRoutePreview() }
        binding.btnModeOnce.setOnClickListener { markUnsaved(); updateRoutePreview() }
        binding.btnModeLoop.setOnClickListener { markUnsaved(); updateRoutePreview() }

        binding.btnResetRouteTimer.setOnClickListener { transport(paused = false, seek = 0.0) }
    }

    private val policyEditor by lazy { PolicyEditor(binding) { markUnsaved(); updateScopeBadge() } }

    private fun setupAppsTab() {
        binding.switchGlobalMode.setOnCheckedChangeListener { _, isChecked ->
            if (!isProgrammaticUpdate) {
                markUnsaved()
            }
            binding.tvGlobalModeHelper.visibility = if (isChecked) View.VISIBLE else View.GONE
            binding.chipGroupSelectedApps.alpha = if (isChecked) 0.45f else 1.0f
            updateScopeBadge()
        }

        binding.btnSelectApps.setOnClickListener {
            companion.setState(StatusCompanion.State.CODING, getString(R.string.apps_loading), autoRevertMs = 2500L)
            AppPickerDialog.show(
                activity = this,
                initialSelection = formUpdates.packageSelection(selectedPackages).first
            ) { newSelection ->
                selectedPackages.clear()
                selectedPackages.addAll(newSelection)
                syncPackagesToEditText()
                renderSelectedAppChips()
                updateScopeBadge()
                markUnsaved()
                companion.setState(StatusCompanion.State.SUCCESS, getString(R.string.scope_updated), autoRevertMs = 2500L)
            }
        }

        binding.tvToggleManualPackages.setOnClickListener {
            val visible = binding.tilTargetPackages.visibility == View.VISIBLE
            binding.tilTargetPackages.visibility = if (visible) View.GONE else View.VISIBLE
            binding.tvToggleManualPackages.text = if (visible) getString(R.string.manual_show) else getString(R.string.manual_hide)
        }

        binding.etTargetPackages.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (isProgrammaticUpdate) return
                markUnsaved()
                pendingPackageParseRunnable?.let { uiHandler.removeCallbacks(it) }
                formUpdates.editPackages(s?.toString().orEmpty())
                val task = Runnable {
                    if (isFinishing || isDestroyed) return@Runnable
                    pendingPackageParseRunnable = null
                    val (allowed, blocked) = formUpdates.packageSelection(selectedPackages)
                    selectedPackages.clear()
                    selectedPackages.addAll(allowed)
                    renderSelectedAppChips()
                    updateScopeBadge()
                    if (blocked.isNotEmpty()) {
                        Snackbar.make(
                            binding.root,
                            getString(R.string.restricted_count, blocked.size),
                            Snackbar.LENGTH_SHORT
                        ).show()
                    }
                }
                pendingPackageParseRunnable = task
                uiHandler.postDelayed(task, 300L)
            }
        })

        val protectionWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!isProgrammaticUpdate) markUnsaved()
            }
        }
        binding.etAccuracyMin.addTextChangedListener(protectionWatcher)
        binding.etAccuracyMax.addTextChangedListener(protectionWatcher)
        binding.etAltitude.addTextChangedListener(protectionWatcher)
        binding.etPushInterval.addTextChangedListener(protectionWatcher)
        binding.etJitterMeters.addTextChangedListener(protectionWatcher)

        binding.switchBlockWifi.setOnCheckedChangeListener { _, _ -> if (!isProgrammaticUpdate) markUnsaved() }
        binding.switchBlockCell.setOnCheckedChangeListener { _, _ -> if (!isProgrammaticUpdate) markUnsaved() }
        binding.switchStripMock.setOnCheckedChangeListener { _, _ -> if (!isProgrammaticUpdate) markUnsaved() }
    }

    private fun setupSaveButton() {
        binding.btnSaveConfig.setOnClickListener {
            saveConfiguration(showFeedback = true)
        }
    }

    private fun markUnsaved() {
        edits++
        hasUnsavedChanges = true
        binding.btnSaveConfig.setBackgroundResource(R.drawable.bg_btn_unsaved_gradient)
        binding.btnSaveConfig.text = getString(R.string.save_dirty)
    }

    private fun markSaved() {
        hasUnsavedChanges = false
        binding.btnSaveConfig.setBackgroundResource(R.drawable.bg_btn_primary_gradient)
        binding.btnSaveConfig.setText(R.string.btn_save)
    }

    private fun updateModeBadge() {
        val enabled = binding.switchEnableMock.isChecked
        val route = binding.switchEnableRoute.isChecked
        if (!enabled) {
            binding.tvCurrentModeBadge.text = getString(R.string.mode_off)
            binding.tvCurrentModeBadge.setBackgroundResource(R.drawable.bg_glass_pill)
            binding.tvCurrentModeBadge.setTextColor(ContextCompat.getColor(this, R.color.text_muted))
        } else if (route) {
            binding.tvCurrentModeBadge.text = getString(R.string.mode_route)
            binding.tvCurrentModeBadge.setBackgroundResource(R.drawable.bg_glass_pill_sakura)
            binding.tvCurrentModeBadge.setTextColor(ContextCompat.getColor(this, R.color.sakura_deep))
        } else {
            binding.tvCurrentModeBadge.setText(if (selectedOffset().isNotEmpty()) R.string.strategy_fuzzy else R.string.mode_point)
            binding.tvCurrentModeBadge.setBackgroundResource(R.drawable.bg_glass_pill)
            binding.tvCurrentModeBadge.setTextColor(ContextCompat.getColor(this, R.color.sky_deep))
        }
    }

    private fun updateScopeBadge() {
        if (getSelectedWorkMode() == WorkMode.STANDALONE) {
            binding.tvScopeBadge.text = getString(R.string.scope_standalone)
            binding.tvScopeBadge.setBackgroundResource(R.drawable.bg_glass_pill)
            binding.tvScopeBadge.setTextColor(ContextCompat.getColor(this, R.color.sky_dark))
            return
        }
        if (binding.switchGlobalMode.isChecked) {
            binding.tvScopeBadge.text = getString(R.string.scope_all)
            binding.tvScopeBadge.setBackgroundResource(R.drawable.bg_glass_pill)
            binding.tvScopeBadge.setTextColor(ContextCompat.getColor(this, R.color.sky_dark))
        } else {
            val count = policyEditor.targets(selectedPackages).size
            binding.tvScopeBadge.text = getString(R.string.scope_count, count)
            binding.tvScopeBadge.setBackgroundResource(R.drawable.bg_glass_pill)
            binding.tvScopeBadge.setTextColor(ContextCompat.getColor(this, R.color.sky_deep))
        }
    }

    private fun renderFavoriteChips() {
        binding.chipGroupFavorites.removeAllViews()
        val favorites = FavoriteLocationStore.list(this)
        for (fav in favorites) {
            val chip = Chip(this).apply {
                text = fav.name
                isCheckable = false
                isClickable = true
                setChipBackgroundColorResource(R.color.sky_soft_bg)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.sky_dark))
                setOnClickListener {
                    applyFavorite(fav)
                }
            }
            binding.chipGroupFavorites.addView(chip)
        }
    }

    private fun applyFavorite(fav: FavoriteLocationStore.FavoriteLocation) {
        val currentCrs = getSelectedCoordSystem()
        if (fav.coordSystem != currentCrs) {
            convertRouteEndpoints(currentCrs, fav.coordSystem)
            setCoordSystem(fav.coordSystem)
        }
        binding.etLatitude.setText(String.format(Locale.US, "%.6f", fav.lat))
        binding.etLongitude.setText(String.format(Locale.US, "%.6f", fav.lng))
        markUnsaved()
        updateWgsPreview()
        updateRoutePreview()
        companion.setState(StatusCompanion.State.SUCCESS, getString(R.string.favorite_applied, fav.name), autoRevertMs = 2500L)
    }

    private fun applyFavoriteAsStart(fav: FavoriteLocationStore.FavoriteLocation) {
        val converted = convertToCurrentCrs(fav.lat, fav.lng, fav.coordSystem)
        binding.etRouteStartLat.setText(String.format(Locale.US, "%.6f", converted.lat))
        binding.etRouteStartLng.setText(String.format(Locale.US, "%.6f", converted.lng))
        markUnsaved()
        updateRoutePreview()
    }

    private fun applyFavoriteAsEnd(fav: FavoriteLocationStore.FavoriteLocation) {
        val converted = convertToCurrentCrs(fav.lat, fav.lng, fav.coordSystem)
        binding.etRouteEndLat.setText(String.format(Locale.US, "%.6f", converted.lat))
        binding.etRouteEndLng.setText(String.format(Locale.US, "%.6f", converted.lng))
        markUnsaved()
        updateRoutePreview()
    }

    private fun renderSelectedAppChips() {
        binding.chipGroupSelectedApps.removeAllViews()
        val pm = packageManager
        for (pkg in selectedPackages) {
            val appName = try {
                val info = pm.getApplicationInfo(pkg, 0)
                pm.getApplicationLabel(info).toString()
            } catch (_: PackageManager.NameNotFoundException) {
                pkg
            }
            val chip = Chip(this).apply {
                text = appName
                setOnClickListener { if (getSelectedWorkMode() == WorkMode.LSPOSED) policyEditor.edit(pkg) }
                isCloseIconVisible = true
                setChipBackgroundColorResource(R.color.sky_soft_bg)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_bright))
                setOnCloseIconClickListener {
                    selectedPackages.remove(pkg)
                    syncPackagesToEditText()
                    renderSelectedAppChips()
                    updateScopeBadge()
                    markUnsaved()
                }
            }
            binding.chipGroupSelectedApps.addView(chip)
        }
    }

    private fun syncPackagesToEditText() {
        pendingPackageParseRunnable?.let { uiHandler.removeCallbacks(it) }
        pendingPackageParseRunnable = null
        formUpdates.discardPending()
        formUpdates.restoring {
            binding.etTargetPackages.setText(selectedPackages.joinToString(", "))
        }
    }

    private fun convertCoordinatePair(
        latField: android.widget.EditText,
        lngField: android.widget.EditText,
        from: CoordSystem,
        to: CoordSystem
    ) {
        if (from == to) return
        val latVal = latField.text?.toString()?.toDoubleOrNull() ?: Double.NaN
        val lngVal = lngField.text?.toString()?.toDoubleOrNull() ?: Double.NaN
        if (CoordinateConverter.isValidCoordinate(latVal, lngVal)) {
            val converted = if (to == CoordSystem.WGS84) {
                CoordinateConverter.gcj02ToWgs84(latVal, lngVal)
            } else {
                CoordinateConverter.wgs84ToGcj02(latVal, lngVal)
            }
            latField.setText(String.format(Locale.US, "%.6f", converted.lat))
            lngField.setText(String.format(Locale.US, "%.6f", converted.lng))
        }
    }

    private fun convertRouteEndpoints(from: CoordSystem, to: CoordSystem) {
        if (from == to) return
        val prev = isProgrammaticUpdate
        isProgrammaticUpdate = true
        convertCoordinatePair(binding.etRouteStartLat, binding.etRouteStartLng, from, to)
        convertCoordinatePair(binding.etRouteEndLat, binding.etRouteEndLng, from, to)
        isProgrammaticUpdate = prev
    }

    private fun handleCoordSystemChange(target: CoordSystem) {
        // MaterialButton.performClick() toggles checkedButtonId BEFORE calling OnClickListener,
        // so compare against our tracked activeCoordSystem instead of toggleCoordSystem.checkedButtonId.
        val current = activeCoordSystem
        if (current == target) return

        val prev = isProgrammaticUpdate
        isProgrammaticUpdate = true
        convertCoordinatePair(binding.etLatitude, binding.etLongitude, current, target)
        convertCoordinatePair(binding.etRouteStartLat, binding.etRouteStartLng, current, target)
        convertCoordinatePair(binding.etRouteEndLat, binding.etRouteEndLng, current, target)
        isProgrammaticUpdate = prev
        setCoordSystem(target)
        markUnsaved()
        updateWgsPreview()
        updateRoutePreview()
    }

    private fun getSelectedCoordSystem(): CoordSystem = activeCoordSystem

    private fun setCoordSystem(crs: CoordSystem) {
        activeCoordSystem = crs
        binding.toggleCoordSystem.check(
            if (crs == CoordSystem.WGS84) R.id.btnCoordWgs84 else R.id.btnCoordGcj02
        )
    }

    private fun getCurrentInputs(): Pair<Double, Double> {
        val lat = binding.etLatitude.text?.toString()?.toDoubleOrNull() ?: Double.NaN
        val lng = binding.etLongitude.text?.toString()?.toDoubleOrNull() ?: Double.NaN
        return Pair(lat, lng)
    }

    private fun convertToCurrentCrs(lat: Double, lng: Double, sourceCrs: CoordSystem): LatLng {
        val currentCrs = getSelectedCoordSystem()
        if (sourceCrs == currentCrs) return LatLng(lat, lng)
        return if (currentCrs == CoordSystem.WGS84) {
            CoordinateConverter.gcj02ToWgs84(lat, lng)
        } else {
            CoordinateConverter.wgs84ToGcj02(lat, lng)
        }
    }

    private fun updateWgsPreview() {
        val (lat, lng) = getCurrentInputs()
        if (!CoordinateConverter.isValidCoordinate(lat, lng)) {
            binding.tvWgsPreview.setText(R.string.preview_invalid)
            return
        }
        val wgs = if (getSelectedCoordSystem() == CoordSystem.WGS84) {
            LatLng(lat, lng)
        } else {
            CoordinateConverter.gcj02ToWgs84(lat, lng)
        }
        binding.tvWgsPreview.text = String.format(Locale.US, "%.6f, %.6f", wgs.lat, wgs.lng)
    }

    private var previewPair: Triple<LatLng, LatLng, PolylineRouteEngine>? = null

    private fun updateRoutePreview() {
        val sLat = binding.etRouteStartLat.text?.toString()?.toDoubleOrNull() ?: Double.NaN
        val sLng = binding.etRouteStartLng.text?.toString()?.toDoubleOrNull() ?: Double.NaN
        val eLat = binding.etRouteEndLat.text?.toString()?.toDoubleOrNull() ?: Double.NaN
        val eLng = binding.etRouteEndLng.text?.toString()?.toDoubleOrNull() ?: Double.NaN

        if (!CoordinateConverter.isValidCoordinate(sLat, sLng) ||
            !CoordinateConverter.isValidCoordinate(eLat, eLng)
        ) {
            binding.progressRoute.progress = 0
            binding.tvRouteProgressPercent.text = getString(R.string.progress_zero)
            binding.tvRouteDistanceEta.text = getString(R.string.route_no_eta)
            binding.tvRouteBearingSpeed.text = getString(R.string.route_no_speed)
            binding.tvRouteCurrentCoord.text = getString(R.string.position_empty)
            return
        }

        val crs = getSelectedCoordSystem()
        val sWgs = if (crs == CoordSystem.WGS84) LatLng(sLat, sLng) else CoordinateConverter.gcj02ToWgs84(sLat, sLng)
        val eWgs = if (crs == CoordSystem.WGS84) LatLng(eLat, eLng) else CoordinateConverter.gcj02ToWgs84(eLat, eLng)

        val speedMs = binding.sliderRouteSpeed.value
        val loopMode = getSelectedRouteLoopMode()
        val nowMs = System.currentTimeMillis()
        val nowElapsedMs = SystemClock.elapsedRealtime()
        val elapsedSec = if (currentRouteStartTimeMs > 0L) {
            MockLocationFactory.computeElapsedRouteSeconds(
                config = if (playback.routeStartTimeMs == currentRouteStartTimeMs &&
                    playback.routeStartElapsedMs == currentRouteStartElapsedMs) playback
                    else playback.copy(routeStartTimeMs = currentRouteStartTimeMs,
                        routeStartElapsedMs = currentRouteStartElapsedMs),
                nowWallMs = nowMs,
                nowElapsedMs = nowElapsedMs
            )
        } else 0.0

        val engine = if (playback.routePath.isNotEmpty()) playback.routeEngine else {
            val pair = previewPair
            if (pair != null && pair.first == sWgs && pair.second == eWgs) pair.third
            else PolylineRouteEngine(listOf(sWgs, eWgs)).also { previewPair = Triple(sWgs, eWgs, it) }
        }
        val totalDistM = engine.distanceMeters
        val totalSec = engine.durationSeconds(speedMs)
        val routeResult = engine.sample(speedMs, elapsedSec, loopMode)
        binding.routeRate.text = getString(R.string.route_info,
            engine.pointCount,
            playback.routeRate.toString())
        binding.routePause.setText(if (playback.routePaused) R.string.route_resume else R.string.route_pause)
        if (!seeking) binding.routeSeek.progress = (1000 * routeResult.progressFraction).roundToInt()

        val progressPercent = (routeResult.progressFraction * 100.0).coerceIn(0.0, 100.0)
        binding.progressRoute.progress = progressPercent.toInt()
        val onceArrived = (loopMode == RouteLoopMode.ONCE && totalSec > 0.0 && elapsedSec >= totalSec)
        binding.tvRouteProgressPercent.text = if (onceArrived) {
            getString(R.string.route_arrived)
        } else {
            String.format(Locale.ROOT, getString(R.string.route_progress), progressPercent)
        }

        val remSec = when {
            onceArrived -> 0
            totalSec <= 0.0 -> 0
            currentRouteStartTimeMs <= 0L -> totalSec.toInt()
            loopMode == RouteLoopMode.ONCE -> (totalSec - elapsedSec).coerceAtLeast(0.0).toInt()
            else -> (totalSec - (elapsedSec % totalSec)).coerceAtLeast(0.0).toInt()
        }
        val etaStr = String.format(Locale.ROOT, "%02d:%02d", (remSec / playback.routeRate).toInt() / 60, (remSec / playback.routeRate).toInt() % 60)
        binding.tvRouteDistanceEta.text = String.format(Locale.ROOT, "%.2f km / %s", totalDistM / 1000.0, etaStr)

        val displaySpeedMps = if (currentRouteStartTimeMs <= 0L && !onceArrived) speedMs else routeResult.speedMps
        val cardinal = getCardinalDirection(routeResult.bearingDegrees)
        binding.tvRouteBearingSpeed.text = String.format(
            Locale.ROOT,
            "%.0f° %s / %.1f km/h",
            routeResult.bearingDegrees,
            cardinal,
            if (playback.routePaused) 0f else displaySpeedMps * playback.routeRate * 3.6f
        )

        binding.tvRouteCurrentCoord.text = String.format(
            Locale.US,
            getString(R.string.position_live),
            routeResult.lat,
            routeResult.lng
        )
    }

    private fun getCardinalDirection(bearing: Float): String {
        val b = ((bearing % 360) + 360) % 360
        return when {
            b >= 337.5 || b < 22.5 -> getString(R.string.north)
            b < 67.5 -> getString(R.string.north_east)
            b < 112.5 -> getString(R.string.east)
            b < 157.5 -> getString(R.string.south_east)
            b < 202.5 -> getString(R.string.south)
            b < 247.5 -> getString(R.string.south_west)
            b < 292.5 -> getString(R.string.west)
            else -> getString(R.string.north_west)
        }
    }

    private fun getSelectedRouteLoopMode(): RouteLoopMode {
        return when (binding.toggleRouteMode.checkedButtonId) {
            R.id.btnModeOnce -> RouteLoopMode.ONCE
            R.id.btnModeLoop -> RouteLoopMode.LOOP
            else -> RouteLoopMode.PING_PONG
        }
    }

    private fun pasteCoordinatesFromClipboard() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        if (clip == null || clip.itemCount == 0) {
            Snackbar.make(binding.root, R.string.msg_clipboard_empty, Snackbar.LENGTH_SHORT).show()
            return
        }
        val text = clip.getItemAt(0).coerceToText(this)?.toString().orEmpty()
        val parsed = CoordinateTextParser.parse(text)
        if (parsed == null) {
            Snackbar.make(binding.root, R.string.msg_clipboard_empty, Snackbar.LENGTH_SHORT).show()
            return
        }
        fun applyPoint() {
            val p = parsed.point
            val point = if (parsed.wgs84) convertToCurrentCrs(p.lat, p.lng, CoordSystem.WGS84) else p
            binding.etLatitude.setText(String.format(Locale.US, "%.6f", point.lat))
            binding.etLongitude.setText(String.format(Locale.US, "%.6f", point.lng))
            markUnsaved()
            updateWgsPreview()
            Snackbar.make(binding.root, R.string.msg_clipboard_parsed, Snackbar.LENGTH_SHORT).show()
        }
        if (parsed.reversed) {
            Snackbar.make(binding.root, R.string.reverse_hint, Snackbar.LENGTH_LONG)
                .setAction(R.string.reverse_apply) { applyPoint() }.show()
        } else {
            applyPoint()
        }
    }

    private fun loadSavedConfig() {
        val cfg = AppConfigStore.load(this)
        lastSavedConfig = cfg
        isProgrammaticUpdate = true

        binding.stopOptions.check(when (cfg.stopMinutes) {
            0L -> R.id.stopOff
            15L -> R.id.stop15
            30L -> R.id.stop30
            60L -> R.id.stop60
            else -> R.id.stopCustom
        })
        if (binding.stopCustom.isChecked) binding.stopCustomMinutes.setText(java.lang.String.valueOf(cfg.stopMinutes))
        binding.stopAfterRoute.isChecked = cfg.stopAfterRoute
        policyEditor.encoded = cfg.appPolicies
        setWorkMode(cfg.workMode)
        binding.switchEnableMock.isChecked = cfg.enabled
        binding.switchGlobalMode.isChecked = cfg.globalMode
        binding.tvGlobalModeHelper.visibility = if (cfg.globalMode) View.VISIBLE else View.GONE
        binding.chipGroupSelectedApps.alpha = if (cfg.globalMode) 0.45f else 1.0f

        selectedPackages.clear()
        selectedPackages.addAll(cfg.targetPackages)
        syncPackagesToEditText()
        renderSelectedAppChips()
        updateScopeBadge()

        setCoordSystem(cfg.coordSystem)
        binding.etLatitude.setText(String.format(Locale.US, "%.6f", cfg.inputLat))
        binding.etLongitude.setText(String.format(Locale.US, "%.6f", cfg.inputLng))

        binding.switchBlockWifi.isChecked = cfg.blockWifiScan
        binding.switchBlockCell.isChecked = cfg.blockCellInfo
        binding.switchStripMock.isChecked = cfg.stripMockFlags

        binding.etAccuracyMin.setText(String.format(Locale.US, "%.1f", cfg.accuracyMinMeters))
        binding.etAccuracyMax.setText(String.format(Locale.US, "%.1f", cfg.accuracyMaxMeters))
        binding.etAltitude.setText(java.lang.String.valueOf(cfg.altitudeMeters))
        binding.etPushInterval.setText(java.lang.String.valueOf(cfg.pushIntervalMs))
        binding.etJitterMeters.setText(String.format(Locale.US, "%.2f", cfg.jitterMeters))

        binding.switchEnableRoute.isChecked = cfg.routeEnabled
        binding.strategyOptions.check(when {
            cfg.fuzzyMode == "CIRCLE_ANCHOR" -> R.id.strategyCircle
            cfg.fuzzyMode == "GRID_QUANTIZE" -> R.id.strategyGrid
            cfg.routeEnabled -> R.id.strategyRoute
            else -> R.id.strategyFixed
        })
        binding.radiusOptions.check(when (cfg.fuzzyRadius) {
            500L -> R.id.radius500
            3000L -> R.id.radius3000
            5000L -> R.id.radius5000
            else -> R.id.radius1000
        })
        binding.etRouteStartLat.setText(String.format(Locale.US, "%.6f", cfg.routeStartInputLat))
        binding.etRouteStartLng.setText(String.format(Locale.US, "%.6f", cfg.routeStartInputLng))
        binding.etRouteEndLat.setText(String.format(Locale.US, "%.6f", cfg.routeEndInputLat))
        binding.etRouteEndLng.setText(String.format(Locale.US, "%.6f", cfg.routeEndInputLng))

        val speed = quantizeSpeed(cfg.routeSpeedMps)
        binding.sliderRouteSpeed.value = speed
        binding.tvSpeedDisplay.text = String.format(Locale.ROOT, "%.1f m/s (%.1f km/h)", speed, speed * 3.6f)

        binding.toggleRouteMode.check(
            when (cfg.routeLoopMode) {
                RouteLoopMode.ONCE -> R.id.btnModeOnce
                RouteLoopMode.LOOP -> R.id.btnModeLoop
                RouteLoopMode.PING_PONG -> R.id.btnModePingPong
            }
        )
        playback = cfg
        currentRouteStartTimeMs = cfg.routeStartTimeMs
        currentRouteStartElapsedMs = cfg.routeStartElapsedMs

        isProgrammaticUpdate = false
        markSaved()
        updateModeBadge()
        updateWgsPreview()
        updateRoutePreview()
    }

    private fun saveConfiguration(showFeedback: Boolean, profileName: String? = null): Boolean {
        val (lat, lng) = getCurrentInputs()
        if (!CoordinateConverter.isValidCoordinate(lat, lng)) {
            Snackbar.make(binding.root, R.string.msg_invalid_coords, Snackbar.LENGTH_LONG).show()
            return false
        }

        val workMode = getSelectedWorkMode()
        val global = binding.switchGlobalMode.isChecked
        pendingPackageParseRunnable?.let {
            uiHandler.removeCallbacks(it)
            pendingPackageParseRunnable = null
        }
        val (allowedPkgs, blockedPkgs) = formUpdates.packageSelection(selectedPackages)
        if (selectedPackages != allowedPkgs || blockedPkgs.isNotEmpty()) {
            selectedPackages.clear()
            selectedPackages.addAll(allowedPkgs)
            syncPackagesToEditText()
            renderSelectedAppChips()
            updateScopeBadge()
        }
        if (blockedPkgs.isNotEmpty()) {
            Snackbar.make(
                binding.root,
                getString(R.string.restricted_count, blockedPkgs.size),
                Snackbar.LENGTH_LONG
            ).show()
        }
        val pkgs = if (workMode == WorkMode.STANDALONE || global) {
            allowedPkgs
        } else {
            if (allowedPkgs.isEmpty() && policyEditor.encoded.isEmpty()) {
                Snackbar.make(binding.root, R.string.msg_invalid_packages, Snackbar.LENGTH_LONG).show()
                return false
            }
            allowedPkgs
        }

        val routeEnabled = binding.switchEnableRoute.isChecked
        val needsRoute = routeEnabled || (workMode == WorkMode.LSPOSED && policyEditor.hasRoute)
        val rawSLat = binding.etRouteStartLat.text?.toString()?.toDoubleOrNull() ?: Double.NaN
        val rawSLng = binding.etRouteStartLng.text?.toString()?.toDoubleOrNull() ?: Double.NaN
        val rawELat = binding.etRouteEndLat.text?.toString()?.toDoubleOrNull() ?: Double.NaN
        val rawELng = binding.etRouteEndLng.text?.toString()?.toDoubleOrNull() ?: Double.NaN
        val validStart = CoordinateConverter.isValidCoordinate(rawSLat, rawSLng)
        val validEnd = CoordinateConverter.isValidCoordinate(rawELat, rawELng)
        if (needsRoute && (!validStart || !validEnd)) {
            Snackbar.make(binding.root, R.string.msg_invalid_route_coords, Snackbar.LENGTH_LONG).show()
            return false
        }
        val sLat = if (validStart) rawSLat else lastSavedConfig.routeStartInputLat
        val sLng = if (validStart) rawSLng else lastSavedConfig.routeStartInputLng
        val eLat = if (validEnd) rawELat else lastSavedConfig.routeEndInputLat
        val eLng = if (validEnd) rawELng else lastSavedConfig.routeEndInputLng

        val altitude = binding.etAltitude.text.toString().toDoubleOrNull()
        val interval = binding.etPushInterval.text.toString().toLongOrNull()
        if (altitude == null || altitude !in -500.0..10000.0 || interval == null || interval !in 500L..5000L) {
            Snackbar.make(binding.root, R.string.invalid_parameters, Snackbar.LENGTH_LONG).show()
            return false
        }
        val accMinRaw = binding.etAccuracyMin.text?.toString()?.toFloatOrNull()
        val accMaxRaw = binding.etAccuracyMax.text?.toString()?.toFloatOrNull()
        val jitterRaw = binding.etJitterMeters.text?.toString()?.toDoubleOrNull()
        if ((accMinRaw != null && !accMinRaw.isFinite()) ||
            (accMaxRaw != null && !accMaxRaw.isFinite()) ||
            (jitterRaw != null && !jitterRaw.isFinite())
        ) {
            Snackbar.make(binding.root, R.string.msg_invalid_coords, Snackbar.LENGTH_LONG).show()
            return false
        }
        val accMin = (accMinRaw ?: 5.0f).coerceIn(1.0f, 500.0f)
        val accMax = (accMaxRaw ?: 15.0f).coerceIn(1.0f, 500.0f)
        val jitter = (jitterRaw ?: 2.5).coerceIn(0.0, 200.0)
        val speed = quantizeSpeed(binding.sliderRouteSpeed.value)

        val endpointsChanged = (
            kotlin.math.abs(sLat - lastSavedConfig.routeStartInputLat) > 1e-7 ||
                kotlin.math.abs(sLng - lastSavedConfig.routeStartInputLng) > 1e-7 ||
                kotlin.math.abs(eLat - lastSavedConfig.routeEndInputLat) > 1e-7 ||
                kotlin.math.abs(eLng - lastSavedConfig.routeEndInputLng) > 1e-7
            )
        val routeTurnedOn = needsRoute && (!lastSavedConfig.usesRoute() ||
            (binding.switchEnableMock.isChecked && !lastSavedConfig.enabled))
        if (needsRoute && (currentRouteStartTimeMs <= 0L || routeTurnedOn || endpointsChanged)) {
            currentRouteStartTimeMs = System.currentTimeMillis()
            currentRouteStartElapsedMs = SystemClock.elapsedRealtime()
        }

        val minutes = when (binding.stopOptions.checkedRadioButtonId) {
            R.id.stop15 -> 15L
            R.id.stop30 -> 30L
            R.id.stop60 -> 60L
            R.id.stopCustom -> binding.stopCustomMinutes.text.toString().toLongOrNull()
                ?.takeIf { it in 1..AutoStop.MAX_MINUTES } ?: run {
                    if (binding.switchEnableMock.isChecked) {
                        binding.stopCustomMinutes.error = getString(R.string.stop_custom_hint)
                        return false
                    }
                    0L
                }
            else -> 0L
        }
        val draft = MockConfig(
            appPolicies = policyEditor.encoded,
            fuzzyMode = selectedOffset(),
            fuzzyRadius = when (binding.radiusOptions.checkedRadioButtonId) {
                R.id.radius500 -> 500
                R.id.radius3000 -> 3000
                R.id.radius5000 -> 5000
                else -> 1000
            },
            stopMinutes = minutes,
            stopAfterRoute = binding.stopAfterRoute.isChecked,
            workMode = workMode,
            enabled = binding.switchEnableMock.isChecked,
            globalMode = global,
            targetPackages = pkgs,
            coordSystem = getSelectedCoordSystem(),
            inputLat = lat,
            inputLng = lng,
            blockWifiScan = binding.switchBlockWifi.isChecked,
            blockCellInfo = binding.switchBlockCell.isChecked,
            stripMockFlags = binding.switchStripMock.isChecked,
            accuracyMinMeters = minOf(accMin, accMax),
            accuracyMaxMeters = maxOf(accMin, accMax),
            jitterMeters = jitter,
            altitudeMeters = altitude,
            pushIntervalMs = interval,
            routePath = playback.routePath,
            routePaused = playback.routePaused,
            routeRate = playback.routeRate,
            routeOffsetMs = if (routeTurnedOn && playback.routeOffsetMs == lastSavedConfig.routeOffsetMs) 0L else playback.routeOffsetMs,
            routeEnabled = routeEnabled,
            routeStartInputLat = sLat,
            routeStartInputLng = sLng,
            routeEndInputLat = eLat,
            routeEndInputLng = eLng,
            routeSpeedMps = speed,
            routeLoopMode = getSelectedRouteLoopMode(),
            routeStartTimeMs = currentRouteStartTimeMs,
            routeStartElapsedMs = currentRouteStartElapsedMs
        )

        if (profileName != null) {
            editProfiles { save(profileName, draft) }
            return true
        }
        if (draft.enabled && io.github.luo5.mistcompass.config.RecordingGuard.active) {
            Snackbar.make(binding.root, R.string.record_active, Snackbar.LENGTH_LONG).show()
            return false
        }
        if (draft.enabled && !ConsentDialog.isAccepted(this)) return false
        val config = AutoStop.arm(draft, lastSavedConfig, System.currentTimeMillis(), SystemClock.elapsedRealtime())
        val revision = edits
        val expected = lastSavedConfig.configVersion
        binding.btnSaveConfig.isEnabled = false
        bgExecutor.execute {
            val saved = runCatching {
                synchronized(AppConfigStore) {
                    if (!AppConfigStore.saveIfCurrent(applicationContext, expected, config)) null
                    else AppConfigStore.loadPrivate(applicationContext)
                }
            }.getOrNull()
            deliveries.post {
                binding.btnSaveConfig.isEnabled = true
                if (saved != null && AppConfigStore.privateVersion(this) == saved.configVersion) {
                    completeSave(saved, showFeedback, edits == revision)
                } else {
                    Snackbar.make(binding.root, if (workMode == WorkMode.LSPOSED &&
                        !AppConfigStore.isWorldReadableAvailable(this)) R.string.module_missing else R.string.msg_save_fail,
                        Snackbar.LENGTH_LONG).show()
                }
            }
        }
        return true
    }

    private fun completeSave(config: MockConfig, showFeedback: Boolean, unchanged: Boolean) {
        lastSavedConfig = config
        if (unchanged) {
            markSaved()
            syncPlayback(config)
        }
        if (config.enabled && config.workMode == WorkMode.LSPOSED) {
            RecentLocationStore.record(this, config)
            renderRecents()
        }
        updateModeBadge()
        schedulePreview()
        applyWorkModeRuntime(config, showFeedback)
    }

    private fun ensureNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun startStandaloneServiceSafely(showFeedback: Boolean, successMsg: String): Boolean {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            pendingStandaloneStart = true
            return false
        }
        return try {
            ensureNotificationPermissionIfNeeded()
            StandaloneLocationService.start(this)
            pendingStandaloneStart = false
            uiHandler.postDelayed({ if (!isFinishing && !isDestroyed) refreshStatusBadge() }, 300L)
            if (showFeedback) {
                companion.setState(StatusCompanion.State.SUCCESS, getString(R.string.standalone_started), autoRevertMs = 2800L)
                Snackbar.make(binding.root, successMsg, Snackbar.LENGTH_LONG).show()
            }
            true
        } catch (t: Throwable) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && t is ForegroundServiceStartNotAllowedException) {
                pendingStandaloneStart = true
            } else {
                Snackbar.make(binding.root, getString(R.string.standalone_failed), Snackbar.LENGTH_LONG).show()
            }
            false
        }
    }

    private fun applyWorkModeRuntime(config: MockConfig, showFeedback: Boolean) {
        if (config.workMode == WorkMode.LSPOSED || !config.enabled) {
            pendingStandaloneStart = false
            StandaloneLocationService.stop(this)
            refreshStatusBadge()
            if (showFeedback) {
                companion.setState(StatusCompanion.State.SUCCESS, getString(R.string.changes_applied), autoRevertMs = 2800L)
                Snackbar.make(binding.root, R.string.msg_save_success, Snackbar.LENGTH_LONG).show()
            }
            return
        }

        if (RootShellHelper.hasMockLocationPermission(this)) {
            startStandaloneServiceSafely(showFeedback, getString(R.string.standalone_pushing))
            return
        }

        // 无权限时先在后台尝试 Root 自动授权
        bgExecutor.execute {
            val granted = RootShellHelper.grantMockLocationViaRoot(packageName) ||
                RootShellHelper.hasMockLocationPermission(this)
            deliveries.post {
                if (isFinishing || isDestroyed) return@post
                val latest = AppConfigStore.load(this)
                if (latest.configVersion != config.configVersion || latest.workMode != WorkMode.STANDALONE || !latest.enabled) {
                    refreshStatusBadge()
                    return@post
                }
                if (granted) {
                    startStandaloneServiceSafely(showFeedback, getString(R.string.root_granted))
                } else {
                    refreshStatusBadge()
                    showMockPermissionGuideSnackbar()
                }
            }
        }
    }

    private fun showMockPermissionGuideSnackbar() {
        Snackbar.make(
            binding.root,
            getString(R.string.mock_guide),
            Snackbar.LENGTH_LONG
        ).setAction(getString(R.string.open_settings)) {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
            } catch (_: Throwable) {
            }
        }.show()
    }

    override fun onResume() {
        super.onResume()
        if (ConsentDialog.isAccepted(this)) ShortcutHelper.refresh(this)
        if (!hasUnsavedChanges && lastSavedConfig.configVersion != AppConfigStore.load(this).configVersion) {
            loadSavedConfig()
        }
        val wasEnabled = lastSavedConfig.enabled
        lastSavedConfig = AppConfigStore.load(this)
        reconcileExpiry()
        val saved = lastSavedConfig
        renderRecents()
        if (!hasUnsavedChanges || (wasEnabled && !saved.enabled)) {
            if (binding.switchEnableMock.isChecked != saved.enabled) {
                isProgrammaticUpdate = true
                binding.switchEnableMock.isChecked = saved.enabled
                isProgrammaticUpdate = false
                updateModeBadge()
            }
        }
        if (pendingStandaloneStart && saved.workMode == WorkMode.STANDALONE && saved.enabled) {
            if (RootShellHelper.hasMockLocationPermission(this)) {
                startStandaloneServiceSafely(showFeedback = true, getString(R.string.standalone_resumed))
            } else {
                pendingStandaloneStart = false
            }
        } else if (saved.workMode == WorkMode.STANDALONE && saved.enabled && !StandaloneLocationService.isRunning) {
            Snackbar.make(
                binding.root,
                getString(R.string.service_idle),
                Snackbar.LENGTH_LONG
            ).setAction(getString(R.string.start_now)) {
                applyWorkModeRuntime(saved, showFeedback = true)
            }.show()
        }
        refreshStatusBadge()
        resumed = true
        RuntimeChanges.add(changed)
        changed()
    }

    override fun onPause() {
        resumed = false
        RuntimeChanges.remove(changed)
        uiHandler.removeCallbacks(routeTicker)
        super.onPause()
    }

    override fun onDestroy() {
        RuntimeChanges.remove(changed)
        deliveries.close()
        pendingPackageParseRunnable = null
        try {
            unregisterReceiver(standaloneStateReceiver)
        } catch (_: Throwable) {
        }
        bgExecutor.shutdownNow()
        companion.onDestroy()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_TILE_START_REQUEST = "extra_tile_start_request"
        private const val STATE_NAV_ID = "state_nav_id"
        private const val STATE_UNSAVED = "state_unsaved"
        private const val STATE_WORK_MODE = "state_work_mode"
        private const val STATE_ENABLED = "state_enabled"
        private const val STATE_CRS = "state_crs"
        private const val STATE_LAT = "state_lat"
        private const val STATE_LNG = "state_lng"
        private const val STATE_ROUTE_ENABLED = "state_route_enabled"
        private const val STATE_RS_LAT = "state_rs_lat"
        private const val STATE_RS_LNG = "state_rs_lng"
        private const val STATE_RE_LAT = "state_re_lat"
        private const val STATE_RE_LNG = "state_re_lng"
        private const val STATE_ROUTE_SPEED = "state_route_speed"
        private const val STATE_ROUTE_LOOP = "state_route_loop"
        private const val STATE_GLOBAL = "state_global"
        private const val STATE_PKGS = "state_pkgs"
        private const val STATE_ACC_MIN = "state_acc_min"
        private const val STATE_ACC_MAX = "state_acc_max"
        private const val STATE_ALTITUDE = "state_altitude"
        private const val STATE_INTERVAL = "state_interval"
        private const val STATE_JITTER = "state_jitter"
        private const val STATE_BLOCK_WIFI = "state_block_wifi"
        private const val STATE_BLOCK_CELL = "state_block_cell"
        private const val STATE_STRIP_MOCK = "state_strip_mock"
        private const val STATE_STOP_OPTION = "state_stop_option"
        private const val STATE_STOP_CUSTOM = "state_stop_custom"
        private const val STATE_STOP_AFTER_ROUTE = "state_stop_after_route"
        private const val STATE_STRATEGY_OPT = "state_strategy_opt"
        private const val STATE_RADIUS_OPT = "state_radius_opt"
    }
}
