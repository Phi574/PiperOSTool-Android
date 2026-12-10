package com.piperostool

import android.app.TimePickerDialog
import android.text.format.DateFormat
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import java.util.UUID
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

class PhoneAssistantAdvancedActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout
    private var coreReady = false
    private var previewRingtone: android.media.Ringtone? = null
    private var profileSyncInProgressUid: String? = null
    private var profileSyncFailedUid: String? = null

    private val soundPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val picked = result.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            PhoneAssistantStore.setNotificationSoundUri(this, picked)
            render()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        content = PhoneAssistantUi.page(this, getString(R.string.phone_assistant_advanced_tuning))
        PiperCoreGate.guard(this, "Trợ lý điện thoại · Tinh chỉnh nâng cao") {
            coreReady = true
            render()
        }
    }

    override fun onResume() {
        super.onResume()
        if (coreReady && ::content.isInitialized) render()
    }

    override fun onStop() {
        previewRingtone?.stop()
        previewRingtone = null
        super.onStop()
    }

    private fun render() {
        content.removeViews(1, (content.childCount - 1).coerceAtLeast(0))
        content.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_advanced_intro)))
        content.addView(PhoneAssistantUi.section(this, getString(R.string.phone_assistant_profile_section)))
        content.addView(profileCard())

        content.addView(PhoneAssistantUi.section(this, getString(R.string.phone_assistant_advanced_toggle_section)))
        val masterCard = PhoneAssistantUi.card(this, 14)
        val master = Switch(this).apply {
            text = getString(R.string.phone_assistant_advanced_enable)
            textSize = 16f
            setTextColor(PiperModernUi.textColor(this@PhoneAssistantAdvancedActivity))
            isChecked = PhoneAssistantStore.advancedEnabled(this@PhoneAssistantAdvancedActivity)
            setOnCheckedChangeListener { _, checked ->
                PhoneAssistantStore.setAdvancedEnabled(this@PhoneAssistantAdvancedActivity, checked)
                render()
            }
        }
        masterCard.addView(master)
        PhoneAssistantUi.addGap(masterCard, this, 6)
        masterCard.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_advanced_enable_summary)))
        PhoneAssistantUi.addGap(masterCard, this, 10)
        val quietSchedule = Switch(this).apply {
            text = getString(R.string.phone_assistant_quiet_schedule_toggle)
            textSize = 15f
            setTextColor(PiperModernUi.textColor(this@PhoneAssistantAdvancedActivity))
            isChecked = PhoneAssistantStore.quietScheduleEnabled(this@PhoneAssistantAdvancedActivity)
            setOnCheckedChangeListener { _, checked ->
                PhoneAssistantStore.setQuietSchedule(
                    this@PhoneAssistantAdvancedActivity,
                    checked,
                    PhoneAssistantStore.quietResumeMinute(this@PhoneAssistantAdvancedActivity),
                    PhoneAssistantStore.quietRestMinute(this@PhoneAssistantAdvancedActivity)
                )
                render()
            }
        }
        masterCard.addView(quietSchedule)
        masterCard.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_quiet_schedule_summary)), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 3)
        })
        if (PhoneAssistantStore.quietScheduleEnabled(this)) {
            val times = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            times.addView(quietTimeCard(
                getString(R.string.phone_assistant_quiet_resume_label),
                PhoneAssistantStore.quietResumeMinute(this)
            ) { chooseQuietTime(isResumeTime = true) })
            times.addView(quietTimeCard(
                getString(R.string.phone_assistant_quiet_rest_label),
                PhoneAssistantStore.quietRestMinute(this)
            ) { chooseQuietTime(isResumeTime = false) }, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 7)
            })
            masterCard.addView(times, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 9)
            })
        }
        content.addView(masterCard)

        content.addView(PhoneAssistantUi.section(this, getString(R.string.phone_assistant_advanced_schedule)))
        val repeatCard = PhoneAssistantUi.card(this, 14).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
        }
        val repeatText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        repeatText.addView(PhoneAssistantUi.title(this, getString(R.string.phone_assistant_advanced_repeat)))
        repeatText.addView(PhoneAssistantUi.body(this, getString(
            R.string.phone_assistant_advanced_repeat_value,
            PhoneAssistantStore.advancedRepeatMinutes(this)
        )))
        repeatCard.addView(repeatText, LinearLayout.LayoutParams(0, -2, 1f))
        repeatCard.addView(TextView(this).apply {
            text = "›"
            textSize = 28f
            setTextColor(PiperModernUi.accentColor(this@PhoneAssistantAdvancedActivity))
        })
        repeatCard.setOnClickListener { chooseRepeatInterval() }
        content.addView(repeatCard)
        val timeInfo = PhoneAssistantUi.card(this, 13).apply {
            isClickable = false
            isFocusable = false
            val row = LinearLayout(this@PhoneAssistantAdvancedActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(TextView(this@PhoneAssistantAdvancedActivity).apply {
                text = "ⓘ"
                textSize = 20f
                setTextColor(PiperModernUi.accentColor(this@PhoneAssistantAdvancedActivity))
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 28), PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 28)))
            val heading = LinearLayout(this@PhoneAssistantAdvancedActivity).apply { orientation = LinearLayout.VERTICAL }
            heading.addView(PhoneAssistantUi.title(this@PhoneAssistantAdvancedActivity, getString(R.string.phone_assistant_advanced_time_periods)))
            heading.addView(PhoneAssistantUi.body(this@PhoneAssistantAdvancedActivity, getString(R.string.phone_assistant_read_only_label)))
            row.addView(heading, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 8)
            })
            addView(row)
            addView(PhoneAssistantUi.body(this@PhoneAssistantAdvancedActivity, getString(R.string.phone_assistant_advanced_time_periods_summary)), LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 7)
            })
        }
        content.addView(timeInfo, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 9)
        })

        content.addView(PhoneAssistantUi.section(this, getString(R.string.phone_assistant_sound_section)))
        content.addView(soundCard())
        content.addView(PhoneAssistantUi.section(this, getString(R.string.phone_assistant_test_notification_title)))
        val testCard = PhoneAssistantUi.card(this, 14)
        testCard.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_test_notification_summary)))
        testCard.addView(PhoneAssistantUi.button(this, getString(R.string.phone_assistant_test_notification_button)) {
            sendTestNotification()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 8) })
        content.addView(testCard)

        content.addView(PhoneAssistantUi.section(this, getString(R.string.phone_assistant_response_file_section)))
        val responseCard = PhoneAssistantUi.card(this, 14)
        responseCard.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_response_file_summary)))
        responseCard.addView(PhoneAssistantUi.button(this, getString(R.string.phone_assistant_response_file_button)) {
            showResponseFile()
        }, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 8)
        })
        content.addView(responseCard)

        content.addView(PhoneAssistantUi.section(this, getString(R.string.phone_assistant_templates_section)))
        val randomCard = PhoneAssistantUi.card(this, 14)
        val random = Switch(this).apply {
            text = getString(R.string.phone_assistant_templates_random)
            textSize = 15f
            setTextColor(PiperModernUi.textColor(this@PhoneAssistantAdvancedActivity))
            isChecked = PhoneAssistantStore.randomTemplatesEnabled(this@PhoneAssistantAdvancedActivity)
            setOnCheckedChangeListener { _, checked ->
                PhoneAssistantStore.setRandomTemplatesEnabled(this@PhoneAssistantAdvancedActivity, checked)
            }
        }
        randomCard.addView(random)
        PhoneAssistantUi.addGap(randomCard, this, 5)
        randomCard.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_templates_random_summary)))
        content.addView(randomCard)

        content.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_template_placeholders)), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 10)
            bottomMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 8)
        })
        content.addView(PhoneAssistantUi.button(this, getString(R.string.phone_assistant_template_add)) {
            editTemplate(null)
        })
        val templates = PhoneAssistantStore.templates(this)
        if (templates.isEmpty()) {
            content.addView(PhoneAssistantUi.card(this, 14).apply {
                addView(PhoneAssistantUi.body(this@PhoneAssistantAdvancedActivity, getString(R.string.phone_assistant_templates_empty)))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 9) })
        } else {
            templates.forEach { template ->
                content.addView(templateCard(template), LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 9)
                })
            }
        }
        content.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_advanced_privacy)), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 16)
        })
    }

    private fun profileCard(): View {
        val card = PhoneAssistantUi.card(this, 14)
        card.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_profile_summary)))
        val account = FirebaseAuth.getInstance().currentUser
        if (account == null) {
            card.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_account_profile_sign_in)), LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 8)
            })
            return card
        }

        if (PhoneAssistantStore.hasCachedAccountProfile(this, account.uid)) {
            val profile = PhoneAssistantStore.profile(this)
            val age = when {
                profile.birthDate.isBlank() -> getString(R.string.phone_assistant_profile_age_not_set)
                else -> profile.age.toString()
            }
            val genderIndex = resources.getStringArray(R.array.profile_gender_values).indexOf(profile.gender)
            val gender = if (genderIndex >= 0) resources.getStringArray(R.array.profile_gender_labels)[genderIndex]
                else getString(R.string.phone_assistant_gender_unspecified)
            card.addView(PhoneAssistantUi.title(this, getString(R.string.phone_assistant_account_profile_cached)), LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 8)
            })
            card.addView(PhoneAssistantUi.body(this, getString(
                R.string.phone_assistant_account_profile_details,
                profile.uid,
                profile.fullName.ifBlank { getString(R.string.phone_assistant_profile_value_not_set) },
                age,
                gender
            )), LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 5)
            })
            return card
        }

        if (profileSyncFailedUid == account.uid) {
            card.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_account_profile_sync_failed)), LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 8)
            })
            card.addView(PhoneAssistantUi.button(this, getString(R.string.phone_assistant_account_profile_retry)) {
                profileSyncFailedUid = null
                syncAccountProfile(account.uid)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 7) })
        } else {
            card.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_account_profile_syncing)), LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 8)
            })
            syncAccountProfile(account.uid)
        }
        return card
    }

    private fun syncAccountProfile(uid: String) {
        if (profileSyncInProgressUid == uid) return
        profileSyncInProgressUid = uid
        PhoneAssistantStore.clearAccountProfile(this)
        val database = FirebaseFirestore.getInstance()
        database.collection("users").document(uid).collection("accountProfile").document("main")
            .get()
            .addOnSuccessListener { document ->
                if (FirebaseAuth.getInstance().currentUser?.uid != uid) {
                    profileSyncInProgressUid = null
                    return@addOnSuccessListener
                }
                if (document.exists()) {
                    completeProfileSync(
                        uid,
                        document.getString("fullName").orEmpty(),
                        document.getString("dateOfBirth").orEmpty(),
                        document.getString("gender").orEmpty()
                    )
                } else {
                    database.collection("users").document(uid).get()
                        .addOnSuccessListener { userDocument ->
                            val fallbackName = FirebaseAuth.getInstance().currentUser?.displayName.orEmpty()
                            completeProfileSync(
                                uid,
                                userDocument.getString("name").orEmpty().ifBlank { fallbackName },
                                userDocument.getString("dateOfBirth").orEmpty(),
                                userDocument.getString("gender").orEmpty()
                            )
                        }
                        .addOnFailureListener { failProfileSync(uid) }
                }
            }
            .addOnFailureListener { failProfileSync(uid) }
    }

    private fun completeProfileSync(uid: String, name: String, birthDate: String, gender: String) {
        if (FirebaseAuth.getInstance().currentUser?.uid != uid) {
            profileSyncInProgressUid = null
            return
        }
        PhoneAssistantStore.saveAccountProfile(this, uid, name, birthDate, gender)
        profileSyncInProgressUid = null
        profileSyncFailedUid = null
        render()
    }

    private fun failProfileSync(uid: String) {
        profileSyncInProgressUid = null
        profileSyncFailedUid = uid
        render()
    }

    private fun quietTimeCard(label: String, minute: Int, onClick: () -> Unit): View {
        val calendar = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, minute / 60)
            set(java.util.Calendar.MINUTE, minute % 60)
        }
        val card = PhoneAssistantUi.card(this, 12).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
        }
        val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        text.addView(PhoneAssistantUi.title(this, label))
        text.addView(PhoneAssistantUi.body(this, DateFormat.getTimeFormat(this).format(calendar.time)))
        card.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(TextView(this).apply {
            this.text = "›"
            textSize = 27f
            setTextColor(PiperModernUi.accentColor(this@PhoneAssistantAdvancedActivity))
        })
        card.setOnClickListener { onClick() }
        return card
    }

    private fun chooseQuietTime(isResumeTime: Boolean) {
        val minute = if (isResumeTime) PhoneAssistantStore.quietResumeMinute(this) else PhoneAssistantStore.quietRestMinute(this)
        TimePickerDialog(this, { _, hour, selectedMinute ->
            val resume = if (isResumeTime) hour * 60 + selectedMinute else PhoneAssistantStore.quietResumeMinute(this)
            val rest = if (isResumeTime) PhoneAssistantStore.quietRestMinute(this) else hour * 60 + selectedMinute
            PhoneAssistantStore.setQuietSchedule(this, true, resume, rest)
            render()
        }, minute / 60, minute % 60, DateFormat.is24HourFormat(this)).show()
    }

    private fun soundCard(): View {
        val card = PhoneAssistantUi.card(this, 14)
        card.addView(PhoneAssistantUi.title(this, getString(R.string.phone_assistant_sound_title)))
        card.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_sound_summary)), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 4)
        })
        val selected = TextView(this).apply {
            text = selectedSoundLabel()
            textSize = 13f
            setTextColor(PiperModernUi.accentColor(this@PhoneAssistantAdvancedActivity))
            setPadding(0, PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 8), 0, PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 4))
        }
        card.addView(selected)
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        actions.addView(PhoneAssistantUi.button(this, getString(R.string.phone_assistant_sound_preview)) {
            previewSelectedSound()
        })
        actions.addView(PhoneAssistantUi.button(this, getString(R.string.phone_assistant_sound_choose)) {
            val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
                putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, getString(R.string.phone_assistant_sound_picker_title))
                putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, Settings.System.DEFAULT_NOTIFICATION_URI)
                putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, PhoneAssistantStore.notificationSoundUri(this@PhoneAssistantAdvancedActivity))
            }
            runCatching { soundPicker.launch(intent) }.onFailure {
                Toast.makeText(this, R.string.phone_assistant_sound_picker_unavailable, Toast.LENGTH_LONG).show()
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 8) })
        card.addView(actions, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 4)
        })
        return card
    }

    private fun sendTestNotification() {
        if (!PhoneAssistantStore.notificationsAllowedForThisApp(this) ||
            !androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()
        ) {
            Toast.makeText(this, R.string.phone_assistant_test_notification_permission, Toast.LENGTH_LONG).show()
            runCatching {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
            return
        }
        val sent = PhoneAssistantReminderScheduler.postTestNotification(this)
        Toast.makeText(
            this,
            if (sent) R.string.phone_assistant_test_notification_sent else R.string.phone_assistant_test_notification_failed,
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showResponseFile() {
        val rawJson = runCatching {
            assets.open("responses.json").bufferedReader().use { it.readText() }
        }.getOrElse {
            Toast.makeText(this, R.string.phone_assistant_response_file_unavailable, Toast.LENGTH_LONG).show()
            return
        }
        val text = TextView(this).apply {
            this.text = rawJson
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(PiperModernUi.textColor(this@PhoneAssistantAdvancedActivity))
            setPadding(
                PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 14),
                PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 12),
                PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 14),
                PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 12)
            )
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this).apply {
            addView(text, android.view.ViewGroup.LayoutParams(-1, -2))
        }
        PiperDialog.showCustom(
            context = this,
            title = getString(R.string.phone_assistant_response_file_title),
            content = scroll,
            positiveLabel = getString(android.R.string.ok),
            onPositive = { true }
        )
    }

    private fun selectedSoundLabel(): String {
        val uri = PhoneAssistantStore.notificationSoundUri(this)
            ?: return getString(R.string.phone_assistant_sound_silent)
        return runCatching {
            RingtoneManager.getRingtone(this, uri)?.getTitle(this)
        }.getOrNull()?.takeIf(String::isNotBlank) ?: getString(R.string.phone_assistant_sound_default)
    }

    private fun previewSelectedSound() {
        previewRingtone?.stop()
        val uri = PhoneAssistantStore.notificationSoundUri(this)
        if (uri == null) {
            Toast.makeText(this, R.string.phone_assistant_sound_silent, Toast.LENGTH_SHORT).show()
            return
        }
        previewRingtone = runCatching { RingtoneManager.getRingtone(this, uri) }.getOrNull()?.also { it.play() }
        if (previewRingtone == null) Toast.makeText(this, R.string.phone_assistant_sound_preview_failed, Toast.LENGTH_SHORT).show()
    }

    private fun templateCard(template: PhoneAssistantTemplate): View {
        val card = PhoneAssistantUi.card(this, 13)
        card.addView(PhoneAssistantUi.title(this, template.title.ifBlank { getString(R.string.phone_assistant_template_untitled) }))
        card.addView(PhoneAssistantUi.body(this, template.body), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 5)
        })
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        actions.addView(PhoneAssistantUi.button(this, getString(R.string.phone_assistant_template_edit)) {
            editTemplate(template)
        })
        actions.addView(PhoneAssistantUi.button(this, getString(R.string.phone_assistant_template_delete)) {
            PiperDialog.showConfirm(
                this,
                getString(R.string.phone_assistant_template_delete_title),
                getString(R.string.phone_assistant_template_delete_message),
                getString(R.string.phone_assistant_template_delete),
                destructive = true
            ) {
                PhoneAssistantStore.deleteTemplate(this, template.id)
                render()
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 8) })
        card.addView(actions, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 6)
        })
        card.isClickable = false
        return card
    }

    private fun editTemplate(existing: PhoneAssistantTemplate?) {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val title = EditText(this).apply {
            hint = getString(R.string.phone_assistant_template_title_hint)
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(existing?.title.orEmpty())
        }
        val body = EditText(this).apply {
            hint = getString(R.string.phone_assistant_template_body_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            setText(existing?.body.orEmpty())
        }
        form.addView(title)
        form.addView(body, LinearLayout.LayoutParams(-1, -2).apply { topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAdvancedActivity, 8) })
        PiperDialog.showCustom(
            context = this,
            title = getString(if (existing == null) R.string.phone_assistant_template_add else R.string.phone_assistant_template_edit),
            message = getString(R.string.phone_assistant_template_editor_summary),
            content = form,
            positiveLabel = getString(R.string.phone_assistant_save),
            onPositive = {
                val titleText = title.text.toString().trim()
                val bodyText = body.text.toString().trim()
                if (titleText.isEmpty() && bodyText.isEmpty()) {
                    Toast.makeText(this, R.string.phone_assistant_template_empty_error, Toast.LENGTH_SHORT).show()
                    false
                } else {
                    PhoneAssistantStore.saveTemplate(
                        this,
                        PhoneAssistantTemplate(existing?.id ?: UUID.randomUUID().toString(), titleText, bodyText)
                    )
                    render()
                    true
                }
            }
        )
    }

    private fun chooseRepeatInterval() {
        val picker = android.widget.NumberPicker(this).apply {
            minValue = 60
            maxValue = 1440
            value = PhoneAssistantStore.advancedRepeatMinutes(this@PhoneAssistantAdvancedActivity)
            wrapSelectorWheel = false
        }
        PiperDialog.showCustom(
            context = this,
            title = getString(R.string.phone_assistant_advanced_repeat_dialog),
            message = getString(R.string.phone_assistant_advanced_repeat_dialog_summary),
            content = picker,
            positiveLabel = getString(R.string.phone_assistant_save),
            onPositive = {
                PhoneAssistantStore.setAdvancedRepeatMinutes(this, picker.value)
                render()
                true
            }
        )
    }
}
