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
import java.util.concurrent.Executors

/** A feature stays covered until both independently signed runtimes answer their Binder health checks. */
internal object PiperCoreGate {
    private val worker = Executors.newCachedThreadPool()
    private val main = Handler(Looper.getMainLooper())

    fun check(context: android.content.Context, callback: (String?) -> Unit) {
        val app = context.applicationContext
        worker.execute {
            val missing = runCatching {
                val sdk = PiperServicesSdk.checkSdkNow(app)
                if (!sdk.available) "PiperOS SDK" else {
                    val services = PiperServicesSdk.checkNow(app)
                    if (!services.available) "PiperOS Services" else null
                }
            }.getOrElse { "PiperOS Services" }
            main.post { callback(missing) }
        }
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
        check(activity) { result ->
            if (activity.isFinishing || activity.isDestroyed) return@check
            decor.removeView(overlay)
            if (result == null) {
                onReady()
            } else {
                activity.startActivity(android.content.Intent(activity, PiperDependencyActivity::class.java))
                activity.finish()
            }
        }
    }
}
