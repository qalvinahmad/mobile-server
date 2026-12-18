package com.qalvinahmad.mobileserver.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

class ClusterTest {

    private val key = ByteArray(16) { it.toByte() }

    /** Echoes one message; the result is what the client read, or the failure. */
    private fun exchange(clientKey: ByteArray, connect: (Int) -> Socket = { Socket(InetAddress.getLoopbackAddress(), it) }): Result<String> {
        ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { server ->
            val worker = thread {
                runCatching {
                    SecureChannel.open(server.accept().apply { soTimeout = 5000 }, key, server = true).use { it.send(it.receive()) }
                }
            }
            val result = runCatching {
                SecureChannel.open(connect(server.localPort).apply { soTimeout = 5000 }, clientKey, server = false).use {
                    it.send("hello".toByteArray())
                    String(it.receive())
                }
            }
            worker.join()
            return result
        }
    }

    @Test
    fun `phones with the same key can talk and others cannot`() {
        assertEquals("hello", exchange(key).getOrThrow())
        assertNotNull(exchange(ByteArray(16)).exceptionOrNull())
    }

    @Test
    fun `a recorded conversation cannot be replayed`() {
        val recorded = ByteArrayOutputStream()
        exchange(key) { port ->
            object : Socket(InetAddress.getLoopbackAddress(), port) {
                override fun getOutputStream() = object : java.io.FilterOutputStream(super.getOutputStream()) {
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        recorded.write(b, off, len)
                        out.write(b, off, len)
                    }
                }
            }
        }.getOrThrow()
        ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { server ->
            var read: Result<ByteArray>? = null
            val worker = thread {
                read = runCatching { SecureChannel.open(server.accept().apply { soTimeout = 5000 }, key, server = true).use { it.receive() } }
            }
            Socket(InetAddress.getLoopbackAddress(), server.localPort).use {
                it.getOutputStream().write(recorded.toByteArray())
                worker.join()
            }
            assertEquals("The pairing code does not match.", read?.exceptionOrNull()?.message)
        }
    }

    @Test
    fun `pairing codes survive copying and typing`() {
        val code = ClusterManager.encode(key)
        assertArrayEquals(key, ClusterManager.decode(code))
        val pairing = ClusterManager.Pairing(code, "192.168.1.5", 8790)
        assertEquals(pairing, ClusterManager.parsePairing(" $code@192.168.1.5:8790\n"))
        assertEquals(pairing, ClusterManager.parsePairing("${code.lowercase().replace("-", "")}@192.168.1.5"))
        for (bad in listOf("", code, "$code@", "$code@a b;:1", "$code@host;}:80", "$code@h:99999", "$code@h:x", "AAAA@h:1")) {
            assertNull(bad, ClusterManager.parsePairing(bad.replace(" ", "/")))
        }
    }

    @Test
    fun `copies follow sustained load only`() {
        val watch = LoadWatch()
        assertEquals(0, watch.step(90f, 1_000))
        assertEquals(0, watch.step(50f, 20_000))
        assertEquals(0, watch.step(90f, 21_000))
        assertEquals(0, watch.step(90f, 40_000))
        assertEquals(1, watch.step(90f, 51_000))
        assertEquals(0, watch.step(90f, 61_000))
        assertEquals(0, watch.step(5f, 70_000))
        assertEquals(0, watch.step(5f, 360_000))
        assertEquals(-1, watch.step(5f, 370_000))
        assertEquals(0, watch.step(5f, 380_000))
    }
}
