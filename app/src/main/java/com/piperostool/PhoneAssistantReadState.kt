package com.piperostool

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process

/** Optional, conservative signal that the user opened a watched app after a notification. */
internal object PhoneAssistantReadState {
    fun hasUsageAccess(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
        return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) ==
            AppOpsManager.MODE_ALLOWED
    }

    fun reconcile(context: Context) {
        val pending = PhoneAssistantStore.pendingNotificationEvents(context)
        if (pending.isEmpty() || !hasUsageAccess(context)) return
        val manager = context.getSystemService(UsageStatsManager::class.java) ?: return
        val packages = pending.mapTo(HashSet()) { it.packageName }
        val now = System.currentTimeMillis()
        val begin = maxOf(now - 7L * 24 * 60 * 60 * 1000, pending.minOf { it.postedAt })
        val opened = HashMap<String, Long>()
        runCatching {
            val events = manager.queryEvents(begin, now)
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED && event.packageName in packages) {
                    opened[event.packageName] = event.timeStamp
                }
            }
        }.onFailure { return }
        pending.forEach { item ->
            if ((opened[item.packageName] ?: 0L) > item.postedAt) {
                val category = if (PhoneAssistantResponseCatalog.notificationKind(item.packageName, item.notificationCategory) == "email")
                    PhoneAssistantStore.INTERVAL_EMAIL else PhoneAssistantStore.INTERVAL_APPS
                PhoneAssistantStore.markEventHandled(context, category, item.key)
                PhoneAssistantStore.removeNotification(context, item.key)
                PhoneAssistantTargets.forget(item.key)
            }
        }
    }
}
