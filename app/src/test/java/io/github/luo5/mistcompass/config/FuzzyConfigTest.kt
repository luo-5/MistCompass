// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import org.junit.Assert.*
import org.junit.Test

class FuzzyConfigTest {
    @Test fun onlyEnhancedModeCanUseRealInput() {
        val draft = MockConfig(fuzzyMode = "GRID_QUANTIZE", fuzzyRadius = -1L, fuzzySalt = -10L, routeEnabled = true)
        assertEquals("", ConfigManager.normalizeConfig(draft).fuzzyMode)
        val cfg = ConfigManager.normalizeConfig(draft.copy(workMode = WorkMode.LSPOSED))
        assertEquals("GRID_QUANTIZE", cfg.fuzzyMode)
        assertFalse(cfg.routeEnabled)
        assertEquals(1000L, cfg.fuzzyRadius)
        assertEquals(0L, cfg.fuzzySalt)
        assertEquals("", ConfigManager.normalizeConfig(cfg.copy(fuzzyMode = "bad")).fuzzyMode)
    }

    @Test fun backupsKeepPreferenceButDiscardSalt() {
        val cfg = MockConfig(workMode = WorkMode.LSPOSED, fuzzyMode = "CIRCLE_ANCHOR", fuzzyRadius = 3000, fuzzySalt = 42)
        val decoded = BackupCodec.decode(BackupCodec.encode(mapOf("test" to cfg)).toByteArray()).items.getValue("test")
        assertEquals(3000L, decoded.fuzzyRadius)
        assertEquals("CIRCLE_ANCHOR", decoded.fuzzyMode)
        assertEquals(0L, decoded.fuzzySalt)
    }
}
