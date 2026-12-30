package com.example.core

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * High-security, ultra-low-latency session cipher using AES-256-GCM with:
 * - Strictly monotonic 12-byte IV counters (authenticated encryption + anti-replay).
 * - Cached Cipher instances per direction (tx/rx) with independent locks so
 *   full-duplex send/receive never block each other and never allocate Cipher per packet.
 *
 * IMPORTANT: Callers writing encrypted packets to a shared stream MUST invoke
 * encrypt() inside the same monitor/lock as the stream write so sequence numbers
 * always hit the wire in strictly ascending order!
 */
class SessionCrypto(
    private val key: SecretKeySpec,
    private val isServer: Boolean
) {
    private val txLock = Any()
    private val rxLock = Any()
    private val txCipher: Cipher = Cipher.getInstance(TRANSFORMATION)
    private val rxCipher: Cipher = Cipher.getInstance(TRANSFORMATION)
    private val txNonce = ByteArray(12)
    private val rxNonce = ByteArray(12)

    private var txCounter: Long = 1L
    private var rxCounterMax: Long = 0L

    init {
        val txTag: Byte = if (isServer) 0xB2.toByte() else 0xA1.toByte()
        val rxTag: Byte = if (isServer) 0xA1.toByte() else 0xB2.toByte()
        txNonce[0] = txTag
        txNonce[1] = 0x48 // 'H'
        txNonce[2] = 0x4C // 'L'
        txNonce[3] = 0x02 // v2

        rxNonce[0] = rxTag
        rxNonce[1] = 0x48 // 'H'
        rxNonce[2] = 0x4C // 'L'
        rxNonce[3] = 0x02 // v2
    }

    private fun writeLongBE(dst: ByteArray, offset: Int, value: Long) {
        dst[offset] = (value ushr 56).toByte()
        dst[offset + 1] = (value ushr 48).toByte()
        dst[offset + 2] = (value ushr 40).toByte()
        dst[offset + 3] = (value ushr 32).toByte()
        dst[offset + 4] = (value ushr 24).toByte()
        dst[offset + 5] = (value ushr 16).toByte()
        dst[offset + 6] = (value ushr 8).toByte()
        dst[offset + 7] = value.toByte()
    }

    private fun readLongBE(src: ByteArray, offset: Int): Long {
        return ((src[offset].toLong() and 0xFFL) shl 56) or
            ((src[offset + 1].toLong() and 0xFFL) shl 48) or
            ((src[offset + 2].toLong() and 0xFFL) shl 40) or
            ((src[offset + 3].toLong() and 0xFFL) shl 32) or
            ((src[offset + 4].toLong() and 0xFFL) shl 24) or
            ((src[offset + 5].toLong() and 0xFFL) shl 16) or
            ((src[offset + 6].toLong() and 0xFFL) shl 8) or
            (src[offset + 7].toLong() and 0xFFL)
    }

    fun encrypt(plain: ByteArray): ByteArray {
        synchronized(txLock) {
            val seq = txCounter++
            writeLongBE(txNonce, 4, seq)
            txCipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, txNonce))
            val out = ByteArray(8 + txCipher.getOutputSize(plain.size))
            writeLongBE(out, 0, seq)
            val written = txCipher.doFinal(plain, 0, plain.size, out, 8)
            return if (written + 8 == out.size) out else out.copyOf(8 + written)
        }
    }

    fun decrypt(framed: ByteArray): ByteArray {
        if (framed.size < 8 + 16) {
            throw SecurityException("Gói mã hóa không hợp lệ hoặc bị cắt ngắn")
        }
        synchronized(rxLock) {
            val seq = readLongBE(framed, 0)
            // Strict anti-replay: reject any sequence <= last accepted sequence
            if (seq <= rxCounterMax) {
                throw SecurityException("Phát hiện gói phát lại (Replay Attack) seq=$seq <= $rxCounterMax")
            }
            writeLongBE(rxNonce, 4, seq)
            rxCipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, rxNonce))
            val plain = rxCipher.doFinal(framed, 8, framed.size - 8)
            rxCounterMax = seq
            return plain
        }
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
