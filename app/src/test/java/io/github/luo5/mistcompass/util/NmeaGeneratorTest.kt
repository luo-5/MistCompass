// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class NmeaGeneratorTest {
    private val sample = MockLocationFactory.Sample(0.0, 0.0, 10.0, 5f, 10f, 90f, false, 9)
    private val utc = Instant.parse("2024-02-29T23:59:59.987Z").toEpochMilli()

    @Test fun zeroPositionMatchesKnownUtcSentencesAndChecksums() {
        val lines = NmeaGenerator.generate(sample, 0L).sentences
        assertEquals("\$GPGGA,000000.000,0000.0000,N,00000.0000,E,1,09,1.0,10.0,M,0.0,M,,*55", lines[0])
        assertEquals("\$GPRMC,000000.000,A,0000.0000,N,00000.0000,E,19.4,90.0,010170,,,S*7E", lines[1])
    }

    @Test fun allSentenceShapesAndXorIncludingPartialGroups() {
        val position = """\d{4}\.\d{4},[NS],\d{5}\.\d{4},[EW]"""
        val patterns = listOf(
            Regex("""GPGGA,\d{6}\.\d{3},$position,1,\d{2},\d\.\d,-?\d+\.\d,M,0\.0,M,,"""),
            Regex("""GPRMC,\d{6}\.\d{3},A,$position,\d+\.\d,\d+\.\d,\d{6},,,S"""),
            Regex("""GPGSA,A,3,(?:(?:\d{2})?,){12}\d+\.\d,\d+\.\d,\d+\.\d"""),
            Regex("""GPGSV,\d,\d,\d{2}(?:,\d{2},\d{2},\d{3},\d{2}){1,4}""")
        )
        for (count in 4..32) {
            val extreme = sample.copy(
                satellites = count, latitude = -90.0, longitude = -180.0, altitudeMeters = 10000.0,
                accuracyMeters = 500f, bearingDegrees = 359.9f, speedMps = 500f
            )
            NmeaGenerator.generate(extreme, utc).sentences.forEachIndexed { index, sentence ->
                assertTrue(sentence.length + 2 <= 82)
                assertTrue(sentence.startsWith('$'))
                val body = sentence.substring(1).substringBefore('*')
                assertTrue(sentence, patterns[index.coerceAtMost(3)].matches(body))
                val hex = sentence.substringAfter('*')
                assertTrue(hex.matches(Regex("[A-F0-9]{2}")))
                var xor = 0
                for (byte in body.toByteArray(Charsets.US_ASCII)) xor = xor xor byte.toInt()
                assertEquals(xor, hex.toInt(16))
            }
        }
    }

    @Test fun degreesCarryHemisphereAndUtcDateRollOver() {
        val south = sample.copy(latitude = -5.5, longitude = -7.25, bearingDegrees = 359.999f)
        val rmc = NmeaGenerator.generate(south, utc).sentences[1]
        assertTrue(rmc.contains("235959.987,A,0530.0000,S,00715.0000,W,19.4,0.0,290224"))
        val pole = sample.copy(latitude = 89.99999999, longitude = 179.99999999)
        val next = NmeaGenerator.generate(pole, utc + 13).sentences[1]
        assertTrue(next.contains("000000.000,A,9000.0000,N,18000.0000,E,19.4,90.0,010324"))
    }

    @Test fun inViewAndUsedCountsAgreeWithGsvGsaAndGga() {
        for (count in listOf(null, -1, 4, 7, 8, 9, 12, 13, 15, 32, 100)) {
            val frame = NmeaGenerator.generate(sample.copy(satellites = count), utc)
            val visible = (count ?: 12).coerceIn(4, 32)
            assertEquals(visible, frame.satellites.size)
            val fields = frame.sentences.map { it.substringBefore('*').split(',') }
            val used = fields[2].subList(3, 15).filter { it.isNotEmpty() }.map { it.toInt() }
            assertEquals(visible.coerceAtMost(12), fields[0][7].toInt())
            assertEquals(visible.coerceAtMost(12), used.distinct().size)
            assertTrue(frame.satellites.map { it.prn }.containsAll(used))
            val groups = fields.drop(3)
            assertEquals((visible + 3) / 4, groups.size)
            val reported = groups.flatMapIndexed { index, gsv ->
                assertEquals(groups.size, gsv[1].toInt())
                assertEquals(index + 1, gsv[2].toInt())
                assertEquals(visible, gsv[3].toInt())
                gsv.drop(4).chunked(4).map { values ->
                    val (prn, elevation, azimuth, snr) = values.map { it.toInt() }
                    NmeaGenerator.Satellite(prn, elevation, azimuth, snr)
                }
            }
            assertEquals(frame.satellites, reported)
        }
    }

    @Test fun deterministicPrnsStayWithinBoundsAndMoveContinuously() {
        val all = sample.copy(satellites = 32)
        for (instant in listOf(-500L, 0L, utc, 43_199_500L)) {
            val frame = NmeaGenerator.generate(all, instant)
            assertEquals(frame, NmeaGenerator.generate(all, instant))
            val next = NmeaGenerator.generate(all, instant + 1000).satellites
            assertEquals(32, frame.satellites.map { it.prn }.distinct().size)
            for ((a, b) in frame.satellites.zip(next)) {
                assertTrue(a.prn in 1..32 && a.elevation in 5..88 && a.azimuth in 0..359 && a.snr in 0..50)
                assertEquals(a.prn, b.prn)
                assertTrue(abs(b.elevation - a.elevation) <= 1)
                assertTrue(abs((b.azimuth - a.azimuth + 540) % 360 - 180) <= 1)
                assertTrue(abs(b.snr - a.snr) <= 1)
            }
            assertNotEquals(frame.satellites, NmeaGenerator.generate(all, instant + 60_000).satellites)
        }
    }

    @Test fun malformedSampleCannotProduceInvalidNumericFields() {
        for (bad in listOf(sample.copy(latitude = 91.0), sample.copy(longitude = -181.0),
            sample.copy(latitude = Double.NaN), sample.copy(speedMps = Float.POSITIVE_INFINITY),
            sample.copy(accuracyMeters = Float.NaN), sample.copy(altitudeMeters = Double.NEGATIVE_INFINITY),
            sample.copy(bearingDegrees = Float.NaN))) {
            assertThrows(IllegalArgumentException::class.java) { NmeaGenerator.generate(bad, utc) }
        }
    }
}
