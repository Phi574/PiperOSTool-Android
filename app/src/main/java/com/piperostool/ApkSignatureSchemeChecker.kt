package com.piperostool

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.android.apksig.ApkVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal data class ApkSignatureSchemes(
    val schemes: List<Int>,
    val signerSha256: String? = null
) {
    fun displayLabel(): String = schemes
        .takeIf { it.isNotEmpty() }
        ?.joinToString(" + ") { when (it) { 31 -> "V3.1"; 32 -> "V3.2"; else -> "V$it" } }
        ?: "Không xác định được scheme V1–V3.2"
}

internal data class ApkSignatureSchemeResult(
    val version: Int,
    val verified: Boolean,
    val signerSha256: Set<String>,
    val signerLineageSha256: Map<String, Set<String>> = emptyMap()
)

internal object ApkSignatureSchemeChecker {
    private data class SchemeSpec(
        val version: Int,
        val minApi: Int,
        val maxApi: Int,
        val isVerified: (ApkVerifier.Result) -> Boolean,
        val certificates: (ApkVerifier.Result) -> List<java.security.cert.X509Certificate>,
        val signerLineages: (ApkVerifier.Result) -> Map<String, Set<String>> = { emptyMap() }
    )

    private val schemeSpecs = listOf(
        SchemeSpec(1, 18, 23, { it.isVerifiedUsingV1Scheme }, { r -> r.v1SchemeSigners.map { it.certificate } }),
        SchemeSpec(2, 24, 27, { it.isVerifiedUsingV2Scheme }, { r -> r.v2SchemeSigners.map { it.certificate } }),
        SchemeSpec(3, 28, 32, { it.isVerifiedUsingV3Scheme }, { r -> r.v3SchemeSigners.map { it.certificate } }),
        SchemeSpec(31, 33, 36, { it.isVerifiedUsingV31Scheme }, { r -> r.v31SchemeSigners.map { it.certificate } }),
        SchemeSpec(
            32,
            37,
            Int.MAX_VALUE,
            { it.isVerifiedUsingV32Scheme },
            { result ->
                result.v32SchemeSigner?.let { signer ->
                    listOf(signer.classicalSignerInfo.certificate, signer.pqcSignerInfo.certificate)
                }.orEmpty()
            },
            ::v32SignerLineages
        )
    )

    fun inspect(apk: File): List<ApkSignatureSchemeResult> = schemeSpecs
        // Older Android releases do not implement V3.2; their installer verifies the V3.1 fallback.
        .filter { it.version != 32 || Build.VERSION.SDK_INT >= it.minApi }
        .map { spec ->
            val result = runCatching {
                ApkVerifier.Builder(apk)
                    .setMinCheckedPlatformVersion(spec.minApi)
                    .setMaxCheckedPlatformVersion(spec.maxApi)
                    .build()
                    .verify()
            }.getOrNull()
            val certs = result?.let(spec.certificates).orEmpty()
            val signerLineages = result?.let(spec.signerLineages).orEmpty()
            ApkSignatureSchemeResult(
                version = spec.version,
                verified = result?.let { it.isVerified && spec.isVerified(it) } == true && certs.isNotEmpty(),
                signerSha256 = certs.mapTo(mutableSetOf()) { sha256(it.encoded) },
                signerLineageSha256 = signerLineages
            )
        }

    private fun v32SignerLineages(result: ApkVerifier.Result): Map<String, Set<String>> {
        val hybridSigner = result.v32SchemeSigner ?: return emptyMap()
        return listOf(hybridSigner.classicalSignerInfo, hybridSigner.pqcSignerInfo).associate { signer ->
            val signerHash = sha256(signer.certificate.encoded)
            val lineage = signer.signingCertificateLineage?.certificatesInLineage
                ?.mapTo(mutableSetOf()) { certificate -> sha256(certificate.encoded) }
                .orEmpty()
            signerHash to lineage
        }
    }

    fun verifyRequired(apk: File): List<ApkSignatureSchemeResult> {
        if (!apk.isFile) throw IOException("Không tìm thấy APK để kiểm tra chữ ký")
        val results = inspect(apk)
        val missing = results.filterNot { it.verified }.map { it.version }
        if (missing.isNotEmpty()) {
            val names = missing.joinToString(", ") { when (it) { 31 -> "V3.1"; 32 -> "V3.2"; else -> "V$it" } }
            throw IOException("APK thiếu hoặc sai chữ ký $names. Cần V1, V2, V3, V3.1 và V3.2 trên Android 17 trở lên.")
        }
        return results
    }

    suspend fun inspectInstalled(context: Context): ApkSignatureSchemes = withContext(Dispatchers.IO) {
        val apk = File(context.applicationInfo.sourceDir)
        if (!apk.isFile) throw IOException("Không đọc được APK đang cài")
        val schemes = inspect(apk).filter { it.verified }.map { it.version }
        val installed = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_SIGNING_CERTIFICATES
        )
        val signerSha256 = installed.signingInfo?.apkContentsSigners?.firstOrNull()
            ?.toByteArray()?.let(::sha256)
        ApkSignatureSchemes(schemes = schemes, signerSha256 = signerSha256)
    }

    private fun sha256(bytes: ByteArray): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { byte -> "%02x".format(byte) }
}
