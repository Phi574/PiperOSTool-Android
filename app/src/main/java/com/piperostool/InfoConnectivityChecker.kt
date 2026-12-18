package com.piperostool

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.piperos.services.sdk.PiperServicesSdk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal enum class InfoHealthState {
    CHECKING,
    WAITING,
    HEALTHY,
    SLOW,
    WARNING,
    UNAVAILABLE
}

internal data class InfoHealthItem(
    val id: String,
    val title: String,
    val detail: String,
    val state: InfoHealthState,
    val latencyMs: Long? = null
)

/** Read-only, on-demand connectivity and Google Play services checks for the Info page. */
internal object InfoConnectivityChecker {
    private const val GREEN_LATENCY_MS = 1_200L
    private const val REQUEST_TIMEOUT_MS = 4_000
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private data class Listener(
        val update: (InfoHealthItem, List<InfoHealthItem>) -> Unit,
        val complete: (List<InfoHealthItem>) -> Unit
    )
    private val listeners = mutableListOf<Listener>()
    private var running = false
    private var cached: List<InfoHealthItem>? = null
    private var current: List<InfoHealthItem> = emptyList()
    var checkedAt: Long = 0L
        private set

    /** Shared by Home and Info. Only an explicit refresh starts another session check. */
    fun check(
        context: Context,
        force: Boolean = false,
        onUpdate: (InfoHealthItem, List<InfoHealthItem>) -> Unit,
        onComplete: (List<InfoHealthItem>) -> Unit
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { check(context.applicationContext, force, onUpdate, onComplete) }
            return
        }
        if (running) {
            listeners.add(Listener(onUpdate, onComplete))
            current.lastOrNull()?.let { onUpdate(it, current) }
            return
        }
        val previous = cached
        if (!force && previous != null) {
            onComplete(previous)
            return
        }
        running = true
        current = emptyList()
        listeners.add(Listener(onUpdate, onComplete))
        runCheck(context.applicationContext,
            onUpdate = { item, items ->
                current = items
                listeners.toList().forEach { it.update(item, items) }
            },
            onComplete = { items ->
                cached = items
                current = items
                checkedAt = System.currentTimeMillis()
                running = false
                val waiting = listeners.toList()
                listeners.clear()
                waiting.forEach { it.complete(items) }
            }
        )
    }

    private fun runCheck(
        context: Context,
        onUpdate: (InfoHealthItem, List<InfoHealthItem>) -> Unit,
        onComplete: (List<InfoHealthItem>) -> Unit
    ) {
        val appContext = context.applicationContext
        executor.execute {
            // A check first publishes a temporary CHECKING row and then its final row.
            // Keep one current item per check ID so the final state replaces the
            // temporary row instead of leaving both visible in Info.
            val results = linkedMapOf<String, InfoHealthItem>()
            fun publish(item: InfoHealthItem) {
                results[item.id] = item
                val snapshot = results.values.toList()
                mainHandler.post { onUpdate(item, snapshot) }
            }
            fun runCheck(id: String, titleId: Int, check: () -> InfoHealthItem) {
                publish(InfoHealthItem(
                    id,
                    appContext.getString(titleId),
                    appContext.getString(R.string.info_health_checking_item),
                    InfoHealthState.CHECKING
                ))
                val result = runCatching(check).getOrElse {
                    unavailable(id, appContext.getString(titleId), appContext.getString(R.string.info_health_cannot_check))
                }
                publish(result)
            }

            runCheck("internet", R.string.info_health_internet_title) { checkInternetBlocking(appContext) }
            runCheck("github", R.string.info_health_github_title) {
                if (results["internet"]?.state == InfoHealthState.UNAVAILABLE) {
                    unavailable("github", appContext.getString(R.string.info_health_github_title), appContext.getString(R.string.info_health_no_internet))
                } else checkGitHubBlocking(appContext)
            }
            runCheck("firebase", R.string.info_health_firebase_title) {
                if (results["internet"]?.state == InfoHealthState.UNAVAILABLE) {
                    unavailable("firebase", appContext.getString(R.string.info_health_firebase_title), appContext.getString(R.string.info_health_no_internet))
                } else checkFirebaseAuthBlocking(appContext)
            }
            runCheck("google_play", R.string.info_health_google_play_title) { checkGooglePlayServicesBlocking(appContext) }
            runCheck("piper_sdk", R.string.info_health_piper_sdk_title) { checkPiperSdk(appContext) }
            runCheck("piper_services", R.string.info_health_piper_services_title) { checkPiperServices(appContext) }
            runCheck("app_integrity", R.string.info_health_integrity_title) {
                val local = listOf("tool", "sdk", "services").map { role ->
                    role to PiperIntegrity.verifyPackage(appContext, role, force = true)
                }
                val failed = local.filterNot { it.second.valid }
                val title = appContext.getString(R.string.info_health_integrity_title)
                if (failed.isNotEmpty()) {
                    InfoHealthItem("app_integrity", title,
                        appContext.getString(R.string.info_health_integrity_failed,
                            failed.joinToString(", ") { it.first }),
                        if (failed.any { !it.second.missing }) InfoHealthState.UNAVAILABLE else InfoHealthState.WARNING)
                } else {
                    val remote = PiperIntegrity.compareGitHub(appContext)
                    InfoHealthItem("app_integrity", title,
                        appContext.getString(if (remote.valid) R.string.info_health_integrity_ok else R.string.info_health_integrity_offline),
                        if (remote.valid) InfoHealthState.HEALTHY else InfoHealthState.WARNING)
                }
            }
            mainHandler.post { onComplete(results.values.toList()) }
        }
    }

    suspend fun checkInternetNow(context: Context): InfoHealthItem = withContext(Dispatchers.IO) {
        checkInternetBlocking(context.applicationContext)
    }

    suspend fun checkGitHubNow(context: Context): InfoHealthItem = withContext(Dispatchers.IO) {
        checkGitHubBlocking(context.applicationContext)
    }

    suspend fun checkFirebaseAuthNow(context: Context): InfoHealthItem = withContext(Dispatchers.IO) {
        checkFirebaseAuthBlocking(context.applicationContext)
    }

    suspend fun checkPiperSdkNow(context: Context): InfoHealthItem = withContext(Dispatchers.IO) {
        checkPiperSdk(context.applicationContext)
    }

    suspend fun checkPiperServicesNow(context: Context): InfoHealthItem = withContext(Dispatchers.IO) {
        checkPiperServices(context.applicationContext)
    }

    private fun checkPiperSdk(context: Context): InfoHealthItem {
        val title = context.getString(R.string.info_health_piper_sdk_title)
        val health = runCatching { PiperServicesSdk.checkSdkNow(context) }.getOrNull()
        val latency = health?.latencyMs ?: 0L
        if (health?.available == true && !PiperComponentReleaseRepository.installedVersionSupported(context, PiperComponent.SDK)) {
            return InfoHealthItem("piper_sdk", title, context.getString(R.string.info_health_piper_sdk_old), InfoHealthState.WARNING, latency)
        }
        return if (health?.available == true) {
            InfoHealthItem(
                "piper_sdk",
                title,
                context.getString(R.string.info_health_piper_sdk_ok, health.version ?: PiperServicesSdk.SDK_VERSION, latency),
                if (latency > GREEN_LATENCY_MS) InfoHealthState.SLOW else InfoHealthState.HEALTHY,
                latency
            )
        } else {
            unavailable("piper_sdk", title,
                context.getString(R.string.info_health_piper_sdk_missing) + " " + (health?.error.orEmpty()), latency)
        }
    }

    private fun checkPiperServices(context: Context): InfoHealthItem {
        val title = context.getString(R.string.info_health_piper_services_title)
        if (!PiperServicesSdk.isServicesPackageInstalled(context)) {
            return unavailable("piper_services", title, context.getString(R.string.info_health_piper_services_missing))
        }
        val health = runCatching { PiperServicesSdk.checkNow(context) }.getOrNull()
        if (health?.available == true && !PiperComponentReleaseRepository.installedVersionSupported(context, PiperComponent.SERVICES)) {
            return InfoHealthItem(
                "piper_services",
                title,
                context.getString(R.string.info_health_piper_services_old),
                InfoHealthState.WARNING,
                health.latencyMs
            )
        }
        return if (health?.available == true) {
            val latency = health.latencyMs
            InfoHealthItem(
                "piper_services",
                title,
                context.getString(
                    R.string.info_health_piper_services_ok,
                    health.serviceVersion ?: context.getString(R.string.info_health_version_unknown),
                    latency ?: 0L
                ),
                if ((latency ?: 0L) > GREEN_LATENCY_MS) InfoHealthState.SLOW else InfoHealthState.HEALTHY,
                latency
            )
        } else {
            unavailable(
                "piper_services",
                title,
                health?.error ?: context.getString(R.string.info_health_piper_services_failure, ""),
                health?.latencyMs
            )
        }
    }

    private fun checkInternetBlocking(context: Context): InfoHealthItem {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.activeNetwork
        val capabilities = network?.let(manager::getNetworkCapabilities)
        val hasInternet = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val validated = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        if (!hasInternet || !validated) {
            return unavailable(
                "internet",
                context.getString(R.string.info_health_internet_title),
                context.getString(R.string.info_health_internet_unvalidated)
            )
        }
        return probe(
            context = context,
            id = "internet",
            title = context.getString(R.string.info_health_internet_title),
            url = "https://connectivitycheck.gstatic.com/generate_204",
            expectedStatus = { it == 204 },
            failureDetail = context.getString(R.string.info_health_internet_unreachable)
        )
    }

    private fun checkGitHubBlocking(context: Context): InfoHealthItem = probe(
        context = context,
        id = "github",
        title = context.getString(R.string.info_health_github_title),
        url = "https://api.github.com/repos/Phi574/PiperOSTool-Android",
        expectedStatus = { it in 200..299 },
        failureDetail = context.getString(R.string.info_health_github_failure)
    )

    private fun checkFirebaseAuthBlocking(context: Context): InfoHealthItem {
        val appCheckToken = runCatching {
            Tasks.await(
                FirebaseAppCheck.getInstance().getAppCheckToken(false),
                REQUEST_TIMEOUT_MS.toLong(),
                TimeUnit.MILLISECONDS
            ).token
        }.getOrNull()?.takeIf(String::isNotBlank)
            ?: return unavailable(
                "firebase",
                context.getString(R.string.info_health_firebase_title),
                context.getString(R.string.info_health_firebase_app_check_missing)
            )
        val apiKey = runCatching { FirebaseApp.getInstance().options.apiKey }
            .getOrNull()
            ?.takeIf(String::isNotBlank)
            ?: return unavailable(
                "firebase",
                context.getString(R.string.info_health_firebase_title),
                context.getString(R.string.info_health_firebase_config_missing)
            )
        val encodedKey = URLEncoder.encode(apiKey, StandardCharsets.UTF_8.name())
        val url = "https://identitytoolkit.googleapis.com/v1/accounts:createAuthUri?key=$encodedKey"
        val body = JSONObject()
            .put("identifier", "health-check@piperostool.invalid")
            .put("continueUri", "https://piperostool.invalid")
            .toString()
        return probe(
            context = context,
            id = "firebase",
            title = context.getString(R.string.info_health_firebase_title),
            url = url,
            method = "POST",
            body = body,
            headers = mapOf("X-Firebase-AppCheck" to appCheckToken),
            expectedStatus = { it in 200..299 },
            warningStatus = { it in 400..499 },
            warningDetail = { code ->
                context.getString(R.string.info_health_firebase_rejected, code)
            },
            failureDetail = context.getString(R.string.info_health_firebase_failure)
        )
    }

    private fun checkGooglePlayServicesBlocking(context: Context): InfoHealthItem {
        val title = context.getString(R.string.info_health_google_play_title)
        val code = runCatching {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
        }.getOrElse {
            return unavailable(
                "google_play",
                title,
                context.getString(R.string.info_health_google_play_other, -1)
            )
        }
        return when (code) {
            ConnectionResult.SUCCESS -> InfoHealthItem(
                "google_play",
                title,
                context.getString(R.string.info_health_google_play_ok),
                InfoHealthState.HEALTHY
            )
            ConnectionResult.SERVICE_MISSING -> unavailable(
                "google_play",
                title,
                context.getString(R.string.info_health_google_play_missing)
            )
            ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED -> InfoHealthItem(
                "google_play",
                title,
                context.getString(R.string.info_health_google_play_update),
                InfoHealthState.WARNING
            )
            ConnectionResult.SERVICE_DISABLED -> unavailable(
                "google_play",
                title,
                context.getString(R.string.info_health_google_play_disabled)
            )
            ConnectionResult.SERVICE_UPDATING -> InfoHealthItem(
                "google_play",
                title,
                context.getString(R.string.info_health_google_play_updating),
                InfoHealthState.SLOW
            )
            else -> unavailable(
                "google_play",
                title,
                context.getString(R.string.info_health_google_play_other, code)
            )
        }
    }

    private fun probe(
        context: Context,
        id: String,
        title: String,
        url: String,
        method: String = "GET",
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
        expectedStatus: (Int) -> Boolean,
        warningStatus: (Int) -> Boolean = { false },
        warningDetail: (Int) -> String = {
            context.getString(R.string.info_health_server_rejected, it)
        },
        failureDetail: String
    ): InfoHealthItem {
        val started = System.nanoTime()
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = REQUEST_TIMEOUT_MS
                readTimeout = REQUEST_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "PiperOS-Tool-Info-Health")
                headers.forEach { (name, value) -> setRequestProperty(name, value) }
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            if (body != null) {
                connection.outputStream.use { stream ->
                    stream.write(body.toByteArray(StandardCharsets.UTF_8))
                }
            }
            val statusCode = connection.responseCode
            val latency = (System.nanoTime() - started) / 1_000_000L
            if (warningStatus(statusCode)) {
                InfoHealthItem(id, title, warningDetail(statusCode), InfoHealthState.WARNING, latency)
            } else if (!expectedStatus(statusCode)) {
                unavailable(
                    id,
                    title,
                    context.getString(R.string.info_health_server_http, failureDetail, statusCode),
                    latency
                )
            } else if (latency > GREEN_LATENCY_MS) {
                InfoHealthItem(
                    id,
                    title,
                    context.getString(R.string.info_health_slow),
                    InfoHealthState.SLOW,
                    latency
                )
            } else {
                InfoHealthItem(
                    id,
                    title,
                    context.getString(R.string.info_health_online, latency),
                    InfoHealthState.HEALTHY,
                    latency
                )
            }
        } catch (_: Exception) {
            unavailable(id, title, failureDetail)
        } finally {
            connection?.disconnect()
        }
    }

    private fun unavailable(
        id: String,
        title: String,
        detail: String,
        latency: Long? = null
    ) = InfoHealthItem(id, title, detail, InfoHealthState.UNAVAILABLE, latency)
}
