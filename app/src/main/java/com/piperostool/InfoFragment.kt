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
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class InfoFragment : Fragment() {
    private data class InfoRow(val label: String, val value: String, val actionUri: String? = null)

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
            refreshHealth(view)
        }

        PiperModernUi.apply(view)
        view.findViewById<TextView>(R.id.tvInfoHeroTitle).apply {
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            textSize = 40f
        }
        applySectionAccentBars(view)
        showHealthItems(view, listOf(
            InfoHealthItem("internet", getString(R.string.info_health_internet_title), getString(R.string.info_health_check_prompt), InfoHealthState.CHECKING),
            InfoHealthItem("github", getString(R.string.info_health_github_title), getString(R.string.info_health_not_checked), InfoHealthState.CHECKING),
            InfoHealthItem("firebase", getString(R.string.info_health_firebase_title), getString(R.string.info_health_not_checked), InfoHealthState.CHECKING),
            InfoHealthItem("google_play", getString(R.string.info_health_google_play_title), getString(R.string.info_health_not_checked), InfoHealthState.CHECKING)
        ))
        refreshHealth(view)
    }

    private fun applySectionAccentBars(root: View) {
        val accent = PiperModernUi.accentColor(root.context)
        val density = root.resources.displayMetrics.density
        listOf(R.id.infoHealthAccentBar, R.id.infoPiperAccentBar).forEach { id ->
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
            rowView.findViewById<TextView>(R.id.tvDeviceLabel).text = row.label
            rowView.findViewById<TextView>(R.id.tvDeviceValue).apply {
                text = row.value
                if (row.actionUri != null) setTextColor(PiperModernUi.accentColor(requireContext()))
            }
            row.actionUri?.let { uri ->
                rowView.isClickable = true
                rowView.isFocusable = true
                rowView.contentDescription = "${row.label}: ${row.value}"
                rowView.setOnClickListener { openContactOrProject(uri) }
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
                container,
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
                    InfoRow("Thiết bị", model),
                    InfoRow("Android", "${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
                )
            ),
            InfoSection(
                title = "CÔNG CỤ PIPEROS",
                summary = "Các tính năng chính trong ứng dụng",
                icon = R.drawable.apps,
                color = color("#A78BFA"),
                rows = listOf(
                    InfoRow("PiperOS Browser", "Trình duyệt tích hợp"),
                    InfoRow("PiperOS Media", "Phát nhạc và video"),
                    InfoRow("PiperOS 2FA", "Tạo mã xác minh một lần cho các tài khoản"),
                    InfoRow("PiperOS Fake Map GPS", "Mô phỏng vị trí và hành trình"),
                    InfoRow("Trình quản lý tệp PiperOS", "Duyệt và quản lý tệp"),
                    InfoRow("PiperOS View Remote", "Xem và điều khiển từ xa"),
                    InfoRow("PiperOS ADB", "Thiết lập và quản lý kết nối ADB"),
                    InfoRow("PiperOS QR", "Tạo và quét mã QR")
                )
            ),
            InfoSection(
                title = "DỰ ÁN MÃ NGUỒN MỞ",
                summary = "Mã nguồn và công cụ PiperOS trên GitHub",
                icon = R.drawable.ic_browser_globe,
                color = color("#86EFAC"),
                rows = listOf(
                    InfoRow("PiperOS Android Preview", "github.com/Phi574/PiperOSTool-Android-Preview", "https://github.com/Phi574/PiperOSTool-Android-Preview"),
                    InfoRow("PiperOS Tool PC", "github.com/Phi574/PiperOSTool-PC", "https://github.com/Phi574/PiperOSTool-PC"),
                    InfoRow("Module PiperOS Tool", "github.com/Phi574/module_piper-os-tool", "https://github.com/Phi574/module_piper-os-tool")
                )
            ),
            InfoSection(
                title = "THÔNG TIN LIÊN HỆ",
                summary = "Email, số điện thoại và Facebook",
                icon = R.drawable.details,
                color = color("#FBBF24"),
                rows = listOf(
                    InfoRow("Email contact", "gayivt@gmail.com", "mailto:gayivt@gmail.com"),
                    InfoRow("Phone contact 1", "0339434112", "tel:0339434112"),
                    InfoRow("Phone contact 2", "0339434148", "tel:0339434148"),
                    InfoRow("Phone contact 3", "0979709485", "tel:0979709485"),
                    InfoRow("Facebook Page", "facebook.com/PiperOS.Tool", "https://www.facebook.com/PiperOS.Tool"),
                    InfoRow("Facebook contact", "Hoàng Văn Phi ACC Chính", "https://www.facebook.com/username.nothing/"),
                    InfoRow("Facebook contact", "Hoàng Văn Phi", "https://www.facebook.com/username.nothing.ok/")
                )
            )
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

    private fun refreshHealth(root: View) {
        if (healthCheckRunning || !isAdded) return
        healthCheckRunning = true
        val button = root.findViewById<MaterialButton>(R.id.btnRefreshInfoHealth)
        button.isEnabled = false
        button.setText(R.string.info_health_button_checking)
        InfoConnectivityChecker.check(requireContext()) { items ->
            if (!isAdded || view !== root) return@check
            healthCheckRunning = false
            button.isEnabled = true
            button.setText(R.string.info_health_button_refresh)
            latestHealthItems = items
            root.findViewById<TextView>(R.id.tvInfoHealthCheckedAt).text = getString(R.string.info_health_checked_at, SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()))
            showHealthItems(root, items)
        }
    }

    private fun showHealthItems(root: View, items: List<InfoHealthItem>) {
        val container = root.findViewById<LinearLayout>(R.id.infoHealthRows)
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
                section.rows.forEach { appendLine("${it.label}: ${it.value}") }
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
