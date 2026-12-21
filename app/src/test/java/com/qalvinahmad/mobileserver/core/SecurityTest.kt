package com.qalvinahmad.mobileserver.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class SecurityTest {
    @Test
    fun allowlist_accepts_addresses_and_ranges() {
        assertNull(Allowlist.problem("192.168.1.20"))
        assertNull(Allowlist.problem("10.0.0.0/8"))
        assertNull(Allowlist.problem("fe80::1"))
        assertNull(Allowlist.problem("2001:db8::/32"))
        assertNotNull(Allowlist.problem("192.168.1.300"))
        assertNotNull(Allowlist.problem("10.0.0.0/40"))
        assertNotNull(Allowlist.problem("example.com"))
        assertNotNull(Allowlist.problem("1.2.3.4; deny all"))
    }

    @Test
    fun allowlist_keeps_loopback_and_denies_the_rest() {
        val conf = Allowlist.nginx(listOf("192.168.1.0/24"))
        assertTrue(conf.contains("allow 127.0.0.1;"))
        assertTrue(conf.contains("allow 192.168.1.0/24;"))
        assertTrue(conf.trim().endsWith("deny all;"))
        assertEquals(listOf("1.1.1.1", "2.2.2.2"), Allowlist.parse("1.1.1.1\n 2.2.2.2, 1.1.1.1"))
        assertTrue(Allowlist.caddy(listOf("10.0.0.5")).contains("not remote_ip 127.0.0.1 ::1 10.0.0.5"))
        assertTrue(!Allowlist.caddy(null).contains("abort"))
    }

    @Test
    fun audit_lines_parse_back() {
        val e = AuditLog.parse("""{"t":5,"a":"Server started","d":""}""")!!
        assertEquals("Server started", e.action)
        assertNull(AuditLog.parse("not json"))
    }

    @Test
    fun upstream_log_takes_the_phone_that_answered() {
        val lines = ClusterManager.parseUpstreamLog("127.0.0.1:8081 500\n192.168.1.9:8600, 127.0.0.1:8081 70\n- 0\n\n")
        assertEquals(listOf("127.0.0.1:8081" to 500L, "127.0.0.1:8081" to 70L), lines)
    }

    @Test
    fun a_busy_or_hot_phone_takes_no_copies() {
        val ok = DeviceStatus(cpu = 10f, memAvailable = 1L shl 30, battery = 80, charging = false, running = true)
        assertTrue(ok.available)
        assertTrue(!ok.copy(pressure = Pressure.CRITICAL.name).available)
    }

    private val zone = ZoneOffset.UTC
    private fun at(s: String) = LocalDateTime.parse(s).toInstant(zone).toEpochMilli()

    @Test
    fun backups_run_at_the_chosen_hour() {
        assertNull(BackupPlan.nextRun(BackupSchedule.OFF, 3, 0, at("2026-12-21T10:00:00"), zone))
        // First one: the next 03:00.
        assertEquals(at("2026-12-22T03:00:00"), BackupPlan.nextRun(BackupSchedule.DAILY, 3, 0, at("2026-12-21T10:00:00"), zone))
        assertEquals(at("2026-12-21T03:00:00"), BackupPlan.nextRun(BackupSchedule.DAILY, 3, 0, at("2026-12-21T01:00:00"), zone))
        // Made at 03:05: the next is tomorrow at 03:00, not 03:05.
        assertEquals(at("2026-12-22T03:00:00"), BackupPlan.nextRun(BackupSchedule.DAILY, 3, at("2026-12-21T03:05:00"), at("2026-12-21T04:00:00"), zone))
        assertEquals(at("2026-12-28T03:00:00"), BackupPlan.nextRun(BackupSchedule.WEEKLY, 3, at("2026-12-21T03:05:00"), at("2026-12-21T04:00:00"), zone))
        // A manual backup in the evening still leaves the next morning's run.
        assertEquals(at("2026-12-22T03:00:00"), BackupPlan.nextRun(BackupSchedule.DAILY, 3, at("2026-12-21T20:00:00"), at("2026-12-21T21:00:00"), zone))
    }
}
