package com.example

import com.example.core.BinaryWireCodec
import com.example.core.MultiTouchFrame
import com.example.core.ProtocolConstants
import com.example.core.SessionCrypto
import com.example.core.TouchPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ConnectionProtocolTest {

    @Test
    fun concurrentEncryptedWritesNeverTriggerReplayAttack() {
        val pin = "482910"
        val clientNonce = SessionCrypto.generateNonceHex()
        val serverNonce = SessionCrypto.generateNonceHex()
        val key = SessionCrypto.deriveSessionKey(pin, clientNonce, serverNonce)
        val clientCrypto = SessionCrypto(key, isServer = false)
        val serverCrypto = SessionCrypto(key, isServer = true)

        val baos = ByteArrayOutputStream(1024 * 1024)
        val out = DataOutputStream(baos)

        val threadCount = 10
        val packetsPerThread = 100
        val totalExpected = threadCount * packetsPerThread
        val pool = Executors.newFixedThreadPool(threadCount)
        val latch = CountDownLatch(threadCount)
        val failures = AtomicInteger(0)

        for (t in 0 until threadCount) {
            pool.execute {
                try {
                    for (i in 0 until packetsPerThread) {
                        val frame = MultiTouchFrame(
                            points = listOf(
                                TouchPoint(pointerId = t, action = 1, normX = (i % 100) / 100f, normY = 0.5f)
                            ),
                            clientTimestampMs = System.currentTimeMillis()
                        )
                        val payload = BinaryWireCodec.encodeMultiTouch(frame)
                        BinaryWireCodec.writePacket(out, ProtocolConstants.PKT_MULTITOUCH, payload, clientCrypto)
                    }
                } catch (_: Exception) {
                    failures.incrementAndGet()
                } finally {
                    latch.countDown()
                }
            }
        }

        assertTrue("Concurrent writer pool timed out", latch.await(15, TimeUnit.SECONDS))
        pool.shutdown()
        assertEquals("Unexpected writer failures", 0, failures.get())

        val input = DataInputStream(ByteArrayInputStream(baos.toByteArray()))
        var decodedCount = 0
        repeat(totalExpected) {
            val pkt = BinaryWireCodec.readPacket(input, serverCrypto)
            assertEquals(ProtocolConstants.PKT_MULTITOUCH, pkt.type)
            val decoded = BinaryWireCodec.decodeMultiTouch(pkt.payload)
            assertNotNull(decoded)
            assertEquals(1, decoded!!.points.size)
            decodedCount++
        }
        assertEquals(totalExpected, decodedCount)
    }

    @Test
    fun multiTouchBinaryCodecSupportsTenSimultaneousFingers() {
        val points = (0 until 10).map { slot ->
            TouchPoint(
                pointerId = slot,
                action = slot % 4,
                normX = slot / 10f,
                normY = (9 - slot) / 10f
            )
        }
        val original = MultiTouchFrame(points = points, clientTimestampMs = 123456789L)
        val wire = BinaryWireCodec.encodeMultiTouch(original)
        // Compact binary size check: 9 header + 10 * 10 = 109 bytes total
        assertEquals(109, wire.size)

        val decoded = BinaryWireCodec.decodeMultiTouch(wire)
        assertNotNull(decoded)
        assertEquals(original.clientTimestampMs, decoded!!.clientTimestampMs)
        assertEquals(10, decoded.points.size)
        for (i in 0 until 10) {
            assertEquals(points[i].pointerId, decoded.points[i].pointerId)
            assertEquals(points[i].action, decoded.points[i].action)
            assertEquals(points[i].normX, decoded.points[i].normX, 0.0001f)
            assertEquals(points[i].normY, decoded.points[i].normY, 0.0001f)
        }
    }

    @Test(expected = SecurityException::class)
    fun replayedEncryptedPacketIsRejected() {
        val key = SessionCrypto.deriveSessionKey("123456", "aaaa1111bbbb2222", "cccc3333dddd4444")
        val client = SessionCrypto(key, isServer = false)
        val server = SessionCrypto(key, isServer = true)

        val encrypted = client.encrypt("secret-cmd".toByteArray(Charsets.UTF_8))
        val first = server.decrypt(encrypted)
        assertEquals("secret-cmd", String(first, Charsets.UTF_8))
        // Second decrypt of identical packet MUST throw SecurityException
        server.decrypt(encrypted)
    }
}
