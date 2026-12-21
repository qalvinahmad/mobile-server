package com.qalvinahmad.mobileserver.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

class BackupCheckTest {
    private fun archive(bytes: ByteArray): File {
        val f = File.createTempFile("avps", ".tar.gz")
        f.deleteOnExit()
        GZIPOutputStream(f.outputStream()).use { it.write(bytes) }
        return f
    }

    private fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

    @Test
    fun a_good_archive_gives_the_checksum_of_the_whole_file() {
        val f = archive(ByteArray(300_000) { (it % 251).toByte() })
        assertEquals(sha(f), checkArchive(f))
    }

    @Test
    fun a_tiny_archive_passes() {
        val f = archive(ByteArray(10))
        assertEquals(sha(f), checkArchive(f))
    }

    @Test
    fun a_cut_or_changed_archive_fails() {
        val f = archive(ByteArray(300_000) { (it * 7).toByte() })
        val bytes = f.readBytes()
        val cut = File.createTempFile("avps", ".tar.gz").apply { deleteOnExit(); writeBytes(bytes.copyOf(bytes.size / 2)) }
        assertTrue(runCatching { checkArchive(cut) }.isFailure)
        val flipped = bytes.copyOf().also { it[it.size - 6] = (it[it.size - 6] + 1).toByte() }
        val changed = File.createTempFile("avps", ".tar.gz").apply { deleteOnExit(); writeBytes(flipped) }
        assertTrue(runCatching { checkArchive(changed) }.isFailure)
    }
}

class BackupNameTest {
    @Test
    fun the_time_comes_from_the_name() {
        val at = stampOf("avps-20261221-214044-auto.tar.gz")!!
        val t = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
        assertEquals(java.time.LocalDateTime.of(2026, 12, 21, 21, 40, 44), t)
        assertEquals(null, stampOf("mobile-server-backup.tar.gz"))
    }
}
