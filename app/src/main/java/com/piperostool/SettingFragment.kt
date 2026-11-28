package com.piperostool

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import java.util.concurrent.Executor
import kotlin.system.exitProcess



class SettingFragment : Fragment() {
    private lateinit var layoutAdmin: LinearLayout
    private lateinit var switchAdmin: SwitchMaterial
    private lateinit var layoutFingerprint: LinearLayout
    private lateinit var switchFingerprint: SwitchMaterial
// UI Password
    private lateinit var layoutPasswordToggle: LinearLayout
    private lateinit var switchPassword: SwitchMaterial
    private lateinit var btnChangeLock: LinearLayout
    private lateinit var btnPermissions: LinearLayout
    private lateinit var tvChangeLockStatus: TextView
    private lateinit var devicePolicyManager: DevicePolicyManager
    private lateinit var componentName: ComponentName
    private lateinit var executor: Executor
    private lateinit var biometricPrompt: BiometricPrompt
    private lateinit var promptInfo: BiometricPrompt.PromptInfo

    private lateinit var layoutChangeBackground: LinearLayout

    private lateinit var layoutResetBackground: LinearLayout

    private lateinit var tvCurrentBackground: TextView
    private lateinit var layoutColorMode: View
    private lateinit var layoutLanguage: View
    private lateinit var layoutFont: View
    private lateinit var tvColorModeValue: TextView
    private lateinit var tvLanguageValue: TextView
    private lateinit var tvFontValue: TextView
    private lateinit var settingsRoot: View
    private val appearanceSwatches = mutableListOf<AppearanceSwatch>()
    private val settingsAccentIconPairs = listOf(
        R.id.deviceAdminIconContainer to R.id.deviceAdminIcon,
        R.id.fingerprintIconContainer to R.id.fingerprintSettingsIcon,
        R.id.passwordIconContainer to R.id.passwordSettingsIcon,
        R.id.changeLockIconContainer to R.id.changeLockSettingsIcon,
        R.id.permissionsIconContainer to R.id.permissionsSettingsIcon,
        R.id.languageIconContainer to R.id.languageSettingsIcon,
        R.id.fontIconContainer to R.id.fontSettingsIcon,
        R.id.backgroundIconContainer to R.id.backgroundSettingsIcon,
        R.id.resetBackgroundIconContainer to R.id.resetBackgroundSettingsIcon,
        R.id.updateIconContainer to R.id.updateSettingsIcon,
        R.id.logoutIconContainer to R.id.logoutSettingsIcon
    )
    private var pendingAccentKey: String? = null

    private data class AppearanceSwatch(
        val option: PiperUiPreferences.AccentOption,
        val frame: FrameLayout,
        val ring: FrameLayout,
        val circle: FrameLayout,
        val check: TextView
    )
// Firebase reference
    private val database = FirebaseDatabase.getInstance()
    private val auth = FirebaseAuth.getInstance()
    private val userId: String
        get() = auth.currentUser?.uid ?: "unknown_user"
// Launcher cho Device Admin

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            if (saveImageToInternalStorage(it)) {
                showRestartDialog()
            } else {
                Toast.makeText(context, "Lỗi khi lưu ảnh! Hãy thử ảnh khác.", Toast.LENGTH_SHORT).show()
            }
        }
    }
    private val adminResultLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        updateAdminSwitchState()
    }



// Launcher cho LockScreenActivity (nhận kết quả trả về khi thiết lập xong)

    private val lockScreenLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->

// Khi quay lại từ màn hình cài password, cập nhật lại trạng thái switch password

        checkPasswordStatusFromFirebase()

    }



    override fun onCreateView(

        inflater: LayoutInflater, container: ViewGroup?,

        savedInstanceState: Bundle?

    ): View? {

        return inflater.inflate(R.layout.fragment_setting, container, false)

    }



    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {

        super.onViewCreated(view, savedInstanceState)



        initViews(view)
        settingsRoot = view
        clearLegacyRowSurfaces(view)
        view.findViewById<View>(R.id.settingsAccountSurface).apply {
            visibility = View.GONE
            (parent as? ViewGroup)?.let { container ->
                val index = container.indexOfChild(this)
                if (index > 0) container.getChildAt(index - 1).visibility = View.GONE
            }
        }
        view.findViewById<View>(R.id.btnCheckUpdate).setOnClickListener {
            startActivity(Intent(requireContext(), AppUpdateActivity::class.java))
        }
        NetworkAccess.observe(viewLifecycleOwner, requireContext()) { online ->
            layoutPasswordToggle.visibility = if (online) View.VISIBLE else View.GONE
            btnChangeLock.visibility = if (online) View.VISIBLE else View.GONE
            if (!online) {
                tvChangeLockStatus.text = getString(R.string.settings_lock_offline)
                NetworkAccess.showOffline(view)
            }
        }

        setupBiometric()

        setupDeviceAdmin()

        updateBackgroundStatusText()
        updateAppearanceStatus()

        layoutLanguage.setOnClickListener { showLanguageDialog() }
        layoutFont.setOnClickListener { showFontDialog() }


        // --- XỬ LÝ HÌNH NỀN (MỚI) ---
        layoutChangeBackground.setOnClickListener {
            pickImageLauncher.launch("image/*") // Mở thư viện chọn ảnh
        }

        layoutResetBackground.setOnClickListener {
            resetBackgroundAndRestart()
        }

// --- XỬ LÝ SWITCH VÂN TAY (Chỉ bắt sự kiện Layout) ---

        layoutFingerprint.setOnClickListener {
            val isFingerprintOn = switchFingerprint.isChecked
            if (isFingerprintOn && !NetworkAccess.isOnline(requireContext())) {
                NetworkAccess.showOffline(settingsRoot)
                return@setOnClickListener
            }
            if (isFingerprintOn) {
                checkSecurityConstraintForFingerprint()
            } else {
                biometricPrompt.authenticate(promptInfo)

            }

        }


        layoutPasswordToggle.setOnClickListener {

            showLockTypeSelectionDialog()

        }



// --- NÚT THAY ĐỔI MÃ KHÓA ---

        btnChangeLock.setOnClickListener {

            showLockTypeSelectionDialog()

        }

        PiperModernUi.apply(view)
        setupAppearancePicker(view)

    }

    private fun showLogoutConfirmation() {
        PiperDialog.showConfirm(
            context = requireContext(),
            title = getString(R.string.auth_logout),
            message = getString(R.string.logout_confirmation),
            positiveLabel = getString(R.string.auth_logout),
            destructive = true
        ) {
                DeviceSessionManager.endCurrentSession(requireContext()) {
                    auth.signOut()
                    startActivity(
                        Intent(requireContext(), LoginActivity::class.java).apply {
                            flags =
                                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                        }
                    )
                    requireActivity().finish()
                }
        }
    }



    private fun clearLegacyRowSurfaces(view: View) {
        val rowIds = intArrayOf(
            R.id.layoutDeviceAdmin,
            R.id.layoutFingerprint,
            R.id.layoutPasswordToggle,
            R.id.btnChangeLock,
            R.id.btnPermissions,
            R.id.btnCheckUpdate,
            R.id.layoutColorMode,
            R.id.layoutLanguage,
            R.id.layoutFont,
            R.id.layoutChangeBackground,
            R.id.layoutResetBackground,
            R.id.btnSettingLogout,
        )
        rowIds.forEach { id ->
            view.findViewById<View>(id)?.setBackgroundColor(Color.TRANSPARENT)
        }
    }

    private fun initViews(view: View) {

        switchAdmin = view.findViewById(R.id.switchDeviceAdmin)

        layoutAdmin = view.findViewById(R.id.layoutDeviceAdmin)



        switchFingerprint = view.findViewById(R.id.switchFingerprint)

        layoutFingerprint = view.findViewById(R.id.layoutFingerprint)



        layoutPasswordToggle = view.findViewById(R.id.layoutPasswordToggle)

        switchPassword = view.findViewById(R.id.switchPassword)



        btnChangeLock = view.findViewById(R.id.btnChangeLock)

        btnPermissions = view.findViewById(R.id.btnPermissions)

        tvChangeLockStatus = view.findViewById(R.id.tvChangeLockStatus)


        layoutChangeBackground = view.findViewById(R.id.layoutChangeBackground)

        layoutResetBackground = view.findViewById(R.id.layoutResetBackground)

        tvCurrentBackground = view.findViewById(R.id.tvCurrentBackground)
        layoutColorMode = view.findViewById(R.id.layoutColorMode)
        layoutLanguage = view.findViewById(R.id.layoutLanguage)
        layoutFont = view.findViewById(R.id.layoutFont)
        tvColorModeValue = view.findViewById(R.id.tvColorModeValue)
        tvLanguageValue = view.findViewById(R.id.tvLanguageValue)
        tvFontValue = view.findViewById(R.id.tvFontValue)


        btnPermissions.setOnClickListener {

            val intent = Intent(requireContext(), PermissionManagerActivity::class.java)

            startActivity(intent)

        }


    }

    private fun updateAppearanceStatus() {
        tvColorModeValue.setText(
            when (PiperUiPreferences.colorMode(requireContext())) {
                PiperColorMode.SYSTEM -> R.string.settings_color_system
                PiperColorMode.LIGHT -> R.string.settings_color_light
                PiperColorMode.DARK -> R.string.settings_color_dark
            }
        )
        tvLanguageValue.setText(
            when (PiperUiPreferences.selectedLanguage(requireContext())) {
                "en" -> R.string.settings_language_en
                "vi" -> R.string.settings_language_vi
                else -> R.string.settings_language_system
            }
        )
        tvFontValue.text = PiperFontPreferences.selectedName(requireContext())
    }

    private fun setupAppearancePicker(view: View) {
        val preserveTag = R.id.piper_preserve_modern_colors
        view.findViewById<View>(R.id.themeIconContainer)?.setTag(preserveTag, true)
        view.findViewById<View>(R.id.accentIconContainer)?.setTag(preserveTag, true)
        view.findViewById<View>(R.id.themeModeSelector)?.setTag(preserveTag, true)
        view.findViewById<View>(R.id.themeModeOptions)?.setTag(preserveTag, true)
        view.findViewById<View>(R.id.themeModeIndicator)?.setTag(preserveTag, true)
        view.findViewById<View>(R.id.accentColorChoices)?.setTag(preserveTag, true)
        view.findViewById<View>(R.id.overviewAccentBar)?.setTag(preserveTag, true)
        view.findViewById<View>(R.id.appearanceAccentBar)?.setTag(preserveTag, true)
        view.findViewById<View>(R.id.securityAccentBar)?.setTag(preserveTag, true)
        view.findViewById<View>(R.id.updateAccentBar)?.setTag(preserveTag, true)
        settingsAccentIconPairs.forEach { (containerId, _) ->
            view.findViewById<View>(containerId)?.setTag(preserveTag, true)
        }

        val modeRows = listOf(
            Triple(R.id.themeModeSystem, R.id.themeSystemGlyph, PiperColorMode.SYSTEM),
            Triple(R.id.themeModeLight, R.id.themeLightGlyph, PiperColorMode.LIGHT),
            Triple(R.id.themeModeDark, R.id.themeDarkGlyph, PiperColorMode.DARK)
        )
        modeRows.forEach { (rowId, _, mode) ->
            view.findViewById<View>(rowId).apply {
                setTag(preserveTag, true)
                setOnClickListener { selectColorMode(mode) }
            }
        }
        updateThemeIndicator(PiperUiPreferences.colorMode(requireContext()), animate = false)

        val optionsContainer = view.findViewById<LinearLayout>(R.id.accentColorChoices)
        optionsContainer.removeAllViews()
        appearanceSwatches.clear()
        PiperUiPreferences.accentOptions().forEach { option ->
            val item = createAppearanceSwatch(option)
            appearanceSwatches += item
            optionsContainer.addView(item.frame)
            item.frame.setOnClickListener {
                if (PiperModernUi.accentColor(requireContext()) == option.color &&
                    PiperUiPreferences.accentKey(requireContext()) == option.key
                ) return@setOnClickListener
                pendingAccentKey = option.key
                PiperModernUi.animateAccentTo(
                    requireActivity(), option.key, option.color
                ) { animatedColor -> renderAppearancePicker(animatedColor) }
            }
        }
        renderAppearancePicker(PiperModernUi.accentColor(requireContext()))
    }

    private fun createAppearanceSwatch(option: PiperUiPreferences.AccentOption): AppearanceSwatch {
        val context = requireContext()
        val preserveTag = R.id.piper_preserve_modern_colors
        val frame = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
            setTag(preserveTag, true)
            contentDescription = getString(option.labelRes)
            isClickable = true
            isFocusable = true
        }
        val ring = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER)
            setTag(preserveTag, true)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
            }
        }
        val circle = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER)
            setTag(preserveTag, true)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(option.color)
            }
        }
        val check = TextView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setTag(preserveTag, true)
            gravity = Gravity.CENTER
            text = "✓"
            textSize = 23f
            setTextColor(Color.WHITE)
            visibility = View.GONE
        }
        circle.addView(check)
        ring.addView(circle)
        frame.addView(ring)
        return AppearanceSwatch(option, frame, ring, circle, check)
    }

    private fun selectColorMode(mode: PiperColorMode) {
        if (PiperUiPreferences.colorMode(requireContext()) == mode) return
        val activity = requireActivity()
        updateThemeIndicator(mode, animate = true)
        PiperModernUi.animateColorMode(activity, mode) {
            if (view != null) renderAppearancePicker(PiperModernUi.accentColor(activity))
        }
        renderAppearancePicker(PiperModernUi.accentColor(activity))
    }

    private fun updateThemeIndicator(mode: PiperColorMode, animate: Boolean) {
        val root = settingsRoot
        val selector = root.findViewById<FrameLayout>(R.id.themeModeSelector)
        val options = root.findViewById<LinearLayout>(R.id.themeModeOptions)
        val indicator = root.findViewById<View>(R.id.themeModeIndicator)
        val rows = listOf(R.id.themeModeSystem, R.id.themeModeLight, R.id.themeModeDark)
        val selectedRow = root.findViewById<View>(when (mode) {
            PiperColorMode.SYSTEM -> rows[0]
            PiperColorMode.LIGHT -> rows[1]
            PiperColorMode.DARK -> rows[2]
        })
        val selectedIndex = when (mode) {
            PiperColorMode.SYSTEM -> 0
            PiperColorMode.LIGHT -> 1
            PiperColorMode.DARK -> 2
        }
        selector.post {
            if (options.width <= 0 || selectedRow.width <= 0 || !isAdded) return@post
            val rowWidth = selectedRow.width
            val rowHeight = selectedRow.height
            if (rowWidth <= 0 || rowHeight <= 0) return@post
            val inset = dp(3)
            val params = (indicator.layoutParams as FrameLayout.LayoutParams).apply {
                width = rowWidth - inset * 2
                height = rowHeight - inset * 2
                gravity = Gravity.TOP or Gravity.START
                leftMargin = options.paddingLeft + inset
                topMargin = options.paddingTop + inset
            }
            indicator.layoutParams = params
            val targetX = (selectedRow.left - options.paddingLeft).toFloat()
            if (animate) {
                indicator.animate().cancel()
                indicator.animate()
                    .translationX(targetX)
                    .setDuration(280L)
                    .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
                    .start()
            } else {
                indicator.translationX = targetX
            }
        }
    }

    private fun renderAppearancePicker(accent: Int) {
        val view = settingsRoot
        val context = view.context
        val mode = PiperUiPreferences.colorMode(context)
        val surface = PiperModernUi.surfaceColor(context)
        val secondary = PiperModernUi.secondaryTextColor(context)
        val text = PiperModernUi.textColor(context)
        val dark = PiperModernUi.isDark(context)
        val paleAccent = ColorUtils.blendARGB(surface, accent, if (dark) 0.24f else 0.12f)

        listOf(
            R.id.appearanceAccentBar,
            R.id.overviewAccentBar,
            R.id.securityAccentBar,
            R.id.updateAccentBar
        ).forEach { id ->
            view.findViewById<View>(id)?.background = roundedShape(accent, accent, 100f, 0f)
        }
        settingsAccentIconPairs.forEach { (containerId, iconId) ->
            view.findViewById<View>(containerId)?.background = roundedShape(
                paleAccent,
                ColorUtils.setAlphaComponent(accent, 58),
                18f,
                1f
            )
            view.findViewById<ImageView>(iconId)?.imageTintList =
                android.content.res.ColorStateList.valueOf(accent)
        }
        view.findViewById<ImageView>(R.id.ivThemeIcon)?.apply {
            val effectiveDark = PiperUiPreferences.isDark(context, mode)
            setImageResource(if (effectiveDark) R.drawable.night_mode else R.drawable.day_mode)
            imageTintList = android.content.res.ColorStateList.valueOf(accent)
        }
        view.findViewById<View>(R.id.themeIconContainer)?.background =
            roundedShape(paleAccent, ColorUtils.setAlphaComponent(accent, 58), 18f, 1f)
        view.findViewById<ImageView>(R.id.ivAccentIcon)?.imageTintList =
            android.content.res.ColorStateList.valueOf(accent)
        view.findViewById<View>(R.id.accentIconContainer)?.background =
            roundedShape(paleAccent, ColorUtils.setAlphaComponent(accent, 58), 18f, 1f)
        view.findViewById<View>(R.id.themeModeSelector)?.background =
            roundedShape(ColorUtils.blendARGB(surface, accent, 0.045f), ColorUtils.setAlphaComponent(accent, 34), 24f, 1f)
        view.findViewById<View>(R.id.themeModeIndicator)?.background =
            roundedShape(surface, ColorUtils.setAlphaComponent(accent, 45), 18f, 1f)

        val modeRows = listOf(
            Triple(R.id.themeModeSystem, R.id.themeSystemGlyph, PiperColorMode.SYSTEM),
            Triple(R.id.themeModeLight, R.id.themeLightGlyph, PiperColorMode.LIGHT),
            Triple(R.id.themeModeDark, R.id.themeDarkGlyph, PiperColorMode.DARK)
        )
        modeRows.forEach { (rowId, iconId, itemMode) ->
            val selected = mode == itemMode
            view.findViewById<View>(rowId).setBackgroundColor(Color.TRANSPARENT)
            view.findViewById<ImageView>(iconId).imageTintList =
                android.content.res.ColorStateList.valueOf(if (selected) accent else secondary)
            val labelId = when (itemMode) {
                PiperColorMode.SYSTEM -> R.id.labelThemeSystem
                PiperColorMode.LIGHT -> R.id.labelThemeLight
                PiperColorMode.DARK -> R.id.labelThemeDark
            }
            view.findViewById<TextView>(labelId).setTextColor(if (selected) accent else text)
        }

        view.findViewById<TextView>(R.id.tvColorModeValue).setText(
            when (mode) {
                PiperColorMode.SYSTEM -> R.string.settings_color_system
                PiperColorMode.LIGHT -> R.string.settings_color_light
                PiperColorMode.DARK -> R.string.settings_color_dark
            }
        )
        val selectedKey = pendingAccentKey ?: PiperUiPreferences.accentKey(context)
        appearanceSwatches.forEach { swatch ->
            val selected = swatch.option.key == selectedKey
            swatch.frame.background = null
            swatch.ring.background = if (selected) {
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.WHITE)
                }
            } else null
            swatch.ring.elevation = 0f
            swatch.check.visibility = if (selected) View.VISIBLE else View.GONE
            swatch.frame.contentDescription = getString(swatch.option.labelRes) +
                if (selected) ", ${getString(R.string.settings_selected)}" else ""
        }
    }

    private fun roundedShape(fill: Int, stroke: Int, radiusDp: Float, strokeDp: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadius = radiusDp * resources.displayMetrics.density
            if (strokeDp > 0f) setStroke(dp(strokeDp.toInt().coerceAtLeast(1)), stroke)
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt().coerceAtLeast(1)

    private fun showLanguageDialog() {
        val current = PiperUiPreferences.selectedLanguage(requireContext())
        PiperActionSheet.showSingleSelect(
            context = requireContext(),
            title = getString(R.string.settings_language),
            choices = listOf(
                PiperSheetChoice("system", getString(R.string.settings_language_system), current == "system"),
                PiperSheetChoice("vi", getString(R.string.settings_language_vi), current == "vi"),
                PiperSheetChoice("en", getString(R.string.settings_language_en), current == "en")
            ),
            onSelect = { key ->
                PiperUiPreferences.setLanguage(requireContext(), key)
                requireActivity().recreate()
            },
            onRemove = {},
            onAdd = {}
        )
    }

    private fun showFontDialog() {
        val activeContext = requireContext()
        val selected = PiperFontPreferences.selectedKey(activeContext)
        PiperActionSheet.showSingleSelect(
            context = activeContext,
            title = getString(R.string.settings_font),
            choices = PiperFontPreferences.choices(activeContext).map { choice ->
                PiperSheetChoice(
                    key = choice.key,
                    label = choice.name,
                    selected = choice.key == selected
                )
            },
            onSelect = { key ->
                PiperFontPreferences.select(activeContext, key)
                requireActivity().recreate()
            },
            onRemove = {},
            onAdd = {}
        )
    }



    override fun onResume() {

        super.onResume()

        updateAdminSwitchState()

        updateFingerprintSwitchState()

        checkPasswordStatusFromFirebase()

    }



    // ==========================================
    // CÁC HÀM XỬ LÝ HÌNH NỀN (MỚI)
    // ==========================================
    private fun updateBackgroundStatusText() {
        val prefs = AccountDataScope.preferences(requireContext(), "PiperPrefs")
        val hasCustomBg = prefs.getBoolean("has_custom_bg", false)
        tvCurrentBackground.text = if (hasCustomBg) "Tùy chỉnh" else "Mặc định"
    }

    private fun saveImageToInternalStorage(uri: Uri): Boolean {
        return try {
            val inputStream = requireContext().contentResolver.openInputStream(uri)
            // Tạo một file tên là custom_bg.jpg nằm sâu trong app
            val file = AccountDataScope.file(requireContext(), "appearance", "custom_bg.jpg")
            val outputStream = java.io.FileOutputStream(file)

            // Copy dữ liệu ảnh sang file
            inputStream?.copyTo(outputStream)
            inputStream?.close()
            outputStream.close()

            // Dùng commit() thay vì apply() để bắt máy tính phải lưu xong ngay lập tức
            val prefs = AccountDataScope.preferences(requireContext(), "PiperPrefs")
            prefs.edit().putBoolean("has_custom_bg", true).commit()

            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    // Cập nhật hàm Reset
    private fun resetBackgroundAndRestart() {
        val prefs = AccountDataScope.preferences(requireContext(), "PiperPrefs")
        if (prefs.getBoolean("has_custom_bg", false)) {
            // Xóa file ảnh tùy chỉnh đi
            val file = AccountDataScope.file(requireContext(), "appearance", "custom_bg.jpg")
            if (file.exists()) file.delete()

            prefs.edit().putBoolean("has_custom_bg", false).commit()
            showRestartDialog()
        } else {
            Toast.makeText(context, "Đã là hình nền mặc định", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showRestartDialog() {
        PiperDialog.showConfirm(
            context = requireContext(),
            title = "Yêu cầu khởi động lại",
            message = "Cần khởi động lại ứng dụng để áp dụng hình nền mới.",
            positiveLabel = "Khởi động lại ngay",
            negativeLabel = "Để sau",
            onConfirm = ::restartApp
        )
    }

    private fun restartApp() {
        // Tắt app hiện tại và mở lại
        val intent = Intent(requireContext(), WelcomeActivity::class.java) // Hoặc SplashScreenActivity
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        startActivity(intent)
        Runtime.getRuntime().exit(0)
    }

// --- LOGIC KIỂM TRA FIREBASE & TRẠNG THÁI ---

    private fun checkPasswordStatusFromFirebase() {
        if (!NetworkAccess.isOnline(requireContext())) {
            val lockPrefs = AccountDataScope.preferences(requireContext(), LockScreenActivity.PREFS_NAME)
            val hasPassword =
                lockPrefs.getString(LockScreenActivity.KEY_CACHED_PASS, null) != null
            switchPassword.isChecked = hasPassword
            tvChangeLockStatus.text = getString(R.string.settings_lock_offline)
            return
        }

        val myRef = database.getReference("users/$userId/security/password")

        myRef.addListenerForSingleValueEvent(object : ValueEventListener {

            override fun onDataChange(snapshot: DataSnapshot) {

                val hasPassword = snapshot.exists() && (snapshot.value as String).isNotEmpty()

                switchPassword.isChecked = hasPassword

                tvChangeLockStatus.text = if(hasPassword) "Thay đổi / Tắt mã khóa" else "Thiết lập mã khóa mới"

            }

            override fun onCancelled(error: DatabaseError) { }

        })

    }

    private fun checkSecurityConstraintForFingerprint() {


        val myRef = database.getReference("users/$userId/security/password")

        myRef.addListenerForSingleValueEvent(object : ValueEventListener {

            override fun onDataChange(snapshot: DataSnapshot) {

                val hasPassword = snapshot.exists() && (snapshot.value as String).isNotEmpty()



                if (hasPassword) {

                    biometricPrompt.authenticate(promptInfo)

                } else {

                    Toast.makeText(requireContext(), "Không thể tắt! Phải bật ít nhất 1 phương thức bảo mật.", Toast.LENGTH_LONG).show()
                }

            }

            override fun onCancelled(error: DatabaseError) {

// switchFingerprint.isChecked = true

            }

        })

    }

    private fun showLockTypeSelectionDialog() {
        if (!NetworkAccess.isOnline(requireContext())) {
            NetworkAccess.showOffline(settingsRoot)
            return
        }

        val choices = listOf(
            "none" to "Tắt mã khóa",
            "pin_4" to "Mã PIN 4 số",
            "pin_6" to "Mã PIN 6 số",
            "custom" to "Mật khẩu tùy chỉnh (Chữ & Số)"
        )
        PiperActionSheet.show(
            requireContext(),
            "Chọn loại khóa bảo mật",
            choices.map { (key, label) ->
                PiperSheetAction(label = label, icon = R.drawable.lock, onClick = {
                    val intent = Intent(requireContext(), LockScreenActivity::class.java)
                    intent.putExtra("LOCK_TYPE_TO_CREATE", key)
                    lockScreenLauncher.launch(intent)
                })
            }
        )

    }




    private fun setupDeviceAdmin() {

        devicePolicyManager = requireActivity().getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

        componentName = ComponentName(requireActivity(), MyDeviceAdminReceiver::class.java)



        layoutAdmin.setOnClickListener {


            if (switchAdmin.isChecked) {

                deactivateDeviceAdmin()

            } else {

                activateDeviceAdmin()

            }

        }

    }



    private fun updateAdminSwitchState() {

        switchAdmin.isChecked = devicePolicyManager.isAdminActive(componentName)

    }



    private fun activateDeviceAdmin() {

        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)

        intent.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, componentName)

        intent.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Kích hoạt quyền để bảo vệ thiết bị.")

        adminResultLauncher.launch(intent)

    }



    private fun deactivateDeviceAdmin() {

        devicePolicyManager.removeActiveAdmin(componentName)

        updateAdminSwitchState()

    }



// --- BIOMETRIC (VÂN TAY) ---

    private fun setupBiometric() {

        executor = ContextCompat.getMainExecutor(requireContext())

        biometricPrompt = BiometricPrompt(this, executor, object : BiometricPrompt.AuthenticationCallback() {

            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {

                super.onAuthenticationSucceeded(result)

                toggleFingerprintSetting()

            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {

                super.onAuthenticationError(errorCode, errString)

                if (errorCode != BiometricPrompt.ERROR_USER_CANCELED && errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON) {

                    Toast.makeText(context, "Lỗi: $errString", Toast.LENGTH_SHORT).show()

                }

                updateFingerprintSwitchState() // Revert UI nếu lỗi

            }

            override fun onAuthenticationFailed() {

                super.onAuthenticationFailed()

                Toast.makeText(context, "Vân tay không đúng.", Toast.LENGTH_SHORT).show()

            }

        })



        promptInfo = BiometricPrompt.PromptInfo.Builder()

            .setTitle("Xác thực vân tay")

            .setSubtitle("Quét vân tay để thay đổi cài đặt")

            .setNegativeButtonText("Hủy")

            .build()

    }



    private fun updateFingerprintSwitchState() {

        val prefs = AccountDataScope.preferences(requireContext(), "PiperPrefs")

        switchFingerprint.isChecked = prefs.getBoolean("fingerprint_enabled", false)

    }



    private fun toggleFingerprintSetting() {

        val prefs = AccountDataScope.preferences(requireContext(), "PiperPrefs")

        val isCurrentlyEnabled = prefs.getBoolean("fingerprint_enabled", false)

        val newSetting = !isCurrentlyEnabled



// Không cần check constraint ở đây nữa vì đã check ở đầu vào (layoutFingerprint.setOnClickListener)



        prefs.edit().putBoolean("fingerprint_enabled", newSetting).apply()

        updateFingerprintSwitchState() // Cập nhật lại UI Switch sau khi lưu xong

        Toast.makeText(context, if (newSetting) "Đã bật vân tay" else "Đã tắt vân tay", Toast.LENGTH_SHORT).show()

    }

}
