// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import org.junit.Assert.assertEquals
import org.junit.Test

class RecordingGuardTest {
    @Test fun recordingCannotOverlapSimulationOrProviderCleanup() {
        for (bits in 0..7) {
            assertEquals(bits == 0, RecordingGuard.available(bits and 1 != 0, bits and 2 != 0, bits and 4 != 0))
        }
    }
}
