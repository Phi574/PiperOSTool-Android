package com.piperostool

import android.Manifest
import android.app.NotificationChannel
import android.app.AlarmManager
import android.app.ActivityManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.CalendarContract
import android.provider.CallLog
import android.provider.Telephony
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Event reminders use individual delayed work; the periodic job is a recovery path. */
internal object PhoneAssistantBackground {
    private const val TAG = "phone_assistant_background"
    private const val WATCHDOG = "phone_assistant_watchdog"
    private const val CHANGES = "phone_assistant_provider_changes"

    fun ensureForeground(context: Context) {
        if (!PhoneAssistantStore.enabled(context) || com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null) return
        if (!com.piperos.services.sdk.PiperServicesSdk.isSdkRuntimeInstalled(context) ||
            !com.piperos.services.sdk.PiperServicesSdk.isServicesPackageInstalled(context)) return
        // Call from a visible activity or an allowed boot broadcast. Android can refuse background starts.
        runCatching { ContextCompat.startForegroundService(context, Intent(context, PhoneAssistantCoreService::class.java)) }
    }

    @Suppress("DEPRECATION")
    fun coreRunning(context: Context): Boolean = runCatching {
        context.getSystemService(ActivityManager::class.java).getRunningServices(Int.MAX_VALUE)
            .any { it.service.className == PhoneAssistantCoreService::class.java.name }
    }.getOrDefault(false)

    fun checkCore(context: Context) {
        if (!com.piperos.services.sdk.PiperServicesSdk.isSdkRuntimeInstalled(context) ||
            !com.piperos.services.sdk.PiperServicesSdk.isServicesPackageInstalled(context) ||
            com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null) {
            context.stopService(Intent(context, PhoneAssistantCoreService::class.java))
            return
        }
        if (!coreRunning(context)) ensureForeground(context)
    }

    fun startWatchdog(context: Context) {
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            WATCHDOG, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<PhoneAssistantRecoveryWorker>(15, TimeUnit.MINUTES).addTag(TAG).build()
        )
    }

    fun cancel(context: Context) {
        cancelAllExact(context)
        WorkManager.getInstance(context.applicationContext).cancelAllWorkByTag(TAG)
        context.stopService(Intent(context, PhoneAssistantCoreService::class.java))
    }

    private fun eventId(key: String): String = MessageDigest.getInstance("SHA-256")
        .digest(key.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun preferences(context: Context) = context.getSharedPreferences("phone_assistant_delivery", Context.MODE_PRIVATE)

    fun exactEnabled(context: Context): Boolean = preferences(context).getBoolean("exact", false)

    fun canScheduleExact(context: Context): Boolean = Build.VERSION.SDK_INT < 31 ||
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun setExactEnabled(context: Context, enabled: Boolean) {
        PhoneAssistantStore.pendingNotificationEvents(context).forEach { cancelExact(context, it.key) }
        preferences(context).edit().putBoolean("exact", enabled).apply()
        restoreEvents(context)
    }

    private fun alarmIntent(context: Context, key: String, flags: Int): PendingIntent? {
        val intent = Intent(context, PhoneAssistantEventAlarmReceiver::class.java)
            .setData(Uri.parse("piperos-assistant://event/${eventId(key)}"))
            .putExtra("event_key", key)
        return PendingIntent.getBroadcast(context, 0, intent, flags or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun cancelExact(context: Context, key: String) {
        val pending = alarmIntent(context, key, PendingIntent.FLAG_NO_CREATE) ?: return
        context.getSystemService(AlarmManager::class.java).cancel(pending)
        pending.cancel()
    }

    private fun scheduleExact(context: Context, key: String, due: Long) {
        if (!exactEnabled(context) || !canScheduleExact(context)) return
        val pending = alarmIntent(context, key, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        // Permission can be revoked between the check and the call. Delayed work remains scheduled.
        runCatching {
            context.getSystemService(AlarmManager::class.java)
                .setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, maxOf(due, System.currentTimeMillis() + 1_000L), pending)
        }
    }

    fun cancelEvent(context: Context, key: String) {
        cancelExact(context, key)
        WorkManager.getInstance(context.applicationContext).cancelAllWorkByTag("phone_event_${eventId(key)}")
    }

    fun cancelAllExact(context: Context) {
        PhoneAssistantStore.pendingNotificationEvents(context).forEach { cancelExact(context, it.key) }
    }

    fun scheduleEvent(context: Context, event: PhoneAssistantEvent) {
        if (!PhoneAssistantStore.enabled(context) || !PhoneAssistantStore.isWatchingApp(context, event.packageName)) return
        if (!PhoneAssistantStore.notificationsAllowedForThisApp(context) || !NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val category = if (PhoneAssistantResponseCatalog.notificationKind(event.packageName, event.notificationCategory) == "email")
            PhoneAssistantStore.INTERVAL_EMAIL else PhoneAssistantStore.INTERVAL_APPS
        val interval = TimeUnit.MINUTES.toMillis(PhoneAssistantStore.reminderInterval(context, category, event.packageName).toLong())
        val now = System.currentTimeMillis()
        var due = maxOf(event.postedAt, event.lastRemindedAt) + interval
        val checkAt = maxOf(due, now)
        if (PhoneAssistantStore.isQuietTime(context, checkAt)) {
            val calendar = java.util.Calendar.getInstance().apply { timeInMillis = checkAt }
            val resume = PhoneAssistantStore.quietResumeMinute(context)
            calendar.set(java.util.Calendar.HOUR_OF_DAY, resume / 60)
            calendar.set(java.util.Calendar.MINUTE, resume % 60)
            calendar.set(java.util.Calendar.SECOND, 0)
            calendar.set(java.util.Calendar.MILLISECOND, 0)
            if (calendar.timeInMillis <= checkAt) calendar.add(java.util.Calendar.DAY_OF_YEAR, 1)
            due = calendar.timeInMillis
        }
        val id = eventId(event.key)
        val request = OneTimeWorkRequestBuilder<PhoneAssistantEventWorker>()
            .setInputData(workDataOf("event_key" to event.key.take(256)))
            .setInitialDelay((due - now).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .addTag(TAG).addTag("phone_event_$id").build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork("phone_event_${id}_$due", ExistingWorkPolicy.KEEP, request)
        scheduleExact(context, event.key, due)
    }

    fun deliverExact(context: Context, key: String) {
        if (!PhoneAssistantStore.enabled(context) || !exactEnabled(context)) return
        val builder = OneTimeWorkRequestBuilder<PhoneAssistantEventWorker>()
            .setInputData(workDataOf("event_key" to key.take(256)))
            .addTag(TAG).addTag("phone_event_${eventId(key)}")
        if (Build.VERSION.SDK_INT >= 31) builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        val request = builder.build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork("phone_exact_${eventId(key)}", ExistingWorkPolicy.KEEP, request)
    }

    fun restoreEvents(context: Context) {
        PhoneAssistantStore.pendingNotificationEvents(context).forEach { scheduleEvent(context, it) }
    }

    fun providerChanged(context: Context) {
        if (!PhoneAssistantStore.enabled(context)) return
        val manager = WorkManager.getInstance(context.applicationContext)
        // The first pass captures changes; the delayed pass checks missed calls/SMS after their reminder interval.
        listOf("now" to 0L, "calls" to PhoneAssistantStore.interval(context, PhoneAssistantStore.INTERVAL_CALLS).toLong(),
            "sms" to PhoneAssistantStore.interval(context, PhoneAssistantStore.INTERVAL_SMS).toLong()).forEach { (suffix, minutes) ->
            val request = OneTimeWorkRequestBuilder<PhoneAssistantRecoveryWorker>()
                .setInitialDelay(minutes, TimeUnit.MINUTES).addTag(TAG).build()
            manager.enqueueUniqueWork("${CHANGES}_$suffix", ExistingWorkPolicy.REPLACE, request)
        }
    }

    fun requestSync(context: Context) {
        if (!PhoneAssistantStore.enabled(context) || com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null) return
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            "phone_assistant_remote_sync", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<PhoneAssistantRecoveryWorker>().addTag(TAG).build()
        )
    }

    /** Schedule the next calendar reminder from the provider's event time. */
    fun scheduleNextCalendar(context: Context) {
        if (!PhoneAssistantStore.hasPermission(context, Manifest.permission.READ_CALENDAR)) return
        val now = System.currentTimeMillis()
        val lead = TimeUnit.MINUTES.toMillis(PhoneAssistantStore.interval(context, PhoneAssistantStore.INTERVAL_CALENDAR).toLong())
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(now.toString()).appendPath((now + TimeUnit.DAYS.toMillis(1)).toString()).build()
        val due = runCatching {
            context.contentResolver.query(uri, arrayOf(CalendarContract.Instances.BEGIN), null, null,
                "${CalendarContract.Instances.BEGIN} ASC")?.use { cursor ->
                var next: Long? = null
                while (cursor.moveToNext()) {
                    val candidate = cursor.getLong(0) - lead
                    if (candidate > now) { next = candidate; break }
                }
                next
            }
        }.getOrNull() ?: return
        val request = OneTimeWorkRequestBuilder<PhoneAssistantRecoveryWorker>()
            .setInitialDelay(due - now, TimeUnit.MILLISECONDS).addTag(TAG).build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork("phone_calendar_due_$due", ExistingWorkPolicy.KEEP, request)
    }
}

class PhoneAssistantEventAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        intent?.getStringExtra("event_key")?.let { PhoneAssistantBackground.deliverExact(context.applicationContext, it) }
    }
}

class PhoneAssistantEventWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val context = applicationContext
        if (!PhoneAssistantStore.enabled(context)) return Result.success()
        val key = inputData.getString("event_key") ?: return Result.success()
        if (PhoneAssistantStore.pendingNotificationEvents(context).none { it.key == key }) return Result.success()
        if (!PhoneAssistantReminderScheduler.runNotificationChecks(context)) {
            return if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
        PhoneAssistantStore.pendingNotificationEvents(context).firstOrNull { it.key == key }
            ?.let { PhoneAssistantBackground.scheduleEvent(context, it) }
        return Result.success()
    }
}

class PhoneAssistantRecoveryWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        if (!PhoneAssistantStore.enabled(applicationContext)) return Result.success()
        PhoneAssistantBackground.checkCore(applicationContext)
        val completed = PhoneAssistantReminderScheduler.runChecks(applicationContext)
        PhoneAssistantReminderScheduler.rearmFallback(applicationContext)
        if (!completed) return if (runAttemptCount < 3) Result.retry() else Result.failure()
        PhoneAssistantBackground.restoreEvents(applicationContext)
        PhoneAssistantBackground.scheduleNextCalendar(applicationContext)
        return Result.success()
    }
}

/** Monitors user-enabled call, SMS and calendar providers while the assistant is active. */
class PhoneAssistantCoreService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val observers = mutableListOf<ContentObserver>()
    private val changed = Runnable {
        sendBroadcast(Intent(this, PhoneAssistantProviderChangeReceiver::class.java))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = "phone_assistant_active"
        manager.createNotificationChannel(NotificationChannel(channel, getString(R.string.phone_assistant_title), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 78233, Intent(this, PhoneAssistantActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_fcm_notification).setContentTitle(getString(R.string.phone_assistant_title))
            .setContentText(getString(R.string.phone_assistant_active_notification)).setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(78233, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(78233, notification)
        // The main process owns preferences and Firebase. Never read them from :core.
        val active = runCatching {
            contentResolver.call(PhoneAssistantRuntimeProvider.uri(this), "active", null, null)?.getBoolean("active") == true
        }.getOrDefault(false)
        if (!active) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (observers.isEmpty()) registerProviders()
        return START_STICKY
    }

    private fun registerProviders() {
        val providers = listOf(
            Manifest.permission.READ_CALL_LOG to CallLog.Calls.CONTENT_URI,
            Manifest.permission.READ_SMS to Telephony.Sms.CONTENT_URI,
            Manifest.permission.READ_CALENDAR to CalendarContract.Events.CONTENT_URI
        )
        providers.filter { PhoneAssistantStore.hasPermission(this, it.first) }.forEach { (_, uri) ->
            val observer = object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean) {
                    handler.removeCallbacks(changed)
                    handler.postDelayed(changed, 1_500L)
                }
            }
            if (runCatching { contentResolver.registerContentObserver(uri, true, observer) }.isSuccess) observers.add(observer)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(changed)
        observers.forEach { runCatching { contentResolver.unregisterContentObserver(it) } }
        observers.clear()
        super.onDestroy()
    }

}

/** Main-process bridge for :core. It exposes no notification content. */
class PhoneAssistantRuntimeProvider : ContentProvider() {
    override fun onCreate() = true
    override fun call(method: String, arg: String?, extras: android.os.Bundle?): android.os.Bundle {
        if (android.os.Binder.getCallingUid() != android.os.Process.myUid()) throw SecurityException("Untrusted caller")
        val c = requireNotNull(context)
        return android.os.Bundle().apply {
            if (method == "active") putBoolean("active", PhoneAssistantStore.enabled(c) &&
                com.google.firebase.auth.FirebaseAuth.getInstance().currentUser != null &&
                com.piperos.services.sdk.PiperServicesSdk.isSdkRuntimeInstalled(c) &&
                com.piperos.services.sdk.PiperServicesSdk.isServicesPackageInstalled(c))
        }
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        fun uri(context: Context): Uri = Uri.parse("content://${context.packageName}.assistant.runtime")
    }
}

class PhoneAssistantProviderChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.component?.className == javaClass.name) PhoneAssistantBackground.providerChanged(context.applicationContext)
    }
}
