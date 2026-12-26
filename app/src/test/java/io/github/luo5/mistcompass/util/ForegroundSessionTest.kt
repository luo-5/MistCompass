// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundSessionTest {
    private val events = mutableListOf<String>()
    private var locationGranted = true
    private var permitted = true
    private var available = true
    private var failure = ""

    private fun action(name: String) {
        events += name
        if (name == failure) throw SecurityException()
    }

    private fun newSession() = ForegroundSession(
        canPromote = { action("location"); locationGranted },
        authorized = { action("check"); permitted },
        acquire = { action("reserve"); available },
        promote = { action("foreground") },
        attach = { action("attach") },
        publish = { action(if (it) "running" else "stopped") },
        detach = { action("detach") },
        release = { action("release") },
        demote = { action("remove") }
    )

    @Test
    fun repeatedStartChecksPermissionWithoutAttachingTwiceAndCloseIsTerminal() {
        val service = newSession()
        assertTrue(service.start())
        assertTrue(service.start())
        assertTrue(service.running)
        service.close()
        service.close()
        assertFalse(service.verify())
        assertFalse(service.start())
        assertFalse(service.running)
        assertEquals(listOf(
            "location", "foreground", "check", "reserve", "attach", "running",
            "location", "foreground", "check",
            "detach", "release", "remove", "stopped",
            "location", "foreground", "remove"
        ), events)
    }

    @Test
    fun deniedPermissionOrBusySimulationNeverAttachesOrReleasesAnotherReservation() {
        permitted = false
        assertFalse(newSession().start())
        assertEquals(listOf("location", "foreground", "check", "remove", "stopped"), events)
        events.clear()
        permitted = true
        available = false
        assertFalse(newSession().start())
        assertEquals(listOf("location", "foreground", "check", "reserve", "remove", "stopped"), events)
    }

    @Test
    fun promotionAndPartialAttachmentFailuresReleaseOnlyOwnedResources() {
        failure = "foreground"
        assertFalse(newSession().start())
        assertEquals(listOf("location", "foreground", "remove", "stopped"), events)
        events.clear()
        failure = "attach"
        val service = newSession()
        assertFalse(service.start())
        service.close()
        assertEquals(listOf("location", "foreground", "check", "reserve", "attach",
            "detach", "release", "remove", "stopped"), events)
    }

    @Test
    fun revocationOrFailedWatchdogCheckCleansUpBeforeAnotherFixCanArrive() {
        for (deniedBy in listOf("", "check", "detach", "remove")) {
            failure = ""
            permitted = true
            val service = newSession()
            assertTrue(service.start())
            events.clear()
            permitted = false
            failure = deniedBy
            assertFalse(service.verify())
            assertFalse(service.verify())
            assertFalse(service.running)
            service.close()
            assertEquals(listOf("check", "detach", "release", "remove", "stopped"), events)
        }
    }

    @Test
    fun missingLocationPermissionIsTheOnlyPrePromotionGateForRecording() {
        locationGranted = false
        assertFalse(newSession().start())
        assertEquals(listOf("location", "stopped"), events)
        events.clear()
        locationGranted = true
        val service = newSession()
        assertTrue(service.start())
        locationGranted = false
        events.clear()
        assertFalse(service.start())
        assertEquals(listOf("location", "detach", "release", "remove", "stopped"), events)
    }

    @Test
    fun duplicateRefreshFailureReleasesAnExistingGuardExactlyOnce() {
        val service = newSession()
        assertTrue(service.start())
        events.clear()
        failure = "foreground"
        assertFalse(service.start())
        service.close()
        assertEquals(listOf("location", "foreground", "detach", "release", "remove", "stopped"), events)
    }

    @Test
    fun overlayAlwaysPromotesBeforeValidationAndNeverReattachesAfterClose() {
        val service = ForegroundSession(
            authorized = { action("overlayPermission"); permitted },
            promote = { action("foreground") },
            attach = { action("window") },
            detach = { action("detach") },
            demote = { action("remove") },
            publish = { action(if (it) "running" else "stopped") }
        )
        assertTrue(service.start())
        assertTrue(service.start())
        permitted = false
        assertFalse(service.start())
        assertFalse(service.start())
        service.close()
        assertEquals(listOf(
            "foreground", "overlayPermission", "window", "running",
            "foreground", "overlayPermission",
            "foreground", "overlayPermission", "detach", "remove", "stopped",
            "foreground", "remove"
        ), events)
    }
}
