package com.qalvinahmad.mobileserver.core

import com.qalvinahmad.mobileserver.core.ConditionTracker.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class ConditionTrackerTest {
    private val tracker = ConditionTracker(cooldownMs = 600)

    private fun at(now: Long, active: Boolean, raise: Long = 0, clear: Long = 0) =
        tracker.update("k", active, now, raise, clear)

    @Test
    fun `announces an outage once and its end once`() {
        assertEquals(Kind.RAISED, at(0, true).kind)
        assertEquals(Kind.NONE, at(50, true).kind)
        assertEquals(ConditionTracker.Change(Kind.CLEARED, 80), at(80, false))
        assertEquals(Kind.NONE, at(90, false).kind)
    }

    @Test
    fun `ignores a blip shorter than the hold time`() {
        assertEquals(Kind.NONE, at(0, true, raise = 20).kind)
        assertEquals(Kind.NONE, at(10, false, raise = 20).kind)
        assertEquals(Kind.NONE, at(25, true, raise = 20).kind)
        assertEquals(Kind.RAISED, at(45, true, raise = 20).kind)
    }

    @Test
    fun `a short recovery does not end the outage`() {
        at(0, true, clear = 20)
        assertEquals(Kind.NONE, at(10, false, clear = 20).kind)
        assertEquals(Kind.NONE, at(20, true, clear = 20).kind)
        assertEquals(Kind.NONE, at(100, false, clear = 20).kind)
        assertEquals(ConditionTracker.Change(Kind.CLEARED, 100), at(120, false, clear = 20))
    }

    @Test
    fun `flapping stays quiet during the cooldown, then is announced if still bad`() {
        assertEquals(Kind.RAISED, at(0, true).kind)
        assertEquals(Kind.CLEARED, at(10, false).kind)
        assertEquals(Kind.NONE, at(20, true).kind)
        assertEquals(Kind.NONE, at(599, true).kind)
        assertEquals(Kind.RAISED, at(600, true).kind)
    }

    @Test
    fun `forgetting drops the outage without a recovery message`() {
        at(0, true)
        tracker.forget("k")
        assertEquals(Kind.NONE, at(10, false).kind)
    }

    @Test
    fun `retain only touches its own prefix`() {
        tracker.update("a:1", true, 0)
        tracker.update("b:1", true, 0)
        tracker.retain("a:", emptySet())
        assertEquals(Kind.NONE, tracker.update("a:1", false, 1).kind)
        assertEquals(Kind.CLEARED, tracker.update("b:1", false, 1).kind)
    }
}
