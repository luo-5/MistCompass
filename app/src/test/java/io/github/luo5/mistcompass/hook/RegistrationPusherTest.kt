// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.hook

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class RegistrationPusherTest {
    private fun awaitIdle(pusher: RegistrationPusher<*>) {
        val start = System.nanoTime()
        while (pusher.running && System.nanoTime() - start < TimeUnit.SECONDS.toNanos(5)) Thread.sleep(5)
        assertFalse(pusher.running)
    }

    @Test fun lastUnregistrationCancelsDelayedTasksImmediately() {
        val pusher = RegistrationPusher<Int>(60_000L) { _, _, _ -> error("unexpected dispatch") }
        val a = Any()
        val b = Any()
        try {
            pusher.activate(a, 1)
            pusher.activate(a, 2)
            pusher.activate(b, 3)
            pusher.deactivate(a)
            assertTrue(pusher.running)
            pusher.deactivate(b)
            assertFalse(pusher.running)
        } finally {
            pusher.stop()
        }
    }

    @Test fun staleDeliveryCannotRemoveOrRescheduleItsReplacement() {
        val target = Any()
        val oldStarted = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val oldFinished = CountDownLatch(1)
        val obsolete = AtomicBoolean(false)
        val calls = AtomicInteger()
        val pusher = RegistrationPusher<Int>(0L) { _, generation, current ->
            if (generation == 1) {
                oldStarted.countDown()
                resume.await(5, TimeUnit.SECONDS)
                obsolete.set(!current())
                oldFinished.countDown()
                RegistrationPusher.STOP_ALL
            } else {
                calls.incrementAndGet()
                null
            }
        }
        try {
            pusher.activate(target, 1)
            assertTrue(oldStarted.await(5, TimeUnit.SECONDS))
            pusher.deactivate(target)
            pusher.activate(target, 2)
            resume.countDown()
            assertTrue(oldFinished.await(5, TimeUnit.SECONDS))
            awaitIdle(pusher)
            assertTrue(obsolete.get())
            assertEquals(1, calls.get())
        } finally {
            resume.countDown()
            pusher.stop()
        }
    }

    @Test fun disabledConfigurationRetiresAllPendingRegistrations() {
        val start = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val calls = AtomicInteger()
        val primary = Any()
        val other = Any()
        val pusher = RegistrationPusher<Int>(0L) { _, _, _ ->
            calls.incrementAndGet()
            start.countDown()
            resume.await(5, TimeUnit.SECONDS)
            RegistrationPusher.STOP_ALL
        }
        try {
            pusher.activate(primary, 1)
            assertTrue(start.await(5, TimeUnit.SECONDS))
            pusher.activate(other, 2)
            resume.countDown()
            awaitIdle(pusher)
            assertEquals(1, calls.get())
        } finally {
            resume.countDown()
            pusher.stop()
        }
    }

    @Test fun singleShotAndFailedCallbacksAreNotRetried() {
        val calls = AtomicInteger()
        val target = Any()
        val pusher = RegistrationPusher<Boolean>(0L) { _, fail, _ ->
            calls.incrementAndGet()
            if (fail) error("delivery failed")
            null
        }
        try {
            pusher.activate(target, false)
            awaitIdle(pusher)
            pusher.activate(target, true)
            awaitIdle(pusher)
            assertEquals(2, calls.get())
        } finally {
            pusher.stop()
        }
    }

    @Test fun nextNativeFixRearmsAContinuousListenerAfterDisableWithoutDuplicates() {
        val target = Any()
        val resumed = AtomicInteger()
        val first = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val pusher = RegistrationPusher<Boolean>(0L) { _, enabled, _ ->
            when {
                !enabled -> RegistrationPusher.STOP_ALL
                resumed.incrementAndGet() == 1 -> {
                    first.countDown()
                    resume.await(5, TimeUnit.SECONDS)
                    1L
                }
                else -> null
            }
        }
        try {
            pusher.activate(target, false)
            awaitIdle(pusher)
            assertEquals(0, resumed.get())
            pusher.resumeContinuous(target, false, 1, { true }) { true }
            assertTrue(first.await(5, TimeUnit.SECONDS))
            pusher.resumeContinuous(target, false, 1, { true }) { error("duplicate activation") }
            resume.countDown()
            awaitIdle(pusher)
            assertEquals(2, resumed.get())
        } finally {
            resume.countDown()
            pusher.stop()
        }
    }

    @Test fun oneShotInactiveAndUnusableListenersCannotWakeTheExecutor() {
        val target = Any()
        val pusher = RegistrationPusher<Int> { _, _, _ -> error("unexpected delivery") }
        try {
            pusher.resumeContinuous(target, true, 500, { true }) { error("single shot") }
            pusher.resumeContinuous(target, false, 500, { false }) { error("not active") }
            pusher.resumeContinuous(target, false, 500, { true }) { null }
            assertFalse(pusher.running)
        } finally {
            pusher.stop()
        }
    }
}
