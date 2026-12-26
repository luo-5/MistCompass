// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.hook

import io.github.luo5.mistcompass.util.SafeReflection
import java.lang.ref.WeakReference
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * One cancellable task per active registration. Delivery runs outside the lock because
 * a Binder callback may synchronously unregister or replace its own listener.
 */
internal class RegistrationPusher<T : Any>(
    private val firstDelayMs: Long = 200L,
    private val deliver: (Any, T, isCurrent: () -> Boolean) -> Long?
) {
    private class Ticket<T>(target: Any, val data: T) {
        val ref = WeakReference(target)
        var task: ScheduledFuture<*>? = null
    }

    private val entries = HashMap<Int, Ticket<T>>()
    private var executor: ScheduledThreadPoolExecutor? = null
    val running: Boolean get() = synchronized(this) { executor != null }

    /** A live platform listener can outlast an entire disabled session. Use the next
     * native fix as the wake-up signal without keeping an idle executor around. */
    fun resumeContinuous(
        target: Any, singleShot: Boolean, intervalMs: Long,
        isActive: () -> Boolean, data: () -> T?
    ) {
        if (singleShot || intervalMs <= 0L) return
        synchronized(this) {
            if (entries[System.identityHashCode(target)]?.ref?.get() != null) return
        }
        if (!isActive()) return
        activate(target, data() ?: return, intervalMs)
    }

    @Synchronized
    fun activate(target: Any, data: T, delayMs: Long = firstDelayMs) {
        val key = System.identityHashCode(target)
        val previous = entries[key]
        // Ignore duplicate activations and avoid replacing an unrelated live object on a hash collision.
        if (previous?.ref?.get() != null) return
        previous?.task?.cancel(false)
        val ticket = Ticket(target, data)
        entries[key] = ticket
        schedule(key, ticket, delayMs)
    }

    @Synchronized
    fun deactivate(target: Any) {
        val key = System.identityHashCode(target)
        val ticket = entries[key] ?: return
        if (ticket.ref.get() === target) remove(key)
    }

    private fun remove(key: Int) {
        entries.remove(key)?.task?.cancel(false)
        if (entries.isEmpty()) stop()
    }

    @Synchronized
    fun stop() {
        entries.clear()
        executor?.shutdown()
        executor = null
    }

    private fun schedule(key: Int, ticket: Ticket<T>, delay: Long) {
        try {
            val pool = executor ?: ScheduledThreadPoolExecutor(1) { task ->
                Thread(task, "MistCompass-Pusher").apply { isDaemon = true }
            }.apply {
                removeOnCancelPolicy = true
                setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
                executor = this
            }
            ticket.task = pool.schedule({ dispatch(key, ticket) }, delay, TimeUnit.MILLISECONDS)
        } catch (failure: Throwable) {
            remove(key)
            SafeReflection.logError("Location push scheduling failed", failure)
        }
    }

    private fun dispatch(key: Int, ticket: Ticket<T>) {
        fun current() = synchronized(this) { entries[key] === ticket }
        var next: Long? = null
        SafeReflection.safeRun("LocationHooker.push") {
            val target = ticket.ref.get() ?: return@safeRun
            if (current()) next = deliver(target, ticket.data, ::current)
        }
        synchronized(this) {
            if (!current()) return
            val delay = next
            when {
                delay == STOP_ALL -> stop()
                delay == null || delay <= 0L -> remove(key)
                else -> schedule(key, ticket, delay)
            }
        }
    }

    companion object {
        const val STOP_ALL = -1L
    }
}
