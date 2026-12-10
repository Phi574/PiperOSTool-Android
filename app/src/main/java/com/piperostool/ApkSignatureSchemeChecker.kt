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
    val signerSha256: String? = null,
    val v4SidecarChecked: Boolean = false
) {
    fun displayLabel(): String = schemes
        .takeIf { it.isNotEmpty() }
        ?.joinToString(" + ") { when (it) { 31 -> "V3.1"; 32 -> "V3.2"; else -> "V$it" } }
        ?.let { label ->
            when {
                4 in schemes -> label
                v4SidecarChecked -> "$label (V4 sai/không khớp)"
                else -> "$label (không có .idsig đã lưu để xác minh V4)"
            }
        }
        ?: "Không xác định được scheme V1–V3.2/V4"
}

internal data class ApkSignatureSchemeResult(
    val version: Int,
    val verified: Boolean,
    val signerSha256: Set<String>,
    val signerLineageSha256: Map<String, List<String>> = emptyMap(),
    /** The signer Android treats as the active app identity for this scheme. */
    val platformCurrentSignerSha256: Set<String> = signerSha256
)

internal object ApkSignatureSchemeChecker {
    private data class SchemeSpec(
        val version: Int,
        val minApi: Int,
        val maxApi: Int,
        val isVerified: (ApkVerifier.Result) -> Boolean,
        val certificates: (ApkVerifier.Result) -> List<java.security.cert.X509Certificate>,
        val signerLineages: (ApkVerifier.Result) -> Map<String, List<String>> = { emptyMap() },
        val platformCurrentSigners: (ApkVerifier.Result) -> List<java.security.cert.X509Certificate> = certificates
    )

    private val schemeSpecs = listOf(
        SchemeSpec(1, 18, 23, { it.isVerifiedUsingV1Scheme }, { r -> r.v1SchemeSigners.map { it.certificate } }),
        SchemeSpec(2, 24, 27, { it.isVerifiedUsingV2Scheme }, { r -> r.v2SchemeSigners.map { it.certificate } }),
        SchemeSpec(
            3, 28, 32,
            { it.isVerifiedUsingV3Scheme },
            { r -> r.v3SchemeSigners.map { it.certificate } },
            { r -> v3SignerLineages(r.v3SchemeSigners) }
        ),
        SchemeSpec(
            31, 33, 36,
            { it.isVerifiedUsingV31Scheme },
            { r -> r.v31SchemeSigners.map { it.certificate } },
            { r -> v3SignerLineages(r.v31SchemeSigners) }
        ),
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
            ::v32SignerLineages,
            { result -> result.v32SchemeSigner?.let { listOf(it.pqcSignerInfo.certificate) }.orEmpty() }
        ),
        SchemeSpec(
            4, 30, Int.MAX_VALUE,
            { it.isVerifiedUsingV4Scheme },
            { result -> result.v4SchemeSigners.flatMap { it.certificates } }
        )
    )

    fun inspect(apk: File, v4SignatureFile: File? = File("${apk.absolutePath}.idsig").takeIf { it.isFile }): List<ApkSignatureSchemeResult> = schemeSpecs
        // Older Android releases do not implement V3.2; their installer verifies the V3.1 fallback.
        .filter { it.version != 32 || Build.VERSION.SDK_INT >= it.minApi }
        .map { spec ->
            val result = runCatching {
                val builder = ApkVerifier.Builder(apk)
                    .setMinCheckedPlatformVersion(spec.minApi)
                    .setMaxCheckedPlatformVersion(spec.maxApi)
                if (spec.version == 4 && v4SignatureFile?.isFile == true) {
                    builder.setV4SignatureFile(v4SignatureFile)
                }
                builder.build()
                    .verify()
            }.getOrNull()
            val certs = result?.let(spec.certificates).orEmpty()
            val signerLineages = result?.let(spec.signerLineages).orEmpty()
            val platformCurrentSigners = result?.let(spec.platformCurrentSigners).orEmpty()
                .mapTo(mutableSetOf()) { sha256(it.encoded) }
            val signerHashes = certs.mapTo(mutableSetOf()) { sha256(it.encoded) }
            ApkSignatureSchemeResult(
                version = spec.version,
                verified = result?.let { it.isVerified && spec.isVerified(it) } == true && certs.isNotEmpty(),
                signerSha256 = signerHashes,
                signerLineageSha256 = signerLineages,
                platformCurrentSignerSha256 = platformCurrentSigners.ifEmpty { signerHashes }
            )
        }

    private fun v3SignerLineages(
        signers: List<ApkVerifier.Result.V3SchemeSignerInfo>
    ): Map<String, List<String>> = signers.mapNotNull { signer ->
        signer.signingCertificateLineage?.certificatesInLineage
            ?.map { certificate -> sha256(certificate.encoded) }
            ?.let { sha256(signer.certificate.encoded) to it }
    }.toMap()

    private fun v32SignerLineages(result: ApkVerifier.Result): Map<String, List<String>> {
        val hybridSigner = result.v32SchemeSigner ?: return emptyMap()
        return listOf(hybridSigner.classicalSignerInfo, hybridSigner.pqcSignerInfo).associate { signer ->
            val signerHash = sha256(signer.certificate.encoded)
            val lineage = signer.signingCertificateLineage?.certificatesInLineage
                ?.map { certificate -> sha256(certificate.encoded) }
                .orEmpty()
            signerHash to lineage
        }
    }

    /**
     * Returns the signing history Android uses for this device's platform API.
     * Android 17 folds V3.2's classical signer into the history and treats the
     * PQC signer as the current identity, unlike ApkVerifier.signerCertificates,
     * which continues to expose the V3.1 fallback signer.
     */
    fun platformSigningHistory(
        platformApi: Int,
        schemes: List<ApkSignatureSchemeResult>
    ): Set<String> {
        val version = when {
            platformApi >= 37 -> 32
            platformApi >= 33 -> 31
            platformApi >= 28 -> 3
            platformApi >= 24 -> 2
            else -> 1
        }
        val scheme = schemes.firstOrNull { it.version == version && it.verified }
            ?: throw IOException("APK thiếu chữ ký hợp lệ V$version cho Android API $platformApi")

        if (version != 32) {
            return (scheme.signerSha256 + scheme.signerLineageSha256.values.flatten()).toSet()
        }

        val pqcSigner = scheme.platformCurrentSignerSha256.singleOrNull()
            ?: throw IOException("APK V3.2 không có đúng một signer PQC hiện tại")
        val classicalSigner = scheme.signerSha256.singleOrNull { it != pqcSigner }
            ?: throw IOException("APK V3.2 không có đúng một signer classical")
        val classicalLineage = scheme.signerLineageSha256[classicalSigner].orEmpty()
        val pqcLineage = scheme.signerLineageSha256[pqcSigner].orEmpty()
        if (classicalLineage.lastOrNull() != classicalSigner || pqcLineage.lastOrNull() != pqcSigner) {
            throw IOException("Lineage V3.2 không kết thúc bằng đúng signer classical/PQC")
        }
        val classicalHistory = classicalLineage.dropLast(1)
        val pqcHistory = pqcLineage.dropLast(1)
        if (classicalHistory != pqcHistory) {
            throw IOException("Hai signer V3.2 không có cùng lineage tiền nhiệm")
        }

        // V3.2 implicit rotation: classical is penultimate; PQC is current.
        return (classicalHistory + classicalSigner + pqcSigner).toSet()
    }

    fun verifyRequired(
        apk: File,
        v4SignatureFile: File? = File("${apk.absolutePath}.idsig").takeIf { it.isFile },
        requireV4: Boolean = false
    ): List<ApkSignatureSchemeResult> {
        if (!apk.isFile) throw IOException("Không tìm thấy APK để kiểm tra chữ ký")
        val results = inspect(apk, v4SignatureFile)
        val required = results.filter { it.version != 4 || requireV4 || v4SignatureFile?.isFile == true }
        val missing = required.filterNot { it.verified }.map { it.version }
        if (missing.isNotEmpty()) {
            val names = missing.joinToString(", ") { when (it) { 31 -> "V3.1"; 32 -> "V3.2"; else -> "V$it" } }
            throw IOException("APK thiếu hoặc sai chữ ký $names. Cần V1, V2, V3, V3.1, V3.2 và V4 cho bản 4.x.")
        }
        return results
    }

    suspend fun inspectInstalled(context: Context): ApkSignatureSchemes = withContext(Dispatchers.IO) {
        val apk = File(context.applicationInfo.sourceDir)
        if (!apk.isFile) throw IOException("Không đọc được APK đang cài")
        val v4Sidecar = File("${apk.absolutePath}.idsig").takeIf { it.isFile }
        val schemes = inspect(apk, v4Sidecar).filter { it.verified }.map { it.version }
        val installed = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_SIGNING_CERTIFICATES
        )
        val signerSha256 = installed.signingInfo?.apkContentsSigners?.firstOrNull()
            ?.toByteArray()?.let(::sha256)
        ApkSignatureSchemes(schemes = schemes, signerSha256 = signerSha256, v4SidecarChecked = v4Sidecar != null)
    }

    private fun sha256(bytes: ByteArray): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { byte -> "%02x".format(byte) }
}
