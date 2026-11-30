package com.piperostool

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.widget.TextViewCompat
import androidx.core.widget.doAfterTextChanged
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessaging
import com.google.android.material.textfield.TextInputLayout
import java.util.ArrayDeque
import java.lang.ref.WeakReference

object PiperAutoFont {
    private enum class TextLanguage { VIETNAMESE, ENGLISH }

    private lateinit var vt323: Typeface
    private lateinit var silkscreen: Typeface
    private lateinit var inter: Typeface

    fun initialize(context: Context) {
        // The default path never loads a bundled font. Load them only as optional choices,
        // and keep the app usable with the device font if a resource cannot be loaded.
        vt323 = runCatching { ResourcesCompat.getFont(context, R.font.vt323) }
            .getOrNull() ?: Typeface.DEFAULT
        silkscreen = runCatching { ResourcesCompat.getFont(context, R.font.silkscreen) }
            .getOrNull() ?: Typeface.DEFAULT
        inter = runCatching { ResourcesCompat.getFont(context, R.font.inter) }
            .getOrNull() ?: Typeface.DEFAULT
    }

    fun clearTypefaceCache() {
        // Font selection is resolved from the bundled font families only.
    }

    fun watch(root: View) {
        if (!::vt323.isInitialized || root.getTag(R.id.piper_auto_font_watcher) == true) {
            return
        }
        root.setTag(R.id.piper_auto_font_watcher, true)
        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            applyToTree(root)
        }
        root.viewTreeObserver.addOnGlobalLayoutListener(listener)
        applyToTree(root)
    }

    fun apply(textView: TextView) {
        if (
            !::vt323.isInitialized ||
            textView.getTag(R.id.piper_auto_font_ignore) == true
        ) return
        PiperUiText.apply(textView)
        ensureTextWatcher(textView)
        configureCompactTextFit(textView)
        val fontKey = PiperFontPreferences.selectedKey(textView.context)
        val language = if (fontKey == PiperFontPreferences.BILINGUAL) {
            detectLanguage(textView)
        } else null
        val requestedStyle = textView.typeface?.style ?: Typeface.NORMAL
        val signature = "$fontKey|${language?.name}|${textView.text}|$requestedStyle"
        if (textView.getTag(R.id.piper_auto_font_signature) == signature) return

        val family = selectedTypeface(fontKey, language)
        textView.typeface = Typeface.create(family, requestedStyle)
        textView.setTag(R.id.piper_auto_font_signature, signature)
    }

    fun apply(root: View) {
        if (!::vt323.isInitialized) return
        applyToTree(root)
    }

    private fun applyToTree(root: View) {
        val pending = ArrayDeque<View>()
        pending.add(root)
        while (pending.isNotEmpty()) {
            when (val view = pending.removeFirst()) {
                is TextView -> apply(view)
                is TextInputLayout -> {
                    apply(view)
                    PiperUiText.apply(view)
                    for (index in 0 until view.childCount) {
                        pending.addLast(view.getChildAt(index))
                    }
                }
                is ViewGroup -> {
                    PiperUiText.apply(view)
                    for (index in 0 until view.childCount) {
                        pending.addLast(view.getChildAt(index))
                    }
                }
                else -> PiperUiText.apply(view)
            }
        }
    }

    /** TextInputLayout draws its floating and collapsed hints itself, so those labels
     * do not inherit the font from their TextInputEditText child. */
    private fun apply(layout: TextInputLayout) {
        if (!::vt323.isInitialized || layout.getTag(R.id.piper_auto_font_ignore) == true) return
        val fontKey = PiperFontPreferences.selectedKey(layout.context)
        val hint = layout.hint?.toString().orEmpty()
        val language = if (fontKey == PiperFontPreferences.BILINGUAL) {
            languageOf(hint) ?: if (PiperUiPreferences.language(layout.context) == "vi") {
                TextLanguage.VIETNAMESE
            } else TextLanguage.ENGLISH
        } else null
        val requestedStyle = layout.typeface?.style ?: Typeface.NORMAL
        val signature = "$fontKey|${language?.name}|$hint|$requestedStyle"
        if (layout.getTag(R.id.piper_auto_font_signature) == signature) return
        layout.setTypeface(Typeface.create(selectedTypeface(fontKey, language), requestedStyle))
        layout.setTag(R.id.piper_auto_font_signature, signature)
    }

    private fun selectedTypeface(fontKey: String, language: TextLanguage?): Typeface = when {
        fontKey == PiperFontPreferences.SYSTEM -> Typeface.DEFAULT
        fontKey == PiperFontPreferences.INTER -> inter
        fontKey == PiperFontPreferences.BILINGUAL && language == TextLanguage.VIETNAMESE -> vt323
        else -> silkscreen
    }

    private fun ensureTextWatcher(textView: TextView) {
        if (textView.getTag(R.id.piper_auto_font_text_watcher) != null) return
        val watcher = textView.doAfterTextChanged {
            textView.setTag(R.id.piper_auto_font_signature, null)
            apply(textView)
        }
        textView.setTag(R.id.piper_auto_font_text_watcher, watcher)
    }

    private fun configureCompactTextFit(textView: TextView) {
        if (
            textView is EditText ||
            textView.getTag(R.id.piper_auto_font_compact_fit) == true
        ) {
            return
        }
        val isCompactLabel = textView is Button || textView.maxLines == 1
        if (!isCompactLabel) return

        textView.setTag(R.id.piper_auto_font_compact_fit, true)
        if (textView is Button) textView.maxLines = 1
        if (TextViewCompat.getAutoSizeTextType(textView) != TextViewCompat.AUTO_SIZE_TEXT_TYPE_NONE) {
            return
        }

        val metrics = textView.resources.displayMetrics
        val scaledDensity = metrics.density * textView.resources.configuration.fontScale
        val declaredSizeSp = textView.textSize / scaledDensity
        val maximumSizeSp = declaredSizeSp.toInt().coerceAtLeast(1)
        val absoluteMinimumSp = COMPACT_ABSOLUTE_MIN_SP.coerceAtMost(maximumSizeSp)
        val minimumSizeSp = (declaredSizeSp * COMPACT_MIN_SIZE_RATIO)
            .toInt()
            .coerceIn(absoluteMinimumSp, maximumSizeSp)
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
            textView,
            minimumSizeSp,
            maximumSizeSp,
            1,
            android.util.TypedValue.COMPLEX_UNIT_SP
        )
    }

    private fun detectLanguage(textView: TextView): TextLanguage {
        val ownText = textView.text?.toString().orEmpty()
        languageOf(ownText)?.let { return it }

        var parent: ViewParent? = textView.parent
        repeat(NEUTRAL_PARENT_DEPTH) {
            val group = parent as? ViewGroup ?: return@repeat
            var englishFound = false
            for (index in 0 until group.childCount) {
                val sibling = group.getChildAt(index)
                if (sibling === textView || sibling !is TextView) continue
                when (languageOf(sibling.text?.toString().orEmpty())) {
                    TextLanguage.VIETNAMESE -> return TextLanguage.VIETNAMESE
                    TextLanguage.ENGLISH -> englishFound = true
                    null -> Unit
                }
            }
            if (englishFound) return TextLanguage.ENGLISH
            parent = group.parent
        }

        return if (PiperUiPreferences.language(textView.context) == "vi") {
            TextLanguage.VIETNAMESE
        } else {
            TextLanguage.ENGLISH
        }
    }

    private fun languageOf(text: String): TextLanguage? {
        if (text.any(VIETNAMESE_CHARACTERS::contains)) return TextLanguage.VIETNAMESE
        if (text.any { it in 'A'..'Z' || it in 'a'..'z' }) return TextLanguage.ENGLISH
        return null
    }

    private const val NEUTRAL_PARENT_DEPTH = 3
    private const val COMPACT_MIN_SIZE_RATIO = 0.68f
    private const val COMPACT_ABSOLUTE_MIN_SP = 7
    private const val VIETNAMESE_CHARACTERS =
        "ÀÁẠẢÃÂẦẤẬẨẪĂẰẮẶẲẴÈÉẸẺẼÊỀẾỆỂỄÌÍỊỈĨÒÓỌỎÕÔỒỐỘỔỖƠỜỚỢỞỠ" +
            "ÙÚỤỦŨƯỪỨỰỬỮỲÝỴỶỸĐ" +
            "àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡ" +
            "ùúụủũưừứựửữỳýỵỷỹđ"
}

class PiperOsApplication : Application(), Application.ActivityLifecycleCallbacks {
    private var resumedActivity = WeakReference<Activity>(null)
    private var accountObservation: AccountSessionGuard.Observation? = null
    private var observedAccountUid: String? = null
    private var latestAccountState: AccountSessionState? = null
    private var routingAccountState = false
    private var accountObservationGeneration = 0L
    private var activityVerificationGeneration = 0L
    private val accountScopeListener = FirebaseAuth.AuthStateListener { auth ->
        AccountDataScope.activate(this, auth.currentUser?.uid)
        syncAccountObservation()
    }

    override fun onCreate() {
        super.onCreate()
        // The isolated PPS process has no FirebaseInitProvider; it only serves local Binder calls.
        if (Application.getProcessName().endsWith(":pps")) return
        AppUpdateMonitor.schedule(this)
        // Install App Check before any Firebase Auth, Firestore, or Database use.
        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
            PlayIntegrityAppCheckProviderFactory.getInstance()
        )
        FirebaseMessagingTokenStore.initialize(this)
        deleteSharedPreferences("account_session_guard")
        PiperUiPreferences.initialize(this)
        PiperFontPreferences.initialize(this)
        PiperAutoFont.initialize(this)
        AccountDataScope.activate(this, FirebaseAuth.getInstance().currentUser?.uid)
        FirebaseAuth.getInstance().addAuthStateListener(accountScopeListener)
        registerActivityLifecycleCallbacks(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Handler(Looper.getMainLooper()).post {
            val activity = resumedActivity.get()
                ?.takeUnless { it.isFinishing || it.isDestroyed }
                ?: return@post
            PiperModernUi.refresh(activity)
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        PiperAutoFont.watch(activity.window.decorView)
        PiperModernUi.watch(activity)
    }

    override fun onActivityResumed(activity: Activity) {
        resumedActivity = WeakReference(activity)
        PiperAutoFont.watch(activity.window.decorView)
        PiperModernUi.watch(activity)
        routingAccountState = false
        syncAccountObservation()
        latestAccountState?.let { routeAccountState(activity, it) }
        val generation = ++activityVerificationGeneration
        AccountSessionGuard.verify(activity) { state ->
            if (generation != activityVerificationGeneration) return@verify
            latestAccountState = state
            resumedActivity.get()?.let { routeAccountState(it, state) }
        }
    }

    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) {
        if (resumedActivity.get() === activity) resumedActivity.clear()
    }
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    /** Drops any expired snapshot collected for the previous local device session. */
    internal fun clearSessionGuardSnapshotForFreshLogin() {
        accountObservationGeneration++
        activityVerificationGeneration++
        accountObservation?.close()
        accountObservation = null
        observedAccountUid = null
        latestAccountState = null
        routingAccountState = false
    }

    private fun syncAccountObservation() {
        val currentUid = FirebaseAuth.getInstance().currentUser?.uid
        AccountDataScope.activate(this, currentUid)
        if (currentUid == observedAccountUid && accountObservation != null) return
        accountObservationGeneration++
        val generation = accountObservationGeneration
        accountObservation?.close()
        accountObservation = null
        latestAccountState = null
        observedAccountUid = currentUid
        if (currentUid == null) {
            return
        }
        accountObservation = AccountSessionGuard.observe(this) { state ->
            if (generation != accountObservationGeneration) return@observe
            latestAccountState = state
            resumedActivity.get()?.let { routeAccountState(it, state) }
        }
    }

    private fun routeAccountState(activity: Activity, state: AccountSessionState) {
        if (activity.isFinishing || activity.isDestroyed || routingAccountState) return
        when (state) {
            is AccountSessionState.Expired -> {
                if (
                    activity is LoginActivity ||
                    activity is WelcomeActivity ||
                    activity is SignupActivity ||
                    activity is PhoneAuthActivity ||
                    activity is ForgotPassword ||
                    activity is SplashScreenActivity
                ) return
                routingAccountState = true
                FirebaseAuth.getInstance().signOut()
                activity.startActivity(Intent(activity, LoginActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                })
            }
            AccountSessionState.Valid, AccountSessionState.Offline -> Unit
        }
    }
}
