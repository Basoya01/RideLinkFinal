package com.ridelink.data.network.interceptor

import android.content.Context
import android.content.pm.PackageManager
import okhttp3.Interceptor
import okhttp3.Response
import java.security.MessageDigest

/**
 * Appends Google Maps Platform Android identity headers so Android-restricted API keys
 * (package name + signing certificate SHA-1) authenticate cleanly on REST endpoints.
 */
class GoogleApiHeaderInterceptor(private val context: Context) : Interceptor {

    private val packageName: String = context.packageName
    private val sha1Fingerprint: String? by lazy { getSigningCertSha1(context) }

    override fun intercept(chain: Interceptor.Chain): Response {
        val requestBuilder = chain.request().newBuilder()
            .header("X-Android-Package", packageName)
            .header("Accept", "application/json")

        sha1Fingerprint?.let { sha1 ->
            requestBuilder.header("X-Android-Cert", sha1)
        }

        return chain.proceed(requestBuilder.build())
    }

    companion object {
        fun getSigningCertSha1(context: Context): String? {
            return runCatching {
                val packageInfo = context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES
                )
                val cert = packageInfo.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
                    ?: return null
                val digest = MessageDigest.getInstance("SHA-1").digest(cert)
                digest.joinToString("") { "%02X".format(it) }
            }.getOrNull()
        }
    }
}
