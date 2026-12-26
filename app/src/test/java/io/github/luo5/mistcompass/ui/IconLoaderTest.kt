// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class IconLoaderTest {
    @Test fun scrollingKeepsOnlyTheNewestPendingRows() {
        val blocked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val seen = mutableListOf<Int>()
        IconLoader(2).use { loader ->
            loader.load {
                blocked.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
            assertTrue(blocked.await(5, TimeUnit.SECONDS))
            val requests = (1..100).map { id -> loader.load { seen.add(id) } }
            assertTrue(requests.take(98).all { it.isCancelled })
            release.countDown()
            requests.last().get(5, TimeUnit.SECONDS)
            assertEquals(listOf(99, 100), seen)
        }
    }

    @Test fun recyclingAndDismissalPreventStaleWork() {
        val blocked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val loader = IconLoader(2)
        try {
            loader.load {
                blocked.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
            assertTrue(blocked.await(5, TimeUnit.SECONDS))
            val recycled = loader.load { error("recycled row") }
            loader.cancel(recycled)
            assertTrue(recycled.isCancelled)
            val pending = loader.load { error("detached row") }
            loader.close()
            assertTrue(pending.isCancelled)
            assertTrue(loader.load { error("dismissed picker") }.isCancelled)
        } finally {
            release.countDown()
            loader.close()
        }
    }
}
