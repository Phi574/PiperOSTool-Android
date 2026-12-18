package com.piperostool

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.android.apksig.ApkVerifier
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import java.util.concurrent.ConcurrentHashMap

/** Verifies the installed APK contents against a locally pinned, signed public policy. */
internal object PiperIntegrity {
    private const val ROOT = "2146EE0C106ED02C127BCFFF4187C433D9FBDC310B8CE1FE0ED0184B33556B36"
    private const val REMOTE = "https://raw.githubusercontent.com/Phi574/PiperOSTool-Android/master/security/"
    private const val POLICY = "piper-integrity-policy.json"
    private const val SIGNATURE = "piper-integrity-policy.sig"
    private const val CERTIFICATE = "piper-integrity-root.cer"

    data class Result(val valid: Boolean, val reason: String, val missing: Boolean = false)
    private data class CacheEntry(val identity: String, val result: Result)
    private val cache = ConcurrentHashMap<String, CacheEntry>()

    private fun hash(data: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(data).joinToString("") { "%02X".format(it) }

    private fun verifiedPolicy(context: Context, data: ByteArray, signature: ByteArray): JSONObject {
        val certBytes = context.assets.open(CERTIFICATE).use { it.readBytes() }
        require(hash(certBytes) == ROOT) { "Invalid policy trust anchor" }
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(certBytes.inputStream())
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(cert)
        verifier.update(data)
        require(verifier.verify(signature)) { "Invalid policy signature" }
        return JSONObject(data.toString(Charsets.UTF_8)).also { require(it.getInt("schema") == 1) }
    }

    private fun localPolicy(context: Context): JSONObject = verifiedPolicy(
        context,
        context.assets.open(POLICY).use { it.readBytes() },
        context.assets.open(SIGNATURE).use { it.readBytes() }
    )

    /** Call on a worker thread. Cache only for the exact installed package revision. */
    @Synchronized
    fun verifyPackage(context: Context, role: String, force: Boolean = false): Result {
        val policy = runCatching { localPolicy(context).getJSONObject(role) }.getOrElse {
            return Result(false, "Invalid local integrity policy")
        }
        val name = policy.optString("package")
        val pin = policy.optString("rootSha256")
        if (!pin.matches(Regex("[0-9A-F]{64}")) || name.isBlank())
            return Result(false, "Invalid integrity configuration")
        if (role == "tool" && context.packageName != name)
            return Result(false, "Unexpected application package")
        val info = try {
            context.packageManager.getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES)
        } catch (_: PackageManager.NameNotFoundException) {
            return Result(false, "Package not installed", true)
        } catch (_: Exception) {
            return Result(false, "Cannot read package information")
        }
        val app = info.applicationInfo ?: return Result(false, "Cannot read application")
        val files = (listOf(app.sourceDir) + app.splitSourceDirs.orEmpty().toList()).map(::File)
        val identity = "${info.lastUpdateTime}:${info.longVersionCode}:" +
            files.joinToString("|") { "${it.absolutePath}:${it.length()}:${it.lastModified()}" }
        if (!force) cache[name]?.takeIf { it.identity == identity }?.let { return it.result }
        val result = runCatching {
            val platformSigners = info.signingInfo?.apkContentsSigners.orEmpty()
                .map { hash(it.toByteArray()) }.toSet()
            require(platformSigners.isNotEmpty()) { "No installed signer" }
            files.forEachIndexed { index, file ->
                require(file.isFile) { "APK unavailable" }
                val api = Build.VERSION.SDK_INT.coerceAtMost(37)
                val verified = ApkVerifier.Builder(file)
                    .setMinCheckedPlatformVersion(api)
                    .setMaxCheckedPlatformVersion(api)
                    .build().verify()
                require(verified.isVerified) { "APK signature verification failed" }
                val hashes = mutableSetOf<String>()
                fun add(cert: java.security.cert.X509Certificate?) {
                    if (cert != null) hashes.add(hash(cert.encoded))
                }
                verified.signerCertificates.forEach(::add)
                if (verified.isVerifiedUsingV3Scheme) verified.v3SchemeSigners.forEach { signer ->
                    add(signer.certificate)
                    signer.signingCertificateLineage?.certificatesInLineage?.forEach(::add)
                }
                if (verified.isVerifiedUsingV31Scheme) verified.v31SchemeSigners.forEach { signer ->
                    add(signer.certificate)
                    signer.signingCertificateLineage?.certificatesInLineage?.forEach(::add)
                }
                if (verified.isVerifiedUsingV32Scheme) verified.v32SchemeSigner?.let { signer ->
                    listOf(signer.classicalSignerInfo, signer.pqcSignerInfo).forEach {
                        add(it.certificate)
                        it.signingCertificateLineage?.certificatesInLineage?.forEach(::add)
                    }
                }
                if (index == 0) require(pin in hashes) { "Untrusted signing lineage" }
                require(platformSigners.all { it in hashes }) { "Installed signer mismatch" }
            }
            Result(true, "APK signature and content verified")
        }.getOrElse { Result(false, it.message ?: "APK verification failed") }
        cache[name] = CacheEntry(identity, result)
        return result
    }

    private class PolicyNotPublished : Exception()

    /** Network failures never invalidate an otherwise verified offline installation. */
    fun compareGitHub(context: Context): Result = runCatching {
        fun fetchUrl(url: String, limit: Int, policy: Boolean = false): ByteArray {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.useCaches = false
            try {
                val status = connection.responseCode
                if (policy && status == 404) throw PolicyNotPublished()
                require(status == 200) { "GitHub unavailable" }
                return connection.inputStream.use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(2048)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        require(output.size() + count <= limit) { "GitHub response too large" }
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                }
            } finally { connection.disconnect() }
        }
        val local = localPolicy(context)
        val remote = try {
            verifiedPolicy(context, fetchUrl(REMOTE + POLICY, 16384, true),
                fetchUrl(REMOTE + SIGNATURE, 16384, true))
        } catch (_: PolicyNotPublished) {
            // Older repositories publish their certificate pins in source.
            // These values are informational and never replace the signed local policy.
            val sdkSource = fetchUrl(
                "https://raw.githubusercontent.com/Phi574/SDK_PiperOS_Tool/master/app/src/main/java/com/piperostool/sdkdemo/PiperSdkRuntimeService.kt",
                131072
            ).toString(Charsets.UTF_8)
            val servicesSource = fetchUrl(
                "https://raw.githubusercontent.com/Phi574/Services_PiperOS_Tool/master/services-app/src/main/java/com/piperostool/services/PiperOSServicesService.kt",
                131072
            ).toString(Charsets.UTF_8)
            fun pin(source: String, constant: String): String =
                Regex("""\b""" + Regex.escape(constant) + """\s*=\s*"([0-9A-Fa-f]{64})" """.trimEnd())
                    .find(source)?.groupValues?.get(1)?.uppercase()
                    ?: error("GitHub pin unavailable")
            require(pin(sdkSource, "PIPEROS_TOOL_ROOT_CERT_SHA256") == local.getJSONObject("tool").getString("rootSha256"))
            require(pin(servicesSource, "SDK_ROOT_CERT_SHA256") == local.getJSONObject("sdk").getString("rootSha256"))
            require(pin(sdkSource, "SERVICES_ROOT_CERT_SHA256") == local.getJSONObject("services").getString("rootSha256"))
            require(pin(servicesSource, "HOST_ROOT_CERT_SHA256") == local.getJSONObject("tool").getString("rootSha256"))
            return@runCatching Result(true, "GitHub source pins match")
        }
        for (role in listOf("tool", "sdk", "services")) {
            val a = remote.getJSONObject(role)
            val b = local.getJSONObject(role)
            require(a.getString("package") == b.getString("package") &&
                a.getString("rootSha256") == b.getString("rootSha256")) { "GitHub policy differs" }
        }
        Result(true, "GitHub policy verified")
    }.getOrElse { Result(false, it.message ?: "GitHub policy unavailable") }
}
