package com.ridelink.core.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets

class RideLinkProtocolTest {

    /**
     * Simulates fragmented TCP packet delivery returning at most [maxChunk] bytes per read().
     */
    private class FragmentedInputStream(
        input: InputStream,
        private val maxChunk: Int = 3
    ) : FilterInputStream(input) {
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            return super.read(b, off, minOf(len, maxChunk))
        }
    }

    @Test
    fun controlEnvelopeRoundTripsAllFields() {
        val sent = ControlEnvelope(
            sessionId = "sess-123",
            sequence = 7L,
            sentElapsedMs = 99_500L,
            type = ControlMessageType.PAIR_APPROVED,
            deviceName = "Cluster-Pixel",
            mediaPort = 45012,
            mediaBindToken = "abcdef0123456789"
        )
        val buf = ByteArrayOutputStream()
        RideLinkProtocol.writeControl(DataOutputStream(buf), sent)

        val decoded = RideLinkProtocol.readControl(DataInputStream(ByteArrayInputStream(buf.toByteArray())))
        assertEquals(sent, decoded)
    }

    @Test
    fun peerOfflineEnvelopeRoundTripsWithByeType() {
        val bye = ControlEnvelope(
            sessionId = "sess-bye",
            sequence = 12L,
            sentElapsedMs = 42_000L,
            type = ControlMessageType.PEER_OFFLINE,
            deviceName = "motorola moto g64 5G",
            reason = "Viewer went offline"
        )
        val buf = ByteArrayOutputStream()
        RideLinkProtocol.writeControl(DataOutputStream(buf), bye)
        val wireText = String(buf.toByteArray().drop(4).toByteArray(), StandardCharsets.UTF_8)
        assertTrue(wireText.contains("\"type\":\"bye\""))

        val decoded = RideLinkProtocol.readControl(DataInputStream(ByteArrayInputStream(buf.toByteArray())))
        assertEquals(bye, decoded)
    }

    @Test
    fun controlAndMediaFramingSurvivesPartialTcpReads() {
        val control = ControlEnvelope(
            sessionId = "sess-frag",
            sequence = 42L,
            sentElapsedMs = 1234L,
            type = ControlMessageType.SESSION_START,
            deviceName = "Presenter-Phone"
        )
        val controlBuf = ByteArrayOutputStream()
        RideLinkProtocol.writeControl(DataOutputStream(controlBuf), control)
        val fragmentedControlIn = DataInputStream(
            FragmentedInputStream(ByteArrayInputStream(controlBuf.toByteArray()), maxChunk = 2)
        )
        assertEquals(control, RideLinkProtocol.readControl(fragmentedControlIn))

        val payload = ByteArray(128) { it.toByte() }
        val media = BinaryMediaFrame(
            sequence = 99L,
            capturedElapsedMs = 55_000L,
            width = 720,
            height = 1280,
            payload = payload
        )
        val mediaBuf = ByteArrayOutputStream()
        RideLinkProtocol.writeMediaFrame(DataOutputStream(mediaBuf), media)
        val fragmentedMediaIn = DataInputStream(
            FragmentedInputStream(ByteArrayInputStream(mediaBuf.toByteArray()), maxChunk = 3)
        )
        val decodedMedia = RideLinkProtocol.readMediaFrame(fragmentedMediaIn)
        assertEquals(99L, decodedMedia.sequence)
        assertEquals(55_000L, decodedMedia.capturedElapsedMs)
        assertEquals(720, decodedMedia.width)
        assertEquals(1280, decodedMedia.height)
        assertArrayEquals(payload, decodedMedia.payload)
    }

    @Test
    fun controlReaderIgnoresUnknownOptionalFieldsForForwardCompatibility() {
        val rawJson = """{"v":1,"sid":"s1","seq":2,"ts":10,"type":"ping","future_field":"ignored"}"""
        val bytes = rawJson.toByteArray(StandardCharsets.UTF_8)
        val buf = ByteArrayOutputStream()
        DataOutputStream(buf).apply {
            writeInt(bytes.size)
            write(bytes)
        }
        val decoded = RideLinkProtocol.readControl(DataInputStream(ByteArrayInputStream(buf.toByteArray())))
        assertEquals(ControlMessageType.HEARTBEAT, decoded.type)
        assertEquals("s1", decoded.sessionId)
    }

    @Test(expected = IOException::class)
    fun controlReaderRejectsOversizedControlLengthPrefix() {
        val buf = ByteArrayOutputStream()
        DataOutputStream(buf).writeInt(RideLinkProtocol.MAX_CONTROL_BYTES + 1)
        RideLinkProtocol.readControl(DataInputStream(ByteArrayInputStream(buf.toByteArray())))
    }

    @Test(expected = IOException::class)
    fun controlReaderRejectsUnsupportedProtocolVersion() {
        val rawJson = """{"v":99,"sid":"s1","seq":1,"ts":1,"type":"ping"}"""
        val bytes = rawJson.toByteArray(StandardCharsets.UTF_8)
        val buf = ByteArrayOutputStream()
        DataOutputStream(buf).apply {
            writeInt(bytes.size)
            write(bytes)
        }
        RideLinkProtocol.readControl(DataInputStream(ByteArrayInputStream(buf.toByteArray())))
    }

    @Test
    fun binaryMediaFrameRoundTripsHeaderAndPayload() {
        val frame = BinaryMediaFrame(
            sequence = 101L,
            capturedElapsedMs = 456_789L,
            width = 720,
            height = 1280,
            payload = byteArrayOf(10, 20, 30, 40, 50)
        )
        val buf = ByteArrayOutputStream()
        RideLinkProtocol.writeMediaFrame(DataOutputStream(buf), frame)

        val decoded = RideLinkProtocol.readMediaFrame(DataInputStream(ByteArrayInputStream(buf.toByteArray())))
        assertEquals(101L, decoded.sequence)
        assertEquals(456_789L, decoded.capturedElapsedMs)
        assertEquals(720, decoded.width)
        assertEquals(1280, decoded.height)
        assertArrayEquals(frame.payload, decoded.payload)
    }

    @Test(expected = IOException::class)
    fun mediaFrameRejectsOversizedPayload() {
        val huge = BinaryMediaFrame(
            sequence = 1L,
            capturedElapsedMs = 1L,
            width = 720,
            height = 1280,
            payload = ByteArray(RideLinkProtocol.MAX_MEDIA_BYTES + 1)
        )
        RideLinkProtocol.writeMediaFrame(DataOutputStream(ByteArrayOutputStream()), huge)
    }

    @Test
    fun mediaBindHelloRoundTrips() {
        val hello = MediaBindHello(sessionId = "sid-9", mediaBindToken = "tok-xyz")
        val buf = ByteArrayOutputStream()
        RideLinkProtocol.writeMediaBind(DataOutputStream(buf), hello)
        val decoded = RideLinkProtocol.readMediaBind(DataInputStream(ByteArrayInputStream(buf.toByteArray())))
        assertEquals(hello, decoded)
        assertTrue(decoded.protocolVersion == RideLinkProtocol.PROTOCOL_VERSION)
    }
}
