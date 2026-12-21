package com.qalvinahmad.mobileserver.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class AccessLogTest {
    @Test
    fun reads_nginx_lines() {
        assertEquals(SiteDay(rx = 450, tx = 10_300, requests = 2), AccessLog.parse("200 10000\n250 300\n"))
    }

    @Test
    fun reads_nginx_lines_with_the_user_agent_and_skips_health_checks() {
        val log = "300 5000 \"curl/8.4\"\n80 200 \"MobileServer-health\"\n"
        assertEquals(SiteDay(rx = 300, tx = 5000, requests = 1), AccessLog.parse(log))
    }

    @Test
    fun reads_caddy_json_lines() {
        val line = """{"level":"info","msg":"handled request","request":{"method":"GET","uri":"/"},"bytes_read":12,"status":200,"size":4096}"""
        assertEquals(SiteDay(rx = 12, tx = 4096, requests = 1), AccessLog.parse(line + "\n"))
    }

    @Test
    fun skips_lines_it_does_not_know() {
        assertEquals(SiteDay(rx = 1, tx = 2, requests = 1), AccessLog.parse("garbage line here\n1 2\n\n{\"msg\":\"no sizes\"}\n"))
    }

    @Test
    fun csv_has_server_days_months_and_sites() {
        val at = LocalDateTime.parse("2026-12-21T10:00:00").toInstant(ZoneOffset.UTC).toEpochMilli()
        val days = mapOf(
            "2026-12-20" to DayRecord(rx = 10, tx = 5, peakRx = 4, peakTx = 2, peakRxAt = at, peakTxAt = at, firstAt = at, lastAt = at + 4000),
            "2026-12-21" to DayRecord(rx = 20, tx = 15),
        )
        val sites = mapOf("shop" to mapOf("2026-12-21" to SiteDay(7, 70, 3)))
        val lines = TrafficMeter.buildCsv(days, sites, mapOf("shop" to "Shop, main"), ZoneOffset.UTC).trim().lines()
        assertEquals(TrafficMeter.CSV_HEADER, lines[0])
        assertEquals("day,2026-12-20,server,,10,5,15,4,2026-12-21T10:00,2,2026-12-21T10:00,2,1,", lines[1])
        assertEquals("month,2026-12,server,,30,20,50,4,2026-12-21T10:00,2,2026-12-21T10:00,6,4,", lines[3])
        assertEquals("day,2026-12-21,site:shop,\"Shop, main\",7,70,77,,,,,,,3", lines[4])
        assertEquals("month,2026-12,site:shop,\"Shop, main\",7,70,77,,,,,,,3", lines[5])
        assertEquals(6, lines.size)
    }
}
