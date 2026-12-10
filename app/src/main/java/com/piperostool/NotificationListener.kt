package com.piperostool

import android.service.notification.NotificationListenerService
import android.service.notification.NotificationListenerService.RankingMap
import android.service.notification.StatusBarNotification

class NotificationListener : NotificationListenerService() {
    @Volatile private var servicesAvailable = false
    @Volatile private var nextDependencyCheckAt = 0L

    override fun onListenerConnected() {
        super.onListenerConnected()
        checkServices { available ->
            if (available && com.google.firebase.auth.FirebaseAuth.getInstance().currentUser != null &&
                PhoneAssistantStore.enabled(applicationContext)) {
                activeNotifications?.forEach { PhoneAssistantStore.recordNotification(applicationContext, it) }
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null) return
        val notification = sbn ?: return
        if (servicesAvailable) PhoneAssistantStore.recordNotification(applicationContext, notification)
        else checkServices { available ->
            if (available && PhoneAssistantStore.enabled(applicationContext)) {
                PhoneAssistantStore.recordNotification(applicationContext, notification)
            }
        }
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
        reason: Int
    ) {
        super.onNotificationRemoved(sbn, rankingMap, reason)
        if (servicesAvailable && reason == REASON_CLICK) {
            sbn?.let { PhoneAssistantStore.removeNotification(applicationContext, it.key) }
        }
    }

    override fun onListenerDisconnected() {
        servicesAvailable = false
        super.onListenerDisconnected()
    }

    private fun checkServices(onChecked: (Boolean) -> Unit) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now < nextDependencyCheckAt) {
            onChecked(servicesAvailable)
            return
        }
        nextDependencyCheckAt = now + 30_000L
        com.piperos.services.sdk.PiperServicesSdk.invokeFeature(
            applicationContext,
            com.piperos.services.sdk.PiperServicesSdk.Feature.PHONE_ASSISTANT,
            "status"
        ) { response ->
            servicesAvailable = response.ok
            onChecked(servicesAvailable)
        }
    }
}
