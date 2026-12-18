package com.piperostool

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.graphics.Color
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.piperos.services.sdk.PiperServicesSdk

class PhoneAssistantActivity : AppCompatActivity() {
    private var coreReady = false
    private lateinit var content: LinearLayout
    private var awaitingNotificationSettings = false
    private var servicesStatusView: TextView? = null
    private var servicesAvailable = false
    private var masterToggle: Switch? = null
    private val singlePermissionRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { render() }
    private val microphoneRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { render() }
    private val exactAlarmRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        PhoneAssistantBackground.setExactEnabled(this, PhoneAssistantBackground.canScheduleExact(this))
        render()
    }

    private val permissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        showNotificationAccessPrompt()
    }

    private val notificationSettings = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        finishEnableFlow()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (com.google.firebase.auth.FirebaseAuth.getInstance().currentUser == null) {
            AccountAccessDialog.show(this) { recreate() }
            return
        }
        content = PhoneAssistantUi.page(this, getString(R.string.phone_assistant_title))
        PiperCoreGate.guard(this, "Trợ lý điện thoại") {
            coreReady = true
            render()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!coreReady || !::content.isInitialized) return
        if (awaitingNotificationSettings) finishEnableFlow() else render()
    }

    private fun render() {
        content.removeAllViews()
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, PhoneAssistantUi.dp(this@PhoneAssistantActivity, 10), 0, PhoneAssistantUi.dp(this@PhoneAssistantActivity, 18))
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.phone_assistant)
            val active = PhoneAssistantStore.enabled(this@PhoneAssistantActivity) &&
                servicesAvailable &&
                PhoneAssistantStore.notificationListenerAllowed(this@PhoneAssistantActivity) &&
                PhoneAssistantStore.notificationsAllowedForThisApp(this@PhoneAssistantActivity) &&
                PhoneAssistantStore.missingRuntimePermissions(this@PhoneAssistantActivity).isEmpty()
            imageTintList = android.content.res.ColorStateList.valueOf(
                if (active) PiperModernUi.accentColor(this@PhoneAssistantActivity)
                else Color.GRAY
            )
            contentDescription = getString(R.string.phone_assistant_title)
        }
        hero.addView(logo, LinearLayout.LayoutParams(PhoneAssistantUi.dp(this, 74), PhoneAssistantUi.dp(this, 74)))
        hero.addView(TextView(this).apply {
            text = getString(R.string.phone_assistant_title)
            textSize = 21f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(PiperModernUi.textColor(this@PhoneAssistantActivity))
            gravity = Gravity.CENTER
            setPadding(0, PhoneAssistantUi.dp(this@PhoneAssistantActivity, 9), 0, 0)
        })
        hero.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_subtitle)).apply {
            gravity = Gravity.CENTER
        })
        content.addView(hero)

        content.addView(PhoneAssistantUi.section(this, getString(R.string.phone_assistant_general)))
        val general = PhoneAssistantUi.card(this)
        val toggle = Switch(this).apply {
            text = getString(R.string.phone_assistant_master_toggle)
            textSize = 15f
            setTextColor(PiperModernUi.textColor(this@PhoneAssistantActivity))
            isChecked = PhoneAssistantStore.enabled(this@PhoneAssistantActivity)
            isEnabled = servicesAvailable || isChecked
            masterToggle = this
            setOnCheckedChangeListener { _, checked ->
                if (checked) beginEnableFlow() else {
                    PhoneAssistantStore.setPendingSetup(this@PhoneAssistantActivity, false)
                    PhoneAssistantStore.setEnabled(this@PhoneAssistantActivity, false)
                    PhoneAssistantReminderScheduler.cancel(this@PhoneAssistantActivity)
                    render()
                }
            }
        }
        general.addView(toggle)
        PhoneAssistantUi.addGap(general, this, 5)
        general.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_permission_summary)))
        PhoneAssistantUi.addGap(general, this, 12)
        general.addView(PhoneAssistantUi.title(this, getString(R.string.phone_assistant_access_status)))
        addPermissionRows(general)
        servicesStatusView = PhoneAssistantUi.body(
            this, getString(R.string.phone_assistant_services_checking, PiperServicesSdk.SDK_VERSION)
        )
        general.addView(servicesStatusView, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = PhoneAssistantUi.dp(this@PhoneAssistantActivity, 8)
        })
        general.addView(PhoneAssistantUi.button(this, getString(R.string.phone_assistant_recents)) {
            PiperDialog.showConfirm(this, getString(R.string.phone_assistant_recents),
                getString(R.string.phone_assistant_recents_hint), getString(android.R.string.ok)) { }
        })
        general.addView(Switch(this).apply {
            text = getString(R.string.phone_assistant_exact_reminders)
            setTextColor(PiperModernUi.textColor(this@PhoneAssistantActivity))
            isChecked = PhoneAssistantBackground.exactEnabled(this@PhoneAssistantActivity) && PhoneAssistantBackground.canScheduleExact(this@PhoneAssistantActivity)
            setOnCheckedChangeListener { _, checked ->
                if (checked && Build.VERSION.SDK_INT >= 31 && !PhoneAssistantBackground.canScheduleExact(this@PhoneAssistantActivity)) {
                    runCatching { exactAlarmRequest.launch(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))) }
                        .onFailure { render() }
                } else PhoneAssistantBackground.setExactEnabled(this@PhoneAssistantActivity, checked)
            }
        })
        general.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_exact_hint)))
        content.addView(general)

        content.addView(PhoneAssistantUi.section(this, getString(R.string.phone_assistant_advanced)))
        val apps = optionCard(
            R.drawable.phone_assistant,
            getString(R.string.phone_assistant_apps),
            getString(R.string.phone_assistant_apps_summary)
        ) { startActivity(Intent(this, PhoneAssistantAppsActivity::class.java)) }
        content.addView(apps)
        val settings = optionCard(
            R.drawable.settings,
            getString(R.string.phone_assistant_notification_settings),
            getString(R.string.phone_assistant_notification_settings_summary)
        ) { startActivity(Intent(this, PhoneAssistantSettingsActivity::class.java)) }
        content.addView(settings, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = PhoneAssistantUi.dp(this@PhoneAssistantActivity, 10)
        })
        val advanced = optionCard(
            R.drawable.settings,
            getString(R.string.phone_assistant_advanced_tuning),
            getString(R.string.phone_assistant_advanced_tuning_summary)
        ) { startActivity(Intent(this, PhoneAssistantAdvancedActivity::class.java)) }
        content.addView(advanced, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = PhoneAssistantUi.dp(this@PhoneAssistantActivity, 10)
        })
        content.addView(optionCard(
            R.drawable.phone_assistant_history, getString(R.string.phone_assistant_history_title),
            getString(R.string.phone_assistant_history_summary)
        ) { startActivity(Intent(this, PhoneAssistantHistoryActivity::class.java)) }, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = PhoneAssistantUi.dp(this@PhoneAssistantActivity, 10)
        })
        content.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_privacy_note)), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = PhoneAssistantUi.dp(this@PhoneAssistantActivity, 16)
        })
        refreshServicesStatus()
    }

    private fun refreshServicesStatus() {
        val target = servicesStatusView ?: return
        PiperServicesSdk.invokeFeature(this, PiperServicesSdk.Feature.PHONE_ASSISTANT, "status") { response ->
            if (isFinishing || isDestroyed || target.parent == null) return@invokeFeature
            servicesAvailable = response.ok && PiperServicesSdk.isSdkRuntimeInstalled(this)
            masterToggle?.let { it.isEnabled = servicesAvailable || it.isChecked }
            target.text = when {
                !servicesAvailable -> getString(R.string.phone_assistant_services_unavailable)
                response.values.getBoolean("ready") -> getString(
                    R.string.phone_assistant_services_ready,
                    PiperServicesSdk.SDK_VERSION
                )
                else -> getString(R.string.phone_assistant_services_setup_needed, PiperServicesSdk.SDK_VERSION)
            }
        }
    }

    private fun optionCard(icon: Int, title: String, summary: String, onClick: () -> Unit): View {
        val card = PhoneAssistantUi.card(this, 14)
        card.orientation = LinearLayout.HORIZONTAL
        card.gravity = Gravity.CENTER_VERTICAL
        val image = PhoneAssistantUi.iconBadge(this, icon)
        card.addView(image, LinearLayout.LayoutParams(PhoneAssistantUi.dp(this, 46), PhoneAssistantUi.dp(this, 46)).apply {
            marginEnd = PhoneAssistantUi.dp(this@PhoneAssistantActivity, 13)
        })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(PhoneAssistantUi.title(this, title))
        texts.addView(PhoneAssistantUi.body(this, summary))
        card.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        card.isClickable = true
        card.isFocusable = true
        // Navigation remains available while the asynchronous service status is refreshed.
        card.setOnClickListener { onClick() }
        return card
    }

    private fun beginEnableFlow() {
        if (!servicesAvailable) {
            PhoneAssistantStore.setEnabled(this, false)
            Toast.makeText(this, R.string.phone_assistant_services_unavailable, Toast.LENGTH_LONG).show()
            refreshServicesStatus()
            render()
            return
        }
        val missing = PhoneAssistantStore.missingRuntimePermissions(this)
        if (missing.isNotEmpty()) permissionRequest.launch(missing.toTypedArray()) else showNotificationAccessPrompt()
    }

    private fun showNotificationAccessPrompt() {
        if (PhoneAssistantStore.notificationListenerAllowed(this)) {
            completeEnable()
            return
        }
        PiperDialog.showConfirm(
            this,
            getString(R.string.phone_assistant_listener_title),
            getString(R.string.phone_assistant_listener_explanation),
            getString(R.string.phone_assistant_open_settings)
        ) {
            PhoneAssistantStore.setPendingSetup(this, true)
            awaitingNotificationSettings = true
            runCatching {
                notificationSettings.launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }.onFailure {
                awaitingNotificationSettings = false
                PhoneAssistantStore.setPendingSetup(this, false)
                Toast.makeText(this, R.string.phone_assistant_settings_unavailable, Toast.LENGTH_LONG).show()
                render()
            }
        }
    }

    private fun finishEnableFlow() {
        if (!awaitingNotificationSettings && !PhoneAssistantStore.pendingSetup(this)) return
        awaitingNotificationSettings = false
        PhoneAssistantStore.setPendingSetup(this, false)
        if (!servicesAvailable) {
            PhoneAssistantStore.setEnabled(this, false)
            Toast.makeText(this, R.string.phone_assistant_services_unavailable, Toast.LENGTH_LONG).show()
            render()
        } else if (PhoneAssistantStore.notificationListenerAllowed(this)) completeEnable() else {
            PhoneAssistantStore.setEnabled(this, false)
            Toast.makeText(this, R.string.phone_assistant_required_access_missing, Toast.LENGTH_LONG).show()
            render()
        }
    }

    private fun completeEnable() {
        if (!servicesAvailable) {
            PhoneAssistantStore.setEnabled(this, false)
            Toast.makeText(this, R.string.phone_assistant_services_unavailable, Toast.LENGTH_LONG).show()
            render()
            return
        }
        if (!PhoneAssistantStore.notificationsAllowedForThisApp(this)) {
            PhoneAssistantStore.setEnabled(this, false)
            PiperDialog.showConfirm(
                this,
                getString(R.string.phone_assistant_perm_own_notifications),
                getString(R.string.phone_assistant_own_notifications_explanation),
                getString(R.string.phone_assistant_open_settings)
            ) {
                runCatching {
                    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                }.onFailure { openAppDetails() }
            }
            render()
            return
        }
        PhoneAssistantStore.setPendingSetup(this, false)
        PhoneAssistantStore.setEnabled(this, true)
        PhoneAssistantBackground.ensureForeground(this)
        PhoneAssistantReminderScheduler.schedule(this)
        render()
    }

    private fun addPermissionRows(parent: LinearLayout) {
        fun row(label: String, granted: Boolean, action: () -> Unit) {
            val color = when {
                granted && PiperModernUi.isDark(this) -> Color.rgb(74, 222, 128)
                granted -> Color.rgb(21, 128, 61)
                PiperModernUi.isDark(this) -> Color.rgb(248, 113, 113)
                else -> Color.rgb(185, 28, 28)
            }
            val line = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, PhoneAssistantUi.dp(this@PhoneAssistantActivity, 8), 0, 0)
            }
            line.addView(View(this).apply {
                setTag(R.id.piper_preserve_modern_colors, true)
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(color)
                }
            }, LinearLayout.LayoutParams(PhoneAssistantUi.dp(this, 9), PhoneAssistantUi.dp(this, 9)).apply {
                marginEnd = PhoneAssistantUi.dp(this@PhoneAssistantActivity, 8)
            })
            line.addView(TextView(this).apply {
                setTag(R.id.piper_preserve_modern_colors, true)
                text = "$label · ${getString(if (granted) R.string.phone_assistant_permission_granted else R.string.phone_assistant_permission_missing)}"
                textSize = 13f
                setTextColor(color)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            parent.addView(line)
            if (!granted) parent.addView(PhoneAssistantUi.button(this, getString(R.string.phone_assistant_open_settings), action))
        }
        listOf(
            Manifest.permission.READ_CALL_LOG to R.string.phone_assistant_perm_call_log,
            Manifest.permission.READ_CONTACTS to R.string.phone_assistant_perm_contacts,
            Manifest.permission.READ_SMS to R.string.phone_assistant_perm_sms,
            Manifest.permission.READ_CALENDAR to R.string.phone_assistant_perm_calendar
        ).forEach { (permission, label) ->
            row(getString(label), PhoneAssistantStore.hasPermission(this, permission)) {
                singlePermissionRequest.launch(permission)
            }
        }
        row(getString(R.string.phone_assistant_perm_notifications), PhoneAssistantStore.notificationListenerAllowed(this)) {
            runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }.onFailure { openAppDetails() }
        }
        val notificationAllowed = PhoneAssistantStore.notificationsAllowedForThisApp(this) &&
            androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()
        row(getString(R.string.phone_assistant_perm_own_notifications), notificationAllowed) {
            if (Build.VERSION.SDK_INT >= 33 && !PhoneAssistantStore.notificationsAllowedForThisApp(this))
                singlePermissionRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
            else runCatching {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }.onFailure { openAppDetails() }
        }
        row(getString(R.string.phone_assistant_battery_status), PhoneAssistantStore.isBatteryOptimizationExempt(this)) {
            openBatterySettings()
        }
        row(getString(R.string.phone_assistant_overlay), Settings.canDrawOverlays(this)) {
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
                .onFailure { openAppDetails() }
        }
        val roles = getSystemService(android.app.role.RoleManager::class.java)
        if (roles != null && roles.isRoleAvailable(android.app.role.RoleManager.ROLE_ASSISTANT)) {
            row(getString(R.string.phone_assistant_default_assistant), roles.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT)) {
                chooseDefaultAssistant()
            }
        }
        row(getString(R.string.phone_assistant_usage_access), PhoneAssistantReadState.hasUsageAccess(this)) {
            runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }.onFailure { openAppDetails() }
        }
        row(getString(R.string.phone_assistant_microphone), PhoneAssistantStore.hasPermission(this, Manifest.permission.RECORD_AUDIO)) {
            microphoneRequest.launch(Manifest.permission.RECORD_AUDIO)
        }
        parent.addView(PhoneAssistantUi.button(this, getString(R.string.phone_assistant_autostart_button)) { openAutostartSettings() })
        parent.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_autostart_manual_hint)))
    }

    private fun openBatterySettings() {
        val intent = if (Build.VERSION.SDK_INT >= 23 && !PhoneAssistantStore.isBatteryOptimizationExempt(this)) {
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).setData(Uri.parse("package:$packageName"))
        } else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:$packageName"))
        runCatching { startActivity(intent) }.onFailure { openAppDetails() }
    }

    private fun chooseDefaultAssistant() {
        val roles = getSystemService(android.app.role.RoleManager::class.java) ?: return
        if (!roles.isRoleAvailable(android.app.role.RoleManager.ROLE_ASSISTANT)) {
            Toast.makeText(this, R.string.phone_assistant_voice_unavailable, Toast.LENGTH_LONG).show()
            return
        }
        if (roles.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT)) return
        PiperDialog.showConfirm(this, getString(R.string.phone_assistant_default_assistant),
            getString(R.string.phone_assistant_default_explanation), getString(R.string.phone_assistant_open_settings)) {
            runCatching { startActivity(roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_ASSISTANT)) }
                .onFailure { runCatching { startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) } }
        }
    }

    private fun openAutostartSettings() {
        val manufacturer = Build.MANUFACTURER.lowercase()
        val vendorIntent = when (manufacturer) {
            "xiaomi", "redmi", "poco" -> Intent("miui.intent.action.OP_AUTO_START")
            "oppo", "oneplus" -> Intent("oppo.intent.action.OPPO_APP_STARTUP_MANAGER")
            else -> null
        }
        val opened = vendorIntent?.let { intent ->
            runCatching { startActivity(intent); true }.getOrDefault(false)
        } ?: false
        if (!opened) openAppDetails()
        Toast.makeText(this, R.string.phone_assistant_autostart_manual_hint, Toast.LENGTH_LONG).show()
    }

    private fun openAppDetails() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:$packageName")))
    }
}
