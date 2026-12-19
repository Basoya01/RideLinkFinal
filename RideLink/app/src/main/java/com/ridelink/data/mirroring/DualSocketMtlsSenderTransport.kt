package com.ridelink.data.mirroring

import android.content.Context
import android.os.SystemClock
import com.ridelink.R
import com.ridelink.core.common.RideLinkLogger
import com.ridelink.core.error.RideLinkError
import com.ridelink.core.model.MirrorSessionState
import com.ridelink.core.model.MirrorSessionUiState
import com.ridelink.core.model.StreamMetrics
import com.ridelink.core.model.TrustedPeer
import com.ridelink.core.protocol.BinaryMediaFrame
import com.ridelink.core.protocol.BleBootstrapPayload
import com.ridelink.core.protocol.ControlEnvelope
import com.ridelink.core.protocol.ControlMessageType
import com.ridelink.core.protocol.MediaBindHello
import com.ridelink.core.protocol.RideLinkProtocol
import com.ridelink.core.security.KeystoreIdentityManager
import com.ridelink.core.security.PairingValidation
import com.ridelink.core.security.PinnedTlsFactory
import com.ridelink.core.security.TrustedPeerStore
import com.ridelink.domain.pairing.DirectNetworkProvider
import com.ridelink.domain.session.MirrorSenderTransport
import com.ridelink.domain.session.ReconnectPolicy
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.ConnectException
import java.security.cert.CertificateException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

@Singleton
class DualSocketMtlsSenderTransport @Inject constructor(
    private val context: Context,
    private val identity: KeystoreIdentityManager,
    private val trustedPeerStore: TrustedPeerStore,
    private val reconnectPolicy: ReconnectPolicy = ReconnectPolicy(),
    private val directNetworkProvider: DirectNetworkProvider = DirectNetworkProvider { null }
) : MirrorSenderTransport {

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        RideLinkLogger.e(TAG, "Unhandled sender transport coroutine error", throwable)
    }
    private val transportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val byeExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "RideLink-PresenterBye").apply { isDaemon = true }
    }
    private val connectionAttemptMutex = Mutex()
    private val controlWriteMutex = Mutex()
    private val mediaWriteMutex = Mutex()
    private val sessionGen = AtomicLong(0L)
    private val controlSeq = AtomicLong(0L)
    private val mediaSeq = AtomicLong(0L)

    private val _sessionState = MutableStateFlow(MirrorSessionUiState())
    override val sessionState: StateFlow<MirrorSessionUiState> = _sessionState.asStateFlow()

    @Volatile private var controlSocket: SSLSocket? = null
    @Volatile private var controlOut: DataOutputStream? = null
    @Volatile private var mediaSocket: SSLSocket? = null
    @Volatile private var mediaOut: DataOutputStream? = null

    @Volatile private var activeSessionId: String = ""
    @Volatile private var activePeer: TrustedPeer? = null
    @Volatile private var activeHost: String? = null
    @Volatile private var activeControlPort: Int = 0
    @Volatile private var activeLocalDeviceName: String = "RideLink-Presenter"
    @Volatile private var desiredStreaming: Boolean = false
    @Volatile private var userDisconnected: Boolean = false

    private var controlReaderJob: Job? = null
    private var heartbeatJob: Job? = null
    private var reconnectJob: Job? = null

    private var fpsWindowStartMs = 0L
    private var fpsWindowFrames = 0

    fun setProjectionArmed(armed: Boolean) {
        _sessionState.update { state ->
            if (armed) {
                val clearedProjectionError = state.error is RideLinkError.ProjectionRevoked
                state.copy(
                    isProjectionArmed = true,
                    error = if (clearedProjectionError) null else state.error,
                    errorMessage = if (clearedProjectionError) null else state.errorMessage
                )
            } else {
                state.copy(isProjectionArmed = false)
            }
        }
    }

    fun reportCaptureFailure(reason: String) {
        transportScope.launch {
            sendSessionStop()
            val typedError = RideLinkError.ProjectionRevoked(reason)
            _sessionState.update {
                it.copy(
                    error = typedError,
                    errorMessage = typedError.userMessage
                )
            }
        }
    }

    override fun clearError() {
        _sessionState.update { it.copy(error = null, errorMessage = null) }
    }

    override fun clearNotice() {
        _sessionState.update { it.copy(sessionNotice = null) }
    }

    override suspend fun pairWithBootstrap(bootstrap: BleBootstrapPayload, localDeviceName: String) {
        connectionAttemptMutex.withLock {
            pairWithBootstrapLocked(bootstrap, localDeviceName)
        }
    }

    private suspend fun pairWithBootstrapLocked(bootstrap: BleBootstrapPayload, localDeviceName: String) {
        disconnectInternal(sendStop = false, clearReconnect = true)
        userDisconnected = false
        activeLocalDeviceName = localDeviceName
        val gen = sessionGen.incrementAndGet()

        _sessionState.update {
            it.copy(
                state = MirrorSessionState.PAIRING,
                peerLabel = bootstrap.deviceName,
                peerFingerprint = bootstrap.certFingerprintSha256,
                sessionStartedElapsedMs = null,
                reconnectAttempt = 0,
                sessionNotice = null,
                error = null,
                errorMessage = null
            )
        }

        withContext(Dispatchers.IO) {
            val dialResult = dialAnyCandidate(
                hosts = listOf(bootstrap.hostIp),
                port = bootstrap.controlPort,
                expectedFp = bootstrap.certFingerprintSha256
            )

            if (dialResult.socket == null || dialResult.host == null) {
                if (gen == sessionGen.get()) {
                    val endpoint = "${bootstrap.hostIp}:${bootstrap.controlPort}"
                    val typedError = mapDialFailure(bootstrap.deviceName, endpoint, dialResult.lastError)
                    _sessionState.update {
                        it.copy(
                            state = MirrorSessionState.ERROR,
                            error = typedError,
                            errorMessage = typedError.userMessage
                        )
                    }
                }
                return@withContext
            }

            val host = dialResult.host
            val sock = dialResult.socket
            runCatching {
                val input = DataInputStream(BufferedInputStream(sock.inputStream, 16 * 1024))
                val output = DataOutputStream(BufferedOutputStream(sock.outputStream, 16 * 1024))

                sock.soTimeout = 45_000
                RideLinkProtocol.writeControl(
                    output,
                    ControlEnvelope(
                        sequence = controlSeq.incrementAndGet(),
                        sentElapsedMs = SystemClock.elapsedRealtime(),
                        type = ControlMessageType.PAIR_REQUEST,
                        deviceName = localDeviceName,
                        pairingNonce = bootstrap.oneTimeNonce
                    )
                )

                _sessionState.update {
                    it.copy(
                        state = MirrorSessionState.AWAITING_APPROVAL,
                        peerLabel = bootstrap.deviceName,
                        peerFingerprint = bootstrap.certFingerprintSha256,
                        error = null,
                        errorMessage = context.getString(R.string.status_approve_pairing)
                    )
                }

                val response = RideLinkProtocol.readControl(input)
                sock.soTimeout = 0

                when (response.type) {
                    ControlMessageType.PAIR_APPROVED -> {
                        val mediaPort = response.mediaPort ?: throw IOException("Missing media port")
                        val bindToken = response.mediaBindToken ?: throw IOException("Missing media bind token")
                        val sid = response.sessionId.ifBlank { throw IOException("Missing session ID") }

                        val peer = TrustedPeer(
                            certFingerprintSha256 = bootstrap.certFingerprintSha256.lowercase(),
                            deviceName = response.deviceName ?: bootstrap.deviceName,
                            lastKnownHost = host,
                            lastKnownPort = bootstrap.controlPort
                        )
                        trustedPeerStore.trustPeer(peer)

                        completeAuthenticatedSession(
                            gen = gen,
                            peer = peer,
                            host = host,
                            controlPort = bootstrap.controlPort,
                            ctrlSock = sock,
                            ctrlIn = input,
                            ctrlOut = output,
                            sessionId = sid,
                            mediaPort = mediaPort,
                            mediaBindToken = bindToken
                        )
                    }

                    ControlMessageType.PAIR_REJECTED -> {
                        runCatching { sock.close() }
                        val reason = response.reason ?: context.getString(R.string.error_pairing_declined)
                        _sessionState.update {
                            it.copy(
                                state = MirrorSessionState.ERROR,
                                error = RideLinkError.PairingDeclined(reason),
                                errorMessage = reason
                            )
                        }
                    }

                    else -> {
                        runCatching { sock.close() }
                        val msg = context.getString(R.string.error_pairing_response)
                        _sessionState.update {
                            it.copy(
                                state = MirrorSessionState.ERROR,
                                error = RideLinkError.AuthenticationFailed(msg),
                                errorMessage = msg
                            )
                        }
                    }
                }
            }.onFailure { err ->
                RideLinkLogger.w(TAG, "Direct Wireless pairing failed", err)
                runCatching { sock.close() }
                if (gen == sessionGen.get()) {
                    val msg = context.getString(R.string.error_pairing_failed)
                    _sessionState.update {
                        it.copy(
                            state = MirrorSessionState.ERROR,
                            error = RideLinkError.AuthenticationFailed(msg, err),
                            errorMessage = msg
                        )
                    }
                }
            }
        }
    }

    override suspend fun connectToTrustedPeer(
        peer: TrustedPeer,
        hostOverride: String?,
        portOverride: Int?,
        localDeviceName: String
    ) {
        connectionAttemptMutex.withLock {
            connectToTrustedPeerLocked(peer, hostOverride, portOverride, localDeviceName)
        }
    }

    private suspend fun connectToTrustedPeerLocked(
        peer: TrustedPeer,
        hostOverride: String?,
        portOverride: Int?,
        localDeviceName: String
    ) {
        disconnectInternal(sendStop = false, clearReconnect = true)
        userDisconnected = false
        activeLocalDeviceName = localDeviceName
        val candidates = buildList {
            if (!hostOverride.isNullOrBlank() && portOverride != null && portOverride in 1024..65535) {
                add(hostOverride to portOverride)
            }
            val savedHost = peer.lastKnownHost
            if (!savedHost.isNullOrBlank()) {
                if (peer.lastKnownPort in 1024..65535) {
                    add(savedHost to peer.lastKnownPort)
                }
                add(savedHost to DualSocketMtlsReceiverTransport.DEFAULT_CONTROL_PORT)
            }
        }.filter { (h, p) -> PairingValidation.isPrivateLanIpv4(h) && p in 1024..65535 }.distinct()

        if (candidates.isEmpty()) {
            val msg = context.getString(R.string.error_device_not_found, peer.deviceName)
            _sessionState.update {
                it.copy(
                    state = MirrorSessionState.ERROR,
                    error = RideLinkError.NetworkUnavailable(msg),
                    errorMessage = msg
                )
            }
            return
        }

        val gen = sessionGen.incrementAndGet()
        _sessionState.update {
            it.copy(
                state = MirrorSessionState.CONNECTING,
                peerLabel = peer.deviceName,
                peerFingerprint = peer.certFingerprintSha256,
                sessionStartedElapsedMs = null,
                reconnectAttempt = 0,
                sessionNotice = null,
                error = null,
                errorMessage = null
            )
        }

        var lastFailure: Throwable? = null
        var lastEndpoint = candidates.first().let { "${it.first}:${it.second}" }
        for ((candidateHost, candidatePort) in candidates) {
            if (gen != sessionGen.get()) return
            lastEndpoint = "$candidateHost:$candidatePort"
            val failure = openTrustedSessionInternal(gen, peer, candidateHost, candidatePort, localDeviceName)
            if (failure == null) {
                return
            }
            lastFailure = failure
            if (_sessionState.value.state == MirrorSessionState.ERROR) {
                return
            }
            if (failure is CertificateException || failure is SSLException) {
                break
            }
        }

        if (lastFailure != null && gen == sessionGen.get() && _sessionState.value.state != MirrorSessionState.ERROR) {
            val typedError = mapDialFailure(peer.deviceName, lastEndpoint, lastFailure)
            _sessionState.update {
                it.copy(
                    state = MirrorSessionState.ERROR,
                    error = typedError,
                    errorMessage = typedError.userMessage
                )
            }
        }
    }

    private suspend fun openTrustedSessionInternal(
        gen: Long,
        peer: TrustedPeer,
        host: String,
        port: Int,
        localDeviceName: String
    ): Throwable? = withContext(Dispatchers.IO) {
        var ctrlSock: SSLSocket? = null
        try {
            ctrlSock = connectWithNetworkFallback(
                host = host,
                port = port,
                expectedFp = peer.certFingerprintSha256,
                connectTimeoutMs = 5_000,
                readTimeoutMs = 8_000,
                sendBufferSize = 32 * 1024
            )
            val input = DataInputStream(BufferedInputStream(ctrlSock.inputStream, 16 * 1024))
            val output = DataOutputStream(BufferedOutputStream(ctrlSock.outputStream, 16 * 1024))

            RideLinkProtocol.writeControl(
                output,
                ControlEnvelope(
                    sequence = controlSeq.incrementAndGet(),
                    sentElapsedMs = SystemClock.elapsedRealtime(),
                    type = ControlMessageType.AUTH_TRUSTED_REQUEST,
                    deviceName = localDeviceName
                )
            )

            val response = RideLinkProtocol.readControl(input)
            ctrlSock.soTimeout = 0

            if (response.type != ControlMessageType.PAIR_APPROVED) {
                runCatching { ctrlSock.close() }
                if (response.type == ControlMessageType.PAIR_REJECTED &&
                    response.reason?.contains("not paired", ignoreCase = true) == true
                ) {
                    userDisconnected = true
                    val errMsg = context.getString(R.string.error_device_disconnected)
                    _sessionState.update {
                        it.copy(
                            state = MirrorSessionState.ERROR,
                            error = RideLinkError.AuthenticationFailed(errMsg),
                            errorMessage = errMsg
                        )
                    }
                }
                return@withContext IOException(response.reason ?: "Peer rejected reconnection")
            }

            val mediaPort = response.mediaPort ?: throw IOException("Missing media port")
            val bindToken = response.mediaBindToken ?: throw IOException("Missing media bind token")
            val sid = response.sessionId.ifBlank { throw IOException("Missing session ID") }

            trustedPeerStore.updateLastEndpoint(peer.certFingerprintSha256, host, port)

            completeAuthenticatedSession(
                gen = gen,
                peer = peer.copy(lastKnownHost = host, lastKnownPort = port),
                host = host,
                controlPort = port,
                ctrlSock = ctrlSock,
                ctrlIn = input,
                ctrlOut = output,
                sessionId = sid,
                mediaPort = mediaPort,
                mediaBindToken = bindToken
            )
            null
        } catch (err: Exception) {
            RideLinkLogger.w(TAG, "Trusted reconnect to $host:$port failed", err)
            runCatching { ctrlSock?.close() }
            err
        }
    }

    private suspend fun completeAuthenticatedSession(
        gen: Long,
        peer: TrustedPeer,
        host: String,
        controlPort: Int,
        ctrlSock: SSLSocket,
        ctrlIn: DataInputStream,
        ctrlOut: DataOutputStream,
        sessionId: String,
        mediaPort: Int,
        mediaBindToken: String
    ) {
        val mSock = connectWithNetworkFallback(
            host = host,
            port = mediaPort,
            expectedFp = peer.certFingerprintSha256,
            connectTimeoutMs = 5_000,
            readTimeoutMs = 0,
            sendBufferSize = 128 * 1024
        )
        val mOut = DataOutputStream(BufferedOutputStream(mSock.outputStream, 64 * 1024))
        RideLinkProtocol.writeMediaBind(
            mOut,
            MediaBindHello(sessionId = sessionId, mediaBindToken = mediaBindToken)
        )

        if (gen != sessionGen.get() || userDisconnected) {
            runCatching { mSock.close() }
            runCatching { ctrlSock.close() }
            return
        }

        ctrlSock.soTimeout = ACTIVE_CONTROL_TIMEOUT_MS
        runCatching { ctrlSock.keepAlive = true }
        runCatching { ctrlSock.trafficClass = DSCP_EXPEDITED_FORWARDING }
        runCatching { mSock.keepAlive = true }

        controlSocket = ctrlSock
        controlOut = ctrlOut
        mediaSocket = mSock
        mediaOut = mOut
        activeSessionId = sessionId
        activePeer = peer
        activeHost = host
        activeControlPort = controlPort
        mediaSeq.set(0L)
        fpsWindowStartMs = SystemClock.elapsedRealtime()
        fpsWindowFrames = 0

        _sessionState.update {
            it.copy(
                state = MirrorSessionState.CONNECTED_IDLE,
                peerLabel = peer.deviceName,
                peerFingerprint = peer.certFingerprintSha256,
                reconnectAttempt = 0,
                errorMessage = null
            )
        }

        startControlReaderLoop(gen, ctrlIn)
        startHeartbeatLoop(gen)

        if (desiredStreaming && _sessionState.value.isProjectionArmed) {
            sendSessionStart()
        }
    }

    private fun startControlReaderLoop(gen: Long, ctrlIn: DataInputStream) {
        controlReaderJob?.cancel()
        controlReaderJob = transportScope.launch {
            runCatching {
                while (isActive && gen == sessionGen.get()) {
                    val env = RideLinkProtocol.readControl(ctrlIn)
                    when (env.type) {
                        ControlMessageType.HEARTBEAT_ACK -> {
                            val echoed = env.echoedSenderElapsedMs
                            if (echoed != null) {
                                val rtt = (SystemClock.elapsedRealtime() - echoed).coerceAtLeast(0L)
                                _sessionState.update { state ->
                                    state.copy(metrics = state.metrics.copy(rttMs = rtt))
                                }
                            }
                        }

                        ControlMessageType.FORGET_PEER -> {
                            activePeer?.let { trustedPeerStore.forgetPeer(it.certFingerprintSha256) }
                            userDisconnected = true
                            desiredStreaming = false
                            teardownFromControlReader()
                            _sessionState.update {
                                it.copy(
                                    state = MirrorSessionState.ERROR,
                                    peerLabel = null,
                                    peerFingerprint = null,
                                    sessionStartedElapsedMs = null,
                                    reconnectAttempt = 0,
                                    metrics = StreamMetrics(),
                                    sessionNotice = null,
                                    errorMessage = context.getString(R.string.error_device_removed)
                                )
                            }
                            return@launch
                        }

                        ControlMessageType.PEER_OFFLINE -> {
                            val peerName = env.deviceName?.takeIf { it.isNotBlank() }
                                ?: activePeer?.deviceName
                                ?: context.getString(R.string.status_no_display_linked)
                            userDisconnected = true
                            desiredStreaming = false
                            teardownFromControlReader()
                            _sessionState.update {
                                it.copy(
                                    state = MirrorSessionState.IDLE,
                                    peerLabel = null,
                                    peerFingerprint = null,
                                    sessionStartedElapsedMs = null,
                                    reconnectAttempt = 0,
                                    metrics = StreamMetrics(),
                                    sessionNotice = context.getString(R.string.status_peer_went_offline, peerName),
                                    error = null,
                                    errorMessage = null
                                )
                            }
                            return@launch
                        }

                        else -> Unit
                    }
                }
            }
            if (gen == sessionGen.get() && !userDisconnected) {
                triggerAutoReconnect(gen, "Control connection lost.")
            }
        }
    }

    private fun startHeartbeatLoop(gen: Long) {
        heartbeatJob?.cancel()
        heartbeatJob = transportScope.launch {
            while (isActive && gen == sessionGen.get()) {
                delay(HEARTBEAT_INTERVAL_MS)
                val out = controlOut ?: break
                val ok = runCatching {
                    controlWriteMutex.withLock {
                        RideLinkProtocol.writeControl(
                            out,
                            ControlEnvelope(
                                sessionId = activeSessionId,
                                sequence = controlSeq.incrementAndGet(),
                                sentElapsedMs = SystemClock.elapsedRealtime(),
                                type = ControlMessageType.HEARTBEAT
                            )
                        )
                    }
                }.isSuccess
                if (!ok && gen == sessionGen.get() && !userDisconnected) {
                    triggerAutoReconnect(gen, "Viewer heartbeat timed out.")
                    break
                }
            }
        }
    }

    private fun triggerAutoReconnect(failedGen: Long, reason: String) {
        if (userDisconnected) return
        val peer = activePeer ?: return
        val host = activeHost ?: peer.lastKnownHost ?: return
        val port = activeControlPort.takeIf { it > 0 } ?: peer.lastKnownPort
        if (port <= 0) return

        if (!sessionGen.compareAndSet(failedGen, failedGen + 1L)) return
        val newGen = sessionGen.get()

        closeSocketsQuietly()
        heartbeatJob?.cancel()
        controlReaderJob?.cancel()

        reconnectJob?.cancel()
        reconnectJob = transportScope.launch {
            for (attempt in 1..reconnectPolicy.maxAttempts) {
                if (!isActive || userDisconnected || newGen != sessionGen.get()) return@launch
                _sessionState.update {
                    it.copy(
                        state = MirrorSessionState.RECOVERING,
                        reconnectAttempt = attempt,
                        errorMessage = context.getString(
                            R.string.status_reconnecting_detail,
                            attempt,
                            reconnectPolicy.maxAttempts
                        )
                    )
                }
                val backoffMs = reconnectPolicy.delayForAttempt(attempt) ?: break
                delay(backoffMs)
                if (!isActive || userDisconnected || newGen != sessionGen.get()) return@launch

                val failure = openTrustedSessionInternal(
                    gen = newGen,
                    peer = peer,
                    host = host,
                    port = port,
                    localDeviceName = activeLocalDeviceName
                )
                if (failure == null) return@launch
            }

            if (newGen == sessionGen.get() && !userDisconnected) {
                _sessionState.update {
                    it.copy(
                        state = MirrorSessionState.ERROR,
                        reconnectAttempt = 0,
                        metrics = StreamMetrics(),
                        errorMessage = context.getString(R.string.error_device_unavailable)
                    )
                }
            }
        }
    }

    override suspend fun sendSessionStart() {
        desiredStreaming = true
        val out = controlOut ?: return
        val gen = sessionGen.get()
        withContext(Dispatchers.IO) {
            runCatching {
                controlWriteMutex.withLock {
                    RideLinkProtocol.writeControl(
                        out,
                        ControlEnvelope(
                            sessionId = activeSessionId,
                            sequence = controlSeq.incrementAndGet(),
                            sentElapsedMs = SystemClock.elapsedRealtime(),
                            type = ControlMessageType.SESSION_START
                        )
                    )
                }
                _sessionState.update {
                    it.copy(
                        state = MirrorSessionState.STREAMING,
                        sessionStartedElapsedMs = it.sessionStartedElapsedMs ?: SystemClock.elapsedRealtime(),
                        error = null,
                        errorMessage = null
                    )
                }
            }.onFailure {
                triggerAutoReconnect(gen, "Failed to send SESSION_START.")
            }
        }
    }

    override suspend fun sendSessionStop() {
        desiredStreaming = false
        val out = controlOut
        if (out != null) {
            withContext(Dispatchers.IO) {
                runCatching {
                    controlWriteMutex.withLock {
                        RideLinkProtocol.writeControl(
                            out,
                            ControlEnvelope(
                                sessionId = activeSessionId,
                                sequence = controlSeq.incrementAndGet(),
                                sentElapsedMs = SystemClock.elapsedRealtime(),
                                type = ControlMessageType.SESSION_STOP
                            )
                        )
                    }
                }
            }
        }
        _sessionState.update { current ->
            val next = if (controlSocket?.isConnected == true && controlSocket?.isClosed == false) {
                MirrorSessionState.CONNECTED_IDLE
            } else {
                MirrorSessionState.IDLE
            }
            current.copy(
                state = next,
                sessionStartedElapsedMs = null,
                metrics = StreamMetrics()
            )
        }
    }

    override suspend fun sendMediaFrame(
        encodedBytes: ByteArray,
        width: Int,
        height: Int,
        capturedAtElapsedMs: Long,
        encodeTimeMs: Long
    ) {
        if (!desiredStreaming) return
        val mOut = mediaOut ?: return
        val gen = sessionGen.get()
        withContext(Dispatchers.IO) {
            runCatching {
                mediaWriteMutex.withLock {
                    val frame = BinaryMediaFrame(
                        sequence = mediaSeq.incrementAndGet(),
                        capturedElapsedMs = capturedAtElapsedMs,
                        width = width,
                        height = height,
                        payload = encodedBytes
                    )
                    RideLinkProtocol.writeMediaFrame(mOut, frame)
                }
                recordFrameSent(encodedBytes.size, encodeTimeMs)
            }.onFailure {
                if (gen == sessionGen.get() && !userDisconnected) {
                    triggerAutoReconnect(gen, "Media stream interrupted.")
                }
            }
        }
    }

    override suspend fun forgetCurrentPeer() {
        val peerFp = activePeer?.certFingerprintSha256 ?: _sessionState.value.peerFingerprint
        userDisconnected = true
        desiredStreaming = false
        val out = controlOut
        if (out != null) {
            withContext(Dispatchers.IO) {
                runCatching {
                    controlWriteMutex.withLock {
                        RideLinkProtocol.writeControl(
                            out,
                            ControlEnvelope(
                                sessionId = activeSessionId,
                                sequence = controlSeq.incrementAndGet(),
                                sentElapsedMs = SystemClock.elapsedRealtime(),
                                type = ControlMessageType.FORGET_PEER
                            )
                        )
                    }
                }
            }
        }
        if (peerFp != null) {
            trustedPeerStore.forgetPeer(peerFp)
        }
        disconnectInternal(sendStop = false, clearReconnect = true)
        _sessionState.update {
            MirrorSessionUiState(
                state = MirrorSessionState.IDLE,
                isProjectionArmed = it.isProjectionArmed
            )
        }
    }

    private data class ShutdownSnapshot(
        val sessionId: String,
        val localDeviceName: String,
        val controlOut: DataOutputStream?,
        val controlSocket: SSLSocket?,
        val mediaOut: DataOutputStream?,
        val mediaSocket: SSLSocket?
    )

    private fun prepareShutdownState(): ShutdownSnapshot {
        userDisconnected = true
        desiredStreaming = false
        sessionGen.incrementAndGet()
        reconnectJob?.cancel()
        reconnectJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        controlReaderJob?.cancel()
        controlReaderJob = null

        val snapshot = ShutdownSnapshot(
            sessionId = activeSessionId,
            localDeviceName = activeLocalDeviceName,
            controlOut = controlOut,
            controlSocket = controlSocket,
            mediaOut = mediaOut,
            mediaSocket = mediaSocket
        )
        controlOut = null
        controlSocket = null
        mediaOut = null
        mediaSocket = null
        activeSessionId = ""
        activePeer = null
        activeHost = null
        activeControlPort = 0

        _sessionState.update {
            MirrorSessionUiState(
                state = MirrorSessionState.IDLE,
                isProjectionArmed = it.isProjectionArmed
            )
        }
        return snapshot
    }

    private fun writePeerOfflineAndClose(snapshot: ShutdownSnapshot, reason: String) {
        try {
            val out = snapshot.controlOut
            val sock = snapshot.controlSocket
            if (out != null && sock != null && !sock.isClosed) {
                RideLinkProtocol.writeControl(
                    out,
                    ControlEnvelope(
                        sessionId = snapshot.sessionId,
                        sequence = controlSeq.incrementAndGet(),
                        sentElapsedMs = SystemClock.elapsedRealtime(),
                        type = ControlMessageType.PEER_OFFLINE,
                        deviceName = snapshot.localDeviceName,
                        reason = reason
                    )
                )
            }
        } catch (_: Exception) {
        } finally {
            runCatching { snapshot.mediaOut?.close() }
            runCatching { snapshot.mediaSocket?.close() }
            runCatching { snapshot.controlOut?.close() }
            runCatching { snapshot.controlSocket?.close() }
        }
    }

    override fun disconnectForShutdown(reason: String) {
        val snapshot = prepareShutdownState()
        if (snapshot.controlOut == null && snapshot.controlSocket == null &&
            snapshot.mediaOut == null && snapshot.mediaSocket == null
        ) {
            return
        }
        val future = byeExecutor.submit {
            writePeerOfflineAndClose(snapshot, reason)
        }
        try {
            future.get(BYE_FLUSH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            runCatching { snapshot.mediaSocket?.close() }
            runCatching { snapshot.controlSocket?.close() }
        }
    }

    override suspend fun disconnect() {
        val snapshot = prepareShutdownState()
        withContext(Dispatchers.IO) {
            writePeerOfflineAndClose(snapshot, "Presenter disconnected")
        }
    }

    private fun teardownFromControlReader() {
        sessionGen.incrementAndGet()
        reconnectJob?.cancel()
        reconnectJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        controlReaderJob = null
        closeSocketsQuietly()
        activeSessionId = ""
        activePeer = null
        activeHost = null
        activeControlPort = 0
    }

    private suspend fun disconnectInternal(sendStop: Boolean, clearReconnect: Boolean) {
        sessionGen.incrementAndGet()
        if (clearReconnect) {
            reconnectJob?.cancel()
            reconnectJob = null
        }
        heartbeatJob?.cancel()
        heartbeatJob = null
        controlReaderJob?.cancel()
        controlReaderJob = null

        withContext(Dispatchers.IO) {
            if (sendStop) {
                controlOut?.let { out ->
                    runCatching {
                        controlWriteMutex.withLock {
                            RideLinkProtocol.writeControl(
                                out,
                                ControlEnvelope(
                                    sessionId = activeSessionId,
                                    sequence = controlSeq.incrementAndGet(),
                                    sentElapsedMs = SystemClock.elapsedRealtime(),
                                    type = ControlMessageType.SESSION_STOP
                                )
                            )
                        }
                    }
                }
            }
            closeSocketsQuietly()
        }
    }

    private data class DialResult(
        val host: String? = null,
        val socket: SSLSocket? = null,
        val lastError: Throwable? = null
    )

    private fun dialAnyCandidate(
        hosts: List<String>,
        port: Int,
        expectedFp: String
    ): DialResult {
        var lastError: Throwable? = null
        for (host in hosts) {
            val result = runCatching {
                connectWithNetworkFallback(
                    host = host,
                    port = port,
                    expectedFp = expectedFp,
                    connectTimeoutMs = 5_000,
                    readTimeoutMs = 0,
                    sendBufferSize = 32 * 1024
                )
            }
            val socket = result.getOrNull()
            if (socket != null) {
                return DialResult(host = host, socket = socket)
            }
            lastError = result.exceptionOrNull()
            RideLinkLogger.w(TAG, "Dial candidate $host:$port failed", lastError)
        }
        return DialResult(lastError = lastError)
    }

    private fun connectWithNetworkFallback(
        host: String,
        port: Int,
        expectedFp: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        sendBufferSize: Int
    ): SSLSocket {
        val directNet = directNetworkProvider.activeDirectNetwork()
        val networks = if (directNet != null) listOf(directNet, null) else listOf(null)
        var lastFailure: Throwable? = null
        for (net in networks) {
            try {
                return PinnedTlsFactory.connectPinnedClient(
                    identity = identity,
                    host = host,
                    port = port,
                    expectedServerFingerprintSha256 = expectedFp,
                    connectTimeoutMs = connectTimeoutMs,
                    handshakeTimeoutMs = 6_000,
                    readTimeoutMs = readTimeoutMs,
                    tcpNoDelay = true,
                    sendBufferSize = sendBufferSize,
                    network = net
                )
            } catch (err: Exception) {
                lastFailure = err
                if (isTlsOrCertError(err)) throw err
            }
        }
        throw (lastFailure ?: IOException("Unable to reach $host:$port"))
    }

    private fun isTlsOrCertError(err: Throwable?): Boolean {
        var cur: Throwable? = err
        while (cur != null) {
            if (cur is CertificateException || cur is SSLException) return true
            cur = cur.cause
        }
        return false
    }

    private fun mapDialFailure(peerName: String, endpoint: String?, err: Throwable?): RideLinkError {
        val ep = endpoint?.let { " ($it)" }.orEmpty()
        return when {
            isTlsOrCertError(err) -> {
                val rootCause = generateSequence(err) { it.cause }.lastOrNull()
                val detail = rootCause?.message?.take(90)
                val suffix = if (!detail.isNullOrBlank()) " [$detail]" else ""
                RideLinkError.AuthenticationFailed(
                    details = "Security handshake with $peerName failed$suffix. Reconnect via Direct Wireless.",
                    cause = err
                )
            }
            err is ConnectException -> RideLinkError.SocketFailure(
                details = "Connection refused by $peerName$ep. Ensure Viewer mode is open and broadcasting.",
                cause = err
            )
            else -> RideLinkError.ConnectionTimeout(
                peerName = "$peerName$ep",
                cause = err
            )
        }
    }

    private fun recordFrameSent(byteCount: Int, encodeTimeMs: Long) {
        if (!desiredStreaming) return
        fpsWindowFrames++
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - fpsWindowStartMs
        val currentFps = if (elapsed >= 1000L) {
            val measured = fpsWindowFrames * 1000f / elapsed
            fpsWindowStartMs = now
            fpsWindowFrames = 0
            measured
        } else {
            _sessionState.value.metrics.fps
        }

        _sessionState.update { state ->
            state.copy(
                state = MirrorSessionState.STREAMING,
                metrics = state.metrics.copy(
                    fps = currentFps,
                    lastFrameBytes = byteCount,
                    frameCount = state.metrics.frameCount + 1L,
                    encodeTimeMs = encodeTimeMs,
                    isStale = false
                )
            )
        }
    }

    private fun closeSocketsQuietly() {
        runCatching { mediaOut?.close() }
        runCatching { mediaSocket?.close() }
        runCatching { controlOut?.close() }
        runCatching { controlSocket?.close() }
        mediaOut = null
        mediaSocket = null
        controlOut = null
        controlSocket = null
    }

    companion object {
        private const val TAG = "SenderTransport"
        private const val HEARTBEAT_INTERVAL_MS = 500L
        private const val ACTIVE_CONTROL_TIMEOUT_MS = 8_000
        private const val DSCP_EXPEDITED_FORWARDING = 0xB8
        private const val BYE_FLUSH_TIMEOUT_MS = 180L
    }
}
