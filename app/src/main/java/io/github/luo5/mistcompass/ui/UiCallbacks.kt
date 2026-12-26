// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

/**
 * Serialize enqueue and shutdown. Closing on the UI thread removes pending deliveries and
 * prevents an in-flight worker from posting a new one just after the handler was cleared.
 */
internal class UiCallbacks(
    private val enqueue: (Runnable) -> Unit,
    private val clear: () -> Unit
) : AutoCloseable {
    @Volatile
    var closed = false
        private set

    @Synchronized
    fun post(action: () -> Unit) {
        if (!closed) enqueue(Runnable { if (!closed) action() })
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        clear()
    }
}
