package com.example

import com.example.core.BinaryWireCodec
import com.example.core.CloudRelayConfig
import com.example.core.MqttRelayClient
import com.example.core.MultiTouchFrame
import com.example.core.ProtocolConstants
import com.example.core.SessionCrypto
import com.example.core.TouchPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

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

    @Test
    fun cloudRelayConfigDerivesDistinctHashedTopicsAndDisplayAddress() {
        assertTrue(CloudRelayConfig.isCloudHost("cloud:482910"))
        assertTrue(CloudRelayConfig.isCloudHost("CLOUD:482910"))
        assertFalse(CloudRelayConfig.isCloudHost("192.168.1.10"))

        assertEquals("482910", CloudRelayConfig.extractRoomCode("CLOUD:482910"))
        assertEquals("cloud:482910", CloudRelayConfig.makeCloudHost("482910"))
        assertEquals("CLOUD:482910@739154", CloudRelayConfig.formatPairCode("482910", "739154"))
        assertEquals("Cloud • 482910", CloudRelayConfig.displayAddress("cloud:482910", 8883))
        assertEquals("192.168.1.10:48910", CloudRelayConfig.displayAddress("192.168.1.10", 48910))

        val tA2B = CloudRelayConfig.topicA2B("482910", "739154")
        val tB2A = CloudRelayConfig.topicB2A("482910", "739154")
        val tOtherPin = CloudRelayConfig.topicA2B("482910", "111111")
        assertNotEquals(tA2B, tB2A)
        assertNotEquals(tA2B, tOtherPin)
        assertTrue(tA2B.startsWith("hlk3/") && tA2B.endsWith("/a2b"))
        assertTrue(tB2A.startsWith("hlk3/") && tB2A.endsWith("/b2a"))
    }

    @Test
    fun cloudRelayEncryptedWireRoundTrip() {
        val key = SessionCrypto.deriveSessionKey("739154", "0123456789abcdef", "fedcba9876543210")
        val master = SessionCrypto(key, isServer = false)
        val node = SessionCrypto(key, isServer = true)

        val mt = MultiTouchFrame(
            points = listOf(
                TouchPoint(pointerId = 0, action = 0, normX = 0.25f, normY = 0.75f),
                TouchPoint(pointerId = 1, action = 1, normX = 0.80f, normY = 0.20f)
            ),
            clientTimestampMs = 999888777L
        )
        val raw = CloudRelayConfig.wrapWirePacket(
            ProtocolConstants.PKT_MULTITOUCH,
            BinaryWireCodec.encodeMultiTouch(mt),
            master
        )
        val unwrapped = CloudRelayConfig.unwrapWirePacket(raw, node)
        assertEquals(ProtocolConstants.PKT_MULTITOUCH, unwrapped.type)
        val decoded = BinaryWireCodec.decodeMultiTouch(unwrapped.payload)
        assertNotNull(decoded)
        assertEquals(2, decoded!!.points.size)
        assertEquals(0.25f, decoded.points[0].normX, 0.001f)
        assertEquals(0.80f, decoded.points[1].normX, 0.001f)
    }

    @Test
    fun mqttRelayClientEndToEndHandshakeSubscribePublishPing() {
        val c2bIn = java.io.PipedInputStream(64 * 1024)
        val c2bOut = java.io.PipedOutputStream(c2bIn)
        val b2cIn = java.io.PipedInputStream(64 * 1024)
        val b2cOut = java.io.PipedOutputStream(b2cIn)

        val key = SessionCrypto.deriveSessionKey("739154", "1111222233334444", "5555666677778888")
        val clientCrypto = SessionCrypto(key, isServer = false)
        val serverCrypto = SessionCrypto(key, isServer = true)

        val expectedTopicIn = CloudRelayConfig.topicB2A("482910", "739154")
        val expectedTopicOut = CloudRelayConfig.topicA2B("482910", "739154")
        val receivedTopic = AtomicReference("")
        val receivedType = AtomicInteger(-1)
        val receivedText = AtomicReference("")
        val pingReceived = CountDownLatch(1)
        val serverError = AtomicReference<Throwable?>(null)

        val brokerThread = Thread {
            try {
                val ins = DataInputStream(c2bIn)
                val outs = DataOutputStream(b2cOut)

                // 1. CONNECT -> CONNACK
                val connectHdr = ins.readUnsignedByte()
                assertEquals(0x10, connectHdr and 0xF0)
                val connectLen = readVarLen(ins)
                ins.readFully(ByteArray(connectLen))
                outs.write(byteArrayOf(0x20, 0x02, 0x00, 0x00))
                outs.flush()

                // 2. SUBSCRIBE -> SUBACK
                val subHdr = ins.readUnsignedByte()
                assertEquals(0x80, subHdr and 0xF0)
                val subLen = readVarLen(ins)
                val subBody = ByteArray(subLen)
                ins.readFully(subBody)
                val pktIdHi = subBody[0]
                val pktIdLo = subBody[1]
                outs.write(byteArrayOf(0x90.toByte(), 0x03, pktIdHi, pktIdLo, 0x00))
                outs.flush()

                // Echo an encrypted welcome packet back on expectedTopicIn
                val welcome = CloudRelayConfig.wrapWirePacket(
                    ProtocolConstants.PKT_PONG,
                    "pong-ok".toByteArray(Charsets.UTF_8),
                    serverCrypto
                )
                val tInBytes = expectedTopicIn.toByteArray(Charsets.UTF_8)
                outs.writeByte(0x30)
                writeVarLen(outs, 2 + tInBytes.size + welcome.size)
                outs.writeShort(tInBytes.size)
                outs.write(tInBytes)
                outs.write(welcome)
                outs.flush()

                // 3. Receive encrypted PUBLISH from client
                val pubHdr = ins.readUnsignedByte()
                assertEquals(0x30, pubHdr and 0xF0)
                val pubLen = readVarLen(ins)
                val pubBody = ByteArray(pubLen)
                ins.readFully(pubBody)
                val topicLen = ((pubBody[0].toInt() and 0xFF) shl 8) or (pubBody[1].toInt() and 0xFF)
                val topic = String(pubBody, 2, topicLen, Charsets.UTF_8)
                val wirePayload = pubBody.copyOfRange(2 + topicLen, pubBody.size)
                val unwrapped = CloudRelayConfig.unwrapWirePacket(wirePayload, serverCrypto)
                receivedTopic.set(topic)
                receivedType.set(unwrapped.type.toInt())
                receivedText.set(String(unwrapped.payload, Charsets.UTF_8))

                // 4. Receive PINGREQ -> PINGRESP
                val pingHdr = ins.readUnsignedByte()
                assertEquals(0xC0, pingHdr and 0xF0)
                val pingLen = readVarLen(ins)
                assertEquals(0, pingLen)
                outs.write(byteArrayOf(0xD0.toByte(), 0x00))
                outs.flush()
                pingReceived.countDown()
            } catch (t: Throwable) {
                serverError.set(t)
            }
        }
        brokerThread.start()

        MqttRelayClient("broker.emqx.io", 8883, useTls = false).use { client ->
            client.connectWithStreams(
                inStream = DataInputStream(b2cIn),
                outStream = DataOutputStream(c2bOut),
                subscribeTopic = expectedTopicIn
            )
            assertTrue(client.isConnected)

            val incoming = client.readNextMessage()
            assertNotNull(incoming)
            assertEquals(expectedTopicIn, incoming!!.topic)
            val pong = CloudRelayConfig.unwrapWirePacket(incoming.payload, clientCrypto)
            assertEquals(ProtocolConstants.PKT_PONG, pong.type)
            assertEquals("pong-ok", String(pong.payload, Charsets.UTF_8))

            client.publishWire(
                expectedTopicOut,
                ProtocolConstants.PKT_COMMAND,
                "{\"cmd\":\"NAV_HOME\"}".toByteArray(Charsets.UTF_8),
                clientCrypto
            )
            client.ping()
            assertTrue("Broker did not receive PINGREQ", pingReceived.await(4, TimeUnit.SECONDS))
        }

        brokerThread.join(4000)
        assertEquals(null, serverError.get())
        assertEquals(expectedTopicOut, receivedTopic.get())
        assertEquals(ProtocolConstants.PKT_COMMAND.toInt(), receivedType.get())
        assertEquals("{\"cmd\":\"NAV_HOME\"}", receivedText.get())
        c2bIn.close(); c2bOut.close(); b2cIn.close(); b2cOut.close()
    }

    private fun readVarLen(ins: DataInputStream): Int {
        var mult = 1
        var value = 0
        var b: Int
        do {
            b = ins.readUnsignedByte()
            value += (b and 127) * mult
            mult *= 128
        } while ((b and 128) != 0)
        return value
    }

    private fun writeVarLen(outs: DataOutputStream, length: Int) {
        var x = length
        do {
            var b = x % 128
            x /= 128
            if (x > 0) b = b or 0x80
            outs.writeByte(b)
        } while (x > 0)
    }
}
