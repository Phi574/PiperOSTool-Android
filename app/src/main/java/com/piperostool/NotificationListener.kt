package com.piperostool

import android.app.Notification
import android.content.ComponentName
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.NotificationListenerService.RankingMap
import android.service.notification.StatusBarNotification

class NotificationListener : NotificationListenerService() {
    private val handler = Handler(Looper.getMainLooper())
    private val rebind = Runnable {
        if (PhoneAssistantStore.enabled(applicationContext) && PhoneAssistantStore.notificationListenerAllowed(applicationContext)) {
            runCatching { requestRebind(ComponentName(this, NotificationListener::class.java)) }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        handler.removeCallbacks(rebind)
        if (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser != null &&
            PhoneAssistantStore.enabled(applicationContext)) {
            activeNotifications?.take(100)?.forEach(::forwardNotificationToCore)
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null) return
        sbn?.let(::forwardNotificationToCore)
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
        reason: Int
    ) {
        super.onNotificationRemoved(sbn, rankingMap, reason)
        if (reason == REASON_CLICK) {
            val notification = sbn ?: return
            com.piperos.services.sdk.PiperServicesSdk.invokeFeature(
                applicationContext,
                com.piperos.services.sdk.PiperServicesSdk.Feature.PHONE_ASSISTANT,
                "remove_notification",
                Bundle().apply { putString("notification_key", notification.key) }
            ) { }
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        handler.removeCallbacks(rebind)
        rebind.run()
    }

    override fun onDestroy() {
        handler.removeCallbacks(rebind)
        super.onDestroy()
    }

    private fun forwardNotificationToCore(notification: StatusBarNotification) {
        val packageName = notification.packageName
        if (packageName == applicationContext.packageName) return
        if (!PhoneAssistantStore.enabled(applicationContext) || !PhoneAssistantStore.isWatchingApp(applicationContext, packageName)) return
        val includeContent = PhoneAssistantStore.showNotificationPreview(applicationContext, packageName)
        val extras = notification.notification.extras
        val key = notification.key ?: "$packageName:${notification.id}:${notification.tag.orEmpty()}"
        val arguments = Bundle().apply {
            putString("notification_key", key)
            putString("package_name", packageName)
            putString("title", if (includeContent) extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty() else "")
            putString("text", if (includeContent) (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty() else "")
            putString("category", notification.notification.category.orEmpty())
            putLong("posted_at", notification.postTime)
        }
        com.piperos.services.sdk.PiperServicesSdk.invokeFeature(
            applicationContext,
            com.piperos.services.sdk.PiperServicesSdk.Feature.PHONE_ASSISTANT,
            "capture_notification",
            arguments
        ) { }
    }
}
