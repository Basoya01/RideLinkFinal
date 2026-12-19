package com.ridelink.data.pairing

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Looper
import android.os.ParcelUuid
import com.ridelink.R
import com.ridelink.core.common.DirectLinkPermissions
import com.ridelink.core.common.RideLinkLogger
import com.ridelink.core.model.DirectLinkHostState
import com.ridelink.core.model.DirectLinkHostUiState
import com.ridelink.core.protocol.BleBootstrapCodec
import com.ridelink.core.protocol.BleBootstrapPayload
import com.ridelink.core.protocol.RideLinkBleSpec
import com.ridelink.core.security.PairingNonceManager
import com.ridelink.core.security.PairingValidation
import com.ridelink.domain.pairing.DeviceIdentityProvider
import com.ridelink.domain.pairing.DirectLinkHostRepository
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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Viewer-side router-less Direct Link host:
 * 1. Creates an ephemeral Wi-Fi Direct Group Owner (typically 192.168.49.1) with fresh random WPA2 credentials.
 * 2. Hosts a BLE GATT server + BLE advertiser exposing [BleBootstrapPayload] (with per-device Read Blob slicing
 *    and a fresh single-use 60s nonce per read).
 * 3. Never weakens security: all control and video frames still run strictly over Dual-Socket Mutual-TLS 1.3.
 */
@Singleton
class WifiDirectBleHostManager @Inject constructor(
    private val context: Context,
    private val identityProvider: DeviceIdentityProvider,
    private val nonceManager: PairingNonceManager
) : DirectLinkHostRepository {

    private data class GroupCredentials(
        val ssid: String,
        val passphrase: String,
        val groupOwnerIp: String
    )

    private val exceptionHandler = CoroutineExceptionHandler { _, err ->
        RideLinkLogger.e(TAG, "Unhandled Direct Link host coroutine error", err)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val random = SecureRandom()
    private val hostGen = AtomicLong(0L)

    private val _hostState = MutableStateFlow(DirectLinkHostUiState())
    override val hostState: StateFlow<DirectLinkHostUiState> = _hostState.asStateFlow()

    @Volatile private var activeDeviceLabel: String = "RideLink Cluster"
    @Volatile private var activeControlPort: Int = 0
    @Volatile private var activeFingerprintSha256: String? = null
    @Volatile private var activeCredentials: GroupCredentials? = null

    @Volatile private var wifiP2pManager: WifiP2pManager? = null
    @Volatile private var wifiP2pChannel: WifiP2pManager.Channel? = null
    @Volatile private var gattServer: BluetoothGattServer? = null
    @Volatile private var bleAdvertiser: BluetoothLeAdvertiser? = null
    @Volatile private var advertiseCallback: AdvertiseCallback? = null

    // Snapshots payload bytes at offset=0 per connected BLE device so Read Blob chunks stay consistent.
    private val perDevicePayloadCache = ConcurrentHashMap<String, ByteArray>()
    private var startJob: Job? = null
    private var reAdvertiseJob: Job? = null

    @SuppressLint("MissingPermission")
    override fun startHost(deviceLabel: String, controlPort: Int) {
        activeDeviceLabel = PairingValidation.sanitizeDeviceName(deviceLabel, fallback = "RideLink Cluster")
        activeControlPort = controlPort

        if (!DirectLinkPermissions.hasAllPermissions(context, DirectLinkPermissions.requiredHostPermissions())) {
            _hostState.value = DirectLinkHostUiState(
                state = DirectLinkHostState.ERROR,
                errorMessage = context.getString(R.string.direct_link_permissions_required)
            )
            return
        }

        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wifiManager == null || !wifiManager.isWifiEnabled) {
            _hostState.value = DirectLinkHostUiState(
                state = DirectLinkHostState.ERROR,
                errorMessage = context.getString(R.string.direct_link_wifi_off)
            )
            return
        }

        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val btAdapter: BluetoothAdapter? = btManager?.adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            _hostState.value = DirectLinkHostUiState(
                state = DirectLinkHostState.ERROR,
                errorMessage = context.getString(R.string.direct_link_bluetooth_off)
            )
            return
        }

        val advertiser = btAdapter.bluetoothLeAdvertiser
        if (advertiser == null) {
            _hostState.value = DirectLinkHostUiState(
                state = DirectLinkHostState.ERROR,
                errorMessage = context.getString(R.string.direct_link_ble_advertising_unsupported)
            )
            return
        }

        val p2pManager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        if (p2pManager == null) {
            _hostState.value = DirectLinkHostUiState(
                state = DirectLinkHostState.ERROR,
                errorMessage = context.getString(R.string.direct_link_p2p_unsupported)
            )
            return
        }

        stopHostInternal(resetUi = false)
        val gen = hostGen.incrementAndGet()

        _hostState.value = DirectLinkHostUiState(
            state = DirectLinkHostState.STARTING,
            statusDetail = context.getString(R.string.direct_link_starting_group)
        )

        startJob = scope.launch {
            try {
                // Ensure mTLS Keystore identity is ready before advertising
                val identity = identityProvider.ensureIdentity()
                activeFingerprintSha256 = identity.fingerprintSha256

                val channel = p2pManager.initialize(context, Looper.getMainLooper(), null)
                    ?: throw IllegalStateException(context.getString(R.string.direct_link_p2p_unsupported))
                wifiP2pManager = p2pManager
                wifiP2pChannel = channel

                // Clear any stale P2P group left from an earlier crash
                removeExistingGroupBestEffort(p2pManager, channel)
                if (!isActive || gen != hostGen.get()) return@launch

                val creds = createWifiDirectGroup(p2pManager, channel)
                    ?: throw IllegalStateException(context.getString(R.string.direct_link_group_failed))
                if (!isActive || gen != hostGen.get()) return@launch
                activeCredentials = creds

                _hostState.update {
                    it.copy(
                        networkSsid = creds.ssid,
                        groupOwnerIp = creds.groupOwnerIp,
                        statusDetail = context.getString(R.string.direct_link_starting_ble)
                    )
                }

                startGattServerAndAdvertise(btManager, advertiser, gen)
                if (!isActive || gen != hostGen.get()) return@launch

                RideLinkLogger.d(
                    TAG,
                    "Direct Link host ready: ssid=${creds.ssid}, ip=${creds.groupOwnerIp}, controlPort=$activeControlPort"
                )
                _hostState.value = DirectLinkHostUiState(
                    state = DirectLinkHostState.READY,
                    networkSsid = creds.ssid,
                    groupOwnerIp = creds.groupOwnerIp,
                    bleAdvertising = true,
                    statusDetail = context.getString(R.string.direct_link_host_ready_detail, creds.ssid)
                )
            } catch (err: Exception) {
                RideLinkLogger.w(TAG, "Failed to start Direct Link host", err)
                if (gen == hostGen.get()) {
                    stopHostInternal(resetUi = false)
                    _hostState.value = DirectLinkHostUiState(
                        state = DirectLinkHostState.ERROR,
                        errorMessage = err.message?.takeIf { it.isNotBlank() }
                            ?: context.getString(R.string.direct_link_start_failed)
                    )
                }
            }
        }
    }

    override fun updateControlPort(controlPort: Int) {
        if (controlPort > 0) {
            activeControlPort = controlPort
            perDevicePayloadCache.clear()
        }
    }

    override fun stopHost() {
        stopHostInternal(resetUi = true)
    }

    override fun clearError() {
        _hostState.update { current ->
            if (current.state == DirectLinkHostState.ERROR) {
                DirectLinkHostUiState(state = DirectLinkHostState.OFF)
            } else {
                current.copy(errorMessage = null)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopHostInternal(resetUi: Boolean) {
        hostGen.incrementAndGet()
        startJob?.cancel()
        startJob = null
        reAdvertiseJob?.cancel()
        reAdvertiseJob = null
        activeCredentials = null
        perDevicePayloadCache.clear()

        val cb = advertiseCallback
        advertiseCallback = null
        val adv = bleAdvertiser
        bleAdvertiser = null
        if (cb != null && adv != null) {
            try {
                adv.stopAdvertising(cb)
            } catch (_: Exception) {
            }
        }

        val server = gattServer
        gattServer = null
        if (server != null) {
            try {
                server.clearServices()
            } catch (_: Exception) {
            }
            try {
                server.close()
            } catch (_: Exception) {
            }
        }

        val p2p = wifiP2pManager
        val ch = wifiP2pChannel
        wifiP2pManager = null
        wifiP2pChannel = null
        if (p2p != null && ch != null) {
            try {
                p2p.removeGroup(ch, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        try {
                            ch.close()
                        } catch (_: Exception) {
                        }
                    }

                    override fun onFailure(reason: Int) {
                        try {
                            ch.close()
                        } catch (_: Exception) {
                        }
                    }
                })
            } catch (_: Exception) {
                try {
                    ch.close()
                } catch (_: Exception) {
                }
            }
        }

        if (resetUi) {
            _hostState.value = DirectLinkHostUiState(state = DirectLinkHostState.OFF)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun removeExistingGroupBestEffort(
        p2pManager: WifiP2pManager,
        channel: WifiP2pManager.Channel
    ) {
        val existing = requestGroupInfoOnce(p2pManager, channel)
        if (existing == null) return
        withTimeoutOrNull(1_500L) {
            suspendCancellableCoroutine { cont ->
                p2pManager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onFailure(reason: Int) {
                        if (cont.isActive) cont.resume(Unit)
                    }
                })
            }
        }
        delay(250L)
    }

    @SuppressLint("MissingPermission")
    private suspend fun createWifiDirectGroup(
        p2pManager: WifiP2pManager,
        channel: WifiP2pManager.Channel
    ): GroupCredentials? {
        val ephemeralSsid = "DIRECT-RL-${randomAlphaNum(6)}"
        val ephemeralPass = randomAlphaNum(14)

        val customConfig = runCatching {
            WifiP2pConfig.Builder()
                .setNetworkName(ephemeralSsid)
                .setPassphrase(ephemeralPass)
                .enablePersistentMode(false)
                .build()
        }.getOrNull()

        var created = if (customConfig != null) {
            createGroupWithConfig(p2pManager, channel, customConfig)
        } else {
            false
        }

        // Some OEM Wi-Fi chips reject custom SSID/config; fall back cleanly to system-generated P2P group.
        if (!created) {
            RideLinkLogger.d(TAG, "Custom Wi-Fi P2P group config rejected; retrying default createGroup()")
            created = createDefaultGroup(p2pManager, channel)
        }
        if (!created) return null

        // Poll group + connection info briefly until Android finishes bringing up p2p-wlan0-0
        repeat(24) {
            val group = requestGroupInfoOnce(p2pManager, channel)
            val info = requestConnectionInfoOnce(p2pManager, channel)
            val ssid = group?.networkName?.trim()
            val pass = group?.passphrase
            if (!ssid.isNullOrBlank() && !pass.isNullOrBlank() && pass.length in 8..63) {
                val ownerIp = info?.groupOwnerAddress?.hostAddress
                    ?.takeIf(PairingValidation::isPrivateLanIpv4)
                    ?: RideLinkBleSpec.DEFAULT_P2P_GROUP_OWNER_IP
                return GroupCredentials(ssid = ssid, passphrase = pass, groupOwnerIp = ownerIp)
            }
            delay(250L)
        }
        return null
    }

    @SuppressLint("MissingPermission")
    private suspend fun createGroupWithConfig(
        p2pManager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        config: WifiP2pConfig
    ): Boolean = withTimeoutOrNull(4_000L) {
        suspendCancellableCoroutine { cont ->
            p2pManager.createGroup(channel, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onFailure(reason: Int) {
                    RideLinkLogger.w(TAG, "createGroup(config) failed with reason=$reason")
                    if (cont.isActive) cont.resume(false)
                }
            })
        }
    } ?: false

    @SuppressLint("MissingPermission")
    private suspend fun createDefaultGroup(
        p2pManager: WifiP2pManager,
        channel: WifiP2pManager.Channel
    ): Boolean = withTimeoutOrNull(4_000L) {
        suspendCancellableCoroutine { cont ->
            p2pManager.createGroup(channel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onFailure(reason: Int) {
                    RideLinkLogger.w(TAG, "createGroup(default) failed with reason=$reason")
                    if (cont.isActive) cont.resume(false)
                }
            })
        }
    } ?: false

    @SuppressLint("MissingPermission")
    private suspend fun requestGroupInfoOnce(
        p2pManager: WifiP2pManager,
        channel: WifiP2pManager.Channel
    ): WifiP2pGroup? = withTimeoutOrNull(1_200L) {
        suspendCancellableCoroutine { cont ->
            p2pManager.requestGroupInfo(channel) { group ->
                if (cont.isActive) cont.resume(group)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestConnectionInfoOnce(
        p2pManager: WifiP2pManager,
        channel: WifiP2pManager.Channel
    ): WifiP2pInfo? = withTimeoutOrNull(1_200L) {
        suspendCancellableCoroutine { cont ->
            p2pManager.requestConnectionInfo(channel) { info ->
                if (cont.isActive) cont.resume(info)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun startGattServerAndAdvertise(
        btManager: BluetoothManager,
        advertiser: BluetoothLeAdvertiser,
        gen: Long
    ) {
        val serviceAddedDeferred = CompletableDeferred<Boolean>()

        val callback = object : BluetoothGattServerCallback() {
            override fun onServiceAdded(status: Int, service: BluetoothGattService?) {
                if (service?.uuid == RideLinkBleSpec.SERVICE_UUID) {
                    serviceAddedDeferred.complete(status == BluetoothGatt.GATT_SUCCESS)
                }
            }

            override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    perDevicePayloadCache.remove(device.address)
                    // Some OEM Bluetooth stacks silently pause connectable ADV_IND after a GATT read.
                    // Refresh advertising cleanly so subsequent 1-tap reconnects always find this cluster.
                    scheduleAdvertisingRefresh(advertiser, gen)
                }
            }

            override fun onCharacteristicReadRequest(
                device: BluetoothDevice,
                requestId: Int,
                offset: Int,
                characteristic: BluetoothGattCharacteristic
            ) {
                val server = gattServer ?: return
                if (characteristic.uuid != RideLinkBleSpec.CHAR_BOOTSTRAP_READ_UUID) {
                    server.sendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset, null)
                    return
                }

                val fullBytes = if (offset == 0) {
                    val fresh = buildBootstrapBytesOrNull()
                    if (fresh != null) {
                        perDevicePayloadCache[device.address] = fresh
                    }
                    fresh
                } else {
                    perDevicePayloadCache[device.address]
                }

                if (fullBytes == null) {
                    server.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null)
                    return
                }

                if (offset < 0 || offset > fullBytes.size) {
                    server.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null)
                    return
                }

                val slice = fullBytes.copyOfRange(offset, fullBytes.size)
                server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice)
            }
        }

        val server = btManager.openGattServer(context, callback)
            ?: throw IllegalStateException(context.getString(R.string.direct_link_gatt_failed))
        gattServer = server

        val service = BluetoothGattService(
            RideLinkBleSpec.SERVICE_UUID,
            BluetoothGattService.SERVICE_TYPE_PRIMARY
        )
        val bootstrapChar = BluetoothGattCharacteristic(
            RideLinkBleSpec.CHAR_BOOTSTRAP_READ_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ
        )
        service.addCharacteristic(bootstrapChar)

        if (!server.addService(service)) {
            throw IllegalStateException(context.getString(R.string.direct_link_gatt_failed))
        }

        val added = withTimeoutOrNull(4_000L) { serviceAddedDeferred.await() } == true
        if (!added || gen != hostGen.get()) {
            throw IllegalStateException(context.getString(R.string.direct_link_gatt_failed))
        }

        val advStarted = startBleAdvertising(advertiser, gen)
        if (!advStarted) {
            throw IllegalStateException(context.getString(R.string.direct_link_ble_advertise_failed))
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun startBleAdvertising(
        advertiser: BluetoothLeAdvertiser,
        gen: Long
    ): Boolean {
        if (gen != hostGen.get()) return false

        val previousCb = advertiseCallback
        advertiseCallback = null
        if (previousCb != null) {
            try {
                advertiser.stopAdvertising(previousCb)
            } catch (_: Exception) {
            }
        }

        val advSettings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()

        // Primary packet strictly <= 21 bytes (Flags + 128-bit Service UUID) to never hit DATA_TOO_LARGE
        val advData = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceUuid(ParcelUuid(RideLinkBleSpec.SERVICE_UUID))
            .build()

        // Scan response packs [v1][4B cert fingerprint prefix][UTF-8 label] strictly within 31-byte limit
        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addManufacturerData(
                RideLinkBleSpec.MANUFACTURER_ID_PROTOTYPE,
                RideLinkBleSpec.encodeAdvertiseMetadata(activeDeviceLabel, activeFingerprintSha256)
            )
            .build()

        return withTimeoutOrNull(4_000L) {
            suspendCancellableCoroutine { cont ->
                val advCb = object : AdvertiseCallback() {
                    override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onStartFailure(errorCode: Int) {
                        RideLinkLogger.w(TAG, "BLE advertising failed with code=$errorCode")
                        if (cont.isActive) cont.resume(false)
                    }
                }
                advertiseCallback = advCb
                bleAdvertiser = advertiser
                advertiser.startAdvertising(advSettings, advData, scanResponse, advCb)
            }
        } == true
    }

    private fun scheduleAdvertisingRefresh(advertiser: BluetoothLeAdvertiser, gen: Long) {
        reAdvertiseJob?.cancel()
        reAdvertiseJob = scope.launch {
            delay(250L)
            if (isActive && gen == hostGen.get() && activeCredentials != null) {
                startBleAdvertising(advertiser, gen)
            }
        }
    }

    private fun buildBootstrapBytesOrNull(): ByteArray? {
        val creds = activeCredentials ?: return null
        val port = activeControlPort
        if (port !in 1024..65535) return null

        val identity = runCatching { identityProvider.ensureIdentity() }.getOrNull() ?: return null
        val nonce = nonceManager.issueFreshNonce()

        val payload = BleBootstrapPayload(
            deviceName = activeDeviceLabel,
            wifiDirectSsid = creds.ssid,
            wifiDirectPassphrase = creds.passphrase,
            hostIp = creds.groupOwnerIp,
            controlPort = port,
            certFingerprintSha256 = identity.fingerprintSha256,
            oneTimeNonce = nonce.value,
            expiresAtEpochSec = nonce.expiresAtEpochSec
        )
        return runCatching { BleBootstrapCodec.encode(payload) }.getOrNull()
    }

    private fun randomAlphaNum(length: Int): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        val sb = StringBuilder(length)
        repeat(length) {
            sb.append(chars[random.nextInt(chars.length)])
        }
        return sb.toString()
    }

    companion object {
        private const val TAG = "DirectLinkHost"
    }
}
