package com.piperostool

import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationManagerCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

internal data class AssistantHistoryEntry(
    val category: String, val key: String, val packageName: String,
    val title: String, val detail: String, val receivedAt: Long, val reminders: Int
)

/** Only unresolved items are retained. Source notifications are owned by the listener. */
internal object PhoneAssistantHistory {
    private const val PREFS = "phone_assistant_history"
    private val lock = Any()
    private const val RETENTION = 7L * 24 * 60 * 60 * 1000

    fun replace(context: Context, category: String, entries: List<AssistantHistoryEntry>) = synchronized(lock) {
        val array = JSONArray()
        entries.forEach { e ->
            array.put(JSONObject().put("key", e.key).put("title", e.title).put("detail", e.detail)
                .put("at", e.receivedAt).put("package", e.packageName))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(category, array.toString()).apply()
    }

    fun entries(context: Context): List<AssistantHistoryEntry> = synchronized(lock) {
        if (!PhoneAssistantStore.enabled(context)) return@synchronized emptyList()
        val now = System.currentTimeMillis()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val result = mutableListOf<AssistantHistoryEntry>()
        listOf(PhoneAssistantStore.INTERVAL_CALLS, PhoneAssistantStore.INTERVAL_SMS,
            PhoneAssistantStore.INTERVAL_CALENDAR).forEach { category ->
            val array = runCatching { JSONArray(prefs.getString(category, "[]")) }.getOrElse { JSONArray() }
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val key = item.optString("key")
                val at = item.optLong("at")
                if (at <= 0 || now - at > RETENTION || PhoneAssistantStore.isHandled(context, category, key)) continue
                if (category == PhoneAssistantStore.INTERVAL_CALENDAR && at < now) continue
                result += AssistantHistoryEntry(category, key, item.optString("package"), item.optString("title"),
                    item.optString("detail"), at, PhoneAssistantStore.reminderCount(context, category, key))
            }
        }
        PhoneAssistantStore.pendingNotificationEvents(context).forEach { event ->
            val category = if (PhoneAssistantResponseCatalog.notificationKind(event.packageName, event.notificationCategory) == "email")
                PhoneAssistantStore.INTERVAL_EMAIL else PhoneAssistantStore.INTERVAL_APPS
            if (PhoneAssistantStore.isWatchingApp(context, event.packageName) && !PhoneAssistantStore.isHandled(context, category, event.key)) {
                val label = runCatching { context.packageManager.getApplicationLabel(
                    context.packageManager.getApplicationInfo(event.packageName, 0)).toString() }.getOrDefault(event.packageName)
                result += AssistantHistoryEntry(category, event.key, event.packageName,
                    event.title.ifBlank { label }, event.text.ifBlank { label }, event.postedAt, event.reminderCount)
            }
        }
        result.sortedByDescending { it.receivedAt }
    }

    fun clear(context: Context) {
        entries(context).forEach { remove(context, it) }
        synchronized(lock) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply() }
    }

    fun remove(context: Context, entry: AssistantHistoryEntry) {
        PhoneAssistantStore.markEventHandled(context, entry.category, entry.key)
        if (entry.category == PhoneAssistantStore.INTERVAL_APPS || entry.category == PhoneAssistantStore.INTERVAL_EMAIL) {
            PhoneAssistantStore.removeNotification(context, entry.key)
            PhoneAssistantTargets.forget(entry.key)
        }
        runCatching { NotificationManagerCompat.from(context).cancel(entry.key.hashCode()) }
        runCatching { NotificationManagerCompat.from(context).cancel(entry.key.hashCode() xor 0x40000000) }
    }
}

/** PendingIntents cannot be serialized to disk. The source app's launch intent is the fallback. */
internal object PhoneAssistantTargets {
    private val targets = ConcurrentHashMap<String, PendingIntent>()
    fun remember(key: String, target: PendingIntent?) { if (target != null) targets[key] = target }
    fun get(key: String): PendingIntent? = targets[key]
    fun forget(key: String) { targets.remove(key) }
}
