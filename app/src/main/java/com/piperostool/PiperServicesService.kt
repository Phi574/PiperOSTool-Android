package com.piperostool

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import com.google.firebase.auth.FirebaseAuth
import com.piperos.services.sdk.IPiperServices
import com.piperos.services.sdk.IPiperAdb
import com.piperos.services.sdk.IPiperAuthentication
import com.piperos.services.sdk.IPiperBrowser
import com.piperos.services.sdk.IPiperFakeMapGps
import com.piperos.services.sdk.IPiperFiles
import com.piperos.services.sdk.IPiperMedia
import com.piperos.services.sdk.IPiperOSTool
import com.piperos.services.sdk.IPiperPhoneAssistant
import com.piperos.services.sdk.IPiperQr
import com.piperos.services.sdk.IPiperTwoFactor
import com.piperos.services.sdk.IPiperViewRemote
import com.piperos.services.sdk.PiperServicesSdk

/** Private data/permission bridge. Only the separately signed Services app can call it. */
class PiperServicesService : Service() {
    private val endpoint = object : IPiperServices.Stub() {
        override fun request(operation: String?, payload: Bundle?): Bundle {
            if (!isTrustedServicesCaller()) return failure("Untrusted PiperOS Services caller")
            val requestedOperation = operation.orEmpty()
            if (requestedOperation != PiperServicesSdk.OP_HOST_HEALTH) {
                val sdk = PiperServicesSdk.checkSdkNow(applicationContext, 3_500L)
                if (!sdk.available) return failure(sdk.error ?: "PiperOS SDK is unavailable for this host operation")
            }
            if (requestedOperation == PiperServicesSdk.OP_UPDATE_ENQUEUE && !hasServicesAuthorization(payload, "download")) {
                return failure("Update download was not authorized by PiperOS SDK")
            }
            if (requestedOperation == PiperServicesSdk.OP_UPDATE_CANCEL && !hasServicesAuthorization(payload, "cancel")) {
                return failure("Update cancellation was not authorized by PiperOS SDK")
            }
            return runCatching {
                execute(requestedOperation, payload ?: Bundle()).apply {
                    if (!containsKey("ok")) putBoolean("ok", true)
                }
            }.getOrElse { failure(it.message ?: "PiperOS host operation failed") }
        }

        override fun getPiperOSTool(): IPiperOSTool? =
            if (isTrustedServicesCaller()) piperOSToolApi else null
    }

    private val piperOSToolApi = object : IPiperOSTool.Stub() {
        override fun getApiVersion(): Int = PIPEROS_TOOL_API_VERSION

        override fun getHealth(): Bundle {
            if (!isTrustedFeatureCaller()) return failure("Untrusted PiperOS Tool API caller")
            return Bundle().apply {
                putBoolean("ok", true)
                putInt("api_version", PIPEROS_TOOL_API_VERSION)
                putString("tool_version", BuildConfig.VERSION_NAME)
                putStringArrayList("implemented_features", arrayListOf("phone_assistant", "app_updates"))
                putStringArrayList("contract_features", arrayListOf("authentication", "browser", "qr", "media", "two_factor", "fake_map_gps", "view_remote", "adb", "files"))
            }
        }

        override fun getAuthentication(): IPiperAuthentication = authenticationApi
        override fun getBrowser(): IPiperBrowser = browserApi
        override fun getQr(): IPiperQr = qrApi
        override fun getMedia(): IPiperMedia = mediaApi
        override fun getTwoFactor(): IPiperTwoFactor = twoFactorApi
        override fun getFakeMapGps(): IPiperFakeMapGps = fakeMapGpsApi
        override fun getViewRemote(): IPiperViewRemote = viewRemoteApi
        override fun getAdb(): IPiperAdb = adbApi
        override fun getFiles(): IPiperFiles = filesApi
        override fun getPhoneAssistant(): IPiperPhoneAssistant = phoneAssistantApi
    }

    private val authenticationApi = object : IPiperAuthentication.Stub() {
        override fun invoke(action: String?, arguments: Bundle?) = dispatchFeature("authentication", action.orEmpty(), arguments ?: Bundle())
    }
    private val browserApi = object : IPiperBrowser.Stub() {
        override fun invoke(action: String?, arguments: Bundle?) = dispatchFeature("browser", action.orEmpty(), arguments ?: Bundle())
    }
    private val qrApi = object : IPiperQr.Stub() {
        override fun invoke(action: String?, arguments: Bundle?) = dispatchFeature("qr", action.orEmpty(), arguments ?: Bundle())
    }
    private val mediaApi = object : IPiperMedia.Stub() {
        override fun invoke(action: String?, arguments: Bundle?) = dispatchFeature("media", action.orEmpty(), arguments ?: Bundle())
    }
    private val twoFactorApi = object : IPiperTwoFactor.Stub() {
        override fun invoke(action: String?, arguments: Bundle?) = dispatchFeature("two_factor", action.orEmpty(), arguments ?: Bundle())
    }
    private val fakeMapGpsApi = object : IPiperFakeMapGps.Stub() {
        override fun invoke(action: String?, arguments: Bundle?) = dispatchFeature("fake_map_gps", action.orEmpty(), arguments ?: Bundle())
    }
    private val viewRemoteApi = object : IPiperViewRemote.Stub() {
        override fun invoke(action: String?, arguments: Bundle?) = dispatchFeature("view_remote", action.orEmpty(), arguments ?: Bundle())
    }
    private val adbApi = object : IPiperAdb.Stub() {
        override fun invoke(action: String?, arguments: Bundle?) = dispatchFeature("adb", action.orEmpty(), arguments ?: Bundle())
    }
    private val filesApi = object : IPiperFiles.Stub() {
        override fun invoke(action: String?, arguments: Bundle?) = dispatchFeature("files", action.orEmpty(), arguments ?: Bundle())
    }
    private val phoneAssistantApi = object : IPiperPhoneAssistant.Stub() {
        override fun invoke(action: String?, arguments: Bundle?) = dispatchFeature("phone_assistant", action.orEmpty(), arguments ?: Bundle())
    }

    private fun dispatchFeature(feature: String, action: String, arguments: Bundle): Bundle {
        if (!isTrustedFeatureCaller()) return failure("Untrusted PiperOS Tool API caller")
        if (listOf("tool", "sdk", "services").any { !PiperIntegrity.verifyPackage(applicationContext, it).valid }) {
            return failure("PiperOS application integrity verification failed")
        }
        val sdk = PiperServicesSdk.checkSdkNow(applicationContext, 3_500L)
        if (!sdk.available) return failure(sdk.error ?: "PiperOS SDK is unavailable for this operation")
        val operation = arguments.getString(PiperServicesSdk.KEY_OPERATION).orEmpty()
        val requestId = arguments.getString(PiperServicesSdk.KEY_REQUEST_ID).orEmpty()
        val validRequestId = runCatching { java.util.UUID.fromString(requestId).toString() == requestId }.getOrDefault(false)
        if (!arguments.getBoolean(PiperServicesSdk.KEY_AUTHORIZED) || !validRequestId || operation.isBlank()) {
            return failure("Feature request was not authorized by PiperOS SDK")
        }
        if (action != "authorize" && action != operation) {
            return failure("Authorized operation does not match the requested action")
        }
        if (action == "health") return Bundle().apply {
            putBoolean("ok", true)
            putString("feature", feature)
            putBoolean("implemented", feature == "phone_assistant")
            putString("state", if (feature == "phone_assistant") "ready" else "contract_only")
        }
        if (action == "authorize") return Bundle().apply {
            putBoolean("ok", true)
            putBoolean("authorized", true)
            putString("feature", feature)
            putString("operation", operation)
            putString(PiperServicesSdk.KEY_REQUEST_ID, requestId)
        }
        if (feature == "phone_assistant") {
            val operation = when (action) {
                "status" -> PiperServicesSdk.OP_PHONE_ASSISTANT_STATUS
                "refresh" -> PiperServicesSdk.OP_PHONE_ASSISTANT_REFRESH
                "capture_notification" -> PiperServicesSdk.OP_PHONE_ASSISTANT_CAPTURE_NOTIFICATION
                "remove_notification" -> PiperServicesSdk.OP_PHONE_ASSISTANT_REMOVE_NOTIFICATION
                else -> return failure("Unsupported phone_assistant action")
            }
            return runCatching { execute(operation, arguments).apply { if (!containsKey("ok")) putBoolean("ok", true) } }
                .getOrElse { failure(it.message ?: "Phone Assistant IPC failed") }
        }
        return failure("No implementation is registered for $feature.$action")
    }

    private fun isTrustedFeatureCaller(): Boolean {
        val packages = packageManager.getPackagesForUid(Binder.getCallingUid()).orEmpty()
        return packages.any { caller ->
            if (caller != SERVICES_PACKAGE) return@any false
            val digest = runCatching { SERVICES_ROOT_CERT_SHA256.chunked(2).map { it.toInt(16).toByte() }.toByteArray() }.getOrNull()
                ?: return@any false
            runCatching { packageManager.hasSigningCertificate(caller, digest, PackageManager.CERT_INPUT_SHA256) }.getOrDefault(false)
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

    private fun hasServicesAuthorization(payload: Bundle?, operation: String): Boolean {
        val request = payload ?: return false
        val requestId = request.getString(PiperServicesSdk.KEY_REQUEST_ID).orEmpty()
        val validRequestId = runCatching { java.util.UUID.fromString(requestId).toString() == requestId }.getOrDefault(false)
        return request.getBoolean(PiperServicesSdk.KEY_AUTHORIZED) &&
            request.getString(PiperServicesSdk.KEY_OPERATION) == operation && validRequestId
    }

    private fun execute(operation: String, payload: Bundle): Bundle = when (operation) {
        PiperServicesSdk.OP_HOST_HEALTH -> Bundle().apply {
            putBoolean("ok", true)
            putString("tool_version", BuildConfig.VERSION_NAME)
            putLong("latency_ms", 0L)
            putString("sdk_client_version", PiperServicesSdk.SDK_VERSION)
            putInt("tool_api_version", PIPEROS_TOOL_API_VERSION)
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
        PiperServicesSdk.OP_PHONE_ASSISTANT_CAPTURE_NOTIFICATION -> Bundle().apply {
            val key = payload.getString("notification_key").orEmpty().take(256)
            val packageName = payload.getString("package_name").orEmpty().take(255)
            require(key.isNotBlank() && packageName.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+"))) {
                "Invalid notification event"
            }
            PhoneAssistantStore.recordNotificationPayload(
                applicationContext,
                key,
                packageName,
                payload.getString("title").orEmpty().take(512),
                payload.getString("text").orEmpty().take(1_024),
                payload.getString("category").orEmpty().take(64),
                payload.getLong("posted_at", System.currentTimeMillis()),
                payload.getString("fingerprint").orEmpty().take(64)
            )
            putBoolean("recorded", true)
        }
        PiperServicesSdk.OP_PHONE_ASSISTANT_REMOVE_NOTIFICATION -> Bundle().apply {
            val key = payload.getString("notification_key").orEmpty().take(256)
            if (key.isNotBlank()) PhoneAssistantStore.removeNotification(applicationContext, key)
            putBoolean("removed", key.isNotBlank())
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
        const val SERVICE_VERSION = "1.0.5.PRE"
        const val ACTION_BIND_HOST = "com.piper.os.tool.action.BIND_PIPEROS_HOST"
        const val PIPEROS_TOOL_API_VERSION = 2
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
