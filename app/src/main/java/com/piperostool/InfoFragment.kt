package com.piperostool

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class InfoFragment : Fragment() {
    private data class ContactOption(val label: String, val value: String, val actionUri: String)

    private data class InfoRow(
        val label: String,
        val value: String,
        val actionUri: String? = null,
        val icon: Int? = null,
        val additionalCount: Int = 0,
        val choices: List<ContactOption> = emptyList(),
        val choiceTitle: String? = null,
        val preserveIconColors: Boolean = false
    )

    private data class InfoSection(
        val title: String,
        val summary: String,
        val icon: Int,
        val color: Int,
        val rows: List<InfoRow>
    )

    private var latestHealthItems: List<InfoHealthItem> = emptyList()
    private var healthCheckRunning = false
    private var originalPreferredRefreshRate: Float? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_info, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val context = requireContext()
        val sections = createSections(context)
        view.findViewById<TextView>(R.id.tvInfoHeroVersion).text = AppVersion.name(context)

        view.findViewById<LinearLayout>(R.id.infoAccountActions).apply {
            visibility = View.GONE
            (parent as? ViewGroup)?.let { container ->
                val index = container.indexOfChild(this)
                if (index > 0) container.getChildAt(index - 1).visibility = View.GONE
            }
        }

        val sectionContainer = view.findViewById<LinearLayout>(R.id.infoSections)
        sections.forEach { section -> addSection(sectionContainer, section) }
        val copyButton = layoutInflater.inflate(R.layout.item_info_copy_button, sectionContainer, false)
        sectionContainer.addView(copyButton)
        copyButton.setOnClickListener {
            copyBasicInformation(sections)
        }
        view.findViewById<MaterialButton>(R.id.btnRefreshInfoHealth).setOnClickListener {
            refreshHealth(view, force = true)
        }

        PiperModernUi.apply(view)
        view.findViewById<TextView>(R.id.tvInfoHeroTitle).apply {
            setTag(R.id.piper_auto_font_ignore, true)
            typeface = Typeface.create(
                context.resources.getFont(R.font.macintosh_skeletal_filled),
                Typeface.BOLD
            )
            textSize = 50f
        }
        bindHeroCollapseBehavior(view)
        applySectionAccentBars(view)
        showHealthItems(view, listOf(
            InfoHealthItem("internet", getString(R.string.info_health_internet_title), getString(R.string.info_health_check_prompt), InfoHealthState.CHECKING),
            InfoHealthItem("github", getString(R.string.info_health_github_title), getString(R.string.info_health_not_checked), InfoHealthState.WAITING),
            InfoHealthItem("firebase", getString(R.string.info_health_firebase_title), getString(R.string.info_health_not_checked), InfoHealthState.WAITING),
            InfoHealthItem("google_play", getString(R.string.info_health_google_play_title), getString(R.string.info_health_not_checked), InfoHealthState.WAITING),
            InfoHealthItem("app_integrity", getString(R.string.info_health_integrity_title), getString(R.string.info_health_not_checked), InfoHealthState.WAITING)
        ), R.id.infoHealthRows)
        showHealthItems(view, listOf(
            InfoHealthItem("piper_sdk", getString(R.string.info_health_piper_sdk_title), getString(R.string.info_health_not_checked), InfoHealthState.WAITING),
            InfoHealthItem("piper_services", getString(R.string.info_health_piper_services_title), getString(R.string.info_health_not_checked), InfoHealthState.WAITING)
        ), R.id.infoPiperServicesRows)
        refreshHealth(view)
    }

    private fun bindHeroCollapseBehavior(root: View) {
        val scroll = root.findViewById<androidx.core.widget.NestedScrollView>(R.id.infoScroll)
        val hero = root.findViewById<View>(R.id.infoHeroHeader)
        val title = root.findViewById<TextView>(R.id.tvInfoHeroTitle)
        val healthCard = root.findViewById<View>(R.id.infoHealthCard)

        val updateProgress = {
            if (hero.height > 0 && title.height > 0 && healthCard.height > 0) {
                val titleTop = hero.top - scroll.top + title.top
                val titleBottom = hero.top - scroll.top + title.bottom
                val cardTop = healthCard.top - scroll.scrollY
                val fadeStart = titleBottom + dp(56)
                val fadeEnd = titleTop + dp(4)
                val distance = (fadeStart - fadeEnd).coerceAtLeast(1)
                val raw = ((fadeStart - cardTop).toFloat() / distance).coerceIn(0f, 1f)
                val progress = raw * raw * (3f - 2f * raw)

                hero.alpha = 1f - progress
                (activity as? HomeActivity)?.setInfoHeaderCollapseProgress(progress)
            }
        }

        scroll.setOnScrollChangeListener { _, _, _, _, _ -> updateProgress() }
        val layoutListener = object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                if (hero.height > 0 && title.height > 0 && healthCard.height > 0) {
                    scroll.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    updateProgress()
                }
            }
        }
        scroll.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
        root.post { updateProgress() }
    }

    private fun applySectionAccentBars(root: View) {
        val accent = PiperModernUi.accentColor(root.context)
        val density = root.resources.displayMetrics.density
        listOf(R.id.infoHealthAccentBar, R.id.infoPiperServicesAccentBar, R.id.infoPiperAccentBar).forEach { id ->
            root.findViewById<View>(id)?.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(accent)
                cornerRadius = 2f * density
            }
        }
    }

    private fun addAction(
        container: LinearLayout,
        icon: Int,
        title: String,
        summary: String,
        action: () -> Unit
    ) {
        val item = layoutInflater.inflate(R.layout.item_info_action, container, false)
        item.findViewById<ImageView>(R.id.ivInfoActionIcon).apply {
            setImageResource(icon)
            setColorFilter(PiperModernUi.accentColor(requireContext()))
        }
        item.findViewById<TextView>(R.id.tvInfoActionTitle).text = title
        item.findViewById<TextView>(R.id.tvInfoActionSummary).text = summary
        item.setOnClickListener { action() }
        container.addView(item)
    }

    private fun addSection(container: LinearLayout, section: InfoSection) {
        val item = layoutInflater.inflate(R.layout.item_info_section, container, false)
        item.findViewById<TextView>(R.id.tvInfoSectionTitle).text = section.title
        item.findViewById<TextView>(R.id.tvInfoSectionSummary).text = section.summary
        item.findViewById<ImageView>(R.id.ivInfoSectionIcon).apply {
            setImageResource(section.icon)
            imageTintList = null
            setColorFilter(section.color)
        }
        val rows = item.findViewById<LinearLayout>(R.id.infoSectionRows)
        section.rows.forEachIndexed { index, row ->
            val rowView = layoutInflater.inflate(R.layout.item_device_info, rows, false)
            val iconContainer = rowView.findViewById<View>(R.id.infoRowFeatureIcon)
            val icon = rowView.findViewById<ImageView>(R.id.infoRowIcon)
            if (row.icon != null) {
                icon.setImageResource(row.icon)
                if (row.preserveIconColors) {
                    icon.setTag(R.id.piper_preserve_modern_colors, true)
                }
            } else {
                iconContainer.visibility = View.GONE
            }
            rowView.findViewById<TextView>(R.id.tvDeviceLabel).text = row.label
            rowView.findViewById<TextView>(R.id.tvDeviceValue).apply {
                text = buildRowValue(row)
                if (row.actionUri != null || row.choices.isNotEmpty()) {
                    setTextColor(PiperModernUi.accentColor(requireContext()))
                }
            }
            if (row.actionUri != null || row.choices.isNotEmpty()) {
                rowView.isClickable = true
                rowView.isFocusable = true
                rowView.contentDescription = buildString {
                    append("${row.label}: ${row.value}")
                    if (row.additionalCount > 0) append(", ${row.additionalCount} lựa chọn khác")
                }
                rowView.setOnClickListener {
                    if (row.choices.isNotEmpty()) showContactChoices(row)
                    else row.actionUri?.let(::openContactOrProject)
                }
            }
            rows.addView(rowView)
            if (index < section.rows.lastIndex) {
                rows.addView(View(requireContext()).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(1)
                    ).apply {
                        marginStart = dp(14)
                        marginEnd = dp(14)
                    }
                    setBackgroundColor(0x20000000)
                })
            }
        }
        val chevron = item.findViewById<ImageView>(R.id.ivInfoSectionChevron)
        rows.visibility = View.GONE
        item.findViewById<View>(R.id.infoSectionHeader).setOnClickListener {
            val expanded = rows.visibility != View.VISIBLE
            TransitionManager.beginDelayedTransition(
                (container.parent as? ViewGroup) ?: container,
                AutoTransition().apply { duration = 220L }
            )
            rows.visibility = if (expanded) View.VISIBLE else View.GONE
            chevron.animate().rotation(if (expanded) 90f else 0f).setDuration(220L).start()
        }
        container.addView(item)
    }

    private fun createSections(context: Context): List<InfoSection> {
        val manufacturer = BuildLabel.manufacturer()
        val model = listOf(manufacturer, android.os.Build.MODEL)
            .filter(String::isNotBlank)
            .distinct()
            .joinToString(" ")
        return listOf(
            InfoSection(
                title = "THIẾT BỊ",
                summary = "$model • Android ${android.os.Build.VERSION.RELEASE}",
                icon = R.drawable.devices,
                color = color("#38BDF8"),
                rows = listOf(
                    InfoRow("Thiết bị", model, icon = R.drawable.phone_device),
                    InfoRow("Android", "${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})", icon = R.drawable.android)
                )
            ),
            InfoSection(
                title = "CÔNG CỤ PIPEROS",
                summary = "Các tính năng chính trong ứng dụng",
                icon = R.drawable.apps,
                color = color("#A78BFA"),
                rows = listOf(
                    InfoRow("PiperOS Browser", "Trình duyệt tích hợp", icon = R.drawable.browser),
                    InfoRow("PiperOS Media", "Phát nhạc và video", icon = R.drawable.nhacvideo),
                    InfoRow("PiperOS 2FA", "Tạo mã xác minh một lần cho các tài khoản", icon = R.drawable.icon_2fa),
                    InfoRow("PiperOS Fake Map GPS", "Mô phỏng vị trí và hành trình", icon = R.drawable.ic_location_pin),
                    InfoRow("Trình quản lý tệp PiperOS", "Duyệt và quản lý tệp", icon = R.drawable.create_folder),
                    InfoRow("PiperOS View Remote", "Xem và điều khiển từ xa", icon = R.drawable.screen_sharing),
                    InfoRow("PiperOS ADB", "Thiết lập và quản lý kết nối ADB", icon = R.drawable.usbcable),
                    InfoRow("PiperOS QR", "Tạo và quét mã QR", icon = R.drawable.ic_piperos_qr)
                )
            ),
            InfoSection(
                title = "DỰ ÁN MÃ NGUỒN MỞ",
                summary = "Mã nguồn và công cụ PiperOS trên GitHub",
                icon = R.drawable.ic_browser_globe,
                color = color("#86EFAC"),
                rows = listOf(
                    InfoRow("PiperOS Tool Android", "github.com/Phi574/PiperOSTool-Android", "https://github.com/Phi574/PiperOSTool-Android", icon = R.drawable.github),
                    InfoRow("PiperOS Tool PC", "github.com/Phi574/PiperOSTool-PC", "https://github.com/Phi574/PiperOSTool-PC", icon = R.drawable.github),
                    InfoRow("PiperOS SDK", "github.com/Phi574/SDK_PiperOS_Tool", "https://github.com/Phi574/SDK_PiperOS_Tool", icon = R.drawable.github),
                    InfoRow("PiperOS Services", "github.com/Phi574/Services_PiperOS_Tool", "https://github.com/Phi574/Services_PiperOS_Tool", icon = R.drawable.github)
                )
            ),
            InfoSection(
                title = "THÔNG TIN LIÊN HỆ",
                summary = "Email, số điện thoại và Facebook",
                icon = R.drawable.details,
                color = color("#FBBF24"),
                rows = listOf(
                    InfoRow("Email contact", "gayivt@gmail.com", "mailto:gayivt@gmail.com", icon = R.drawable.contact_mail),
                    InfoRow(
                        label = "Phone contact",
                        value = "0339434112",
                        icon = R.drawable.contact_phone,
                        additionalCount = 2,
                        choiceTitle = "Chọn số điện thoại cần liên hệ",
                        choices = listOf(
                            ContactOption("Số chính", "0339434112", "tel:0339434112"),
                            ContactOption("Số liên hệ 2", "0339434148", "tel:0339434148"),
                            ContactOption("Số liên hệ 3", "0979709485", "tel:0979709485")
                        )
                    ),
                    InfoRow(
                        label = "Facebook contact",
                        value = "Hoàng Văn Phi ACC Chính",
                        icon = R.drawable.contact_facebook,
                        additionalCount = 2,
                        choiceTitle = "Chọn Facebook cần liên hệ",
                        preserveIconColors = true,
                        choices = listOf(
                            ContactOption("Tài khoản chính", "Hoàng Văn Phi ACC Chính", "https://www.facebook.com/username.nothing/"),
                            ContactOption("Trang PiperOS Tool", "facebook.com/PiperOS.Tool", "https://www.facebook.com/PiperOS.Tool"),
                            ContactOption("Tài khoản cá nhân", "Hoàng Văn Phi", "https://www.facebook.com/username.nothing.ok/")
                        )
                    )
                )
            )
        )
    }

    private fun buildRowValue(row: InfoRow): CharSequence {
        if (row.additionalCount <= 0) return row.value
        val value = SpannableStringBuilder(row.value).append("  +${row.additionalCount}")
        val suffixStart = row.value.length + 2
        value.setSpan(RelativeSizeSpan(0.72f), suffixStart, value.length, 0)
        value.setSpan(
            ForegroundColorSpan(PiperModernUi.secondaryTextColor(requireContext())),
            suffixStart,
            value.length,
            0
        )
        return value
    }

    private fun showContactChoices(row: InfoRow) {
        val context = requireContext()
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        var dialog: android.app.Dialog? = null
        row.choices.forEachIndexed { index, option ->
            val card = MaterialCardView(context).apply {
                radius = dp(16).toFloat()
                cardElevation = 0f
                strokeWidth = dp(1)
                setCardBackgroundColor(PiperModernUi.surfaceColor(context))
                strokeColor = PiperModernUi.borderColor(context)
                isClickable = true
                isFocusable = true
            }
            val line = LinearLayout(context).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            val iconFrame = android.widget.FrameLayout(context).apply {
                id = R.id.infoRowFeatureIcon
                layoutParams = LinearLayout.LayoutParams(dp(43), dp(43)).apply {
                    marginEnd = dp(12)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(14).toFloat()
                    setColor(androidx.core.graphics.ColorUtils.blendARGB(
                        PiperModernUi.surfaceColor(context),
                        PiperModernUi.accentColor(context),
                        0.12f
                    ))
                    setStroke(dp(1), PiperModernUi.borderColor(context))
                }
            }
            val optionIcon = ImageView(context).apply {
                layoutParams = android.widget.FrameLayout.LayoutParams(dp(19), dp(19), android.view.Gravity.CENTER)
                setImageResource(row.icon ?: R.drawable.contact_phone)
                if (!row.preserveIconColors) {
                    imageTintList = android.content.res.ColorStateList.valueOf(PiperModernUi.accentColor(context))
                }
                setTag(R.id.piper_preserve_modern_colors, true)
            }
            iconFrame.addView(optionIcon)
            val labels = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            labels.addView(TextView(context).apply {
                text = option.label
                textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(PiperModernUi.textColor(context))
            })
            labels.addView(TextView(context).apply {
                text = option.value
                textSize = 12f
                setTextColor(PiperModernUi.secondaryTextColor(context))
                setPadding(0, dp(3), 0, 0)
            })
            line.addView(iconFrame)
            line.addView(labels)
            card.addView(line)
            content.addView(card, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                if (index > 0) topMargin = dp(8)
            })
            card.setOnClickListener {
                dialog?.dismiss()
                openContactOrProject(option.actionUri)
            }
        }
        dialog = PiperDialog.showCustom(
            context = context,
            title = row.choiceTitle ?: row.label,
            icon = row.icon,
            content = content,
            positiveLabel = "Đóng",
            negativeLabel = null,
            onPositive = { true }
        )
    }

    private fun openContactOrProject(uriValue: String) {
        val uri = Uri.parse(uriValue)
        val intent = when (uri.scheme) {
            "tel" -> Intent(Intent.ACTION_DIAL, uri)
            "mailto" -> Intent(Intent.ACTION_SENDTO, uri)
            else -> Intent(Intent.ACTION_VIEW, uri)
        }
        runCatching { startActivity(intent) }
            .onFailure { Toast.makeText(requireContext(), "Không tìm thấy ứng dụng phù hợp", Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroyView() {
        healthCheckRunning = false
        super.onDestroyView()
    }

    private fun refreshHealth(root: View, force: Boolean = false) {
        if (healthCheckRunning || !isAdded) return
        healthCheckRunning = true
        val button = root.findViewById<MaterialButton>(R.id.btnRefreshInfoHealth)
        button.isEnabled = false
        button.setText(R.string.info_health_button_checking)
        InfoConnectivityChecker.check(
            requireContext(),
            force = force,
            onUpdate = update@{ _, items ->
                if (!isAdded || view !== root) return@update
                latestHealthItems = items
                showHealthItems(root, items.filterNot { it.id == "piper_sdk" || it.id == "piper_services" }, R.id.infoHealthRows)
                showHealthItems(root, items.filter { it.id == "piper_sdk" || it.id == "piper_services" }, R.id.infoPiperServicesRows)
            },
            onComplete = complete@{ items ->
                if (!isAdded || view !== root) return@complete
                healthCheckRunning = false
                button.isEnabled = true
                button.setText(R.string.info_health_button_refresh)
                latestHealthItems = items
                root.findViewById<TextView>(R.id.tvInfoHealthCheckedAt).text = getString(
                    R.string.info_health_checked_at,
                    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(InfoConnectivityChecker.checkedAt))
                )
                showHealthItems(root, items.filterNot { it.id == "piper_sdk" || it.id == "piper_services" }, R.id.infoHealthRows)
                showHealthItems(root, items.filter { it.id == "piper_sdk" || it.id == "piper_services" }, R.id.infoPiperServicesRows)
            }
        )
    }

    private fun showHealthItems(root: View, items: List<InfoHealthItem>, containerId: Int = R.id.infoHealthRows) {
        val container = root.findViewById<LinearLayout>(containerId)
        container.removeAllViews()
        items.forEach { item ->
            val row = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp(7), 0, dp(7))
            }
            val dot = View(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply {
                    marginEnd = dp(10)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(stateColor(item.state))
                }
            }
            val labels = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val title = TextView(requireContext()).apply {
                text = item.title
                textSize = 13f
                setTextColor(if (isDarkTheme()) Color.WHITE else color("#17212B"))
            }
            val detail = TextView(requireContext()).apply {
                text = item.detail
                textSize = 11f
                setTextColor(if (isDarkTheme()) color("#AAB8C4") else color("#66737F"))
            }
            labels.addView(title)
            labels.addView(detail)
            val stateLabel = TextView(requireContext()).apply {
                text = getString(when (item.state) {
                    InfoHealthState.CHECKING -> R.string.info_health_state_checking
                    InfoHealthState.WAITING -> R.string.info_health_state_waiting
                    InfoHealthState.HEALTHY -> R.string.info_health_state_healthy
                    InfoHealthState.SLOW -> R.string.info_health_state_slow
                    InfoHealthState.WARNING -> R.string.info_health_state_warning
                    InfoHealthState.UNAVAILABLE -> R.string.info_health_state_unavailable
                })
                textSize = 9f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(stateColor(item.state))
            }
            row.addView(dot)
            row.addView(labels)
            row.addView(stateLabel)
            container.addView(row)
        }
    }

    private fun copyBasicInformation(sections: List<InfoSection>) {
        val text = buildString {
            appendLine("PiperOS Tool ${AppVersion.name(requireContext())}")
            sections.forEach { section ->
                appendLine()
                appendLine(section.title)
                section.rows.forEach { row ->
                    if (row.choices.isEmpty()) {
                        appendLine("${row.label}: ${row.value}")
                    } else {
                        row.choices.forEach { option ->
                            appendLine("${row.label} - ${option.label}: ${option.value} (${option.actionUri})")
                        }
                    }
                }
            }
            if (latestHealthItems.isNotEmpty()) {
                appendLine()
                appendLine("KẾT NỐI")
                latestHealthItems.forEach { appendLine("${it.title}: ${it.detail}") }
            }
        }.trim()
        val clipboard = requireContext()
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("PiperOS Info", text))
        Toast.makeText(requireContext(), "Đã sao chép thông tin cơ bản", Toast.LENGTH_SHORT).show()
    }

    private fun stateColor(state: InfoHealthState): Int = when (state) {
        InfoHealthState.CHECKING -> color("#94A3B8")
        InfoHealthState.WAITING -> color("#64748B")
        InfoHealthState.HEALTHY -> color("#22C55E")
        InfoHealthState.SLOW -> color("#F59E0B")
        InfoHealthState.WARNING -> color("#F59E0B")
        InfoHealthState.UNAVAILABLE -> color("#EF4444")
    }

    private fun isDarkTheme(): Boolean = PiperModernUi.isDark(requireContext())

    override fun onResume() {
        super.onResume()
        requestInfoRefreshRate()
    }

    override fun onPause() {
        restorePreferredRefreshRate()
        super.onPause()
    }

    private fun requestInfoRefreshRate() {
        val window = activity?.window ?: return
        if (originalPreferredRefreshRate != null) return
        val attributes = window.attributes
        originalPreferredRefreshRate = attributes.preferredRefreshRate
        val display = if (android.os.Build.VERSION.SDK_INT >= 30) {
            activity?.display
        } else {
            @Suppress("DEPRECATION")
            activity?.windowManager?.defaultDisplay
        } ?: return
        val target = if (android.os.Build.VERSION.SDK_INT >= 23) {
            display.supportedModes
                .map { it.refreshRate }
                .filter { it in 60f..120f }
                .maxOrNull()
        } else {
            display.refreshRate.takeIf { it in 60f..120f }
        } ?: return
        window.attributes = attributes.apply { preferredRefreshRate = target }
    }

    private fun restorePreferredRefreshRate() {
        val previous = originalPreferredRefreshRate ?: return
        activity?.window?.let { window ->
            window.attributes = window.attributes.apply { preferredRefreshRate = previous }
        }
        originalPreferredRefreshRate = null
    }

    private fun color(value: String): Int = Color.parseColor(value)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

private object BuildLabel {
    fun manufacturer(): String = android.os.Build.MANUFACTURER.replaceFirstChar {
        if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
    }
}
