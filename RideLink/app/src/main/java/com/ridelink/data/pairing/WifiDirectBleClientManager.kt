package com.ridelink.data.pairing

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import com.ridelink.R
import com.ridelink.core.common.DirectLinkPermissions
import com.ridelink.core.common.RideLinkLogger
import com.ridelink.core.error.RideLinkError
import com.ridelink.core.model.DirectLinkClientState
import com.ridelink.core.model.DirectLinkClientUiState
import com.ridelink.core.model.DiscoveredBleCluster
import com.ridelink.core.model.TrustedPeer
import com.ridelink.core.protocol.BleBootstrapCodec
import com.ridelink.core.protocol.BleBootstrapPayload
import com.ridelink.core.protocol.RideLinkBleSpec
import com.ridelink.core.security.PairingValidation
import com.ridelink.domain.pairing.DirectLinkClientRepository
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
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Presenter-side router-less Direct Link client:
 * 1. Scans BLE beacons filtered strictly to RideLink's GATT Service UUID.
 * 2. Reads fresh Wi-Fi Direct credentials + Viewer SHA-256 cert fingerprint + single-use nonce via BLE GATT.
 * 3. Joins the Viewer's Wi-Fi Direct network using [WifiNetworkSpecifier] WITHOUT NET_CAPABILITY_INTERNET,
 *    preserving 4G/5G cellular internet for Google Maps Navigation SDK & live traffic!
 * 4. Exposes [activeDirectNetwork] so DualSocketMtlsSenderTransport binds mTLS sockets to the direct link.
 */
@Singleton
class WifiDirectBleClientManager @Inject constructor(
    private val context: Context
) : DirectLinkClientRepository {

    private val exceptionHandler = CoroutineExceptionHandler { _, err ->
        RideLinkLogger.e(TAG, "Unhandled Direct Link client coroutine error", err)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val bootstrapMutex = Mutex()
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _clientState = MutableStateFlow(DirectLinkClientUiState())
    override val clientState: StateFlow<DirectLinkClientUiState> = _clientState.asStateFlow()

    private val discoveredMap = ConcurrentHashMap<String, DiscoveredBleCluster>()
    @Volatile private var bleScanner: BluetoothLeScanner? = null
    @Volatile private var activeScanCallback: ScanCallback? = null
    private var pruneJob: Job? = null

    @Volatile private var directNetwork: Network? = null
    @Volatile private var activeJoinedSsid: String? = null
    @Volatile private var directNetworkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var lastReleasedElapsedMs: Long = 0L

    override fun activeDirectNetwork(): Network? = directNetwork

    @SuppressLint("MissingPermission")
    override fun startScanning() {
        if (!DirectLinkPermissions.hasAllPermissions(context, DirectLinkPermissions.requiredClientPermissions())) {
            _clientState.update {
                it.copy(
                    state = DirectLinkClientState.ERROR,
                    errorMessage = context.getString(R.string.direct_link_permissions_required)
                )
            }
            return
        }

        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val btAdapter: BluetoothAdapter? = btManager?.adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            _clientState.update {
                it.copy(
                    state = DirectLinkClientState.ERROR,
                    errorMessage = context.getString(R.string.direct_link_bluetooth_off)
                )
            }
            return
        }

        val scanner = btAdapter.bluetoothLeScanner
        if (scanner == null) {
            _clientState.update {
                it.copy(
                    state = DirectLinkClientState.ERROR,
                    errorMessage = context.getString(R.string.direct_link_ble_scan_unsupported)
                )
            }
            return
        }

        stopScanningInternal(resetToIdle = false)
        discoveredMap.clear()

        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(RideLinkBleSpec.SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                recordScanResult(result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach(::recordScanResult)
            }

            override fun onScanFailed(errorCode: Int) {
                RideLinkLogger.w(TAG, "BLE scan failed with code=$errorCode")
                _clientState.update {
                    it.copy(
                        state = DirectLinkClientState.ERROR,
                        errorMessage = context.getString(R.string.direct_link_ble_scan_failed)
                    )
                }
            }
        }

        activeScanCallback = callback
        bleScanner = scanner

        runCatching {
            scanner.startScan(listOf(filter), settings, callback)
            _clientState.update {
                it.copy(
                    state = DirectLinkClientState.SCANNING,
                    discoveredClusters = emptyList(),
                    statusDetail = context.getString(R.string.direct_link_scanning_clusters),
                    errorMessage = null
                )
            }
            startPruneLoop()
        }.onFailure { err ->
            RideLinkLogger.w(TAG, "Unable to start BLE scan", err)
            stopScanningInternal(resetToIdle = false)
            _clientState.update {
                it.copy(
                    state = DirectLinkClientState.ERROR,
                    errorMessage = context.getString(R.string.direct_link_ble_scan_failed)
                )
            }
        }
    }

    override fun stopScanning() {
        stopScanningInternal(resetToIdle = true)
    }

    override suspend fun bootstrapAndJoin(cluster: DiscoveredBleCluster): Result<BleBootstrapPayload> {
        return bootstrapMutex.withLock {
            bootstrapAndJoinLocked(cluster)
        }
    }

    override suspend fun bootstrapAndJoinSavedPeer(peer: TrustedPeer): Result<BleBootstrapPayload> {
        return bootstrapMutex.withLock {
            val now = SystemClock.elapsedRealtime()
            val cached = discoveredMap.values
                .filter { now - it.lastSeenElapsedMs <= CLUSTER_STALE_MS }
                .sortedByDescending { it.rssi }
                .firstOrNull { it.matchesTrustedPeer(peer) }

            val targetCluster = cached ?: findClusterForSavedPeerLocked(peer)
            if (targetCluster == null) {
                val err = RideLinkError.NetworkUnavailable(
                    context.getString(R.string.direct_link_saved_not_found, peer.deviceName)
                )
                _clientState.update {
                    it.copy(
                        state = DirectLinkClientState.ERROR,
                        statusDetail = null,
                        errorMessage = err.userMessage
                    )
                }
                return@withLock Result.failure(err)
            }
            bootstrapAndJoinLocked(targetCluster)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun findClusterForSavedPeerLocked(peer: TrustedPeer): DiscoveredBleCluster? =
        withContext(Dispatchers.IO) {
            if (!DirectLinkPermissions.hasAllPermissions(context, DirectLinkPermissions.requiredClientPermissions())) {
                return@withContext null
            }
            val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val btAdapter = btManager?.adapter
            val scanner = btAdapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: return@withContext null

            stopScanningInternal(resetToIdle = false)

            _clientState.update {
                it.copy(
                    state = DirectLinkClientState.SCANNING,
                    activeClusterName = peer.deviceName,
                    statusDetail = context.getString(R.string.direct_link_locating_saved, peer.deviceName),
                    errorMessage = null
                )
            }

            val foundDeferred = CompletableDeferred<DiscoveredBleCluster?>()
            val filter = ScanFilter.Builder()
                .setServiceUuid(ParcelUuid(RideLinkBleSpec.SERVICE_UUID))
                .build()
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()

            val lookupCallback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    val cluster = parseScanResult(result) ?: return
                    discoveredMap[cluster.deviceAddress] = cluster
                    publishDiscoveredList()
                    if (cluster.matchesTrustedPeer(peer)) {
                        foundDeferred.complete(cluster)
                    }
                }

                override fun onBatchScanResults(results: MutableList<ScanResult>) {
                    results.forEach { onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, it) }
                }

                override fun onScanFailed(errorCode: Int) {
                    RideLinkLogger.w(TAG, "Saved-peer BLE lookup scan failed with code=$errorCode")
                    foundDeferred.complete(null)
                }
            }

            try {
                scanner.startScan(listOf(filter), settings, lookupCallback)
                withTimeoutOrNull(SAVED_PEER_LOOKUP_TIMEOUT_MS) { foundDeferred.await() }
            } catch (err: Exception) {
                RideLinkLogger.w(TAG, "Saved-peer BLE lookup scan error", err)
                null
            } finally {
                try {
                    scanner.stopScan(lookupCallback)
                } catch (_: Exception) {
                }
            }
        }

    @SuppressLint("MissingPermission")
    private suspend fun bootstrapAndJoinLocked(cluster: DiscoveredBleCluster): Result<BleBootstrapPayload> =
        withContext(Dispatchers.IO) {
            if (!DirectLinkPermissions.hasAllPermissions(context, DirectLinkPermissions.requiredClientPermissions())) {
                val err = RideLinkError.PermissionDenied(context.getString(R.string.direct_link_permissions_required))
                _clientState.update {
                    it.copy(state = DirectLinkClientState.ERROR, errorMessage = err.userMessage)
                }
                return@withContext Result.failure(err)
            }

            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wifiManager == null || !wifiManager.isWifiEnabled) {
                val err = RideLinkError.NetworkUnavailable(context.getString(R.string.direct_link_wifi_off))
                _clientState.update {
                    it.copy(state = DirectLinkClientState.ERROR, errorMessage = err.userMessage)
                }
                return@withContext Result.failure(err)
            }

            val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val btAdapter = btManager?.adapter
            if (btAdapter == null || !btAdapter.isEnabled) {
                val err = RideLinkError.NetworkUnavailable(context.getString(R.string.direct_link_bluetooth_off))
                _clientState.update {
                    it.copy(state = DirectLinkClientState.ERROR, errorMessage = err.userMessage)
                }
                return@withContext Result.failure(err)
            }

            // Pause BLE scanning while handshaking for cleaner single-radio Wi-Fi/BLE coexistence
            stopScanningInternal(resetToIdle = false)

            _clientState.update {
                it.copy(
                    state = DirectLinkClientState.READING_BLE,
                    activeClusterName = cluster.displayName,
                    statusDetail = context.getString(R.string.direct_link_reading_ble, cluster.displayName),
                    errorMessage = null
                )
            }

            val payload = readBleBootstrapPayload(btAdapter, cluster.deviceAddress).getOrElse { err ->
                val mapped = (err as? RideLinkError)
                    ?: RideLinkError.SocketFailure(
                        details = err.message ?: context.getString(R.string.direct_link_ble_read_failed),
                        cause = err
                    )
                _clientState.update {
                    it.copy(
                        state = DirectLinkClientState.ERROR,
                        errorMessage = mapped.userMessage,
                        statusDetail = null
                    )
                }
                return@withContext Result.failure(mapped)
            }

            _clientState.update {
                it.copy(
                    state = DirectLinkClientState.JOINING_WIFI_DIRECT,
                    activeClusterName = payload.deviceName,
                    activeSsid = payload.wifiDirectSsid,
                    statusDetail = context.getString(R.string.direct_link_joining_wifi, payload.wifiDirectSsid),
                    errorMessage = null
                )
            }

            val joined = joinWifiDirectNetwork(payload.wifiDirectSsid, payload.wifiDirectPassphrase)
            if (!joined) {
                val err = RideLinkError.NetworkUnavailable(
                    context.getString(R.string.direct_link_wifi_join_failed, payload.deviceName)
                )
                _clientState.update {
                    it.copy(
                        state = DirectLinkClientState.ERROR,
                        activeSsid = null,
                        statusDetail = null,
                        errorMessage = err.userMessage
                    )
                }
                return@withContext Result.failure(err)
            }

            _clientState.update {
                it.copy(
                    state = DirectLinkClientState.CONNECTED,
                    activeClusterName = payload.deviceName,
                    activeClusterFingerprint = payload.certFingerprintSha256,
                    activeSsid = payload.wifiDirectSsid,
                    statusDetail = context.getString(R.string.direct_link_connected_detail, payload.wifiDirectSsid),
                    errorMessage = null
                )
            }
            Result.success(payload)
        }

    override fun releaseDirectLink() {
        val hadNetwork = directNetworkCallback != null || directNetwork != null
        unregisterDirectNetworkCallback()
        directNetwork = null
        activeJoinedSsid = null
        if (hadNetwork) {
            lastReleasedElapsedMs = SystemClock.elapsedRealtime()
        }
        _clientState.update { current ->
            val nextState = if (activeScanCallback != null) {
                DirectLinkClientState.SCANNING
            } else {
                DirectLinkClientState.IDLE
            }
            current.copy(
                state = nextState,
                activeClusterName = null,
                activeClusterFingerprint = null,
                activeSsid = null,
                statusDetail = if (nextState == DirectLinkClientState.SCANNING) {
                    context.getString(R.string.direct_link_scanning_clusters)
                } else {
                    null
                }
            )
        }
    }

    override fun clearError() {
        _clientState.update { current ->
            current.copy(
                state = if (current.state == DirectLinkClientState.ERROR) {
                    if (directNetwork != null) DirectLinkClientState.CONNECTED else DirectLinkClientState.IDLE
                } else {
                    current.state
                },
                errorMessage = null
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun recordScanResult(result: ScanResult) {
        val cluster = parseScanResult(result) ?: return
        discoveredMap[cluster.deviceAddress] = cluster
        publishDiscoveredList()
    }

    @SuppressLint("MissingPermission")
    private fun parseScanResult(result: ScanResult): DiscoveredBleCluster? {
        val address = result.device?.address ?: return null
        val record = result.scanRecord
        val manufacturerBytes = record?.getManufacturerSpecificData(RideLinkBleSpec.MANUFACTURER_ID_PROTOTYPE)
        val parsedMeta = RideLinkBleSpec.decodeAdvertiseMetadata(manufacturerBytes)
        val label = parsedMeta?.displayName
            ?: PairingValidation.sanitizeDeviceName(record?.deviceName ?: result.device?.name, fallback = "RideLink Cluster")

        return DiscoveredBleCluster(
            deviceAddress = address,
            displayName = label,
            rssi = result.rssi,
            lastSeenElapsedMs = SystemClock.elapsedRealtime(),
            fingerprintPrefixHex = parsedMeta?.fingerprintPrefixHex
        )
    }

    private fun startPruneLoop() {
        pruneJob?.cancel()
        pruneJob = scope.launch {
            while (isActive && activeScanCallback != null) {
                delay(3_000L)
                val cutoff = SystemClock.elapsedRealtime() - CLUSTER_STALE_MS
                val removed = discoveredMap.entries.removeIf { it.value.lastSeenElapsedMs < cutoff }
                if (removed) {
                    publishDiscoveredList()
                }
            }
        }
    }

    private fun publishDiscoveredList() {
        val sorted = discoveredMap.values.sortedByDescending { it.rssi }
        _clientState.update { current ->
            current.copy(discoveredClusters = sorted)
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopScanningInternal(resetToIdle: Boolean) {
        pruneJob?.cancel()
        pruneJob = null
        val cb = activeScanCallback
        activeScanCallback = null
        val scanner = bleScanner
        bleScanner = null
        if (cb != null && scanner != null) {
            try {
                scanner.stopScan(cb)
            } catch (_: Exception) {
                // Best-effort scan stop
            }
        }
        if (resetToIdle) {
            _clientState.update { current ->
                if (current.state == DirectLinkClientState.SCANNING) {
                    current.copy(
                        state = if (directNetwork != null) DirectLinkClientState.CONNECTED else DirectLinkClientState.IDLE,
                        statusDetail = if (directNetwork != null) current.statusDetail else null
                    )
                } else {
                    current
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun readBleBootstrapPayload(
        btAdapter: BluetoothAdapter,
        deviceAddress: String
    ): Result<BleBootstrapPayload> {
        val device = runCatching { btAdapter.getRemoteDevice(deviceAddress) }.getOrElse {
            return Result.failure(IllegalArgumentException(context.getString(R.string.direct_link_ble_read_failed), it))
        }

        val payloadDeferred = CompletableDeferred<Result<ByteArray>>()
        var gatt: BluetoothGatt? = null

        val gattCallback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS && newState != BluetoothProfile.STATE_CONNECTED) {
                    payloadDeferred.complete(
                        Result.failure(IllegalStateException(context.getString(R.string.direct_link_ble_read_failed)))
                    )
                    return
                }
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    val requestedMtu = runCatching { g.requestMtu(RideLinkBleSpec.PREFERRED_MTU) }.getOrDefault(false)
                    if (!requestedMtu) {
                        g.discoverServices()
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    payloadDeferred.complete(
                        Result.failure(IllegalStateException(context.getString(R.string.direct_link_ble_read_failed)))
                    )
                }
            }

            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                // Proceed to service discovery even if the chip keeps default 23-byte MTU (Read Blob still works)
                g.discoverServices()
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    payloadDeferred.complete(
                        Result.failure(IllegalStateException(context.getString(R.string.direct_link_ble_read_failed)))
                    )
                    return
                }
                val service = g.getService(RideLinkBleSpec.SERVICE_UUID)
                val char = service?.getCharacteristic(RideLinkBleSpec.CHAR_BOOTSTRAP_READ_UUID)
                if (char == null || !g.readCharacteristic(char)) {
                    payloadDeferred.complete(
                        Result.failure(IllegalStateException(context.getString(R.string.direct_link_ble_read_failed)))
                    )
                }
            }

            override fun onCharacteristicRead(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int
            ) {
                if (characteristic.uuid != RideLinkBleSpec.CHAR_BOOTSTRAP_READ_UUID) return
                if (status == BluetoothGatt.GATT_SUCCESS && value.isNotEmpty()) {
                    payloadDeferred.complete(Result.success(value))
                } else {
                    payloadDeferred.complete(
                        Result.failure(IllegalStateException(context.getString(R.string.direct_link_ble_read_failed)))
                    )
                }
            }

            @Deprecated("Deprecated in Android 13; required for Android 10–12 BLE compatibility")
            override fun onCharacteristicRead(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
                if (characteristic.uuid != RideLinkBleSpec.CHAR_BOOTSTRAP_READ_UUID) return
                @Suppress("DEPRECATION")
                val bytes = characteristic.value
                if (status == BluetoothGatt.GATT_SUCCESS && bytes != null && bytes.isNotEmpty()) {
                    payloadDeferred.complete(Result.success(bytes))
                } else {
                    payloadDeferred.complete(
                        Result.failure(IllegalStateException(context.getString(R.string.direct_link_ble_read_failed)))
                    )
                }
            }
        }

        try {
            @Suppress("DEPRECATION")
            gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            if (gatt == null) {
                return Result.failure(IllegalStateException(context.getString(R.string.direct_link_ble_read_failed)))
            }
            val rawResult = withTimeoutOrNull(BLE_READ_TIMEOUT_MS) { payloadDeferred.await() }
                ?: return Result.failure(IllegalStateException(context.getString(R.string.direct_link_ble_timeout)))

            val rawBytes = rawResult.getOrElse { return Result.failure(it) }
            return BleBootstrapCodec.decode(rawBytes)
        } finally {
            try {
                gatt?.disconnect()
            } catch (_: Exception) {
            }
            try {
                gatt?.close()
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun joinWifiDirectNetwork(ssid: String, passphrase: String): Boolean {
        // Reuse already-active Wi-Fi Direct network if we're still attached to the exact same SSID.
        val existingNet = directNetwork
        if (existingNet != null && activeJoinedSsid == ssid) {
            val props = runCatching { connectivityManager.getLinkProperties(existingNet) }.getOrNull()
            if (hasLocalIpv4(props)) {
                RideLinkLogger.d(TAG, "Reusing active Wi-Fi Direct network for ssid=$ssid")
                return true
            }
        }

        unregisterDirectNetworkCallback()
        directNetwork = null
        activeJoinedSsid = null

        // Allow Android wpa_supplicant to finish tearing down a freshly released P2P link before re-joining.
        val sinceReleaseMs = SystemClock.elapsedRealtime() - lastReleasedElapsedMs
        if (lastReleasedElapsedMs > 0L && sinceReleaseMs in 0 until TEARDOWN_SETTLE_MS) {
            delay(TEARDOWN_SETTLE_MS - sinceReleaseMs)
        }

        val specifier = WifiNetworkSpecifier.Builder()
            .setSsid(ssid)
            .setWpa2Passphrase(passphrase)
            .build()

        // Removing NET_CAPABILITY_INTERNET ensures Android keeps 4G/5G cellular active for Google Maps!
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        val availableDeferred = CompletableDeferred<Network?>()
        val ipv4ReadyDeferred = CompletableDeferred<Boolean>()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                directNetwork = network
                activeJoinedSsid = ssid
                availableDeferred.complete(network)
                val props = runCatching { connectivityManager.getLinkProperties(network) }.getOrNull()
                if (hasLocalIpv4(props)) {
                    ipv4ReadyDeferred.complete(true)
                }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                if (directNetwork == network && hasLocalIpv4(linkProperties)) {
                    ipv4ReadyDeferred.complete(true)
                }
            }

            override fun onUnavailable() {
                availableDeferred.complete(null)
                ipv4ReadyDeferred.complete(false)
            }

            override fun onLost(network: Network) {
                if (directNetwork == network) {
                    directNetwork = null
                    activeJoinedSsid = null
                    lastReleasedElapsedMs = SystemClock.elapsedRealtime()
                    _clientState.update { current ->
                        if (current.state == DirectLinkClientState.CONNECTED) {
                            current.copy(
                                state = DirectLinkClientState.IDLE,
                                activeClusterName = null,
                                activeClusterFingerprint = null,
                                activeSsid = null,
                                statusDetail = null
                            )
                        } else {
                            current
                        }
                    }
                }
            }
        }

        directNetworkCallback = callback
        return try {
            connectivityManager.requestNetwork(request, callback)
            val net = withTimeoutOrNull(WIFI_JOIN_TIMEOUT_MS) { availableDeferred.await() }
            if (net == null) {
                unregisterDirectNetworkCallback()
                directNetwork = null
                activeJoinedSsid = null
                false
            } else {
                // Brief wait for P2P DHCP IPv4 assignment before dialing 192.168.49.1
                withTimeoutOrNull(DHCP_SETTLE_TIMEOUT_MS) { ipv4ReadyDeferred.await() }
                true
            }
        } catch (err: Exception) {
            RideLinkLogger.w(TAG, "WifiNetworkSpecifier request failed", err)
            unregisterDirectNetworkCallback()
            directNetwork = null
            activeJoinedSsid = null
            false
        }
    }

    private fun hasLocalIpv4(props: LinkProperties?): Boolean {
        if (props == null) return false
        return props.linkAddresses.any { linkAddr ->
            val addr = linkAddr.address
            addr is Inet4Address && !addr.isLoopbackAddress
        }
    }

    private fun unregisterDirectNetworkCallback() {
        val cb = directNetworkCallback
        directNetworkCallback = null
        if (cb != null) {
            try {
                connectivityManager.unregisterNetworkCallback(cb)
            } catch (_: Exception) {
                // Already unregistered by OS onUnavailable
            }
        }
    }

    companion object {
        private const val TAG = "DirectLinkClient"
        private const val CLUSTER_STALE_MS = 12_000L
        private const val SAVED_PEER_LOOKUP_TIMEOUT_MS = 8_000L
        private const val BLE_READ_TIMEOUT_MS = 12_000L
        private const val WIFI_JOIN_TIMEOUT_MS = 25_000L
        private const val DHCP_SETTLE_TIMEOUT_MS = 2_500L
        private const val TEARDOWN_SETTLE_MS = 650L
    }
}
