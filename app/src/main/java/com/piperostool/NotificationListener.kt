package com.piperostool

import android.app.Notification
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.NotificationListenerService.RankingMap
import android.service.notification.StatusBarNotification

class NotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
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
    }

    private fun forwardNotificationToCore(notification: StatusBarNotification) {
        val packageName = notification.packageName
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
