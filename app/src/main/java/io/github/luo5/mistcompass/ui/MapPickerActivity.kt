// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import io.github.luo5.mistcompass.BuildConfig
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.ConfigManager.CoordSystem
import io.github.luo5.mistcompass.databinding.ActivityMapPickerBinding
import io.github.luo5.mistcompass.util.CoordinateConverter
import io.github.luo5.mistcompass.util.MapTileValidator
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import org.json.JSONObject
import java.util.Locale

class MapPickerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMapPickerBinding

    private var requestedCoordSystem: CoordSystem = CoordSystem.GCJ02
    private var targetField: String = TARGET_MAIN

    @Volatile
    private var currentGcjLat: Double = ConfigManager.DEFAULT_INPUT_LAT

    @Volatile
    private var currentGcjLng: Double = ConfigManager.DEFAULT_INPUT_LNG

    @Volatile
    private var currentWgsLat: Double =
        CoordinateConverter.gcj02ToWgs84(ConfigManager.DEFAULT_INPUT_LAT, ConfigManager.DEFAULT_INPUT_LNG).lat

    @Volatile
    private var currentWgsLng: Double =
        CoordinateConverter.gcj02ToWgs84(ConfigManager.DEFAULT_INPUT_LAT, ConfigManager.DEFAULT_INPUT_LNG).lng

    private var counterpartLat: Double = Double.NaN
    private var counterpartLng: Double = Double.NaN
    private var counterpartCrs: String = "GCJ02"
    private var counterpartIsStart: Boolean = false

    private var pageReady: Boolean = false
    private var currentTileLayer: String = "osm"

    override fun onCreate(savedInstanceState: Bundle?) {
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
        super.onCreate(savedInstanceState)
        binding = ActivityMapPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnMapBack.setOnClickListener {
            finish()
        }

        targetField = intent.getStringExtra(EXTRA_TARGET_FIELD)?.takeIf { it.isNotBlank() } ?: TARGET_MAIN
        val rawCrs = intent.getStringExtra(EXTRA_COORD_SYSTEM) ?: CoordSystem.GCJ02.name
        requestedCoordSystem = try {
            CoordSystem.valueOf(rawCrs)
        } catch (_: Throwable) {
            CoordSystem.GCJ02
        }

        val initLat = intent.getDoubleExtra(EXTRA_INITIAL_LAT, ConfigManager.DEFAULT_INPUT_LAT)
            .takeIf { CoordinateConverter.isValidCoordinate(it, 0.0) } ?: ConfigManager.DEFAULT_INPUT_LAT
        val initLng = intent.getDoubleExtra(EXTRA_INITIAL_LNG, ConfigManager.DEFAULT_INPUT_LNG)
            .takeIf { CoordinateConverter.isValidCoordinate(0.0, it) } ?: ConfigManager.DEFAULT_INPUT_LNG

        counterpartLat = intent.getDoubleExtra(EXTRA_COUNTERPART_LAT, Double.NaN)
        counterpartLng = intent.getDoubleExtra(EXTRA_COUNTERPART_LNG, Double.NaN)
        counterpartCrs = intent.getStringExtra(EXTRA_COUNTERPART_CRS) ?: CoordSystem.GCJ02.name
        counterpartIsStart = (targetField == TARGET_ROUTE_END)

        updateTrackedCoords(initLat, initLng, requestedCoordSystem.name)
        renderCoordTexts()

        setupWebView(initLat, initLng)
        setupControls()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView(initLat: Double, initLng: Double) {
        binding.webViewMap.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            useWideViewPort = true
            loadWithOverviewMode = true
            userAgentString = "MistCompass/${BuildConfig.VERSION_NAME} (+https://github.com/luo-5/MistCompass)"
        }
        binding.webViewMap.addJavascriptInterface(MapJsBridge(), "AndroidBridge")
        binding.webViewMap.webChromeClient = WebChromeClient()
        binding.webViewMap.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                pageReady = true
                val prefs = getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE)
                val savedCustomUrl = prefs.getString(KEY_CUSTOM_TILE_URL, "").orEmpty()
                val savedCustomCrs = prefs.getString(KEY_CUSTOM_TILE_CRS, CoordSystem.WGS84.name)
                    ?: CoordSystem.WGS84.name
                if (savedCustomUrl.isNotBlank()) {
                    val customJs = "window.setCustomTileTemplate(${JSONObject.quote(savedCustomUrl)}, ${JSONObject.quote(savedCustomCrs)});"
                    binding.webViewMap.evaluateJavascript(customJs, null)
                }

                val script = String.format(
                    Locale.US,
                    "window.setCenterFromAndroid(%.8f, %.8f, '%s');",
                    initLat,
                    initLng,
                    requestedCoordSystem.name
                )
                binding.webViewMap.evaluateJavascript(script, null)

                if (CoordinateConverter.isValidCoordinate(counterpartLat, counterpartLng)) {
                    val cpScript = String.format(
                        Locale.US,
                        "window.setRouteCounterpart(%.8f, %.8f, '%s', %b);",
                        counterpartLat,
                        counterpartLng,
                        counterpartCrs,
                        counterpartIsStart
                    )
                    binding.webViewMap.evaluateJavascript(cpScript, null)
                }
            }
        }
        binding.webViewMap.loadUrl("file:///android_asset/map_picker.html")
    }

    private fun setupControls() {
        binding.btnTileOsm.setOnClickListener {
            currentTileLayer = "osm"
            if (pageReady) {
                binding.webViewMap.evaluateJavascript("window.setTileLayer('osm');", null)
            }
        }
        binding.btnTileCustom.setOnClickListener {
            val prefs = getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE)
            val savedUrl = prefs.getString(KEY_CUSTOM_TILE_URL, "").orEmpty()
            if (savedUrl.isBlank() || currentTileLayer == "custom") {
                showCustomTileDialog()
            } else {
                currentTileLayer = "custom"
                if (pageReady) {
                    binding.webViewMap.evaluateJavascript("window.setTileLayer('custom');", null)
                }
            }
        }
        binding.btnTileCustom.setOnLongClickListener {
            showCustomTileDialog()
            true
        }

        binding.btnJumpInput.setOnClickListener {
            showJumpDialog()
        }

        binding.btnMapCopyCoords.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = String.format(
                Locale.US,
                "%.6f, %.6f",
                if (requestedCoordSystem == CoordSystem.WGS84) currentWgsLat else currentGcjLat,
                if (requestedCoordSystem == CoordSystem.WGS84) currentWgsLng else currentGcjLng
            )
            cm.setPrimaryClip(ClipData.newPlainText("coords", text))
            Snackbar.make(binding.root, "已复制当前坐标到剪贴板", Snackbar.LENGTH_SHORT).show()
        }

        binding.btnConfirmMapPick.setOnClickListener {
            val outLat: Double
            val outLng: Double
            if (requestedCoordSystem == CoordSystem.WGS84) {
                outLat = currentWgsLat
                outLng = currentWgsLng
            } else {
                outLat = currentGcjLat
                outLng = currentGcjLng
            }
            val result = Intent().apply {
                putExtra(EXTRA_PICKED_LAT, outLat)
                putExtra(EXTRA_PICKED_LNG, outLng)
                putExtra(EXTRA_PICKED_COORD_SYSTEM, requestedCoordSystem.name)
                putExtra(EXTRA_TARGET_FIELD, targetField)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    private fun showCustomTileDialog() {
        val prefs = getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE)
        val savedUrl = prefs.getString(KEY_CUSTOM_TILE_URL, "").orEmpty()
        val savedCrs = prefs.getString(KEY_CUSTOM_TILE_CRS, CoordSystem.WGS84.name)
            ?: CoordSystem.WGS84.name

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 28, 48, 12)
        }
        val hintLabel = TextView(this).apply {
            text = "请输入合法授权的 HTTPS 瓦片模板 URL，须包含 {z}、{x}、{y}（可选 {s}）："
            textSize = 12f
        }
        val input = EditText(this).apply {
            hint = "https://example.com/tiles/{z}/{x}/{y}.png"
            setText(savedUrl)
            setSingleLine(true)
        }
        val crsGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            setPadding(0, 16, 0, 0)
        }
        val rbWgs = RadioButton(this).apply {
            text = "WGS-84"
            id = android.view.View.generateViewId()
        }
        val rbGcj = RadioButton(this).apply {
            text = "GCJ-02"
            id = android.view.View.generateViewId()
        }
        crsGroup.addView(rbWgs)
        crsGroup.addView(rbGcj)
        crsGroup.check(if (savedCrs == CoordSystem.GCJ02.name) rbGcj.id else rbWgs.id)

        container.addView(hintLabel)
        container.addView(input)
        container.addView(crsGroup)

        MaterialAlertDialogBuilder(this)
            .setTitle("自定义瓦片 URL 模板")
            .setView(container)
            .setCancelable(false)
            .setNeutralButton("清除") { _, _ ->
                prefs.edit().remove(KEY_CUSTOM_TILE_URL).remove(KEY_CUSTOM_TILE_CRS).apply()
                currentTileLayer = "osm"
                binding.toggleTileSource.check(R.id.btnTileOsm)
                if (pageReady) {
                    binding.webViewMap.evaluateJavascript("window.setCustomTileTemplate('', 'WGS84');", null)
                }
                Snackbar.make(binding.root, "已清除自定义瓦片源，切回 OSM", Snackbar.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.btn_cancel) { _, _ ->
                if (currentTileLayer != "custom") {
                    binding.toggleTileSource.check(R.id.btnTileOsm)
                }
            }
            .setPositiveButton("保存并应用") { _, _ ->
                val url = input.text?.toString()?.trim().orEmpty()
                if (!MapTileValidator.isValidCustomTemplate(url)) {
                    if (currentTileLayer != "custom") {
                        binding.toggleTileSource.check(R.id.btnTileOsm)
                    }
                    Snackbar.make(
                        binding.root,
                        "URL 须为有效外部 https:// 模板并包含 {z} {x} {y}",
                        Snackbar.LENGTH_LONG
                    ).show()
                    return@setPositiveButton
                }
                val crs = if (crsGroup.checkedRadioButtonId == rbGcj.id) CoordSystem.GCJ02.name else CoordSystem.WGS84.name
                prefs.edit()
                    .putString(KEY_CUSTOM_TILE_URL, url)
                    .putString(KEY_CUSTOM_TILE_CRS, crs)
                    .apply()
                currentTileLayer = "custom"
                if (pageReady) {
                    val js = "window.setCustomTileTemplate(${JSONObject.quote(url)}, ${JSONObject.quote(crs)}); window.setTileLayer('custom');"
                    binding.webViewMap.evaluateJavascript(js, null)
                }
            }
            .show()
    }

    private fun showJumpDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.hint_jump_coords)
            setText(
                String.format(
                    Locale.US,
                    "%.6f, %.6f",
                    if (requestedCoordSystem == CoordSystem.WGS84) currentWgsLat else currentGcjLat,
                    if (requestedCoordSystem == CoordSystem.WGS84) currentWgsLng else currentGcjLng
                )
            )
            setPadding(48, 32, 48, 24)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.title_jump_coords)
            .setView(input)
            .setNegativeButton(R.string.btn_cancel, null)
            .setPositiveButton(R.string.btn_confirm) { _, _ ->
                val parsed = CoordinateConverter.parseLatLngText(input.text?.toString().orEmpty())
                if (parsed == null) {
                    Snackbar.make(binding.root, R.string.msg_invalid_coords, Snackbar.LENGTH_SHORT).show()
                } else {
                    updateTrackedCoords(parsed.lat, parsed.lng, requestedCoordSystem.name)
                    renderCoordTexts()
                    if (pageReady) {
                        val js = String.format(
                            Locale.US,
                            "window.setCenterFromAndroid(%.8f, %.8f, '%s');",
                            parsed.lat,
                            parsed.lng,
                            requestedCoordSystem.name
                        )
                        binding.webViewMap.evaluateJavascript(js, null)
                    }
                }
            }
            .show()
    }

    private fun updateTrackedCoords(lat: Double, lng: Double, coordSystem: String) {
        if (!CoordinateConverter.isValidCoordinate(lat, lng)) return
        if (coordSystem == CoordSystem.WGS84.name) {
            currentWgsLat = lat
            currentWgsLng = lng
            val gcj = CoordinateConverter.wgs84ToGcj02(lat, lng)
            currentGcjLat = gcj.lat
            currentGcjLng = gcj.lng
        } else {
            currentGcjLat = lat
            currentGcjLng = lng
            val wgs = CoordinateConverter.gcj02ToWgs84(lat, lng)
            currentWgsLat = wgs.lat
            currentWgsLng = wgs.lng
        }
    }

    private fun renderCoordTexts() {
        binding.tvMapGcj02.text = String.format(
            Locale.US,
            "火星: %.6f, %.6f",
            currentGcjLat,
            currentGcjLng
        )
        binding.tvMapWgs84.text = String.format(
            Locale.US,
            "GPS:  %.6f, %.6f",
            currentWgsLat,
            currentWgsLng
        )
    }

    override fun onDestroy() {
        binding.webViewMap.apply {
            stopLoading()
            removeJavascriptInterface("AndroidBridge")
            destroy()
        }
        super.onDestroy()
    }

    inner class MapJsBridge {
        @JavascriptInterface
        fun onCenterChanged(lat: Double, lng: Double, coordSystem: String) {
            if (!CoordinateConverter.isValidCoordinate(lat, lng)) return
            updateTrackedCoords(lat, lng, coordSystem)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    renderCoordTexts()
                }
            }
        }
    }

    companion object {
        private const val MAP_PREFS_NAME = "mistcompass_map_prefs"
        private const val KEY_CUSTOM_TILE_URL = "custom_tile_url"
        private const val KEY_CUSTOM_TILE_CRS = "custom_tile_crs"

        const val EXTRA_INITIAL_LAT = "extra_initial_lat"
        const val EXTRA_INITIAL_LNG = "extra_initial_lng"
        const val EXTRA_COORD_SYSTEM = "extra_coord_system"
        const val EXTRA_TARGET_FIELD = "extra_target_field"

        const val EXTRA_COUNTERPART_LAT = "extra_counterpart_lat"
        const val EXTRA_COUNTERPART_LNG = "extra_counterpart_lng"
        const val EXTRA_COUNTERPART_CRS = "extra_counterpart_crs"

        const val EXTRA_PICKED_LAT = "extra_picked_lat"
        const val EXTRA_PICKED_LNG = "extra_picked_lng"
        const val EXTRA_PICKED_COORD_SYSTEM = "extra_picked_coord_system"

        const val TARGET_MAIN = "MAIN"
        const val TARGET_ROUTE_START = "ROUTE_START"
        const val TARGET_ROUTE_END = "ROUTE_END"
    }
}
