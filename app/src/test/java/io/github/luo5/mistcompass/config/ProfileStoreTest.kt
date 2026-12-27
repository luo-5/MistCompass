// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import org.junit.Assert.*
import org.junit.Test
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig

class ProfileStoreTest {
    private var raw: String? = null
    private val store = ProfileStore({ raw }, { raw = it; true })

    @Test fun crudKeepsSeparateProfilesAndNeverArmsSimulation() {
        store.save(" one ", MockConfig(enabled = true))
        store.save("two", MockConfig(inputLat = 1.0))
        store.rename("one", "three")
        assertFalse(store.list().getValue("three").enabled)
        store.delete("two")
        assertEquals(setOf("three"), store.list().keys)
        store.restore(BackupCodec.encode(mapOf("four" to MockConfig())).toByteArray())
        assertEquals(2, store.list().size)
    }

    @Test fun invalidEditAndImportPreservePriorData() {
        store.save("one", MockConfig())
        store.save("two", MockConfig())
        val before = raw
        assertThrows(IllegalArgumentException::class.java) { store.rename("one", "two") }
        assertThrows(IllegalArgumentException::class.java) { store.save(" ", MockConfig()) }
        assertThrows(IllegalArgumentException::class.java) { store.restore("oops".toByteArray()) }
        assertEquals(before, raw)
    }

    @Test fun corruptedStorageRecoversGracefullyInsteadOfLockingOutEdits() {
        raw = "{corrupted-json"
        assertTrue(store.list().isEmpty())
        store.save("recovered", MockConfig(inputLat = 31.2))
        assertEquals(setOf("recovered"), store.list().keys)
    }
}
