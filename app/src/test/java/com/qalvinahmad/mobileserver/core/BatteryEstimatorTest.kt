package com.qalvinahmad.mobileserver.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryEstimatorTest {
    private val minute = 60_000L

    @Test
    fun estimates_from_how_fast_the_level_drops() {
        val estimator = BatteryEstimator()
        estimator.update(0, 80, plugged = false, currentUa = null, chargeUah = null)
        // The first level seen does not count: it may have been reached long before.
        estimator.update(3 * minute, 79, false, null, null)
        estimator.update(9 * minute, 78, false, null, null)
        val estimate = estimator.update(15 * minute, 77, false, null, null)
        // Two percent in twelve minutes is ten percent an hour, so 77% lasts 7.7 hours.
        assertEquals(10f, estimate.drainPerHour!!, 0.01f)
        assertEquals(462L, estimate.minutesLeft)
    }

    @Test
    fun uses_the_reported_current_until_the_level_has_moved() {
        val estimator = BatteryEstimator()
        // 2000 mAh left at 500 mA is four hours.
        val estimate = estimator.update(0, 50, false, currentUa = -500_000, chargeUah = 2_000_000)
        assertEquals(240L, estimate.minutesLeft)
        assertNull(estimate.drainPerHour)
    }

    @Test
    fun ignores_a_current_in_the_wrong_unit() {
        val estimator = BatteryEstimator()
        // Some phones report milliamps; 450 would mean 0.45 mA and a battery that lasts weeks.
        assertNull(estimator.update(0, 50, false, currentUa = 450, chargeUah = 2_000_000).minutesLeft)
    }

    @Test
    fun ignores_a_charge_that_no_phone_battery_has() {
        val estimator = BatteryEstimator()
        // 10 mAh at 90% is what the emulator reports; it would read as zero minutes left.
        assertNull(estimator.update(0, 90, false, currentUa = 900_000, chargeUah = 10_000).minutesLeft)
    }

    @Test
    fun plugging_in_starts_over() {
        val estimator = BatteryEstimator()
        estimator.update(0, 80, false, null, null)
        estimator.update(5 * minute, 79, false, null, null)
        estimator.update(10 * minute, 78, false, null, null)
        estimator.update(11 * minute, 78, plugged = true, currentUa = null, chargeUah = null)
        estimator.update(12 * minute, 78, false, null, null)
        assertNull(estimator.update(13 * minute, 77, false, null, null).minutesLeft)
    }
}
