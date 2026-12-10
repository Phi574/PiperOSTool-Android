package com.piperostool

import android.content.Context
import android.content.pm.PackageInfo
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal enum class PiperComponent(
    val label: String,
    val packageName: String,
    val repository: String,
    val minimumReleaseVersion: String,
    val minimumVersionCode: Long
) {
    SDK("PiperOS SDK", "com.piperostool.sdk", "SDK_PiperOS_Tool", "1.0.2.PRE", 102L),
    SERVICES("PiperOS Services", "com.piperostool.services", "Services_PiperOS_Tool", "1.0.2.PRE", 102L)
}

internal data class PiperComponentRelease(
    val component: PiperComponent,
    val tag: String,
    val assetName: String,
    val downloadUrl: String,
    val size: Long,
    val publishedAt: String
)

internal data class PiperComponentInstallInfo(
    val packageName: String,
    val versionName: String?,
    val versionCode: Long,
    val minSdk: Int
)

/** Release metadata and package compatibility checks. APK signature validation remains Android's job. */
internal object PiperComponentReleaseRepository {
    private const val MAX_APK_BYTES = 220L * 1024L * 1024L

    suspend fun latest(component: PiperComponent): PiperComponentRelease = withContext(Dispatchers.IO) {
        // /releases/latest excludes prereleases. SDK and Services are currently
        // distributed as PRE releases, so select the newest valid APK release
        // from the public releases list instead.
        val endpoint = "https://api.github.com/repos/Phi574/${component.repository}/releases?per_page=100"
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "PiperOS-Tool-Component-Updater")
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("GitHub trả về HTTP $status cho ${component.label}")
            val json = JSONArray(connection.inputStream.bufferedReader().use { it.readText() })
            (0 until json.length()).mapNotNull { index ->
                val release = json.optJSONObject(index) ?: return@mapNotNull null
                if (release.optBoolean("draft")) return@mapNotNull null
                val tag = release.optString("tag_name")
                val version = AppUpdateRepository.version(tag) ?: return@mapNotNull null
                val assets = release.optJSONArray("assets") ?: return@mapNotNull null
                val asset = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
                    .filter { it.optString("name").endsWith(".apk", ignoreCase = true) }
                    .maxByOrNull { it.optLong("size") }
                    ?: return@mapNotNull null
                val url = asset.optString("browser_download_url")
                val size = asset.optLong("size", -1L)
                if (!url.startsWith("https://github.com/") || size <= 0L || size > MAX_APK_BYTES) {
                    return@mapNotNull null
                }
                version to PiperComponentRelease(
                    component = component,
                    tag = tag,
                    assetName = asset.optString("name"),
                    downloadUrl = url,
                    size = size,
                    publishedAt = release.optString("published_at")
                )
            }.maxByOrNull { it.first }?.second
                ?: throw IOException("GitHub chưa có release APK hợp lệ cho ${component.label}")
        } finally {
            connection.disconnect()
        }
    }

    fun ensureReleaseSupported(release: PiperComponentRelease) {
        val minimum = AppUpdateRepository.version(release.component.minimumReleaseVersion)
        val releaseVersion = AppUpdateRepository.version(release.tag)
        if (minimum != null && (releaseVersion == null || releaseVersion < minimum)) {
            throw IOException("GitHub chưa có bản ${release.component.label} hỗ trợ PiperOS Tool; cần ${release.component.minimumReleaseVersion} trở lên")
        }
    }

    suspend fun download(context: Context, release: PiperComponentRelease, onProgress: (Long, Long) -> Unit = { _, _ -> }): File = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "component-updates").apply { mkdirs() }
        val safeName = "${release.component.packageName}_${release.tag}.apk".replace(Regex("[^A-Za-z0-9._-]"), "_")
        val target = File(directory, safeName)
        val temporary = File(directory, "$safeName.part")
        val connection = (URL(release.downloadUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "PiperOS-Tool-Component-Updater")
            setRequestProperty("Accept", "application/octet-stream")
        }
        try {
            if (connection.responseCode !in 200..299) throw IOException("Không tải được APK ${release.component.label}")
            var copied = 0L
            connection.inputStream.use { input ->
                temporary.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        copied += count
                        if (copied > MAX_APK_BYTES || copied > release.size + 1_048_576L) throw IOException("APK vượt kích thước dự kiến")
                        output.write(buffer, 0, count)
                        onProgress(copied, release.size)
                    }
                }
            }
            if (copied != release.size) throw IOException("APK tải chưa đủ (${copied}/${release.size} byte)")
            if (target.exists()) target.delete()
            if (!temporary.renameTo(target)) throw IOException("Không thể lưu APK đã tải")
            target
        } catch (error: Exception) {
            temporary.delete()
            if (error is CancellationException) throw error
            throw error
        } finally {
            connection.disconnect()
        }
    }

    fun inspectCompatibleApk(context: Context, file: File, component: PiperComponent): PiperComponentInstallInfo {
        if (!file.isFile || file.length() <= 0L || file.length() > MAX_APK_BYTES) throw IOException("Tệp APK không hợp lệ")
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageArchiveInfo(file.absolutePath, android.content.pm.PackageManager.PackageInfoFlags.of(android.content.pm.PackageManager.GET_META_DATA.toLong()))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageArchiveInfo(file.absolutePath, android.content.pm.PackageManager.GET_META_DATA)
        } ?: throw IOException("Không đọc được thông tin APK")
        val pkg = info.packageName ?: throw IOException("APK không khai báo package name")
        if (pkg != component.packageName) throw IOException("APK này không phải ${component.label}")
        val minSdk = info.applicationInfo?.minSdkVersion ?: 1
        if (Build.VERSION.SDK_INT < minSdk) throw IOException("${component.label} cần Android API $minSdk trở lên")
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else legacyVersionCode(info)
        if (code < component.minimumVersionCode) {
            throw IOException("APK ${component.label} quá cũ; cần versionCode ${component.minimumVersionCode} trở lên")
        }
        return PiperComponentInstallInfo(pkg, info.versionName, code, minSdk)
    }

    fun ensureReleaseVersion(release: PiperComponentRelease, apk: PiperComponentInstallInfo) {
        val expected = AppUpdateRepository.version(release.tag) ?: return
        val actual = apk.versionName?.let(AppUpdateRepository::version)
            ?: throw IOException("APK không khai báo phiên bản hợp lệ cho release ${release.tag}")
        if (expected.compareTo(actual) != 0) throw IOException("Phiên bản bên trong APK không khớp release ${release.tag}")
    }

    fun installed(context: Context, component: PiperComponent): PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(component.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION") context.packageManager.getPackageInfo(component.packageName, 0)
        }
    }.getOrNull()

    fun installedVersionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else legacyVersionCode(info)

    fun installedVersionSupported(context: Context, component: PiperComponent): Boolean {
        val installed = installed(context, component) ?: return false
        if (installedVersionCode(installed) < component.minimumVersionCode) return false
        val current = installed.versionName?.let(AppUpdateRepository::version) ?: return false
        val minimum = AppUpdateRepository.version(component.minimumReleaseVersion) ?: return true
        return current >= minimum
    }

    @Suppress("DEPRECATION")
    private fun legacyVersionCode(info: PackageInfo): Long = info.versionCode.toLong()
}
