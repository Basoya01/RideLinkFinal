package com.ridelink.data.mirroring

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.MapColorScheme
import com.google.android.libraries.navigation.ForceNightMode
import com.google.android.libraries.navigation.NavigationView
import com.google.android.libraries.navigation.OnNavigationUiChangedListener
import com.ridelink.R
import com.ridelink.RideLinkApp
import com.ridelink.core.common.RideLinkLogger
import com.ridelink.domain.navigation.NavigationRepository
import com.ridelink.domain.pairing.DirectLinkClientRepository
import com.ridelink.domain.session.FrameEncoder
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

class ProjectionCaptureService : Service() {

    @Inject
    lateinit var senderTransport: DualSocketMtlsSenderTransport

    @Inject
    lateinit var encoder: FrameEncoder

    @Inject
    lateinit var navigationRepository: NavigationRepository

    @Inject
    lateinit var directLinkClient: DirectLinkClientRepository

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        RideLinkLogger.e(TAG, "Unhandled capture pipeline error", throwable)
    }
    private val captureScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + exceptionHandler)

    private var isArmed: Boolean = false
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var consumerJob: Job? = null
    private var frameRefreshJob: Job? = null
    private var scratchPaddedBitmap: Bitmap? = null

    private var offscreenWindowManager: WindowManager? = null
    private var offscreenNavigationView: NavigationView? = null
    private var offscreenGoogleMap: GoogleMap? = null
    private var offscreenNavUiListener: OnNavigationUiChangedListener? = null

    private var partialWakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    @Volatile private var captureWidth: Int = 720
    @Volatile private var captureHeight: Int = 1280
    @Volatile private var captureDpi: Int = 300
    @Volatile private var isDarkTheme: Boolean = false
    @Volatile private var isStreamingFrames: Boolean = false
    @Volatile private var isShuttingDown: Boolean = false
    @Volatile private var lastFrameSentElapsedMs: Long = 0L
    @Volatile private var lastEncodedFrame: CachedEncodedFrame? = null
    private var lastCaptureElapsedMs: Long = 0L

    private val minFrameIntervalMs = 66L

    private val frameChannel = Channel<CapturedFrame>(
        capacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
        onUndeliveredElement = { dropped -> dropped.bitmap.recycle() }
    )

    private data class CapturedFrame(
        val bitmap: Bitmap,
        val capturedAtElapsedMs: Long
    )

    private data class CachedEncodedFrame(
        val bytes: ByteArray,
        val width: Int,
        val height: Int
    )

    override fun onCreate() {
        super.onCreate()
        (application as RideLinkApp).appComponent.inject(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_ARM_OFFSCREEN -> {
                isShuttingDown = false
                isDarkTheme = intent.getBooleanExtra(EXTRA_DARK_THEME, false)
                armOffscreenDisplay()
            }

            ACTION_UPDATE_THEME -> {
                if (isShuttingDown) return START_NOT_STICKY
                isDarkTheme = intent.getBooleanExtra(EXTRA_DARK_THEME, isDarkTheme)
                applyOffscreenThemeOnMain()
            }

            ACTION_START_STREAMING -> {
                if (isShuttingDown) return START_NOT_STICKY
                startOffscreenNavigationStreaming()
            }
            ACTION_PAUSE_STREAMING -> {
                if (isShuttingDown) return START_NOT_STICKY
                pauseFrameStreaming()
            }
            ACTION_STOP_SERVICE -> {
                isShuttingDown = true
                releaseAllAndStopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun armOffscreenDisplay() {
        if (!Settings.canDrawOverlays(this)) {
            RideLinkLogger.w(TAG, "Overlay permission missing; refusing to arm offscreen VirtualDisplay")
            releaseAllAndStopSelf()
            return
        }

        releaseCaptureResources()

        ensureNotificationChannel()
        val notification = buildNotification(getString(R.string.notification_offscreen_ready))
        val fgsType = if (hasLocationPermission()) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)

        val metrics = resources.displayMetrics
        val scaled = computeScaledMetrics(
            rawW = metrics.widthPixels,
            rawH = metrics.heightPixels,
            rawDpi = metrics.densityDpi,
            maxShortSide = 720
        )
        captureWidth = scaled.width
        captureHeight = scaled.height
        captureDpi = scaled.dpi

        captureThread = HandlerThread("RideLinkCaptureThread").apply { start() }
        captureHandler = Handler(captureThread!!.looper)
        isArmed = true

        senderTransport.setProjectionArmed(true)
        startFrameConsumer()
        RideLinkLogger.d(TAG, "Armed offscreen VirtualDisplay (${captureWidth}x${captureHeight} @ ${captureDpi}dpi)")
    }

    @SuppressLint("MissingPermission")
    private fun startOffscreenNavigationStreaming() {
        if (isShuttingDown || !isArmed) return
        if (isStreamingFrames && offscreenNavigationView != null) return
        val handler = captureHandler ?: return

        acquireScreenOffLocks()
        teardownOffscreenPresentation()

        try {
            val reader = ImageReader.newInstance(
                captureWidth,
                captureHeight,
                PixelFormat.RGBA_8888,
                3
            )
            reader.setOnImageAvailableListener({ r -> onFrameProduced(r) }, handler)

            val displayManager = getSystemService(DisplayManager::class.java)
            val vd = displayManager.createVirtualDisplay(
                "RideLinkOffscreenCluster",
                captureWidth,
                captureHeight,
                captureDpi,
                reader.surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
            )

            val display = vd.display
            val windowContext: Context = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    createWindowContext(display, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                    createDisplayContext(display)
                        .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
                }
                else -> createDisplayContext(display)
            }
            val themedContext = ContextThemeWrapper(windowContext, R.style.Theme_RideLink)
            val wm = windowContext.getSystemService(WindowManager::class.java)

            val navView = NavigationView(themedContext)
            navView.onCreate(null)
            navView.onStart()
            navView.onResume()
            navView.setNavigationUiEnabled(true)
            navView.setHeaderEnabled(true)
            navView.setEtaCardEnabled(true)
            navView.setRecenterButtonEnabled(false)
            navView.setReportIncidentButtonEnabled(false)
            navView.setForceNightMode(
                if (isDarkTheme) ForceNightMode.FORCE_NIGHT else ForceNightMode.FORCE_DAY
            )

            val uiChangedListener = OnNavigationUiChangedListener { enabled ->
                RideLinkLogger.d(
                    TAG,
                    "Offscreen NavigationView onNavigationUiChanged: enabled=$enabled, " +
                        "size=${navView.width}x${navView.height}"
                )
                if (enabled) {
                    navView.post { navView.requestLayout() }
                }
            }
            runCatching { navView.addOnNavigationUiChangedListener(uiChangedListener) }
                .onFailure { err ->
                    RideLinkLogger.w(TAG, "Unable to attach offscreen OnNavigationUiChangedListener", err)
                }
            offscreenNavUiListener = uiChangedListener

            val layoutParams = WindowManager.LayoutParams(
                captureWidth,
                captureHeight,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.RGBA_8888
            )
            wm.addView(navView, layoutParams)
            RideLinkLogger.d(
                TAG,
                "Offscreen NavigationView attached to VirtualDisplay (${captureWidth}x${captureHeight})"
            )

            navView.getMapAsync { map ->
                if (offscreenNavigationView !== navView) return@getMapAsync
                offscreenGoogleMap = map
                RideLinkLogger.d(
                    TAG,
                    "Offscreen GoogleMap ready: size=${navView.width}x${navView.height}, " +
                        "navUiEnabled=${runCatching { navView.isNavigationUiEnabled }.getOrDefault(false)}"
                )
                applyOffscreenThemeOnMain()
                applyOffscreenMapColorScheme(map)
                runCatching {
                    navView.setNavigationUiEnabled(true)
                    navView.setHeaderEnabled(true)
                    navView.setEtaCardEnabled(true)
                    navView.setRecenterButtonEnabled(false)
                    navView.setReportIncidentButtonEnabled(false)
                    map.uiSettings.isMyLocationButtonEnabled = false
                    if (hasLocationPermission()) {
                        map.isMyLocationEnabled = true
                        map.followMyLocation(GoogleMap.CameraPerspective.TILTED)
                    }
                    navView.post { navView.requestLayout() }
                }.onFailure { err ->
                    RideLinkLogger.w(TAG, "Offscreen GoogleMap camera follow deferred", err)
                }
            }

            imageReader = reader
            virtualDisplay = vd
            offscreenWindowManager = wm
            offscreenNavigationView = navView
            lastEncodedFrame = null
            lastFrameSentElapsedMs = 0L
            isStreamingFrames = true
            startStaticFrameKeepalive()
            updateNotification(getString(R.string.notification_offscreen_streaming))
            RideLinkLogger.d(TAG, "Offscreen NavigationView streaming started")
        } catch (err: Throwable) {
            RideLinkLogger.e(TAG, "Offscreen VirtualDisplay setup failed", err)
            stopStaticFrameKeepalive()
            teardownOffscreenPresentation()
            releaseScreenOffLocks()
            isStreamingFrames = false
            senderTransport.reportCaptureFailure(getString(R.string.error_offscreen_capture_failed))
            updateNotification(getString(R.string.status_connection_paused))
        }
    }

    private fun applyOffscreenThemeOnMain() {
        val navView = offscreenNavigationView ?: return
        val nightMode = if (isDarkTheme) ForceNightMode.FORCE_NIGHT else ForceNightMode.FORCE_DAY
        try {
            navView.setForceNightMode(nightMode)
        } catch (err: RuntimeException) {
            RideLinkLogger.w(TAG, "Unable to update offscreen night mode", err)
        }
        offscreenGoogleMap?.let(::applyOffscreenMapColorScheme)
    }

    private fun applyOffscreenMapColorScheme(map: GoogleMap) {
        val scheme = if (isDarkTheme) MapColorScheme.DARK else MapColorScheme.LIGHT
        try {
            map.mapColorScheme = scheme
        } catch (err: RuntimeException) {
            RideLinkLogger.w(TAG, "Unable to update offscreen map color scheme", err)
        }
    }

    private fun teardownOffscreenPresentation() {
        offscreenGoogleMap = null

        val navView = offscreenNavigationView
        offscreenNavigationView = null
        val uiListener = offscreenNavUiListener
        offscreenNavUiListener = null
        val wm = offscreenWindowManager
        offscreenWindowManager = null

        if (navView != null) {
            RideLinkLogger.d(TAG, "Tearing down offscreen NavigationView presentation")
            if (uiListener != null) {
                runCatching { navView.removeOnNavigationUiChangedListener(uiListener) }
            }
            try { navView.onPause() } catch (_: RuntimeException) {}
            try { navView.onStop() } catch (_: RuntimeException) {}
            try { navView.onDestroy() } catch (_: RuntimeException) {}
            try { wm?.removeViewImmediate(navView) } catch (_: RuntimeException) {}
        }

        try { virtualDisplay?.surface = null } catch (_: RuntimeException) {}
        try { virtualDisplay?.release() } catch (_: RuntimeException) {}
        virtualDisplay = null

        try { imageReader?.close() } catch (_: RuntimeException) {}
        imageReader = null
    }

    private fun onFrameProduced(reader: ImageReader) {
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        try {
            if (!isStreamingFrames) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastCaptureElapsedMs < minFrameIntervalMs) return
            lastCaptureElapsedMs = now

            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val paddedWidth = image.width + rowPadding / pixelStride

            val finalBitmap = if (paddedWidth != image.width) {
                val scratch = scratchPaddedBitmap?.takeIf {
                    !it.isRecycled && it.width == paddedWidth && it.height == image.height
                } ?: createBitmap(paddedWidth, image.height).also {
                    scratchPaddedBitmap?.recycle()
                    scratchPaddedBitmap = it
                }
                scratch.copyPixelsFromBuffer(buffer)
                Bitmap.createBitmap(scratch, 0, 0, image.width, image.height)
            } else {
                createBitmap(image.width, image.height).apply {
                    copyPixelsFromBuffer(buffer)
                }
            }

            val sent = frameChannel.trySend(CapturedFrame(finalBitmap, now))
            if (sent.isFailure) {
                finalBitmap.recycle()
            }
        } finally {
            image.close()
        }
    }

    private fun startFrameConsumer() {
        consumerJob?.cancel()
        val transport = senderTransport
        consumerJob = captureScope.launch {
            for (frame in frameChannel) {
                try {
                    if (!isStreamingFrames) continue
                    val ageBeforeEncode = SystemClock.elapsedRealtime() - frame.capturedAtElapsedMs
                    if (ageBeforeEncode > MAX_PRE_ENCODE_AGE_MS) continue

                    val encodeStart = SystemClock.elapsedRealtime()
                    val encoded = encoder.encode(frame.bitmap)
                    val encodeTimeMs = (SystemClock.elapsedRealtime() - encodeStart).coerceAtLeast(0L)

                    lastEncodedFrame = CachedEncodedFrame(
                        bytes = encoded,
                        width = frame.bitmap.width,
                        height = frame.bitmap.height
                    )
                    lastFrameSentElapsedMs = SystemClock.elapsedRealtime()

                    transport.sendMediaFrame(
                        encodedBytes = encoded,
                        width = frame.bitmap.width,
                        height = frame.bitmap.height,
                        capturedAtElapsedMs = frame.capturedAtElapsedMs,
                        encodeTimeMs = encodeTimeMs
                    )
                } finally {
                    frame.bitmap.recycle()
                }
            }
        }
    }

    private fun startStaticFrameKeepalive() {
        frameRefreshJob?.cancel()
        if (!::senderTransport.isInitialized) return
        val transport = senderTransport
        frameRefreshJob = captureScope.launch {
            while (isActive && isStreamingFrames) {
                delay(STATIC_FRAME_POLL_MS)
                if (!isStreamingFrames) break
                val cached = lastEncodedFrame ?: continue
                val now = SystemClock.elapsedRealtime()
                if (lastFrameSentElapsedMs > 0L && now - lastFrameSentElapsedMs >= IDLE_FRAME_REFRESH_MS) {
                    lastFrameSentElapsedMs = now
                    transport.sendMediaFrame(
                        encodedBytes = cached.bytes,
                        width = cached.width,
                        height = cached.height,
                        capturedAtElapsedMs = now,
                        encodeTimeMs = 0L
                    )
                }
            }
        }
    }

    private fun stopStaticFrameKeepalive() {
        frameRefreshJob?.cancel()
        frameRefreshJob = null
        lastEncodedFrame = null
        lastFrameSentElapsedMs = 0L
    }

    private fun pauseFrameStreaming() {
        if (isShuttingDown || !isArmed) return
        isStreamingFrames = false
        stopStaticFrameKeepalive()
        teardownOffscreenPresentation()
        releaseScreenOffLocks()
        updateNotification(getString(R.string.status_connection_paused))
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireScreenOffLocks() {
        if (partialWakeLock == null) {
            val pm = getSystemService(PowerManager::class.java)
            partialWakeLock = pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "RideLink::ClusterMirrorWakeLock"
            ).apply {
                setReferenceCounted(false)
            }
        }
        if (partialWakeLock?.isHeld == false) {
            partialWakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS)
        }

        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            wifiLock = wm.createWifiLock(
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY,
                "RideLink::ClusterMirrorWifiLock"
            ).apply {
                setReferenceCounted(false)
            }
        }
        if (wifiLock?.isHeld == false) {
            wifiLock?.acquire()
        }
    }

    private fun releaseScreenOffLocks() {
        try {
            if (partialWakeLock?.isHeld == true) {
                partialWakeLock?.release()
            }
        } catch (_: RuntimeException) {}
        partialWakeLock = null

        try {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        } catch (_: RuntimeException) {}
        wifiLock = null
    }

    private fun releaseCaptureResources() {
        isArmed = false
        isStreamingFrames = false
        stopStaticFrameKeepalive()
        consumerJob?.cancel()
        consumerJob = null

        teardownOffscreenPresentation()
        releaseScreenOffLocks()

        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null

        try { scratchPaddedBitmap?.recycle() } catch (_: RuntimeException) {}
        scratchPaddedBitmap = null

        if (::senderTransport.isInitialized) {
            senderTransport.setProjectionArmed(false)
        }
    }

    private fun releaseAllAndStopSelf() {
        isShuttingDown = true
        releaseCaptureResources()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        runCatching { getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        RideLinkLogger.d(TAG, "App task removed from recents; stopping foreground capture service and guidance")
        isShuttingDown = true
        releaseCaptureResources()
        if (::senderTransport.isInitialized) {
            runCatching { senderTransport.disconnectForShutdown("Presenter app closed") }
                .onFailure { err -> RideLinkLogger.w(TAG, "Unable to disconnect sender on task removal", err) }
        }
        if (::directLinkClient.isInitialized) {
            runCatching {
                directLinkClient.stopScanning()
                directLinkClient.releaseDirectLink()
            }.onFailure { err -> RideLinkLogger.w(TAG, "Unable to release direct link on task removal", err) }
        }
        if (::navigationRepository.isInitialized) {
            runCatching { navigationRepository.stopGuidance() }
                .onFailure { err -> RideLinkLogger.w(TAG, "Unable to stop guidance on task removal", err) }
        }
        releaseAllAndStopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isShuttingDown = true
        releaseCaptureResources()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        runCatching { getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
        captureScope.cancel()
        super.onDestroy()
    }

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
    }

    private data class ScaledDisplayMetrics(
        val width: Int,
        val height: Int,
        val dpi: Int
    )

    private fun computeScaledMetrics(
        rawW: Int,
        rawH: Int,
        rawDpi: Int,
        maxShortSide: Int
    ): ScaledDisplayMetrics {
        val shortSide = minOf(rawW, rawH).coerceAtLeast(1)
        val scale = if (shortSide > maxShortSide) maxShortSide.toFloat() / shortSide else 1f
        val w = (((rawW * scale).toInt() / 2) * 2).coerceAtLeast(320)
        val h = (((rawH * scale).toInt() / 2) * 2).coerceAtLeast(320)
        val dpi = (rawDpi * scale).toInt().coerceIn(160, 480)
        return ScaledDisplayMetrics(width = w, height = h, dpi = dpi)
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.projection_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.projection_channel_desc)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(contentText: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_directions)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private fun updateNotification(contentText: String) {
        if (isShuttingDown) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(contentText))
    }

    companion object {
        private const val TAG = "ProjectionService"
        private const val CHANNEL_ID = "ridelink_projection_channel"
        private const val NOTIFICATION_ID = 4477
        private const val WAKE_LOCK_TIMEOUT_MS = 4L * 60L * 60L * 1_000L
        private const val MAX_PRE_ENCODE_AGE_MS = 450L
        private const val STATIC_FRAME_POLL_MS = 350L
        private const val IDLE_FRAME_REFRESH_MS = 600L

        const val ACTION_ARM_OFFSCREEN = "com.ridelink.action.ARM_OFFSCREEN"
        const val ACTION_UPDATE_THEME = "com.ridelink.action.UPDATE_THEME"
        const val ACTION_START_STREAMING = "com.ridelink.action.START_STREAMING"
        const val ACTION_PAUSE_STREAMING = "com.ridelink.action.PAUSE_STREAMING"
        const val ACTION_STOP_SERVICE = "com.ridelink.action.STOP_SERVICE"

        const val EXTRA_DARK_THEME = "extra_dark_theme"

        fun createArmOffscreenIntent(context: Context, isDarkTheme: Boolean): Intent =
            Intent(context, ProjectionCaptureService::class.java).apply {
                action = ACTION_ARM_OFFSCREEN
                putExtra(EXTRA_DARK_THEME, isDarkTheme)
            }

        fun createUpdateThemeIntent(context: Context, isDarkTheme: Boolean): Intent =
            Intent(context, ProjectionCaptureService::class.java).apply {
                action = ACTION_UPDATE_THEME
                putExtra(EXTRA_DARK_THEME, isDarkTheme)
            }

        fun createStartStreamingIntent(context: Context): Intent =
            Intent(context, ProjectionCaptureService::class.java).apply {
                action = ACTION_START_STREAMING
            }

        fun createPauseStreamingIntent(context: Context): Intent =
            Intent(context, ProjectionCaptureService::class.java).apply {
                action = ACTION_PAUSE_STREAMING
            }

        fun createStopServiceIntent(context: Context): Intent =
            Intent(context, ProjectionCaptureService::class.java).apply {
                action = ACTION_STOP_SERVICE
            }
    }
}
