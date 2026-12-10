package com.piperostool

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

class PhoneAssistantReminderOpenActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PiperCoreGate.guard(this, "Trợ lý điện thoại") {
            openReminderTarget()
        }
    }

    private fun openReminderTarget() {
        if (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null) {
            finish()
            return
        }
        val category = intent.getStringExtra(EXTRA_CATEGORY).orEmpty()
        val key = intent.getStringExtra(EXTRA_EVENT_KEY).orEmpty()
        if (category == PhoneAssistantStore.INTERVAL_APPS || category == PhoneAssistantStore.INTERVAL_EMAIL) {
            PhoneAssistantStore.removeNotification(this, key)
        } else if (category.isNotBlank() && key.isNotBlank()) {
            PhoneAssistantStore.markEventHandled(this, category, key)
        }
        val target = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_TARGET, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_TARGET)
        }
        runCatching { startActivity(target ?: Intent(this, PhoneAssistantActivity::class.java)) }
        finish()
    }

    companion object {
        const val EXTRA_CATEGORY = "phone_assistant_category"
        const val EXTRA_EVENT_KEY = "phone_assistant_event_key"
        const val EXTRA_TARGET = "phone_assistant_target"
    }
}
