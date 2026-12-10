package com.androidharness.app.data.env

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendCapabilitiesTest {
    private val base = BackendInputs(
        env = EnvState.NotInstalled, externalTermuxInstalled = false,
        shizuku = ShizukuState.NOT_INSTALLED, service = UserServiceState.NOT_BOUND, privilegedUid = null,
        wirelessPaired = false, wirelessConnected = false, wirelessActive = false,
        rootReady = false, rootStatusLabel = "Off", rootDenied = false, rootUnavailable = false,
        rootProvider = null, paused = false,
    )

    private fun row(i: BackendInputs, id: String) = BackendCapabilities.build(i).single { it.id == id }

    @Test fun `lists every backend in shell order and the app shell is always ready`() {
        val rows = BackendCapabilities.build(base)
        assertEquals(listOf("shell", "linux", "shizuku", "wireless_adb", "root"), rows.map { it.id })
        assertEquals(CapabilityLevel.READY, rows.first().level)
    }

    @Test fun `linux environment states map to levels with a next step when action is needed`() {
        assertEquals(CapabilityLevel.READY, row(base.copy(env = EnvState.Ready), "linux").level)
        val missing = row(base, "linux")
        assertEquals(CapabilityLevel.NEEDS_ACTION, missing.level)
        assertNotNull(missing.nextStep)
        val failed = row(base.copy(env = EnvState.Failed("x".repeat(500))), "linux")
        assertEquals(CapabilityLevel.UNAVAILABLE, failed.level)
        assertTrue("failure text is bounded", failed.status.length < 160)
        assertEquals(CapabilityLevel.NEEDS_ACTION, row(base.copy(env = EnvState.Installing(1, 3, "git")), "linux").level)
    }

    @Test fun `external termux app is reported without being treated as the built in environment`() {
        val r = row(base.copy(env = EnvState.Ready, externalTermuxInstalled = true), "linux")
        assertEquals(CapabilityLevel.READY, r.level)
        assertTrue(r.status.contains("Termux app also installed"))
    }

    @Test fun `shizuku is ready only when granted and the service is bound`() {
        assertEquals(CapabilityLevel.UNAVAILABLE, row(base, "shizuku").level)
        assertEquals(CapabilityLevel.NEEDS_ACTION, row(base.copy(shizuku = ShizukuState.NOT_RUNNING), "shizuku").level)
        assertEquals(CapabilityLevel.NEEDS_ACTION, row(base.copy(shizuku = ShizukuState.RUNNING_NO_PERMISSION), "shizuku").level)
        assertEquals(CapabilityLevel.NEEDS_ACTION, row(base.copy(shizuku = ShizukuState.GRANTED), "shizuku").level)
        assertEquals(CapabilityLevel.UNAVAILABLE,
            row(base.copy(shizuku = ShizukuState.GRANTED, service = UserServiceState.BIND_FAILED), "shizuku").level)
        val ready = row(base.copy(shizuku = ShizukuState.GRANTED, service = UserServiceState.COMPAT_READY, privilegedUid = 2000), "shizuku")
        assertEquals(CapabilityLevel.READY, ready.level)
        assertTrue(ready.status.contains("UID 2000"))
        assertTrue(ready.status.contains("compatibility"))
        assertNull(ready.nextStep)
    }

    @Test fun `wireless adb distinguishes unpaired, paired and connected`() {
        assertEquals("Not paired", row(base, "wireless_adb").status)
        assertEquals(CapabilityLevel.NEEDS_ACTION, row(base.copy(wirelessPaired = true), "wireless_adb").level)
        assertEquals(CapabilityLevel.READY, row(base.copy(wirelessPaired = true, wirelessConnected = true, wirelessActive = true), "wireless_adb").level)
        assertTrue(row(base.copy(wirelessConnected = true), "wireless_adb").status.contains("Shizuku is the active"))
    }

    @Test fun `root reports denial, absence and pause without suggesting a bypass`() {
        val ready = row(base.copy(rootReady = true, rootProvider = "Magisk", paused = true), "root")
        assertEquals(CapabilityLevel.READY, ready.level)
        assertTrue(ready.status.contains("Magisk"))
        assertTrue(ready.status.contains("paused"))
        val denied = row(base.copy(rootDenied = true), "root")
        assertEquals(CapabilityLevel.UNAVAILABLE, denied.level)
        assertTrue(denied.nextStep!!.contains("root manager"))
        assertEquals(CapabilityLevel.UNAVAILABLE, row(base.copy(rootUnavailable = true), "root").level)
        assertTrue(row(base, "root").status.startsWith("Off"))
    }

    @Test fun `summary has one line per backend with next steps`() {
        val text = BackendCapabilities.summary(BackendCapabilities.build(base))
        val lines = text.lines()
        assertEquals("Backend capabilities:", lines.first())
        assertEquals(6, lines.size)
        assertTrue(lines[1].startsWith("- App shell: ready"))
        assertTrue(text.contains("Next: Install it"))
    }
}
