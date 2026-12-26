// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.FutureTask
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Rebinding a row drops its previous request. A fast scroll cannot build an unbounded queue. */
internal class IconLoader(capacity: Int = 48) : AutoCloseable {
    private val executor = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(capacity),
        { task -> Thread(task, "MistCompass-IconLoader").apply { isDaemon = true } },
        { task, pool ->
            if (!pool.isShutdown) {
                (pool.queue.poll() as? FutureTask<*>)?.cancel(false)
                pool.execute(task)
            } else {
                (task as FutureTask<*>).cancel(false)
            }
        }
    )

    fun load(action: () -> Unit): FutureTask<Unit> {
        val task = FutureTask { action() }
        executor.execute(task)
        return task
    }

    fun cancel(task: FutureTask<Unit>?) {
        if (task == null) return
        task.cancel(false)
        executor.remove(task)
    }

    override fun close() {
        executor.shutdownNow().forEach { (it as FutureTask<*>).cancel(false) }
    }
}
