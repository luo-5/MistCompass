// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

/** Service commands and callbacks are serialized on the main looper. */
internal class ForegroundSession(
    private val canPromote: () -> Boolean = { true },
    private val authorized: () -> Boolean,
    private val promote: () -> Unit,
    private val attach: () -> Unit,
    private val detach: () -> Unit,
    private val demote: () -> Unit,
    private val publish: (Boolean) -> Unit,
    private val acquire: () -> Boolean = { true },
    private val release: () -> Unit = {}
) {
    var running = false
        private set
    private var closed = false
    val isClosed: Boolean get() = closed
    private var reserved = false
    private var foreground = false
    private var attaching = false

    fun start(): Boolean {
        try {
            // Every delivered START must refresh the foreground notification, even if
            // another START or STOP already ran while this command was queued.
            check(canPromote())
            foreground = true
            promote()
            if (closed) {
                removeForeground()
                return false
            }
            if (running) return verify()
            check(authorized())
            reserved = acquire()
            check(reserved)
            // A failed registration may already have attached a listener or window.
            attaching = true
            attach()
            running = true
            publish(true)
            return true
        } catch (_: RuntimeException) {
            close()
            return false
        }
    }

    private fun removeForeground() {
        if (!foreground) return
        foreground = false
        runCatching(demote)
    }

    fun verify(): Boolean {
        if (!running) return false
        if (runCatching(authorized).getOrDefault(false)) return true
        close()
        return false
    }

    fun close() {
        if (closed) return removeForeground()
        closed = true
        running = false
        if (attaching) runCatching(detach)
        if (reserved) runCatching(release)
        removeForeground()
        publish(false)
    }
}
