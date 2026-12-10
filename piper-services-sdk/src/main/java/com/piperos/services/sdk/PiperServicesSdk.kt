package com.piperos.services.sdk

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Client SDK for the separately installed PiperOS Services companion. */
object PiperServicesSdk {
    const val SDK_VERSION = "1.0.3"
    const val SERVICE_API_VERSION = 2
    const val SERVICES_PACKAGE = "com.piperostool.services"
    const val SDK_RUNTIME_PACKAGE = "com.piperostool.sdk"
    const val ACTION_BIND = "com.piper.os.services.action.BIND"
    const val ACTION_BIND_SDK = "com.piper.os.sdk.action.BIND_RUNTIME"

    const val OP_HEALTH = "health"
    const val OP_HOST_HEALTH = "host_health"
    const val OP_PHONE_ASSISTANT_STATUS = "phone_assistant_status"
    const val OP_PHONE_ASSISTANT_REFRESH = "phone_assistant_refresh"
    const val OP_UPDATE_ENQUEUE = "update_enqueue"
    const val OP_UPDATE_CANCEL = "update_cancel"
    private const val OP_FEATURE_INVOKE = "__feature_invoke"

    enum class Feature(val key: String) {
        AUTHENTICATION("authentication"), BROWSER("browser"), QR("qr"), MEDIA("media"),
        TWO_FACTOR("two_factor"), FAKE_MAP_GPS("fake_map_gps"), VIEW_REMOTE("view_remote"),
        ADB("adb"), FILES("files"), PHONE_ASSISTANT("phone_assistant")
    }

    data class Response(val ok: Boolean, val values: Bundle, val error: String? = null)
    data class Health(
        val available: Boolean,
        val apiVersion: Int,
        val serviceVersion: String? = null,
        val error: String? = null,
        val latencyMs: Long? = null
    )
    data class SdkHealth(val available: Boolean, val version: String? = null, val apiVersion: Int = 0, val error: String? = null, val latencyMs: Long? = null)

    private const val REQUEST_TIMEOUT_MS = 5_000L
    // SHA-256 of the PiperOS Services v1.0.0.PRE root signing certificate.
    private const val SERVICES_ROOT_CERT_SHA256 = "7524F93E859F83B87F68C1E42A25B5D8B9EAE81F130E28728A0DB658D756E473"
    private val callbacks = Executors.newCachedThreadPool()

    /** Bind, verify the Services signing lineage, and execute one request off the UI thread. */
    fun request(
        context: Context,
        operation: String,
        payload: Bundle = Bundle(),
        callback: (Response) -> Unit
    ) {
        val appContext = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        val completed = AtomicBoolean(false)
        val bound = AtomicBoolean(false)
        lateinit var connection: ServiceConnection

        fun finish(response: Response) {
            if (!completed.compareAndSet(false, true)) return
            main.removeCallbacksAndMessages(connection)
            if (bound.compareAndSet(true, false)) runCatching { appContext.unbindService(connection) }
            main.post { callback(response) }
        }

        connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                callbacks.execute {
                    val response = try {
                        if (!isTrustedServicesPackage(appContext)) {
                            Response(false, Bundle(), "PiperOS Services is missing or its signing identity does not match")
                        } else {
                            val remote = IPiperServices.Stub.asInterface(binder)
                                ?: throw RemoteException("PiperOS Services returned an invalid Binder")
                            val result = when (operation) {
                                OP_PHONE_ASSISTANT_STATUS -> invokeRootFeature(remote, Feature.PHONE_ASSISTANT, "status", payload)
                                OP_PHONE_ASSISTANT_REFRESH -> invokeRootFeature(remote, Feature.PHONE_ASSISTANT, "refresh", payload)
                                OP_FEATURE_INVOKE -> {
                                    val feature = Feature.values().firstOrNull { it.key == payload.getString(KEY_FEATURE) }
                                        ?: throw IllegalArgumentException("Unknown PiperOS feature")
                                    invokeRootFeature(remote, feature, payload.getString(KEY_ACTION).orEmpty(), payload.getBundle(KEY_ARGUMENTS) ?: Bundle())
                                }
                                else -> remote.request(operation, Bundle(payload))
                            }
                            Response(
                                ok = result.getBoolean("ok"),
                                values = result,
                                error = result.getString("error")
                            )
                        }
                    } catch (error: Exception) {
                        Response(false, Bundle(), error.message ?: "PiperOS Services request failed")
                    }
                    finish(response)
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                finish(Response(false, Bundle(), "PiperOS Services disconnected"))
            }

            override fun onBindingDied(name: ComponentName?) {
                finish(Response(false, Bundle(), "PiperOS Services binding died"))
            }

            override fun onNullBinding(name: ComponentName?) {
                finish(Response(false, Bundle(), "PiperOS Services returned no endpoint"))
            }
        }

        val timeout = Runnable {
            finish(Response(false, Bundle(), "PiperOS Services request timed out"))
        }
        val intent = Intent(ACTION_BIND).setComponent(
            ComponentName(SERVICES_PACKAGE, SERVICES_SERVICE_CLASS)
        )
        fun bind(attempt: Int) {
            if (completed.get()) return
            val result = runCatching {
                appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            }
            if (result.getOrDefault(false)) {
                bound.set(true)
                main.postAtTime(timeout, connection, android.os.SystemClock.uptimeMillis() + REQUEST_TIMEOUT_MS)
            } else if (result.exceptionOrNull() != null) {
                val error = result.exceptionOrNull()!!
                finish(Response(false, Bundle(), "PiperOS Services bind failed: ${error.javaClass.simpleName}: ${error.message ?: "no detail"}"))
            } else if (attempt == 0) {
                main.postAtTime({ bind(1) }, connection, android.os.SystemClock.uptimeMillis() + BIND_RETRY_DELAY_MS)
            } else {
                finish(Response(false, Bundle(), "PiperOS Services bindService returned false for $SERVICES_SERVICE_CLASS"))
            }
        }
        main.post { bind(0) }
    }

    /** Invoke a feature-scoped AIDL endpoint through the authenticated Services broker. */
    fun invokeFeature(
        context: Context,
        feature: Feature,
        action: String,
        arguments: Bundle = Bundle(),
        callback: (Response) -> Unit
    ) {
        val payload = Bundle().apply {
            putString(KEY_FEATURE, feature.key)
            putString(KEY_ACTION, action)
            putBundle(KEY_ARGUMENTS, Bundle(arguments))
        }
        request(context, OP_FEATURE_INVOKE, payload, callback)
    }

    private fun invokeRootFeature(remote: IPiperServices, feature: Feature, action: String, arguments: Bundle): Bundle {
        val root = remote.getPiperOSTool() ?: throw RemoteException("PiperOS Tool feature Binder is unavailable")
        val apiVersion = root.apiVersion
        if (apiVersion < PIPEROS_TOOL_API_VERSION) {
            throw RemoteException("PiperOS Tool AIDL API $PIPEROS_TOOL_API_VERSION or newer is required")
        }
        val invoke: (String, Bundle) -> Bundle = when (feature) {
            Feature.AUTHENTICATION -> { a, b -> root.authentication.invoke(a, b) }
            Feature.BROWSER -> { a, b -> root.browser.invoke(a, b) }
            Feature.QR -> { a, b -> root.qr.invoke(a, b) }
            Feature.MEDIA -> { a, b -> root.media.invoke(a, b) }
            Feature.TWO_FACTOR -> { a, b -> root.twoFactor.invoke(a, b) }
            Feature.FAKE_MAP_GPS -> { a, b -> root.fakeMapGps.invoke(a, b) }
            Feature.VIEW_REMOTE -> { a, b -> root.viewRemote.invoke(a, b) }
            Feature.ADB -> { a, b -> root.adb.invoke(a, b) }
            Feature.FILES -> { a, b -> root.files.invoke(a, b) }
            Feature.PHONE_ASSISTANT -> { a, b -> root.phoneAssistant.invoke(a, b) }
        }
        return invoke(action, Bundle(arguments))
    }

    /** Synchronous health probe. Call from a worker thread. */
    fun checkNow(context: Context, timeoutMs: Long = REQUEST_TIMEOUT_MS): Health {
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val latch = CountDownLatch(1)
        var health = Health(false, 0, error = "PiperOS Services check timed out")
        request(context, OP_HEALTH) { response ->
            health = if (!response.ok) {
                Health(false, 0, error = response.error ?: "PiperOS Services check failed", latencyMs = android.os.SystemClock.elapsedRealtime() - startedAt)
            } else {
                val api = response.values.getInt("service_api_version", 0)
                val serviceVersion = response.values.getString("service_version")
                val compatible = api == SERVICE_API_VERSION && isVersionAtLeast(serviceVersion, "1.0.3")
                Health(
                    available = compatible,
                    apiVersion = api,
                    serviceVersion = serviceVersion,
                    error = if (compatible) null else "PiperOS Services 1.0.3 or newer is required",
                    latencyMs = android.os.SystemClock.elapsedRealtime() - startedAt
                )
            }
            latch.countDown()
        }
        if (!latch.await(timeoutMs.coerceIn(250L, REQUEST_TIMEOUT_MS + 1_000L), TimeUnit.MILLISECONDS)) {
            return Health(false, 0, error = "PiperOS Services check timed out", latencyMs = android.os.SystemClock.elapsedRealtime() - startedAt)
        }
        return health
    }

    /** Verify and ping the separately installed SDK runtime APK. Call from a worker thread. */
    fun checkSdkNow(context: Context, timeoutMs: Long = REQUEST_TIMEOUT_MS): SdkHealth {
        val startedAt = android.os.SystemClock.elapsedRealtime()
        if (!isTrustedSdkPackage(context)) {
            return SdkHealth(false, error = "PiperOS SDK is missing or its signing identity does not match", latencyMs = android.os.SystemClock.elapsedRealtime() - startedAt)
        }
        val latch = CountDownLatch(1)
        val completed = AtomicBoolean(false)
        var result = SdkHealth(false, error = "PiperOS SDK runtime check timed out")
        val appContext = context.applicationContext
        val bound = AtomicBoolean(false)
        val main = Handler(Looper.getMainLooper())
        lateinit var connection: ServiceConnection
        fun finish(value: SdkHealth) {
            if (!completed.compareAndSet(false, true)) return
            result = value.copy(latencyMs = android.os.SystemClock.elapsedRealtime() - startedAt)
            main.removeCallbacksAndMessages(connection)
            if (bound.compareAndSet(true, false)) runCatching { appContext.unbindService(connection) }
            latch.countDown()
        }
        connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                callbacks.execute {
                    val check = runCatching {
                        val runtime = IPiperSdkRuntime.Stub.asInterface(binder)
                            ?: throw RemoteException("PiperOS SDK returned an invalid Binder")
                        val response = runtime.health()
                        val api = response.getInt("sdk_api_version", 0)
                        val version = response.getString("sdk_version")
                        val available = response.getBoolean("ok") && api == SDK_API_VERSION && isVersionAtLeast(version, SDK_VERSION)
                        SdkHealth(available, version, api,
                            if (available) null else response.getString("error") ?: "PiperOS SDK 1.0.3 or newer is required")
                    }.getOrElse { SdkHealth(false, error = it.message ?: "PiperOS SDK runtime check failed") }
                    finish(check)
                }
            }
            override fun onServiceDisconnected(name: ComponentName?) = finish(SdkHealth(false, error = "PiperOS SDK disconnected"))
            override fun onBindingDied(name: ComponentName?) = finish(SdkHealth(false, error = "PiperOS SDK binding died"))
            override fun onNullBinding(name: ComponentName?) = finish(SdkHealth(false, error = "PiperOS SDK returned no endpoint"))
        }
        val maxWaitMs = timeoutMs.coerceIn(250L, REQUEST_TIMEOUT_MS + 1_000L)
        val intent = Intent(ACTION_BIND_SDK).setComponent(
            ComponentName(SDK_RUNTIME_PACKAGE, SDK_RUNTIME_SERVICE_CLASS)
        )
        var bindError: String? = null
        var didBind = false
        for (attempt in 0..1) {
            val bindResult = runCatching {
                appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            }
            if (bindResult.getOrDefault(false)) {
                didBind = true
                break
            }
            bindError = bindResult.exceptionOrNull()?.let {
                "PiperOS SDK bind failed: ${it.javaClass.simpleName}: ${it.message ?: "no detail"}"
            } ?: "PiperOS SDK bindService returned false for $SDK_RUNTIME_SERVICE_CLASS"
            if (attempt == 0) Thread.sleep(BIND_RETRY_DELAY_MS)
        }
        if (!didBind) return SdkHealth(false, error = bindError, latencyMs = android.os.SystemClock.elapsedRealtime() - startedAt)
        bound.set(true)
        main.postAtTime({
            finish(SdkHealth(false, error = "PiperOS SDK runtime check timed out"))
        }, connection, android.os.SystemClock.uptimeMillis() + maxWaitMs)
        if (!latch.await(maxWaitMs + 250L, TimeUnit.MILLISECONDS)) {
            if (completed.compareAndSet(false, true)) main.removeCallbacksAndMessages(connection)
            if (bound.compareAndSet(true, false)) runCatching { appContext.unbindService(connection) }
            return SdkHealth(false, error = "PiperOS SDK runtime check timed out", latencyMs = android.os.SystemClock.elapsedRealtime() - startedAt)
        }
        return result
    }

    fun refreshPhoneAssistant(context: Context, callback: (Response) -> Unit = {}) =
        invokeFeature(context, Feature.PHONE_ASSISTANT, "refresh", callback = callback)

    fun enqueueUpdate(context: Context, metadata: Bundle, callback: (Response) -> Unit = {}) =
        request(context, OP_UPDATE_ENQUEUE, metadata, callback)

    fun cancelUpdate(context: Context, metadata: Bundle, callback: (Response) -> Unit = {}) =
        request(context, OP_UPDATE_CANCEL, metadata, callback)

    private fun isVersionAtLeast(actual: String?, minimum: String): Boolean {
        val actualParts = Regex("\\d+").findAll(actual.orEmpty()).take(3).mapNotNull { it.value.toIntOrNull() }.toList()
        val minimumParts = Regex("\\d+").findAll(minimum).take(3).mapNotNull { it.value.toIntOrNull() }.toList()
        if (actualParts.size < 3 || minimumParts.size < 3) return false
        for (index in 0..2) {
            if (actualParts[index] != minimumParts[index]) return actualParts[index] > minimumParts[index]
        }
        return true
    }

    private fun isTrustedServicesPackage(context: Context): Boolean {
        val pin = SERVICES_ROOT_CERT_SHA256
        if (pin.length != 64) return false
        val digest = runCatching { pin.chunked(2).map { it.toInt(16).toByte() }.toByteArray() }.getOrNull() ?: return false
        return runCatching {
            context.packageManager.hasSigningCertificate(
                SERVICES_PACKAGE,
                digest,
                PackageManager.CERT_INPUT_SHA256
            )
        }.getOrDefault(false)
    }

    fun isSdkRuntimeInstalled(context: Context): Boolean = isTrustedSdkPackage(context)

    fun isServicesPackageInstalled(context: Context): Boolean = runCatching {
        val digest = SERVICES_ROOT_CERT_SHA256.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        context.packageManager.hasSigningCertificate(SERVICES_PACKAGE, digest, PackageManager.CERT_INPUT_SHA256)
    }.getOrDefault(false)

    private fun isTrustedSdkPackage(context: Context): Boolean {
        val pin = SDK_ROOT_CERT_SHA256
        if (pin.length != 64) return false
        val digest = runCatching { pin.chunked(2).map { it.toInt(16).toByte() }.toByteArray() }.getOrNull() ?: return false
        return runCatching { context.packageManager.hasSigningCertificate(SDK_RUNTIME_PACKAGE, digest, PackageManager.CERT_INPUT_SHA256) }.getOrDefault(false)
    }

    private const val SDK_API_VERSION = 1
    private const val PIPEROS_TOOL_API_VERSION = 2
    private const val KEY_FEATURE = "_feature"
    private const val KEY_ACTION = "_action"
    private const val KEY_ARGUMENTS = "_arguments"
    private const val SERVICES_SERVICE_CLASS = "com.piperostool.services.PiperOSServicesService"
    private const val SDK_RUNTIME_SERVICE_CLASS = "com.piperostool.sdkdemo.PiperSdkRuntimeService"
    private const val BIND_RETRY_DELAY_MS = 250L
    private const val SDK_ROOT_CERT_SHA256 = "3D2A1FDB37E6A8207D411529556928948B68A767D3D7119FF1E03BAA4916B3C4"

}
