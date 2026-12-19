package com.ridelink.core.common

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat
import com.ridelink.core.model.WirelessReadinessState
import com.ridelink.domain.pairing.WirelessReadinessMonitor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WirelessRadioMonitor @Inject constructor(
    private val context: Context
) : WirelessReadinessMonitor {

    private val _readiness = MutableStateFlow(readCurrentState())
    override val readiness: StateFlow<WirelessReadinessState> = _readiness.asStateFlow()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            refresh()
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
        }
        try {
            ContextCompat.registerReceiver(
                context,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (_: RuntimeException) {
            // Synchronous refresh() on resume still keeps radio status accurate.
        }
    }

    override fun refresh() {
        _readiness.value = readCurrentState()
    }

    private fun readCurrentState(): WirelessReadinessState {
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val btOn = try {
            btManager?.adapter?.isEnabled == true
        } catch (_: SecurityException) {
            false
        }
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val wifiOn = try {
            wifiManager?.isWifiEnabled == true
        } catch (_: SecurityException) {
            false
        }
        return WirelessReadinessState(
            bluetoothEnabled = btOn,
            wifiEnabled = wifiOn
        )
    }
}
