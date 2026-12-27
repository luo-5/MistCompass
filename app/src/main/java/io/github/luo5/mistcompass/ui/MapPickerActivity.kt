// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.text.InputFilter
import android.text.InputType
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
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import io.github.luo5.mistcompass.BuildConfig
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.ConfigManager.CoordSystem
import io.github.luo5.mistcompass.config.TileSourceStore
import io.github.luo5.mistcompass.databinding.ActivityMapPickerBinding
import io.github.luo5.mistcompass.util.OfflineCityIndex
import io.github.luo5.mistcompass.util.CoordinateConverter
import io.github.luo5.mistcompass.util.MapTileValidator
import com.google.android.material.button.MaterialButton
import com.google.android.material.snackbar.Snackbar
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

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
    private var pageReady = false
    private var resumed = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val callbacks = UiCallbacks({ mainHandler.post(it) }, { mainHandler.removeCallbacksAndMessages(null) })
    private val tileSources by lazy { TileSourceStore(this) }
    private val panelBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = closePanel()
    }
    private var restoredZoom: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMapPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val baseTop = binding.root.paddingTop
        val baseBottom = binding.root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(v.paddingLeft, baseTop + bars.top, v.paddingRight, baseBottom + bars.bottom)
            insets
        }

        onBackPressedDispatcher.addCallback(this, panelBack)
        binding.btnMapBack.setOnClickListener { if (panelBack.isEnabled) closePanel() else finish() }
        binding.closePanel.setOnClickListener { closePanel() }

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
        val source = tileSources.selected()?.takeIf { MapTileValidator.isValidCustomTemplate(it.url) }
        val targetId = if (source != null) R.id.btnTileCustom else R.id.btnTileOsm
        binding.btnTileCustom.text = source?.name ?: getString(R.string.tile_custom)
        if (binding.toggleTileSource.checkedButtonId != targetId) {
            binding.toggleTileSource.check(targetId)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    private fun setupWebView(initLat: Double, initLng: Double) {
        val tileUserAgent = "MistCompass/${BuildConfig.VERSION_NAME} (+https://github.com/luo-5/MistCompass)"
        binding.webViewMap.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            useWideViewPort = true
            loadWithOverviewMode = true
            userAgentString = tileUserAgent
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
                if (url == ASSET_MAP_URL) {
                    return null
                }
                if (!MapTileValidator.isSafeTileRequestUrl(url)) {
                    return emptyResponse(403, "Forbidden")
                }
                // Enforce DNS-resolved public-IP validation and validated redirects (blocks DNS rebinding & 30x SSRF).
                return fetchSafeTile(url, tileUserAgent)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (callbacks.closed || isFinishing || url != ASSET_MAP_URL || view == null || view !== binding.webViewMap) return
                pageReady = true
                val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
                view.evaluateJavascript("if(window.setDarkMode){window.setDarkMode($isNight);}", null)
                view.evaluateJavascript("window.setMapActive($resumed);", null)
                if (getString(R.string.map_language) == "en") view.evaluateJavascript("window.useEnglish();", null)
                applyTileSource()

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
            tileSources.select(null)
            applyTileSource()
            closePanel()
        }
        binding.btnTileCustom.setOnClickListener { showSourcePanel() }
        binding.btnJumpInput.setOnClickListener { showSearchPanel() }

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

    private fun applyTileSource() {
        syncTileToggleUi()
        if (!pageReady) return
        val source = tileSources.selected()?.takeIf { MapTileValidator.isValidCustomTemplate(it.url) }
        val script = if (source == null) {
            "window.setCustomTileTemplate('', 'WGS84'); window.setTileLayer('osm');"
        } else {
            "window.setCustomTileTemplate(${JSONObject.quote(source.url)}, ${JSONObject.quote(source.crs.name)});" +
                "window.setTileLayer('custom');"
        }
        binding.webViewMap.evaluateJavascript(script, null)
    }

    private fun openPanel(): LinearLayout {
        binding.mapFields.removeAllViews()
        binding.mapPanel.visibility = View.VISIBLE
        binding.bottomCardConfirm.visibility = View.GONE
        binding.mapPanel.scrollTo(0, 0)
        panelBack.isEnabled = true
        return binding.mapFields
    }

    private fun closePanel() {
        panelBack.isEnabled = false
        binding.mapPanel.visibility = View.GONE
        binding.bottomCardConfirm.visibility = View.VISIBLE
        WindowCompat.getInsetsController(window, binding.root).hide(WindowInsetsCompat.Type.ime())
        syncTileToggleUi()
    }

    private val touchSize get() = (48 * resources.displayMetrics.density).toInt()

    private fun field(hintRes: Int, limit: Int) = EditText(this).apply {
        setHint(hintRes)
        setSingleLine(true)
        minimumHeight = touchSize
        filters = arrayOf(InputFilter.LengthFilter(limit))
    }

    private fun action(label: String, block: () -> Unit) = MaterialButton(this).apply {
        text = label
        minimumHeight = touchSize
        minimumWidth = touchSize
        isAllCaps = false
        setOnClickListener { block() }
    }

    private fun showSourcePanel() {
        val panel = openPanel()
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panel.addView(rows)
        val name = field(R.string.source_name, 48)
        val url = field(R.string.map_custom_title, 2048).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val wgs = RadioButton(this).apply {
            id = View.generateViewId()
            minimumHeight = touchSize
            setText(R.string.coord_wgs84)
        }
        val gcj = RadioButton(this).apply {
            id = View.generateViewId()
            minimumHeight = touchSize
            setText(R.string.coord_gcj02)
        }
        val crs = RadioGroup(this).apply {
            addView(wgs)
            addView(gcj)
            check(wgs.id)
        }
        fun refreshSources() {
            rows.removeAllViews()
            for (source in tileSources.list()) {
                val row = LinearLayout(this)
                row.addView(action("${source.name} · ${source.crs.name}") {
                    if (tileSources.select(source.name)) {
                        applyTileSource()
                        closePanel()
                    } else {
                        Snackbar.make(binding.root, R.string.map_invalid, Snackbar.LENGTH_SHORT).show()
                    }
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(action(getString(R.string.btn_delete)) {
                    tileSources.delete(source.name)
                    if (name.text.toString() == source.name) {
                        name.text.clear()
                        url.text.clear()
                    }
                    applyTileSource()
                    refreshSources()
                })
                rows.addView(row)
            }
        }
        tileSources.selected()?.let { source ->
            name.setText(source.name)
            url.setText(source.url)
            crs.check(if (source.crs == CoordSystem.WGS84) wgs.id else gcj.id)
        }
        refreshSources()
        panel.addView(TextView(this).apply { setText(R.string.map_custom_help) })
        panel.addView(name)
        panel.addView(url)
        panel.addView(crs)
        panel.addView(action(getString(R.string.save_apply)) {
            val template = url.text.toString().trim()
            val system = if (gcj.isChecked) CoordSystem.GCJ02 else CoordSystem.WGS84
            val source = TileSourceStore.Source(name.text.toString().trim(), template, system)
            when {
                !MapTileValidator.isValidCustomTemplate(template) -> url.error = getString(R.string.map_invalid)
                !tileSources.save(source) -> name.error = getString(R.string.source_error)
                else -> {
                    applyTileSource()
                    closePanel()
                }
            }
        })
    }

    private fun showSearchPanel() {
        val panel = openPanel()
        val search = field(R.string.city_hint, 64)
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panel.addView(search)
        panel.addView(rows)
        fun jump(lat: Double, lng: Double, crs: CoordSystem) {
            if (!pageReady || !CoordinateConverter.isValidCoordinate(lat, lng)) return
            updateTrackedCoords(lat, lng, crs.name)
            renderCoordTexts()
            binding.webViewMap.evaluateJavascript(
                "window.setCenterFromAndroid($lat, $lng, ${JSONObject.quote(crs.name)});", null
            )
            closePanel()
        }
        search.doAfterTextChanged { input ->
            rows.removeAllViews()
            val query = input.toString().trim()
            if (query.isEmpty()) return@doAfterTextChanged
            val cities = OfflineCityIndex.search(query)
            if (cities.isEmpty()) rows.addView(TextView(this).apply { setText(R.string.city_empty) })
            for (city in cities.take(12)) {
                rows.addView(action("${city.zh} · ${city.en}") {
                    jump(city.lat, city.lng, CoordSystem.WGS84)
                })
            }
        }
        val input = field(R.string.hint_jump_coords, 256)
        val snap = trackedCoords
        val wgs = requestedCoordSystem == CoordSystem.WGS84
        input.setText(String.format(Locale.US, "%.6f, %.6f", if (wgs) snap.wgsLat else snap.gcjLat,
            if (wgs) snap.wgsLng else snap.gcjLng))
        panel.addView(input)
        panel.addView(action(getString(R.string.btn_jump_coords)) {
            val parsed = CoordinateConverter.parseLatLngText(input.text.toString())
            if (parsed == null) input.error = getString(R.string.msg_invalid_coords)
            else jump(parsed.lat, parsed.lng, requestedCoordSystem)
        })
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

    override fun onResume() {
        super.onResume()
        resumed = true
        binding.webViewMap.onResume()
        if (pageReady) binding.webViewMap.evaluateJavascript("window.setMapActive(true);", null)
    }

    override fun onPause() {
        resumed = false
        if (pageReady) binding.webViewMap.evaluateJavascript("window.setMapActive(false);", null)
        binding.webViewMap.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        callbacks.close()
        pageReady = false
        binding.webViewMap.apply {
            stopLoading()
            removeJavascriptInterface("AndroidBridge")
            webChromeClient = null
            webViewClient = WebViewClient()
            loadUrl("about:blank")
            (parent as? ViewGroup)?.removeView(this)
            removeAllViews()
            destroy()
        }
        super.onDestroy()
    }

    inner class MapJsBridge {
        @JavascriptInterface
        fun onRouteChanged(encoded: String) {
            if (callbacks.closed || !drawRoute || encoded.length > 120_000) return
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
            callbacks.post {
                if (isFinishing || isDestroyed) return@post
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
            if (coordSystem != CoordSystem.WGS84.name && coordSystem != CoordSystem.GCJ02.name) return
            callbacks.post {
                if (isFinishing || isDestroyed) return@post
                updateTrackedCoords(lat, lng, coordSystem)
                if (!drawRoute) renderCoordTexts()
            }
        }

        @JavascriptInterface
        fun onZoomChanged(zoom: Int) {
            if (zoom in 3..18) callbacks.post { restoredZoom = zoom }
        }
    }

    private fun emptyResponse(status: Int, reason: String) = WebResourceResponse(
        "text/plain",
        "utf-8",
        status,
        reason,
        emptyMap(),
        ByteArrayInputStream(ByteArray(0))
    )

    private fun fetchSafeTile(initialUrl: String, userAgent: String): WebResourceResponse {
        var currentUrl = initialUrl
        for (hop in 0..2) {
            if (!MapTileValidator.isSafeTileRequestUrl(currentUrl)) return emptyResponse(403, "Forbidden")
            val host = runCatching { URI(currentUrl).host }.getOrNull()?.trimEnd('.')
                ?: return emptyResponse(403, "Forbidden")
            val resolved = runCatching { InetAddress.getAllByName(host) }.getOrNull()
            if (resolved.isNullOrEmpty() || resolved.any { MapTileValidator.isBlockedInetAddress(it) }) {
                return emptyResponse(403, "Forbidden")
            }
            var conn: HttpsURLConnection? = null
            try {
                conn = (URL(currentUrl).openConnection() as? HttpsURLConnection)
                    ?: return emptyResponse(403, "Forbidden")
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 8_000
                conn.readTimeout = 8_000
                conn.setRequestProperty("User-Agent", userAgent)
                conn.setRequestProperty("Accept", "image/webp,image/png,image/*;q=0.8")
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location") ?: return emptyResponse(403, "Forbidden")
                    currentUrl = runCatching { URI(currentUrl).resolve(loc).toString() }.getOrNull()
                        ?: return emptyResponse(403, "Forbidden")
                    continue
                }
                if (code !in 200..299) {
                    return emptyResponse(code.coerceIn(400, 599), conn.responseMessage?.ifBlank { "Error" } ?: "Error")
                }
                val contentType = conn.contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
                    ?.takeIf { it.startsWith("image/") } ?: "image/png"
                val bytes = conn.inputStream.use { input ->
                    val maxBytes = 2 * 1024 * 1024
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > maxBytes) return emptyResponse(413, "Payload Too Large")
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
                val headers = mutableMapOf<String, String>()
                conn.getHeaderField("Cache-Control")?.let { headers["Cache-Control"] = it }
                return WebResourceResponse(
                    contentType,
                    null,
                    code,
                    conn.responseMessage?.ifBlank { "OK" } ?: "OK",
                    headers,
                    ByteArrayInputStream(bytes)
                )
            } catch (_: Throwable) {
                return emptyResponse(502, "Bad Gateway")
            } finally {
                conn?.disconnect()
            }
        }
        return emptyResponse(403, "Too Many Redirects")
    }

    companion object {
        private const val ASSET_MAP_URL = "file:///android_asset/map_picker.html"
        private const val STATE_CENTER_LAT = "state_center_lat"
        private const val STATE_CENTER_LNG = "state_center_lng"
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
