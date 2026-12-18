package com.piperostool

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.CallLog
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Telephony
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object PhoneAssistantReminderScheduler {
    private const val REQUEST_CODE = 78231
    private const val CHANNEL_ID = "phone_assistant_reminders"
    private const val PERIOD_MS = 15L * 60L * 1000L

    fun schedule(context: Context) {
        val appContext = context.applicationContext
        if (PhoneAssistantStore.enabled(appContext) && com.google.firebase.auth.FirebaseAuth.getInstance().currentUser != null) {
            PhoneAssistantBackground.startWatchdog(appContext)
        }
        com.piperos.services.sdk.PiperServicesSdk.refreshPhoneAssistant(appContext) { response ->
            if (!response.ok) cancelLocally(appContext)
        }
    }

    fun cancel(context: Context) {
        val appContext = context.applicationContext
        PhoneAssistantBackground.cancel(appContext)
        com.piperos.services.sdk.PiperServicesSdk.refreshPhoneAssistant(appContext) { response ->
            if (!response.ok) cancelLocally(appContext)
        }
    }

    internal fun reconcileFromServices(context: Context) {
        if (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null ||
            !PhoneAssistantStore.enabled(context)
        ) {
            cancelLocally(context)
            PhoneAssistantBackground.cancel(context)
        } else {
            scheduleLocally(context)
            PhoneAssistantBackground.startWatchdog(context)
            PhoneAssistantBackground.restoreEvents(context)
        }
    }

    private fun scheduleLocally(context: Context) {
        if (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null) {
            cancelLocally(context)
            return
        }
        if (!PhoneAssistantStore.enabled(context)) return
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, PhoneAssistantReminderReceiver::class.java)
        val pending = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val inQuietHours = PhoneAssistantStore.isQuietTime(context)
        if (inQuietHours) PhoneAssistantStore.setWasQuietAtLastCheck(context, true)
        val canNotify = PhoneAssistantStore.notificationsAllowedForThisApp(context) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        if (!PhoneAssistantStore.quietScheduleEnabled(context) && !PhoneAssistantStore.hasDeferredReminders(context)) {
            cancelLocally(context)
            return
        }
        val delay = when {
            inQuietHours -> millisUntilMinute(context, PhoneAssistantStore.quietResumeMinute(context))
            canNotify && PhoneAssistantStore.hasDeferredReminders(context) -> TimeUnit.SECONDS.toMillis(15)
            PhoneAssistantStore.quietScheduleEnabled(context) -> millisUntilMinute(context, PhoneAssistantStore.quietRestMinute(context))
            else -> PERIOD_MS
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + delay.coerceAtLeast(1_000L), pending)
    }

    private fun millisUntilMinute(context: Context, minuteOfDay: Int): Long {
        val now = System.currentTimeMillis()
        val target = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, minuteOfDay / 60)
            set(java.util.Calendar.MINUTE, minuteOfDay % 60)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
            if (timeInMillis <= now) add(java.util.Calendar.DAY_OF_YEAR, 1)
        }
        return target.timeInMillis - now
    }

    private fun cancelLocally(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, PhoneAssistantReminderReceiver::class.java),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) ?: return
        manager.cancel(pending)
        pending.cancel()
    }

    private fun isAuthorized(context: Context): Boolean {
        val authorized = CountDownLatch(1)
        var operationAllowed = false
        com.piperos.services.sdk.PiperServicesSdk.authorizeFeature(
            context,
            com.piperos.services.sdk.PiperServicesSdk.Feature.PHONE_ASSISTANT,
            "remind"
        ) { response ->
            operationAllowed = response.ok && response.values.getBoolean("authorized")
            authorized.countDown()
        }
        return runCatching { authorized.await(8, TimeUnit.SECONDS) && operationAllowed }.getOrDefault(false)
    }

    @Synchronized
    internal fun runNotificationChecks(context: Context): Boolean {
        if (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null || !PhoneAssistantStore.enabled(context)) return true
        if (!PhoneAssistantStore.notificationsAllowedForThisApp(context) ||
            !NotificationManagerCompat.from(context).areNotificationsEnabled()) return true
        if (!isAuthorized(context)) return false
        if (PhoneAssistantStore.isQuietTime(context)) {
            PhoneAssistantStore.setWasQuietAtLastCheck(context, true)
            return true
        }
        createChannel(context)
        checkPendingAppNotifications(context)
        return true
    }

    @Synchronized
    internal fun runChecks(context: Context): Boolean {
        if (!isAuthorized(context)) {
            return false
        }
        if (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null) return true
        if (!PhoneAssistantStore.enabled(context)) return true
        createChannel(context)
        if (!PhoneAssistantStore.notificationsAllowedForThisApp(context) ||
            !NotificationManagerCompat.from(context).areNotificationsEnabled()
        ) return true
        if (PhoneAssistantStore.isQuietTime(context)) {
            PhoneAssistantStore.setWasQuietAtLastCheck(context, true)
            return true
        }

        val resumingAfterQuiet = PhoneAssistantStore.wasQuietAtLastCheck(context)
        PhoneAssistantStore.setWasQuietAtLastCheck(context, false)
        if (!resumingAfterQuiet && hasBacklog(context)) {
            deliverNextDeferred(context)
            return true
        }

        if (resumingAfterQuiet) PhoneAssistantStore.setCollectingDeferredBatch(context, true)
        try {
            checkMissedCalls(context)
            checkUnansweredSms(context)
            checkCalendar(context)
            checkPendingAppNotifications(context)
        } finally {
            if (resumingAfterQuiet) PhoneAssistantStore.setCollectingDeferredBatch(context, false)
        }
        if (resumingAfterQuiet && hasBacklog(context)) deliverNextDeferred(context)
        return true
    }

    internal fun rearmFallback(context: Context) {
        if (PhoneAssistantStore.enabled(context) && com.google.firebase.auth.FirebaseAuth.getInstance().currentUser != null) {
            scheduleLocally(context)
        }
    }

    private fun hasBacklog(context: Context) = PhoneAssistantStore.hasDeferredReminders(context)

    private fun deliverNextDeferred(context: Context) {
        val queued = PhoneAssistantStore.takeNextDeferredReminder(context) ?: return
        refreshHistory(context)
        if (PhoneAssistantHistory.entries(context).none { it.category == queued.category && it.key == queued.eventKey }) return
        val target = queued.targetIntentUri.takeIf(String::isNotBlank)?.let { encoded ->
            runCatching { Intent.parseUri(encoded, Intent.URI_INTENT_SCHEME) }.getOrNull()
        }
        showReminder(context, queued.id, queued.title, queued.message, target, queued.category, queued.eventKey)
    }

    fun postTestNotification(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) return false
        if (!PhoneAssistantStore.notificationsAllowedForThisApp(context) ||
            !NotificationManagerCompat.from(context).areNotificationsEnabled()
        ) return false

        return runCatching {
            createChannel(context)
            val notification = NotificationCompat.Builder(context, channelId(context))
                .setSmallIcon(R.mipmap.ic_launcher_foreground)
                .setContentTitle(context.getString(R.string.phone_assistant_test_notification_title))
                .setContentText(context.getString(R.string.phone_assistant_test_notification_body))
                .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.phone_assistant_test_notification_body)))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(context).notify(TEST_NOTIFICATION_ID, notification)
            true
        }.getOrDefault(false)
    }

    private const val TEST_NOTIFICATION_ID = 78232

    internal fun refreshHistory(context: Context) {
        if (!PhoneAssistantStore.enabled(context)) return
        PhoneAssistantReadState.reconcile(context)
        checkMissedCalls(context, collectOnly = true)
        checkUnansweredSms(context, collectOnly = true)
        checkCalendar(context, collectOnly = true)
    }

    private fun checkMissedCalls(context: Context, collectOnly: Boolean = false) {
        if (!PhoneAssistantStore.hasPermission(context, android.Manifest.permission.READ_CALL_LOG)) {
            PhoneAssistantHistory.replace(context, PhoneAssistantStore.INTERVAL_CALLS, emptyList())
            return
        }
        val candidates = mutableListOf<AssistantHistoryEntry>()
        val now = System.currentTimeMillis()
        val cutoff = now - TimeUnit.DAYS.toMillis(7)
        val columns = arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.TYPE, CallLog.Calls.IS_READ)
        val calls = runCatching {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                columns,
                "${CallLog.Calls.DATE} >= ?",
                arrayOf(cutoff.toString()),
                "${CallLog.Calls.DATE} DESC"
            )?.use { cursor ->
                buildList {
                    val numberIndex = cursor.getColumnIndex(CallLog.Calls.NUMBER)
                    val dateIndex = cursor.getColumnIndex(CallLog.Calls.DATE)
                    val typeIndex = cursor.getColumnIndex(CallLog.Calls.TYPE)
                    val readIndex = cursor.getColumnIndex(CallLog.Calls.IS_READ)
                    while (cursor.moveToNext()) add(
                        CallRow(
                            cursor.getString(numberIndex).orEmpty(),
                            cursor.getLong(dateIndex),
                            cursor.getInt(typeIndex),
                            readIndex >= 0 && cursor.getInt(readIndex) == 1
                        )
                    )
                }
            }.orEmpty()
        }.getOrDefault(emptyList())
        val missed = calls.filter { it.type == CallLog.Calls.MISSED_TYPE && !it.read }
        missed.mapNotNull { call ->
            val normalized = call.number.filter(Char::isDigit).takeLast(9)
            normalized.takeIf { it.isNotBlank() }?.let { it to call }
        }.groupBy({ it.first }, { it.second }).forEach { (normalized, callsForNumber) ->
            val call = callsForNumber.maxByOrNull { it.date } ?: return@forEach
            val returned = calls.any { later ->
                later.type == CallLog.Calls.OUTGOING_TYPE && later.date > call.date &&
                    later.number.filter(Char::isDigit).takeLast(9) == normalized
            }
            val key = "${normalized}_${call.date}"
            val name = contactName(context, call.number)
            val sender = name ?: call.number
            if (!returned && !PhoneAssistantStore.isHandled(context, PhoneAssistantStore.INTERVAL_CALLS, key)) {
                candidates += AssistantHistoryEntry(PhoneAssistantStore.INTERVAL_CALLS, key, "",
                    context.getString(R.string.phone_assistant_missed_call_title_from, sender), sender, call.date, 0)
            }
            if (!collectOnly && !returned && PhoneAssistantStore.shouldRemind(context, PhoneAssistantStore.INTERVAL_CALLS, key, call.date)) {
                val eventAt = call.date
                val recentCount = callsForNumber.count { eventAt - it.date <= TimeUnit.DAYS.toMillis(1) }.coerceAtLeast(1)
                val reminderCount = PhoneAssistantStore.reminderCount(context, PhoneAssistantStore.INTERVAL_CALLS, key)
                val minutesSince = TimeUnit.MILLISECONDS.toMinutes((now - eventAt).coerceAtLeast(0)).toInt()
                val catalogBody = if (PhoneAssistantStore.advancedEnabled(context)) {
                    PhoneAssistantResponseCatalog.missedCall(
                        context = context,
                        caller = sender,
                        eventAt = eventAt,
                        count = recentCount,
                        unknownNumber = name == null,
                        followUp = reminderCount > 0,
                        minutes = minutesSince
                    )
                } else null
                val body = catalogBody ?: if (PhoneAssistantStore.advancedEnabled(context)) {
                    context.getString(
                        R.string.phone_assistant_call_context_body,
                        PhoneAssistantStore.periodOfDay(context, eventAt),
                        PhoneAssistantStore.formattedEventTime(context, eventAt),
                        sender
                    )
                } else context.getString(R.string.phone_assistant_missed_call_body, sender)
                val reminder = PhoneAssistantStore.applyRandomTemplate(
                    context,
                    context.getString(R.string.phone_assistant_missed_call_title_from, sender),
                    body,
                    app = context.getString(R.string.phone_assistant_title),
                    eventType = context.getString(R.string.phone_assistant_event_type_call),
                    sender = sender,
                    phone = call.number,
                    summary = "",
                    eventAt = eventAt,
                    count = recentCount,
                    minutes = minutesSince
                )
                postReminder(
                    context,
                    key.hashCode(),
                    reminder.first,
                    reminder.second,
                    Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", call.number, null)),
                    PhoneAssistantStore.INTERVAL_CALLS,
                    key
                )
            }
        }
        PhoneAssistantHistory.replace(context, PhoneAssistantStore.INTERVAL_CALLS, candidates)
    }

    private fun checkUnansweredSms(context: Context, collectOnly: Boolean = false) {
        if (!PhoneAssistantStore.hasPermission(context, android.Manifest.permission.READ_SMS)) {
            PhoneAssistantHistory.replace(context, PhoneAssistantStore.INTERVAL_SMS, emptyList())
            return
        }
        val candidates = mutableListOf<AssistantHistoryEntry>()
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(7)
        val columns = arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.BODY, Telephony.Sms.READ)
        val sms = runCatching {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                columns,
                "${Telephony.Sms.DATE} >= ?",
                arrayOf(cutoff.toString()),
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                buildList {
                    val addressIndex = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                    val dateIndex = cursor.getColumnIndex(Telephony.Sms.DATE)
                    val typeIndex = cursor.getColumnIndex(Telephony.Sms.TYPE)
                    val bodyIndex = cursor.getColumnIndex(Telephony.Sms.BODY)
                    val readIndex = cursor.getColumnIndex(Telephony.Sms.READ)
                    while (cursor.moveToNext()) add(
                        SmsRow(
                            cursor.getString(addressIndex).orEmpty(),
                            cursor.getLong(dateIndex),
                            cursor.getInt(typeIndex),
                            cursor.getString(bodyIndex).orEmpty(),
                            readIndex >= 0 && cursor.getInt(readIndex) == 1
                        )
                    )
                }
            }.orEmpty()
        }.getOrDefault(emptyList())
        sms.filter { it.type == Telephony.Sms.MESSAGE_TYPE_INBOX && !it.read }.forEach { message ->
            val replied = sms.any { later ->
                later.type == Telephony.Sms.MESSAGE_TYPE_SENT && later.date > message.date && sameNumber(later.address, message.address)
            }
            val key = "${message.address}_${message.date}"
            val sender = contactName(context, message.address) ?: message.address
            if (!replied && !PhoneAssistantStore.isHandled(context, PhoneAssistantStore.INTERVAL_SMS, key)) {
                candidates += AssistantHistoryEntry(PhoneAssistantStore.INTERVAL_SMS, key, "",
                    context.getString(R.string.phone_assistant_sms_title_from, sender), message.body, message.date, 0)
            }
            if (!collectOnly && !replied && PhoneAssistantStore.shouldRemind(context, PhoneAssistantStore.INTERVAL_SMS, key, message.date)) {
                val body = if (PhoneAssistantStore.advancedEnabled(context)) {
                    context.getString(
                        R.string.phone_assistant_sms_context_body,
                        PhoneAssistantStore.periodOfDay(context, message.date),
                        PhoneAssistantStore.formattedEventTime(context, message.date),
                        sender,
                        message.body.ifBlank { context.getString(R.string.phone_assistant_message_content_unavailable) }
                    )
                } else context.getString(R.string.phone_assistant_sms_body, sender)
                val reminder = PhoneAssistantStore.applyRandomTemplate(
                    context,
                    context.getString(R.string.phone_assistant_sms_title_from, sender),
                    body,
                    app = context.getString(R.string.phone_assistant_category_sms),
                    eventType = context.getString(R.string.phone_assistant_event_type_message),
                    sender = sender,
                    phone = message.address,
                    summary = message.body,
                    eventAt = message.date
                )
                postReminder(
                    context,
                    key.hashCode(),
                    reminder.first,
                    reminder.second,
                    Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", message.address, null)),
                    PhoneAssistantStore.INTERVAL_SMS,
                    key
                )
            }
        }
        PhoneAssistantHistory.replace(context, PhoneAssistantStore.INTERVAL_SMS, candidates)
    }

    private fun checkCalendar(context: Context, collectOnly: Boolean = false) {
        if (!PhoneAssistantStore.hasPermission(context, android.Manifest.permission.READ_CALENDAR)) {
            PhoneAssistantHistory.replace(context, PhoneAssistantStore.INTERVAL_CALENDAR, emptyList())
            return
        }
        val candidates = mutableListOf<AssistantHistoryEntry>()
        val now = System.currentTimeMillis()
        val horizon = now + TimeUnit.DAYS.toMillis(1)
        val instances = CalendarContract.Instances.CONTENT_URI.buildUpon().apply {
            ContentUrisHelper.appendRange(this, now, horizon)
        }.build()
        val columns = arrayOf(CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN)
        runCatching {
            context.contentResolver.query(instances, columns, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { cursor ->
                val idIndex = cursor.getColumnIndex(CalendarContract.Instances.EVENT_ID)
                val titleIndex = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
                val beginIndex = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
                while (cursor.moveToNext()) {
                    val eventId = cursor.getLong(idIndex)
                    val title = cursor.getString(titleIndex).orEmpty().ifBlank { context.getString(R.string.phone_assistant_calendar_event) }
                    val begin = cursor.getLong(beginIndex)
                    val interval = PhoneAssistantStore.interval(context, PhoneAssistantStore.INTERVAL_CALENDAR)
                    if (begin - now <= TimeUnit.MINUTES.toMillis(interval.toLong())) {
                        val key = "${eventId}_$begin"
                        if (!PhoneAssistantStore.isHandled(context, PhoneAssistantStore.INTERVAL_CALENDAR, key)) {
                            candidates += AssistantHistoryEntry(PhoneAssistantStore.INTERVAL_CALENDAR, key, "",
                                context.getString(R.string.phone_assistant_calendar_title), title, begin, 0)
                        }
                        if (!collectOnly && PhoneAssistantStore.shouldRemind(context, PhoneAssistantStore.INTERVAL_CALENDAR, key, now - TimeUnit.MINUTES.toMillis(interval.toLong()))) {
                            postReminder(
                                context,
                                key.hashCode(),
                                context.getString(R.string.phone_assistant_calendar_title),
                                context.getString(R.string.phone_assistant_calendar_body, title),
                                Intent(Intent.ACTION_VIEW, android.content.ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)),
                                PhoneAssistantStore.INTERVAL_CALENDAR,
                                key
                            )
                        }
                    }
                }
            }
        }
        PhoneAssistantHistory.replace(context, PhoneAssistantStore.INTERVAL_CALENDAR, candidates)
    }

    private fun checkPendingAppNotifications(context: Context) {
        PhoneAssistantReadState.reconcile(context)
        val packages = PhoneAssistantStore.watchedPackages(context)
        val labels = PhoneAssistantStore.installedLaunchableApps(context).associate { it.packageName to it.label }
        PhoneAssistantStore.pendingNotificationEvents(context)
            .filter { it.packageName in packages }
            .forEach { event ->
                val packageName = event.packageName
                val kind = PhoneAssistantResponseCatalog.notificationKind(packageName, event.notificationCategory)
                val email = kind == "email"
                val category = if (email) PhoneAssistantStore.INTERVAL_EMAIL else PhoneAssistantStore.INTERVAL_APPS
                val minutes = PhoneAssistantStore.reminderInterval(context, category, packageName)
                if (System.currentTimeMillis() - event.postedAt < TimeUnit.MINUTES.toMillis(minutes.toLong())) return@forEach
                if (event.lastRemindedAt > 0 && System.currentTimeMillis() - event.lastRemindedAt < TimeUnit.MINUTES.toMillis(minutes.toLong())) return@forEach
                val label = labels[packageName] ?: packageName
                val advanced = PhoneAssistantStore.advancedEnabled(context)
                val previewAllowed = PhoneAssistantStore.showNotificationPreview(context, packageName)
                val sender = event.title.takeIf { previewAllowed }.orEmpty()
                val summary = event.text.takeIf { previewAllowed }.orEmpty()
                val (title, fallbackBody) = PhoneAssistantResponseCatalog.appNotificationReminder(
                    context = context,
                    packageName = packageName,
                    appLabel = label,
                    notificationCategory = event.notificationCategory,
                    sender = sender,
                    content = summary,
                    eventAt = event.postedAt,
                    advanced = advanced,
                    followUp = advanced && event.lastRemindedAt > 0
                )
                val minutesSince = TimeUnit.MILLISECONDS.toMinutes(
                    (System.currentTimeMillis() - event.postedAt).coerceAtLeast(0)
                ).toInt()
                val reminder = PhoneAssistantStore.applyRandomTemplate(
                    context,
                    title,
                    fallbackBody,
                    app = label,
                    eventType = PhoneAssistantResponseCatalog.notificationKindLabel(context, packageName, event.notificationCategory),
                    sender = sender.ifBlank { label },
                    phone = "",
                    summary = summary,
                    eventAt = event.postedAt,
                    count = if (event.lastRemindedAt > 0) 2 else 1,
                    minutes = minutesSince
                )
                val launch = packageManagerLaunchIntent(context, packageName)
                postReminder(context, event.key.hashCode(), reminder.first, reminder.second, launch, category, event.key)
            }
    }

    private fun contactName(context: Context, number: String): String? {
        if (!PhoneAssistantStore.hasPermission(context, android.Manifest.permission.READ_CONTACTS)) return null
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return runCatching {
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
    }

    private fun sameNumber(first: String, second: String): Boolean {
        val a = first.filter(Char::isDigit).takeLast(9)
        val b = second.filter(Char::isDigit).takeLast(9)
        return a.isNotBlank() && a == b
    }

    private fun packageManagerLaunchIntent(context: Context, packageName: String): Intent? =
        runCatching { context.packageManager.getLaunchIntentForPackage(packageName) }.getOrNull()

    private fun postReminder(
        context: Context,
        id: Int,
        title: String,
        message: String,
        intent: Intent?,
        category: String,
        eventKey: String
    ) {
        if (PhoneAssistantStore.isQuietTime(context) ||
            PhoneAssistantStore.isCollectingDeferredBatch(context) ||
            hasBacklog(context)
        ) {
            PhoneAssistantStore.enqueueDeferredReminder(context, id, title, message, intent, category, eventKey)
            return
        }
        showReminder(context, id, title, message, intent, category, eventKey)
    }

    private fun showReminder(
        context: Context,
        id: Int,
        title: String,
        message: String,
        intent: Intent?,
        category: String,
        eventKey: String
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) return
        if (PhoneAssistantStore.isHandled(context, category, eventKey)) return
        val openIntent = Intent(context, PhoneAssistantReminderOpenActivity::class.java)
            .putExtra(PhoneAssistantReminderOpenActivity.EXTRA_CATEGORY, category)
            .putExtra(PhoneAssistantReminderOpenActivity.EXTRA_EVENT_KEY, eventKey)
            .putExtra(PhoneAssistantReminderOpenActivity.EXTRA_TARGET, intent)
        val pending = PendingIntent.getActivity(
            context,
            id,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val spokenTitle = title.toTtsFriendlyText()
        val spokenMessage = message.toTtsFriendlyText()
        val manager = NotificationManagerCompat.from(context)
        val alertChannel = if (Build.VERSION.SDK_INT >= 36) createAlertChannel(context) else null
        val alertChannelAvailable = alertChannel != null
        fun build(channel: String, transient: Boolean): android.app.Notification {
            val builder = NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.mipmap.ic_launcher_foreground)
                .setContentTitle(spokenTitle)
                .setContentText(spokenMessage)
                .setStyle(NotificationCompat.BigTextStyle().bigText(spokenMessage))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setPriority(if (transient) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(pending)
            if (transient) builder.setTimeoutAfter(15_000L)
            else if (Build.VERSION.SDK_INT >= 36 && alertChannelAvailable) builder.setSilent(true)
            return builder.build()
        }
        // Android only promotes ongoing, user-initiated activities to Live Updates.
        // A short, high-importance alert can be shown by supported devices for reminders.
        val sent = runCatching {
            manager.notify(id, build(channelId(context), false))
            if (alertChannel != null) manager.notify(id xor 0x40000000, build(alertChannel, true))
        }.isSuccess
        if (sent) {
            if (category == PhoneAssistantStore.INTERVAL_APPS || category == PhoneAssistantStore.INTERVAL_EMAIL)
                PhoneAssistantStore.markNotificationReminded(context, eventKey)
            else PhoneAssistantStore.markReminderSent(context, category, eventKey)
        }
    }

    private fun createAlertChannel(context: Context): String? {
        if (Build.VERSION.SDK_INT < 26) return null
        val manager = context.getSystemService(NotificationManager::class.java) ?: return null
        val id = "${channelId(context)}_alert"
        if (manager.getNotificationChannel(id) == null) {
            val audio = android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            manager.createNotificationChannel(NotificationChannel(
                id, context.getString(R.string.phone_assistant_brief_alert_channel), NotificationManager.IMPORTANCE_HIGH
            ).apply {
                setSound(PhoneAssistantStore.notificationSoundUri(context), audio)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
            })
        }
        return id.takeIf { manager.getNotificationChannel(it)?.importance == NotificationManager.IMPORTANCE_HIGH }
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val id = channelId(context)
        if (manager.getNotificationChannel(id) != null) return
        val sound = PhoneAssistantStore.notificationSoundUri(context)
        val audioAttributes = android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        manager.createNotificationChannel(
            NotificationChannel(id, context.getString(R.string.phone_assistant_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(sound, audioAttributes)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
            }
        )
    }

    private fun channelId(context: Context): String {
        val sound = PhoneAssistantStore.notificationSoundUri(context)?.toString() ?: "silent"
        return "${CHANNEL_ID}_${Integer.toHexString(sound.hashCode())}"
    }

    private data class CallRow(val number: String, val date: Long, val type: Int, val read: Boolean)
    private data class SmsRow(val address: String, val date: Long, val type: Int, val body: String, val read: Boolean)
}

private object ContentUrisHelper {
    fun appendRange(builder: Uri.Builder, begin: Long, end: Long) {
        builder.appendPath(begin.toString()).appendPath(end.toString())
    }
}

class PhoneAssistantReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (!PhoneAssistantStore.enabled(context)) return
        PhoneAssistantBackground.requestSync(context.applicationContext)
    }
}

class PhoneAssistantBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED) && PhoneAssistantStore.enabled(context)) {
            PhoneAssistantReminderScheduler.schedule(context)
            PhoneAssistantBackground.startWatchdog(context)
            PhoneAssistantBackground.ensureForeground(context)
        }
    }
}
