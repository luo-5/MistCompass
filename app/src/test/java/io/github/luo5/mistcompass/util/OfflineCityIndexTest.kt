// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import io.github.luo5.mistcompass.util.OfflineCityIndex.search
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCityIndexTest {
    @Test
    fun bilingualNamesResolveToTheSamePoint() {
        val beijing = search(" 北京市 ").first()
        assertEquals(beijing, search("bEiJING").first())
        assertEquals(39.90, beijing.lat, 0.01)
        assertEquals(116.40, beijing.lng, 0.01)
        assertTrue(search("纽约").first().lng < 0)
        assertTrue(search("Sydney").first().lat < 0)
    }

    @Test
    fun prefixResultsComeBeforeSubstringMatches() {
        assertEquals("京都", search("京").first().zh)
        assertTrue(search("京").map { it.zh }.containsAll(listOf("北京", "东京", "南京")))
        assertTrue(search("SH").take(3).all { it.en.startsWith("Sh") })
        assertTrue(search("new").map { it.zh }.containsAll(listOf("纽约", "新德里")))
        assertEquals("旧金山", search("francisc").first().zh)
    }

    @Test
    fun ignoresPunctuationSpacesAccentsAndWidth() {
        assertEquals("西安", search("Xi’an").first().zh)
        assertEquals("西安", search("XIAN").first().zh)
        assertEquals("圣保罗", search("sao-paulo").first().zh)
        assertEquals("香港", search("hong   kong").first().zh)
        assertEquals("东京", search("Ｔｏｋｙｏ").first().zh)
        assertEquals("乌鲁木齐", search("Ürümqi").first().zh)
    }

    @Test
    fun emptyAndUnknownQueriesClearSuggestions() {
        for (query in listOf("", "    ", ".", "-", "市", "not-a-city", "1234567")) {
            assertTrue(search(query).isEmpty())
        }
    }

    @Test
    fun allCentersAreValidDistinctAndSearchableInBothLanguages() {
        val cities = ('a'..'z').flatMap { search(it.toString()) }.distinct()
        assertTrue(cities.size >= 100)
        for (city in cities) {
            assertTrue(CoordinateConverter.isValidCoordinate(city.lat, city.lng))
            assertEquals(city, search(city.zh).first())
            assertEquals(city, search(city.en).first())
        }
    }
}
