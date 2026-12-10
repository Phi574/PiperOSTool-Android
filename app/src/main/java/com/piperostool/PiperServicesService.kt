package com.piperostool

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import com.google.firebase.auth.FirebaseAuth
import com.piperos.services.sdk.IPiperServices
import com.piperos.services.sdk.PiperServicesSdk

/** Private data/permission bridge. Only the separately signed Services app can call it. */
class PiperServicesService : Service() {
    private val endpoint = object : IPiperServices.Stub() {
        override fun request(operation: String?, payload: Bundle?): Bundle {
            if (!isTrustedServicesCaller()) return failure("Untrusted PiperOS Services caller")
            return runCatching {
                execute(operation.orEmpty(), payload ?: Bundle())
                    .apply { putBoolean("ok", true) }
            }.getOrElse { failure(it.message ?: "PiperOS host operation failed") }
        }
    }

    override fun onBind(intent: Intent?): IBinder? =
        if (intent?.action == ACTION_BIND_HOST) endpoint else null

    private fun isTrustedServicesCaller(): Boolean {
        val callerPackages = packageManager.getPackagesForUid(Binder.getCallingUid()).orEmpty()
        if (SERVICES_PACKAGE !in callerPackages) return false
        val pin = SERVICES_ROOT_CERT_SHA256
        if (pin.length != 64) return false
        val digest = runCatching { pin.chunked(2).map { it.toInt(16).toByte() }.toByteArray() }.getOrNull() ?: return false
        return runCatching {
            packageManager.hasSigningCertificate(SERVICES_PACKAGE, digest, PackageManager.CERT_INPUT_SHA256)
        }.getOrDefault(false)
    }

    private fun execute(operation: String, payload: Bundle): Bundle = when (operation) {
        PiperServicesSdk.OP_HOST_HEALTH -> Bundle().apply {
            putBoolean("ok", true)
            putString("tool_version", BuildConfig.VERSION_NAME)
            putLong("latency_ms", 0L)
            putString("sdk_client_version", PiperServicesSdk.SDK_VERSION)
        }
        PiperServicesSdk.OP_PHONE_ASSISTANT_STATUS -> Bundle().apply {
            val signedIn = FirebaseAuth.getInstance().currentUser != null
            val enabled = PhoneAssistantStore.enabled(applicationContext)
            val listenerAllowed = PhoneAssistantStore.notificationListenerAllowed(applicationContext)
            val notificationsAllowed = PhoneAssistantStore.notificationsAllowedForThisApp(applicationContext)
            val missingPermissions = PhoneAssistantStore.missingRuntimePermissions(applicationContext).size
            putBoolean("signed_in", signedIn)
            putBoolean("enabled", enabled)
            putBoolean("notification_listener_allowed", listenerAllowed)
            putBoolean("notifications_allowed", notificationsAllowed)
            putInt("missing_runtime_permissions", missingPermissions)
            putBoolean("ready", signedIn && enabled && listenerAllowed && notificationsAllowed && missingPermissions == 0)
            putString("sdk_version", PiperServicesSdk.SDK_VERSION)
            putString("service_version", SERVICE_VERSION)
        }
        PiperServicesSdk.OP_PHONE_ASSISTANT_REFRESH -> Bundle().apply {
            PhoneAssistantReminderScheduler.reconcileFromServices(applicationContext)
            putBoolean("enabled", PhoneAssistantStore.enabled(applicationContext))
        }
        PiperServicesSdk.OP_UPDATE_ENQUEUE -> Bundle().apply {
            AppUpdateDownload.enqueueFromServices(applicationContext, payload.toAppRelease())
            putBoolean("queued", true)
            putString("release_tag", payload.getString(KEY_TAG).orEmpty())
        }
        PiperServicesSdk.OP_UPDATE_CANCEL -> Bundle().apply {
            AppUpdateDownload.cancelFromServices(applicationContext, payload.toAppRelease())
            putBoolean("cancelled", true)
            putString("release_tag", payload.getString(KEY_TAG).orEmpty())
        }
        else -> throw IllegalArgumentException("Unsupported PiperOS host operation")
    }

    private fun Bundle.toAppRelease(): AppRelease {
        val tag = getString(KEY_TAG).orEmpty().trim()
        val url = getString(KEY_ASSET_URL)?.trim()
        require(tag.matches(Regex("v?\\d+\\.\\d+\\.\\d+(?:[._-][A-Za-z0-9._-]+)?"))) { "Invalid release tag" }
        require(!url.isNullOrBlank() && url.startsWith("https://")) { "Invalid release asset URL" }
        return AppRelease(
            tag = tag,
            title = getString(KEY_TITLE).orEmpty(),
            description = getString(KEY_DESCRIPTION).orEmpty(),
            published = getString(KEY_PUBLISHED).orEmpty(),
            assetUrl = url,
            assetSize = getLong(KEY_ASSET_SIZE).coerceAtLeast(0L),
            assetDigest = getString(KEY_ASSET_DIGEST),
            allowSameVersionInstall = getBoolean(KEY_ALLOW_SAME_VERSION),
            v4SignatureUrl = getString(KEY_V4_URL),
            v4SignatureSize = getLong(KEY_V4_SIZE).coerceAtLeast(0L),
            v4SignatureDigest = getString(KEY_V4_DIGEST)
        )
    }

    private fun failure(message: String) = Bundle().apply {
        putBoolean("ok", false)
        putString("error", message)
    }

    companion object {
        const val SERVICE_VERSION = "1.0.2"
        const val ACTION_BIND_HOST = "com.piper.os.tool.action.BIND_PIPEROS_HOST"
        const val SERVICES_PACKAGE = "com.piperostool.services"
        // SHA-256 of the separately managed Services app root signing certificate.
        private const val SERVICES_ROOT_CERT_SHA256 = "7524F93E859F83B87F68C1E42A25B5D8B9EAE81F130E28728A0DB658D756E473"
        private const val KEY_TAG = "release_tag"
        private const val KEY_TITLE = "title"
        private const val KEY_DESCRIPTION = "description"
        private const val KEY_PUBLISHED = "published"
        private const val KEY_ASSET_URL = "asset_url"
        private const val KEY_ASSET_SIZE = "asset_size"
        private const val KEY_ASSET_DIGEST = "asset_digest"
        private const val KEY_ALLOW_SAME_VERSION = "allow_same_version_install"
        private const val KEY_V4_URL = "v4_signature_url"
        private const val KEY_V4_SIZE = "v4_signature_size"
        private const val KEY_V4_DIGEST = "v4_signature_digest"
    }
}
