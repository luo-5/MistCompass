// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.service

import java.util.concurrent.CopyOnWriteArraySet

/** In-process invalidations only. Each attached screen dispatches to its own main handler. */
internal object RuntimeChanges {
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    fun add(listener: () -> Unit) { listeners.add(listener) }
    fun remove(listener: () -> Unit) { listeners.remove(listener) }
    fun notifyUi() { listeners.forEach { it() } }
}
