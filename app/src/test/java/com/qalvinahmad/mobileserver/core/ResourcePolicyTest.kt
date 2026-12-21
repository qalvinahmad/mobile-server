package com.qalvinahmad.mobileserver.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourcePolicyTest {
    private fun assess(r: DeviceReading, previous: Pressure = Pressure.NORMAL) = ResourcePolicy.assess(r, previous)

    @Test
    fun a_cool_charged_phone_is_normal() {
        assertEquals(Pressure.NORMAL, assess(DeviceReading(temperature = 33f, battery = 80, charging = false, cpu = 40f, memoryPercent = 60)).pressure)
    }

    @Test
    fun heat_raises_pressure_in_two_steps() {
        assertEquals(Pressure.HIGH, assess(DeviceReading(temperature = 42f)).pressure)
        assertEquals(Pressure.CRITICAL, assess(DeviceReading(temperature = 46f)).pressure)
    }

    @Test
    fun a_hot_phone_must_cool_well_below_the_limit_to_recover() {
        // 43 °C is under the 45 °C limit, but not 3 degrees under it.
        assertEquals(Pressure.CRITICAL, assess(DeviceReading(temperature = 43f), Pressure.CRITICAL).pressure)
        assertEquals(Pressure.HIGH, assess(DeviceReading(temperature = 41.5f), Pressure.CRITICAL).pressure)
        assertEquals(Pressure.NORMAL, assess(DeviceReading(temperature = 37f), Pressure.HIGH).pressure)
    }

    @Test
    fun low_battery_counts_only_when_not_charging() {
        assertEquals(Pressure.CRITICAL, assess(DeviceReading(battery = 8, charging = false)).pressure)
        assertEquals(Pressure.NORMAL, assess(DeviceReading(battery = 8, charging = true)).pressure)
        assertEquals(Pressure.HIGH, assess(DeviceReading(battery = 18, charging = false)).pressure)
    }

    @Test
    fun android_thermal_status_and_memory_count_too() {
        assertEquals(Pressure.CRITICAL, assess(DeviceReading(thermal = 3)).pressure)
        assertEquals(Pressure.HIGH, assess(DeviceReading(memoryPercent = 91)).pressure)
        assertEquals(Pressure.HIGH, assess(DeviceReading(cpu = 95f)).pressure)
        val both = assess(DeviceReading(temperature = 47f, memoryPercent = 92))
        assertTrue(both.reasons.size == 2)
    }

    @Test
    fun pressure_rises_after_it_held_and_falls_slowly() {
        val f = PressureFilter(raiseAfterMs = 30_000, settleAfterMs = 180_000)
        assertEquals(Pressure.NORMAL, f.step(Pressure.CRITICAL, 0))
        assertEquals(Pressure.NORMAL, f.step(Pressure.CRITICAL, 20_000))
        assertEquals(Pressure.CRITICAL, f.step(Pressure.CRITICAL, 30_000))
        assertEquals(Pressure.CRITICAL, f.step(Pressure.NORMAL, 40_000))
        assertEquals(Pressure.CRITICAL, f.step(Pressure.NORMAL, 200_000))
        assertEquals(Pressure.NORMAL, f.step(Pressure.NORMAL, 220_000))
    }

    @Test
    fun a_spike_shorter_than_the_wait_changes_nothing() {
        val f = PressureFilter(raiseAfterMs = 30_000)
        f.step(Pressure.CRITICAL, 0)
        f.step(Pressure.NORMAL, 10_000)
        assertEquals(Pressure.NORMAL, f.step(Pressure.CRITICAL, 35_000))
    }

    @Test
    fun container_rule_covers_every_container() {
        assertTrue(ResourceGovernor.matches("container:*", "container:abc"))
        assertTrue(!ResourceGovernor.matches("container:*", "cron"))
        assertTrue(ResourceGovernor.matches("cron", "cron"))
    }
}
