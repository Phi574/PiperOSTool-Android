package com.piperostool

import android.app.Activity
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.util.TypedValue
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import com.google.android.material.card.MaterialCardView
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputLayout
import java.util.ArrayDeque

enum class PiperColorMode(val key: String) {
    SYSTEM("system"), LIGHT("light"), DARK("dark")
}

object PiperUiPreferences {
    private const val PREFS = "PiperPrefs"
    private const val KEY_COLOR_MODE = "ui_color_mode"
    private const val KEY_LANGUAGE = "app_language"
    private const val KEY_ACCENT = "ui_accent_color"

    data class AccentOption(val key: String, val labelRes: Int, val color: Int)

    fun accentOptions(): List<AccentOption> = listOf(
        AccentOption("blue", R.string.settings_accent_blue, Color.rgb(49, 91, 232)),
        AccentOption("red", R.string.settings_accent_red, Color.rgb(222, 77, 77)),
        AccentOption("orange", R.string.settings_accent_orange, Color.rgb(239, 131, 41)),
        AccentOption("pink", R.string.settings_accent_pink, Color.rgb(213, 76, 151)),
        AccentOption("green", R.string.settings_accent_green, Color.rgb(87, 190, 104)),
        AccentOption("teal", R.string.settings_accent_teal, Color.rgb(78, 174, 160)),
        AccentOption("purple", R.string.settings_accent_purple, Color.rgb(128, 87, 232))
    )

    fun accentKey(context: Context): String =
        prefs(context).getString(KEY_ACCENT, "blue")
            ?.takeIf { key -> accentOptions().any { it.key == key } } ?: "blue"

    fun accentColor(context: Context): Int =
        accentOptions().first { it.key == accentKey(context) }.color

    fun setAccentColor(context: Context, key: String) {
        if (accentOptions().any { it.key == key }) {
            prefs(context).edit().putString(KEY_ACCENT, key).apply()
        }
    }

    fun initialize(context: Context) {
        // Remove the obsolete style selection from existing installations.
        prefs(context).edit().remove("ui_style").apply()
        applyColorMode(context)
        applyLanguage(context)
    }

    fun colorMode(context: Context): PiperColorMode =
        when (prefs(context).getString(KEY_COLOR_MODE, PiperColorMode.SYSTEM.key)) {
            PiperColorMode.LIGHT.key -> PiperColorMode.LIGHT
            PiperColorMode.DARK.key -> PiperColorMode.DARK
            else -> PiperColorMode.SYSTEM
        }

    fun selectedLanguage(context: Context): String =
        prefs(context).getString(KEY_LANGUAGE, "system")
            ?.takeIf { it == "vi" || it == "en" || it == "system" } ?: "system"

    /** Language used by app strings and the legacy text translator. */
    fun language(context: Context): String {
        val selected = selectedLanguage(context)
        if (selected == "vi" || selected == "en") return selected
        val deviceLanguage = context.resources.configuration.locales.get(0)?.language.orEmpty()
        return if (deviceLanguage.equals("en", ignoreCase = true)) "en" else "vi"
    }

    fun setColorMode(context: Context, value: PiperColorMode) {
        prefs(context).edit().putString(KEY_COLOR_MODE, value.key).apply()
    }

    fun isDark(context: Context, mode: PiperColorMode = colorMode(context)): Boolean = when (mode) {
        // Activity resources can contain AppCompat's last applied override. Read the
        // device configuration directly so SYSTEM always follows the OS appearance.
        PiperColorMode.SYSTEM -> Resources.getSystem().configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        PiperColorMode.LIGHT -> false
        PiperColorMode.DARK -> true
    }

    fun setLanguage(context: Context, language: String) {
        val safeLanguage = when (language) {
            "vi", "en" -> language
            else -> "system"
        }
        prefs(context).edit().putString(KEY_LANGUAGE, safeLanguage).apply()
        applyLanguage(context)
    }

    private fun applyLanguage(context: Context) {
        val selected = selectedLanguage(context)
        AppCompatDelegate.setApplicationLocales(
            if (selected == "system") LocaleListCompat.getEmptyLocaleList()
            else LocaleListCompat.forLanguageTags(selected)
        )
    }

    private fun applyColorMode(context: Context) {
        AppCompatDelegate.setDefaultNightMode(
            when (colorMode(context)) {
                PiperColorMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                PiperColorMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                PiperColorMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
            }
        )
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
object PiperModernUi {
    private data class Palette(
        val background: Int,
        val surface: Int,
        val text: Int,
        val secondaryText: Int,
        val border: Int,
        val accent: Int,
        val onAccent: Int
    )

    private var accentPreview: Int? = null
    private var accentAnimator: ValueAnimator? = null
    private var themePreviewFraction: Float? = null
    private var themeAnimator: ValueAnimator? = null

    fun isDark(context: Context): Boolean = themeFraction(context) >= 0.5f

    /** Progress from light (0) to dark (1), including an in-flight theme transition. */
    fun themeProgress(context: Context): Float = themeFraction(context).coerceIn(0f, 1f)

    fun animateColorMode(activity: Activity, mode: PiperColorMode, onFrame: () -> Unit) {
        val from = themePreviewFraction ?: if (PiperUiPreferences.isDark(activity)) 1f else 0f
        val target = if (PiperUiPreferences.isDark(activity, mode)) 1f else 0f
        themeAnimator?.let { previous ->
            themeAnimator = null
            previous.cancel()
        }
        PiperUiPreferences.setColorMode(activity, mode)
        if (from == target) {
            themePreviewFraction = null
            refresh(activity)
            onFrame()
            return
        }
        val animator = ValueAnimator.ofFloat(from, target).apply {
            duration = 420L
            addUpdateListener { running ->
                themePreviewFraction = running.animatedValue as Float
                if (!activity.isFinishing && !activity.isDestroyed) {
                    refresh(activity)
                    onFrame()
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (themeAnimator !== animation) return
                    themePreviewFraction = null
                    themeAnimator = null
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        refresh(activity)
                        onFrame()
                    }
                }
            })
        }
        themeAnimator = animator
        animator.start()
    }

    fun animateAccentTo(
        activity: Activity,
        key: String,
        targetColor: Int,
        onFrame: (Int) -> Unit
    ) {
        val fromColor = accentPreview ?: PiperUiPreferences.accentColor(activity)
        accentAnimator?.let { previous ->
            accentAnimator = null
            previous.cancel()
        }
        val animator = ValueAnimator.ofArgb(fromColor, targetColor).apply {
            duration = 300L
            addUpdateListener { running ->
                accentPreview = running.animatedValue as Int
                if (!activity.isFinishing && !activity.isDestroyed) {
                    refresh(activity)
                    onFrame(accentPreview ?: targetColor)
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (accentAnimator !== animation) return
                    PiperUiPreferences.setAccentColor(activity, key)
                    accentPreview = null
                    accentAnimator = null
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        refresh(activity)
                        onFrame(targetColor)
                    }
                }
            })
        }
        accentAnimator = animator
        animator.start()
    }

    fun watch(activity: Activity) {
        val root = activity.window.decorView
        if (root.getTag(R.id.piper_modern_ui_watcher) != true) {
            root.setTag(R.id.piper_modern_ui_watcher, true)
            root.viewTreeObserver.addOnGlobalLayoutListener {
                // Decor views can survive AppCompat's night-mode recreation. Read the
                // mode from each current child instead of the Activity captured here.
                installAuroraBackground(activity)
                applyTree(root, { view -> palette(view.context) })
            }
        }
        refresh(activity)
    }

    fun setAuroraVisible(activity: Activity, visible: Boolean) {
        val decor = activity.window.decorView as? ViewGroup ?: return
        val background = decor.findViewWithTag<InfoAuroraBackgroundView>(AURORA_TAG)
            ?: run {
                installAuroraBackground(activity)
                decor.findViewWithTag<InfoAuroraBackgroundView>(AURORA_TAG)
            }
            ?: return
        background.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    }

    fun setAuroraAnimationActive(activity: Activity, active: Boolean) {
        (activity.window.decorView as? ViewGroup)
            ?.findViewWithTag<InfoAuroraBackgroundView>(AURORA_TAG)
            ?.setAnimationActive(active)
    }

    fun refresh(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        val colors = palette(activity)
        val darkFraction = themeFraction(activity)
        applyWindow(activity.window, colors, darkFraction >= 0.5f)
        installAuroraBackground(activity)
        val root = activity.window.decorView
        applyTree(root, { view -> palette(view.context) })
        (activity as? HomeActivity)?.refreshThemeDependentChrome()
    }

    fun apply(root: View) {
        val colors = palette(root.context)
        root.backgroundTintList = null
        root.background = rounded(colors.surface, colors.border, 14f, root)
        applyTree(root, { view -> palette(view.context) })
    }

    /** Applies the same translucent glass surfaces used by the app's cards to dialogs. */
    fun applyDialog(root: View) {
        val colors = dialogPalette(root.context)
        root.backgroundTintList = null
        root.background = rounded(colors.surface, colors.border, 18f, root)
        // A dialog's outer panel is also parented by android.R.id.content. Do not
        // mistake that panel for an Activity page root and clear its surface.
        applyTree(root, { view -> dialogPalette(view.context) }, preserveRootSurface = true)
    }

    private fun applyWindow(window: Window, palette: Palette, dark: Boolean) {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }

    private fun applyTree(
        root: View,
        paletteFor: (View) -> Palette,
        preserveRootSurface: Boolean = false
    ) {
        val pending = ArrayDeque<View>()
        pending.add(root)
        while (pending.isNotEmpty()) {
            val view = pending.removeFirst()
            val palette = paletteFor(view)
            if (view.getTag(R.id.piper_modern_ui_applied) != palette.hashCode()) {
                applyView(view, palette, preserveRootSurface = preserveRootSurface && view === root)
                view.setTag(R.id.piper_modern_ui_applied, palette.hashCode())
            }
            if (view is ViewGroup && !preserveChildren(view)) {
                for (index in 0 until view.childCount) pending.addLast(view.getChildAt(index))
            }
        }
    }

    private fun applyView(view: View, palette: Palette, preserveRootSurface: Boolean = false) {
        if (view.getTag(R.id.piper_preserve_modern_colors) == true) return
        val name = resourceName(view)
        if (name == "bottomNavCard") return
        if (name == "infoDeveloperPill") {
            view.backgroundTintList = null
            view.background = rounded(palette.accent, palette.accent, 100f, view)
            view.elevation = 0f
            return
        }
        if (name == "ivInfoDeveloperIcon" && view is ImageView) {
            view.imageTintList = android.content.res.ColorStateList.valueOf(palette.onAccent)
            return
        }
        if (name == "tvInfoDeveloperName" && view is TextView) {
            view.setTextColor(palette.onAccent)
            return
        }
        if ((!preserveRootSurface && isActivityContentRoot(view)) ||
            isFragmentPageRoot(view) || isPageRoot(name)
        ) {
            view.setBackgroundColor(Color.TRANSPARENT)
            return
        }

        if (name in ACCENT_ICON_CONTAINERS) {
            view.backgroundTintList = null
            view.background = rounded(
                ColorUtils.blendARGB(palette.surface, palette.accent, 0.12f),
                ColorUtils.blendARGB(palette.border, palette.accent, 0.24f),
                16f,
                view
            )
            view.elevation = 0f
            return
        }

        if (name.endsWith("FeatureIcon", ignoreCase = true)) {
            view.backgroundTintList = null
            view.background = rounded(
                ColorUtils.blendARGB(palette.surface, palette.accent, 0.07f),
                ColorUtils.blendARGB(palette.border, palette.accent, 0.18f),
                14f,
                view
            )
            return
        }

        if ((name.endsWith("FeatureStatus", ignoreCase = true) || name in setOf(
                "qrPreviewBadgeBeta", "securityPasswordBetaBadge", "securityLinksBetaBadge"
            )) && view is ViewGroup) {
            view.background = rounded(
                ColorUtils.blendARGB(palette.surface, palette.accent, 0.12f),
                ColorUtils.blendARGB(palette.border, palette.accent, 0.2f),
                100f,
                view
            )
            return
        }

        if (isSettingsRow(name)) {
            val selectable = TypedValue()
            if (view.context.theme.resolveAttribute(
                    android.R.attr.selectableItemBackground,
                    selectable,
                    true
                ) && selectable.resourceId != 0
            ) {
                view.setBackgroundResource(selectable.resourceId)
            } else {
                view.setBackgroundColor(Color.TRANSPARENT)
            }
            return
        }

        if (isNavigationItem(name) || name == "fragment_container") return

        when (view) {
            is MaterialCardView -> {
                view.backgroundTintList = null
                view.setCardBackgroundColor(
                    if (name == "updateAction") palette.accent else palette.surface
                )
                val accentOutline = name in ACCENT_GLOW_BUTTONS
                view.strokeColor = if (accentOutline) {
                    ColorUtils.setAlphaComponent(palette.accent, 150)
                } else palette.border
                view.strokeWidth = if (accentOutline) {
                    (1.5f * view.resources.displayMetrics.density).toInt().coerceAtLeast(1)
                } else view.resources.displayMetrics.density.toInt().coerceAtLeast(1)
                view.radius = 18f * view.resources.displayMetrics.density
                view.cardElevation = if (accentOutline) 1.5f * view.resources.displayMetrics.density else 0f
                if (accentOutline) applyAccentShadow(view, palette)
            }
            is MaterialButton -> {
                view.isAllCaps = false
                view.insetTop = 0
                view.insetBottom = 0
                view.stateListAnimator = null
                view.elevation = 0f
                val primary = isPrimaryAction(name)
                if (view.isCheckable) {
                    val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                    view.setTextColor(android.content.res.ColorStateList(
                        states,
                        intArrayOf(palette.onAccent, palette.text)
                    ))
                    view.backgroundTintList = android.content.res.ColorStateList(
                        states,
                        intArrayOf(palette.accent, palette.surface)
                    )
                    view.strokeColor = android.content.res.ColorStateList(
                        states,
                        intArrayOf(palette.accent, palette.border)
                    )
                } else {
                    view.setTextColor(if (primary) palette.onAccent else palette.text)
                    view.backgroundTintList = android.content.res.ColorStateList.valueOf(
                        if (primary) palette.accent else palette.surface
                    )
                    view.strokeColor = android.content.res.ColorStateList.valueOf(
                        if (primary) palette.accent else palette.border
                    )
                }
                val accentOutline = name in ACCENT_GLOW_BUTTONS
                view.strokeWidth = if (accentOutline) {
                    (1.5f * view.resources.displayMetrics.density).toInt().coerceAtLeast(1)
                } else view.resources.displayMetrics.density.toInt().coerceAtLeast(1)
                view.cornerRadius = (14f * view.resources.displayMetrics.density).toInt()
                view.iconTint = if (view.tag == "original_color_icon") null else
                    android.content.res.ColorStateList.valueOf(if (primary) palette.onAccent else palette.secondaryText)
                if (accentOutline) {
                    view.strokeColor = android.content.res.ColorStateList.valueOf(
                        ColorUtils.setAlphaComponent(palette.accent, 150)
                    )
                    view.elevation = 1.5f * view.resources.displayMetrics.density
                    applyAccentShadow(view, palette)
                }
            }
            is TextInputLayout -> {
                view.boxBackgroundColor = palette.surface
                view.boxStrokeColor = palette.border
                view.defaultHintTextColor = android.content.res.ColorStateList.valueOf(palette.secondaryText)
                view.setBoxCornerRadii(14f, 14f, 14f, 14f)
            }
            is CompoundButton -> {
                view.setTextColor(palette.text)
            }
            is EditText -> {
                view.backgroundTintList = null
                view.setTextColor(palette.text)
                view.setHintTextColor(palette.secondaryText)
                view.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(
                    palette.secondaryText
                )
                val parentName = (view.parent as? View)?.let(::resourceName).orEmpty()
                view.background = if (
                    view.parent is TextInputLayout || parentName in setOf(
                        "browserSearchBox", "browserAddressRow", "mediaSearchBar"
                    )
                ) {
                    null
                } else {
                    rounded(palette.surface, palette.border, 14f, view)
                }
            }
            is android.widget.ProgressBar -> {
                val tint = android.content.res.ColorStateList.valueOf(palette.accent)
                view.progressTintList = tint
                view.indeterminateTintList = tint
                if (view is android.widget.AbsSeekBar) view.thumbTintList = tint
            }
            is Button -> {
                view.backgroundTintList = null
                view.isAllCaps = false
                view.setTextColor(if (isPrimaryAction(name)) palette.onAccent else palette.text)
                view.background = rounded(
                    if (isPrimaryAction(name)) palette.accent else palette.surface,
                    if (isPrimaryAction(name)) palette.accent else palette.border,
                    14f,
                    view
                )
            }
            is TextView -> {
                // The Remote status banner sits on its own light/dark surface and
                // must retain primary-contrast text instead of being demoted to
                // the low-contrast secondary text color by its 13sp size.
                if (name == "tvRemoteStatus") {
                    view.setTextColor(palette.text)
                    view.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(palette.text)
                    return
                }
                if (name == "tvAppBadge") {
                    val running = view.text?.toString() == "ĐANG CHẠY"
                    val accentFill = ColorUtils.setAlphaComponent(
                        palette.accent,
                        if (PiperModernUi.isDark(view.context)) 48 else 28
                    )
                    val accentStroke = ColorUtils.setAlphaComponent(
                        palette.accent,
                        if (PiperModernUi.isDark(view.context)) 132 else 96
                    )
                    view.backgroundTintList = null
                    view.background = rounded(accentFill, accentStroke, 100f, view)
                    view.setTextColor(
                        if (running) palette.accent else palette.secondaryText
                    )
                    return
                }
                val parentName = (view.parent as? View)?.let(::resourceName).orEmpty()
                if (parentName.endsWith("FeatureStatus", ignoreCase = true) || parentName in setOf(
                        "qrPreviewBadgeBeta", "securityPasswordBetaBadge", "securityLinksBetaBadge"
                    )) {
                    view.setTextColor(palette.accent)
                } else {
                    modernizeText(view, palette)
                }
                if (
                    view.isClickable &&
                    view.background != null && !isNavigationItem(name)
                ) {
                    view.backgroundTintList = null
                    view.background = rounded(palette.surface, palette.border, 14f, view)
                }
            }
            is ImageButton -> {
                if (name !in setOf("btnHomeWindow", "mediaPlayPause")) {
                    view.setBackgroundColor(Color.TRANSPARENT)
                }
                if (name == "mediaPlayPause") {
                    view.background = rounded(palette.accent, palette.accent, 100f, view)
                }
                if (name == "btnHomeWindow") {
                    view.backgroundTintList = null
                    val inset = (4f * view.resources.displayMetrics.density).toInt()
                    view.background = android.graphics.drawable.InsetDrawable(rounded(
                        ColorUtils.blendARGB(palette.surface, palette.accent, 0.12f),
                        ColorUtils.blendARGB(palette.border, palette.accent, 0.35f), 100f, view
                    ), inset)
                    val padding = (15f * view.resources.displayMetrics.density).toInt()
                    view.setPadding(padding, padding, padding, padding)
                    view.imageTintList = android.content.res.ColorStateList.valueOf(palette.accent)
                    return
                }
                view.imageTintList = when (name) {
                    "btnExitBrowser" -> null
                    "mediaPlayPause" -> android.content.res.ColorStateList.valueOf(palette.onAccent)
                    "fileCopySelected", "fileMoveSelected", "fileCompressSelected", "fileBackupSelected" ->
                        android.content.res.ColorStateList.valueOf(palette.accent)
                    "fileDeleteSelected" ->
                        android.content.res.ColorStateList.valueOf(Color.rgb(220, 78, 85))
                    else -> android.content.res.ColorStateList.valueOf(palette.secondaryText)
                }
            }
            is ImageView -> {
                val parentName = (view.parent as? View)?.let(::resourceName).orEmpty()
                val configuredRemoteAccent = runCatching {
                    view.context.getColor(R.color.remote_accent)
                }.getOrNull()
                if (configuredRemoteAccent != null &&
                    view.imageTintList?.defaultColor == configuredRemoteAccent
                ) {
                    view.imageTintList = android.content.res.ColorStateList.valueOf(palette.accent)
                    return
                }
                if (name in setOf("mediaArtwork", "browserStartLogo")) {
                    view.imageTintList = null
                    return
                }
                when {
                    name in ACCENT_ROW_ICONS ->
                        view.imageTintList = android.content.res.ColorStateList.valueOf(palette.accent)
                    name == "updateRefreshIcon" ->
                        view.imageTintList = android.content.res.ColorStateList.valueOf(palette.secondaryText)
                    name == "betaTitleIcon" || parentName.endsWith("FeatureStatus", ignoreCase = true) ||
                        parentName in setOf("qrPreviewBadgeBeta", "securityPasswordBetaBadge", "securityLinksBetaBadge") ->
                        view.imageTintList = android.content.res.ColorStateList.valueOf(palette.accent)
                    name == "piperosQrIcon" ->
                        view.imageTintList = android.content.res.ColorStateList.valueOf(palette.secondaryText)
                    parentName in setOf("btnOpenApkEditor", "btnRefreshApps", "btnSortApps") ->
                        view.imageTintList = android.content.res.ColorStateList.valueOf(palette.secondaryText)
                    parentName in setOf(
                        "fakeMapFeatureIcon",
                        "fileManagerFeatureIcon"
                    ) ->
                        view.imageTintList = android.content.res.ColorStateList.valueOf(palette.accent)
                    (name.startsWith("icon", true) || name.endsWith("Arrow", true) || name == "piperosQrIcon") &&
                        !name.contains("Artwork", true) ->
                        view.imageTintList = android.content.res.ColorStateList.valueOf(palette.secondaryText)
                }
            }
            is ViewGroup -> {
                if (
                    view.background != null && view.parent != null && !isSpecialSurface(name)
                ) {
                    view.backgroundTintList = null
                    view.background = rounded(palette.surface, palette.border, 14f, view)
                    view.elevation = 0f
                }
            }
            else -> {
                val maxDividerHeight = (2f * view.resources.displayMetrics.density).toInt()
                if (view.layoutParams?.height in 1..maxDividerHeight) {
                    view.setBackgroundColor(palette.border)
                }
            }
        }
    }

    private fun modernizeText(view: TextView, palette: Palette) {
        if (resourceName(view) == "updateActionText") {
            view.setTextColor(palette.onAccent)
            return
        }
        val current = view.currentTextColor
        val configuredRemoteAccent = runCatching {
            view.context.getColor(R.color.remote_accent)
        }.getOrNull()
        if (configuredRemoteAccent != null && current == configuredRemoteAccent) {
            view.setTextColor(palette.accent)
            return
        }
        val alpha = Color.alpha(current)
        if (alpha < 90) return
        val isHeading = view.textSize / view.resources.displayMetrics.scaledDensity >= 16f ||
            view.typeface?.style == Typeface.BOLD
        view.setTextColor(if (isHeading) palette.text else palette.secondaryText)
        view.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(palette.secondaryText)
    }

    private fun applyAccentShadow(view: View, palette: Palette) {
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            view.outlineAmbientShadowColor = ColorUtils.setAlphaComponent(palette.accent, 36)
            view.outlineSpotShadowColor = ColorUtils.setAlphaComponent(palette.accent, 62)
        }
    }

    private fun preserveChildren(view: View): Boolean {
        val name = resourceName(view)
        val className = view.javaClass.name
        return name == "twoFactorList" || className.contains("WebView") || className.contains("PlayerView") ||
            className.contains("osmdroid.views.MapView")
    }

    private fun isSpecialSurface(name: String): Boolean =
        name.contains("disc", true) || name.contains("video", true) ||
            name.contains("player", true) ||
            name.contains("progress", true)

    private val ACCENT_ICON_CONTAINERS = setOf(
        "homeWindowProfileIconContainer",
        "homeWindowSecurityIconContainer",
        "homeWindowSupportIconContainer",
        "homeWindowWhatsNewIconContainer",
        "securityActionIconContainer",
        "sessionDeviceIconContainer",
        "infoSectionIconContainer",
        "twoFactorIntroIconContainer",
        "homeScreenIconContainer",
        "mediaTitleIconContainer",
        "remoteAppleIconContainer",
        "remoteShareLanIconContainer",
        "remoteShareQrIconContainer",
        "remoteShareCodeIconContainer",
        "remoteShareUsbIconContainer"
    )

    private val ACCENT_ROW_ICONS = setOf(
        "infoRowIcon",
        "iconHomeWindowProfile",
        "iconHomeWindowSecurity",
        "iconHomeWindowSupport",
        "iconHomeWindowWhatsNew",
        "securityActionIcon",
        "ivTwoFactorIntroIcon",
        "homeScreenIcon",
        "remoteShareLanIcon",
        "remoteShareQrIcon",
        "remoteShareCodeIcon",
        "remoteShareUsbIcon"
    )

    private val ACCENT_GLOW_BUTTONS = setOf(
        "btnRefreshInfoHealth",
        "btnCopyAllInfo",
        "btnOpenApkEditor",
        "btnSortApps",
        "btnHomeWindowLogout"
    )

    private fun isPageRoot(name: String): Boolean = name in setOf(
        "homeRoot", "fragmentHomeRoot", "infoRoot", "updateRoot", "lockRoot", "permissionRoot",
        "browserRoot", "mediaRoot", "mediaGalleryRoot", "fileManagerRoot", "filePreviewRoot",
        "fakeMapRoot", "apkEditorRoot", "textEditorRoot", "piperQrRoot",
        "accountProfileRoot", "deviceSessionsRoot", "twoFactorRoot", "startupRoot",
        "passwordSecurityRoot", "advancedAccessRoot", "piperAdbRoot", "appleMirrorRoot", "remoteRoot", "betaRoot"
    )

    private fun isActivityContentRoot(view: View): Boolean =
        (view.parent as? View)?.id == android.R.id.content

    private fun isFragmentPageRoot(view: View): Boolean {
        val parent = view.parent as? View ?: return false
        return resourceName(parent) == "fragment_container"
    }

    private fun isSettingsRow(name: String): Boolean = name in setOf(
        "layoutDeviceAdmin", "layoutFingerprint", "layoutPasswordToggle", "btnChangeLock",
        "btnPermissions", "layoutLanguage", "layoutFont", "homeWindowProfile", "homeWindowSecurity",
        "homeWindowSupport"
    )

    private fun installAuroraBackground(activity: Activity) {
        val content = activity.findViewById<FrameLayout>(android.R.id.content) ?: return
        val decor = activity.window.decorView as? ViewGroup ?: return
        activity.window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        content.setBackgroundColor(Color.TRANSPARENT)
        decor.setBackgroundColor(Color.TRANSPARENT)
        if (decor.findViewWithTag<InfoAuroraBackgroundView>(AURORA_TAG) != null) return
        val aurora = InfoAuroraBackgroundView(activity).apply {
            tag = AURORA_TAG
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        // The animated aurora is the visible surface. Keep the DecorView itself
        // transparent so its static window fallback cannot mute the aurora colors.
        decor.addView(
            aurora,
            0,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
    }

    fun textColor(context: Context): Int = palette(context).text
    fun secondaryTextColor(context: Context): Int = palette(context).secondaryText
    fun accentColor(context: Context): Int = palette(context).accent
    fun onAccentColor(context: Context): Int = palette(context).onAccent
    fun surfaceColor(context: Context): Int = palette(context).surface
    fun dialogSurfaceColor(context: Context): Int = dialogPalette(context).surface
    fun borderColor(context: Context): Int = palette(context).border

    private fun isPrimaryAction(name: String): Boolean =
        name.contains("start", true) || name.contains("login", true) ||
            name.contains("signup", true) || name.contains("send", true) ||
            name.contains("run", true) || name.contains("install", true) ||
            name == "twoFactorAdd"

    private fun isNavigationItem(name: String): Boolean = name in setOf(
        "navHome", "navBeta", "navApps", "navSettings", "navDevices", "betaTabBar", "betaTabApps", "betaTabGames",
        "betaTabUtility", "homeTabBar", "homeTabApps", "homeTabGames", "homeTabUtility",
        "iconHome", "iconNews", "iconApps", "iconSettings", "iconDevices",
        "txtHome", "txtNews", "txtApps", "txtSettings", "txtDevices"
    )

    private fun rounded(fill: Int, stroke: Int, radiusDp: Float, view: View) =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            cornerRadius = radiusDp * view.resources.displayMetrics.density
            setStroke((view.resources.displayMetrics.density).toInt().coerceAtLeast(1), stroke)
        }

    private fun resourceName(view: View): String = runCatching {
        if (view.id == View.NO_ID) "" else view.resources.getResourceEntryName(view.id)
    }.getOrDefault("")

    private fun palette(context: Context): Palette {
        val fraction = themeFraction(context)
        val glassSurface = ColorUtils.blendARGB(
            Color.WHITE,
            Color.rgb(22, 29, 45),
            fraction
        )
        // Keep light cards readable while substantially reducing dark card opacity
        // so the animated aurora remains visible through the app surfaces.
        val glassAlpha = (185f - 80f * fraction).toInt().coerceIn(105, 185)
        val base = Palette(
            background = ColorUtils.blendARGB(lightPalette.background, darkPalette.background, fraction),
            surface = ColorUtils.setAlphaComponent(glassSurface, glassAlpha),
            text = ColorUtils.blendARGB(lightPalette.text, darkPalette.text, fraction),
            secondaryText = ColorUtils.blendARGB(lightPalette.secondaryText, darkPalette.secondaryText, fraction),
            border = ColorUtils.blendARGB(lightPalette.border, darkPalette.border, fraction),
            accent = ColorUtils.blendARGB(lightPalette.accent, darkPalette.accent, fraction),
            onAccent = ColorUtils.blendARGB(lightPalette.onAccent, darkPalette.onAccent, fraction)
        )
        val accent = accentPreview ?: PiperUiPreferences.accentColor(context)
        val onAccent = if (ColorUtils.calculateContrast(Color.WHITE, accent) >=
            ColorUtils.calculateContrast(Color.BLACK, accent)) Color.WHITE else Color.BLACK
        return base.copy(accent = accent, onAccent = onAccent)
    }

    private fun themeFraction(context: Context): Float =
        themePreviewFraction ?: if (PiperUiPreferences.isDark(context)) 1f else 0f

    private fun dialogPalette(context: Context): Palette = palette(context)

    private val lightPalette = Palette(
        background = Color.rgb(249, 251, 252),
        surface = Color.rgb(255, 255, 255),
        text = Color.rgb(26, 39, 49),
        secondaryText = Color.rgb(100, 117, 129),
        border = Color.rgb(221, 229, 234),
        accent = Color.rgb(21, 106, 154),
        onAccent = Color.WHITE
    )

    private val darkPalette = Palette(
        background = Color.rgb(7, 25, 41),
        surface = Color.rgb(18, 44, 67),
        text = Color.rgb(239, 248, 255),
        secondaryText = Color.rgb(174, 201, 218),
        border = Color.rgb(47, 82, 109),
        accent = Color.rgb(141, 215, 255),
        onAccent = Color.rgb(7, 31, 48)
    )

    private const val AURORA_TAG = "piperos_aurora_background"
}
