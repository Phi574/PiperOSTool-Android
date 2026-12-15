package com.piperostool

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkSigningCompatibilityTest {
    private fun compatible(
        target: Set<String> = setOf("old"),
        history: Set<String> = target,
        current: Set<String> = setOf("old"),
        installedHistory: Set<String> = current,
        verified: Set<String> = setOf("old", "rotated"),
        targetMultiple: Boolean = false,
        installedMultiple: Boolean = false
    ) = AppUpdateRepository.signingCompatible(
        target, history, current, installedHistory, verified, targetMultiple, installedMultiple
    )

    @Test fun acceptsDeviceSelectedSignerWhenNewerSchemeAlsoExists() {
        assertTrue(compatible())
        assertTrue(compatible(target = setOf("rotated"), history = setOf("old", "rotated")))
    }

    @Test fun rejectsUnverifiedOrUnrelatedSigners() {
        assertFalse(compatible(target = setOf("unknown")))
        assertFalse(compatible(current = setOf("debug")))
        assertFalse(compatible(verified = emptySet()))
        assertFalse(compatible(target = emptySet()))
    }

    @Test fun requiresExactMatchForMultipleSigners() {
        assertTrue(compatible(target = setOf("old", "rotated"), targetMultiple = true,
            current = setOf("old", "rotated"), installedMultiple = true))
        assertFalse(compatible(targetMultiple = true))
        assertFalse(compatible(target = setOf("rotated"), history = setOf("old", "rotated"),
            targetMultiple = true, installedMultiple = true))
    }
}