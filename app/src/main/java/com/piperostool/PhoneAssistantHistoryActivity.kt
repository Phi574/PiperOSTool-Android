package com.piperostool

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

class PhoneAssistantHistoryActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout
    private var ready = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content = PhoneAssistantUi.page(this, getString(R.string.phone_assistant_history_title))
        PiperCoreGate.guard(this, "Trợ lý điện thoại · Lịch sử thông báo") {
            ready = true
            refresh()
        }
    }

    override fun onResume() {
        super.onResume()
        if (ready) refresh()
    }

    private fun refresh() {
        lifecycleScope.launch {
            val entries = withContext(Dispatchers.IO) {
                PhoneAssistantReminderScheduler.refreshHistory(applicationContext)
                PhoneAssistantHistory.entries(applicationContext)
            }
            if (!isFinishing && !isDestroyed) render(entries)
        }
    }

    private fun render(entries: List<AssistantHistoryEntry>) {
        while (content.childCount > 1) content.removeViewAt(content.childCount - 1)
        content.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_history_summary)))
        if (entries.isEmpty()) {
            content.addView(PhoneAssistantUi.card(this).apply {
                addView(PhoneAssistantUi.body(this@PhoneAssistantHistoryActivity, getString(R.string.phone_assistant_history_empty)))
            })
            return
        }
        val labels = mapOf(
            PhoneAssistantStore.INTERVAL_CALLS to R.string.phone_assistant_category_calls,
            PhoneAssistantStore.INTERVAL_SMS to R.string.phone_assistant_category_sms,
            PhoneAssistantStore.INTERVAL_EMAIL to R.string.phone_assistant_category_email,
            PhoneAssistantStore.INTERVAL_APPS to R.string.phone_assistant_category_apps,
            PhoneAssistantStore.INTERVAL_CALENDAR to R.string.phone_assistant_category_calendar
        )
        val dateFormat = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        entries.groupBy { it.category }.forEach { (category, group) ->
            content.addView(PhoneAssistantUi.section(this, getString(labels[category] ?: R.string.phone_assistant_category_apps)))
            group.forEach { entry ->
                val card = PhoneAssistantUi.card(this, 12).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                text.addView(PhoneAssistantUi.title(this, entry.title))
                if (entry.detail.isNotBlank() && entry.detail != entry.title)
                    text.addView(PhoneAssistantUi.body(this, entry.detail))
                text.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_history_received,
                    dateFormat.format(Date(entry.receivedAt)))))
                text.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_history_count, entry.reminders)))
                card.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
                card.addView(ImageButton(this).apply {
                    setTag(R.id.piper_preserve_modern_colors, true)
                    setImageResource(R.drawable.ic_assistant_history_delete)
                    imageTintList = android.content.res.ColorStateList.valueOf(
                        if (PiperModernUi.isDark(this@PhoneAssistantHistoryActivity)) 0xfff87171.toInt() else 0xffb91c1c.toInt())
                    background = null
                    setPadding(PhoneAssistantUi.dp(this@PhoneAssistantHistoryActivity, 10), 0,
                        PhoneAssistantUi.dp(this@PhoneAssistantHistoryActivity, 10), 0)
                    contentDescription = getString(R.string.phone_assistant_history_delete)
                    setOnClickListener {
                        PhoneAssistantHistory.remove(this@PhoneAssistantHistoryActivity, entry)
                        refresh()
                    }
                }, LinearLayout.LayoutParams(PhoneAssistantUi.dp(this, 44), PhoneAssistantUi.dp(this, 44)))
                content.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = PhoneAssistantUi.dp(this@PhoneAssistantHistoryActivity, 8)
                })
            }
        }
    }
}
