// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.config

import android.content.Context
import io.github.luo5.mistcompass.config.ConfigManager.MockConfig

/** Each edit is validated as a whole before replacing the private catalog. */
class ProfileStore(private val read: () -> String?, private val write: (String) -> Boolean) {
    companion object {
        private val STORE_LOCK = Any()

        fun open(context: Context): ProfileStore {
            val prefs = context.getSharedPreferences("profiles", Context.MODE_PRIVATE)
            return ProfileStore({ prefs.getString("items", null) }, { prefs.edit().putString("items", it).commit() })
        }
    }

    fun list(): Map<String, MockConfig> = synchronized(STORE_LOCK) {
        val raw = runCatching { read() }.getOrNull() ?: return@synchronized emptyMap()
        // Recover cleanly to empty map if stored preferences were corrupted or truncated.
        runCatching { BackupCodec.decode(raw.toByteArray()).items }.getOrElse { emptyMap() }
    }

    private fun replace(items: Map<String, MockConfig>) {
        check(write(BackupCodec.encode(items)))
    }

    fun save(name: String, draft: MockConfig) = synchronized(STORE_LOCK) {
        replace(list() + (name.trim() to draft))
    }

    fun rename(old: String, name: String) = synchronized(STORE_LOCK) {
        val items = list()
        val key = name.trim()
        require(key == old || key !in items)
        replace(items - old + (key to items.getValue(old)))
    }

    fun delete(name: String) = synchronized(STORE_LOCK) {
        replace(list() - name)
    }

    fun restore(data: ByteArray): BackupCodec.Result = synchronized(STORE_LOCK) {
        val result = BackupCodec.decode(data)
        replace(list() + result.items)
        result
    }
}
