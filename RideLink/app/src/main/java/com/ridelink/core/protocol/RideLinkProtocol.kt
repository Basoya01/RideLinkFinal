package com.ridelink.core.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets

object RideLinkProtocol {
    const val PROTOCOL_VERSION = 1

    const val MAX_CONTROL_BYTES = 64 * 1024
    const val MAX_MEDIA_BYTES = 2 * 1024 * 1024

    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    @Throws(IOException::class)
    fun writeControl(out: DataOutputStream, envelope: ControlEnvelope) {
        val bytes = json.encodeToString(envelope).toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > MAX_CONTROL_BYTES) {
            throw IOException("Control envelope exceeds limit: ${bytes.size}")
        }
        out.writeInt(bytes.size)
        out.write(bytes)
        out.flush()
    }

    @Throws(IOException::class)
    fun readControl(input: DataInputStream): ControlEnvelope {
        val len = input.readInt()
        if (len <= 0 || len > MAX_CONTROL_BYTES) {
            throw IOException("Invalid control envelope size: $len")
        }
        val bytes = ByteArray(len)
        input.readFully(bytes)
        val raw = String(bytes, StandardCharsets.UTF_8)
        val envelope = runCatching {
            json.decodeFromString<ControlEnvelope>(raw)
        }.getOrElse { err ->
            throw IOException("Malformed control envelope", err)
        }
        if (envelope.protocolVersion != PROTOCOL_VERSION) {
            throw IOException("Unsupported protocol version: ${envelope.protocolVersion}")
        }
        return envelope
    }

    @Throws(IOException::class)
    fun writeMediaBind(out: DataOutputStream, hello: MediaBindHello) {
        val bytes = json.encodeToString(hello).toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > MAX_CONTROL_BYTES) {
            throw IOException("Media bind hello exceeds limit")
        }
        out.writeInt(bytes.size)
        out.write(bytes)
        out.flush()
    }

    @Throws(IOException::class)
    fun readMediaBind(input: DataInputStream): MediaBindHello {
        val len = input.readInt()
        if (len <= 0 || len > MAX_CONTROL_BYTES) {
            throw IOException("Invalid media bind size: $len")
        }
        val bytes = ByteArray(len)
        input.readFully(bytes)
        return runCatching {
            json.decodeFromString<MediaBindHello>(String(bytes, StandardCharsets.UTF_8))
        }.getOrElse { err ->
            throw IOException("Malformed media bind payload", err)
        }
    }

    @Throws(IOException::class)
    fun writeMediaFrame(out: DataOutputStream, frame: BinaryMediaFrame) {
        if (frame.payload.isEmpty() || frame.payload.size > MAX_MEDIA_BYTES) {
            throw IOException("Invalid media payload size: ${frame.payload.size}")
        }
        out.writeInt(frame.payload.size)
        out.writeLong(frame.sequence)
        out.writeLong(frame.capturedElapsedMs)
        out.writeShort(frame.width)
        out.writeShort(frame.height)
        out.write(frame.payload)
        out.flush()
    }

    @Throws(IOException::class)
    fun readMediaFrame(input: DataInputStream): BinaryMediaFrame {
        val len = input.readInt()
        if (len <= 0 || len > MAX_MEDIA_BYTES) {
            throw IOException("Invalid media frame length: $len")
        }
        val seq = input.readLong()
        val capturedElapsedMs = input.readLong()
        val width = input.readUnsignedShort()
        val height = input.readUnsignedShort()
        val payload = ByteArray(len)
        input.readFully(payload)
        return BinaryMediaFrame(
            sequence = seq,
            capturedElapsedMs = capturedElapsedMs,
            width = width,
            height = height,
            payload = payload
        )
    }
}

@Serializable
data class ControlEnvelope(
    @SerialName("v") val protocolVersion: Int = RideLinkProtocol.PROTOCOL_VERSION,
    @SerialName("sid") val sessionId: String = "",
    @SerialName("seq") val sequence: Long = 0L,
    @SerialName("ts") val sentElapsedMs: Long = 0L,
    @SerialName("type") val type: ControlMessageType,
    @SerialName("device") val deviceName: String? = null,
    @SerialName("nonce") val pairingNonce: String? = null,
    @SerialName("m_port") val mediaPort: Int? = null,
    @SerialName("m_tok") val mediaBindToken: String? = null,
    @SerialName("echo_ts") val echoedSenderElapsedMs: Long? = null,
    @SerialName("err") val reason: String? = null
)

@Serializable
enum class ControlMessageType {
    @SerialName("pair_req") PAIR_REQUEST,
    @SerialName("pair_ack") PAIR_APPROVED,
    @SerialName("pair_rej") PAIR_REJECTED,
    @SerialName("auth_req") AUTH_TRUSTED_REQUEST,
    @SerialName("start") SESSION_START,
    @SerialName("stop") SESSION_STOP,
    @SerialName("ping") HEARTBEAT,
    @SerialName("pong") HEARTBEAT_ACK,
    @SerialName("forget") FORGET_PEER,
    @SerialName("bye") PEER_OFFLINE
}

@Serializable
data class MediaBindHello(
    @SerialName("v") val protocolVersion: Int = RideLinkProtocol.PROTOCOL_VERSION,
    @SerialName("sid") val sessionId: String,
    @SerialName("m_tok") val mediaBindToken: String
)

data class BinaryMediaFrame(
    val sequence: Long,
    val capturedElapsedMs: Long,
    val width: Int,
    val height: Int,
    val payload: ByteArray
)
