package com.ridelink.core.security

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import com.ridelink.domain.pairing.DeviceIdentityProvider
import java.math.BigInteger
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Calendar
import java.util.Date
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager
import javax.inject.Inject
import javax.inject.Singleton
import javax.security.auth.x500.X500Principal

@Singleton
class KeystoreIdentityManager @Inject constructor() : DeviceIdentityProvider {

    data class IdentityInfo(
        val fingerprintSha256: String,
        val shortFingerprint: String,
        val securityLevelLabel: String
    )

    private val lock = Any()

    @Volatile
    private var cachedPrivateKey: PrivateKey? = null

    @Volatile
    private var cachedCertificate: X509Certificate? = null

    override fun ensureIdentity(): IdentityInfo {
        val (key, cert) = getOrCreateKeyAndCert()
        val fp = sha256Hex(cert.encoded)
        val shortFp = fp.take(12).uppercase().chunked(4).joinToString("-")
        return IdentityInfo(
            fingerprintSha256 = fp,
            shortFingerprint = shortFp,
            securityLevelLabel = inspectSecurityLevel(key)
        )
    }

    fun createKeyManager(): X509ExtendedKeyManager {
        val (privateKey, cert) = getOrCreateKeyAndCert()
        val chain = arrayOf(cert)
        return object : X509ExtendedKeyManager() {
            override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
                if (isEcKeyType(keyType)) arrayOf(KEY_ALIAS) else null

            override fun chooseClientAlias(
                keyType: Array<out String>?,
                issuers: Array<out Principal>?,
                socket: Socket?
            ): String? = if (keyType == null || keyType.any(::isEcKeyType)) KEY_ALIAS else null

            override fun chooseEngineClientAlias(
                keyType: Array<out String>?,
                issuers: Array<out Principal>?,
                engine: SSLEngine?
            ): String? = if (keyType == null || keyType.any(::isEcKeyType)) KEY_ALIAS else null

            override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
                if (isEcKeyType(keyType)) arrayOf(KEY_ALIAS) else null

            override fun chooseServerAlias(
                keyType: String?,
                issuers: Array<out Principal>?,
                socket: Socket?
            ): String? = if (isEcKeyType(keyType)) KEY_ALIAS else null

            override fun chooseEngineServerAlias(
                keyType: String?,
                issuers: Array<out Principal>?,
                engine: SSLEngine?
            ): String? = if (isEcKeyType(keyType)) KEY_ALIAS else null

            override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
                if (alias == KEY_ALIAS) chain else null

            override fun getPrivateKey(alias: String?): PrivateKey? =
                if (alias == KEY_ALIAS) privateKey else null
        }
    }

    private fun getOrCreateKeyAndCert(): Pair<PrivateKey, X509Certificate> {
        val existingKey = cachedPrivateKey
        val existingCert = cachedCertificate
        if (existingKey != null && existingCert != null && existingCert.notAfter.after(Date())) {
            return existingKey to existingCert
        }

        synchronized(lock) {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(LEGACY_KEY_ALIAS_V1)) {
                runCatching { ks.deleteEntry(LEGACY_KEY_ALIAS_V1) }
            }

            if (ks.containsAlias(KEY_ALIAS)) {
                val entry = ks.getEntry(KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
                val cert = entry?.certificate as? X509Certificate
                if (entry != null &&
                    cert != null &&
                    cert.notAfter.after(Date()) &&
                    supportsTls13NoneDigest(entry.privateKey)
                ) {
                    cachedPrivateKey = entry.privateKey
                    cachedCertificate = cert
                    return entry.privateKey to cert
                }
                ks.deleteEntry(KEY_ALIAS)
            }

            generateEcIdentity()
            val reloaded = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val entry = reloaded.getEntry(KEY_ALIAS, null) as KeyStore.PrivateKeyEntry
            val cert = entry.certificate as X509Certificate
            cachedPrivateKey = entry.privateKey
            cachedCertificate = cert
            return entry.privateKey to cert
        }
    }

    private fun supportsTls13NoneDigest(privateKey: PrivateKey): Boolean {
        return runCatching {
            val factory = KeyFactory.getInstance(privateKey.algorithm, ANDROID_KEYSTORE)
            val keyInfo = factory.getKeySpec(privateKey, KeyInfo::class.java)
            keyInfo.digests.contains(KeyProperties.DIGEST_NONE)
        }.getOrDefault(false)
    }

    private fun generateEcIdentity() {
        val notBefore = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -7) }.time
        val notAfter = Calendar.getInstance().apply { add(Calendar.YEAR, 10) }.time

        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        )
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(
                KeyProperties.DIGEST_NONE,
                KeyProperties.DIGEST_SHA256,
                KeyProperties.DIGEST_SHA384,
                KeyProperties.DIGEST_SHA512
            )
            .setCertificateSubject(X500Principal("CN=RideLink-Device, O=RideLink"))
            .setCertificateSerialNumber(BigInteger.valueOf(System.currentTimeMillis()))
            .setCertificateNotBefore(notBefore)
            .setCertificateNotAfter(notAfter)
            .build()

        val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
        kpg.initialize(spec)
        kpg.generateKeyPair()
    }

    private fun inspectSecurityLevel(privateKey: PrivateKey): String {
        return runCatching {
            val factory = KeyFactory.getInstance(privateKey.algorithm, ANDROID_KEYSTORE)
            val keyInfo = factory.getKeySpec(privateKey, KeyInfo::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                when (keyInfo.securityLevel) {
                    KeyProperties.SECURITY_LEVEL_STRONGBOX -> "StrongBox Hardware"
                    KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TEE Hardware"
                    KeyProperties.SECURITY_LEVEL_SOFTWARE -> "Software Keystore"
                    else -> "Android Keystore"
                }
            } else {
                @Suppress("DEPRECATION")
                if (keyInfo.isInsideSecureHardware) "Hardware Keystore" else "Software Keystore"
            }
        }.getOrDefault("Android Keystore")
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val LEGACY_KEY_ALIAS_V1 = "ridelink_device_identity_ec_v1"
        private const val KEY_ALIAS = "ridelink_device_identity_ec_v2"

        internal fun isEcKeyType(keyType: String?): Boolean {
            if (keyType == null) return true
            return keyType.equals("EC", ignoreCase = true) ||
                keyType.startsWith("EC_", ignoreCase = true)
        }

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
