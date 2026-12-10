package com.piperostool

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.setPadding
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class PhoneAssistantAppsActivity : AppCompatActivity() {
    private lateinit var list: RecyclerView
    private lateinit var progress: ProgressBar
    private lateinit var emptyState: TextView
    private lateinit var search: EditText
    private lateinit var adapter: AssistantAppsAdapter
    private var apps = emptyList<PhoneAssistantApp>()
    private var coreReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(PhoneAssistantUi.dp(this@PhoneAssistantAppsActivity, 18))
        }
        root.addView(TextView(this).apply {
            text = "‹    ${getString(R.string.phone_assistant_apps)}"
            textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(PiperModernUi.textColor(this@PhoneAssistantAppsActivity))
            setPadding(0, PhoneAssistantUi.dp(this@PhoneAssistantAppsActivity, 12), 0, PhoneAssistantUi.dp(this@PhoneAssistantAppsActivity, 12))
            setOnClickListener { finish() }
        })
        root.addView(PhoneAssistantUi.body(this, getString(R.string.phone_assistant_apps_explainer)))
        search = EditText(this).apply {
            hint = getString(R.string.phone_assistant_search_apps)
            setSingleLine(true)
            setPadding(PhoneAssistantUi.dp(this@PhoneAssistantAppsActivity, 14))
            setTextColor(PiperModernUi.textColor(this@PhoneAssistantAppsActivity))
            setHintTextColor(PiperModernUi.secondaryTextColor(this@PhoneAssistantAppsActivity))
            doAfterTextChanged { applyFilter() }
        }
        root.addView(search, LinearLayout.LayoutParams(-1, PhoneAssistantUi.dp(this, 50)).apply {
            topMargin = PhoneAssistantUi.dp(this@PhoneAssistantAppsActivity, 12)
            bottomMargin = PhoneAssistantUi.dp(this@PhoneAssistantAppsActivity, 8)
        })
        val listFrame = FrameLayout(this)
        list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@PhoneAssistantAppsActivity)
            setHasFixedSize(true)
            clipToPadding = false
            setPadding(0, 0, 0, PhoneAssistantUi.dp(this@PhoneAssistantAppsActivity, 12))
            adapter = AssistantAppsAdapter { app ->
                if (!app.notificationsAllowed) openAppNotificationSettings(app.packageName)
            }.also { this@PhoneAssistantAppsActivity.adapter = it }
        }
        listFrame.addView(list, FrameLayout.LayoutParams(-1, -1))
        emptyState = PhoneAssistantUi.body(this, getString(R.string.phone_assistant_no_apps)).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        listFrame.addView(emptyState, FrameLayout.LayoutParams(-1, -1))
        progress = ProgressBar(this)
        listFrame.addView(progress, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        root.addView(listFrame, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        PiperModernUi.watch(this)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val navigation = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            view.setPadding(
                safe.left + PhoneAssistantUi.dp(this, 18),
                safe.top + PhoneAssistantUi.dp(this, 8),
                safe.right + PhoneAssistantUi.dp(this, 18),
                navigation.bottom + PhoneAssistantUi.dp(this, 12)
            )
            insets
        }
        ViewCompat.requestApplyInsets(root)
        PiperCoreGate.guard(this, "Trợ lý điện thoại · Ứng dụng") {
            coreReady = true
            loadApps()
        }
    }

    override fun onResume() {
        super.onResume()
        if (coreReady && ::list.isInitialized) loadApps()
    }

    private fun loadApps() {
        progress.visibility = View.VISIBLE
        Thread {
            val result = PhoneAssistantStore.installedLaunchableApps(applicationContext)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                apps = result
                progress.visibility = View.GONE
                applyFilter()
            }
        }.start()
    }

    private fun applyFilter() {
        if (!::adapter.isInitialized) return
        val query = search.text?.toString()?.trim()?.lowercase().orEmpty()
        val visible = apps.filter { it.label.lowercase().contains(query) || it.packageName.lowercase().contains(query) }
        adapter.submit(visible)
        emptyState.visibility = if (visible.isEmpty() && progress.visibility != View.VISIBLE) View.VISIBLE else View.GONE
    }

    private fun openAppNotificationSettings(packageName: String) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        }
        runCatching { startActivity(intent) }.onFailure {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:$packageName")))
        }
    }

    private inner class AssistantAppsAdapter(
        private val onBlockedAppClick: (PhoneAssistantApp) -> Unit
    ) : RecyclerView.Adapter<AssistantAppsAdapter.AppHolder>() {
        private var items = emptyList<PhoneAssistantApp>()

        inner class AppHolder(val row: LinearLayout) : RecyclerView.ViewHolder(row) {
            val icon = ImageView(row.context)
            val title = PhoneAssistantUi.title(row.context, "")
            val status = TextView(row.context).apply {
                id = R.id.phoneAssistantAppStatusText
                textSize = 12f
                setTag(R.id.piper_preserve_modern_colors, true)
            }
            val toggle = Switch(row.context)
            val details = LinearLayout(row.context).apply { orientation = LinearLayout.VERTICAL }

            init {
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                icon.scaleType = ImageView.ScaleType.CENTER_INSIDE
                row.addView(icon, LinearLayout.LayoutParams(PhoneAssistantUi.dp(row.context, 42), PhoneAssistantUi.dp(row.context, 42)).apply {
                    marginEnd = PhoneAssistantUi.dp(row.context, 11)
                })
                details.addView(title.apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                details.addView(status)
                row.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(toggle)
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppHolder {
            val row = PhoneAssistantUi.card(parent.context, 12).apply {
                layoutParams = RecyclerView.LayoutParams(-1, -2).apply {
                    bottomMargin = PhoneAssistantUi.dp(parent.context, 8)
                }
            }
            return AppHolder(row)
        }

        override fun onBindViewHolder(holder: AppHolder, position: Int) {
            val app = items[position]
            holder.icon.setImageDrawable(app.icon)
            holder.title.text = app.label
            holder.status.text = if (app.notificationsAllowed) getString(R.string.phone_assistant_app_notifications_on)
            else getString(R.string.phone_assistant_app_notifications_off)
            holder.status.setTextColor(if (app.notificationsAllowed) Color.rgb(42, 174, 105) else Color.rgb(222, 75, 77))
            holder.toggle.setOnCheckedChangeListener(null)
            holder.toggle.contentDescription = getString(R.string.phone_assistant_watch_app, app.label)
            holder.toggle.isChecked = PhoneAssistantStore.isWatchingApp(this@PhoneAssistantAppsActivity, app.packageName)
            holder.toggle.isEnabled = app.notificationsAllowed && PhoneAssistantStore.enabled(this@PhoneAssistantAppsActivity)
            holder.toggle.setOnCheckedChangeListener { _, checked ->
                PhoneAssistantStore.setWatchingApp(this@PhoneAssistantAppsActivity, app.packageName, checked)
                if (checked) PhoneAssistantReminderScheduler.schedule(this@PhoneAssistantAppsActivity)
            }
            holder.row.setOnClickListener { if (!app.notificationsAllowed) onBlockedAppClick(app) }
            holder.row.isClickable = !app.notificationsAllowed
            PiperModernUi.apply(holder.row)
        }

        override fun getItemCount(): Int = items.size

        fun submit(newItems: List<PhoneAssistantApp>) {
            items = newItems
            notifyDataSetChanged()
        }
    }
}
