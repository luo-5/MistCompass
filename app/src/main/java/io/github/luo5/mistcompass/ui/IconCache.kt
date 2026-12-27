// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

/** Confined to the picker UI thread. The size limit counts actual bitmap allocation bytes. */
internal class IconCache<T>(
    private val maxEntries: Int = 96,
    private val maxBytes: Int = 4 * 1024 * 1024,
    private val sizeOf: (T) -> Int
) {
    private val icons = LinkedHashMap<String, T>(16, 0.75f, true)
    private var bytes = 0L

    init {
        require(maxEntries > 0 && maxBytes > 0)
    }

    operator fun get(pkg: String): T? = icons[pkg]

    operator fun set(pkg: String, icon: T) {
        val cost = sizeOf(icon)
        if (cost !in 1..maxBytes) return
        icons.put(pkg, icon)?.let { bytes -= sizeOf(it) }
        bytes += cost
        while (bytes > maxBytes || icons.size > maxEntries) {
            val iterator = icons.values.iterator()
            bytes -= sizeOf(iterator.next())
            iterator.remove()
        }
    }

    fun clear() {
        icons.clear()
        bytes = 0L
    }
}
