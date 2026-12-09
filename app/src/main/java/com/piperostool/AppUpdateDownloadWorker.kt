package com.piperostool

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

internal object AppUpdateDownload {
    const val WORK_NAME_PREFIX = "piperos_update_download"
    const val OBSERVATION_TAG = "piperos_update_downloads"
    const val KEY_TAG = "release_tag"
    const val KEY_BYTES = "download_bytes"
    const val KEY_TOTAL = "download_total"
    const val KEY_PERCENT = "download_percent"
    const val KEY_APK_PATH = "download_apk_path"
    const val KEY_ERROR = "download_error"
    const val KEY_ALLOW_SAME_VERSION = "allow_same_version_install"
    const val TAG_PREFIX = "piperos_release_"
    const val ASSET_TAG_PREFIX = "piperos_asset_"
    private const val CHANNEL_ID = "piperos_update_download"

    fun workName(release: AppRelease): String {
        val safeTag = release.tag.replace(Regex("[^A-Za-z0-9._-]"), "_").take(48)
        return "$WORK_NAME_PREFIX:$safeTag:${assetIdentity(release)}"
    }

    fun assetIdentity(release: AppRelease): String = release.assetDigest?.removePrefix("sha256:")
        ?.takeIf { it.matches(Regex("[0-9a-fA-F]{64}")) }
        ?: release.assetSize.takeIf { it > 0 }?.toString()
        ?: release.assetUrl?.hashCode()?.toUInt()?.toString(16)
        ?: "unknown"

    fun notificationId(release: AppRelease): Int =
        10_000 + (workName(release).hashCode() and 0x7fffffff) % 1_000_000

    fun enqueue(context: Context, release: AppRelease, onResult: (Boolean, String?) -> Unit = { _, _ -> }) {
        val appContext = context.applicationContext
        com.piperos.services.sdk.PiperServicesSdk.enqueueUpdate(appContext, release.toServicesBundle()) { response ->
            onResult(response.ok, response.error)
        }
    }

    internal fun enqueueFromServices(context: Context, release: AppRelease) {
        val input = Data.Builder()
            .putString(KEY_TAG, release.tag)
            .putString("title", release.title)
            .putString("description", release.description)
            .putString("published", release.published)
            .putString("asset_url", release.assetUrl)
            .putLong("asset_size", release.assetSize)
            .putString("asset_digest", release.assetDigest)
            .putString("v4_signature_url", release.v4SignatureUrl)
            .putLong("v4_signature_size", release.v4SignatureSize)
            .putString("v4_signature_digest", release.v4SignatureDigest)
            .putBoolean(KEY_ALLOW_SAME_VERSION, release.allowSameVersionInstall)
            .build()
        val request = OneTimeWorkRequestBuilder<AppUpdateDownloadWorker>()
            .setInputData(input)
            .addTag(OBSERVATION_TAG)
            .addTag(TAG_PREFIX + release.tag)
            .addTag(ASSET_TAG_PREFIX + assetIdentity(release))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName(release), ExistingWorkPolicy.KEEP, request)
    }

    fun cancel(context: Context, release: AppRelease) {
        val appContext = context.applicationContext
        com.piperos.services.sdk.PiperServicesSdk.cancelUpdate(appContext, release.toServicesBundle()) { response ->
            if (!response.ok) cancelFromServices(appContext, release)
        }
    }

    internal fun cancelFromServices(context: Context, release: AppRelease) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(release))
    }

    private fun AppRelease.toServicesBundle() = Bundle().apply {
        putString("release_tag", tag)
        putString("title", title)
        putString("description", description)
        putString("published", published)
        putString("asset_url", assetUrl)
        putLong("asset_size", assetSize)
        putString("asset_digest", assetDigest)
        putBoolean(KEY_ALLOW_SAME_VERSION, allowSameVersionInstall)
        putString("v4_signature_url", v4SignatureUrl)
        putLong("v4_signature_size", v4SignatureSize)
        putString("v4_signature_digest", v4SignatureDigest)
    }

    internal fun downloadNotification(context: Context, release: AppRelease, percent: Int, completed: Boolean): android.app.Notification {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.update_download_notification_channel),
                NotificationManager.IMPORTANCE_LOW
            ))
        }
        val intent = Intent(context, AppUpdateActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId(release),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_update_notification)
            .setContentTitle(if (completed) context.getString(R.string.update_download_ready_title, release.tag)
                else context.getString(R.string.update_download_running_title, release.tag))
            .setContentText(if (completed) context.getString(R.string.update_download_ready_text)
                else context.getString(R.string.update_download_running_text, percent))
            .setProgress(100, percent.coerceIn(0, 100), !completed)
            .setContentIntent(pendingIntent)
            .setOnlyAlertOnce(true)
            .setAutoCancel(completed)
            .setOngoing(!completed)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .build()
    }
}

internal class AppUpdateDownloadWorker(
    context: Context,
    parameters: WorkerParameters
) : CoroutineWorker(context, parameters) {
    private companion object {
        const val MAX_AUTOMATIC_RETRIES = 2
    }

    override suspend fun doWork(): Result {
        if (!com.piperos.services.sdk.PiperServicesSdk.checkNow(applicationContext).available) {
            return Result.failure(
                Data.Builder().putString(AppUpdateDownload.KEY_ERROR, "PiperOS SDK + Services chưa sẵn sàng").build()
            )
        }
        val tag = inputData.getString(AppUpdateDownload.KEY_TAG)
            ?: return Result.failure(Data.Builder().putString(AppUpdateDownload.KEY_ERROR, "Thiếu mã phiên bản").build())
        val release = AppRelease(
            tag = tag,
            title = inputData.getString("title") ?: tag,
            description = inputData.getString("description").orEmpty(),
            published = inputData.getString("published").orEmpty(),
            assetUrl = inputData.getString("asset_url"),
            assetSize = inputData.getLong("asset_size", 0L),
            assetDigest = inputData.getString("asset_digest"),
            allowSameVersionInstall = inputData.getBoolean(AppUpdateDownload.KEY_ALLOW_SAME_VERSION, false),
            v4SignatureUrl = inputData.getString("v4_signature_url"),
            v4SignatureSize = inputData.getLong("v4_signature_size", 0L),
            v4SignatureDigest = inputData.getString("v4_signature_digest")
        )
        return try {
            publishDownloadState(release, 0)
            val file = try {
                AppUpdateRepository.download(applicationContext, release) { bytes, total ->
                    val percent = if (total > 0) ((bytes * 100) / total).toInt().coerceIn(0, 100) else 0
                    setProgress(Data.Builder()
                        .putString(AppUpdateDownload.KEY_TAG, tag)
                        .putLong(AppUpdateDownload.KEY_BYTES, bytes)
                        .putLong(AppUpdateDownload.KEY_TOTAL, total)
                        .putInt(AppUpdateDownload.KEY_PERCENT, percent)
                        .build())
                    publishDownloadState(release, percent)
                }
            } catch (error: IOException) {
                return if (runAttemptCount < MAX_AUTOMATIC_RETRIES) {
                    Result.retry()
                } else {
                    Result.failure(Data.Builder()
                        .putString(AppUpdateDownload.KEY_TAG, tag)
                        .putString(AppUpdateDownload.KEY_ERROR, error.message ?: "Không thể tải APK sau nhiều lần thử")
                        .build())
                }
            }
            withContext(Dispatchers.IO) {
                AppUpdateRepository.verifyDownloadedApk(applicationContext, release, file)
            }
            publishDownloadState(release, 100, completed = true)
            Result.success(Data.Builder()
                .putString(AppUpdateDownload.KEY_TAG, tag)
                .putString(AppUpdateDownload.KEY_APK_PATH, file.absolutePath)
                .putBoolean(AppUpdateDownload.KEY_ALLOW_SAME_VERSION, release.allowSameVersionInstall)
                .build())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(Data.Builder()
                .putString(AppUpdateDownload.KEY_TAG, tag)
                .putString(AppUpdateDownload.KEY_ERROR, error.message ?: "Không thể xác minh APK")
                .build())
        }
    }

    private suspend fun publishDownloadState(release: AppRelease, percent: Int, completed: Boolean = false) {
        val notification = AppUpdateDownload.downloadNotification(applicationContext, release, percent, completed)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            // Android 15+ may reject dataSync FGS for apps targeting future SDKs.
            // Keep this user-requested transfer as ordinary persistent WorkManager work there.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    applicationContext,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) return
            androidx.core.app.NotificationManagerCompat.from(applicationContext)
                .notify(AppUpdateDownload.notificationId(release), notification)
        } else {
            setForeground(ForegroundInfo(
                AppUpdateDownload.notificationId(release),
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            ))
        }
    }
}
