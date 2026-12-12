package com.qalvinahmad.mobileserver.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoStartTest {

    @Test
    fun `restarts only a server that was running, with the setting on`() {
        assertEquals(AfterInterruption.RESTART, AutoStart.decide(wasRunning = true, enabled = true, stoppedByUser = false))
        assertEquals(AfterInterruption.REPORT, AutoStart.decide(wasRunning = true, enabled = false, stoppedByUser = false))
        assertEquals(AfterInterruption.NOTHING, AutoStart.decide(wasRunning = false, enabled = true, stoppedByUser = false))
    }

    @Test
    fun `a force stop by the user is not undone`() {
        assertEquals(AfterInterruption.REPORT, AutoStart.decide(wasRunning = true, enabled = true, stoppedByUser = true))
    }

    @Test
    fun `only exits of the last run count`() {
        assertTrue(AutoStart.stoppedByUser(listOf(ProcessExit(200, byUser = true)), startedAt = 100))
        assertFalse(AutoStart.stoppedByUser(listOf(ProcessExit(50, byUser = true)), startedAt = 100))
        assertFalse(AutoStart.stoppedByUser(listOf(ProcessExit(200, byUser = false)), startedAt = 100))
        assertFalse(AutoStart.stoppedByUser(emptyList(), startedAt = 100))
    }

    @Test
    fun `the alert says whether the server is back`() {
        val back = AutoStart.wentDownAlert(restarted = true)
        assertEquals(AlertLevel.WARNING, back.level)
        assertTrue(back.title.contains("started again"))
        val down = AutoStart.wentDownAlert(restarted = false)
        assertEquals(AlertLevel.CRITICAL, down.level)
        assertTrue(down.detail.contains("Open the app"))
    }
}
