package com.ridelink.core.security

import android.content.Context
import androidx.core.content.edit
import com.ridelink.core.model.TrustedPeer
import com.ridelink.core.protocol.RideLinkProtocol
import com.ridelink.domain.pairing.TrustedPeerRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TrustedPeerStore @Inject constructor(context: Context) : TrustedPeerRepository {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    private val _trustedPeers = MutableStateFlow(loadPeers())
    override val trustedPeers: StateFlow<List<TrustedPeer>> = _trustedPeers.asStateFlow()

    override fun trustPeer(peer: TrustedPeer) = synchronized(lock) {
        val normalized = peer.copy(
            certFingerprintSha256 = peer.certFingerprintSha256.lowercase(),
            deviceName = PairingValidation.sanitizeDeviceName(peer.deviceName)
        )
        val updated = _trustedPeers.value
            .filterNot { it.certFingerprintSha256 == normalized.certFingerprintSha256 } + normalized
        savePeers(updated)
    }

    override fun updateLastEndpoint(fingerprintSha256: String, host: String, port: Int) = synchronized(lock) {
        if (!PairingValidation.isPrivateLanIpv4(host) || port !in 1024..65535) return@synchronized
        val fp = fingerprintSha256.lowercase()
        val updated = _trustedPeers.value.map { peer ->
            if (peer.certFingerprintSha256 == fp) {
                peer.copy(lastKnownHost = host, lastKnownPort = port)
            } else {
                peer
            }
        }
        savePeers(updated)
    }

    override fun isTrusted(fingerprintSha256: String): Boolean {
        val fp = fingerprintSha256.lowercase()
        return _trustedPeers.value.any { it.certFingerprintSha256 == fp }
    }

    override fun forgetPeer(fingerprintSha256: String) = synchronized(lock) {
        val fp = fingerprintSha256.lowercase()
        val updated = _trustedPeers.value.filterNot { it.certFingerprintSha256 == fp }
        savePeers(updated)
    }

    private fun loadPeers(): List<TrustedPeer> {
        val raw = prefs.getString(KEY_PEERS_JSON, null) ?: return emptyList()
        return runCatching {
            RideLinkProtocol.json.decodeFromString<List<TrustedPeer>>(raw)
        }.getOrDefault(emptyList())
    }

    private fun savePeers(list: List<TrustedPeer>) {
        val encoded = RideLinkProtocol.json.encodeToString(list)
        prefs.edit { putString(KEY_PEERS_JSON, encoded) }
        _trustedPeers.value = list
    }

    companion object {
        private const val PREFS_NAME = "ridelink_trusted_peers"
        private const val KEY_PEERS_JSON = "trusted_peers_v1"
    }
}
