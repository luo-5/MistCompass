// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import java.io.StringReader
import java.math.BigDecimal
import java.nio.ByteBuffer
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

/** A bounded UTF-8 track document. Coordinates are always WGS-84. */
object GpxKmlCodec {
    const val MAX_BYTES = 2 * 1024 * 1024
    const val MAX_POINTS = 2000
    private val decimal = Regex("""[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?""")
    private val tuple = Regex("""\S+""")

    fun parse(bytes: ByteArray, gpxOnly: Boolean = false): List<LatLng> {
        require(bytes.size in 1..MAX_BYTES)
        try {
            // Check the exact characters the parser receives. Android SAX implementations
            // do not all support the same feature switches for rejecting DTDs.
            val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
            require('\u0000' !in text && !text.contains("<!DOCTYPE", true) && !text.contains("<!ENTITY", true))
            val handler = TrackHandler(gpxOnly)
            val parser = SAXParserFactory.newInstance().apply {
                isNamespaceAware = true
                isValidating = false
            }.newSAXParser()
            parser.parse(InputSource(StringReader(text)), handler)
            return handler.points.also { require(it.size >= 2) }
        } catch (_: Exception) {
            // Do not propagate parser errors containing location data to logs or UI.
            throw IllegalArgumentException("Invalid track document")
        }
    }

    private class TrackHandler(private val gpxOnly: Boolean) : DefaultHandler() {
        val points = ArrayList<LatLng>()
        private val stack = ArrayList<String>()
        private var coordinates: StringBuilder? = null

        override fun resolveEntity(publicId: String?, systemId: String?): InputSource {
            throw SAXException("External entities disabled")
        }

        override fun startElement(uri: String, localName: String, qName: String, attrs: Attributes) {
            require(stack.size < 64 && coordinates == null)
            val parent = stack.lastOrNull()
            stack.add(localName)
            if (parent == null) require(localName == "gpx" || (!gpxOnly && localName == "kml"))
            if (stack.first() == "gpx") {
                when (localName) {
                    "trkpt", "rtept", "wpt" -> add(attrs.getValue("lat"), attrs.getValue("lon"))
                }
            } else if (parent == "LineString" && localName == "coordinates") {
                coordinates = StringBuilder()
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            coordinates?.append(ch, start, length)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            coordinates?.let { text ->
                for (match in tuple.findAll(text)) {
                    val fields = match.value.split(',', limit = 4)
                    if (fields.size in 2..3) add(fields[1], fields[0])
                }
                coordinates = null
            }
            stack.removeAt(stack.lastIndex)
        }

        private fun number(raw: String?): Double? =
            raw?.trim()?.takeIf { it.length <= 64 && decimal.matches(it) }?.toDoubleOrNull()

        private fun add(latitude: String?, longitude: String?) {
            val lat = number(latitude)
            val lng = number(longitude)
            if (lat == null || lng == null || !CoordinateConverter.isValidCoordinate(lat, lng)) {
                require(!gpxOnly)
                return
            }
            require(points.size < MAX_POINTS)
            points.add(LatLng(lat, lng))
        }
    }

    private fun format(value: Double) = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

    fun export(points: List<LatLng>): String = gpx(points, 2..MAX_POINTS)

    fun exportRecorded(points: List<LatLng>): String = gpx(points, 1..5000)

    private fun gpx(points: List<LatLng>, count: IntRange): String = buildString {
        require(points.size in count)
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<gpx xmlns="http://www.topografix.com/GPX/1/1" version="1.1" creator="MistCompass">""")
        appendLine("<trk><trkseg>")
        for (point in points) {
            require(CoordinateConverter.isValidCoordinate(point.lat, point.lng))
            appendLine("""<trkpt lat="${format(point.lat)}" lon="${format(point.lng)}"/>""")
        }
        appendLine("</trkseg></trk></gpx>")
    }

    fun exportKml(points: List<LatLng>): String = buildString {
        require(points.size in 2..MAX_POINTS)
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<kml xmlns="http://www.opengis.net/kml/2.2"><Placemark><LineString><coordinates>""")
        for (point in points) {
            require(CoordinateConverter.isValidCoordinate(point.lat, point.lng))
            appendLine("${format(point.lng)},${format(point.lat)}")
        }
        appendLine("</coordinates></LineString></Placemark></kml>")
    }
}
