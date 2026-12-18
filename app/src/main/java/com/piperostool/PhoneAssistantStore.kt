package com.piperostool

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.Period
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class PhoneAssistantApp(
    val packageName: String,
    val label: String,
    val icon: android.graphics.drawable.Drawable,
    val notificationsAllowed: Boolean
)

data class PhoneAssistantEvent(
    val key: String,
    val packageName: String,
    val title: String,
    val text: String,
    val notificationCategory: String = "",
    val postedAt: Long,
    val lastRemindedAt: Long,
    val reminderCount: Int = 0
)

data class PhoneAssistantDeferredReminder(
    val id: Int,
    val title: String,
    val message: String,
    val category: String,
    val eventKey: String,
    val targetIntentUri: String,
    val createdAt: Long
)

data class PhoneAssistantTemplate(
    val id: String,
    val title: String,
    val body: String
)

data class PhoneAssistantProfile(
    val uid: String,
    val fullName: String,
    val gender: String,
    val birthDate: String,
    val age: Int
) {
    val firstName: String
        get() = fullName.trim().split(Regex("\\s+")).lastOrNull().orEmpty()
}

object PhoneAssistantStore {
    private const val PREFS = "phone_assistant_preferences"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PENDING_SETUP = "pending_setup"
    private const val KEY_APP_PREFIX = "watch_"
    private const val KEY_PREVIEW_PREFIX = "preview_"
    private const val KEY_APP_INTERVAL_PREFIX = "app_interval_"
    private const val KEY_INTERVAL_PREFIX = "interval_"
    private const val KEY_ADVANCED_ENABLED = "advanced_enabled"
    private const val KEY_ADVANCED_REPEAT_MINUTES = "advanced_repeat_minutes"
    private const val KEY_ADVANCED_RANDOM_TEMPLATES = "advanced_random_templates"
    private const val KEY_ADVANCED_TEMPLATES = "advanced_templates"
    private const val KEY_PROFILE_NAME = "profile_full_name"
    private const val KEY_PROFILE_GENDER = "profile_gender"
    private const val KEY_PROFILE_AGE = "profile_age"
    private const val KEY_PROFILE_UID = "profile_account_uid"
    private const val KEY_PROFILE_BIRTH_DATE = "profile_account_birth_date"
    private const val KEY_NOTIFICATION_SOUND = "notification_sound_uri"
    private const val KEY_QUIET_ENABLED = "quiet_hours_enabled"
    private const val KEY_QUIET_RESUME_MINUTE = "quiet_hours_resume_minute"
    private const val KEY_QUIET_REST_MINUTE = "quiet_hours_rest_minute"
    private const val KEY_WAS_QUIET = "quiet_hours_last_check_was_quiet"
    private const val KEY_COLLECTING_DEFERRED = "quiet_hours_collecting_deferred"
    private const val KEY_DEFERRED_REMINDERS = "quiet_hours_deferred_reminders"
    private const val EVENTS_FILE = "phone_assistant_pending_notifications.json"
    private const val EVENT_RETENTION_MS = 7L * 24L * 60L * 60L * 1000L
    private val eventLock = Any()

    const val INTERVAL_CALLS = "calls"
    const val INTERVAL_SMS = "sms"
    const val INTERVAL_EMAIL = "email"
    const val INTERVAL_APPS = "apps"
    const val INTERVAL_CALENDAR = "calendar"

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        if (!enabled) {
            PhoneAssistantHistory.clear(context)
            PhoneAssistantBackground.cancelAllExact(context)
            clearEvents(context)
        }
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun pendingSetup(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PENDING_SETUP, false)

    fun setPendingSetup(context: Context, pending: Boolean) {
        prefs(context).edit().putBoolean(KEY_PENDING_SETUP, pending).apply()
    }

    fun isWatchingApp(context: Context, packageName: String): Boolean =
        prefs(context).getBoolean(KEY_APP_PREFIX + packageName, false)

    fun setWatchingApp(context: Context, packageName: String, watching: Boolean) {
        prefs(context).edit().putBoolean(KEY_APP_PREFIX + packageName, watching).apply()
        if (!watching) removeEventsForPackage(context, packageName)
    }

    fun watchedPackages(context: Context): Set<String> = prefs(context).all
        .filter { it.key.startsWith(KEY_APP_PREFIX) && it.value == true }
        .map { it.key.removePrefix(KEY_APP_PREFIX) }
        .toSet()

    fun showNotificationPreview(context: Context, packageName: String): Boolean =
        prefs(context).getBoolean(KEY_PREVIEW_PREFIX + packageName, false)

    fun setShowNotificationPreview(context: Context, packageName: String, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PREVIEW_PREFIX + packageName, enabled).apply()
    }

    fun appReminderInterval(context: Context, packageName: String): Int =
        prefs(context).getInt(KEY_APP_INTERVAL_PREFIX + packageName, interval(context, INTERVAL_APPS))
            .coerceIn(5, 1440)

    fun setAppReminderInterval(context: Context, packageName: String, minutes: Int) {
        prefs(context).edit()
            .putInt(KEY_APP_INTERVAL_PREFIX + packageName, minutes.coerceIn(5, 1440))
            .apply()
    }

    fun interval(context: Context, category: String): Int {
        val default = when (category) {
            INTERVAL_CALLS, INTERVAL_SMS, INTERVAL_APPS -> 30
            INTERVAL_EMAIL -> 60
            INTERVAL_CALENDAR -> 15
            else -> 30
        }
        return prefs(context).getInt(KEY_INTERVAL_PREFIX + category, default).coerceIn(5, 1440)
    }

    fun setInterval(context: Context, category: String, minutes: Int) {
        prefs(context).edit()
            .putInt(KEY_INTERVAL_PREFIX + category, minutes.coerceIn(5, 1440))
            .apply()
    }

    fun advancedEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ADVANCED_ENABLED, false)

    fun setAdvancedEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ADVANCED_ENABLED, enabled).apply()
        if (enabled && this.enabled(context)) PhoneAssistantReminderScheduler.schedule(context)
    }

    fun advancedRepeatMinutes(context: Context): Int =
        prefs(context).getInt(KEY_ADVANCED_REPEAT_MINUTES, 120).coerceIn(60, 1440)

    fun setAdvancedRepeatMinutes(context: Context, minutes: Int) {
        prefs(context).edit().putInt(KEY_ADVANCED_REPEAT_MINUTES, minutes.coerceIn(60, 1440)).apply()
        if (enabled(context)) PhoneAssistantReminderScheduler.schedule(context)
    }

    fun quietScheduleEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_QUIET_ENABLED, false)

    fun quietResumeMinute(context: Context): Int =
        prefs(context).getInt(KEY_QUIET_RESUME_MINUTE, 8 * 60).coerceIn(0, 1439)

    fun quietRestMinute(context: Context): Int =
        prefs(context).getInt(KEY_QUIET_REST_MINUTE, 22 * 60).coerceIn(0, 1439)

    fun setQuietSchedule(context: Context, enabled: Boolean, resumeMinute: Int, restMinute: Int) {
        prefs(context).edit()
            .putBoolean(KEY_QUIET_ENABLED, enabled)
            .putInt(KEY_QUIET_RESUME_MINUTE, resumeMinute.coerceIn(0, 1439))
            .putInt(KEY_QUIET_REST_MINUTE, restMinute.coerceIn(0, 1439))
            .apply()
        if (this.enabled(context)) PhoneAssistantReminderScheduler.schedule(context)
    }

    fun isQuietTime(context: Context, at: Long = System.currentTimeMillis()): Boolean {
        if (!quietScheduleEnabled(context)) return false
        val resume = quietResumeMinute(context)
        val rest = quietRestMinute(context)
        if (resume == rest) return false
        val calendar = java.util.Calendar.getInstance().apply { timeInMillis = at }
        val now = calendar.get(java.util.Calendar.HOUR_OF_DAY) * 60 + calendar.get(java.util.Calendar.MINUTE)
        return if (rest > resume) now >= rest || now < resume else now in rest until resume
    }

    fun wasQuietAtLastCheck(context: Context): Boolean = prefs(context).getBoolean(KEY_WAS_QUIET, false)

    fun setWasQuietAtLastCheck(context: Context, quiet: Boolean) {
        prefs(context).edit().putBoolean(KEY_WAS_QUIET, quiet).apply()
    }

    fun isCollectingDeferredBatch(context: Context): Boolean =
        prefs(context).getBoolean(KEY_COLLECTING_DEFERRED, false)

    fun setCollectingDeferredBatch(context: Context, collecting: Boolean) {
        prefs(context).edit().putBoolean(KEY_COLLECTING_DEFERRED, collecting).apply()
    }

    fun enqueueDeferredReminder(
        context: Context,
        id: Int,
        title: String,
        message: String,
        target: Intent?,
        category: String,
        eventKey: String
    ) = synchronized(eventLock) {
        val current = readDeferredRemindersLocked(context)
        val duplicate = (0 until current.length()).any { index ->
            val item = current.optJSONObject(index)
            item?.optString("category") == category && item.optString("eventKey") == eventKey
        }
        if (!duplicate) {
            current.put(JSONObject()
                .put("id", id)
                .put("title", title)
                .put("message", message)
                .put("category", category)
                .put("eventKey", eventKey)
                .put("targetIntentUri", target?.toUri(Intent.URI_INTENT_SCHEME).orEmpty())
                .put("createdAt", System.currentTimeMillis()))
        }
        trimDeferredReminders(current)
        prefs(context).edit().putString(KEY_DEFERRED_REMINDERS, current.toString()).apply()
    }

    fun hasDeferredReminders(context: Context): Boolean = synchronized(eventLock) {
        readDeferredRemindersLocked(context).length() > 0
    }

    fun takeNextDeferredReminder(context: Context): PhoneAssistantDeferredReminder? = synchronized(eventLock) {
        val current = readDeferredRemindersLocked(context)
        if (current.length() == 0) return@synchronized null
        val first = current.optJSONObject(0) ?: return@synchronized null
        val result = PhoneAssistantDeferredReminder(
            id = first.optInt("id"),
            title = first.optString("title"),
            message = first.optString("message"),
            category = first.optString("category"),
            eventKey = first.optString("eventKey"),
            targetIntentUri = first.optString("targetIntentUri"),
            createdAt = first.optLong("createdAt")
        )
        val remaining = JSONArray()
        for (index in 1 until current.length()) current.optJSONObject(index)?.let(remaining::put)
        prefs(context).edit().putString(KEY_DEFERRED_REMINDERS, remaining.toString()).apply()
        result
    }

    private fun readDeferredRemindersLocked(context: Context): JSONArray {
        val stored = runCatching { JSONArray(prefs(context).getString(KEY_DEFERRED_REMINDERS, "[]")) }
            .getOrDefault(JSONArray())
        trimDeferredReminders(stored)
        return stored
    }

    private fun trimDeferredReminders(queue: JSONArray) {
        val cutoff = System.currentTimeMillis() - EVENT_RETENTION_MS
        val retained = (0 until queue.length()).mapNotNull { queue.optJSONObject(it) }
            .filter { it.optLong("createdAt") >= cutoff }
            .takeLast(200)
        while (queue.length() > 0) queue.remove(queue.length() - 1)
        retained.forEach { queue.put(it) }
    }

    fun randomTemplatesEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ADVANCED_RANDOM_TEMPLATES, true)

    fun setRandomTemplatesEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ADVANCED_RANDOM_TEMPLATES, enabled).apply()
    }

    fun profile(context: Context): PhoneAssistantProfile {
        val birthDate = prefs(context).getString(KEY_PROFILE_BIRTH_DATE, "").orEmpty()
        val calculatedAge = runCatching { Period.between(LocalDate.parse(birthDate), LocalDate.now()).years }
            .getOrNull()?.takeIf { it in 0..120 }
        return PhoneAssistantProfile(
            uid = prefs(context).getString(KEY_PROFILE_UID, "").orEmpty(),
            fullName = prefs(context).getString(KEY_PROFILE_NAME, "").orEmpty(),
            gender = prefs(context).getString(KEY_PROFILE_GENDER, "unspecified").orEmpty(),
            birthDate = birthDate,
            age = calculatedAge ?: prefs(context).getInt(KEY_PROFILE_AGE, 0).coerceIn(0, 120)
        )
    }

    fun hasCachedAccountProfile(context: Context, uid: String): Boolean =
        uid.isNotBlank() && prefs(context).getString(KEY_PROFILE_UID, null) == uid

    fun saveAccountProfile(context: Context, uid: String, fullName: String, birthDate: String, gender: String) {
        prefs(context).edit()
            .putString(KEY_PROFILE_UID, uid)
            .putString(KEY_PROFILE_NAME, fullName.trim().take(80))
            .putString(KEY_PROFILE_BIRTH_DATE, birthDate.trim().take(16))
            .putString(KEY_PROFILE_GENDER, gender.takeIf { it in setOf("male", "female", "other", "prefer_not_to_say", "unspecified") } ?: "unspecified")
            .putInt(KEY_PROFILE_AGE, 0)
            .apply()
    }

    fun clearAccountProfile(context: Context) {
        prefs(context).edit()
            .remove(KEY_PROFILE_UID)
            .remove(KEY_PROFILE_BIRTH_DATE)
            .remove(KEY_PROFILE_NAME)
            .remove(KEY_PROFILE_GENDER)
            .remove(KEY_PROFILE_AGE)
            .apply()
    }

    fun saveProfile(context: Context, fullName: String, gender: String, age: Int) {
        prefs(context).edit()
            .putString(KEY_PROFILE_NAME, fullName.trim().take(80))
            .putString(KEY_PROFILE_GENDER, gender.takeIf { it in setOf("male", "female", "other", "unspecified") } ?: "unspecified")
            .putInt(KEY_PROFILE_AGE, age.coerceIn(0, 120))
            .apply()
    }

    fun notificationSoundUri(context: Context): android.net.Uri? {
        val stored = prefs(context).getString(KEY_NOTIFICATION_SOUND, null)
        return when {
            stored == null -> Settings.System.DEFAULT_NOTIFICATION_URI
            stored.isEmpty() -> null
            else -> runCatching { android.net.Uri.parse(stored) }.getOrNull()
        }
    }

    fun setNotificationSoundUri(context: Context, uri: android.net.Uri?) {
        prefs(context).edit().putString(KEY_NOTIFICATION_SOUND, uri?.toString().orEmpty()).apply()
        if (enabled(context)) PhoneAssistantReminderScheduler.schedule(context)
    }

    fun templates(context: Context): List<PhoneAssistantTemplate> = runCatching {
        val json = JSONArray(prefs(context).getString(KEY_ADVANCED_TEMPLATES, "[]"))
        (0 until json.length()).mapNotNull { index ->
            json.optJSONObject(index)?.let { item ->
                PhoneAssistantTemplate(
                    id = item.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    title = item.optString("title"),
                    body = item.optString("body")
                )
            }
        }
    }.getOrDefault(emptyList())

    fun saveTemplate(context: Context, template: PhoneAssistantTemplate) {
        val updated = templates(context).toMutableList()
        updated.removeAll { it.id == template.id }
        updated.add(template)
        saveTemplates(context, updated)
    }

    fun deleteTemplate(context: Context, id: String) {
        saveTemplates(context, templates(context).filterNot { it.id == id })
    }

    private fun saveTemplates(context: Context, templates: List<PhoneAssistantTemplate>) {
        val json = JSONArray()
        templates.forEach { template ->
            json.put(JSONObject().put("id", template.id).put("title", template.title).put("body", template.body))
        }
        prefs(context).edit().putString(KEY_ADVANCED_TEMPLATES, json.toString()).apply()
    }

    fun reminderInterval(context: Context, category: String, packageName: String? = null): Int {
        if (advancedEnabled(context)) return advancedRepeatMinutes(context)
        return if (category == INTERVAL_APPS && packageName != null) appReminderInterval(context, packageName)
        else interval(context, category)
    }

    fun periodOfDay(context: Context, at: Long): String {
        val hour = java.util.Calendar.getInstance().apply { timeInMillis = at }.get(java.util.Calendar.HOUR_OF_DAY)
        return context.getString(when (hour) {
            in 4..5 -> R.string.phone_assistant_period_dawn
            in 6..10 -> R.string.phone_assistant_period_morning
            in 11..13 -> R.string.phone_assistant_period_noon
            in 14..17 -> R.string.phone_assistant_period_afternoon
            in 18..21 -> R.string.phone_assistant_period_evening
            else -> R.string.phone_assistant_period_late_night
        })
    }

    fun formattedEventTime(context: Context, at: Long): String = runCatching {
        SimpleDateFormat(context.getString(R.string.phone_assistant_time_format), Locale.getDefault()).format(Date(at))
    }.getOrDefault("")

    fun applyRandomTemplate(
        context: Context,
        fallbackTitle: String,
        fallbackBody: String,
        app: String,
        eventType: String = "",
        sender: String,
        phone: String,
        summary: String,
        eventAt: Long,
        count: Int = 1,
        minutes: Int = 0
    ): Pair<String, String> {
        if (!advancedEnabled(context)) return fallbackTitle to fallbackBody
        val availableTemplates = templates(context).filter { it.title.isNotBlank() || it.body.isNotBlank() }
        val template = (if (randomTemplatesEnabled(context)) availableTemplates.randomOrNull() else availableTemplates.lastOrNull())
            ?: return fallbackTitle to fallbackBody
        val time = formattedEventTime(context, eventAt)
        val period = periodOfDay(context, eventAt)
        fun String.expand(): String = replace("{app}", app)
            .replace("{event_type}", eventType)
            .replace("{time}", time)
            .replace("{period}", period)
            .replace("{sender}", sender)
            .replace("{phone}", phone)
            .replace("{summary}", summary)
            .replace("{content}", summary)
            .replace("{caller}", sender)
            .replace("{count}", count.toString())
            .replace("{minutes}", minutes.toString())
            .replace("{name}", profile(context).firstName.ifBlank { context.getString(R.string.phone_assistant_you) })
            .replace("{full_name}", profile(context).fullName.ifBlank { context.getString(R.string.phone_assistant_you) })
            .replace("{gender}", genderLabel(context, profile(context).gender))
            .replace("{age}", profile(context).age.takeIf { it > 0 }?.toString().orEmpty())
            .trim()
        return template.title.expand().ifBlank { fallbackTitle } to template.body.expand().ifBlank { fallbackBody }
    }

    fun genderLabel(context: Context, gender: String): String = context.getString(when (gender) {
        "male" -> R.string.phone_assistant_gender_male
        "female" -> R.string.phone_assistant_gender_female
        "other" -> R.string.phone_assistant_gender_other
        else -> R.string.phone_assistant_gender_unspecified
    })

    fun runtimePermissions(): Array<String> = buildList {
        add(android.Manifest.permission.READ_CALL_LOG)
        add(android.Manifest.permission.READ_CONTACTS)
        add(android.Manifest.permission.READ_SMS)
        add(android.Manifest.permission.READ_CALENDAR)
        if (Build.VERSION.SDK_INT >= 33) add(android.Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    fun hasPermission(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun missingRuntimePermissions(context: Context): List<String> =
        runtimePermissions().filterNot { hasPermission(context, it) }

    fun notificationsAllowedForThisApp(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 || hasPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)

    fun notificationListenerAllowed(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.isNotificationListenerAccessGranted(
            ComponentName(context, NotificationListener::class.java)
        )
    }

    fun isBatteryOptimizationExempt(context: Context): Boolean {
        val power = context.getSystemService(android.os.PowerManager::class.java) ?: return true
        return Build.VERSION.SDK_INT < 23 || power.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun canAppPostNotifications(context: Context, app: ApplicationInfo): Boolean {
        val appOps = context.getSystemService(AppOpsManager::class.java) ?: return true
        return runCatching {
            val mode = appOps.checkOpNoThrow(
                "android:post_notification",
                app.uid,
                app.packageName
            )
            mode == AppOpsManager.MODE_ALLOWED || mode == AppOpsManager.MODE_DEFAULT
        }.getOrDefault(true)
    }

    fun installedLaunchableApps(context: Context): List<PhoneAssistantApp> {
        val pm = context.packageManager
        return pm.getInstalledApplications(PackageManager.MATCH_ALL)
            .asSequence()
            .filter { it.packageName != context.packageName }
            .distinctBy { it.packageName }
            .mapNotNull { info ->
                runCatching {
                    PhoneAssistantApp(
                        packageName = info.packageName,
                        label = pm.getApplicationLabel(info).toString(),
                        icon = pm.getApplicationIcon(info),
                        notificationsAllowed = canAppPostNotifications(context, info)
                    )
                }.getOrNull()
            }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    fun watchedApps(context: Context): List<PhoneAssistantApp> {
        val pm = context.packageManager
        return watchedPackages(context).mapNotNull { packageName ->
            runCatching {
                val info = pm.getApplicationInfo(packageName, 0)
                PhoneAssistantApp(
                    packageName = packageName,
                    label = pm.getApplicationLabel(info).toString(),
                    icon = pm.getApplicationIcon(info),
                    notificationsAllowed = canAppPostNotifications(context, info)
                )
            }.getOrNull()
        }.sortedBy { it.label.lowercase() }
    }

    fun recordNotification(context: Context, sbn: StatusBarNotification) {
        val extras = sbn.notification.extras
        val key = sbn.key ?: "${sbn.packageName}:${sbn.id}:${sbn.tag.orEmpty()}"
        recordNotificationPayload(
            context = context,
            key = key,
            packageName = sbn.packageName,
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
            text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty(),
            category = sbn.notification.category.orEmpty(),
            postedAt = sbn.postTime
        )
    }

    fun recordNotificationPayload(
        context: Context,
        key: String,
        packageName: String,
        title: String,
        text: String,
        category: String,
        postedAt: Long,
        fingerprint: String = ""
    ) {
        if (!enabled(context) || !isWatchingApp(context, packageName)) return
        val handledAt = handledAt(context, INTERVAL_APPS, key).coerceAtLeast(handledAt(context, INTERVAL_EMAIL, key))
        if (handledAt > 0 && postedAt <= handledAt) return
        if (handledAt > 0) {
            prefs(context).edit().remove("handled_${INTERVAL_APPS}_$key")
                .remove("handled_${INTERVAL_EMAIL}_$key").apply()
        }
        val preview = showNotificationPreview(context, packageName)
        val safeTitle = title.takeIf { preview }?.cleanText(160).orEmpty()
        val safeText = text.takeIf { preview }?.cleanText(260).orEmpty()
        var replaced = false
        synchronized(eventLock) {
            val now = System.currentTimeMillis()
            val events = readEventsLocked(context)
            val previous = events.optJSONObject(events.indexOfEvent(key))
            val oldFingerprint = previous?.optString("fingerprint").orEmpty()
            replaced = previous != null && fingerprint.isNotBlank() && oldFingerprint.isNotBlank() && fingerprint != oldFingerprint
            val existing = previous.takeUnless { replaced }
            val event = JSONObject()
                .put("key", key)
                .put("package", packageName)
                .put("title", safeTitle)
                .put("text", safeText)
                .put("notificationCategory", category)
                .put("fingerprint", fingerprint)
                .put("postedAt", existing?.optLong("postedAt")?.takeIf { it > 0 } ?: postedAt.takeIf { it > 0 } ?: now)
                .put("lastRemindedAt", existing?.optLong("lastRemindedAt") ?: 0L)
                .put("reminderCount", existing?.optInt("reminderCount") ?: 0)
            val next = JSONArray()
            for (i in 0 until events.length()) {
                val current = events.optJSONObject(i) ?: continue
                if (current.optString("key") != key) next.put(current)
            }
            next.put(event)
            trimEvents(next, now)
            writeEventsLocked(context, next)
        }
        if (replaced) {
            PhoneAssistantBackground.cancelEvent(context, key)
            runCatching { androidx.core.app.NotificationManagerCompat.from(context).cancel(key.hashCode()) }
            runCatching { androidx.core.app.NotificationManagerCompat.from(context).cancel(key.hashCode() xor 0x40000000) }
        }
        pendingNotificationEvents(context).firstOrNull { it.key == key }?.let { PhoneAssistantBackground.scheduleEvent(context, it) }
    }

    fun removeNotification(context: Context, key: String?) {
        if (key.isNullOrBlank()) return
        PhoneAssistantBackground.cancelEvent(context, key)
        runCatching { androidx.core.app.NotificationManagerCompat.from(context).cancel(key.hashCode()) }
        runCatching { androidx.core.app.NotificationManagerCompat.from(context).cancel(key.hashCode() xor 0x40000000) }
        synchronized(eventLock) {
            val events = readEventsLocked(context)
            val next = JSONArray()
            for (i in 0 until events.length()) {
                val item = events.optJSONObject(i) ?: continue
                if (item.optString("key") != key) next.put(item)
            }
            writeEventsLocked(context, next)
        }
    }

    fun removeEventsForPackage(context: Context, packageName: String) {
        synchronized(eventLock) {
            val events = readEventsLocked(context)
            val next = JSONArray()
            for (i in 0 until events.length()) {
                val item = events.optJSONObject(i) ?: continue
                if (item.optString("package") != packageName) next.put(item)
            }
            writeEventsLocked(context, next)
        }
    }

    fun pendingNotificationEvents(context: Context): List<PhoneAssistantEvent> = synchronized(eventLock) {
        val now = System.currentTimeMillis()
        val events = readEventsLocked(context)
        trimEvents(events, now)
        writeEventsLocked(context, events)
        (0 until events.length()).mapNotNull { index ->
            events.optJSONObject(index)?.let { item ->
                PhoneAssistantEvent(
                    key = item.optString("key"),
                    packageName = item.optString("package"),
                    title = item.optString("title"),
                    text = item.optString("text"),
                    notificationCategory = item.optString("notificationCategory"),
                    postedAt = item.optLong("postedAt"),
                    lastRemindedAt = item.optLong("lastRemindedAt"),
                    reminderCount = item.optInt("reminderCount")
                )
            }
        }
    }

    fun markNotificationReminded(context: Context, key: String, at: Long = System.currentTimeMillis()) {
        synchronized(eventLock) {
            val events = readEventsLocked(context)
            for (i in 0 until events.length()) {
                val item = events.optJSONObject(i) ?: continue
                if (item.optString("key") == key) {
                    item.put("lastRemindedAt", at)
                    item.put("reminderCount", item.optInt("reminderCount") + 1)
                }
            }
            writeEventsLocked(context, events)
        }
    }

    fun shouldRemind(context: Context, category: String, eventKey: String, eventAt: Long): Boolean {
        val minutes = reminderInterval(context, category)
        val now = System.currentTimeMillis()
        val threshold = TimeUnit.MINUTES.toMillis(minutes.toLong())
        if (now - eventAt < threshold) return false
        val handledKey = "handled_${category}_$eventKey"
        val handledAt = prefs(context).getLong(handledKey, 0L)
        if (handledAt > 0L) {
            if (now - handledAt <= EVENT_RETENTION_MS) return false
            prefs(context).edit().remove(handledKey).apply()
        }
        val key = "last_${category}_$eventKey"
        val last = prefs(context).getLong(key, 0L)
        if (last > 0 && now - last < threshold) return false
        prefs(context).edit().putLong(key, now).apply()
        return true
    }

    private fun handledAt(context: Context, category: String, key: String): Long =
        prefs(context).getLong("handled_${category}_$key", 0L)

    fun isHandled(context: Context, category: String, key: String): Boolean =
        handledAt(context, category, key).let { it > 0 && System.currentTimeMillis() - it <= EVENT_RETENTION_MS }

    private fun removeDeferred(context: Context, category: String, key: String) = synchronized(eventLock) {
        val current = readDeferredRemindersLocked(context)
        val remaining = JSONArray()
        for (i in 0 until current.length()) {
            val item = current.optJSONObject(i) ?: continue
            if (item.optString("category") != category || item.optString("eventKey") != key) remaining.put(item)
        }
        prefs(context).edit().putString(KEY_DEFERRED_REMINDERS, remaining.toString()).apply()
    }

    fun markEventHandled(context: Context, category: String, eventKey: String) {
        removeDeferred(context, category, eventKey)
        prefs(context).edit()
            .remove("last_${category}_$eventKey")
            .putLong("handled_${category}_$eventKey", System.currentTimeMillis())
            .apply()
    }

    fun reminderCount(context: Context, category: String, eventKey: String): Int =
        prefs(context).getInt("count_${category}_$eventKey", 0).coerceAtLeast(0)

    fun markReminderSent(context: Context, category: String, eventKey: String) {
        val key = "count_${category}_$eventKey"
        prefs(context).edit().putInt(key, prefs(context).getInt(key, 0) + 1).apply()
    }

    fun clearEvents(context: Context) {
        synchronized(eventLock) {
            writeEventsLocked(context, JSONArray())
            prefs(context).edit()
                .remove(KEY_DEFERRED_REMINDERS)
                .putBoolean(KEY_WAS_QUIET, false)
                .putBoolean(KEY_COLLECTING_DEFERRED, false)
                .apply()
        }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun eventFile(context: Context) = File(context.noBackupFilesDir, EVENTS_FILE)

    private fun readEventsLocked(context: Context): JSONArray = runCatching {
        val file = eventFile(context)
        if (file.isFile) JSONArray(file.readText()) else JSONArray()
    }.getOrDefault(JSONArray())

    private fun writeEventsLocked(context: Context, events: JSONArray) {
        runCatching { eventFile(context).writeText(events.toString()) }
    }

    private fun trimEvents(events: JSONArray, now: Long) {
        val kept = (0 until events.length()).mapNotNull { events.optJSONObject(it) }
            .filter { now - it.optLong("postedAt") <= EVENT_RETENTION_MS }
            .takeLast(200)
        while (events.length() > 0) events.remove(events.length() - 1)
        kept.forEach(events::put)
    }

    private fun JSONArray.indexOfEvent(key: String): Int {
        for (i in 0 until length()) if (optJSONObject(i)?.optString("key") == key) return i
        return -1
    }

    private fun String?.cleanText(max: Int): String? = this
        ?.replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), " ")
        ?.trim()
        ?.take(max)
        ?.takeIf { it.isNotBlank() }
}
