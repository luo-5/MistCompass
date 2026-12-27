// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.databinding.ActivityGeoToolsBinding
import io.github.luo5.mistcompass.util.GeoToolbox
import io.github.luo5.mistcompass.util.GeoToolbox.Crs
import io.github.luo5.mistcompass.util.LatLng
import java.util.Locale

class GeoToolsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityGeoToolsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        with(binding) {
            back.setOnClickListener { finish() }
            val labels = listOf(R.string.geo_wgs, R.string.geo_gcj, R.string.geo_bd).map { getString(it) }
            val adapter = ArrayAdapter(this@GeoToolsActivity, android.R.layout.simple_spinner_dropdown_item, labels)
            source.adapter = adapter
            target.adapter = adapter
            target.setSelection(1)
            fun from() = Crs.entries[source.selectedItemPosition]
            fun format(point: LatLng) = String.format(Locale.US, "%.8f, %.8f", point.lat, point.lng)
            fun action(button: Button, compute: (String) -> String) {
                button.setOnClickListener {
                    val raw = coordinates.text.toString().trim()
                    results.text = runCatching { compute(raw) }.getOrElse { getString(R.string.geo_error) }
                    root.smoothScrollTo(0, coordinates.top)
                }
            }
            action(convert) {
                GeoToolbox.batch(it, from(), Crs.entries[target.selectedItemPosition]).joinToString("\n", transform = ::format)
            }
            action(dms) { GeoToolbox.batch(it, from(), from()).joinToString("\n", transform = GeoToolbox::dms) }
            action(decimal) { GeoToolbox.batch(it, from(), from()).joinToString("\n", transform = ::format) }
            action(measure) {
                val points = GeoToolbox.batch(it, from(), Crs.WGS84)
                require(points.size == 2)
                val meters = GeoToolbox.distance(points.first(), points.last())
                getString(R.string.geo_measure_result, meters, meters / 1000, GeoToolbox.bearing(points.first(), points.last()))
            }
            action(encode) {
                val digits = precision.text.toString().ifBlank { "8" }.toInt()
                GeoToolbox.batch(it, from(), Crs.WGS84).joinToString("\n") { p -> GeoToolbox.encode(p, digits) }
            }
            action(decode) { it.lines().joinToString("\n") { line -> format(GeoToolbox.decode(line.trim())) } }
        }
    }
}
