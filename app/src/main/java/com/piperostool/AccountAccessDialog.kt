package com.piperostool

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions

/** In-app account flow used only when the user opens an account-required feature. */
class AccountAccessDialog private constructor(
    private val activity: AppCompatActivity,
    private val onSignedIn: () -> Unit
) {
    private enum class Screen { LOGIN, REGISTER, RECOVERY }

    private val auth = FirebaseAuth.getInstance()
    private val dialog = Dialog(activity, R.style.Theme_App_Dialog)
    private val density = activity.resources.displayMetrics.density
    private val accent = PiperModernUi.accentColor(activity)
    private val foreground = PiperModernUi.textColor(activity)
    private val secondary = PiperModernUi.secondaryTextColor(activity)
    private val body = LinearLayout(activity)
    private val title = TextView(activity)
    private val subtitle = TextView(activity)
    private val feedback = TextView(activity)
    private var emailValue = ""
    private var busy = false

    fun show() {
        if (activity.isFinishing || activity.isDestroyed) return
        val card = MaterialCardView(activity).apply {
            radius = dp(26).toFloat()
            setCardBackgroundColor(PiperModernUi.surfaceColor(activity))
            strokeColor = PiperModernUi.borderColor(activity)
            strokeWidth = dp(1)
            cardElevation = 0f
            setContentPadding(dp(22), dp(20), dp(22), dp(18))
        }
        val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        title.apply {
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(this@AccountAccessDialog.foreground)
        }
        subtitle.apply {
            textSize = 14f
            setTextColor(secondary)
            setPadding(0, dp(5), 0, dp(14))
        }
        feedback.apply {
            textSize = 13f
            visibility = View.GONE
            setPadding(0, dp(2), 0, dp(10))
        }
        content.addView(title)
        content.addView(subtitle)
        content.addView(feedback)
        body.orientation = LinearLayout.VERTICAL
        content.addView(body)
        card.addView(content)
        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            clipToPadding = false
            addView(card)
        }
        dialog.setContentView(scroll)
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(
                (activity.resources.displayMetrics.widthPixels * 0.92f).toInt(),
                WindowManager.LayoutParams.WRAP_CONTENT
            )
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.52f)
        }
        render(Screen.LOGIN)
        dialog.show()
        dialog.window?.setLayout(
            (activity.resources.displayMetrics.widthPixels * 0.92f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT
        )
    }

    private fun render(target: Screen) {
        busy = false
        feedback.visibility = View.GONE
        body.removeAllViews()
        when (target) {
            Screen.LOGIN -> {
                title.setText(R.string.auth_account)
                subtitle.setText(R.string.auth_login_subtitle)
                val email = field(R.string.auth_email_hint, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
                email.setText(emailValue)
                body.addView(email)
                val password = field(R.string.auth_password_hint, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
                body.addView(password, withTopMargin(password, 10))
                body.addView(link(R.string.auth_forgot) { emailValue = email.text.toString().trim(); render(Screen.RECOVERY) }, withTopMargin(null, 4))
                body.addView(primaryButton(R.string.auth_login_action) {
                    emailValue = email.text.toString().trim()
                    val secret = password.text?.toString().orEmpty()
                    if (emailValue.isBlank() || secret.isBlank()) {
                        message(activity.getString(R.string.auth_invalid_credentials), isError = true)
                        return@primaryButton
                    }
                    setBusy(true)
                    authorizeAuthentication("sign_in") {
                    auth.signInWithEmailAndPassword(emailValue, secret).addOnCompleteListener(activity) { task ->
                        if (!task.isSuccessful) {
                            setBusy(false)
                            if (AuthProviderMessages.requiresPasswordUpgrade(task.exception)) {
                                render(Screen.RECOVERY)
                                message(activity.getString(R.string.auth_password_upgrade_summary), isError = false)
                                return@addOnCompleteListener
                            }
                            message(AuthProviderMessages.text(activity, task.exception), isError = true)
                            return@addOnCompleteListener
                        }
                        val user = task.result.user ?: auth.currentUser
                        if (user == null) {
                            setBusy(false)
                            message(activity.getString(R.string.auth_provider_failed), isError = true)
                            return@addOnCompleteListener
                        }
                        if (user.providerData.any { it.providerId == EmailAuthProvider.PROVIDER_ID } && !user.isEmailVerified) {
                            user.sendEmailVerification().addOnCompleteListener(activity) { verification ->
                                auth.signOut()
                                setBusy(false)
                                message(
                                    activity.getString(if (verification.isSuccessful) R.string.auth_email_verification_sent else R.string.auth_email_verification_failed),
                                    isError = !verification.isSuccessful
                                )
                            }
                            return@addOnCompleteListener
                        }
                        completeSignIn(user, isNewUser = false)
                    }
                    }
                }, withTopMargin(null, 8))
                body.addView(link(R.string.auth_create_prompt) { emailValue = email.text.toString().trim(); render(Screen.REGISTER) }, withTopMargin(null, 5))
                body.addView(secondaryButton(R.string.auth_google_button_text) {
                    GoogleFirebaseSignIn.launch(activity, auth, ::setBusy) { user, isNew, error ->
                        if (error != null) message(AuthProviderMessages.text(activity, error), isError = true)
                        else if (user != null) completeSignIn(user, isNew)
                    }
                }, withTopMargin(null, 6))
            }
            Screen.REGISTER -> {
                title.setText(R.string.auth_create_title)
                subtitle.setText(R.string.auth_password_requirements_hint)
                val name = field(R.string.auth_name_hint, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
                body.addView(name)
                val email = field(R.string.auth_email_hint, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
                email.setText(emailValue)
                body.addView(email, withTopMargin(email, 10))
                val password = field(R.string.auth_new_password_hint, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
                body.addView(password, withTopMargin(password, 10))
                val confirm = field(R.string.auth_confirm_password_hint, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
                body.addView(confirm, withTopMargin(confirm, 10))
                body.addView(primaryButton(R.string.auth_signup_action) {
                    val nameText = name.text.toString().trim()
                    emailValue = email.text.toString().trim()
                    val secret = password.text?.toString().orEmpty()
                    if (nameText.isBlank() || emailValue.isBlank()) {
                        message(activity.getString(R.string.auth_error_invalid_email), isError = true)
                        return@primaryButton
                    }
                    if (secret != confirm.text?.toString().orEmpty()) {
                        message(activity.getString(R.string.auth_error_password_policy), isError = true)
                        return@primaryButton
                    }
                    val missing = AuthPasswordPolicy.missingRequirements(secret)
                    if (missing.isNotEmpty()) {
                        message(activity.getString(R.string.auth_password_requirements_missing, missing.joinToString { activity.getString(it) }), isError = true)
                        return@primaryButton
                    }
                    setBusy(true)
                    authorizeAuthentication("sign_up") {
                    auth.createUserWithEmailAndPassword(emailValue, secret).addOnCompleteListener(activity) { task ->
                        if (!task.isSuccessful) {
                            setBusy(false)
                            message(AuthProviderMessages.text(activity, task.exception), isError = true)
                            return@addOnCompleteListener
                        }
                        val user = task.result.user ?: auth.currentUser
                        if (user == null) {
                            setBusy(false)
                            message(activity.getString(R.string.auth_provider_failed), isError = true)
                            return@addOnCompleteListener
                        }
                        saveNewProfile(user, nameText) {
                            user.sendEmailVerification().addOnCompleteListener(activity) { verification ->
                                auth.signOut()
                                setBusy(false)
                                render(Screen.LOGIN)
                                message(
                                    activity.getString(if (verification.isSuccessful) R.string.auth_signup_verify_sent else R.string.auth_signup_verify_failed),
                                    isError = !verification.isSuccessful
                                )
                            }
                        }
                    }
                    }
                })
                body.addView(link(R.string.auth_back_login) { render(Screen.LOGIN) }, withTopMargin(null, 5))
            }
            Screen.RECOVERY -> {
                title.setText(R.string.auth_recovery_title)
                subtitle.setText(R.string.auth_recovery_summary)
                val email = field(R.string.auth_registered_email, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
                email.setText(emailValue)
                body.addView(email)
                body.addView(primaryButton(R.string.auth_send_reset) {
                    emailValue = email.text.toString().trim()
                    if (emailValue.isBlank()) {
                        message(activity.getString(R.string.auth_error_invalid_email), isError = true)
                        return@primaryButton
                    }
                    setBusy(true)
                    authorizeAuthentication("password_reset") {
                    auth.sendPasswordResetEmail(emailValue).addOnCompleteListener(activity) { task ->
                        setBusy(false)
                        if (task.isSuccessful) message(activity.getString(R.string.auth_reset_generic_success), isError = false)
                        else message(AuthProviderMessages.text(activity, task.exception), isError = true)
                    }
                    }
                }, withTopMargin(null, 12))
                body.addView(link(R.string.auth_return_login) { render(Screen.LOGIN) }, withTopMargin(null, 5))
            }
        }
        body.addView(secondaryButton(R.string.cancel) { dialog.dismiss() }, withTopMargin(null, 10))
    }

    private fun completeSignIn(user: FirebaseUser, isNewUser: Boolean) {
        if (user.providerData.any { it.providerId == EmailAuthProvider.PROVIDER_ID } && !user.isEmailVerified) {
            auth.signOut()
            setBusy(false)
            message(activity.getString(R.string.auth_email_verification_required), isError = true)
            return
        }
        AuthSocialProfile.createForNewUser(activity, user, isNewUser, null) {
            (activity.application as? PiperOsApplication)?.clearSessionGuardSnapshotForFreshLogin()
            DeviceSessionManager.startNewSession(activity) {
                AccountSessionGuard.verify(activity) { state ->
                    if (activity.isFinishing || activity.isDestroyed) return@verify
                    if (state !is AccountSessionState.Valid && state !is AccountSessionState.Offline) {
                        android.util.Log.w(
                            "AccountAccessDialog",
                            "Post-login session validation returned ${state::class.java.simpleName}; userPresent=${auth.currentUser != null}"
                        )
                    }
                    when (state) {
                        AccountSessionState.Valid, AccountSessionState.Offline -> {
                            dialog.dismiss()
                            onSignedIn()
                        }
                        AccountSessionState.SignedOut -> {
                            setBusy(false)
                            message(activity.getString(R.string.auth_provider_failed), isError = true)
                        }
                        is AccountSessionState.Expired -> {
                            auth.signOut()
                            setBusy(false)
                            message(activity.getString(R.string.auth_provider_failed), isError = true)
                        }
                    }
                }
            }
        }
    }

    private fun saveNewProfile(user: FirebaseUser, displayName: String, onDone: () -> Unit) {
        user.updateProfile(UserProfileChangeRequest.Builder().setDisplayName(displayName).build())
            .addOnCompleteListener(activity) {
                val profile = mutableMapOf<String, Any>(
                    "name" to displayName,
                    "role" to "User",
                    "createdAt" to System.currentTimeMillis()
                )
                user.email?.let { profile["email"] = it }
                FirebaseFirestore.getInstance().collection("users").document(user.uid)
                    .set(profile, SetOptions.merge()).addOnCompleteListener(activity) { onDone() }
            }
    }

    private fun field(hint: Int, inputType: Int): EditText = EditText(activity).apply {
        this.hint = activity.getString(hint)
        this.inputType = inputType
        setSingleLine(true)
        textSize = 15f
        setTextColor(this@AccountAccessDialog.foreground)
        setHintTextColor(secondary)
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(ColorUtils.setAlphaComponent(accent, if (PiperModernUi.isDark(activity)) 25 else 13))
            setStroke(dp(1), PiperModernUi.borderColor(activity))
        }
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }

    private fun primaryButton(label: Int, action: () -> Unit) = MaterialButton(activity).apply {
        setText(label)
        isAllCaps = false
        setTextColor(Color.WHITE)
        backgroundTintList = ColorStateList.valueOf(accent)
        cornerRadius = dp(15)
        minHeight = dp(48)
        setOnClickListener { if (!busy) action() }
    }

    private fun secondaryButton(label: Int, action: () -> Unit) = MaterialButton(activity).apply {
        setText(label)
        isAllCaps = false
        setTextColor(accent)
        backgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 22))
        strokeColor = ColorStateList.valueOf(PiperModernUi.borderColor(activity))
        strokeWidth = dp(1)
        cornerRadius = dp(15)
        minHeight = dp(46)
        setOnClickListener { if (!busy) action() }
    }

    private fun link(label: Int, action: () -> Unit) = TextView(activity).apply {
        setText(label)
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(accent)
        setPadding(dp(8), dp(9), dp(8), dp(9))
        setOnClickListener { if (!busy) action() }
    }

    private fun withTopMargin(view: View?, marginDp: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        if (view is TextView && view !is EditText) LinearLayout.LayoutParams.WRAP_CONTENT else dp(52)
    ).apply { topMargin = dp(marginDp) }

    private fun setBusy(value: Boolean) {
        busy = value
        dialog.setCancelable(!value)
        dialog.setCanceledOnTouchOutside(!value)
        body.isEnabled = !value
        for (i in 0 until body.childCount) body.getChildAt(i).isEnabled = !value
    }

    private fun authorizeAuthentication(operation: String, action: () -> Unit) {
        PiperCoreGate.check(
            activity,
            com.piperos.services.sdk.PiperServicesSdk.Feature.AUTHENTICATION,
            operation
        ) { missing ->
            if (missing != null) {
                setBusy(false)
                message("$missing chưa sẵn sàng; thao tác tài khoản đã bị chặn.", isError = true)
            } else if (!activity.isFinishing && !activity.isDestroyed) {
                action()
            }
        }
    }

    private fun message(text: String, isError: Boolean) {
        feedback.text = text
        feedback.setTextColor(if (isError) Color.rgb(220, 65, 80) else accent)
        feedback.visibility = View.VISIBLE
    }

    private fun dp(value: Int) = (value * density).toInt()

    companion object {
        fun show(activity: AppCompatActivity, onSignedIn: () -> Unit = {}) {
            AccountAccessDialog(activity, onSignedIn).show()
        }
    }
}
