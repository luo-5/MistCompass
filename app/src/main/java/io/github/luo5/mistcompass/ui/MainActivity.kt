// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.ConfigManager.CoordSystem
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import io.github.luo5.mistcompass.config.FavoriteLocationStore
import io.github.luo5.mistcompass.config.RestrictedPackages
import io.github.luo5.mistcompass.databinding.ActivityMainBinding
import io.github.luo5.mistcompass.service.StandaloneLocationService
import io.github.luo5.mistcompass.util.CoordinateConverter
import io.github.luo5.mistcompass.util.LatLng
import io.github.luo5.mistcompass.util.RootShellHelper
import io.github.luo5.mistcompass.util.RouteLoopMode
import com.google.android.material.chip.Chip
import com.google.android.material.snackbar.Snackbar
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var companion: StatusCompanion

    private var currentRouteStartTimeMs: Long = 0L
    private val selectedPackages = LinkedHashSet<String>()
    private var hasUnsavedChanges: Boolean = false
    private var isProgrammaticUpdate: Boolean = false
    private val bgExecutor = Executors.newSingleThreadExecutor()

    private val standaloneStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != StandaloneLocationService.ACTION_STATE_CHANGED) return
            if (isFinishing || isDestroyed) return
            val running = intent.getBooleanExtra(
                StandaloneLocationService.EXTRA_RUNNING,
                StandaloneLocationService.isRunning
            )
            val enabled = intent.getBooleanExtra(
                StandaloneLocationService.EXTRA_ENABLED,
                binding.switchEnableMock.isChecked
            )
            val permFailed = intent.getBooleanExtra(
                StandaloneLocationService.EXTRA_PERMISSION_FAILED,
                false
            )
            if (binding.switchEnableMock.isChecked != enabled) {
                val wasUnsaved = hasUnsavedChanges
                isProgrammaticUpdate = true
                binding.switchEnableMock.isChecked = enabled
                isProgrammaticUpdate = false
                if (!wasUnsaved) {
                    markSaved()
                }
            }
            updateModeBadge()
            refreshStatusBadge()
            if (permFailed) {
                companion.setState(StatusCompanion.State.IDLE, "模拟位置权限未生效", autoRevertMs = 3000L)
                showMockPermissionGuideSnackbar()
            } else if (!running && !enabled) {
                companion.setState(StatusCompanion.State.IDLE, "独立模式已停止", autoRevertMs = 2400L)
            }
        }
    }

    private val uiHandler = Handler(Looper.getMainLooper())
    private val routeTicker = object : Runnable {
        override fun run() {
            if (binding.tabViewRoute.visibility == View.VISIBLE && binding.switchEnableRoute.isChecked) {
                updateRoutePreview()
            }
            uiHandler.postDelayed(this, 1000L)
        }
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
                    setCoordSystem(pickedCrs)
                }
                binding.etLatitude.setText(String.format(Locale.US, "%.6f", lat))
                binding.etLongitude.setText(String.format(Locale.US, "%.6f", lng))
            }
        }

        markUnsaved()
        companion.setState(StatusCompanion.State.CODING, "已带回新位置", autoRevertMs = 2500L)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        initCompanion()
        setupBottomNavigation()
        setupHeader()
        setupLocationTab()
        setupRouteTab()
        setupAppsTab()
        setupSaveButton()

        loadSavedConfig()
        ContextCompat.registerReceiver(
            this,
            standaloneStateReceiver,
            IntentFilter(StandaloneLocationService.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        companion.setState(StatusCompanion.State.HAPPY, showBubble = false, autoRevertMs = 2500L)
        ConsentDialog.showIfNeeded(this)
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
            }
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

        val prefsOk = ConfigManager.AppConfigStore.isWorldReadableAvailable(this)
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
        binding.tvWorkModeHint.setText(
            if (isStandalone) R.string.hint_mode_standalone else R.string.hint_mode_lsposed
        )
        binding.tvStandaloneAppsNotice.visibility = if (isStandalone) View.VISIBLE else View.GONE
        refreshStatusBadge()
        updateScopeBadge()
    }

    private fun setupLocationTab() {
        binding.switchEnableMock.setOnCheckedChangeListener { _, isChecked ->
            if (!isProgrammaticUpdate) {
                markUnsaved()
                updateModeBadge()
                if (isChecked) {
                    companion.setState(StatusCompanion.State.HAPPY, "位置模拟已开启", autoRevertMs = 2500L)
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
                Snackbar.make(binding.root, "已复制坐标", Snackbar.LENGTH_SHORT).show()
            }
        }

        binding.btnAddFavorite.setOnClickListener {
            val (lat, lng) = getCurrentInputs()
            if (CoordinateConverter.isValidCoordinate(lat, lng)) {
                FavoritesDialog.promptAddFavorite(this, lat, lng, getSelectedCoordSystem()) {
                    renderFavoriteChips()
                    companion.setState(StatusCompanion.State.SUCCESS, "已收藏地点", autoRevertMs = 2500L)
                }
            } else {
                Snackbar.make(binding.root, R.string.msg_invalid_coords, Snackbar.LENGTH_SHORT).show()
            }
        }

        binding.btnManageFavorites.setOnClickListener {
            val (lat, lng) = getCurrentInputs()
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

    private fun setupRouteTab() {
        binding.switchEnableRoute.setOnCheckedChangeListener { _, _ ->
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
                onApply = { fav -> applyFavoriteAsStart(fav) }
            )
        }

        binding.btnSwapEndpoints.setOnClickListener {
            val sLat = binding.etRouteStartLat.text?.toString().orEmpty()
            val sLng = binding.etRouteStartLng.text?.toString().orEmpty()
            val eLat = binding.etRouteEndLat.text?.toString().orEmpty()
            val eLng = binding.etRouteEndLng.text?.toString().orEmpty()

            isProgrammaticUpdate = true
            binding.etRouteStartLat.setText(eLat)
            binding.etRouteStartLng.setText(eLng)
            binding.etRouteEndLat.setText(sLat)
            binding.etRouteEndLng.setText(sLng)
            isProgrammaticUpdate = false

            markUnsaved()
            updateRoutePreview()
            Snackbar.make(binding.root, "已交换起点和终点", Snackbar.LENGTH_SHORT).show()
        }

        binding.btnRouteEndUseCurrent.setOnClickListener {
            val (lat, lng) = getCurrentInputs()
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
                onApply = { fav -> applyFavoriteAsEnd(fav) }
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

        binding.chipSpeedWalk.setOnClickListener { binding.sliderRouteSpeed.value = 1.4f }
        binding.chipSpeedJog.setOnClickListener { binding.sliderRouteSpeed.value = 2.8f }
        binding.chipSpeedBike.setOnClickListener { binding.sliderRouteSpeed.value = 4.5f }
        binding.chipSpeedDrive.setOnClickListener { binding.sliderRouteSpeed.value = 12.0f }

        binding.btnModePingPong.setOnClickListener { markUnsaved() }
        binding.btnModeOnce.setOnClickListener { markUnsaved() }
        binding.btnModeLoop.setOnClickListener { markUnsaved() }

        binding.btnResetRouteTimer.setOnClickListener {
            currentRouteStartTimeMs = System.currentTimeMillis()
            saveConfiguration(showFeedback = false)
            companion.setState(StatusCompanion.State.SUCCESS, "已回到起点", autoRevertMs = 2500L)
            Snackbar.make(binding.root, R.string.msg_route_reset, Snackbar.LENGTH_SHORT).show()
            updateRoutePreview()
        }
    }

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
            companion.setState(StatusCompanion.State.CODING, "正在读取应用列表...", autoRevertMs = 2500L)
            AppPickerDialog.show(
                activity = this,
                initialSelection = selectedPackages
            ) { newSelection ->
                selectedPackages.clear()
                selectedPackages.addAll(newSelection)
                syncPackagesToEditText()
                renderSelectedAppChips()
                updateScopeBadge()
                markUnsaved()
                companion.setState(StatusCompanion.State.SUCCESS, "应用范围已更新", autoRevertMs = 2500L)
            }
        }

        binding.tvToggleManualPackages.setOnClickListener {
            val visible = binding.tilTargetPackages.visibility == View.VISIBLE
            binding.tilTargetPackages.visibility = if (visible) View.GONE else View.VISIBLE
            binding.tvToggleManualPackages.text = if (visible) "▸ 手动输入包名" else "▾ 收起包名输入"
        }

        binding.etTargetPackages.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!isProgrammaticUpdate) {
                    val parsed = parsePackageText(s?.toString().orEmpty())
                    selectedPackages.clear()
                    selectedPackages.addAll(parsed)
                    renderSelectedAppChips()
                    updateScopeBadge()
                    markUnsaved()
                }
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
        hasUnsavedChanges = true
        binding.btnSaveConfig.setBackgroundResource(R.drawable.bg_btn_unsaved_gradient)
        binding.btnSaveConfig.text = "有改动 · 点击保存"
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
            binding.tvCurrentModeBadge.text = "已关闭"
            binding.tvCurrentModeBadge.setBackgroundResource(R.drawable.bg_glass_pill)
            binding.tvCurrentModeBadge.setTextColor(ContextCompat.getColor(this, R.color.text_muted))
        } else if (route) {
            binding.tvCurrentModeBadge.text = "轨迹仿真中"
            binding.tvCurrentModeBadge.setBackgroundResource(R.drawable.bg_glass_pill_sakura)
            binding.tvCurrentModeBadge.setTextColor(ContextCompat.getColor(this, R.color.sakura_deep))
        } else {
            binding.tvCurrentModeBadge.text = "定点模式"
            binding.tvCurrentModeBadge.setBackgroundResource(R.drawable.bg_glass_pill)
            binding.tvCurrentModeBadge.setTextColor(ContextCompat.getColor(this, R.color.sky_deep))
        }
    }

    private fun updateScopeBadge() {
        if (getSelectedWorkMode() == WorkMode.STANDALONE) {
            binding.tvScopeBadge.text = "独立全局调试"
            binding.tvScopeBadge.setBackgroundResource(R.drawable.bg_glass_pill)
            binding.tvScopeBadge.setTextColor(ContextCompat.getColor(this, R.color.sky_dark))
            return
        }
        if (binding.switchGlobalMode.isChecked) {
            binding.tvScopeBadge.text = "全部应用"
            binding.tvScopeBadge.setBackgroundResource(R.drawable.bg_glass_pill)
            binding.tvScopeBadge.setTextColor(ContextCompat.getColor(this, R.color.sky_dark))
        } else {
            val count = selectedPackages.size
            binding.tvScopeBadge.text = "已选 $count 个应用"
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
            setCoordSystem(fav.coordSystem)
        }
        binding.etLatitude.setText(String.format(Locale.US, "%.6f", fav.lat))
        binding.etLongitude.setText(String.format(Locale.US, "%.6f", fav.lng))
        markUnsaved()
        updateWgsPreview()
        companion.setState(StatusCompanion.State.SUCCESS, "已填入：${fav.name}", autoRevertMs = 2500L)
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
        isProgrammaticUpdate = true
        binding.etTargetPackages.setText(selectedPackages.joinToString(", "))
        isProgrammaticUpdate = false
    }

    private fun parsePackageText(raw: String): Set<String> {
        return raw.split(',', '\n', ' ', ';')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toSet()
    }

    private fun handleCoordSystemChange(target: CoordSystem) {
        val current = getSelectedCoordSystem()
        if (current == target) return

        val (lat, lng) = getCurrentInputs()
        if (CoordinateConverter.isValidCoordinate(lat, lng)) {
            val converted = if (target == CoordSystem.WGS84) {
                CoordinateConverter.gcj02ToWgs84(lat, lng)
            } else {
                CoordinateConverter.wgs84ToGcj02(lat, lng)
            }
            isProgrammaticUpdate = true
            binding.etLatitude.setText(String.format(Locale.US, "%.6f", converted.lat))
            binding.etLongitude.setText(String.format(Locale.US, "%.6f", converted.lng))
            isProgrammaticUpdate = false
        }
        setCoordSystem(target)
        markUnsaved()
        updateWgsPreview()
    }

    private fun getSelectedCoordSystem(): CoordSystem {
        return if (binding.toggleCoordSystem.checkedButtonId == R.id.btnCoordWgs84) {
            CoordSystem.WGS84
        } else {
            CoordSystem.GCJ02
        }
    }

    private fun setCoordSystem(crs: CoordSystem) {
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

    private fun updateRoutePreview() {
        val sLat = binding.etRouteStartLat.text?.toString()?.toDoubleOrNull() ?: Double.NaN
        val sLng = binding.etRouteStartLng.text?.toString()?.toDoubleOrNull() ?: Double.NaN
        val eLat = binding.etRouteEndLat.text?.toString()?.toDoubleOrNull() ?: Double.NaN
        val eLng = binding.etRouteEndLng.text?.toString()?.toDoubleOrNull() ?: Double.NaN

        if (!CoordinateConverter.isValidCoordinate(sLat, sLng) ||
            !CoordinateConverter.isValidCoordinate(eLat, eLng)
        ) {
            binding.progressRoute.progress = 0
            binding.tvRouteProgressPercent.text = "进度 0%"
            binding.tvRouteDistanceEta.text = "-- km / --"
            binding.tvRouteBearingSpeed.text = "--° / -- km/h"
            binding.tvRouteCurrentCoord.text = "当前位置: --, --"
            return
        }

        val crs = getSelectedCoordSystem()
        val sWgs = if (crs == CoordSystem.WGS84) LatLng(sLat, sLng) else CoordinateConverter.gcj02ToWgs84(sLat, sLng)
        val eWgs = if (crs == CoordSystem.WGS84) LatLng(eLat, eLng) else CoordinateConverter.gcj02ToWgs84(eLat, eLng)

        val speedMs = binding.sliderRouteSpeed.value
        val loopMode = getSelectedRouteLoopMode()
        val nowMs = System.currentTimeMillis()
        val elapsedSec = if (currentRouteStartTimeMs > 0 && nowMs >= currentRouteStartTimeMs) {
            (nowMs - currentRouteStartTimeMs) / 1000.0
        } else 0.0

        val totalDistM = CoordinateConverter.haversineDistanceMeters(sWgs.lat, sWgs.lng, eWgs.lat, eWgs.lng)
        val totalSec = if (speedMs > 0) totalDistM / speedMs.toDouble() else 0.0

        val routeResult = CoordinateConverter.interpolateRoutePosition(
            startLat = sWgs.lat,
            startLng = sWgs.lng,
            endLat = eWgs.lat,
            endLng = eWgs.lng,
            speedMps = speedMs,
            elapsedSeconds = elapsedSec,
            loopMode = loopMode
        )

        val progressPercent = (routeResult.progressFraction * 100.0).coerceIn(0.0, 100.0)
        binding.progressRoute.progress = progressPercent.toInt()
        binding.tvRouteProgressPercent.text = String.format(Locale.ROOT, "进度 %.0f%%", progressPercent)

        val remSec = (totalSec - (elapsedSec % (if (totalSec > 0) totalSec else 1.0))).coerceAtLeast(0.0).toInt()
        val etaStr = String.format(Locale.ROOT, "%02d:%02d", remSec / 60, remSec % 60)
        binding.tvRouteDistanceEta.text = String.format(Locale.ROOT, "%.2f km / %s", totalDistM / 1000.0, etaStr)

        val cardinal = getCardinalDirection(routeResult.bearingDegrees)
        binding.tvRouteBearingSpeed.text = String.format(
            Locale.ROOT,
            "%.0f° %s / %.1f km/h",
            routeResult.bearingDegrees,
            cardinal,
            routeResult.speedMps * 3.6f
        )

        binding.tvRouteCurrentCoord.text = String.format(
            Locale.US,
            "当前位置: %.6f, %.6f",
            routeResult.lat,
            routeResult.lng
        )
    }

    private fun getCardinalDirection(bearing: Float): String {
        val b = ((bearing % 360) + 360) % 360
        return when {
            b >= 337.5 || b < 22.5 -> "正北"
            b < 67.5 -> "东北"
            b < 112.5 -> "正东"
            b < 157.5 -> "东南"
            b < 202.5 -> "正南"
            b < 247.5 -> "西南"
            b < 292.5 -> "正西"
            else -> "西北"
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
        val parsed = CoordinateConverter.parseLatLngText(text)
        if (parsed == null) {
            Snackbar.make(binding.root, R.string.msg_clipboard_empty, Snackbar.LENGTH_SHORT).show()
            return
        }
        binding.etLatitude.setText(String.format(Locale.US, "%.6f", parsed.lat))
        binding.etLongitude.setText(String.format(Locale.US, "%.6f", parsed.lng))
        markUnsaved()
        updateWgsPreview()
        Snackbar.make(binding.root, R.string.msg_clipboard_parsed, Snackbar.LENGTH_SHORT).show()
    }

    private fun loadSavedConfig() {
        val cfg = ConfigManager.AppConfigStore.load(this)
        isProgrammaticUpdate = true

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
        binding.etJitterMeters.setText(String.format(Locale.US, "%.2f", cfg.jitterMeters))

        binding.switchEnableRoute.isChecked = cfg.routeEnabled
        binding.etRouteStartLat.setText(String.format(Locale.US, "%.6f", cfg.routeStartInputLat))
        binding.etRouteStartLng.setText(String.format(Locale.US, "%.6f", cfg.routeStartInputLng))
        binding.etRouteEndLat.setText(String.format(Locale.US, "%.6f", cfg.routeEndInputLat))
        binding.etRouteEndLng.setText(String.format(Locale.US, "%.6f", cfg.routeEndInputLng))

        val speed = cfg.routeSpeedMps.coerceIn(0.5f, 30.0f)
        binding.sliderRouteSpeed.value = speed
        binding.tvSpeedDisplay.text = String.format(Locale.ROOT, "%.1f m/s (%.1f km/h)", speed, speed * 3.6f)

        binding.toggleRouteMode.check(
            when (cfg.routeLoopMode) {
                RouteLoopMode.ONCE -> R.id.btnModeOnce
                RouteLoopMode.LOOP -> R.id.btnModeLoop
                RouteLoopMode.PING_PONG -> R.id.btnModePingPong
            }
        )
        currentRouteStartTimeMs = cfg.routeStartTimeMs

        isProgrammaticUpdate = false
        markSaved()
        updateModeBadge()
        updateWgsPreview()
        updateRoutePreview()
    }

    private fun saveConfiguration(showFeedback: Boolean) {
        val (lat, lng) = getCurrentInputs()
        if (!CoordinateConverter.isValidCoordinate(lat, lng)) {
            Snackbar.make(binding.root, R.string.msg_invalid_coords, Snackbar.LENGTH_LONG).show()
            return
        }

        val workMode = getSelectedWorkMode()
        val global = binding.switchGlobalMode.isChecked
        val (allowedPkgs, blockedPkgs) = RestrictedPackages.filterAllowed(selectedPackages)
        if (blockedPkgs.isNotEmpty()) {
            selectedPackages.clear()
            selectedPackages.addAll(allowedPkgs)
            syncPackagesToEditText()
            renderSelectedAppChips()
            updateScopeBadge()
            Snackbar.make(
                binding.root,
                "已自动排除受合规保护限制的应用（${blockedPkgs.size} 个）",
                Snackbar.LENGTH_LONG
            ).show()
        }
        val pkgs = if (workMode == WorkMode.STANDALONE || global) {
            allowedPkgs
        } else {
            if (allowedPkgs.isEmpty()) {
                Snackbar.make(binding.root, R.string.msg_invalid_packages, Snackbar.LENGTH_LONG).show()
                return
            }
            allowedPkgs
        }

        val sLat = binding.etRouteStartLat.text?.toString()?.toDoubleOrNull() ?: lat
        val sLng = binding.etRouteStartLng.text?.toString()?.toDoubleOrNull() ?: lng
        val eLat = binding.etRouteEndLat.text?.toString()?.toDoubleOrNull() ?: lat
        val eLng = binding.etRouteEndLng.text?.toString()?.toDoubleOrNull() ?: lng

        val routeEnabled = binding.switchEnableRoute.isChecked
        if (routeEnabled && (!CoordinateConverter.isValidCoordinate(sLat, sLng) || !CoordinateConverter.isValidCoordinate(eLat, eLng))) {
            Snackbar.make(binding.root, R.string.msg_invalid_route_coords, Snackbar.LENGTH_LONG).show()
            return
        }

        val accMin = binding.etAccuracyMin.text?.toString()?.toFloatOrNull() ?: 5.0f
        val accMax = binding.etAccuracyMax.text?.toString()?.toFloatOrNull() ?: 15.0f
        val jitter = binding.etJitterMeters.text?.toString()?.toDoubleOrNull() ?: 2.5
        val speed = binding.sliderRouteSpeed.value

        if (currentRouteStartTimeMs <= 0L && routeEnabled) {
            currentRouteStartTimeMs = System.currentTimeMillis()
        }

        val config = MockConfig(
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
            jitterMeters = jitter.coerceAtLeast(0.0),
            routeEnabled = routeEnabled,
            routeStartInputLat = sLat,
            routeStartInputLng = sLng,
            routeEndInputLat = eLat,
            routeEndInputLng = eLng,
            routeSpeedMps = speed,
            routeLoopMode = getSelectedRouteLoopMode(),
            routeStartTimeMs = currentRouteStartTimeMs
        )

        val ok = ConfigManager.AppConfigStore.save(this, config)
        if (ok) {
            markSaved()
            updateModeBadge()
            applyWorkModeRuntime(config, showFeedback)
        } else {
            Snackbar.make(
                binding.root,
                if (workMode == WorkMode.LSPOSED) {
                    "LSPosed 模块未激活：请先在 LSPosed 启用本模块，或切回「独立模式」直接运行"
                } else {
                    getString(R.string.msg_save_fail)
                },
                Snackbar.LENGTH_LONG
            ).show()
        }
    }

    private fun applyWorkModeRuntime(config: MockConfig, showFeedback: Boolean) {
        if (config.workMode == WorkMode.LSPOSED || !config.enabled) {
            StandaloneLocationService.stop(this)
            refreshStatusBadge()
            if (showFeedback) {
                companion.setState(StatusCompanion.State.SUCCESS, "已保存生效", autoRevertMs = 2800L)
                Snackbar.make(binding.root, R.string.msg_save_success, Snackbar.LENGTH_LONG).show()
            }
            return
        }

        if (RootShellHelper.hasMockLocationPermission(this)) {
            StandaloneLocationService.start(this)
            uiHandler.postDelayed({ refreshStatusBadge() }, 300L)
            if (showFeedback) {
                companion.setState(StatusCompanion.State.SUCCESS, "独立模式已启动", autoRevertMs = 2800L)
                Snackbar.make(binding.root, "独立模式已启动，正在推送测试位置", Snackbar.LENGTH_LONG).show()
            }
            return
        }

        // 无权限时先在后台尝试 Root 自动授权
        bgExecutor.execute {
            val granted = RootShellHelper.grantMockLocationViaRoot(packageName) ||
                RootShellHelper.hasMockLocationPermission(this)
            uiHandler.post {
                if (isFinishing || isDestroyed) return@post
                if (granted) {
                    StandaloneLocationService.start(this)
                    uiHandler.postDelayed({ refreshStatusBadge() }, 300L)
                    if (showFeedback) {
                        companion.setState(StatusCompanion.State.SUCCESS, "Root 授权成功", autoRevertMs = 2800L)
                        Snackbar.make(binding.root, "已通过 Root 自动授权并启动独立模式", Snackbar.LENGTH_LONG).show()
                    }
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
            "未获取模拟位置授权：请在「开发者选项 → 选择模拟位置信息应用」中选择晨雾罗盘",
            Snackbar.LENGTH_LONG
        ).setAction("去设置") {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
            } catch (_: Throwable) {
            }
        }.show()
    }

    override fun onResume() {
        super.onResume()
        if (!hasUnsavedChanges) {
            val savedEnabled = ConfigManager.AppConfigStore.load(this).enabled
            if (binding.switchEnableMock.isChecked != savedEnabled) {
                isProgrammaticUpdate = true
                binding.switchEnableMock.isChecked = savedEnabled
                isProgrammaticUpdate = false
                updateModeBadge()
            }
        }
        refreshStatusBadge()
        uiHandler.post(routeTicker)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(routeTicker)
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(standaloneStateReceiver)
        } catch (_: Throwable) {
        }
        bgExecutor.shutdownNow()
        companion.onDestroy()
        super.onDestroy()
    }
}
