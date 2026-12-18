package com.qalvinahmad.mobileserver.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.Socket
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted, authenticated messages between two phones that share a pairing key.
 *
 * Both sides send a random value, and every connection gets its own AES-GCM key per direction
 * from those values and the pairing key. The nonce is a counter, so a recorded, repeated,
 * reordered or changed message does not decrypt, and neither does one from a phone without the key.
 */
class SecureChannel private constructor(
    private val socket: Socket,
    private val input: DataInputStream,
    private val output: DataOutputStream,
    sendKey: ByteArray,
    receiveKey: ByteArray,
) : AutoCloseable {
    private val sendKey = SecretKeySpec(sendKey, "AES")
    private val receiveKey = SecretKeySpec(receiveKey, "AES")
    private var sent = 0L
    private var received = 0L

    fun send(message: ByteArray, length: Int = message.size) {
        require(length <= MAX_MESSAGE)
        val data = cipher(Cipher.ENCRYPT_MODE, sendKey, sent++).doFinal(message, 0, length)
        output.writeInt(data.size)
        output.write(data)
        output.flush()
    }

    fun receive(): ByteArray {
        val size = input.readInt()
        if (size !in TAG..MAX_MESSAGE + TAG) throw IOException("Unexpected message.")
        val data = ByteArray(size)
        input.readFully(data)
        return try {
            cipher(Cipher.DECRYPT_MODE, receiveKey, received++).doFinal(data)
        } catch (e: java.security.GeneralSecurityException) {
            throw IOException("The pairing code does not match.", e)
        }
    }

    override fun close() = socket.close()

    private fun cipher(mode: Int, key: SecretKeySpec, counter: Long): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(TAG * 8, ByteBuffer.allocate(12).putInt(0).putLong(counter).array()))
        }

    companion object {
        const val MAX_MESSAGE = 256 * 1024
        private const val TAG = 16
        private const val RANDOM = 32

        fun open(socket: Socket, key: ByteArray, server: Boolean): SecureChannel {
            val input = DataInputStream(socket.getInputStream().buffered())
            val output = DataOutputStream(socket.getOutputStream().buffered(64 * 1024))
            val mine = ByteArray(RANDOM).also { SecureRandom().nextBytes(it) }
            output.write(mine)
            output.flush()
            val theirs = ByteArray(RANDOM).also { input.readFully(it) }
            val both = if (server) theirs + mine else mine + theirs
            val toServer = derive(key, "mobile-server/1 to server", both)
            val toClient = derive(key, "mobile-server/1 to client", both)
            return if (server) {
                SecureChannel(socket, input, output, toClient, toServer)
            } else {
                SecureChannel(socket, input, output, toServer, toClient)
            }
        }

        private fun derive(key: ByteArray, label: String, randoms: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").run {
                init(SecretKeySpec(key, "HmacSHA256"))
                update(label.toByteArray())
                doFinal(randoms)
            }
    }
}
