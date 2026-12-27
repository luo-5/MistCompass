// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import io.github.luo5.mistcompass.config.ConfigManager.MockConfig
import io.github.luo5.mistcompass.config.ConfigManager.WorkMode
import org.junit.Assert.assertEquals
import org.junit.Test

class TileDecisionTest {
    @Test fun noConsentAlwaysRequiresMainActivity() {
        for (mode in WorkMode.entries) for (enabled in listOf(false, true)) {
            val cfg = MockConfig(workMode = mode, enabled = enabled)
            assertEquals(TileDecision.OPEN_APP, TileDecision.decide(cfg, false, true, false, false))
            assertEquals(TileDecision.OPEN_APP, TileDecision.decide(cfg, false, false, true, true))
        }
    }

    @Test fun standaloneReflectsServiceAndElapsedDeadline() {
        val cfg = MockConfig(enabled = true)
        assertEquals(TileDecision.STOP, TileDecision.decide(cfg, true, true, false, false))
        assertEquals(TileDecision.START, TileDecision.decide(cfg, true, false, false, false))
        assertEquals(TileDecision.START, TileDecision.decide(cfg, true, true, true, true))
        assertEquals(TileDecision.START, TileDecision.decide(cfg.copy(enabled = false), true, false, true, false))
    }

    @Test fun enhancedRequiresSharedStoreAndIgnoresStandaloneService() {
        val cfg = MockConfig(workMode = WorkMode.LSPOSED, enabled = true)
        assertEquals(TileDecision.UNAVAILABLE, TileDecision.decide(cfg, true, true, false, false))
        assertEquals(TileDecision.STOP, TileDecision.decide(cfg, true, false, true, false))
        assertEquals(TileDecision.START, TileDecision.decide(cfg, true, false, true, true))
        assertEquals(TileDecision.START, TileDecision.decide(cfg.copy(enabled = false), true, false, true, false))
    }
}
