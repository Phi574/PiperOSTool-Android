package com.piperostool

import android.service.notification.NotificationListenerService
import android.service.notification.NotificationListenerService.RankingMap
import android.service.notification.StatusBarNotification

class NotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        if (PhoneAssistantStore.enabled(applicationContext)) {
            activeNotifications?.forEach { PhoneAssistantStore.recordNotification(applicationContext, it) }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        sbn?.let { PhoneAssistantStore.recordNotification(applicationContext, it) }
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
        reason: Int
    ) {
        super.onNotificationRemoved(sbn, rankingMap, reason)
        if (reason == REASON_CLICK) {
            sbn?.let { PhoneAssistantStore.removeNotification(applicationContext, it.key) }
        }
    }
}
