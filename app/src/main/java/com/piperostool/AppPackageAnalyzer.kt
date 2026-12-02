package com.piperostool

import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

data class AppPackageScanResult(
    val googleAds: Boolean,
    val licenseVerification: Boolean,
    val inAppPurchases: Boolean,
    val customPatchAvailable: Boolean = false
) {
    val hasDetectedComponents: Boolean
        get() = googleAds || licenseVerification || inAppPurchases || customPatchAvailable
}

/** Read-only indicator scan. This does not modify or bypass an app. */
object AppPackageAnalyzer {
    private val adMarkers = listOf(
        // Match ad-serving SDK entry points. The broad `.../ads` prefix also
        // catches Google's Advertising ID API, which is not an ads SDK.
        marker("com/google/android/gms/ads/", "adview"),
        marker("com/google/android/gms/ads/", "adrequest"),
        marker("com/google/android/gms/ads/", "interstitialad"),
        marker("com/google/android/gms/ads/", "rewardedad"),
        marker("com/google/android/gms/ads/", "rewardedinterstitialad"),
        marker("com/google/android/gms/ads/", "nativead"),
        marker("com/google/android/gms/ads/", "adloader"),
        marker("com/google/android/gms/ads/", "mobileads"),
        marker("com/google/ads/mediation/", "adapter"),
        marker("com/facebook/ads/", "adview"),
        marker("com/facebook/ads/", "interstitialad"),
        marker("com/facebook/ads/", "nativead"),
        marker("com/facebook/ads/", "rewardedvideoad"),
        marker("com/unity3d/ads/", "unityads"),
        marker("com/unity3d/services/ads/", "adunitactivity"),
        marker("com/applovin/", "sdk"),
        marker("com/startapp/sdk/adsbase/", "startappsdk"),
        marker("com/startapp/sdk/adsbase/", "startappad")
    )
    private val licenseMarkers = listOf(
        marker("com/android/vending/", "licensing"),
        marker("com.android.vending.", "licensing"),
        marker("license", "checker"),
        marker("license", "validator"),
        marker("server", "managed", "policy")
    )
    private val billingMarkers = listOf(
        // Require the package-qualified Billing Library symbols. Generic terms
        // such as "BillingClient" or "inappbilling" can occur in this scanner
        // itself and were producing a false positive for PiperOS Tool.
        marker("com/android/billingclient/api/", "billingclient"),
        marker("com/android/billingclient/api/", "productdetails"),
        marker("com/android/billingclient/api/", "purchase"),
        marker("com/android/vending/", "inappbillingservice"),
        marker("com/amazon/device/", "iap/")
    )

    fun analyze(apk: File): AppPackageScanResult {
        val matches = mutableSetOf<String>()
        var scanned = 0L
        runCatching {
            ZipFile(apk).use { zip ->
                val dexEntries = zip.entries().asSequence()
                    .filter { !it.isDirectory && DEX_NAME.matches(it.name) }
                for (entry in dexEntries) {
                    if (scanned >= MAX_SCAN_BYTES) break
                    zip.getInputStream(entry).use { input ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        val tail = ByteArray(MAX_MARKER_BYTES)
                        var tailSize = 0
                        while (scanned < MAX_SCAN_BYTES) {
                            val count = input.read(buffer, 0, minOf(buffer.size.toLong(), MAX_SCAN_BYTES - scanned).toInt())
                            if (count <= 0) break
                            scanned += count
                            val window = ByteArray(tailSize + count)
                            tail.copyInto(window, endIndex = tailSize)
                            buffer.copyInto(window, destinationOffset = tailSize, endIndex = count)
                            val text = window.toString(Charsets.ISO_8859_1).lowercase()
                            allMarkers.forEach { marker -> if (text.contains(marker)) matches += marker }
                            tailSize = minOf(tail.size, window.size)
                            window.copyInto(tail, destinationOffset = 0, startIndex = window.size - tailSize)
                        }
                    }
                }
            }
        }
        val normalized = matches
        return AppPackageScanResult(
            googleAds = normalized.any { it in adMarkers },
            licenseVerification = normalized.any { it in licenseMarkers },
            inAppPurchases = normalized.any { it in billingMarkers }
        )
    }

    internal fun analyzeDexText(vararg dexTexts: String): AppPackageScanResult {
        val text = dexTexts.joinToString("\n").lowercase()
        return AppPackageScanResult(
            googleAds = adMarkers.any(text::contains),
            licenseVerification = licenseMarkers.any(text::contains),
            inAppPurchases = billingMarkers.any(text::contains)
        )
    }

    private val allMarkers = adMarkers + licenseMarkers + billingMarkers
    // Do not store full scanner signatures in our own DEX: the scanner would otherwise
    // match its own marker table when PiperOS Tool is selected for inspection.
    private fun marker(vararg parts: String): String =
        parts.joinToString(separator = "").lowercase(Locale.ROOT)

    private val DEX_NAME = Regex("classes(?:\\d+)?\\.dex")
    private const val BUFFER_SIZE = 32 * 1024
    private const val MAX_SCAN_BYTES = 96L * 1024L * 1024L
    private val MAX_MARKER_BYTES = allMarkers.maxOf { it.length }
}
