package com.piperostool

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import com.google.firebase.auth.FirebaseAuth
import android.net.Uri
import android.view.animation.DecelerateInterpolator
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.collect
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class HomeActivity : AppCompatActivity() {

    private lateinit var btnHome: LinearLayout
    private lateinit var btnBeta: LinearLayout
    private lateinit var btnApps: LinearLayout
    private lateinit var btnSettings: LinearLayout
    private lateinit var btnDevices: LinearLayout

    private lateinit var listIcons: List<ImageView>
    private lateinit var listTexts: List<TextView>

    private var currentTab = 0
    private var infoHeaderCollapseProgress = 0f
    private val greetingHandler = Handler(Looper.getMainLooper())
    private val greetingRefresh = object : Runnable {
        override fun run() {
            if (currentTab != 4) updateHomeGreeting()
            greetingHandler.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L)
        }
    }
    private var backPressedTime: Long = 0
    private var isNavHidden = false
    private var isNavHiddenByKeyboard = false

    private lateinit var backToast: Toast
    private val sessionHandler = Handler(Looper.getMainLooper())
    private var checkingSession = false
    private var sessionChecksActive = false
    private var sessionCheckGeneration = 0
    private var leavingForAccountState = false
    private val authStateListener = FirebaseAuth.AuthStateListener {
        if (currentTab != 4) updateHomeGreeting()
        updateDrawerAccountAction()
        currentWindowConfig?.let(::renderWindowConfig)
        if (FirebaseAuth.getInstance().currentUser != null && PhoneAssistantStore.enabled(this)) {
            PhoneAssistantReminderScheduler.schedule(this)
        }
    }

    private var windowConfigJob: Job? = null
    private var currentWindowConfig: WindowConfig? = null
    private val windowConfigRefreshHandler = Handler(Looper.getMainLooper())

    private val windowConfigRefresh = object : Runnable {
        override fun run() {
            loadWindowConfig(silent = true)
            windowConfigRefreshHandler.postDelayed(this, 3_000L)
        }
    }
    private val sessionCheck = object : Runnable {
        override fun run() {
            verifyAccountSession()
            sessionHandler.postDelayed(this, SESSION_CHECK_INTERVAL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContentView(R.layout.activity_home)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                HomeHealthMonitor.state.collect { snapshot ->
                    if (currentTab != 4) renderHomeHealth(snapshot)
                }
            }
        }
        HomeHealthMonitor.start(this)

        PiperModernUi.watch(this)
        initViews()
        setupListeners()
        setupWindowDrawer()
        NetworkAccess.observe(this, this) { updateDrawerAccountAction() }
        setupBackPressHandler()
        setupKeyboardAwareBottomNav()
        setupNavigationBarAwareBottomNav()

        currentTab = savedInstanceState?.getInt(STATE_CURRENT_TAB, 0)?.coerceIn(0, 4) ?: 0
        val restoredPage = supportFragmentManager.findFragmentById(R.id.fragment_container)
        if (savedInstanceState == null || restoredPage == null) {
            replaceFragment(fragmentForTab(currentTab))
        }
        updateTabUI(currentTab)
        refreshThemeDependentChrome()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_CURRENT_TAB, currentTab)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        greetingHandler.removeCallbacks(greetingRefresh)
        greetingHandler.post(greetingRefresh)
        PhoneAssistantBackground.ensureForeground(this)

        updateTabUI(currentTab)
        refreshThemeDependentChrome()
        updateDrawerAccountAction()
        currentWindowConfig?.let(::renderWindowConfig)
    }

    override fun onPause() {
        greetingHandler.removeCallbacks(greetingRefresh)
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        FirebaseAuth.getInstance().addAuthStateListener(authStateListener)
        sessionChecksActive = true
        sessionCheckGeneration++
        leavingForAccountState = false
        sessionHandler.removeCallbacks(sessionCheck)
        sessionHandler.post(sessionCheck)
        windowConfigRefreshHandler.removeCallbacks(windowConfigRefresh)
        loadWindowConfig(silent = true)
        windowConfigRefreshHandler.postDelayed(windowConfigRefresh, 3_000L)
    }

    override fun onStop() {
        FirebaseAuth.getInstance().removeAuthStateListener(authStateListener)
        sessionChecksActive = false
        sessionCheckGeneration++
        sessionHandler.removeCallbacks(sessionCheck)
        windowConfigRefreshHandler.removeCallbacks(windowConfigRefresh)
        super.onStop()
    }

    private fun verifyAccountSession() {
        if (checkingSession || !sessionChecksActive) return
        val generation = sessionCheckGeneration
        checkingSession = true
        AccountSessionGuard.verify(this) { state ->
            checkingSession = false
            if (!sessionChecksActive || generation != sessionCheckGeneration) {
                return@verify
            }
            handleAccountState(state)
        }
    }

    private fun updateScreenHeader(selectedIndex: Int) {
        val title = findViewById<TextView>(R.id.homeScreenTitle)
        val summary = findViewById<TextView>(R.id.homeScreenSummary)
        val headerIcon = findViewById<ImageView>(R.id.homeScreenIcon)
        val headerIconResource = when (selectedIndex) {
            1 -> R.drawable.icon_beta
            2 -> R.drawable.apps
            3 -> R.drawable.settings
            4 -> R.drawable.devices
            else -> R.drawable.home
        }
        headerIcon.setImageResource(headerIconResource)
        val isInfo = selectedIndex == 4
        val statusRow = findViewById<View>(R.id.homeStatusRow)
        val dot = findViewById<View>(R.id.homeHealthDot)
        findViewById<View>(R.id.homeGreetingGroup).visibility = if (isInfo) View.GONE else View.VISIBLE
        dot.visibility = if (isInfo) View.GONE else View.VISIBLE
        if (isInfo) {
            statusRow.setOnClickListener(null)
            statusRow.isClickable = false
            statusRow.isFocusable = false
            title.setText(R.string.info_screen_title)
            summary.text = getString(R.string.info_shell_summary, AppVersion.name(this))
            summary.setTag(R.id.piper_preserve_modern_colors, true)
            summary.setTextColor(PiperModernUi.secondaryTextColor(this))
        } else {
            title.setText(when (selectedIndex) {
                1 -> R.string.beta_lab_title
                2 -> R.string.apps_screen_title
                3 -> R.string.settings_screen_title
                else -> R.string.home_screen_title
            })
            renderHomeHealth(HomeHealthMonitor.state.value)
            updateHomeGreeting()
        }
        summary.alpha = if (selectedIndex == 4) infoHeaderCollapseProgress else 1f
        if (selectedIndex != 4) infoHeaderCollapseProgress = 0f
        headerIcon.contentDescription = title.text
    }

    private fun renderHomeHealth(snapshot: HomeHealthSnapshot) {
        val summary = findViewById<TextView>(R.id.homeScreenSummary)
        val state = when {
            snapshot.running || snapshot.completedAt == 0L -> InfoHealthState.CHECKING
            snapshot.items.any { it.state == InfoHealthState.UNAVAILABLE } -> InfoHealthState.UNAVAILABLE
            snapshot.items.any { it.state == InfoHealthState.WARNING || it.state == InfoHealthState.SLOW } -> InfoHealthState.WARNING
            else -> InfoHealthState.HEALTHY
        }
        summary.text = when (state) {
            InfoHealthState.CHECKING -> snapshot.currentTitle?.let { getString(R.string.home_health_checking, it) }
                ?: getString(R.string.home_health_waiting)
            InfoHealthState.UNAVAILABLE -> getString(R.string.home_health_error)
            InfoHealthState.WARNING -> getString(R.string.home_health_warning)
            else -> getString(R.string.home_health_healthy)
        }
        val dark = PiperModernUi.isDark(this)
        val color = when (state) {
            InfoHealthState.HEALTHY -> if (dark) android.graphics.Color.rgb(74, 222, 128) else android.graphics.Color.rgb(21, 128, 61)
            InfoHealthState.WARNING -> if (dark) android.graphics.Color.rgb(251, 191, 36) else android.graphics.Color.rgb(161, 98, 7)
            InfoHealthState.UNAVAILABLE -> if (dark) android.graphics.Color.rgb(248, 113, 113) else android.graphics.Color.rgb(185, 28, 28)
            else -> PiperModernUi.secondaryTextColor(this)
        }
        val dot = findViewById<View>(R.id.homeHealthDot)
        // Keep the semantic status color independent of the theme's text tint.
        dot.setTag(R.id.piper_preserve_modern_colors, true)
        dot.backgroundTintList = null
        dot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
        summary.setTag(R.id.piper_preserve_modern_colors, true)
        summary.setTextColor(color)
        val statusRow = findViewById<View>(R.id.homeStatusRow)
        statusRow.isFocusable = true
        statusRow.setOnClickListener { showHomeHealthLog() }
    }

    private fun showHomeHealthLog() {
        val log = TextView(this).apply {
            textSize = 14f
            setTextColor(PiperModernUi.textColor(this@HomeActivity))
        }
        fun updateLog(snapshot: HomeHealthSnapshot) {
            log.text = if (snapshot.items.isEmpty()) getString(R.string.home_health_no_log)
            else snapshot.items.joinToString("\n\n") { item ->
                val marker = when (item.state) {
                    InfoHealthState.HEALTHY -> "🟢"
                    InfoHealthState.WARNING, InfoHealthState.SLOW -> "🟡"
                    InfoHealthState.UNAVAILABLE -> "🔴"
                    else -> "○"
                }
                marker + " " + item.title + "\n" + item.detail
            }
        }
        updateLog(HomeHealthMonitor.state.value)
        val dialog = PiperDialog.showCustom(
            context = this,
            title = getString(R.string.home_health_log_title),
            content = object : android.widget.ScrollView(this) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val maxHeight = (resources.displayMetrics.heightPixels * 0.45f).toInt()
                    super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST))
                }
            }.apply { addView(log) },
            positiveLabel = getString(android.R.string.ok),
            negativeLabel = null,
            neutralLabel = getString(R.string.home_health_refresh),
            onPositive = { true },
            onNeutral = { HomeHealthMonitor.start(this, force = true) }
        )
        val job = lifecycleScope.launch { HomeHealthMonitor.state.collect { updateLog(it) } }
        dialog.setOnDismissListener { job.cancel() }
    }

    private fun updateHomeGreeting() {
        val now = ZonedDateTime.now()
        val user = FirebaseAuth.getInstance().currentUser
        val profile = if (user != null) runCatching { PhoneAssistantStore.profile(this) }.getOrNull() else null
        val name = profile?.takeIf { it.uid == user?.uid }?.fullName?.trim()?.takeIf { it.isNotBlank() }
            ?: user?.displayName?.trim()?.takeIf { it.isNotBlank() }
            ?: getString(R.string.home_greeting_guest)
        val (icon, greeting) = when (now.hour) {
            in 4..5 -> R.drawable.sunrise_state to R.string.home_greeting_sunrise
            in 6..10 -> R.drawable.morning_state to R.string.home_greeting_morning
            in 11..15 -> R.drawable.noon_state to R.string.home_greeting_noon
            in 16..21 -> R.drawable.night_state to R.string.home_greeting_night
            else -> R.drawable.late_night_state to R.string.home_greeting_late
        }
        findViewById<ImageView>(R.id.homeGreetingIcon).apply {
            setTag(R.id.piper_preserve_modern_colors, true)
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(PiperModernUi.accentColor(this@HomeActivity))
        }
        findViewById<TextView>(R.id.homeGreetingText).apply {
            text = getString(greeting, name)
            setTextColor(PiperModernUi.textColor(this@HomeActivity))
        }
        findViewById<TextView>(R.id.homeGreetingTime).apply {
            val time = now.format(DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault()))
            text = getString(R.string.home_greeting_datetime, time, now.dayOfMonth, now.monthValue, now.year)
            setTextColor(PiperModernUi.secondaryTextColor(this@HomeActivity))
        }
    }

    /** Keeps the compact Info version line synchronized with the hero's actual scroll position. */
    fun setInfoHeaderCollapseProgress(progress: Float) {
        if (currentTab != 4 || isFinishing || isDestroyed) return
        val value = progress.coerceIn(0f, 1f)
        infoHeaderCollapseProgress = value
        findViewById<TextView>(R.id.homeScreenSummary)?.alpha = value
    }
    private fun handleAccountState(state: AccountSessionState) {
        if (leavingForAccountState) return
        when (state) {
            AccountSessionState.SignedOut -> updateDrawerAccountAction()
            AccountSessionState.Valid, AccountSessionState.Offline -> Unit
            is AccountSessionState.Expired -> {
                leavingForAccountState = true
                FirebaseAuth.getInstance().signOut()
                updateDrawerAccountAction()
                currentWindowConfig?.let(::renderWindowConfig)
                leavingForAccountState = false
            }
        }
    }

    private fun setupKeyboardAwareBottomNav() {
        val rootView = findViewById<View>(R.id.homeRoot)
        val visibleFrame = Rect()

        rootView.viewTreeObserver.addOnGlobalLayoutListener {
            rootView.getWindowVisibleDisplayFrame(visibleFrame)
            val screenHeight = rootView.rootView.height
            val keyboardHeight = screenHeight - visibleFrame.bottom
            val isKeyboardVisible = keyboardHeight > screenHeight * 0.15f

            if (isKeyboardVisible && !isNavHiddenByKeyboard) {
                hideBottomNav(force = true)
                isNavHiddenByKeyboard = true
            } else if (!isKeyboardVisible && isNavHiddenByKeyboard) {
                showBottomNav(force = true)
                isNavHiddenByKeyboard = false
            }
        }
    }

    private fun setupNavigationBarAwareBottomNav() {
        val root = findViewById<View>(R.id.homeRoot)
        val bottomBar = findViewById<View>(R.id.bottomNavCard)
        val header = findViewById<View>(R.id.homeHeader)
        val drawerPanel = findViewById<View>(R.id.homeWindowPanel)

        val baseBottomMargin = dp(16)
        val baseHeaderTopPadding = header.paddingTop
        val baseDrawerMargin = dp(12)

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val topInset = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or
                        WindowInsetsCompat.Type.displayCutout()
            ).top
            val navigationInset =
                insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom

            header.setPadding(
                header.paddingLeft,
                baseHeaderTopPadding + topInset,
                header.paddingRight,
                header.paddingBottom
            )

            bottomBar.updateLayoutParams<ConstraintLayout.LayoutParams> {
                bottomMargin = baseBottomMargin + navigationInset
            }

            (drawerPanel.layoutParams as? android.widget.FrameLayout.LayoutParams)?.let { params ->
                params.topMargin = baseDrawerMargin + topInset
                params.bottomMargin = baseDrawerMargin + navigationInset
                drawerPanel.layoutParams = params
            }

            insets
        }

        ViewCompat.requestApplyInsets(root)
    }

    private fun setupWindowDrawer() {
        findViewById<View>(R.id.btnHomeWindow).setOnClickListener {
            openWindowDrawer()
        }
        findViewById<View>(R.id.btnCloseHomeWindow).setOnClickListener {
            closeWindowDrawer()
        }
        findViewById<View>(R.id.homeWindowScrim).setOnClickListener {
            closeWindowDrawer()
        }
        findViewById<View>(R.id.homeWindowSupport).setOnClickListener {
            closeWindowDrawer { openSupport() }
        }
        findViewById<View>(R.id.btnHomeWindowLogout).setOnClickListener {
            if (FirebaseAuth.getInstance().currentUser == null) {
                closeWindowDrawer {
                    AccountAccessDialog.show(this) {
                        updateDrawerAccountAction()
                        currentWindowConfig?.let(::renderWindowConfig)
                    }
                }
            } else {
                closeWindowDrawer { confirmLogout() }
            }
        }
        updateDrawerAccountAction()
    }

    private fun updateDrawerAccountAction() {
        val button = findViewById<com.google.android.material.button.MaterialButton>(R.id.btnHomeWindowLogout)
        val signedIn = FirebaseAuth.getInstance().currentUser != null
        val online = NetworkAccess.isOnline(this)
        button.isEnabled = online
        button.alpha = if (online) 1f else 0.55f
        button.setText(if (signedIn) R.string.auth_logout else R.string.home_window_guest_action)
        button.setIconResource(if (signedIn) R.drawable.exit else R.drawable.user)
        if (!signedIn) {
            findViewById<View>(R.id.homeWindowProfile)?.visibility = View.GONE
            findViewById<View>(R.id.homeWindowSecurity)?.visibility = View.GONE
            findViewById<View>(R.id.dividerHomeProfileSecurity)?.visibility = View.GONE
            findViewById<View>(R.id.dividerHomeSecuritySupport)?.visibility = View.GONE
            PhoneAssistantReminderScheduler.cancel(applicationContext)
        }
    }

    private fun openWindowDrawer() {
        val overlay = findViewById<View>(R.id.homeWindowOverlay)
        if (overlay.visibility == View.VISIBLE) return

        val panel = findViewById<View>(R.id.homeWindowPanel)
        val scrim = findViewById<View>(R.id.homeWindowScrim)

        overlay.visibility = View.VISIBLE
        val distance = panel.width.takeIf { it > 0 } ?: dp(320)
        panel.translationX = distance.toFloat()
        scrim.alpha = 0f

        panel.animate().cancel()
        scrim.animate().cancel()
        panel.animate()
            .translationX(0f)
            .setDuration(260L)
            .setInterpolator(DecelerateInterpolator())
            .start()
        scrim.animate().alpha(1f).setDuration(220L).start()

        hideBottomNav(force = true)
        loadWindowConfig()
    }
    private fun loadWindowConfig(silent: Boolean = false) {
        if (windowConfigJob?.isActive == true) return

        if (!silent) {
            hideRemoteWindowRows()
            showWindowStatus(
                loading = true,
                message = "Đang tải cấu hình..."
            )
        }

        windowConfigJob = lifecycleScope.launch {
            try {
                val config = WindowConfigRepository.load(this@HomeActivity)
                val changed = config.rawJson != currentWindowConfig?.rawJson
                currentWindowConfig = config

                if (changed || !silent) {
                    renderWindowConfig(config)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentWindowConfig = null
                if (findViewById<View>(R.id.homeWindowOverlay).visibility == View.VISIBLE) {
                    hideRemoteWindowRows()
                    showWindowStatus(
                        loading = false,
                        message = "Các tính năng hiện tại không khả dụng.\nVui lòng kiểm tra mạng hoặc thử lại sau."
                    )
                }
            }
        }
    }

    private fun renderWindowConfig(config: WindowConfig) {
        updateDrawerAccountAction()
        val signedIn = FirebaseAuth.getInstance().currentUser != null
        val profileItem = config.homeWindow.firstOrNull {
            it.id == "personal_info" &&
                    it.action == "personal_info" &&
                    it.enabled
        }
        val securityItem = config.homeWindow.firstOrNull {
            it.id == "security" &&
                    it.action == "password_security" &&
                    it.enabled
        }
        val whatsNewItem = config.homeWindow.firstOrNull {
            it.id == "whats_new" &&
                    it.action == "whats_new" &&
                    it.enabled
        }
        if (listOf(profileItem, securityItem, whatsNewItem).none { it?.enabled == true }) {
            hideRemoteWindowRows()
            showWindowStatus(
                loading = false,
                message = "Hiện tại chưa khả dụng tính năng nào."
            )
            return
        }

        val profileVisible = bindHomeWindowRow(
            item = profileItem.takeIf { signedIn },
            rowId = R.id.homeWindowProfile,
            titleId = R.id.titleHomeWindowProfile,
            summaryId = R.id.summaryHomeWindowProfile,
            iconId = R.id.iconHomeWindowProfile,
            config = config
        )
        val securityVisible = bindHomeWindowRow(
            item = securityItem.takeIf { signedIn },
            rowId = R.id.homeWindowSecurity,
            titleId = R.id.titleHomeWindowSecurity,
            summaryId = R.id.summaryHomeWindowSecurity,
            iconId = R.id.iconHomeWindowSecurity,
            config = config
        )
        val whatsNewVisible = bindHomeWindowRow(
            item = whatsNewItem,
            rowId = R.id.homeWindowWhatsNew,
            titleId = R.id.titleHomeWindowWhatsNew,
            summaryId = R.id.summaryHomeWindowWhatsNew,
            iconId = R.id.iconHomeWindowWhatsNew,
            config = config
        )

        findViewById<View>(R.id.dividerHomeProfileSecurity).visibility =
            if (profileVisible && securityVisible) View.VISIBLE else View.GONE

        findViewById<View>(R.id.dividerHomeSecuritySupport).visibility =
            if (profileVisible || securityVisible) View.VISIBLE else View.GONE

        findViewById<View>(R.id.dividerHomeWhatsNewLogout).visibility =
            if (whatsNewVisible) View.VISIBLE else View.GONE

        findViewById<View>(R.id.homeWindowSupportSpacer).visibility =
            if (whatsNewVisible) View.VISIBLE else View.GONE

        if (profileVisible || securityVisible || whatsNewVisible) {
            findViewById<View>(R.id.homeWindowRemoteStatus).visibility = View.GONE
        } else {
            showWindowStatus(
                loading = false,
                message = "Hiện tại chưa khả dụng tính năng nào."
            )
        }
    }

    private fun bindHomeWindowRow(
        item: WindowConfigItem?,
        rowId: Int,
        titleId: Int,
        summaryId: Int,
        iconId: Int,
        config: WindowConfig
    ): Boolean {
        val row = findViewById<View>(rowId)

        if (item == null || !item.enabled) {
            row.visibility = View.GONE
            return false
        }

        val iconResource = when (item.icon) {
            "user" -> R.drawable.user
            "security" -> R.drawable.security
            "speaker" -> R.drawable.speaker
            else -> 0
        }

        if (iconResource == 0) {
            row.visibility = View.GONE
            return false
        }

        findViewById<TextView>(titleId).text = item.title
        findViewById<TextView>(summaryId).text = item.summary
        findViewById<ImageView>(iconId).setImageResource(iconResource)
        row.alpha = if (item.enabled) 1f else 0.5f
        row.isClickable = true
        row.isFocusable = true

        row.setOnClickListener {
            if (!item.enabled) {
                PiperDialog.showMessage(
                    context = this,
                    title = "Tính năng hiện không khả dụng",
                    message = "Tính năng này hiện không khả dụng.",
                    icon = R.drawable.error_bug,
                    positiveLabel = "Đóng"
                )
                return@setOnClickListener
            }
            val destination = when (item.action) {
                "personal_info" ->
                    Intent(this, AccountProfileActivity::class.java)

                "password_security" ->
                    Intent(this, PasswordSecurityActivity::class.java)
                        .putExtra("window_config_json", config.rawJson)

                "whats_new" ->
                    Intent(this, WhatsNewActivity::class.java)

                else -> null
            }

            if (destination != null) {
                closeWindowDrawer { startActivity(destination) }
            }
        }

        row.visibility = View.VISIBLE
        return true
    }

    private fun hideRemoteWindowRows() {
        findViewById<View>(R.id.homeWindowProfile).visibility = View.GONE
        findViewById<View>(R.id.homeWindowSecurity).visibility = View.GONE
        findViewById<View>(R.id.homeWindowWhatsNew).visibility = View.GONE
        findViewById<View>(R.id.dividerHomeProfileSecurity).visibility = View.GONE
        findViewById<View>(R.id.dividerHomeSecuritySupport).visibility = View.GONE
        findViewById<View>(R.id.dividerHomeWhatsNewLogout).visibility = View.GONE
        findViewById<View>(R.id.homeWindowSupportSpacer).visibility = View.GONE
    }

    private fun showWindowStatus(
        loading: Boolean,
        message: String
    ) {
        findViewById<View>(R.id.homeWindowRemoteStatus).visibility = View.VISIBLE
        findViewById<View>(R.id.homeWindowLoading).visibility =
            if (loading) View.VISIBLE else View.GONE
        findViewById<View>(R.id.homeWindowStatusIcon).visibility =
            if (loading) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.homeWindowStatusMessage).text = message
    }
    private fun closeWindowDrawer(afterClosed: (() -> Unit)? = null): Boolean {
        val overlay = findViewById<View>(R.id.homeWindowOverlay)
        if (overlay.visibility != View.VISIBLE) {
            afterClosed?.invoke()
            return false
        }

        val panel = findViewById<View>(R.id.homeWindowPanel)
        val scrim = findViewById<View>(R.id.homeWindowScrim)
        val distance = panel.width.takeIf { it > 0 } ?: dp(320)

        panel.animate().cancel()
        scrim.animate().cancel()
        panel.animate()
            .translationX(distance.toFloat())
            .setDuration(220L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                overlay.visibility = View.GONE
                panel.translationX = 0f
                afterClosed?.invoke()
            }
            .start()
        scrim.animate().alpha(0f).setDuration(180L).start()

        showBottomNav(force = true)
        return true
    }

    private fun openSupport() {
        val intent = Intent(
            Intent.ACTION_SENDTO,
            Uri.parse("mailto:gayivt@gmail.com")
        ).apply {
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.home_support_email_subject))
        }

        runCatching { startActivity(intent) }.onFailure {
            Toast.makeText(
                this,
                R.string.home_support_no_email,
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun confirmLogout() {
        if (!NetworkAccess.isOnline(this)) {
            NetworkAccess.showOffline(findViewById(android.R.id.content))
            return
        }
        PiperDialog.showCustom(
            context = this,
            title = getString(R.string.auth_logout),
            message = getString(R.string.logout_confirmation),
            positiveLabel = getString(R.string.auth_logout),
            destructive = true,
            requiresNetwork = true,
            onPositive = {
                if (!NetworkAccess.isOnline(this)) {
                    NetworkAccess.showOffline(findViewById(android.R.id.content))
                    false
                } else {
                    DeviceSessionManager.endCurrentSession(applicationContext) {
                        FirebaseAuth.getInstance().signOut()
                        updateDrawerAccountAction()
                        currentWindowConfig?.let(::renderWindowConfig)
                    }
                    true
                }
            }
        )
    }
    private fun setupBackPressHandler() {
        val callback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (closeWindowDrawer()) return

                if (currentTab != 0) {
                    replaceFragment(homeFragment())
                    currentTab = 0
                    updateTabUI(0)
                    showBottomNav(force = true)
                    return
                }

                if (backPressedTime + 2000 > System.currentTimeMillis()) {
                    backToast.cancel()
                    finish()
                } else {
                    backToast = Toast.makeText(
                        baseContext,
                        R.string.home_press_again_to_exit,
                        Toast.LENGTH_SHORT
                    )
                    backToast.show()
                }
                backPressedTime = System.currentTimeMillis()
            }
        }
        onBackPressedDispatcher.addCallback(this, callback)
    }

    private fun initViews() {
        btnHome = findViewById(R.id.navHome)
        btnBeta = findViewById(R.id.navBeta)
        btnApps = findViewById(R.id.navApps)
        btnSettings = findViewById(R.id.navSettings)
        btnDevices = findViewById(R.id.navDevices)

        listIcons = listOf(
            findViewById(R.id.iconHome),
            findViewById(R.id.iconNews),
            findViewById(R.id.iconApps),
            findViewById(R.id.iconSettings),
            findViewById(R.id.iconDevices)
        )

        listTexts = listOf(
            findViewById(R.id.txtHome),
            findViewById(R.id.txtNews),
            findViewById(R.id.txtApps),
            findViewById(R.id.txtSettings),
            findViewById(R.id.txtDevices)
        )
    }

    private fun setupListeners() {
        btnHome.setOnClickListener {
            if (currentTab != 0) {
                replaceFragment(homeFragment())
                currentTab = 0
                updateTabUI(0)
                showBottomNav(force = true)
            }
        }
        btnBeta.setOnClickListener {
            if (currentTab != 1) {
                replaceFragment(BetaFragment())
                currentTab = 1
                updateTabUI(1)
                showBottomNav(force = true)
            }
        }
        btnApps.setOnClickListener {
            if (currentTab != 2) {
                replaceFragment(AppsFragment())
                currentTab = 2
                updateTabUI(2)
                showBottomNav(force = true)
            }
        }
        btnSettings.setOnClickListener {
            if (currentTab != 3) {
                replaceFragment(SettingFragment())
                currentTab = 3
                updateTabUI(3)
                showBottomNav(force = true)
            }
        }
        btnDevices.setOnClickListener {
            if (currentTab != 4) {
                replaceFragment(InfoFragment())
                currentTab = 4
                updateTabUI(4)
                showBottomNav(force = true)
            }
        }
    }

    private fun replaceFragment(fragment: Fragment) {
        // Keep the shared animated backdrop alive while the fragment view is replaced.
        PiperModernUi.setAuroraVisible(this, true)
        val transaction = supportFragmentManager.beginTransaction()
        // Commit synchronously so the new page is ready before the next frame.
        transaction.setReorderingAllowed(true)
        transaction.replace(R.id.fragment_container, fragment)
        transaction.commitNow()
        val page = fragment.view ?: return
        page.translationY = dp(6).toFloat()
        page.animate()
            .translationY(0f)
            .setDuration(170L)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withLayer()
            .start()
    }

    private fun fragmentForTab(index: Int): Fragment = when (index) {
        1 -> BetaFragment()
        2 -> AppsFragment()
        3 -> SettingFragment()
        4 -> InfoFragment()
        else -> homeFragment()
    }

    private fun updateTabUI(selectedIndex: Int) {
        updateScreenHeader(selectedIndex)
        val activeColorCode = PiperModernUi.accentColor(this)
        val unselectedColor = PiperModernUi.secondaryTextColor(this)

        for (i in listIcons.indices) {
            if (i == selectedIndex) {
                listIcons[i].imageTintList = ColorStateList.valueOf(activeColorCode)
                listTexts[i].setTextColor(activeColorCode)
                listTexts[i].setTypeface(listTexts[i].typeface, Typeface.BOLD)
            } else {
                listIcons[i].imageTintList = ColorStateList.valueOf(unselectedColor)
                listTexts[i].setTextColor(unselectedColor)
                listTexts[i].setTypeface(listTexts[i].typeface, Typeface.NORMAL)
            }
        }
    }

    /** Repaints the activity-owned chrome from PiperOS's selected palette without recreating the page. */
    fun refreshThemeDependentChrome() {
        if (isFinishing || isDestroyed) return
        val accent = PiperModernUi.accentColor(this)
        val density = resources.displayMetrics.density
        val navFill = PiperModernUi.surfaceColor(this)

        // Match the Info health card: opaque white in light mode and translucent
        // dark glass in dark mode, including during the animated theme transition.
        findViewById<View>(R.id.bottomNavCard)?.apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(navFill)
                cornerRadius = 36f * density
                setStroke(
                    (1.5f * density).toInt().coerceAtLeast(1),
                    ColorUtils.setAlphaComponent(accent, 190)
                )
            }
            clipToOutline = true
            elevation = dp(8).toFloat()
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                outlineSpotShadowColor = ColorUtils.setAlphaComponent(accent, 90)
                outlineAmbientShadowColor = ColorUtils.setAlphaComponent(accent, 45)
            }
            invalidate()
            postInvalidateOnAnimation()
        }
        findViewById<android.widget.ImageButton>(R.id.btnHomeWindow)?.apply {
            background = android.graphics.drawable.InsetDrawable(android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(ColorUtils.blendARGB(ColorUtils.setAlphaComponent(PiperModernUi.dialogSurfaceColor(this@HomeActivity), 255), accent, 0.12f))
                setStroke(dp(1), ColorUtils.setAlphaComponent(accent, 150))
            }, dp(4))
            setPadding(dp(15), dp(15), dp(15), dp(15))
            imageTintList = ColorStateList.valueOf(accent)
        }
        if (::listIcons.isInitialized && ::listTexts.isInitialized) {
            updateTabUI(currentTab)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    fun hideBottomNav(force: Boolean = false) {
        if (!force && currentTab != 2) return
        if (isNavHidden) return

        val bottomBar = findViewById<View>(R.id.bottomNavCard)

        bottomBar?.let {
            it.animate().cancel()
            it.animate()
                .translationY(it.height.toFloat() + 50f)
                .setInterpolator(android.view.animation.AccelerateInterpolator())
                .setDuration(250)
                .start()
            isNavHidden = true
        }
    }

    fun showBottomNav(force: Boolean = false) {
        if (!force && isNavHiddenByKeyboard) return
        if (!isNavHidden) return

        val bottomBar = findViewById<View>(R.id.bottomNavCard)

        bottomBar?.let {
            it.animate().cancel()
            it.animate()
                .translationY(0f)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .setDuration(250)
                .start()
            isNavHidden = false
        }
    }

    companion object {
        private const val SESSION_CHECK_INTERVAL_MS = 10_000L
        private const val STATE_CURRENT_TAB = "home.current_tab"
    }
}
