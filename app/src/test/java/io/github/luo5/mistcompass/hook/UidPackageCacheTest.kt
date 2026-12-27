// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.hook

import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.RestrictedPackages
import io.github.luo5.mistcompass.util.HookLogThrottle
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class UidPackageCacheTest {
    @Test fun fullUidEntriesExpireAndLeastRecentlyUsedIsEvicted() {
        val cache = UidPackageCache(2)
        val a = setOf("org.example.owner")
        val b = setOf("org.example.work")
        assertEquals(a, cache.get(10000, 0) { a })
        assertEquals(b, cache.get(110000, 0) { b })
        assertEquals(a, cache.get(10000, 1) { error("cache miss") })
        cache.get(20000, 1) { b }
        assertEquals(a, cache.get(10000, 9999) { error("cache miss") })
        assertEquals(emptySet<String>(), cache.get(110000, 9999) { emptySet() })
        assertEquals(b, cache.get(10000, 10000) { b })
        assertTrue(cache.get(110000, 11998) { error("negative cache miss") }.isEmpty())
        assertEquals(a, cache.get(110000, 11999) { a })
        assertEquals(2, cache.size)
    }

    @Test fun staleCompletionCannotOverwriteANewerUidMapping() {
        val cache = UidPackageCache()
        val first = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor()
        try {
            val pending = worker.submit<Set<String>> {
                cache.get(10000, 1) {
                    first.countDown()
                    check(resume.await(5, TimeUnit.SECONDS))
                    setOf("org.example.old")
                }
            }
            assertTrue(first.await(5, TimeUnit.SECONDS))
            val replacement = setOf("org.example.replacement")
            assertEquals(replacement, cache.get(10000, 2) { replacement })
            resume.countDown()
            assertTrue(pending.get(5, TimeUnit.SECONDS).isEmpty())
            assertEquals(replacement, cache.get(10000, 3) { error("cache miss") })
        } finally {
            resume.countDown()
            worker.shutdown()
        }
    }

    @Test fun concurrentEvictionIsBoundedAndOnlyOneThreadClaimsEachLogInterval() {
        val cache = UidPackageCache(32)
        val logs = HookLogThrottle(2)
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        try {
            val workers = List(8) { thread ->
                pool.submit<Boolean> {
                    check(start.await(5, TimeUnit.SECONDS))
                    val claimed = logs.acquire("location", 0, 5000)
                    repeat(2000) { round ->
                        val uid = 10000 + (thread + round) % 128
                        val expected = setOf("org.example.app$uid")
                        assertEquals(expected, cache.get(uid, 1) { expected })
                        assertTrue(cache.size <= 32)
                    }
                    claimed
                }
            }
            start.countDown()
            assertEquals(1, workers.count { it.get(10, TimeUnit.SECONDS) })
            assertEquals(32, cache.size)
            assertFalse(logs.acquire("location", 4999, 5000))
            assertTrue(logs.acquire("location", 5000, 5000))
            assertTrue(logs.acquire("cell", 5000, 5000))
            assertFalse(logs.acquire("location", 5001, 5000))
            assertTrue(logs.acquire("wifi", 5001, 5000))
            assertTrue(logs.acquire("cell", 5002, 5000))
            assertTrue(logs.acquire("cell", 1, 5000))
        } finally {
            start.countDown()
            pool.shutdown()
        }
    }

    @Test fun binderOnlyQueriesRecheckUidReuseAndRefreshNamedCallersImmediately() {
        val config = ConfigManager.MockConfig(
            enabled = true, globalMode = true, workMode = ConfigManager.WorkMode.LSPOSED
        )
        val cache = UidPackageCache()
        val name = "org.example.valid"
        val original = setOf(name)
        val uid = 10000
        val work = 110000
        cache.get(uid, 0) { original }
        cache.get(work, 0) { original }
        val shared = original + RestrictedPackages.ALL.first()
        val changed = cache.get(uid, 1, binderOnly = true) { shared }
        assertEquals(shared, changed)
        assertNull(PackageUidResolver.evaluateEffective(uid, null, changed, config))
        assertEquals(shared, cache.get(uid, 2) { error("cache miss") })
        assertEquals(original, cache.get(work, 2) { error("different user") })

        val missing = cache.get(uid, 3, binderOnly = true) { emptySet() }
        assertTrue(missing.isEmpty())
        assertNull(PackageUidResolver.evaluateEffective(uid, null, missing, config))
        assertTrue(cache.get(uid, 4) { error("negative cache miss") }.isEmpty())
        val restored = cache.get(uid, 5, binderOnly = true) { original }
        assertSame(config, PackageUidResolver.evaluateEffective(uid, null, restored, config))
    }

    @Test fun conflictingAnswersInOneClockTickCannotPublishAnUnverifiedIdentity() {
        val cache = UidPackageCache()
        val uid = 110000
        cache.get(uid, 1) { setOf("org.example.former") }
        assertTrue(cache.get(uid, 1, binderOnly = true) { setOf("org.example.new") }.isEmpty())
        assertTrue(cache.get(uid, 2) { error("cache miss") }.isEmpty())
    }
}
