package com.qalvinahmad.mobileserver.ui.screens

import com.qalvinahmad.mobileserver.core.BatteryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsageFormatTest {
    @Test
    fun limits_are_typed_in_megabytes() {
        assertEquals(0L, parseMegabytes(""))
        assertEquals(5L * 1024 * 1024, parseMegabytes("5"))
        assertEquals(512L * 1024, parseMegabytes("0,5"))
        assertNull(parseMegabytes("five"))
        assertNull(parseMegabytes("-1"))
        assertEquals("5", megabytes(5L * 1024 * 1024))
        assertEquals("0.5", megabytes(512L * 1024))
        assertEquals("", megabytes(0))
    }

    @Test
    fun battery_reads_as_time() {
        assertEquals("About 7 h 42 min left", batteryHeadline(BatteryState(known = true, percent = 77, minutesLeft = 462)))
        assertEquals("Estimating…", batteryHeadline(BatteryState(known = true, percent = 77)))
        assertEquals("Full in 45 min", batteryHeadline(BatteryState(known = true, percent = 80, plugged = true, minutesToFull = 45)))
        assertEquals("3 days", minutes(80 * 60))
    }
}
