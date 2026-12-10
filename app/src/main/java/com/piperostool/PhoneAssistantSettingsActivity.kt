package com.piperostool

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class PhoneAssistantSettingsActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout
    private var coreReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content = PhoneAssistantUi.page(this, getString(R.string.phone_assistant_notification_settings))
        PiperCoreGate.guard(this, "Trợ lý điện thoại · Thiết lập thông báo") {
            coreReady = true
            render()
        }
    }

    override fun onResume() {
        super.onResume()
        if (coreReady && ::content.isInitialized) render()
    }

    private fun render() {
        content.removeAllViews()
        content.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_schedule_note)))
        content.addView(PhoneAssistantUi.section(this, getString(R.string.phone_assistant_reminder_intervals)))
        val categories = listOf(
            PhoneAssistantStore.INTERVAL_CALLS to R.string.phone_assistant_category_calls,
            PhoneAssistantStore.INTERVAL_SMS to R.string.phone_assistant_category_sms,
            PhoneAssistantStore.INTERVAL_EMAIL to R.string.phone_assistant_category_email,
            PhoneAssistantStore.INTERVAL_APPS to R.string.phone_assistant_category_apps,
            PhoneAssistantStore.INTERVAL_CALENDAR to R.string.phone_assistant_category_calendar
        )
        categories.forEach { (key, label) ->
            val card = PhoneAssistantUi.card(this, 14)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
            row.addView(PhoneAssistantUi.title(this, getString(label)), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(TextView(this).apply {
                text = getString(R.string.phone_assistant_minutes_value, PhoneAssistantStore.interval(this@PhoneAssistantSettingsActivity, key))
                textSize = 14f
                setTextColor(PiperModernUi.accentColor(this@PhoneAssistantSettingsActivity))
            })
            card.addView(row)
            card.setOnClickListener { chooseInterval(getString(label), PhoneAssistantStore.interval(this, key)) { value ->
                PhoneAssistantStore.setInterval(this, key, value)
                render()
            } }
            content.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = PhoneAssistantUi.dp(this@PhoneAssistantSettingsActivity, 8)
            })
        }

        content.addView(PhoneAssistantUi.section(this, getString(R.string.phone_assistant_per_app_design)))
        val available = PhoneAssistantStore.watchedApps(this)
        if (available.isEmpty()) {
            content.addView(PhoneAssistantUi.card(this).apply {
                addView(PhoneAssistantUi.body(this@PhoneAssistantSettingsActivity, getString(R.string.phone_assistant_no_tracked_apps)))
            })
            return
        }
        available.forEach { app ->
            val card = PhoneAssistantUi.card(this, 13)
            card.addView(PhoneAssistantUi.title(this, app.label))
            val previewSwitch = Switch(this).apply {
                text = getString(R.string.phone_assistant_show_preview)
                setTextColor(PiperModernUi.textColor(this@PhoneAssistantSettingsActivity))
                isChecked = PhoneAssistantStore.showNotificationPreview(this@PhoneAssistantSettingsActivity, app.packageName)
                setOnCheckedChangeListener { _, checked ->
                    PhoneAssistantStore.setShowNotificationPreview(this@PhoneAssistantSettingsActivity, app.packageName, checked)
                }
            }
            card.addView(previewSwitch)
            card.addView(PhoneAssistantUi.body(this, getString(
                R.string.phone_assistant_per_app_interval,
                PhoneAssistantStore.appReminderInterval(this, app.packageName)
            )))
            card.setOnClickListener {
                chooseInterval(app.label, PhoneAssistantStore.appReminderInterval(this, app.packageName)) { value ->
                    PhoneAssistantStore.setAppReminderInterval(this, app.packageName, value)
                    render()
                }
            }
            content.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = PhoneAssistantUi.dp(this@PhoneAssistantSettingsActivity, 9)
            })
        }
    }

    private fun chooseInterval(title: String, current: Int, onChosen: (Int) -> Unit) {
        val picker = NumberPicker(this).apply {
            minValue = 5
            maxValue = 1440
            value = current.coerceIn(minValue, maxValue)
            wrapSelectorWheel = false
        }
        PiperDialog.showCustom(
            context = this,
            title = getString(R.string.phone_assistant_interval_dialog, title),
            content = picker,
            positiveLabel = getString(R.string.phone_assistant_save),
            onPositive = { onChosen(picker.value); true }
        )
    }
}
