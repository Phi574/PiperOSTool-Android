package com.piperostool

import android.content.Context
import android.content.pm.PackageManager
import android.content.SharedPreferences
import android.os.Build
import com.android.apksig.ApkVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

internal data class AppRelease(
    val tag: String,
    val title: String,
    val description: String,
    val published: String,
    val assetUrl: String?,
    val assetSize: Long,
    val assetDigest: String?,
    val allowSameVersionInstall: Boolean = false,
    val v4SignatureUrl: String? = null,
    val v4SignatureSize: Long = 0L,
    val v4SignatureDigest: String? = null
)

internal object AppUpdateRepository {
    private const val API = "https://api.github.com/repos/Phi574/PiperOSTool-Android/releases?per_page=100"
    private const val ATOM = "https://github.com/Phi574/PiperOSTool-Android/releases.atom"
    private const val RELEASE_PAGE_PREFIX = "https://github.com/Phi574/PiperOSTool-Android/releases/expanded_assets/"
    private const val ASSET_PREFIX = "https://github.com/Phi574/PiperOSTool-Android/releases/download/"
    private const val MAX_APK_BYTES = 500L * 1024 * 1024
    const val REQUIRED_BASELINE = "3.7.7"
    private val versionPattern = Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)(?:[._-](.+))?$", RegexOption.IGNORE_CASE)
    enum class Channel { STABLE, BETA, PREVIEW }

    internal data class Version(val major: Int, val minor: Int, val patch: Int, val stage: String) : Comparable<Version> {
        override fun compareTo(other: Version): Int {
            val numeric = compareValuesBy(this, other, Version::major, Version::minor, Version::patch)
            if (numeric != 0) return numeric
            fun rank(value: String): Int = when {
                value.isBlank() -> 5
                value.startsWith("rc") -> 4
                value.startsWith("beta") -> 3
                else -> 2
            }
            return rank(stage).compareTo(rank(other.stage)).takeIf { it != 0 }
                ?: stage.compareTo(other.stage, ignoreCase = true)
        }
    }

    fun version(value: String): Version? = versionPattern.matchEntire(value.trim())?.let { match ->
        Version(match.groupValues[1].toInt(), match.groupValues[2].toInt(),
            match.groupValues[3].toInt(), match.groupValues[4].lowercase())
    }

    fun channel(tag: String): Channel = when {
        version(tag)?.stage.orEmpty().contains("beta", ignoreCase = true) -> Channel.BETA
        version(tag)?.stage.orEmpty().isBlank() -> Channel.STABLE
        else -> Channel.PREVIEW
    }

    fun selectedChannel(preferences: SharedPreferences): Channel {
        if (!preferences.getBoolean("update_program_enabled", false)) return Channel.STABLE
        return runCatching {
        Channel.valueOf(preferences.getString("update_channel", Channel.STABLE.name) ?: Channel.STABLE.name)
        }.getOrDefault(Channel.STABLE)
    }

    fun isEligible(tag: String, selected: Channel): Boolean = when (selected) {
        Channel.STABLE -> channel(tag) == Channel.STABLE
        Channel.BETA -> channel(tag) != Channel.PREVIEW
        Channel.PREVIEW -> true
    }

    fun nextRelease(releases: List<AppRelease>, current: String, channel: Channel): AppRelease? {
        val local = version(current) ?: return null
        val newer = releases.asSequence()
            .filter { isEligible(it.tag, channel) }
            .filter { candidate -> version(candidate.tag)?.let { it > local } == true }
            .minByOrNull { version(it.tag)!! }
        if (newer != null) return newer

        // A user can move from a later-named Preview/Beta build back to the
        // official channel. The APK's versionCode, checked after download,
        // decides whether Android can install it; tag ordering alone must not
        // hide the Stable release from the updater.
        if (channel == Channel.STABLE && local.stage.isNotBlank()) {
            return releases.asSequence()
                .filter { isEligible(it.tag, channel) }
                .maxByOrNull { version(it.tag)!! }
        }
        return null
    }

    fun isStableChannelSwitch(release: AppRelease, current: String, selectedChannel: Channel): Boolean {
        if (selectedChannel != Channel.STABLE || this.channel(release.tag) != Channel.STABLE) return false
        val local = version(current) ?: return false
        val remote = version(release.tag) ?: return false
        return local.stage.isNotBlank() && remote <= local
    }

    fun requiredMigrationRelease(releases: List<AppRelease>, current: String): AppRelease? {
        val installed = version(current) ?: return null
        val baseline = version(REQUIRED_BASELINE) ?: return null
        if (installed >= baseline) return null
        return releases.firstOrNull { version(it.tag) == baseline }
    }

    fun needsRequiredMigration(current: String): Boolean =
        version(current)?.let { installed -> version(REQUIRED_BASELINE)?.let { installed < it } } == true

    fun laterReleases(releases: List<AppRelease>, current: String, channel: Channel): List<AppRelease> {
        val local = version(current) ?: return emptyList()
        val later = releases.filter { isEligible(it.tag, channel) && version(it.tag)?.let { v -> v > local } == true }
            .sortedBy { version(it.tag) }
        if (later.isNotEmpty()) return later
        if (channel == Channel.STABLE && local.stage.isNotBlank()) {
            return listOfNotNull(releases.filter { isEligible(it.tag, channel) }.maxByOrNull { version(it.tag)!! })
        }
        return emptyList()
    }

    internal fun apkFileName(release: AppRelease): String {
        val safeTag = release.tag.replace(Regex("[^A-Za-z0-9._-]"), "_").take(48)
        val digest = release.assetDigest?.removePrefix("sha256:")
            ?.takeIf { it.matches(Regex("[0-9a-fA-F]{64}")) }
            ?: release.assetSize.toString()
        return "PiperOS-Tool-$safeTag-$digest.apk"
    }

    suspend fun releases(): List<AppRelease> = withContext(Dispatchers.IO) {
        try {
            apiReleases()
        } catch (apiError: Exception) {
            runCatching { atomReleases() }.getOrElse { feedError ->
                throw IOException(
                    "GitHub API lỗi (${apiError.message}); nguồn dự phòng cũng lỗi (${feedError.message})",
                    feedError
                )
            }
        }
    }

    private fun apiReleases(): List<AppRelease> {
        val all = mutableListOf<AppRelease>()
        for (page in 1..10) {
            val connection = open("$API&page=$page")
            val json = try {
                if (connection.responseCode != 200) throw IOException("GitHub trả về HTTP ${connection.responseCode} khi kiểm tra bản cập nhật")
                connection.inputStream.bufferedReader().use { reader ->
                    val chars = CharArray(8192)
                    val text = StringBuilder()
                    while (true) {
                        val count = reader.read(chars)
                        if (count < 0) break
                        if (text.length + count > 2_000_000) throw IOException("Danh sách phiên bản quá lớn")
                        text.append(chars, 0, count)
                    }
                    JSONArray(text.toString())
                }
            } finally { connection.disconnect() }
            if (json.length() == 0) break
            all += (0 until json.length()).mapNotNull { index ->
                val item = json.getJSONObject(index)
                val tag = item.optString("tag_name")
                if (item.optBoolean("draft") || version(tag) == null) return@mapNotNull null
                val assets = item.optJSONArray("assets") ?: JSONArray()
                val assetItems = (0 until assets.length()).map { assets.getJSONObject(it) }
                val asset = assetItems
                    .firstOrNull { candidate ->
                        candidate.optString("name").endsWith(".apk", ignoreCase = true) &&
                            candidate.optString("browser_download_url").startsWith(ASSET_PREFIX)
                    }
                val v4Signature = asset?.let { apk ->
                    val expectedName = apk.optString("name") + ".idsig"
                    assetItems.firstOrNull { candidate ->
                        candidate.optString("name").equals(expectedName, ignoreCase = true) &&
                            candidate.optString("browser_download_url").startsWith(ASSET_PREFIX)
                    }
                }
                AppRelease(tag, item.optString("name").ifBlank { tag },
                    item.optString("body").ifBlank { "Bản phát hành $tag" },
                    item.optString("published_at").take(10),
                    asset?.optString("browser_download_url"), asset?.optLong("size") ?: 0L,
                    asset?.optString("digest")?.takeIf { it.startsWith("sha256:") },
                    v4SignatureUrl = v4Signature?.optString("browser_download_url"),
                    v4SignatureSize = v4Signature?.optLong("size") ?: 0L,
                    v4SignatureDigest = v4Signature?.optString("digest")?.takeIf { it.startsWith("sha256:") })
            }
            if (json.length() < 100) break
        }
        return all.distinctBy { it.tag.lowercase() }.sortedBy { version(it.tag) }
            .ifEmpty { throw IOException("GitHub chưa có bản phát hành hợp lệ") }
    }

    private suspend fun atomReleases(): List<AppRelease> {
        val atomConnection = open(ATOM).apply {
            setRequestProperty("Accept", "application/atom+xml, application/xml;q=0.9, */*;q=0.8")
        }
        val xml = try {
            if (atomConnection.responseCode != 200)
                throw IOException("GitHub Releases feed trả về HTTP ${atomConnection.responseCode}")
            atomConnection.inputStream.bufferedReader().use { it.readText().take(2_000_001) }
        } finally {
            atomConnection.disconnect()
        }
        if (xml.length > 2_000_000) throw IOException("Danh sách GitHub Releases quá lớn")
        val entries = parseAtomFeed(xml)
        if (entries.isEmpty()) throw IOException("GitHub Releases feed không có phiên bản hợp lệ")

        return coroutineScope {
            val semaphore = Semaphore(4)
            entries.map { item ->
                async(Dispatchers.IO) { semaphore.withPermit { runCatching { resolveReleaseAsset(item) }.getOrDefault(item) } }
            }.awaitAll().filter { it.assetUrl != null }
                .distinctBy { it.tag.lowercase() }
                .sortedBy { version(it.tag) }
                .ifEmpty { throw IOException("GitHub Releases feed không có APK để tải") }
        }
    }

    private fun resolveReleaseAsset(release: AppRelease): AppRelease {
        val connection = open(RELEASE_PAGE_PREFIX + release.tag).apply {
            setRequestProperty("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8")
        }
        val html = try {
            if (connection.responseCode != 200) return release
            connection.inputStream.bufferedReader().use { it.readText().take(2_000_001) }
        } finally {
            connection.disconnect()
        }
        if (html.length > 2_000_000) return release
        val asset = parseExpandedAssets(release.tag, html) ?: return release
        val v4Signature = parseExpandedV4Signature(release.tag, html, asset.first)
        return release.copy(
            assetUrl = asset.first,
            assetSize = 0L,
            assetDigest = asset.second,
            v4SignatureUrl = v4Signature,
            v4SignatureSize = 0L,
            v4SignatureDigest = null
        )
    }

    internal fun parseAtomFeed(xml: String): List<AppRelease> =
        Regex("<entry\\b[^>]*>(.*?)</entry>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(xml).mapNotNull { match ->
                val entry = match.groupValues[1]
                val href = Regex("<link[^>]+rel=[\"']alternate[\"'][^>]+href=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                    .find(entry)?.groupValues?.get(1).orEmpty()
                val tag = Regex("/releases/tag/([^/?&#\"']+)", RegexOption.IGNORE_CASE)
                    .find(href)?.groupValues?.get(1)?.let(::decodeXml).orEmpty()
                if (version(tag) == null) return@mapNotNull null
                fun field(name: String): String = Regex("<$name(?:\\s+[^>]*)?>(.*?)</$name>",
                    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .find(entry)?.groupValues?.get(1)?.let(::decodeXml).orEmpty()
                val htmlNotes = field("content")
                val notes = htmlNotes.replace(Regex("(?i)<br\\s*/?>|</p>|</li>"), "\n")
                    .replace(Regex("<[^>]+>"), " ").replace(Regex("[ \\t]+"), " ")
                    .replace(Regex("\\n[ \\t]+"), "\n").trim()
                AppRelease(
                    tag = tag,
                    title = field("title").ifBlank { "PiperOS Tool $tag" },
                    description = notes.ifBlank { "Bản phát hành $tag" },
                    published = field("updated").take(10),
                    assetUrl = null,
                    assetSize = 0L,
                    assetDigest = null
                )
            }.toList()

    internal fun parseExpandedAssets(tag: String, html: String): Pair<String, String?>? {
        val path = Regex("href=[\"'](/Phi574/PiperOSTool-Android/releases/download/([^/]+)/([^\"']+\\.apk))[\"']",
            RegexOption.IGNORE_CASE).findAll(html).firstOrNull { match ->
            decodeXml(match.groupValues[2]).equals(tag, ignoreCase = true)
        } ?: return null
        val digest = Regex("sha256:([a-f0-9]{64})", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)
        return ("https://github.com" + decodeXml(path.groupValues[1])) to digest?.let { "sha256:$it" }
    }

    internal fun parseExpandedV4Signature(tag: String, html: String, apkUrl: String? = null): String? {
        val expectedName = apkUrl?.substringAfterLast('/')?.plus(".idsig")
        val path = Regex("href=[\\\"'](/Phi574/PiperOSTool-Android/releases/download/([^/]+)/([^\\\"']+\\.apk\\.idsig))[\\\"']",
            RegexOption.IGNORE_CASE).findAll(html).firstOrNull { match ->
            decodeXml(match.groupValues[2]).equals(tag, ignoreCase = true) &&
                (expectedName == null || decodeXml(match.groupValues[3]).equals(expectedName, ignoreCase = true))
        } ?: return null
        return "https://github.com" + decodeXml(path.groupValues[1])
    }

    private fun decodeXml(value: String): String = value
        .replace("&lt;", "<", ignoreCase = true)
        .replace("&gt;", ">", ignoreCase = true)
        .replace("&quot;", "\"", ignoreCase = true)
        .replace("&apos;", "'", ignoreCase = true)
        .replace("&#39;", "'", ignoreCase = true)
        .replace("&amp;", "&", ignoreCase = true)

    suspend fun download(context: Context, release: AppRelease, onProgress: suspend (Long, Long) -> Unit): File =
        withContext(Dispatchers.IO) {
            val url = release.assetUrl ?: throw IOException("Bản phát hành chưa có tệp APK")
            if (!url.startsWith(ASSET_PREFIX)) throw IOException("Đường dẫn APK không thuộc kho phát hành chính thức")
            if (release.assetSize < 0 || release.assetSize > MAX_APK_BYTES) throw IOException("Dung lượng APK không hợp lệ")
            if (requiresV4Signature(release.tag) && release.v4SignatureUrl == null)
                throw IOException("Bản 4.x chưa có tệp chữ ký APK V4 (.idsig) đi kèm")
            val directory = File(context.filesDir, "app-update").apply { mkdirs() }
            val complete = File(directory, apkFileName(release))
            val partial = File(directory, "${complete.name}.part")
            partial.delete()
            complete.delete()
            val connection = open(url)
            try {
                if (connection.responseCode != 200) throw IOException("Tải APK thất bại: HTTP ${connection.responseCode}")
                val expectedLength = connection.contentLengthLong
                val totalSize = release.assetSize.takeIf { it > 0 } ?: expectedLength
                if (totalSize <= 0 || totalSize > MAX_APK_BYTES || expectedLength > MAX_APK_BYTES ||
                    (expectedLength > 0 && release.assetSize > 0 && expectedLength != release.assetSize))
                    throw IOException("Dung lượng tải xuống khác thông tin bản phát hành")
                val digest = MessageDigest.getInstance("SHA-256")
                var bytes = 0L
                var lastReport = 0L
                connection.inputStream.use { source ->
                    partial.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = source.read(buffer)
                            if (count < 0) break
                            bytes += count
                            if (bytes > MAX_APK_BYTES) throw IOException("APK vượt quá giới hạn dung lượng")
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            if (bytes - lastReport >= 512 * 1024) {
                                lastReport = bytes
                                withContext(Dispatchers.Main) { onProgress(bytes, totalSize) }
                            }
                        }
                    }
                }
                if (bytes != totalSize) throw IOException("APK tải chưa đủ: $bytes/$totalSize byte")
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                val expected = release.assetDigest?.removePrefix("sha256:")
                if (expected != null && !actual.equals(expected, ignoreCase = true))
                    throw IOException("Mã SHA-256 của APK không khớp với GitHub")
                if (!partial.renameTo(complete)) throw IOException("Không thể lưu APK đã tải")
                release.v4SignatureUrl?.let { signatureUrl ->
                    downloadV4Signature(release, signatureUrl, complete)
                }
                withContext(Dispatchers.Main) { onProgress(bytes, totalSize) }
                complete
            } catch (error: Exception) {
                partial.delete()
                if (error !is kotlinx.coroutines.CancellationException) {
                    complete.delete()
                    File(complete.parentFile, "${complete.name}.idsig").delete()
                    File(complete.parentFile, "${complete.name}.idsig.part").delete()
                }
                throw error
            } finally {
                connection.disconnect()
            }
        }

    private suspend fun downloadV4Signature(release: AppRelease, url: String, apk: File) {
        if (!url.startsWith(ASSET_PREFIX)) throw IOException("Đường dẫn chữ ký V4 không thuộc kho phát hành chính thức")
        if (release.v4SignatureSize < 0 || release.v4SignatureSize > MAX_V4_SIGNATURE_BYTES)
            throw IOException("Dung lượng chữ ký V4 không hợp lệ")
        val complete = File(apk.parentFile, "${apk.name}.idsig")
        val partial = File(apk.parentFile, "${complete.name}.part")
        partial.delete()
        complete.delete()
        val connection = open(url)
        try {
            if (connection.responseCode != 200) throw IOException("Tải chữ ký V4 thất bại: HTTP ${connection.responseCode}")
            val expectedLength = connection.contentLengthLong
            val totalSize = release.v4SignatureSize.takeIf { it > 0 } ?: expectedLength
            if (totalSize <= 0 || totalSize > MAX_V4_SIGNATURE_BYTES || expectedLength > MAX_V4_SIGNATURE_BYTES ||
                (expectedLength > 0 && release.v4SignatureSize > 0 && expectedLength != release.v4SignatureSize)
            ) throw IOException("Dung lượng chữ ký V4 khác thông tin bản phát hành")
            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            connection.inputStream.use { source ->
                partial.outputStream().buffered().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = source.read(buffer)
                        if (count < 0) break
                        bytes += count
                        if (bytes > MAX_V4_SIGNATURE_BYTES) throw IOException("Tệp chữ ký V4 vượt giới hạn dung lượng")
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (bytes != totalSize) throw IOException("Tệp chữ ký V4 tải chưa đủ: $bytes/$totalSize byte")
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            val expected = release.v4SignatureDigest?.removePrefix("sha256:")
            if (expected != null && !actual.equals(expected, ignoreCase = true))
                throw IOException("Mã SHA-256 của chữ ký V4 không khớp với GitHub")
            if (!partial.renameTo(complete)) throw IOException("Không thể lưu chữ ký V4 đã tải")
        } catch (error: Exception) {
            partial.delete()
            complete.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private fun requiresV4Signature(tag: String): Boolean = version(tag)?.major?.let { it >= 4 } == true

    fun verifyDownloadedApk(context: Context, release: AppRelease, file: File) {
        val platformApi = Build.VERSION.SDK_INT
        val v4SignatureFile = File(file.parentFile, "${file.name}.idsig")
        if (requiresV4Signature(release.tag) && release.v4SignatureUrl == null)
            throw IOException("Bản 4.x thiếu thông tin tải chữ ký APK V4")
        if (release.v4SignatureUrl != null && !v4SignatureFile.isFile)
            throw IOException("Thiếu tệp chữ ký V4 đi kèm APK")
        // Verify the device's APK signature independently of the V4 sidecar.
        // V4 is verified below across its supported platform range. Checking a
        // rotated V4 sidecar against a single legacy API can reject a valid APK.
        val verifier = ApkVerifier.Builder(file)
            .setMinCheckedPlatformVersion(platformApi)
            .setMaxCheckedPlatformVersion(platformApi)
            .build().verify()
        if (!verifier.isVerified || verifier.signerCertificates.isEmpty())
            throw IOException("Không xác minh được chữ ký APK trên Android API $platformApi: " + verifier.errors)
        val checkedSchemes = ApkSignatureSchemeChecker.verifyRequired(
            file,
            v4SignatureFile = v4SignatureFile.takeIf { it.isFile },
            requireV4 = requiresV4Signature(release.tag)
        )
        // Some OEM PackageManager builds cannot collect certificates from a
        // downloaded archive even though apksig verified it successfully.
        val archiveWithSigningInfo = runCatching {
            context.packageManager.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
        }.getOrNull()
        val archive = archiveWithSigningInfo ?: context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
            ?: throw IOException("Android không đọc được manifest của APK đã tải")
        if (archive.packageName != context.packageName)
            throw IOException("APK thuộc ứng dụng khác: ${archive.packageName}")
        val installed = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val targetSigningInfo = archiveWithSigningInfo?.signingInfo
        val installedSigningInfo = installed.signingInfo
        val platformScheme = when {
            platformApi >= 37 -> 32
            platformApi >= 33 -> 31
            platformApi >= 28 -> 3
            else -> 2
        }
        val verifiedPlatformSigners = checkedSchemes.firstOrNull {
            it.version == platformScheme && it.verified
        }?.platformCurrentSignerSha256.orEmpty()
        val targetSigners = targetSigningInfo?.apkContentsSigners
            ?.map { sha256(it.toByteArray()) }?.toSet().orEmpty().ifEmpty { verifiedPlatformSigners }
        val targetHistory = targetSigningInfo?.signingCertificateHistory
            ?.map { sha256(it.toByteArray()) }?.toSet().orEmpty().ifEmpty {
                ApkSignatureSchemeChecker.platformSigningHistory(platformApi, checkedSchemes)
            }
        val currentSigners = installedSigningInfo?.apkContentsSigners
            ?.map { sha256(it.toByteArray()) }?.toSet().orEmpty()
        val installedHistory = installedSigningInfo?.signingCertificateHistory
            ?.map { sha256(it.toByteArray()) }?.toSet().orEmpty()
        // PackageManager parses the candidate APK using this device's actual
        // signer selection, including V3.2 where the platform supports it. Do
        // not infer that identity from SDK_INT: preview/dev signature handling
        // can differ across OEM builds with the same API level.
        val verifiedSchemeHistory = checkedSchemes
            .filter { it.version != 4 && it.verified }
            .flatMap { it.signerSha256 + it.signerLineageSha256.values.flatten() }
            .toSet()
        if (!signingCompatible(
                targetSigners, targetHistory, currentSigners, installedHistory,
                verifiedSchemeHistory, (targetSigningInfo?.hasMultipleSigners() == true || (targetSigningInfo == null && targetSigners.size > 1)),
                installedSigningInfo?.hasMultipleSigners() == true
            )
        ) {
            throw IOException("Chứng chỉ ký hoặc lineage không khớp với bản đang cài. Bản debug và APK dùng khóa khác không thể cập nhật đè.")
        }
        if (archive.longVersionCode < installed.longVersionCode)
            throw IOException("Mã phiên bản APK (${archive.longVersionCode}) thấp hơn bản đang cài (${installed.longVersionCode})")
        if (archive.longVersionCode == installed.longVersionCode &&
            !release.allowSameVersionInstall &&
            archive.versionName == installed.versionName
        ) {
            throw IOException("APK này có cùng versionCode và tên phiên bản với bản đang cài; hãy chọn bản cập nhật hoặc tải lại bản hiện tại")
        }
        if (version(archive.versionName.orEmpty()) != version(release.tag))
            throw IOException("Phiên bản trong APK không khớp với bản phát hành ${release.tag}")
    }

    /** A rotated APK can contain signers for newer Android versions that the
     * device's PackageManager does not include in its selected signing history.
     * Require the selected signer to be verified and the installed identity to
     * be in the candidate's history. Multiple-signer packages must match exactly.
     */
    internal fun signingCompatible(
        targetSigners: Set<String>,
        targetHistory: Set<String>,
        currentSigners: Set<String>,
        installedHistory: Set<String>,
        verifiedSchemeHistory: Set<String>,
        targetHasMultipleSigners: Boolean,
        installedHasMultipleSigners: Boolean
    ): Boolean {
        if (targetSigners.isEmpty() || currentSigners.isEmpty() || verifiedSchemeHistory.isEmpty()) return false
        if (!verifiedSchemeHistory.containsAll(targetSigners) || !targetHistory.containsAll(targetSigners)) return false
        if (targetHasMultipleSigners || installedHasMultipleSigners) {
            return targetHasMultipleSigners && installedHasMultipleSigners && targetSigners == currentSigners
        }
        return targetHistory.containsAll(installedHistory.ifEmpty { currentSigners }) &&
            targetHistory.containsAll(currentSigners)
    }
    fun isDownloadedVersionInstallable(context: Context, file: File, allowSameVersionInstall: Boolean = false): Boolean {
        val archive = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0) ?: return false
        if (archive.packageName != context.packageName) return false
        val installed = context.packageManager.getPackageInfo(context.packageName, 0)
        return archive.longVersionCode > installed.longVersionCode ||
            (archive.longVersionCode == installed.longVersionCode &&
                (allowSameVersionInstall || archive.versionName != installed.versionName))
    }

    fun downloadedApk(context: Context, release: AppRelease): File {
        val directory = File(context.filesDir, "app-update")
        val current = File(directory, apkFileName(release))
        if (current.isFile) return current
        // Keep downloads made by earlier updater versions usable during migration.
        return File(directory, legacyApkFileName(release))
    }

    fun deleteDownloadedApk(context: Context, release: AppRelease): Boolean {
        val directory = File(context.filesDir, "app-update")
        val apkNames = setOf(apkFileName(release), legacyApkFileName(release))
        val related = apkNames.flatMap { name ->
            listOf(name, "$name.part", "$name.idsig", "$name.idsig.part").map { File(directory, it) }
        }
        return related.all { !it.exists() || it.delete() }
    }

    private fun legacyApkFileName(release: AppRelease): String {
        val safeTag = release.tag.replace(Regex("[^A-Za-z0-9._-]"), "_").take(48)
        val digestPrefix = release.assetDigest?.removePrefix("sha256:")
            ?.takeIf { it.matches(Regex("[0-9a-fA-F]{64}")) }
            ?.take(12) ?: release.assetSize.toString()
        return "PiperOS-Tool-$safeTag-$digestPrefix.apk"
    }

    fun deleteDownloadedApksForTag(context: Context, tag: String): Boolean {
        val safeTag = tag.replace(Regex("[^A-Za-z0-9._-]"), "_").take(48)
        val directory = File(context.filesDir, "app-update")
        val cached = directory.listFiles()?.filter { file ->
            file.name.startsWith("PiperOS-Tool-$safeTag-") &&
                listOf(".apk", ".apk.part", ".apk.idsig", ".apk.idsig.part")
                    .any { file.name.endsWith(it, ignoreCase = true) }
        }.orEmpty()
        return cached.all { !it.exists() || it.delete() }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    private fun open(value: String): HttpURLConnection = (URL(value).openConnection() as HttpURLConnection).apply {
        connectTimeout = 12_000
        readTimeout = 25_000
        setRequestProperty("Accept", "application/vnd.github+json")
        setRequestProperty("User-Agent", "PiperOS-Tool-Updater")
    }

    private const val MAX_V4_SIGNATURE_BYTES = 32L * 1024 * 1024
}
