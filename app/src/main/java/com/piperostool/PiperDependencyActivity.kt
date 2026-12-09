package com.piperostool

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Blocks app entry until the required separately installed runtime components respond. */
class PiperDependencyActivity : AppCompatActivity() {
    private lateinit var headline: TextView
    private lateinit var message: TextView
    private lateinit var status: TextView
    private lateinit var autostartGuide: TextView
    private lateinit var download: MaterialButton
    private lateinit var retry: MaterialButton
    private lateinit var autostartPanel: LinearLayout
    private lateinit var sdkSettingsButton: MaterialButton
    private lateinit var servicesSettingsButton: MaterialButton
    private var missing: PiperComponent? = null
    private var downloading = false
    private var checking = false
    private var pendingApk: File? = null

    private val unknownSources = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (packageManager.canRequestPackageInstalls()) launchInstaller()
        else {
            status.text = getString(R.string.component_install_permission_needed)
            downloading = false
            download.isEnabled = true
            retry.isEnabled = true
        }
    }
    private val installResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        downloading = false
        pendingApk = null
        checkDependencies()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PiperModernUi.watch(this)
        buildContent()
        checkDependencies()
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized && !downloading) checkDependencies()
    }

    private fun buildContent() {
        val accent = PiperModernUi.accentColor(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(32), dp(24), dp(28))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(13, 24, 42), Color.rgb(28, 23, 58), Color.rgb(45, 24, 54))
            )
        }
        root.addView(TextView(this).apply {
            text = getString(R.string.component_missing_page_title)
            textSize = 27f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(PiperModernUi.textColor(this@PiperDependencyActivity))
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2))
        val card = MaterialCardView(this).apply {
            radius = dp(28).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(PiperModernUi.surfaceColor(this@PiperDependencyActivity))
            strokeWidth = dp(1)
            setStrokeColor(Color.argb(105, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }
        val cardBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        headline = TextView(this).apply {
            textSize = 21f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(PiperModernUi.textColor(this@PiperDependencyActivity))
        }
        message = TextView(this).apply {
            textSize = 15f
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(PiperModernUi.secondaryTextColor(this@PiperDependencyActivity))
        }
        status = TextView(this).apply {
            textSize = 13f
            setTextColor(PiperModernUi.secondaryTextColor(this@PiperDependencyActivity))
        }
        cardBody.addView(headline)
        cardBody.addView(message, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        cardBody.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        card.addView(cardBody)
        root.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(28) })
        autostartPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        autostartGuide = TextView(this).apply {
            text = ""
            textSize = 14f
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(PiperModernUi.secondaryTextColor(this@PiperDependencyActivity))
        }
        autostartPanel.addView(autostartGuide, LinearLayout.LayoutParams(-1, -2))
        sdkSettingsButton = MaterialButton(this).apply {
            text = getString(R.string.component_sdk_background_settings)
            cornerRadius = dp(26)
            visibility = View.GONE
            setOnClickListener { openComponentSettings(PiperComponent.SDK.packageName) }
        }
        autostartPanel.addView(sdkSettingsButton, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(12) })
        servicesSettingsButton = MaterialButton(this).apply {
            text = getString(R.string.component_services_background_settings)
            cornerRadius = dp(26)
            visibility = View.GONE
            setOnClickListener { openComponentSettings(PiperComponent.SERVICES.packageName) }
        }
        autostartPanel.addView(servicesSettingsButton, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(8) })
        root.addView(autostartPanel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        download = MaterialButton(this).apply {
            text = getString(R.string.component_download_button)
            cornerRadius = dp(28)
            backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
            setTextColor(Color.WHITE)
            setOnClickListener { downloadMissingComponent() }
        }
        root.addView(download, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(22) })
        retry = MaterialButton(this).apply {
            text = getString(R.string.component_retry_button)
            cornerRadius = dp(28)
            setOnClickListener { checkDependencies() }
        }
        root.addView(retry, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(10) })
        setContentView(root)
    }

    private fun checkDependencies() {
        if (downloading || checking || isFinishing || isDestroyed) return
        checking = true
        download.isEnabled = false
        retry.isEnabled = false
        autostartPanel.visibility = View.GONE
        download.visibility = View.VISIBLE
        status.text = getString(R.string.component_checking)
        lifecycleScope.launch {
            val checkResult = withContext(Dispatchers.IO) {
                val sdk = com.piperos.services.sdk.PiperServicesSdk.checkSdkNow(this@PiperDependencyActivity)
                if (!sdk.available) PiperComponent.SDK to sdk.error
                else {
                    val services = com.piperos.services.sdk.PiperServicesSdk.checkNow(this@PiperDependencyActivity)
                    if (!services.available) PiperComponent.SERVICES to services.error else null
                }
            }
            checking = false
            if (checkResult == null) {
                status.text = getString(R.string.component_all_ready)
                startActivity(Intent(this@PiperDependencyActivity, SplashScreenActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                })
                finish()
                return@launch
            }
            val (missingComponent, checkError) = checkResult
            missing = missingComponent
            // A failed bind for an app that is not installed is a missing component,
            // not a background permission issue. Only show app settings after confirming
            // that the exact component currently being checked exists on the device.
            val componentInstalled = PiperComponentReleaseRepository.installed(
                this@PiperDependencyActivity,
                missingComponent
            ) != null
            val autostartBlocked = componentInstalled && isXiaomiAutostartBlock(checkError)
            autostartGuide.text = getString(R.string.component_autostart_guide, missingComponent.label)
            sdkSettingsButton.visibility = if (autostartBlocked && missingComponent == PiperComponent.SDK) View.VISIBLE else View.GONE
            servicesSettingsButton.visibility = if (autostartBlocked && missingComponent == PiperComponent.SERVICES) View.VISIBLE else View.GONE
            headline.text = getString(
                if (autostartBlocked) R.string.component_autostart_title else R.string.component_missing_title,
                missingComponent.label
            )
            message.text = getString(
                if (autostartBlocked) R.string.component_autostart_message else R.string.component_missing_message,
                missingComponent.label
            )
            status.text = if (autostartBlocked) getString(R.string.component_autostart_blocked_status, missingComponent.label)
                else checkError?.let { "${missingComponent.label}: $it" }
                    ?: getString(R.string.component_download_hint, missingComponent.label)
            autostartPanel.visibility = if (autostartBlocked) View.VISIBLE else View.GONE
            download.visibility = if (autostartBlocked) View.GONE else View.VISIBLE
            download.text = getString(R.string.component_download_named, missingComponent.label)
            download.isEnabled = true
            retry.isEnabled = true
        }
    }

    private fun isXiaomiAutostartBlock(error: String?): Boolean {
        val deviceBrand = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase()
        val isXiaomiRom = listOf("xiaomi", "redmi", "poco").any(deviceBrand::contains)
        val bindWasBlocked = error.orEmpty().lowercase().let {
            "bindservice" in it || "bind failed" in it || "runtime service is not available" in it
        }
        return isXiaomiRom && bindWasBlocked
    }

    private fun openComponentSettings(packageName: String) {
        runCatching {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            })
        }.onFailure {
            status.text = getString(R.string.component_settings_open_failed)
        }
    }

    private fun downloadMissingComponent() {
        val component = missing ?: return
        if (downloading) return
        downloading = true
        download.isEnabled = false
        retry.isEnabled = false
        lifecycleScope.launch {
            try {
                status.text = getString(R.string.component_finding_release, component.label)
                val release = PiperComponentReleaseRepository.latest(component)
                PiperComponentReleaseRepository.ensureReleaseSupported(release)
                status.text = getString(R.string.component_downloading, component.label)
                val file = PiperComponentReleaseRepository.download(this@PiperDependencyActivity, release) { bytes, total ->
                    runOnUiThread {
                        status.text = getString(R.string.component_download_progress, component.label, (bytes * 100 / total).toInt().coerceAtMost(100))
                    }
                }
                val apk = PiperComponentReleaseRepository.inspectCompatibleApk(this@PiperDependencyActivity, file, component)
                PiperComponentReleaseRepository.ensureReleaseVersion(release, apk)
                val installed = PiperComponentReleaseRepository.installed(this@PiperDependencyActivity, component)
                if (installed != null && apk.versionCode < PiperComponentReleaseRepository.installedVersionCode(installed)) {
                    throw IllegalStateException(getString(R.string.component_downgrade_blocked, component.label))
                }
                pendingApk = file
                status.text = getString(R.string.component_installing, component.label, apk.versionName ?: release.tag)
                if (!packageManager.canRequestPackageInstalls()) {
                    unknownSources.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                } else launchInstaller()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                status.text = error.message ?: getString(R.string.component_download_failed)
                download.isEnabled = true
                retry.isEnabled = true
                downloading = false
            }
        }
    }

    private fun launchInstaller() {
        val file = pendingApk ?: return
        if (!packageManager.canRequestPackageInstalls()) {
            status.text = getString(R.string.component_install_permission_needed)
            downloading = false
            download.isEnabled = true
            retry.isEnabled = true
            return
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            data = uri
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_RETURN_RESULT, true)
        }
        installResult.launch(intent)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
