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
            val active = runCatching { activeNotifications }.getOrNull() ?: return
            val keys = active.mapTo(HashSet()) { it.key }
            PhoneAssistantStore.pendingNotificationEvents(this).filter { it.key !in keys }.forEach {
                PhoneAssistantStore.removeNotification(this, it.key)
                PhoneAssistantTargets.forget(it.key)
            }
            active.take(100).forEach(::forwardNotificationToCore)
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
        val notification = sbn ?: return
        if (notification.packageName == packageName || !PhoneAssistantStore.isWatchingApp(this, notification.packageName)) return
        val key = notification.key
        PhoneAssistantTargets.forget(key)
        // Removal covers clicks, dismissals and source-app cancellations.
        PhoneAssistantStore.markEventHandled(applicationContext, PhoneAssistantStore.INTERVAL_APPS, key)
        PhoneAssistantStore.markEventHandled(applicationContext, PhoneAssistantStore.INTERVAL_EMAIL, key)
        com.piperos.services.sdk.PiperServicesSdk.invokeFeature(
            applicationContext,
            com.piperos.services.sdk.PiperServicesSdk.Feature.PHONE_ASSISTANT,
            "remove_notification",
            Bundle().apply { putString("notification_key", key) }
        ) { }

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
        val remoteHistory = notification.notification.extras.getCharSequenceArray(Notification.EXTRA_REMOTE_INPUT_HISTORY)
        val style = androidx.core.app.NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification.notification)
        val lastMessage = style?.messages?.lastOrNull()
        val replied = !remoteHistory.isNullOrEmpty() && (lastMessage == null || lastMessage.person == null ||
            (lastMessage.person?.key != null && lastMessage.person?.key == style?.user?.key))
        if (replied) {
            val key = notification.key
            PhoneAssistantStore.markEventHandled(this, PhoneAssistantStore.INTERVAL_APPS, key)
            PhoneAssistantStore.markEventHandled(this, PhoneAssistantStore.INTERVAL_EMAIL, key)
            PhoneAssistantStore.removeNotification(this, key)
            PhoneAssistantTargets.forget(key)
            return
        }
        val flags = notification.notification.flags
        if (flags and (Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_ONGOING_EVENT) != 0) return
        val includeContent = PhoneAssistantStore.showNotificationPreview(applicationContext, packageName)
        val extras = notification.notification.extras
        val key = notification.key ?: "$packageName:${notification.id}:${notification.tag.orEmpty()}"
        PhoneAssistantTargets.remember(key, notification.notification.contentIntent)
        val arguments = Bundle().apply {
            putString("notification_key", key)
            putString("package_name", packageName)
            putString("title", if (includeContent) extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty() else "")
            putString("text", if (includeContent) (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty() else "")
            val fingerprintText = (extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty() + "\u0000" +
                (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT)).toString()).take(4096)
            val fingerprint = java.security.MessageDigest.getInstance("SHA-256")
                .digest(fingerprintText.toByteArray()).joinToString("") { "%02x".format(it) }
            putString("fingerprint", fingerprint)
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
