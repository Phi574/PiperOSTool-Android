package com.piperostool

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

class PhoneAssistantReminderOpenActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val category = intent.getStringExtra(EXTRA_CATEGORY).orEmpty()
        val key = intent.getStringExtra(EXTRA_EVENT_KEY).orEmpty()
        val source = PhoneAssistantTargets.get(key)
        if (category.isNotBlank() && key.isNotBlank()) {
            PhoneAssistantStore.markEventHandled(this, category, key)
            if (category == PhoneAssistantStore.INTERVAL_APPS || category == PhoneAssistantStore.INTERVAL_EMAIL) {
                PhoneAssistantStore.removeNotification(this, key)
                PhoneAssistantTargets.forget(key)
            }
            runCatching { androidx.core.app.NotificationManagerCompat.from(this).cancel(key.hashCode()) }
            runCatching { androidx.core.app.NotificationManagerCompat.from(this).cancel(key.hashCode() xor 0x40000000) }
        }
        val target = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_TARGET, Intent::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra<Intent>(EXTRA_TARGET)
        val opened = source?.let { runCatching { it.send(); true }.getOrDefault(false) } ?: false
        if (!opened && target != null) runCatching { startActivity(target) }
        finish()
    }

    companion object {
        const val EXTRA_CATEGORY = "phone_assistant_category"
        const val EXTRA_EVENT_KEY = "phone_assistant_event_key"
        const val EXTRA_TARGET = "phone_assistant_target"
    }
}
