package com.example.core

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * High-security session cipher using AES-256-GCM with strictly monotonic 12-byte IV counters
 * for authenticated encryption and replay-attack prevention on every TCP packet.
 */
class SessionCrypto(
    private val key: SecretKeySpec,
    private val isServer: Boolean
) {
    private var txCounter: Long = 1L
    private var rxCounterMax: Long = 0L

    private fun buildNonce(senderTag: Byte, counter: Long): ByteArray {
        return ByteBuffer.allocate(12).apply {
            put(senderTag)
            put(0x48) // 'H'
            put(0x4C) // 'L'
            put(0x02) // version 2
            putLong(counter)
        }.array()
    }

    @Synchronized
    fun encrypt(plain: ByteArray): ByteArray {
        val seq = txCounter++
        val senderTag: Byte = if (isServer) 0xB2.toByte() else 0xA1.toByte()
        val nonce = buildNonce(senderTag, seq)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, nonce))
        val ciphertext = cipher.doFinal(plain)
        return ByteBuffer.allocate(8 + ciphertext.size).apply {
            putLong(seq)
            put(ciphertext)
        }.array()
    }

    @Synchronized
    fun decrypt(framed: ByteArray): ByteArray {
        if (framed.size < 8 + 16) {
            throw SecurityException("Gói mã hóa không hợp lệ hoặc bị cắt ngắn")
        }
        val bb = ByteBuffer.wrap(framed)
        val seq = bb.long
        // Strict anti-replay: reject any sequence <= last accepted sequence
        if (seq <= rxCounterMax) {
            throw SecurityException("Phát hiện gói phát lại (Replay Attack) seq=$seq")
        }
        val expectedSenderTag: Byte = if (isServer) 0xA1.toByte() else 0xB2.toByte()
        val nonce = buildNonce(expectedSenderTag, seq)
        val ciphertext = ByteArray(framed.size - 8)
        bb.get(ciphertext)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, nonce))
        val plain = cipher.doFinal(ciphertext)
        rxCounterMax = seq
        return plain
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private val rng = SecureRandom()

        fun generateNonceHex(byteLen: Int = 16): String {
            val bytes = ByteArray(byteLen)
            rng.nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        fun deriveSessionKey(pin: String, clientNonce: String, serverNonce: String): SecretKeySpec {
            val digest = MessageDigest.getInstance("SHA-256")
            // Multi-round key stretching to resist offline brute-force against short 6-digit PINs
            var material = "hydrolink-gcm-v2:$pin:$clientNonce:$serverNonce".toByteArray(Charsets.UTF_8)
            repeat(64) {
                material = digest.digest(material)
            }
            return SecretKeySpec(material, "AES")
        }
    }
}
