package com.qalvinahmad.mobileserver.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneOffset

class UptimeBookTest {
    private val day = 1_766_275_200_000L // 2025-12-21T00:00Z
    private fun up(v: Boolean?, reason: String? = null) = Observation("nginx", UptimeGroup.SERVICE, v, reason)

    @Test
    fun counts_up_and_down_time_between_checks() {
        val b = UptimeBook(ZoneOffset.UTC)
        b.tick(day, mapOf("nginx" to up(true)))
        b.tick(day + 10_000, mapOf("nginx" to up(true)))
        b.tick(day + 20_000, mapOf("nginx" to up(false, "exited (1)")))
        b.tick(day + 30_000, mapOf("nginx" to up(false)))
        b.tick(day + 40_000, mapOf("nginx" to up(true)))
        val s = b.summaries(day + 40_000).single()
        assertEquals(40_000, s.total.watchedMs)
        assertEquals(20_000, s.total.downMs)
        assertEquals(50.0, s.availability!!, 0.001)
        val outage = s.outages.single()
        assertEquals(day + 20_000, outage.start)
        assertEquals(day + 40_000, outage.end)
        assertEquals("exited (1)", outage.reason)
    }

    @Test
    fun stopped_by_the_user_or_server_off_is_not_counted() {
        val b = UptimeBook(ZoneOffset.UTC)
        b.tick(day, mapOf("nginx" to up(true)))
        b.tick(day + 10_000, mapOf("nginx" to up(null)))
        b.tick(day + 20_000, mapOf("nginx" to up(null)))
        // The server was off for an hour: nothing seen, then a long gap.
        b.tick(day + 3_620_000, mapOf("nginx" to up(true)))
        b.tick(day + 3_630_000, mapOf("nginx" to up(true)))
        val s = b.summaries(day + 3_630_000).single()
        assertEquals(10_000, s.total.watchedMs)
        assertEquals(0, s.total.downMs)
    }

    @Test
    fun an_outage_closes_when_the_target_goes_away() {
        val b = UptimeBook(ZoneOffset.UTC)
        b.tick(day, mapOf("nginx" to up(false)))
        b.tick(day + 5_000, emptyMap())
        assertEquals(day + 5_000, b.summaries(day + 5_000).single().outages.single().end)
        assertNull(b.summaries(day + 5_000).single().up)
    }

    @Test
    fun restarts_latency_and_months_add_up() {
        val b = UptimeBook(ZoneOffset.UTC)
        b.restarted("nginx", "nginx", UptimeGroup.SERVICE, day)
        b.restarted("nginx", "nginx", UptimeGroup.SERVICE, day + 1000)
        b.latency("nginx", "nginx", UptimeGroup.SERVICE, 10, day)
        b.latency("nginx", "nginx", UptimeGroup.SERVICE, 30, day)
        val s = b.summaries(day).single()
        assertEquals(2, s.total.restarts)
        assertEquals(20L, s.averageLatency)
        assertEquals(30L, s.total.latencyMax)
        assertEquals("2025-12", s.months.single().first)
    }

    @Test
    fun survives_a_save_and_load() {
        val b = UptimeBook(ZoneOffset.UTC)
        b.tick(day, mapOf("nginx" to up(true)))
        b.tick(day + 10_000, mapOf("nginx" to up(false)))
        val copy = UptimeBook(ZoneOffset.UTC)
        copy.load(b.toJson(), day + 99_000)
        val s = copy.summaries(day + 99_000).single()
        assertEquals(10_000, s.total.downMs)
        // Still open when saved: it ends when loaded.
        assertEquals(day + 99_000, s.outages.single().end)
    }
}
