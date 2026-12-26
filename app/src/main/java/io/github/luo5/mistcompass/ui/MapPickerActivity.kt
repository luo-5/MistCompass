// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
import java.io.ByteArrayInputStream
import java.util.Locale

class MapPickerActivity : AppCompatActivity() {

    private data class TrackedCoords(
        val gcjLat: Double,
        val gcjLng: Double,
        val wgsLat: Double,
        val wgsLng: Double
    )

    private lateinit var binding: ActivityMapPickerBinding

    private var requestedCoordSystem: CoordSystem = CoordSystem.GCJ02
    private var targetField: String = TARGET_MAIN

    @Volatile
    private var trackedCoords: TrackedCoords = createTrackedCoords(
        ConfigManager.DEFAULT_INPUT_LAT,
        ConfigManager.DEFAULT_INPUT_LNG,
        CoordSystem.GCJ02.name
    )

    private var counterpartLat: Double = Double.NaN
    private var counterpartLng: Double = Double.NaN
    private var counterpartCrs: CoordSystem = CoordSystem.GCJ02
    private var counterpartIsStart: Boolean = false

    private val drawRoute by lazy { intent.getBooleanExtra(EXTRA_DRAW_ROUTE, false) }
    private var routePoints = ""
    private var pageReady: Boolean = false
    private var currentTileLayer: String = "osm"
    private var restoredZoom: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMapPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val baseTop = binding.root.paddingTop
        val baseBottom = binding.root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(v.paddingLeft, baseTop + bars.top, v.paddingRight, baseBottom + bars.bottom)
            insets
        }

        binding.btnMapBack.setOnClickListener {
            finish()
        }

        targetField = intent.getStringExtra(EXTRA_TARGET_FIELD)?.takeIf { it.isNotBlank() } ?: TARGET_MAIN
        val rawCrs = intent.getStringExtra(EXTRA_COORD_SYSTEM) ?: CoordSystem.GCJ02.name
        requestedCoordSystem = parseCoordSystem(rawCrs)

        val extraLat = intent.getDoubleExtra(EXTRA_INITIAL_LAT, ConfigManager.DEFAULT_INPUT_LAT)
        val extraLng = intent.getDoubleExtra(EXTRA_INITIAL_LNG, ConfigManager.DEFAULT_INPUT_LNG)
        val pairedValid = CoordinateConverter.isValidCoordinate(extraLat, extraLng)
        var initLat = if (pairedValid) extraLat else ConfigManager.DEFAULT_INPUT_LAT
        var initLng = if (pairedValid) extraLng else ConfigManager.DEFAULT_INPUT_LNG

        if (savedInstanceState != null) {
            routePoints = savedInstanceState.getString(EXTRA_ROUTE_POINTS).orEmpty()
            val savedLat = savedInstanceState.getDouble(STATE_CENTER_LAT, Double.NaN)
            val savedLng = savedInstanceState.getDouble(STATE_CENTER_LNG, Double.NaN)
            if (CoordinateConverter.isValidCoordinate(savedLat, savedLng)) {
                initLat = savedLat
                initLng = savedLng
            }
            val savedLayer = savedInstanceState.getString(STATE_TILE_LAYER)
            if (savedLayer == "osm" || savedLayer == "custom") {
                currentTileLayer = savedLayer
            }
            if (savedInstanceState.containsKey(STATE_ZOOM)) {
                restoredZoom = savedInstanceState.getInt(STATE_ZOOM)
            }
        }

        counterpartLat = intent.getDoubleExtra(EXTRA_COUNTERPART_LAT, Double.NaN)
        counterpartLng = intent.getDoubleExtra(EXTRA_COUNTERPART_LNG, Double.NaN)
        counterpartCrs = parseCoordSystem(intent.getStringExtra(EXTRA_COUNTERPART_CRS))
        counterpartIsStart = (targetField == TARGET_ROUTE_END)

        updateTrackedCoords(initLat, initLng, requestedCoordSystem.name)
        syncTileToggleUi()
        renderCoordTexts()

        setupWebView(initLat, initLng)
        setupControls()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (drawRoute) outState.putString(EXTRA_ROUTE_POINTS, routePoints)
        val snap = trackedCoords
        val lat = if (requestedCoordSystem == CoordSystem.WGS84) snap.wgsLat else snap.gcjLat
        val lng = if (requestedCoordSystem == CoordSystem.WGS84) snap.wgsLng else snap.gcjLng
        outState.putDouble(STATE_CENTER_LAT, lat)
        outState.putDouble(STATE_CENTER_LNG, lng)
        outState.putString(STATE_TILE_LAYER, currentTileLayer)
        restoredZoom?.let { outState.putInt(STATE_ZOOM, it) }
        super.onSaveInstanceState(outState)
    }

    private fun parseCoordSystem(raw: String?): CoordSystem {
        return try {
            CoordSystem.valueOf(raw ?: CoordSystem.GCJ02.name)
        } catch (_: Throwable) {
            CoordSystem.GCJ02
        }
    }

    private fun syncTileToggleUi() {
        val targetId = if (currentTileLayer == "custom") R.id.btnTileCustom else R.id.btnTileOsm
        if (binding.toggleTileSource.checkedButtonId != targetId) {
            binding.toggleTileSource.check(targetId)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    private fun setupWebView(initLat: Double, initLng: Double) {
        binding.webViewMap.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            useWideViewPort = true
            loadWithOverviewMode = true
            userAgentString = "MistCompass/${BuildConfig.VERSION_NAME} (+https://github.com/luo-5/MistCompass)"
        }
        binding.webViewMap.addJavascriptInterface(MapJsBridge(), "AndroidBridge")
        binding.webViewMap.webChromeClient = WebChromeClient()
        binding.webViewMap.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString().orEmpty()
                return !(request?.isForMainFrame == true && url == ASSET_MAP_URL)
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val url = request?.url?.toString().orEmpty()
                if (url.startsWith(ASSET_MAP_URL)) {
                    return null
                }
                if (!MapTileValidator.isSafeTileRequestUrl(url)) {
                    return WebResourceResponse(
                        "text/plain",
                        "utf-8",
                        403,
                        "Forbidden",
                        emptyMap(),
                        ByteArrayInputStream(ByteArray(0))
                    )
                }
                return null
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                pageReady = true
                if (getString(R.string.map_language) == "en") {
                    binding.webViewMap.evaluateJavascript("window.useEnglish();", null)
                }
                val prefs = getSharedPreferences(MAP_PREFS_NAME, Context.MODE_PRIVATE)
                val savedCustomUrl = prefs.getString(KEY_CUSTOM_TILE_URL, "").orEmpty()
                val savedCustomCrs = parseCoordSystem(prefs.getString(KEY_CUSTOM_TILE_CRS, CoordSystem.WGS84.name)).name
                if (savedCustomUrl.isNotBlank() && MapTileValidator.isValidCustomTemplate(savedCustomUrl)) {
                    val customJs = "window.setCustomTileTemplate(${JSONObject.quote(savedCustomUrl)}, ${JSONObject.quote(savedCustomCrs)});"
                    binding.webViewMap.evaluateJavascript(customJs, null)
                } else if (currentTileLayer == "custom") {
                    currentTileLayer = "osm"
                }

                syncTileToggleUi()
                binding.webViewMap.evaluateJavascript("window.setTileLayer(${JSONObject.quote(currentTileLayer)});", null)

                val script = String.format(
                    Locale.US,
                    "window.setCenterFromAndroid(%.8f, %.8f, %s);",
                    initLat,
                    initLng,
                    JSONObject.quote(requestedCoordSystem.name)
                )
                binding.webViewMap.evaluateJavascript(script, null)
                restoredZoom?.let { z ->
                    binding.webViewMap.evaluateJavascript("if(window.setZoomFromAndroid){window.setZoomFromAndroid($z);}", null)
                }

                if (drawRoute) {
                    binding.webViewMap.evaluateJavascript("window.startRouteDrawing(${JSONObject.quote(routePoints)});", null)
                } else if (CoordinateConverter.isValidCoordinate(counterpartLat, counterpartLng)) {
                    val cpScript = String.format(
                        Locale.US,
                        "window.setRouteCounterpart(%.8f, %.8f, %s, %b);",
                        counterpartLat,
                        counterpartLng,
                        JSONObject.quote(counterpartCrs.name),
                        counterpartIsStart
                    )
                    binding.webViewMap.evaluateJavascript(cpScript, null)
                }
            }
        }
        binding.webViewMap.loadUrl(ASSET_MAP_URL)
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
            val snap = trackedCoords
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = String.format(
                Locale.US,
                "%.6f, %.6f",
                if (requestedCoordSystem == CoordSystem.WGS84) snap.wgsLat else snap.gcjLat,
                if (requestedCoordSystem == CoordSystem.WGS84) snap.wgsLng else snap.gcjLng
            )
            cm.setPrimaryClip(ClipData.newPlainText("coords", text))
            Snackbar.make(binding.root, getString(R.string.map_copied), Snackbar.LENGTH_SHORT).show()
        }

        if (drawRoute) {
            binding.coordinateRow.visibility = View.GONE
            binding.routeControls.visibility = View.VISIBLE
            binding.btnConfirmMapPick.setText(R.string.map_route_apply)
            binding.btnConfirmMapPick.isEnabled = false
            binding.routeUndo.setOnClickListener { binding.webViewMap.evaluateJavascript("window.undoRoutePoint();", null) }
            binding.routeClear.setOnClickListener { binding.webViewMap.evaluateJavascript("window.clearRoute();", null) }
        }

        binding.btnConfirmMapPick.setOnClickListener {
            if (drawRoute) {
                setResult(RESULT_OK, Intent().putExtra(EXTRA_ROUTE_POINTS, routePoints))
                finish()
                return@setOnClickListener
            }
            val snap = trackedCoords
            val outLat = if (requestedCoordSystem == CoordSystem.WGS84) snap.wgsLat else snap.gcjLat
            val outLng = if (requestedCoordSystem == CoordSystem.WGS84) snap.wgsLng else snap.gcjLng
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
            text = getString(R.string.map_custom_help)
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

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.map_custom_title))
            .setView(container)
            .setCancelable(false)
            .setNeutralButton(getString(R.string.clear)) { _, _ ->
                prefs.edit().remove(KEY_CUSTOM_TILE_URL).remove(KEY_CUSTOM_TILE_CRS).apply()
                currentTileLayer = "osm"
                syncTileToggleUi()
                if (pageReady) {
                    binding.webViewMap.evaluateJavascript("window.setCustomTileTemplate('', 'WGS84');", null)
                }
                Snackbar.make(binding.root, getString(R.string.map_cleared), Snackbar.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.btn_cancel) { _, _ ->
                syncTileToggleUi()
            }
            .setPositiveButton(getString(R.string.save_apply), null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val url = input.text?.toString()?.trim().orEmpty()
                if (!MapTileValidator.isValidCustomTemplate(url)) {
                    input.error = getString(R.string.map_invalid)
                    return@setOnClickListener
                }
                val crs = if (crsGroup.checkedRadioButtonId == rbGcj.id) CoordSystem.GCJ02.name else CoordSystem.WGS84.name
                prefs.edit()
                    .putString(KEY_CUSTOM_TILE_URL, url)
                    .putString(KEY_CUSTOM_TILE_CRS, crs)
                    .apply()
                currentTileLayer = "custom"
                syncTileToggleUi()
                if (pageReady) {
                    val js = "window.setCustomTileTemplate(${JSONObject.quote(url)}, ${JSONObject.quote(crs)}); window.setTileLayer('custom');"
                    binding.webViewMap.evaluateJavascript(js, null)
                }
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun showJumpDialog() {
        val snap = trackedCoords
        val input = EditText(this).apply {
            hint = getString(R.string.hint_jump_coords)
            setText(
                String.format(
                    Locale.US,
                    "%.6f, %.6f",
                    if (requestedCoordSystem == CoordSystem.WGS84) snap.wgsLat else snap.gcjLat,
                    if (requestedCoordSystem == CoordSystem.WGS84) snap.wgsLng else snap.gcjLng
                )
            )
            setPadding(48, 32, 48, 24)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.title_jump_coords)
            .setView(input)
            .setNegativeButton(R.string.btn_cancel, null)
            .setPositiveButton(R.string.btn_confirm, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val parsed = CoordinateConverter.parseLatLngText(input.text?.toString().orEmpty())
                if (parsed == null) {
                    input.error = getString(R.string.msg_invalid_coords)
                    return@setOnClickListener
                }
                updateTrackedCoords(parsed.lat, parsed.lng, requestedCoordSystem.name)
                renderCoordTexts()
                if (pageReady) {
                    val js = String.format(
                        Locale.US,
                        "window.setCenterFromAndroid(%.8f, %.8f, %s);",
                        parsed.lat,
                        parsed.lng,
                        JSONObject.quote(requestedCoordSystem.name)
                    )
                    binding.webViewMap.evaluateJavascript(js, null)
                }
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun createTrackedCoords(lat: Double, lng: Double, coordSystem: String): TrackedCoords {
        return if (coordSystem == CoordSystem.WGS84.name) {
            val gcj = CoordinateConverter.wgs84ToGcj02(lat, lng)
            TrackedCoords(gcjLat = gcj.lat, gcjLng = gcj.lng, wgsLat = lat, wgsLng = lng)
        } else {
            val wgs = CoordinateConverter.gcj02ToWgs84(lat, lng)
            TrackedCoords(gcjLat = lat, gcjLng = lng, wgsLat = wgs.lat, wgsLng = wgs.lng)
        }
    }

    private fun updateTrackedCoords(lat: Double, lng: Double, coordSystem: String) {
        if (!CoordinateConverter.isValidCoordinate(lat, lng)) return
        trackedCoords = createTrackedCoords(lat, lng, coordSystem)
    }

    private fun renderCoordTexts() {
        val snap = trackedCoords
        binding.tvMapGcj02.text = String.format(
            Locale.US,
            getString(R.string.map_gcj),
            snap.gcjLat,
            snap.gcjLng
        )
        binding.tvMapWgs84.text = String.format(
            Locale.US,
            "GPS:  %.6f, %.6f",
            snap.wgsLat,
            snap.wgsLng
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
        fun onRouteChanged(encoded: String) {
            if (!drawRoute || encoded.length > 120_000) return
            val rows = if (encoded.isEmpty()) emptyList() else encoded.split('\n', limit = 2001)
            if (rows.size > 2000) return
            val points = rows.map { row ->
                val lat = row.substringBefore(',').toDoubleOrNull() ?: return
                val lng = row.substringAfter(',', "").toDoubleOrNull() ?: return
                if (!CoordinateConverter.isValidCoordinate(lat, lng)) return
                lat to lng
            }
            val meters = points.zipWithNext { a, b ->
                CoordinateConverter.haversineDistanceMeters(a.first, a.second, b.first, b.second)
            }.sum()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                routePoints = encoded
                binding.routeProgress.text = getString(R.string.map_route_progress, points.size, meters / 1000.0)
                binding.routeUndo.isEnabled = points.isNotEmpty()
                binding.routeClear.isEnabled = points.isNotEmpty()
                binding.btnConfirmMapPick.isEnabled = points.size >= 2
            }
        }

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

        @JavascriptInterface
        fun onZoomChanged(zoom: Int) {
            restoredZoom = zoom
        }
    }

    companion object {
        private const val ASSET_MAP_URL = "file:///android_asset/map_picker.html"
        private const val MAP_PREFS_NAME = "mistcompass_map_prefs"
        private const val KEY_CUSTOM_TILE_URL = "custom_tile_url"
        private const val KEY_CUSTOM_TILE_CRS = "custom_tile_crs"
        private const val STATE_CENTER_LAT = "state_center_lat"
        private const val STATE_CENTER_LNG = "state_center_lng"
        private const val STATE_TILE_LAYER = "state_tile_layer"
        private const val STATE_ZOOM = "state_zoom"

        const val EXTRA_DRAW_ROUTE = "draw_route"
        const val EXTRA_ROUTE_POINTS = "route_points"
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
