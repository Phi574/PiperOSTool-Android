package com.piperostool

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.core.content.edit
import com.piperos.services.sdk.PiperServicesSdk
import java.util.concurrent.TimeUnit

/** Checks separately installed component identity/API on a persistent, deferred schedule. */
internal object PiperComponentHealthMonitor {
    private const val PERIODIC_NAME = "piperos_component_health_audit"
    private const val INITIAL_NAME = "piperos_component_initial_audit"

    fun schedule(context: Context) {
        val manager = WorkManager.getInstance(context.applicationContext)
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.NOT_REQUIRED).build()
        manager.enqueueUniquePeriodicWork(
            PERIODIC_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<PiperComponentHealthWorker>(12, TimeUnit.HOURS)
                .setConstraints(constraints).build()
        )
        val scheduleState = context.applicationContext.getSharedPreferences("piper_component_health_schedule", Context.MODE_PRIVATE)
        if (!scheduleState.getBoolean("initial_scheduled", false)) {
            manager.enqueueUniqueWork(
                INITIAL_NAME,
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<PiperComponentHealthWorker>().setInitialDelay(60, TimeUnit.SECONDS).build()
            )
            scheduleState.edit(commit = true) { putBoolean("initial_scheduled", true) }
        }
    }
}

internal class PiperComponentHealthWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        return try {
            val sdk = PiperServicesSdk.checkSdkNow(applicationContext, 3_000L)
            val services = PiperServicesSdk.checkNow(applicationContext, 3_000L)
            val prefs = applicationContext.getSharedPreferences("piper_component_health", Context.MODE_PRIVATE)
            prefs.edit {
                putLong("checked_at", System.currentTimeMillis())
                putBoolean("sdk_available", sdk.available)
                putString("sdk_version", sdk.version)
                putString("sdk_error", sdk.error)
                putBoolean("services_available", services.available)
                putString("services_version", services.serviceVersion)
                putString("services_error", services.error)
            }
            android.util.Log.i("PiperOSHealth", "SDK ${if (sdk.available) "ok" else "unavailable"} (${sdk.latencyMs}ms); Services ${if (services.available) "ok" else "unavailable"} (${services.latencyMs}ms)")
            val transient = listOfNotNull(sdk.error, services.error).any {
                it.contains("timed out", true) || it.contains("disconnected", true) || it.contains("bind failed", true)
            }
            if (transient && runAttemptCount < 2) Result.retry() else Result.success()
        } catch (error: Exception) {
            android.util.Log.w("PiperOSHealth", "Component health audit failed", error)
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }
}
