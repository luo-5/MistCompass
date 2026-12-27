// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class UiCallbacksTest {
    @Test fun closeClearsPendingCallbacksAndRejectsLateWorkerResults() {
        val pending = mutableListOf<Runnable>()
        var clears = 0
        var delivered = 0
        val callbacks = UiCallbacks({ pending.add(it) }, { clears++; pending.clear() })
        callbacks.post { delivered++ }
        pending.removeAt(0).run()
        assertEquals(1, delivered)
        assertFalse(callbacks.closed)
        callbacks.post { delivered++ }
        val dequeued = pending.removeAt(0)
        callbacks.post { delivered++ }
        callbacks.close()
        callbacks.close()
        callbacks.post { delivered++ }
        dequeued.run()
        assertTrue(callbacks.closed)
        assertEquals(1, clears)
        assertEquals(1, delivered)
        assertTrue(pending.isEmpty())
    }

    @Test fun concurrentPostCannotOutliveCleanup() {
        val entered = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val pending = mutableListOf<Runnable>()
        val callbacks = UiCallbacks({
            entered.countDown()
            unblock.await(5, TimeUnit.SECONDS)
            pending.add(it)
        }, pending::clear)
        val worker = Thread { callbacks.post { error("unexpected delivery") } }
        worker.start()
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val shutdown = Thread { callbacks.close() }
        shutdown.start()
        unblock.countDown()
        worker.join(5000)
        shutdown.join(5000)
        assertTrue(callbacks.closed)
        assertTrue(pending.isEmpty())
    }
}
