package com.ridelink.data.mirroring

import android.content.Context
import android.graphics.Bitmap
import android.net.wifi.WifiManager
import android.os.SystemClock
import com.ridelink.R
import com.ridelink.core.common.RideLinkLogger
import com.ridelink.core.error.RideLinkError
import com.ridelink.core.model.MirrorSessionState
import com.ridelink.core.model.MirrorSessionUiState
import com.ridelink.core.model.PendingPairRequest
import com.ridelink.core.model.StreamMetrics
import com.ridelink.core.model.TrustedPeer
import com.ridelink.core.protocol.ControlEnvelope
import com.ridelink.core.protocol.ControlMessageType
import com.ridelink.core.protocol.RideLinkProtocol
import com.ridelink.core.security.KeystoreIdentityManager
import com.ridelink.core.security.PairingNonceManager
import com.ridelink.core.security.PairingValidation
import com.ridelink.core.security.PinnedTlsFactory
import com.ridelink.core.security.TrustedPeerStore
import com.ridelink.domain.session.FrameSequenceValidator
import com.ridelink.domain.session.LatencyTracker
import com.ridelink.domain.session.MirrorReceiverTransport
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

@Singleton
class DualSocketMtlsReceiverTransport @Inject constructor(
    private val context: Context,
    private val identity: KeystoreIdentityManager,
    private val trustedPeerStore: TrustedPeerStore,
    private val nonceManager: PairingNonceManager
) : MirrorReceiverTransport {

    private data class AuthorizedMediaSession(
        val clientCertFp: String,
        val sessionId: String,
        val mediaBindToken: String,
        val mediaBound: AtomicBoolean = AtomicBoolean(false)
    )

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        RideLinkLogger.e(TAG, "Unhandled receiver transport coroutine error", throwable)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val controlWriteMutex = Mutex()
    private val handshakePermits = Semaphore(permits = 4)
    private val byeExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "RideLink-ViewerBye").apply { isDaemon = true }
    }
    private val random = SecureRandom()
    private val decoder = BitmapPoolDecoder()
    private val latencyTracker = LatencyTracker(windowSize = 60)
    private val sequenceValidator = FrameSequenceValidator(staleThresholdMs = VIEWER_STALE_THRESHOLD_MS)

    private val _sessionState = MutableStateFlow(MirrorSessionUiState())
    override val sessionState: StateFlow<MirrorSessionUiState> = _sessionState.asStateFlow()

    private val _latestFrame = MutableStateFlow<Bitmap?>(null)
    override val latestFrame: StateFlow<Bitmap?> = _latestFrame.asStateFlow()

    private val _pendingPairRequest = MutableStateFlow<PendingPairRequest?>(null)
    override val pendingPairRequest: StateFlow<PendingPairRequest?> = _pendingPairRequest.asStateFlow()

    private val _activeControlPort = MutableStateFlow(0)
    override val activeControlPort: StateFlow<Int> = _activeControlPort.asStateFlow()

    @Volatile private var controlServer: SSLServerSocket? = null
    @Volatile private var mediaServer: SSLServerSocket? = null
    @Volatile private var activeControlSocket: SSLSocket? = null
    @Volatile private var activeControlOut: DataOutputStream? = null
    @Volatile private var activeMediaSocket: SSLSocket? = null
    @Volatile private var authorizedMedia: AuthorizedMediaSession? = null
    @Volatile private var pendingApprovalDeferred: CompletableDeferred<Boolean>? = null
    @Volatile private var localDeviceName: String = "RideLink-Viewer"
    @Volatile private var lowLatencyWifiLock: WifiManager.WifiLock? = null

    @Volatile private var estimatedClockOffsetMs: Long? = null
    @Volatile private var lastMediaFrameArrivalMs: Long = 0L
    @Volatile private var acceptingMediaFrames: Boolean = false

    private var startServerJob: Job? = null
    private var controlAcceptJob: Job? = null
    private var mediaAcceptJob: Job? = null
    private var watchdogJob: Job? = null

    override fun startServer(localDeviceName: String) {
        stopServer()
        this.localDeviceName = PairingValidation.sanitizeDeviceName(localDeviceName, "RideLink-Viewer")

        startServerJob = scope.launch {
            runCatching {
                val mServer = PinnedTlsFactory.createMutualAuthServerSocket(
                    identity = identity,
                    port = 0,
                    clientCertValidator = { clientFp ->
                        val auth = authorizedMedia
                        auth != null &&
                            !auth.mediaBound.get() &&
                            PinnedTlsFactory.constantTimeEquals(clientFp, auth.clientCertFp)
                    }
                )
                val cServer = runCatching {
                    PinnedTlsFactory.createMutualAuthServerSocket(
                        identity = identity,
                        port = DEFAULT_CONTROL_PORT,
                        clientCertValidator = { clientFp -> clientFp.length == 64 }
                    )
                }.onFailure { err ->
                    RideLinkLogger.w(TAG, "Preferred control port $DEFAULT_CONTROL_PORT busy; using ephemeral port", err)
                }.getOrElse {
                    PinnedTlsFactory.createMutualAuthServerSocket(
                        identity = identity,
                        port = 0,
                        clientCertValidator = { clientFp -> clientFp.length == 64 }
                    )
                }

                mediaServer = mServer
                controlServer = cServer
                _activeControlPort.value = cServer.localPort
                RideLinkLogger.d(TAG, "Viewer mTLS server listening on control=${cServer.localPort}, media=${mServer.localPort}")
                _sessionState.value = MirrorSessionUiState(
                    state = MirrorSessionState.IDLE,
                    peerLabel = context.getString(R.string.status_waiting_connection)
                )

                launchMediaAcceptLoop(mServer)
                launchControlAcceptLoop(cServer, mServer.localPort)
            }.onFailure { err ->
                RideLinkLogger.e(TAG, "Failed to start mTLS server", err)
                val msg = context.getString(R.string.error_connection_start)
                _sessionState.update {
                    it.copy(
                        state = MirrorSessionState.ERROR,
                        error = RideLinkError.SocketFailure(msg, err),
                        errorMessage = msg
                    )
                }
            }
        }
    }

    private fun launchControlAcceptLoop(cServer: SSLServerSocket, mediaPort: Int) {
        controlAcceptJob?.cancel()
        controlAcceptJob = scope.launch {
            while (isActive && !cServer.isClosed) {
                val client = runCatching { cServer.accept() as SSLSocket }.getOrNull() ?: break
                if (handshakePermits.tryAcquire()) {
                    launch {
                        try {
                            handleControlClient(client, mediaPort)
                        } finally {
                            handshakePermits.release()
                        }
                    }
                } else {
                    runCatching { client.close() }
                }
            }
        }
    }

    private suspend fun handleControlClient(client: SSLSocket, mediaPort: Int) {
        client.tcpNoDelay = true
        client.soTimeout = PRE_AUTH_TIMEOUT_MS

        val clientFp = runCatching {
            client.startHandshake()
            PinnedTlsFactory.extractPeerFingerprintSha256(client)
        }.getOrElse { err ->
            RideLinkLogger.w(TAG, "Control mTLS handshake failed from ${client.inetAddress?.hostAddress}", err)
            runCatching { client.close() }
            return
        }

        val input = DataInputStream(BufferedInputStream(client.inputStream, 16 * 1024))
        val output = DataOutputStream(BufferedOutputStream(client.outputStream, 16 * 1024))

        val firstEnvelope = runCatching { RideLinkProtocol.readControl(input) }.getOrElse {
            runCatching { client.close() }
            return
        }

        val peerName = PairingValidation.sanitizeDeviceName(firstEnvelope.deviceName, "RideLink Presenter")
        val remoteIp = client.inetAddress?.hostAddress ?: "Direct Wi-Fi"

        val authorized = when (firstEnvelope.type) {
            ControlMessageType.AUTH_TRUSTED_REQUEST -> {
                if (trustedPeerStore.isTrusted(clientFp)) {
                    true
                } else {
                    sendRejectAndClose(output, client, "Device is not paired. Reconnect via Direct Wireless.")
                    false
                }
            }

            ControlMessageType.PAIR_REQUEST -> {
                if (pendingApprovalDeferred != null) {
                    sendRejectAndClose(output, client, "Another pairing request is already pending.")
                    false
                } else if (!nonceManager.consumeAndValidate(firstEnvelope.pairingNonce)) {
                    sendRejectAndClose(output, client, "Direct Wireless pairing token expired or already used.")
                    false
                } else {
                    val approved = requestExplicitUserApproval(
                        PendingPairRequest(
                            peerName = peerName,
                            peerCertFingerprintSha256 = clientFp,
                            remoteAddress = remoteIp
                        )
                    )
                    if (approved) {
                        trustedPeerStore.trustPeer(
                            TrustedPeer(
                                certFingerprintSha256 = clientFp,
                                deviceName = peerName,
                                lastKnownHost = remoteIp.takeIf(PairingValidation::isPrivateLanIpv4)
                            )
                        )
                        true
                    } else {
                        sendRejectAndClose(output, client, "Pairing was declined.")
                        false
                    }
                }
            }

            else -> {
                sendRejectAndClose(output, client, "Unauthorized initial message.")
                false
            }
        }

        if (!authorized) return

        closeActiveSessionSocketsOnly()
        activeControlSocket = client
        activeControlOut = output
        client.soTimeout = ACTIVE_CONTROL_TIMEOUT_MS
        runCatching { client.keepAlive = true }
        runCatching { client.trafficClass = DSCP_EXPEDITED_FORWARDING }
        acquireLowLatencyWifiLock()

        val sessionId = UUID.randomUUID().toString()
        val bindToken = generateRandomHex(16)
        authorizedMedia = AuthorizedMediaSession(
            clientCertFp = clientFp,
            sessionId = sessionId,
            mediaBindToken = bindToken
        )

        val approvedSent = runCatching {
            controlWriteMutex.withLock {
                RideLinkProtocol.writeControl(
                    output,
                    ControlEnvelope(
                        sessionId = sessionId,
                        sentElapsedMs = SystemClock.elapsedRealtime(),
                        type = ControlMessageType.PAIR_APPROVED,
                        deviceName = localDeviceName,
                        mediaPort = mediaPort,
                        mediaBindToken = bindToken
                    )
                )
            }
        }.isSuccess

        if (!approvedSent) {
            if (activeControlSocket === client) closeActiveSessionSocketsOnly()
            return
        }

        estimatedClockOffsetMs = null
        latencyTracker.reset()
        _sessionState.value = MirrorSessionUiState(
            state = MirrorSessionState.CONNECTED_IDLE,
            peerLabel = peerName,
            peerFingerprint = clientFp
        )

        startWatchdog()

        runCatching {
            while (scope.isActive && !client.isClosed && activeControlSocket === client) {
                val env = RideLinkProtocol.readControl(input)
                when (env.type) {
                    ControlMessageType.HEARTBEAT -> {
                        val now = SystemClock.elapsedRealtime()
                        if (env.sentElapsedMs > 0L) {
                            estimatedClockOffsetMs = now - env.sentElapsedMs
                        }
                        controlWriteMutex.withLock {
                            RideLinkProtocol.writeControl(
                                output,
                                ControlEnvelope(
                                    sessionId = sessionId,
                                    sequence = env.sequence,
                                    sentElapsedMs = now,
                                    echoedSenderElapsedMs = env.sentElapsedMs,
                                    type = ControlMessageType.HEARTBEAT_ACK
                                )
                            )
                        }
                    }

                    ControlMessageType.SESSION_START -> {
                        val now = SystemClock.elapsedRealtime()
                        acceptingMediaFrames = true
                        lastMediaFrameArrivalMs = now
                        latencyTracker.reset()
                        sequenceValidator.reset()
                        _sessionState.update {
                            it.copy(
                                state = MirrorSessionState.STREAMING,
                                sessionStartedElapsedMs = it.sessionStartedElapsedMs ?: now,
                                sessionNotice = null,
                                error = null,
                                errorMessage = null
                            )
                        }
                    }

                    ControlMessageType.SESSION_STOP -> {
                        acceptingMediaFrames = false
                        lastMediaFrameArrivalMs = 0L
                        latencyTracker.reset()
                        sequenceValidator.reset()
                        _sessionState.update {
                            it.copy(
                                state = MirrorSessionState.CONNECTED_IDLE,
                                sessionStartedElapsedMs = null,
                                metrics = StreamMetrics(),
                                sessionNotice = context.getString(R.string.status_navigation_stopped_viewer)
                            )
                        }
                        _latestFrame.value = null
                        decoder.clear()
                    }

                    ControlMessageType.PEER_OFFLINE -> {
                        val offlinePeerName = env.deviceName?.takeIf { it.isNotBlank() } ?: peerName
                        acceptingMediaFrames = false
                        lastMediaFrameArrivalMs = 0L
                        latencyTracker.reset()
                        sequenceValidator.reset()
                        watchdogJob?.cancel()
                        watchdogJob = null
                        if (activeControlSocket === client) {
                            releaseLowLatencyWifiLock()
                            closeActiveSessionSocketsOnly()
                            _sessionState.value = MirrorSessionUiState(
                                state = MirrorSessionState.IDLE,
                                peerLabel = context.getString(R.string.status_ready_for_connection),
                                sessionNotice = context.getString(R.string.status_peer_went_offline, offlinePeerName)
                            )
                            _latestFrame.value = null
                            decoder.clear()
                        } else {
                            runCatching { client.close() }
                        }
                        return
                    }

                    ControlMessageType.FORGET_PEER -> {
                        trustedPeerStore.forgetPeer(clientFp)
                        break
                    }

                    else -> Unit
                }
            }
        }

        if (activeControlSocket === client) {
            acceptingMediaFrames = false
            watchdogJob?.cancel()
            watchdogJob = null
            releaseLowLatencyWifiLock()
            closeActiveSessionSocketsOnly()
            _sessionState.value = MirrorSessionUiState(
                state = MirrorSessionState.IDLE,
                peerLabel = context.getString(R.string.status_ready_for_connection)
            )
            _latestFrame.value = null
            decoder.clear()
        } else {
            runCatching { client.close() }
        }
    }

    private fun launchMediaAcceptLoop(mServer: SSLServerSocket) {
        mediaAcceptJob?.cancel()
        mediaAcceptJob = scope.launch {
            while (isActive && !mServer.isClosed) {
                val mediaSock = runCatching { mServer.accept() as SSLSocket }.getOrNull() ?: break
                launch { handleMediaClient(mediaSock) }
            }
        }
    }

    private fun handleMediaClient(sock: SSLSocket) {
        sock.tcpNoDelay = true
        sock.receiveBufferSize = 256 * 1024
        sock.soTimeout = PRE_AUTH_TIMEOUT_MS

        val auth = authorizedMedia
        val clientFp = runCatching {
            sock.startHandshake()
            PinnedTlsFactory.extractPeerFingerprintSha256(sock)
        }.getOrElse {
            runCatching { sock.close() }
            return
        }

        if (auth == null || !PinnedTlsFactory.constantTimeEquals(clientFp, auth.clientCertFp)) {
            runCatching { sock.close() }
            return
        }

        val input = DataInputStream(BufferedInputStream(sock.inputStream, 64 * 1024))
        val bindHello = runCatching { RideLinkProtocol.readMediaBind(input) }.getOrElse {
            runCatching { sock.close() }
            return
        }

        val validToken = bindHello.sessionId == auth.sessionId &&
            PinnedTlsFactory.constantTimeEquals(bindHello.mediaBindToken, auth.mediaBindToken)
        if (!validToken || !auth.mediaBound.compareAndSet(false, true)) {
            runCatching { sock.close() }
            return
        }

        sock.soTimeout = 0
        runCatching { sock.keepAlive = true }
        activeMediaSocket?.let { runCatching { it.close() } }
        activeMediaSocket = sock
        sequenceValidator.reset()

        var fpsStartMs = SystemClock.elapsedRealtime()
        var fpsCount = 0
        var totalFrames = 0L
        var corruptFrames = 0L
        var measuredFps = 0f

        runCatching {
            while (scope.isActive && !sock.isClosed && authorizedMedia?.sessionId == auth.sessionId) {
                val frame = RideLinkProtocol.readMediaFrame(input)
                if (!acceptingMediaFrames) {
                    continue
                }
                if (!sequenceValidator.shouldAccept(frame.sequence)) {
                    continue
                }
                val bitmap = decoder.decode(frame.payload, frame.width, frame.height)
                if (bitmap == null) {
                    corruptFrames++
                    RideLinkLogger.w(TAG, "Dropped corrupt frame seq=${frame.sequence}")
                    continue
                }
                if (!acceptingMediaFrames) {
                    continue
                }

                val now = SystemClock.elapsedRealtime()
                lastMediaFrameArrivalMs = now
                totalFrames++
                fpsCount++

                val windowElapsed = now - fpsStartMs
                if (windowElapsed >= 1000L) {
                    measuredFps = fpsCount * 1000f / windowElapsed
                    fpsStartMs = now
                    fpsCount = 0
                }

                val offset = estimatedClockOffsetMs
                val freshnessMs = if (offset != null && frame.capturedElapsedMs > 0L) {
                    (now - (frame.capturedElapsedMs + offset)).coerceIn(0L, 5_000L)
                } else {
                    0L
                }
                val p95Ms = if (offset != null) latencyTracker.record(freshnessMs) else 0L

                _latestFrame.value = bitmap
                _sessionState.update { state ->
                    state.copy(
                        state = MirrorSessionState.STREAMING,
                        sessionStartedElapsedMs = state.sessionStartedElapsedMs ?: now,
                        metrics = StreamMetrics(
                            fps = measuredFps,
                            lastFrameBytes = frame.payload.size,
                            frameCount = totalFrames,
                            rejectedFrameCount = sequenceValidator.rejectedFrameCount(),
                            corruptFrameCount = corruptFrames,
                            estimatedFreshnessMs = freshnessMs,
                            p95FreshnessMs = p95Ms,
                            lastFrameAgeMs = 0L,
                            isStale = false
                        ),
                        error = null,
                        errorMessage = null
                    )
                }
            }
        }

        runCatching { sock.close() }
    }

    private suspend fun requestExplicitUserApproval(request: PendingPairRequest): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        pendingApprovalDeferred?.cancel()
        pendingApprovalDeferred = deferred
        _pendingPairRequest.value = request

        val approved = withTimeoutOrNull(40_000L) { deferred.await() } ?: false
        _pendingPairRequest.value = null
        pendingApprovalDeferred = null
        return approved
    }

    override fun approvePendingPair(approve: Boolean) {
        pendingApprovalDeferred?.complete(approve)
    }

    override fun revokePeer(fingerprintSha256: String) {
        trustedPeerStore.forgetPeer(fingerprintSha256)
        val auth = authorizedMedia
        if (auth != null && PinnedTlsFactory.constantTimeEquals(auth.clientCertFp, fingerprintSha256.lowercase())) {
            val out = activeControlOut
            scope.launch {
                if (out != null) {
                    runCatching {
                        controlWriteMutex.withLock {
                            RideLinkProtocol.writeControl(
                                out,
                                ControlEnvelope(
                                    sessionId = auth.sessionId,
                                    sentElapsedMs = SystemClock.elapsedRealtime(),
                                    type = ControlMessageType.FORGET_PEER
                                )
                            )
                        }
                    }
                }
                closeActiveSessionSocketsOnly()
                releaseLowLatencyWifiLock()
                acceptingMediaFrames = false
                _sessionState.value = MirrorSessionUiState(
                    state = MirrorSessionState.IDLE,
                    peerLabel = context.getString(R.string.status_connection_removed)
                )
                _latestFrame.value = null
                decoder.clear()
            }
        }
    }

    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive) {
                delay(200L)
                val current = _sessionState.value
                if (current.state == MirrorSessionState.STREAMING && lastMediaFrameArrivalMs > 0L) {
                    val now = SystemClock.elapsedRealtime()
                    val ageMs = (now - lastMediaFrameArrivalMs).coerceAtLeast(0L)
                    val stale = sequenceValidator.isFrameStale(lastMediaFrameArrivalMs, now)
                    if (stale != current.metrics.isStale || stale) {
                        _sessionState.update { state ->
                            state.copy(
                                metrics = state.metrics.copy(
                                    lastFrameAgeMs = ageMs,
                                    isStale = stale
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    private fun sendRejectAndClose(out: DataOutputStream, sock: SSLSocket, reason: String) {
        runCatching {
            RideLinkProtocol.writeControl(
                out,
                ControlEnvelope(
                    sentElapsedMs = SystemClock.elapsedRealtime(),
                    type = ControlMessageType.PAIR_REJECTED,
                    reason = reason
                )
            )
        }
        runCatching { sock.close() }
    }

    private fun closeActiveSessionSocketsOnly() {
        authorizedMedia = null
        runCatching { activeMediaSocket?.close() }
        runCatching { activeControlOut?.close() }
        runCatching { activeControlSocket?.close() }
        activeMediaSocket = null
        activeControlOut = null
        activeControlSocket = null
    }

    private fun sendPeerOfflineAndClose(
        out: DataOutputStream?,
        sock: SSLSocket?,
        sessionId: String
    ) {
        if (out == null && sock == null) return
        val future = byeExecutor.submit {
            try {
                if (out != null && sock != null && !sock.isClosed) {
                    RideLinkProtocol.writeControl(
                        out,
                        ControlEnvelope(
                            sessionId = sessionId,
                            sentElapsedMs = SystemClock.elapsedRealtime(),
                            type = ControlMessageType.PEER_OFFLINE,
                            deviceName = localDeviceName,
                            reason = "Viewer went offline"
                        )
                    )
                }
            } catch (_: Exception) {
            } finally {
                try { out?.close() } catch (_: Exception) {}
                try { sock?.close() } catch (_: Exception) {}
            }
        }
        try {
            future.get(BYE_FLUSH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            try { sock?.close() } catch (_: Exception) {}
        }
    }

    override fun stopServer() {
        acceptingMediaFrames = false
        startServerJob?.cancel()
        startServerJob = null
        pendingApprovalDeferred?.complete(false)
        pendingApprovalDeferred = null
        _pendingPairRequest.value = null
        watchdogJob?.cancel()
        watchdogJob = null
        controlAcceptJob?.cancel()
        controlAcceptJob = null
        mediaAcceptJob?.cancel()
        mediaAcceptJob = null

        val sessionId = authorizedMedia?.sessionId.orEmpty()
        val ctrlOut = activeControlOut
        val ctrlSock = activeControlSocket
        activeControlOut = null
        activeControlSocket = null

        sendPeerOfflineAndClose(ctrlOut, ctrlSock, sessionId)

        closeActiveSessionSocketsOnly()
        releaseLowLatencyWifiLock()
        runCatching { mediaServer?.close() }
        runCatching { controlServer?.close() }
        mediaServer = null
        controlServer = null
        _activeControlPort.value = 0
        _sessionState.value = MirrorSessionUiState(state = MirrorSessionState.IDLE)
        _latestFrame.value = null
        decoder.clear()
    }

    override fun clearError() {
        _sessionState.update { it.copy(error = null, errorMessage = null) }
    }

    override fun clearNotice() {
        _sessionState.update { it.copy(sessionNotice = null) }
    }

    @Synchronized
    private fun acquireLowLatencyWifiLock() {
        runCatching {
            val existing = lowLatencyWifiLock ?: run {
                val wm = context.applicationContext.getSystemService(WifiManager::class.java) ?: return
                wm.createWifiLock(
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY,
                    "RideLink::ViewerLowLatencyWifiLock"
                ).apply { setReferenceCounted(false) }.also { lowLatencyWifiLock = it }
            }
            if (!existing.isHeld) {
                existing.acquire()
            }
        }
    }

    @Synchronized
    private fun releaseLowLatencyWifiLock() {
        runCatching {
            if (lowLatencyWifiLock?.isHeld == true) {
                lowLatencyWifiLock?.release()
            }
        }
        lowLatencyWifiLock = null
    }

    private fun generateRandomHex(numBytes: Int): String {
        val bytes = ByteArray(numBytes)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "ReceiverTransport"
        const val DEFAULT_CONTROL_PORT = 44771
        private const val PRE_AUTH_TIMEOUT_MS = 6_000
        private const val ACTIVE_CONTROL_TIMEOUT_MS = 10_000
        private const val VIEWER_STALE_THRESHOLD_MS = 1_500L
        private const val DSCP_EXPEDITED_FORWARDING = 0xB8
        private const val BYE_FLUSH_TIMEOUT_MS = 180L
    }
}
