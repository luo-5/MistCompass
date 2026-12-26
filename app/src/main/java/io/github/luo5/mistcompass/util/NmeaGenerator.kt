// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Synthetic GPS observations for the local sky plot and NMEA preview. */
object NmeaGenerator {
    data class Satellite(val prn: Int, val elevation: Int, val azimuth: Int, val snr: Int)

    /** Each sentence includes its checksum. The transport adds CRLF between lines. */
    data class Frame(val satellites: List<Satellite>, val sentences: List<String>)

    private val time = DateTimeFormatter.ofPattern("HHmmss.SSS", Locale.ROOT)
    private val date = DateTimeFormatter.ofPattern("ddMMyy", Locale.ROOT)

    private fun sentence(body: String): String {
        val checksum = body.fold(0) { result, char -> result xor char.code }
        return "$" + body + "*%02X".format(Locale.ROOT, checksum)
    }

    private fun angle(value: Double, latitude: Boolean): String {
        // Round before separating degrees and minutes so 59.99995' carries into the next degree.
        val ticks = (abs(value) * 600_000).roundToInt()
        val degrees = (ticks / 600_000).toString().padStart(if (latitude) 2 else 3, '0')
        val hemisphere = if (latitude) {
            if (value < 0) 'S' else 'N'
        } else {
            if (value < 0) 'W' else 'E'
        }
        return "%s%02d.%04d,%c".format(Locale.ROOT, degrees, ticks / 10_000 % 60, ticks % 10_000, hemisphere)
    }

    private fun sky(count: Int, utcMillis: Long): List<Satellite> {
        // Keep each PRN on its own continuous cycle even when the number in view changes.
        val cycle = Math.floorMod(utcMillis, 43_200_000L) / 43_200_000.0
        return List(count) { index ->
            val phase = 2.0 * PI * (cycle + index * 0.292893)
            val elevation = (46.5 + 41.5 * sin(phase)).roundToInt()
            val azimuth = (cycle * 360.0 + index * 137.508).roundToInt() % 360
            val snr = (21.0 + 0.35 * elevation + 3.0 * sin(3.0 * phase)).roundToInt().coerceIn(0, 50)
            Satellite(index + 1, elevation, azimuth, snr)
        }
    }

    fun generate(sample: MockLocationFactory.Sample, utcMillis: Long): Frame {
        require(CoordinateConverter.isValidCoordinate(sample.latitude, sample.longitude))
        require(sample.speedMps.isFinite() && sample.bearingDegrees.isFinite())
        require(sample.altitudeMeters.isFinite() && sample.accuracyMeters.isFinite())

        val now = Instant.ofEpochMilli(utcMillis).atOffset(ZoneOffset.UTC)
        val clock = time.format(now)
        val position = angle(sample.latitude, true) + "," + angle(sample.longitude, false)
        val satellites = sky((sample.satellites ?: 12).coerceIn(4, 32), utcMillis)
        val used = satellites.sortedByDescending { it.snr }.take(12)
        val hdop = (sample.accuracyMeters / 5.0).coerceIn(0.5, 9.9)
        val vdop = hdop * 1.5
        val altitude = sample.altitudeMeters.coerceIn(-500.0, 10_000.0)
        val knots = (sample.speedMps * (3600.0 / 1852.0)).coerceIn(0.0, 999.9)
        val degrees = (sample.bearingDegrees % 360.0 + 360.0) % 360.0
        val course = (degrees * 10).roundToInt() % 3600 / 10.0

        val lines = mutableListOf<String>()
        fun add(format: String, vararg fields: Any) {
            lines.add(sentence(format.format(Locale.ROOT, *fields)))
        }
        add("GPGGA,%s,%s,1,%02d,%.1f,%.1f,M,0.0,M,,", clock, position, used.size, hdop, altitude)
        add("GPRMC,%s,A,%s,%.1f,%.1f,%s,,,S", clock, position, knots, course, date.format(now))
        val ids = List(12) { used.getOrNull(it)?.prn?.toString()?.padStart(2, '0').orEmpty() }
        add("GPGSA,A,3,%s,%.1f,%.1f,%.1f", ids.joinToString(","), hypot(hdop, vdop), hdop, vdop)
        val groups = satellites.chunked(4)
        groups.forEachIndexed { index, group ->
            val details = group.joinToString(",") {
                "%02d,%02d,%03d,%02d".format(Locale.ROOT, it.prn, it.elevation, it.azimuth, it.snr)
            }
            add("GPGSV,%d,%d,%02d,%s", groups.size, index + 1, satellites.size, details)
        }
        return Frame(satellites, lines)
    }
}
