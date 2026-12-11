package com.piperostool

import android.Manifest
import android.animation.ObjectAnimator
import android.app.Dialog
import android.content.ClipData
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.content.pm.PackageManager
import android.provider.Settings
import android.content.res.ColorStateList
import android.view.KeyEvent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import org.json.JSONObject
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

class AppUpdateActivity : AppCompatActivity() {
    private lateinit var headline: TextView
    private lateinit var currentVersion: TextView
    private lateinit var signatureInfo: TextView
    private lateinit var published: TextView
    private lateinit var description: TextView
    private lateinit var status: TextView
    private lateinit var progressArtwork: ImageView
    private lateinit var progress: ProgressBar
    private lateinit var action: MaterialCardView
    private lateinit var reinstallCurrent: MaterialCardView
    private lateinit var otherReleases: MaterialCardView
    private lateinit var deleteDownloaded: MaterialCardView
    private lateinit var refresh: MaterialCardView
    private lateinit var refreshIcon: ImageView
    private lateinit var refreshProgress: ProgressBar
    private lateinit var actionText: TextView
    private lateinit var cancel: MaterialCardView
    private lateinit var logToggle: TextView
    private lateinit var logScroll: ScrollView
    private lateinit var log: TextView
    private lateinit var sdkComponentStatus: TextView
    private lateinit var servicesComponentStatus: TextView
    private lateinit var sdkComponentAction: MaterialButton
    private lateinit var servicesComponentAction: MaterialButton
    private var release: AppRelease? = null
    private var downloadedApk: File? = null
    private var observedDownloadWorkInfos: List<WorkInfo> = emptyList()
    private var checking = false
    private var installerPending = false
    private var installVerificationRunning = false
    private var dependencyCheckRunning = false
    private var installerDependencyCheckRunning = false
    private var componentInstallPending = false
    private var pendingComponentFile: File? = null
    private var checkingComponents = false
    private var installingComponent = false
    private val componentReleases = mutableMapOf<PiperComponent, PiperComponentRelease>()
    private var currentArtwork = 0
    private var refreshAnimator: ObjectAnimator? = null
    private val updatePreferences by lazy { getSharedPreferences("update_program", MODE_PRIVATE) }
    private var foundReleases: List<AppRelease> = emptyList()
    private var currentRelease: AppRelease? = null
    private var programDrawer: Dialog? = null
    private val runningProgramChecks = mutableSetOf<AppUpdateRepository.Channel>()

    private data class ProgramSnapshot(
        val checkedToday: Boolean,
        val checking: Boolean,
        val found: AppRelease?,
        val latest: AppRelease?,
        val error: String?
    )

    private data class ProgramCardViews(
        val channel: AppUpdateRepository.Channel,
        val root: View,
        val iconContainer: View,
        val icon: ImageView,
        val badge: View,
        val badgeIcon: ImageView,
        val badgeText: TextView,
        val description: TextView,
        val status: TextView,
        val loading: ImageView,
        val checkButton: MaterialButton,
        val whatsNew: TextView,
        var spinner: ObjectAnimator? = null
    )
    private val programCards = mutableMapOf<AppUpdateRepository.Channel, ProgramCardViews>()

    private val unknownSources = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (componentInstallPending && packageManager.canRequestPackageInstalls()) {
            componentInstallPending = false
            launchComponentInstaller()
        } else if (componentInstallPending) {
            componentInstallPending = false
            installingComponent = false
            showError(getString(R.string.component_install_permission_needed))
        } else if (installerPending && packageManager.canRequestPackageInstalls()) {
            installerPending = false
            launchInstaller()
        } else if (installerPending) {
            installerPending = false
            showError("Chưa cấp quyền cài APK từ PiperOS Tool. Bạn có thể bật quyền và thử lại.")
        }
    }

    private val componentInstallResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        pendingComponentFile = null
        installingComponent = false
        checkCompanionUpdates()
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        checkRelease()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_app_update)
        PiperModernUi.watch(this)
        headline = findViewById(R.id.updateHeadline)
        currentVersion = findViewById(R.id.updateCurrentVersion)
        signatureInfo = findViewById(R.id.updateSignatureInfo)
        published = findViewById(R.id.updatePublished)
        description = findViewById(R.id.updateDescription)
        status = findViewById(R.id.updateStatus)
        progressArtwork = findViewById(R.id.updateProgressArtwork)
        progress = findViewById(R.id.updateProgress)
        action = findViewById(R.id.updateAction)
        reinstallCurrent = findViewById(R.id.updateReinstallCurrent)
        otherReleases = findViewById(R.id.updateOtherReleases)
        deleteDownloaded = findViewById(R.id.updateDeleteDownload)
        refresh = findViewById(R.id.updateRefresh)
        refreshIcon = findViewById(R.id.updateRefreshIcon)
        refreshProgress = findViewById(R.id.updateRefreshProgress)
        actionText = findViewById(R.id.updateActionText)
        cancel = findViewById(R.id.updateCancel)
        logToggle = findViewById(R.id.updateLogToggle)
        logScroll = findViewById(R.id.updateLogScroll)
        log = findViewById(R.id.updateLog)
        sdkComponentStatus = findViewById(R.id.updateSdkComponentStatus)
        servicesComponentStatus = findViewById(R.id.updateServicesComponentStatus)
        sdkComponentAction = findViewById(R.id.updateSdkComponentAction)
        servicesComponentAction = findViewById(R.id.updateServicesComponentAction)
        styleCurrentVersionPill()
        currentVersion.setOnClickListener {
            openReleasePage("v${AppVersion.name(this)}")
        }
        inspectInstalledSignature()
        findViewById<View>(R.id.updateBack).setOnClickListener { leave() }
        findViewById<View>(R.id.updateSettings).setOnClickListener { showUpdateSettingsMenu() }
        refresh.setOnClickListener { checkRelease(); checkCompanionUpdates() }
        sdkComponentAction.setOnClickListener { installComponent(PiperComponent.SDK) }
        servicesComponentAction.setOnClickListener { installComponent(PiperComponent.SERVICES) }
        reinstallCurrent.setOnClickListener {
            currentRelease?.let(::showCurrentReleaseRedownloadConfirmation)
        }
        deleteDownloaded.setOnClickListener { confirmDeleteDownloaded() }
        cancel.setOnClickListener { cancelDownload() }
        otherReleases.setOnClickListener { showOtherReleases() }
        logToggle.setOnClickListener {
            val expanded = logScroll.visibility != View.VISIBLE
            logScroll.visibility = if (expanded) View.VISIBLE else View.GONE
            logToggle.text = if (expanded) "Ẩn chi tiết tải xuống  ▴" else "Chi tiết tải xuống  ▾"
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = leave()
        })
        observeDownloadWork()
        requestUpdateNotificationsOrCheck()
        checkCompanionUpdates()
    }

    private fun leave() {
        finish()
    }

    override fun onResume() {
        super.onResume()
        PiperModernUi.refresh(this)
        if (::currentVersion.isInitialized) styleCurrentVersionPill()
    }

    private fun styleCurrentVersionPill() {
        val accent = PiperModernUi.accentColor(this)
        val surface = PiperModernUi.surfaceColor(this)
        currentVersion.apply {
            text = "Đang dùng ${AppVersion.name(this@AppUpdateActivity)}  ·  Có gì mới"
            setTextColor(accent)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(ColorUtils.blendARGB(surface, accent, 0.10f))
                setStroke(dp(1), ColorUtils.setAlphaComponent(accent, 90))
                cornerRadius = dp(40).toFloat()
            }
            isClickable = true
            isFocusable = true
            contentDescription = "Đang dùng ${AppVersion.name(this@AppUpdateActivity)}. Chạm để xem có gì mới."
            setTag(R.id.piper_preserve_modern_colors, true)
        }
    }

    private fun inspectInstalledSignature() {
        signatureInfo.text = "Chữ ký APK: đang kiểm tra…"
        lifecycleScope.launch {
            val result = runCatching {
                ApkSignatureSchemeChecker.inspectInstalled(this@AppUpdateActivity)
            }
            result.onSuccess { schemes ->
                signatureInfo.text = "Chữ ký APK đang cài: ${schemes.displayLabel()}"
                schemes.signerSha256?.let { signatureInfo.append("\nSHA-256: $it") }
            }.onFailure { error ->
                signatureInfo.text = "Chữ ký APK: không đọc được (${error.message ?: "lỗi xác minh"})"
            }
            signatureInfo.setTextColor(PiperModernUi.secondaryTextColor(this@AppUpdateActivity))
        }
    }

    private fun setRefreshLoading(loading: Boolean) {
        refreshAnimator?.cancel()
        refreshAnimator = null
        refreshIcon.rotation = 0f
        refreshIcon.setImageResource(if (loading) R.drawable.update_load else R.drawable.systemupdate)
        refreshIcon.imageTintList = ColorStateList.valueOf(PiperModernUi.secondaryTextColor(this))
        refreshProgress.visibility = if (loading) View.VISIBLE else View.GONE
        refresh.contentDescription = getString(
            if (loading) R.string.update_refresh_loading_description
            else R.string.update_refresh_description
        )
        if (loading) {
            refreshAnimator = ObjectAnimator.ofFloat(refreshIcon, View.ROTATION, 0f, 360f).apply {
                duration = 800L
                repeatCount = ObjectAnimator.INFINITE
                start()
            }
        }
    }

    private fun requestUpdateNotificationsOrCheck() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            checkRelease()
            return
        }
        val prompted = updatePreferences.getBoolean("update_notifications_prompted", false)
        if (prompted) {
            checkRelease()
            return
        }
        updatePreferences.edit().putBoolean("update_notifications_prompted", true).apply()
        PiperDialog.showCustom(
            context = this,
            title = getString(R.string.update_notifications_prompt_title),
            message = getString(R.string.update_notifications_prompt_message),
            positiveLabel = getString(R.string.update_notifications_prompt_action),
            negativeLabel = getString(R.string.update_notifications_prompt_later),
            onPositive = {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                true
            },
            onNegative = { checkRelease() }
        )
    }

    private fun observeDownloadWork() {
        WorkManager.getInstance(this)
            .getWorkInfosByTagLiveData(AppUpdateDownload.OBSERVATION_TAG)
            .observe(this) { infos ->
                observedDownloadWorkInfos = infos.orEmpty()
                renderObservedDownloadWork()
            }
    }

    private fun workReleaseTag(info: WorkInfo): String? =
        info.progress.getString(AppUpdateDownload.KEY_TAG)
            ?: info.outputData.getString(AppUpdateDownload.KEY_TAG)
            ?: info.tags.firstOrNull { it.startsWith(AppUpdateDownload.TAG_PREFIX) }
                ?.removePrefix(AppUpdateDownload.TAG_PREFIX)

    private fun workMatchesRelease(info: WorkInfo, target: AppRelease): Boolean {
        if (workReleaseTag(info) != target.tag) return false
        val workAssetIdentity = info.tags.firstOrNull {
            it.startsWith(AppUpdateDownload.ASSET_TAG_PREFIX)
        }?.removePrefix(AppUpdateDownload.ASSET_TAG_PREFIX)
        if (workAssetIdentity != null) {
            return workAssetIdentity.equals(AppUpdateDownload.assetIdentity(target), ignoreCase = true)
        }
        // WorkInfo intentionally exposes no inputData; don't mistake a legacy
        // same-version task for this APK when its asset identity is unknown.
        return target.assetDigest.isNullOrBlank() && target.assetSize <= 0 && target.assetUrl.isNullOrBlank()
    }

    private fun renderObservedDownloadWork() {
        val preferredTag = release?.tag ?: currentRelease?.tag
        val preferredRelease = release ?: currentRelease
        val matching = observedDownloadWorkInfos.filter { info ->
            preferredTag != null && (preferredRelease?.let { workMatchesRelease(info, it) } ?: false)
        }
        val info = matching.firstOrNull { it.state == WorkInfo.State.RUNNING }
            ?: matching.firstOrNull { it.state == WorkInfo.State.ENQUEUED }
            ?: matching.firstOrNull { it.state == WorkInfo.State.BLOCKED }
            ?: matching.lastOrNull()
            ?: if (preferredTag == null) observedDownloadWorkInfos.firstOrNull { !it.state.isFinished } else null
        if (info == null) {
            cancel.visibility = View.GONE
            return
        }
        val tag = workReleaseTag(info)
        when (info.state) {
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> {
                if (tag != null) {
                    status.text = "Đang chờ tải PiperOS Tool $tag"
                    progress.visibility = View.GONE
                    progressArtwork.visibility = View.GONE
                    action.visibility = View.GONE
                    cancel.visibility = View.VISIBLE
                }
            }
            WorkInfo.State.RUNNING -> {
                if (tag != null) {
                    val percent = info.progress.getInt(AppUpdateDownload.KEY_PERCENT, 0)
                    val bytes = info.progress.getLong(AppUpdateDownload.KEY_BYTES, 0L)
                    val total = info.progress.getLong(AppUpdateDownload.KEY_TOTAL, 0L)
                    progress.visibility = View.VISIBLE
                    progress.progress = percent
                    progressArtwork.visibility = View.VISIBLE
                    showDownloadArtwork(percent)
                    status.text = "Đang tải $percent% · ${bytes / (1024 * 1024)} / ${total / (1024 * 1024)} MB"
                    action.visibility = View.GONE
                    if (tag == currentRelease?.tag) {
                        reinstallCurrent.visibility = View.GONE
                    }
                    cancel.visibility = View.VISIBLE
                    deleteDownloaded.visibility = View.GONE
                }
            }
            WorkInfo.State.SUCCEEDED -> {
                cancel.visibility = View.GONE
                val path = info.outputData.getString(AppUpdateDownload.KEY_APK_PATH)
                val file = path?.let(::File)?.takeIf { it.isFile }
                val allowsSameVersion = info.outputData.getBoolean(AppUpdateDownload.KEY_ALLOW_SAME_VERSION, false)
                if (file != null && AppUpdateRepository.isDownloadedVersionInstallable(this, file, allowsSameVersion)) {
                    tag?.let { showDownloadedApk(file, it) }
                }
            }
            WorkInfo.State.FAILED -> {
                cancel.visibility = View.GONE
                val message = info.outputData.getString(AppUpdateDownload.KEY_ERROR)
                status.text = message ?: "Không thể tải hoặc xác minh APK. Hãy thử lại."
                reinstallCurrent.visibility = if (currentRelease?.assetUrl != null) View.VISIBLE else View.GONE
                release?.let { target -> setAction("Thử tải lại") { showInstallConfirmation(target) } }
            }
            WorkInfo.State.CANCELLED -> {
                cancel.visibility = View.GONE
                progress.visibility = View.GONE
                progressArtwork.visibility = View.GONE
                reinstallCurrent.visibility = if (currentRelease?.assetUrl != null) View.VISIBLE else View.GONE
                release?.let { target -> setAction("Tải xuống và cài đặt") { showInstallConfirmation(target) } }
            }
        }
    }

    private fun showDownloadedApk(file: File, tag: String) {
        downloadedApk = file
        progress.visibility = View.GONE
        cancel.visibility = View.GONE
        showVerificationArtwork(success = true)
        status.text = "APK $tag đã tải và xác minh · sẵn sàng cài đặt"
        setAction("Mở trình cài đặt") { launchInstaller() }
        deleteDownloaded.visibility = View.VISIBLE
        reinstallCurrent.visibility = if (currentRelease != null) View.VISIBLE else View.GONE
    }

    private fun confirmDeleteDownloaded() {
        val file = downloadedApk ?: release?.let { AppUpdateRepository.downloadedApk(this, it) }
        if (file == null || !file.exists()) {
            deleteDownloaded.visibility = View.GONE
            return
        }
        PiperDialog.showConfirm(
            context = this,
            title = "Xóa APK đã tải xuống?",
            message = "Tệp ${file.name} sẽ bị xóa khỏi bộ nhớ ứng dụng. Bạn có thể tải lại sau.",
            positiveLabel = "Xóa",
            negativeLabel = "Giữ lại",
            onConfirm = {
                val deleted = release?.let { AppUpdateRepository.deleteDownloadedApk(this, it) }
                    ?: file.delete()
                if (deleted) {
                    downloadedApk = null
                    deleteDownloaded.visibility = View.GONE
                    progressArtwork.visibility = View.GONE
                    release?.let { target -> setAction("Tải xuống và cài đặt") { showInstallConfirmation(target) } }
                    status.text = "Đã xóa APK đã tải xuống"
                } else {
                    showError("Không thể xóa APK đã tải xuống")
                }
            }
        )
    }

    private fun checkRelease() {
        if (checking) {
            status.text = "Đang kiểm tra danh sách bản phát hành trên GitHub…"
            setRefreshLoading(true)
            return
        }
        // The main update page is the official stable channel only. Beta/Preview
        // checks are run explicitly from their separate program cards.
        val channel = AppUpdateRepository.Channel.STABLE
        checking = true
        deleteDownloaded.visibility = View.GONE
        reinstallCurrent.visibility = View.GONE
        currentRelease = null
        setRefreshLoading(true)
        action.visibility = View.GONE
        otherReleases.visibility = View.GONE
        status.text = "Đang kết nối GitHub để kiểm tra bản ổn định…"
        lifecycleScope.launch {
            try {
                foundReleases = AppUpdateRepository.releases()
                val localName = AppVersion.name(this@AppUpdateActivity)
                currentRelease = foundReleases.firstOrNull {
                    it.tag.removePrefix("v").equals(localName.removePrefix("v"), ignoreCase = true)
                }?.takeIf { it.assetUrl != null }?.copy(allowSameVersionInstall = true)
                val mustInstallBaseline = AppUpdateRepository.needsRequiredMigration(localName)
                val found = if (mustInstallBaseline) {
                    AppUpdateRepository.requiredMigrationRelease(foundReleases, localName)
                } else {
                    AppUpdateRepository.nextRelease(foundReleases, localName, channel)
                }
                val latestEligible = foundReleases.lastOrNull { AppUpdateRepository.isEligible(it.tag, channel) }
                if (found == null) {
                    headline.text = "PiperOS Tool $localName"
                    published.text = latestEligible?.let { "${channelLabel(channel)} · bản mới nhất ${it.tag}" }.orEmpty()
                    if (mustInstallBaseline) {
                        headline.text = "Cần cài bản ${AppUpdateRepository.REQUIRED_BASELINE} trước"
                        description.text = "Bản ${AppUpdateRepository.REQUIRED_BASELINE} thiết lập nền tảng ký để cập nhật các phiên bản tiếp theo. Hãy cài đúng bản này trước; PiperOS sẽ mở khóa các bản mới hơn sau khi cập nhật xong."
                        status.text = "Không thể bỏ qua bước cập nhật bắt buộc này"
                    } else {
                        description.text = latestEligible?.let { readableNotes(it.description) } ?: "Chưa có bản phát hành cho kênh này."
                        status.text = "Bản hiện tại là bản mới nhất trong kênh ${channelLabel(channel)}"
                    }
                    reinstallCurrent.visibility = if (currentRelease != null) View.VISIBLE else View.GONE
                    release = null
                    action.visibility = View.GONE
                    return@launch
                }
                release = found
                headline.text = found.title
                published.text = "GitHub Releases · ${found.tag} · ${found.published}"
                val local = AppUpdateRepository.version(localName)
                val remote = AppUpdateRepository.version(found.tag)
                val installCandidate = local != null && remote != null &&
                    (remote > local || AppUpdateRepository.isStableChannelSwitch(found, localName, channel))
                if (installCandidate) {
                    description.text = readableNotes(found.description)
                    status.text = if (found.assetUrl == null) "${found.tag} chưa có APK để cài" else if (AppUpdateRepository.isStableChannelSwitch(found, localName, channel)) {
                        "Có thể chuyển từ ${AppUpdateRepository.channel(localName).let(::channelLabel)} sang kênh ổn định: ${found.tag}"
                    } else "Bước cập nhật kế tiếp: ${found.tag} · ${channelLabel(channel)}"
                    if (found.assetUrl != null) showSavedDownload(found)
                    otherReleases.visibility = if (!mustInstallBaseline && AppUpdateRepository.laterReleases(foundReleases, localName, channel).size > 1) View.VISIBLE else View.GONE
                } else {
                    if (remote != local) published.text = "Bản công khai gần nhất: ${found.tag}"
                    description.text = if (remote == local) readableNotes(found.description) else
                        "Bản ${AppVersion.name(this@AppUpdateActivity)} gồm các bản vá bảo mật thường xuyên."
                    headline.text = "PiperOS Tool ${AppVersion.name(this@AppUpdateActivity)}"
                    status.text = "Bản hiện tại là bản mới nhất"
                    action.visibility = View.GONE
                    reinstallCurrent.visibility = if (currentRelease != null) View.VISIBLE else View.GONE
                }
                if (installCandidate) reinstallCurrent.visibility = if (currentRelease != null) View.VISIBLE else View.GONE
            } catch (error: Exception) {
                headline.text = "Không kiểm tra được bản phát hành"
                description.text = "Không thể lấy thông tin từ GitHub. Kiểm tra kết nối mạng rồi thử lại."
                showError(error.message ?: "Lỗi kết nối không xác định")
                reinstallCurrent.visibility = View.GONE
                if (channel == AppUpdateRepository.Channel.STABLE) {
                    setAction("Kiểm tra lại") { checkRelease() }
                } else {
                    action.visibility = View.GONE
                }
            } finally {
                checking = false
                setRefreshLoading(false)
            }
        }
    }

    /** Checks SDK first and Services second, then offers only newer/missing companions. */
    private fun checkCompanionUpdates() {
        if (!::sdkComponentStatus.isInitialized || checkingComponents || installingComponent || isFinishing || isDestroyed) return
        checkingComponents = true
        sdkComponentAction.isEnabled = false
        servicesComponentAction.isEnabled = false
        sdkComponentStatus.text = "PiperOS SDK · đang kiểm tra bản mới…"
        servicesComponentStatus.text = "PiperOS Services · đang chờ kiểm tra"
        lifecycleScope.launch {
            try {
                val sdkRelease = PiperComponentReleaseRepository.latest(PiperComponent.SDK)
                PiperComponentReleaseRepository.ensureReleaseSupported(sdkRelease)
                componentReleases[PiperComponent.SDK] = sdkRelease
                val sdkHealth = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.piperos.services.sdk.PiperServicesSdk.checkSdkNow(this@AppUpdateActivity)
                }
                renderComponentUpdate(PiperComponent.SDK, sdkRelease,
                    forceRepair = !sdkHealth.available || !PiperComponentReleaseRepository.installedVersionSupported(this@AppUpdateActivity, PiperComponent.SDK))

                servicesComponentStatus.text = "PiperOS Services · đang kiểm tra bản mới…"
                val servicesRelease = PiperComponentReleaseRepository.latest(PiperComponent.SERVICES)
                PiperComponentReleaseRepository.ensureReleaseSupported(servicesRelease)
                componentReleases[PiperComponent.SERVICES] = servicesRelease
                val servicesHealth = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.piperos.services.sdk.PiperServicesSdk.checkNow(this@AppUpdateActivity)
                }
                renderComponentUpdate(PiperComponent.SERVICES, servicesRelease,
                    forceRepair = !servicesHealth.available || !PiperComponentReleaseRepository.installedVersionSupported(this@AppUpdateActivity, PiperComponent.SERVICES))
                findViewById<TextView>(R.id.updateComponentsNote).text = getString(R.string.component_compatibility_note)
            } catch (error: Exception) {
                val target = if (componentReleases[PiperComponent.SDK] == null) {
                    sdkComponentStatus.text = "PiperOS SDK · ${error.message ?: "không kiểm tra được"}"
                    sdkComponentAction.text = "Thử lại"
                    PiperComponent.SDK
                } else {
                    servicesComponentStatus.text = "PiperOS Services · ${error.message ?: "không kiểm tra được"}"
                    servicesComponentAction.text = "Thử lại"
                    PiperComponent.SERVICES
                }
                val button = if (target == PiperComponent.SDK) sdkComponentAction else servicesComponentAction
                button.isEnabled = true
                button.setOnClickListener { checkCompanionUpdates() }
            } finally {
                checkingComponents = false
            }
        }
    }

    private fun renderComponentUpdate(component: PiperComponent, latest: PiperComponentRelease, forceRepair: Boolean = false) {
        val installed = PiperComponentReleaseRepository.installed(this, component)
        val installedName = installed?.versionName?.takeIf { it.isNotBlank() }
        val localVersion = installedName?.let(AppUpdateRepository::version)
        val remoteVersion = AppUpdateRepository.version(latest.tag)
        val minimumVersion = AppUpdateRepository.version(component.minimumReleaseVersion)
        val releaseSupported = remoteVersion != null && (minimumVersion == null || remoteVersion >= minimumVersion)
        val remoteIsNewer = if (localVersion == null) true else remoteVersion?.let { it > localVersion } ?: false
        val updateAvailable = releaseSupported && (installed == null || forceRepair || remoteIsNewer)
        val statusView = if (component == PiperComponent.SDK) sdkComponentStatus else servicesComponentStatus
        val button = if (component == PiperComponent.SDK) sdkComponentAction else servicesComponentAction
        statusView.text = when {
            !releaseSupported -> "${component.label} · GitHub chưa có bản tương thích"
            installed == null -> "${component.label} · chưa cài · có ${latest.tag}"
            forceRepair -> "${component.label} · chưa phản hồi · bản cài ${latest.tag}"
            updateAvailable -> "${component.label} · ${installedName ?: "đã cài"} → ${latest.tag}"
            else -> "${component.label} · ${installedName ?: "đã cài"} · mới nhất"
        }
        button.text = when {
            !releaseSupported -> "Chưa có bản"
            installed == null -> "Cài đặt"
            forceRepair -> "Sửa"
            updateAvailable -> "Cập nhật"
            else -> "Mới nhất"
        }
        button.isEnabled = updateAvailable
        button.setOnClickListener { installComponent(component) }
    }

    private fun installComponent(component: PiperComponent) {
        val target = componentReleases[component]
        if (target == null) {
            checkCompanionUpdates()
            showError("Đang lấy thông tin bản phát hành ${component.label}.")
            return
        }
        if (installingComponent) return
        installingComponent = true
        val statusView = if (component == PiperComponent.SDK) sdkComponentStatus else servicesComponentStatus
        val button = if (component == PiperComponent.SDK) sdkComponentAction else servicesComponentAction
        button.isEnabled = false
        lifecycleScope.launch {
            try {
                statusView.text = "${component.label} · đang tải ${target.tag}…"
                val file = PiperComponentReleaseRepository.download(this@AppUpdateActivity, target) { bytes, total ->
                    runOnUiThread {
                        statusView.text = "${component.label} · tải ${((bytes * 100) / total).coerceAtMost(100)}%"
                    }
                }
                val packageInfo = PiperComponentReleaseRepository.inspectCompatibleApk(this@AppUpdateActivity, file, component)
                PiperComponentReleaseRepository.ensureReleaseVersion(target, packageInfo)
                val installed = PiperComponentReleaseRepository.installed(this@AppUpdateActivity, component)
                if (installed != null && packageInfo.versionCode < PiperComponentReleaseRepository.installedVersionCode(installed)) {
                    throw IllegalStateException("Bản APK ${component.label} cũ hơn bản đang cài.")
                }
                pendingComponentFile = file
                statusView.text = "${component.label} · package/API phù hợp · Android sẽ xác minh chữ ký khi cài"
                if (!packageManager.canRequestPackageInstalls()) {
                    componentInstallPending = true
                    unknownSources.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                } else launchComponentInstaller()
            } catch (error: Exception) {
                installingComponent = false
                button.isEnabled = true
                statusView.text = "${component.label} · ${error.message ?: "không thể cài"}"
                showError(error.message ?: "Không thể tải hoặc cài ${component.label}")
            }
        }
    }

    private fun launchComponentInstaller() {
        val file = pendingComponentFile ?: run { installingComponent = false; return }
        if (!packageManager.canRequestPackageInstalls()) {
            installingComponent = false
            showError(getString(R.string.component_install_permission_needed))
            return
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        componentInstallResult.launch(Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            data = uri
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_RETURN_RESULT, true)
        })
    }

    private fun showSavedDownload(target: AppRelease) {
        val info = observedDownloadWorkInfos.lastOrNull {
            workMatchesRelease(it, target) && !it.state.isFinished
        } ?: observedDownloadWorkInfos.lastOrNull { workMatchesRelease(it, target) }
        val activeTag = info?.let(::workReleaseTag)
        if (info != null && !info.state.isFinished && activeTag == target.tag) {
            renderObservedDownloadWork()
            return
        }
        cancel.visibility = View.GONE
        progress.visibility = View.GONE
        progressArtwork.visibility = View.GONE
        val file = AppUpdateRepository.downloadedApk(this, target)
        if (!file.isFile) {
            deleteDownloaded.visibility = View.GONE
            setAction("Tải xuống và cài đặt") { showInstallConfirmation(target) }
            return
        }
        lifecycleScope.launch {
            try {
                withContext(kotlinx.coroutines.Dispatchers.IO) {
                    AppUpdateRepository.verifyDownloadedApk(this@AppUpdateActivity, target, file)
                }
                if (release?.tag == target.tag) showDownloadedApk(file, target.tag)
            } catch (_: Exception) {
                AppUpdateRepository.deleteDownloadedApk(this@AppUpdateActivity, target)
                if (release?.tag == target.tag) {
                    setAction("Tải xuống và cài đặt") { showInstallConfirmation(target) }
                    deleteDownloaded.visibility = View.GONE
                }
            }
        }
    }

    private fun channelLabel(channel: AppUpdateRepository.Channel) = when (channel) {
        AppUpdateRepository.Channel.STABLE -> "Ổn định"
        AppUpdateRepository.Channel.BETA -> "BETA"
        AppUpdateRepository.Channel.PREVIEW -> "PREVIEW"
    }

    private fun showUpdateSettingsMenu() {
        if (programDrawer?.isShowing == true) return
        programCards.clear()
        val root = layoutInflater.inflate(R.layout.activity_update_program_drawer, null, false)
        val panel = root.findViewById<LinearLayout>(R.id.updateProgramPanel)
        val scrim = root.findViewById<View>(R.id.updateProgramScrim)
        val cards = root.findViewById<LinearLayout>(R.id.updateProgramCards)
        val accent = PiperModernUi.accentColor(this)
        val surface = PiperModernUi.dialogSurfaceColor(this)
        val paleAccent = ColorUtils.blendARGB(surface, accent, if (PiperModernUi.isDark(this)) 0.24f else 0.12f)
        val radius = dp(24).toFloat()
        panel.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(surface)
            cornerRadii = floatArrayOf(radius, radius, 0f, 0f, 0f, 0f, radius, radius)
            setStroke(dp(1), PiperModernUi.borderColor(this@AppUpdateActivity))
        }
        root.findViewById<TextView>(R.id.updateProgramTitle).setTextColor(PiperModernUi.textColor(this))
        root.findViewById<TextView>(R.id.updateProgramSubtitle).setTextColor(PiperModernUi.secondaryTextColor(this))
        root.findViewById<TextView>(R.id.updateProgramTermsHint).setTextColor(PiperModernUi.secondaryTextColor(this))
        root.findViewById<TextView>(R.id.updateProgramDailyNote).setTextColor(PiperModernUi.secondaryTextColor(this))
        root.findViewById<ImageView>(R.id.updateProgramClose).imageTintList =
            ColorStateList.valueOf(PiperModernUi.secondaryTextColor(this))
        val beta = createProgramCard(AppUpdateRepository.Channel.BETA, cards, paleAccent)
        val preview = createProgramCard(AppUpdateRepository.Channel.PREVIEW, cards, paleAccent)
        programCards[beta.channel] = beta
        programCards[preview.channel] = preview

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(root)
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        programDrawer = dialog
        programDrawerPanel = panel

        val close = { dismissUpdateProgramDrawer() }
        scrim.setOnClickListener { close() }
        root.findViewById<View>(R.id.updateProgramClose).setOnClickListener { close() }
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                close()
                true
            } else false
        }
        dialog.setOnDismissListener {
            programCards.values.forEach { it.spinner?.cancel() }
            programCards.clear()
            programDrawer = null
            programDrawerPanel = null
        }
        beta.checkButton.setOnClickListener {
            chooseProgramChannel(beta.channel) { runProgramCheck(beta.channel) }
        }
        preview.checkButton.setOnClickListener {
            chooseProgramChannel(preview.channel) { runProgramCheck(preview.channel) }
        }
        refreshProgramCards()

        dialog.show()
        val panelWidth = (resources.displayMetrics.widthPixels - dp(12)).coerceAtLeast(dp(280)).coerceAtMost(dp(440))
        panel.layoutParams = android.widget.FrameLayout.LayoutParams(
            panelWidth,
            ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.END
        )
        PiperAutoFont.apply(root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setGravity(Gravity.END)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        panel.post {
            panel.translationX = panel.width.toFloat()
            panel.animate().translationX(0f).setDuration(250L).start()
        }
    }

    private var programDrawerPanel: View? = null

    private fun dismissUpdateProgramDrawer(after: (() -> Unit)? = null) {
        val dialog = programDrawer ?: run { after?.invoke(); return }
        val panel = programDrawerPanel
        if (panel == null || !dialog.isShowing) {
            dialog.dismiss()
            after?.invoke()
            return
        }
        panel.animate().cancel()
        panel.animate().translationX(panel.width.toFloat()).setDuration(210L).withEndAction {
            dialog.dismiss()
            after?.invoke()
        }.start()
    }

    private fun createProgramCard(
        channel: AppUpdateRepository.Channel,
        container: LinearLayout,
        paleAccent: Int
    ): ProgramCardViews {
        val root = layoutInflater.inflate(R.layout.item_update_program_channel, container, false)
        container.addView(root)
        val card = root.findViewById<MaterialCardView>(R.id.programChannelCard)
        val iconContainer = root.findViewById<View>(R.id.programChannelIconContainer)
        val icon = root.findViewById<ImageView>(R.id.programChannelIcon)
        val badge = root.findViewById<View>(R.id.programChannelBadge)
        val badgeIcon = root.findViewById<ImageView>(R.id.programChannelBadgeIcon)
        val badgeText = root.findViewById<TextView>(R.id.programChannelBadgeText)
        val description = root.findViewById<TextView>(R.id.programChannelDescription)
        val status = root.findViewById<TextView>(R.id.programChannelStatus)
        val loading = root.findViewById<ImageView>(R.id.programChannelLoading)
        val checkButton = root.findViewById<MaterialButton>(R.id.programChannelCheckButton)
        val whatsNew = root.findViewById<TextView>(R.id.programChannelWhatsNew)
        val accent = PiperModernUi.accentColor(this)
        val surface = PiperModernUi.dialogSurfaceColor(this)
        card.setCardBackgroundColor(surface)
        card.strokeColor = PiperModernUi.borderColor(this)
        card.strokeWidth = dp(1)
        iconContainer.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(paleAccent)
            cornerRadius = dp(16).toFloat()
        }
        icon.setImageResource(if (channel == AppUpdateRepository.Channel.BETA) R.drawable.icon_beta else R.drawable.update_preview)
        icon.imageTintList = if (channel == AppUpdateRepository.Channel.BETA) null else ColorStateList.valueOf(accent)
        badge.background = if (channel == AppUpdateRepository.Channel.BETA) {
            ContextCompat.getDrawable(this, R.drawable.bg_feature_beta_pill)
        } else GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(paleAccent)
            cornerRadius = dp(100).toFloat()
            setStroke(dp(1), ColorUtils.setAlphaComponent(accent, 65))
        }
        badgeIcon.visibility = if (channel == AppUpdateRepository.Channel.BETA) View.VISIBLE else View.GONE
        if (channel == AppUpdateRepository.Channel.BETA) badgeIcon.setImageResource(R.drawable.icon_beta)
        badgeText.text = if (channel == AppUpdateRepository.Channel.BETA) "BETA" else "PREVIEW"
        badgeText.setTextColor(if (channel == AppUpdateRepository.Channel.BETA) Color.rgb(20, 124, 96) else accent)
        root.findViewById<TextView>(R.id.programChannelTitle).apply {
            text = if (channel == AppUpdateRepository.Channel.BETA) "Bản Beta" else "Bản Preview / PRE"
            setTextColor(PiperModernUi.textColor(this@AppUpdateActivity))
        }
        description.text = if (channel == AppUpdateRepository.Channel.BETA) {
            "Bản thử nghiệm các tính năng mới; có thể còn lỗi. Kênh này nhận bản ổn định và Beta."
        } else {
            "Bản phát triển sớm, có thể chưa ổn định. Kênh này nhận bản ổn định, Beta và Preview."
        }
        description.setTextColor(PiperModernUi.secondaryTextColor(this))
        status.setTextColor(PiperModernUi.secondaryTextColor(this))
        loading.setImageResource(R.drawable.update_load)
        loading.imageTintList = ColorStateList.valueOf(accent)
        checkButton.backgroundTintList = ColorStateList.valueOf(accent)
        checkButton.setTextColor(PiperModernUi.onAccentColor(this))
        whatsNew.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(paleAccent)
            cornerRadius = dp(100).toFloat()
            setStroke(dp(1), ColorUtils.setAlphaComponent(accent, 70))
        }
        whatsNew.setTextColor(accent)
        return ProgramCardViews(channel, root, iconContainer, icon, badge, badgeIcon, badgeText,
            description, status, loading, checkButton, whatsNew)
    }

    private fun chooseProgramChannel(channel: AppUpdateRepository.Channel, onReady: () -> Unit) {
        if (updatePreferences.getBoolean("update_terms_accepted", false)) {
            onReady()
            return
        }
        requestProgramTerms(channel, onReady)
    }

    private fun requestProgramTerms(channel: AppUpdateRepository.Channel, onAccepted: () -> Unit) {
        PiperDialog.showCustom(
            context = this,
            title = "Điều khoản ${channelLabel(channel)}",
            message = "Beta là bản thử nghiệm có thể còn lỗi. Preview / PRE là bản phát triển sớm và có thể kém ổn định hơn. Hãy sao lưu dữ liệu trước khi cài. Nút kiểm tra chỉ tìm bản phát hành thuộc kênh bạn chọn; ứng dụng không tự cài đặt hoặc hạ cấp bản đang dùng.",
            positiveLabel = "Đồng ý",
            negativeLabel = "Hủy",
            onPositive = {
                updatePreferences.edit().putBoolean("update_terms_accepted", true).apply()
                onAccepted()
                true
            }
        )
    }

    private fun programSnapshotKey(channel: AppUpdateRepository.Channel) = "program_check_${channel.name.lowercase()}"
    private fun todayKey() = LocalDate.now().toString()

    private fun releaseToJson(release: AppRelease?): JSONObject? = release?.let {
        JSONObject().apply {
            put("tag", it.tag)
            put("title", it.title)
            put("description", it.description)
            put("published", it.published)
            put("assetUrl", it.assetUrl ?: JSONObject.NULL)
            put("assetSize", it.assetSize)
            put("assetDigest", it.assetDigest ?: JSONObject.NULL)
            put("allowSameVersionInstall", it.allowSameVersionInstall)
            put("v4SignatureUrl", it.v4SignatureUrl ?: JSONObject.NULL)
            put("v4SignatureSize", it.v4SignatureSize)
            put("v4SignatureDigest", it.v4SignatureDigest ?: JSONObject.NULL)
        }
    }

    private fun releaseFromJson(json: JSONObject?): AppRelease? = json?.let {
        AppRelease(
            tag = it.optString("tag"),
            title = it.optString("title"),
            description = it.optString("description"),
            published = it.optString("published"),
            assetUrl = it.optString("assetUrl").takeUnless { value -> value.isBlank() || value == "null" },
            assetSize = it.optLong("assetSize"),
            assetDigest = it.optString("assetDigest").takeUnless { value -> value.isBlank() || value == "null" },
            allowSameVersionInstall = it.optBoolean("allowSameVersionInstall", false),
            v4SignatureUrl = it.optString("v4SignatureUrl").takeUnless { value -> value.isBlank() || value == "null" },
            v4SignatureSize = it.optLong("v4SignatureSize"),
            v4SignatureDigest = it.optString("v4SignatureDigest").takeUnless { value -> value.isBlank() || value == "null" }
        ).takeIf { release -> release.tag.isNotBlank() }
    }

    private fun saveProgramSnapshot(
        channel: AppUpdateRepository.Channel,
        checking: Boolean,
        found: AppRelease? = null,
        latest: AppRelease? = null,
        error: String? = null
    ) {
        val snapshot = JSONObject().apply {
            put("day", todayKey())
            put("checking", checking)
            put("found", releaseToJson(found) ?: JSONObject.NULL)
            put("latest", releaseToJson(latest) ?: JSONObject.NULL)
            put("error", error ?: JSONObject.NULL)
        }
        updatePreferences.edit().putString(programSnapshotKey(channel), snapshot.toString()).apply()
    }

    private fun readProgramSnapshot(channel: AppUpdateRepository.Channel): ProgramSnapshot? {
        val raw = updatePreferences.getString(programSnapshotKey(channel), null) ?: return null
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (json.optString("day") != todayKey()) return null
        return ProgramSnapshot(
            checkedToday = true,
            checking = json.optBoolean("checking", false),
            found = if (json.isNull("found")) null else releaseFromJson(json.optJSONObject("found")),
            latest = if (json.isNull("latest")) null else releaseFromJson(json.optJSONObject("latest")),
            error = json.optString("error").takeUnless { it.isBlank() || it == "null" }
        )
    }

    private fun refreshProgramCards() {
        programCards.values.forEach { renderProgramCard(it, readProgramSnapshot(it.channel)) }
    }

    private fun renderProgramCard(card: ProgramCardViews, snapshot: ProgramSnapshot?) {
        card.spinner?.cancel()
        card.spinner = null
        card.loading.visibility = View.GONE
        card.whatsNew.visibility = View.GONE
        card.checkButton.isEnabled = true
        card.checkButton.alpha = 1f
        card.checkButton.text = "Kiểm tra cập nhật"
        card.checkButton.setOnClickListener { chooseProgramChannel(card.channel) { runProgramCheck(card.channel) } }
        when {
            snapshot == null -> {
                card.status.text = "Chưa kiểm tra hôm nay."
            }
            snapshot.checking -> {
                val isRunning = card.channel in runningProgramChecks ||
                    (checking && AppUpdateRepository.selectedChannel(updatePreferences) == card.channel)
                card.status.text = if (isRunning) {
                    "Đang kiểm tra. Lượt kiểm tra hôm nay đã được sử dụng."
                } else {
                    "Lượt kiểm tra hôm nay đã dùng; kết quả chưa lưu. Hãy kiểm tra lại vào ngày mai."
                }
                card.loading.visibility = if (isRunning) View.VISIBLE else View.GONE
                card.checkButton.text = if (isRunning) "Đang kiểm tra" else "Đã kiểm tra hôm nay"
                card.checkButton.isEnabled = false
                if (isRunning) {
                    card.spinner = ObjectAnimator.ofFloat(card.loading, View.ROTATION, 0f, 360f).apply {
                        duration = 850
                        repeatCount = ObjectAnimator.INFINITE
                        start()
                    }
                }
            }
            snapshot.found != null -> {
                val target = snapshot.found
                card.status.text = "Có bản mới: ${target.tag}"
                card.checkButton.text = "Xem chi tiết"
                card.checkButton.setOnClickListener {
                    dismissUpdateProgramDrawer {
                        if (foundReleases.none { it.tag.equals(target.tag, true) }) foundReleases = listOf(target)
                        selectRelease(target)
                    }
                }
            }
            snapshot.error != null -> {
                card.status.text = "Không kiểm tra được hôm nay: ${snapshot.error}"
                card.checkButton.text = "Đã kiểm tra hôm nay"
                card.checkButton.isEnabled = false
                card.checkButton.alpha = 0.72f
            }
            snapshot.latest != null -> {
                val latest = snapshot.latest
                card.status.text = "Đây là phiên bản mới nhất trong kênh ${channelLabel(card.channel)}."
                card.checkButton.text = "Đã kiểm tra hôm nay"
                card.checkButton.isEnabled = false
                card.checkButton.alpha = 0.72f
                card.whatsNew.text = "${latest.tag}  ·  Có gì mới"
                card.whatsNew.visibility = View.VISIBLE
                card.whatsNew.setOnClickListener { openReleasePage(latest.tag) }
            }
            else -> {
                card.status.text = "Hôm nay chưa có bản phát hành thuộc kênh này."
                card.checkButton.text = "Đã kiểm tra hôm nay"
                card.checkButton.isEnabled = false
                card.checkButton.alpha = 0.72f
            }
        }
    }

    private fun runProgramCheck(channel: AppUpdateRepository.Channel) {
        val cached = readProgramSnapshot(channel)
        if (cached != null) {
            renderProgramCard(programCards.getValue(channel), cached)
            return
        }
        saveProgramSnapshot(channel, checking = true)
        runningProgramChecks += channel
        refreshProgramCards()
        lifecycleScope.launch {
            try {
                val releases = AppUpdateRepository.releases()
                foundReleases = releases
                val current = AppVersion.name(this@AppUpdateActivity)
                val found = if (AppUpdateRepository.needsRequiredMigration(current)) {
                    AppUpdateRepository.requiredMigrationRelease(releases, current)
                } else AppUpdateRepository.nextRelease(releases, current, channel)
                val latest = releases.lastOrNull { AppUpdateRepository.isEligible(it.tag, channel) }
                saveProgramSnapshot(channel, checking = false, found = found, latest = latest)
            } catch (error: Exception) {
                saveProgramSnapshot(channel, checking = false, error = error.message ?: "Lỗi kết nối")
            } finally {
                runningProgramChecks -= channel
            }
            refreshProgramCards()
        }
    }

    private fun openReleasePage(tag: String) {
        val uri = Uri.parse("https://github.com/Phi574/PiperOSTool-Android/releases/tag/${Uri.encode(tag)}")
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            .onFailure { showError("Không mở được trang GitHub Releases: ${it.message}") }
    }

    private fun renderUpdateSnapshot(channel: AppUpdateRepository.Channel, snapshot: ProgramSnapshot) {
        setRefreshLoading(false)
        otherReleases.visibility = View.GONE
        cancel.visibility = View.GONE
        deleteDownloaded.visibility = View.GONE
        progress.visibility = View.GONE
        progressArtwork.visibility = View.GONE
        when {
            snapshot.checking -> {
                val isRunning = channel in runningProgramChecks || checking
                headline.text = if (isRunning) "Đang kiểm tra ${channelLabel(channel)}" else "Đã dùng lượt kiểm tra hôm nay"
                published.text = "Lượt kiểm tra hôm nay đã được sử dụng"
                description.text = if (isRunning) {
                    "Đang lấy danh sách phát hành. Hãy mở lại trang cập nhật sau ít phút để xem kết quả."
                } else {
                    "Kết quả lần kiểm tra hôm nay chưa được lưu. Hãy thử lại vào ngày mai."
                }
                status.text = if (isRunning) "Đang kiểm tra" else "Chưa có kết quả lưu cho hôm nay"
                release = null
                action.visibility = View.GONE
            }
            snapshot.found != null -> {
                val target = snapshot.found
                release = target
                headline.text = target.title
                published.text = "GitHub Releases · ${target.tag} · ${target.published}"
                description.text = readableNotes(target.description)
                status.text = if (target.assetUrl == null) "${target.tag} chưa có APK để cài" else "Bản cập nhật ${target.tag} · ${channelLabel(channel)}"
                if (target.assetUrl == null) action.visibility = View.GONE else showSavedDownload(target)
            }
            snapshot.error != null -> {
                headline.text = "Không kiểm tra được bản phát hành"
                published.text = "${channelLabel(channel)} · đã dùng lượt kiểm tra hôm nay"
                description.text = "Kiểm tra kết nối mạng rồi thử lại vào ngày mai."
                status.text = snapshot.error
                release = null
                action.visibility = View.GONE
            }
            else -> {
                val latest = snapshot.latest
                release = null
                headline.text = "PiperOS Tool ${AppVersion.name(this)}"
                published.text = latest?.let { "${channelLabel(channel)} · bản mới nhất ${it.tag}" }.orEmpty()
                description.text = latest?.let { readableNotes(it.description) } ?: "Chưa có bản phát hành cho kênh này."
                status.text = "Đây là phiên bản mới nhất trong kênh ${channelLabel(channel)}"
                action.visibility = View.GONE
            }
        }
        refreshProgramCards()
    }

    private fun showOtherReleases() {
        val channel = AppUpdateRepository.Channel.STABLE
        val candidates = AppUpdateRepository.laterReleases(foundReleases, AppVersion.name(this), channel)
        if (candidates.isEmpty()) return
        val next = AppUpdateRepository.nextRelease(foundReleases, AppVersion.name(this), channel)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var releasesDialog: Dialog? = null
        candidates.forEach { candidate ->
            val row = TextView(this).apply {
                text = "${candidate.tag} · ${channelLabel(AppUpdateRepository.channel(candidate.tag))}"
                textSize = 15f
                setTextColor(PiperModernUi.textColor(this@AppUpdateActivity))
                setPadding(dp(14), dp(13), dp(14), dp(13))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    releasesDialog?.dismiss()
                    if (candidate.tag.equals(next?.tag, ignoreCase = true)) {
                        selectRelease(candidate)
                    } else {
                        PiperDialog.showConfirm(
                            context = this@AppUpdateActivity,
                            title = "Cập nhật không tuần tự",
                            message = "Cài ${candidate.tag} trực tiếp có thể gây lỗi ở một số phiên bản hoặc điện thoại. Bạn có thể bỏ qua các bản trung gian. Tiếp tục?",
                            positiveLabel = "Tiếp tục",
                            onConfirm = { selectRelease(candidate) }
                        )
                    }
                }
            }
            list.addView(row)
            if (candidate != candidates.last()) list.addView(View(this).apply {
                setBackgroundColor(PiperModernUi.borderColor(this@AppUpdateActivity))
            }, LinearLayout.LayoutParams(-1, dp(1)))
        }
        val scroll = ScrollView(this).apply { addView(list) }
        releasesDialog = PiperDialog.showCustom(
            context = this,
            title = "Các bản cập nhật khác",
            content = scroll,
            positiveLabel = "Đóng",
            negativeLabel = null,
            onPositive = { true }
        )
    }

    private fun selectRelease(selected: AppRelease) {
        if (AppUpdateRepository.needsRequiredMigration(AppVersion.name(this)) &&
            AppUpdateRepository.version(selected.tag) != AppUpdateRepository.version(AppUpdateRepository.REQUIRED_BASELINE)
        ) {
            showError("Bạn cần cài ${AppUpdateRepository.REQUIRED_BASELINE} trước khi chọn bản mới hơn")
            return
        }
        release = selected
        otherReleases.visibility = View.GONE
        headline.text = selected.title
        published.text = "GitHub Releases · ${selected.tag} · ${selected.published}"
        description.text = readableNotes(selected.description)
        if (selected.assetUrl == null) {
            status.text = "Bản ${selected.tag} chưa có APK để tải xuống"
            action.visibility = View.GONE
            cancel.visibility = View.GONE
            deleteDownloaded.visibility = View.GONE
        } else {
            status.text = "Đã chọn cập nhật lên ${selected.tag}"
            showSavedDownload(selected)
        }
    }

    private fun showInstallConfirmation(target: AppRelease) {
        PiperDialog.showConfirm(
            context = this,
            title = "Tải bản ${target.tag}?",
            message = "Tệp APK sẽ được tải nền và lưu lại trong PiperOS. Bạn có thể rời màn hình này hoặc quay lại sau; chỉ vuốt tắt PiperOS khỏi màn đa nhiệm mới dừng tiến trình nền. Hãy sao lưu dữ liệu quan trọng trước khi cài.",
            positiveLabel = "Tải xuống",
            negativeLabel = "Hủy",
            onConfirm = { beginDownload(target) }
        )
    }

    private fun showCurrentReleaseRedownloadConfirmation(target: AppRelease) {
        PiperDialog.showConfirm(
            context = this,
            title = getString(R.string.update_reinstall_title, target.tag),
            message = getString(R.string.update_reinstall_message),
            positiveLabel = getString(R.string.update_reinstall_action),
            negativeLabel = getString(android.R.string.cancel),
            onConfirm = {
                reinstallCurrent.isEnabled = false
                status.text = getString(R.string.update_reinstall_fetching)
                lifecycleScope.launch {
                    try {
                        val latest = AppUpdateRepository.releases().firstOrNull {
                            it.tag.equals(target.tag, ignoreCase = true)
                        } ?: throw java.io.IOException("Không tìm thấy bản ${target.tag} trên GitHub")
                        if (latest.assetUrl == null) throw java.io.IOException("Bản ${target.tag} chưa có APK")
                        if (!AppUpdateRepository.deleteDownloadedApksForTag(this@AppUpdateActivity, latest.tag)) {
                            throw java.io.IOException("Không xóa được APK cũ đã tải")
                        }
                        currentRelease = latest.copy(allowSameVersionInstall = true)
                        beginDownload(currentRelease!!)
                    } catch (error: Exception) {
                        showError(error.message ?: getString(R.string.update_reinstall_failed))
                        reinstallCurrent.visibility = if (currentRelease?.assetUrl != null) View.VISIBLE else View.GONE
                    } finally {
                        reinstallCurrent.isEnabled = true
                    }
                }
            }
        )
    }

    private fun beginDownload(target: AppRelease) {
        if (dependencyCheckRunning) return
        dependencyCheckRunning = true
        status.text = getString(R.string.update_services_required)
        lifecycleScope.launch {
            val health = withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.piperos.services.sdk.PiperServicesSdk.checkNow(this@AppUpdateActivity)
            }
            dependencyCheckRunning = false
            if (!health.available) {
                showError(getString(R.string.update_services_required))
                return@launch
            }
            enqueueDownloadThroughServices(target)
        }
    }

    private fun enqueueDownloadThroughServices(target: AppRelease) {
        downloadedApk = null
        release = target
        log.text = ""
        currentArtwork = 0
        logToggle.visibility = View.VISIBLE
        progress.visibility = View.VISIBLE
        progress.progress = 0
        showDownloadArtwork(0)
        cancel.visibility = View.VISIBLE
        deleteDownloaded.visibility = View.GONE
        action.visibility = View.GONE
        reinstallCurrent.visibility = View.GONE
        otherReleases.visibility = View.GONE
        appendLog("Đã xếp tải nền ${target.tag} từ GitHub Releases")
        appendLog("Tệp sẽ được giữ lại trong ứng dụng sau khi tải xong")
        AppUpdateDownload.enqueue(this, target) { accepted, error ->
            if (!accepted && !isFinishing && !isDestroyed) {
                progress.visibility = View.GONE
                cancel.visibility = View.GONE
                progressArtwork.visibility = View.GONE
                showError(error ?: getString(R.string.update_services_required))
                setAction("Tải xuống và cài đặt") { showInstallConfirmation(target) }
            }
        }
    }

    private fun cancelDownload() {
        val target = release ?: currentRelease ?: return
        AppUpdateDownload.cancel(this, target)
        cancel.visibility = View.GONE
        progress.visibility = View.GONE
        progressArtwork.visibility = View.GONE
        release?.let { target -> setAction("Tải xuống và cài đặt") { showInstallConfirmation(target) } }
    }

    private fun showDownloadArtwork(percent: Int) {
        val resource = when {
            percent >= 100 -> R.drawable.loading_100
            percent >= 90 -> R.drawable.loading_90
            percent >= 80 -> R.drawable.loading_80
            percent >= 75 -> R.drawable.loading_75
            percent >= 70 -> R.drawable.loading_70
            percent >= 60 -> R.drawable.loading_60
            percent >= 50 -> R.drawable.loading_50
            percent >= 40 -> R.drawable.loading_40
            percent >= 30 -> R.drawable.loading_30
            percent >= 25 -> R.drawable.loading_25
            percent >= 20 -> R.drawable.loading_20
            else -> R.drawable.loading_10
        }
        if (currentArtwork != resource) {
            progressArtwork.setImageResource(resource)
            currentArtwork = resource
        }
        progressArtwork.imageTintList = android.content.res.ColorStateList.valueOf(
            PiperModernUi.accentColor(this)
        )
        progressArtwork.visibility = View.VISIBLE
    }

    private fun showVerificationArtwork(success: Boolean) {
        val resource = if (success) R.drawable.very else R.drawable.no_very
        progressArtwork.setImageResource(resource)
        progressArtwork.imageTintList = android.content.res.ColorStateList.valueOf(
            if (success) Color.rgb(69, 211, 135) else Color.rgb(248, 86, 86)
        )
        progressArtwork.visibility = View.VISIBLE
        currentArtwork = resource
    }

    private fun launchInstaller() {
        if (installerDependencyCheckRunning) return
        installerDependencyCheckRunning = true
        lifecycleScope.launch {
            val health = withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.piperos.services.sdk.PiperServicesSdk.checkNow(this@AppUpdateActivity)
            }
            installerDependencyCheckRunning = false
            if (!health.available) {
                showError(getString(R.string.update_services_required))
                return@launch
            }
            launchInstallerAfterDependencyCheck()
        }
    }

    private fun launchInstallerAfterDependencyCheck() {
        val file = downloadedApk ?: return
        if (!file.isFile) {
            showError("APK đã tải không còn trong bộ nhớ ứng dụng. Hãy tải lại.")
            return
        }
        if (!packageManager.canRequestPackageInstalls()) {
            installerPending = true
            status.text = "Cần cho phép PiperOS Tool cài ứng dụng từ nguồn này"
            try {
                unknownSources.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName")))
            } catch (error: Exception) {
                installerPending = false
                showError("Không mở được quyền cài ứng dụng trên ROM này. Hãy cấp quyền 'Cài ứng dụng không rõ nguồn gốc' cho PiperOS Tool trong Cài đặt: ${error.message}")
            }
            return
        }
        if (installVerificationRunning) return
        val target = release
        if (target == null) {
            showError("Không xác định được bản phát hành để kiểm tra chữ ký. Hãy kiểm tra cập nhật lại.")
            return
        }
        installVerificationRunning = true
        action.isEnabled = false
        status.text = "Đang kiểm tra chữ ký V1, V2, V3, V3.1, V3.2 và V4 (nếu có) trước khi cài…"
        lifecycleScope.launch {
            try {
                withContext(kotlinx.coroutines.Dispatchers.IO) {
                    AppUpdateRepository.verifyDownloadedApk(this@AppUpdateActivity, target, file)
                }
                openVerifiedInstaller(file)
            } catch (error: Exception) {
                showError("Không thể cài bản cập nhật: ${error.message ?: "kiểm tra chữ ký thất bại"}")
                setAction("Kiểm tra lại và cài đặt") { launchInstaller() }
            } finally {
                installVerificationRunning = false
                action.isEnabled = true
            }
        }
    }

    private fun openVerifiedInstaller(file: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        appendLog("Mở trình cài cho ${release?.tag ?: file.name}: ${file.name}")
        val install = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            data = uri
            clipData = ClipData.newRawUri("PiperOS update", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(install)
            appendLog("Đã chuyển APK cho trình cài đặt hệ thống")
        } catch (error: Exception) {
            appendLog("Trình cài đặt mặc định không mở được: ${error.message}")
            try {
                val view = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    clipData = ClipData.newRawUri("PiperOS update", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(view, "Chọn trình cài đặt APK"))
                appendLog("Đã mở lựa chọn trình cài đặt APK")
            } catch (fallbackError: Exception) {
                showError("Không tìm thấy trình cài APK: ${fallbackError.message}")
            }
        }
    }

    private fun setAction(label: String, click: () -> Unit) {
        actionText.text = label
        action.visibility = View.VISIBLE
        action.setOnClickListener { click() }
    }

    private fun appendLog(message: String) {
        log.append("${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())}  $message\n")
        logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun showError(message: String) {
        status.text = message
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun readableNotes(markdown: String): String = markdown
        .replace(Regex("(?m)^#{1,6}\\s*"), "")
        .replace(Regex("(?m)^\\s*-\\s+"), "• ")
        .replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
        .replace("**", "")
        .replace("`", "")
        .trim()

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
