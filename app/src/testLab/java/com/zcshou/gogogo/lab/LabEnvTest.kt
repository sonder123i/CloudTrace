package com.zcshou.gogogo.lab

import org.junit.Assert.*
import org.junit.Test

class LabEnvTest {
    private fun full() = LabEnv(
        root = true, zygisk = true, lsposed = true, lsposedActive = true,
        moduleRegistered = true, moduleEnabled = true,
        scope = setOf(LabQuickRun.TARGET_WORLD),
        mockAllowed = true, targets = listOf(LabQuickRun.TARGET_WORLD), hookSeen = true,
    )

    @Test fun readyOnlyWhenEverythingPasses() {
        assertTrue(full().ready)
        assertFalse(full().copy(root = false).ready)
        assertFalse(full().copy(zygisk = false).ready)
        assertFalse(full().copy(lsposedActive = false).ready)
        assertFalse(full().copy(moduleEnabled = false).ready)
        assertFalse(full().copy(mockAllowed = false).ready)
        assertFalse(full().copy(targets = emptyList()).ready)
    }

    @Test fun scopeMustCoverEveryInstalledTarget() {
        val two = full().copy(targets = listOf(LabQuickRun.TARGET_WORLD, LabQuickRun.TARGET_LEPAO))
        assertFalse(two.scopeReady)
        assertFalse(two.ready)
        assertTrue(two.copy(scope = setOf(LabQuickRun.TARGET_WORLD, LabQuickRun.TARGET_LEPAO)).scopeReady)
    }
}
