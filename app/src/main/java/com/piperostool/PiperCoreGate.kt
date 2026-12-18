package com.piperostool

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.piperos.services.sdk.PiperServicesSdk
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** A feature stays covered until both independently signed runtimes answer their Binder health checks. */
internal object PiperCoreGate {
    private val worker = Executors.newCachedThreadPool()
    private val main = Handler(Looper.getMainLooper())

    fun check(context: android.content.Context, callback: (String?) -> Unit) {
        checkInternal(context, null, null, callback)
    }

    fun check(
        context: android.content.Context,
        feature: PiperServicesSdk.Feature,
        operation: String,
        callback: (String?) -> Unit
    ) = checkInternal(context, feature, operation, callback)

    private fun checkInternal(
        context: android.content.Context,
        feature: PiperServicesSdk.Feature?,
        operation: String?,
        callback: (String?) -> Unit
    ) {
        val app = context.applicationContext
        worker.execute {
            val missing = runCatching {
                if (!PiperIntegrity.verifyPackage(app, "tool").valid) return@runCatching "integrity"
                if (!PiperIntegrity.verifyPackage(app, "sdk").valid) return@runCatching "PiperOS SDK"
                if (!PiperIntegrity.verifyPackage(app, "services").valid) return@runCatching "PiperOS Services"
                val sdk = PiperServicesSdk.checkSdkNow(app)
                if (!sdk.available) "PiperOS SDK" else {
                    val services = PiperServicesSdk.checkNow(app)
                    if (!services.available) "PiperOS Services" else if (feature != null && !authorize(app, feature, operation.orEmpty())) {
                        "PiperOS Services"
                    } else null
                }
            }.getOrElse { "PiperOS Services" }
            main.post { callback(missing) }
        }
    }

    private fun authorize(context: android.content.Context, feature: PiperServicesSdk.Feature, operation: String): Boolean {
        val latch = CountDownLatch(1)
        var allowed = false
        PiperServicesSdk.authorizeFeature(context, feature, operation) { response ->
            allowed = response.ok && response.values.getBoolean("authorized")
            latch.countDown()
        }
        return runCatching { latch.await(8, TimeUnit.SECONDS) && allowed }.getOrDefault(false)
    }

    fun guard(activity: AppCompatActivity, feature: String, onReady: () -> Unit = {}) {
        val decor = activity.window.decorView as? ViewGroup ?: return
        val density = activity.resources.displayMetrics.density
        fun dp(n: Int) = (n * density).toInt()
        val overlay = FrameLayout(activity).apply {
            isClickable = true
            isFocusable = true
            setBackgroundColor(0xEE0B1220.toInt())
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(28), dp(24), dp(28), dp(24))
                background = GradientDrawable().apply {
                    setColor(0xFF17243A.toInt())
                    cornerRadius = dp(26).toFloat()
                    setStroke(dp(1), PiperModernUi.accentColor(activity))
                }
                addView(ProgressBar(activity), LinearLayout.LayoutParams(dp(38), dp(38)).apply { gravity = Gravity.CENTER_HORIZONTAL })
                addView(TextView(activity).apply {
                    text = "Đang xác minh PiperOS SDK và Services"
                    textSize = 18f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
                addView(TextView(activity).apply {
                    text = "${feature} chỉ hoạt động khi hai dịch vụ ký riêng đang sẵn sàng."
                    textSize = 14f
                    setTextColor(0xFFD2DCEE.toInt())
                    gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { leftMargin = dp(24); rightMargin = dp(24) })
        }
        decor.addView(overlay, ViewGroup.LayoutParams(-1, -1))
        val featureApi = featureApiFor(feature)
        if (featureApi == null) {
            decor.removeView(overlay)
            activity.startActivity(android.content.Intent(activity, PiperDependencyActivity::class.java))
            activity.finish()
            return
        }
        checkInternal(activity, featureApi, "open") { result ->
            if (activity.isFinishing || activity.isDestroyed) return@checkInternal
            decor.removeView(overlay)
            if (result == null) {
                onReady()
            } else {
                activity.startActivity(android.content.Intent(activity, PiperDependencyActivity::class.java))
                activity.finish()
            }
        }
    }

    private fun featureApiFor(label: String): PiperServicesSdk.Feature? = when {
        label.contains("Turbo Sound", ignoreCase = true) || label.contains("Âm thanh Turbo", ignoreCase = true) -> PiperServicesSdk.Feature.TURBO_SOUND
        label.contains("Fake Map", ignoreCase = true) -> PiperServicesSdk.Feature.FAKE_MAP_GPS
        label.contains("Remote", ignoreCase = true) -> PiperServicesSdk.Feature.VIEW_REMOTE
        label.contains("2FA", ignoreCase = true) -> PiperServicesSdk.Feature.TWO_FACTOR
        label.contains("Media", ignoreCase = true) -> PiperServicesSdk.Feature.MEDIA
        label.contains("Trợ lý điện thoại", ignoreCase = true) -> PiperServicesSdk.Feature.PHONE_ASSISTANT
        label.contains("ADB", ignoreCase = true) -> PiperServicesSdk.Feature.ADB
        label.contains("Browser", ignoreCase = true) -> PiperServicesSdk.Feature.BROWSER
        label.contains("QR", ignoreCase = true) -> PiperServicesSdk.Feature.QR
        label.contains("Tệp", ignoreCase = true) || label.contains("File", ignoreCase = true) -> PiperServicesSdk.Feature.FILES
        label.contains("Authentication", ignoreCase = true) || label.contains("Tài khoản", ignoreCase = true) -> PiperServicesSdk.Feature.AUTHENTICATION
        else -> null
    }
}
