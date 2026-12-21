package com.qalvinahmad.mobileserver.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test
    fun announces_each_version_once() {
        assertTrue(UpdateChecker.shouldAnnounce("v0.10.0", ""))
        assertFalse(UpdateChecker.shouldAnnounce("v0.10.0", "v0.10.0"))
        assertTrue(UpdateChecker.shouldAnnounce("v0.10.1", "v0.10.0"))
        // Versions compare as numbers, not text.
        assertTrue(UpdateChecker.shouldAnnounce("v0.10.0", "v0.9.0"))
        assertFalse(UpdateChecker.shouldAnnounce("v0.9.0", "v0.10.0"))
    }
}
