package com.qalvinahmad.mobileserver.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class TrafficLedgerTest {
    private val zone = ZoneId.of("Asia/Jakarta")
    private fun at(text: String, z: ZoneId = zone) = LocalDateTime.parse(text).atZone(z).toInstant().toEpochMilli()

    @Test
    fun traffic_goes_to_the_local_day_it_happened_on() {
        val ledger = TrafficLedger(zone)
        ledger.record(at("2026-12-20T23:59:00"), 100, 10, live = true)
        ledger.record(at("2026-12-21T00:01:00"), 200, 20, live = true)
        // 00:01 in Jakarta is still the 20th in UTC; the ledger must use the phone's zone.
        assertEquals(Usage(100, 10), ledger.day("2026-12-20").usage)
        assertEquals(Usage(200, 20), ledger.day("2026-12-21").usage)
        assertEquals(Usage(300, 30), ledger.month("2026-12").usage)
        assertEquals(Usage(300, 30), ledger.allTime().usage)
        assertEquals("2026-12-20", ledger.allTime().period)
        assertEquals(listOf("2026-12-21", "2026-12-20"), ledger.recentDays(5).map { it.period })
    }

    @Test
    fun peaks_are_kept_per_direction_with_their_time() {
        val ledger = TrafficLedger(ZoneOffset.UTC)
        ledger.record(at("2026-12-21T10:00:00", ZoneOffset.UTC), 500, 10, live = true)
        ledger.record(at("2026-12-21T11:00:00", ZoneOffset.UTC), 100, 900, live = true)
        // Traffic caught up after the app was closed is not one second, so it is no peak.
        ledger.record(at("2026-12-21T12:00:00", ZoneOffset.UTC), 99_999, 99_999, live = false)
        val day = ledger.day("2026-12-21")
        assertEquals(500, day.peakRx)
        assertEquals(at("2026-12-21T10:00:00", ZoneOffset.UTC), day.peakRxAt)
        assertEquals(900, day.peakTx)
        assertEquals(at("2026-12-21T11:00:00", ZoneOffset.UTC), day.peakTxAt)
    }

    @Test
    fun average_is_over_the_time_measured() {
        val ledger = TrafficLedger(ZoneOffset.UTC)
        ledger.record(at("2026-12-21T10:00:00", ZoneOffset.UTC), 0, 0, live = true)
        ledger.record(at("2026-12-21T10:16:39", ZoneOffset.UTC), 1000 * 1000, 2000, live = true)
        val day = ledger.day("2026-12-21")
        // 1000 seconds measured.
        assertEquals(1000, day.seconds)
        assertEquals(1000, day.avgRx)
        assertEquals(2, day.avgTx)
    }

    @Test
    fun months_add_up_their_days_and_stay_apart() {
        val ledger = TrafficLedger(ZoneOffset.UTC)
        ledger.record(at("2026-11-30T12:00:00", ZoneOffset.UTC), 5, 5, live = true)
        ledger.record(at("2026-12-01T12:00:00", ZoneOffset.UTC), 7, 3, live = true)
        ledger.record(at("2026-12-09T12:00:00", ZoneOffset.UTC), 1, 1, live = true)
        assertEquals(Usage(5, 5), ledger.month("2026-11").usage)
        assertEquals(Usage(8, 4), ledger.month("2026-12").usage)
        assertEquals(listOf("2026-12", "2026-11"), ledger.recentMonths(12).map { it.period })
    }

    @Test
    fun rolling_windows_keep_directions_apart() {
        val ledger = TrafficLedger(zone)
        repeat(3600) { ledger.pushSecond(1, 2) }
        assertEquals(Usage(1, 2), ledger.window(TrafficWindow.SECOND))
        assertEquals(Usage(60, 120), ledger.window(TrafficWindow.MINUTE))
        assertEquals(Usage(3600, 7200), ledger.window(TrafficWindow.HOUR))
        ledger.pushSecond(100, 0)
        assertEquals(Usage(159, 118), ledger.window(TrafficWindow.MINUTE))
    }

    @Test
    fun a_rate_limit_needs_several_busy_seconds_in_a_row() {
        val ledger = TrafficLedger(zone)
        repeat(4) { ledger.pushSecond(300, 200) }
        assertFalse(ledger.sustainedOver(100, 5))
        ledger.pushSecond(60, 60)
        assertTrue(ledger.sustainedOver(100, 5))
        ledger.pushSecond(50, 0)
        assertFalse(ledger.sustainedOver(100, 5))
    }

    @Test
    fun counters_restart_from_zero_after_a_reboot() {
        assertEquals(40, TrafficLedger.missed(saved = 100, current = 140, sameBoot = true))
        assertEquals(30, TrafficLedger.missed(saved = 100, current = 30, sameBoot = true))
        assertEquals(140, TrafficLedger.missed(saved = 100, current = 140, sameBoot = false))
        assertEquals(0, TrafficLedger.missed(saved = 100, current = -1, sameBoot = true))
    }

    @Test
    fun reads_days_saved_before_peaks_existed() {
        val json = JSONObject().put("2026-12-21", JSONArray(listOf(77, 3)))
        val day = TrafficMeter.readDays(json).getValue("2026-12-21")
        assertEquals(Usage(77, 3), day.usage)
        assertEquals(0, day.peakRx)
    }
}
