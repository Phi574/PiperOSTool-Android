package com.piperostool

import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity

/** Shows once per foreground session, after the startup security screens have finished. */
internal object PiperReleaseAnnouncement : Application.ActivityLifecycleCallbacks {
    private const val TAG = "piperos-release-announcement"
    private val handler = Handler(Looper.getMainLooper())
    private var started = 0
    private var background = false
    private var pending = true
    private val markBackground = Runnable { if (started == 0) background = true }

    fun install(application: Application) {
        application.registerActivityLifecycleCallbacks(this)
    }

    override fun onActivityStarted(activity: Activity) {
        handler.removeCallbacks(markBackground)
        if (background) {
            pending = true
            background = false
        }
        started++
    }

    override fun onActivityResumed(activity: Activity) {
        if (!pending || activity !is FragmentActivity ||
            activity is SplashScreenActivity || activity is LockScreenActivity ||
            activity is IntegrityErrorActivity || activity is PiperDependencyActivity ||
            activity is StartupPermissionSetupActivity) return
        activity.window.decorView.post {
            if (!pending || activity.isFinishing || activity.isDestroyed ||
                !activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) ||
                activity.supportFragmentManager.isStateSaved) return@post
            if (activity.supportFragmentManager.findFragmentByTag(TAG) == null) {
                ReleaseAnnouncementDialog().show(activity.supportFragmentManager, TAG)
            }
            pending = false
        }
    }

    override fun onActivityStopped(activity: Activity) {
        started = (started - 1).coerceAtLeast(0)
        if (started == 0) handler.postDelayed(markBackground, 700)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

class ReleaseAnnouncementDialog : DialogFragment() {
    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun label(text: CharSequence, size: Float, color: Int, bold: Boolean = false) =
        TextView(requireContext()).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val surface = PiperModernUi.dialogSurfaceColor(context)
        val text = PiperModernUi.textColor(context)
        val secondary = PiperModernUi.secondaryTextColor(context)
        val accent = PiperModernUi.accentColor(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(surface, 28)
            clipToOutline = true
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(12))
        }
        header.addView(label(getString(R.string.announcement_badge), 12f, accent, true))
        header.addView(label(getString(R.string.announcement_title), 23f, text, true).apply {
            setPadding(0, dp(5), 0, 0)
        })
        root.addView(header)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), 0, dp(22), dp(8))
        }
        fun paragraph(id: Int) {
            content.addView(label(getString(id), 15f, secondary).apply {
                setPadding(0, dp(6), 0, dp(8))
                setLineSpacing(dp(2).toFloat(), 1f)
            })
        }
        fun preview(image: Int, name: Int) {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(ColorUtilsForAnnouncement.tint(surface, accent), 18)
                clipToOutline = true
                setPadding(dp(10), dp(8), dp(10), dp(10))
            }
            card.addView(ImageView(context).apply {
                setImageResource(image)
                contentDescription = getString(R.string.announcement_preview, getString(name))
                adjustViewBounds = true
                maxHeight = dp(160)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            card.addView(label(getString(name), 14f, text, true).apply {
                setPadding(dp(4), dp(6), 0, 0)
            })
            content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        paragraph(R.string.announcement_intro)
        preview(R.drawable.release_preview_material, R.string.announcement_material)
        preview(R.drawable.release_preview_miuix, R.string.announcement_miuix)
        paragraph(R.string.announcement_body)
        paragraph(R.string.announcement_end)
        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cap = (resources.displayMetrics.heightPixels * .57f).toInt()
                val available = View.MeasureSpec.getSize(heightMeasureSpec)
                val limit = if (View.MeasureSpec.getMode(heightMeasureSpec) == View.MeasureSpec.UNSPECIFIED)
                    cap else minOf(cap, available)
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST))
            }
        }.apply {
            isFillViewport = false
            addView(content)
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        val footer = LinearLayout(context).apply {
            gravity = Gravity.END
            setPadding(dp(20), dp(8), dp(20), dp(18))
        }
        val close = TextView(context).apply {
            this.text = getString(R.string.announcement_close)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(PiperModernUi.onAccentColor(context))
            background = rounded(accent, 24)
            gravity = Gravity.CENTER
            minWidth = dp(92)
            minHeight = dp(48)
            setPadding(dp(18), 0, dp(18), 0)
            isFocusable = true
            setOnClickListener { dismiss() }
        }
        footer.addView(close)
        root.addView(footer)
        return Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(root)
            setCanceledOnTouchOutside(true)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }
    }

    override fun onStart() {
        super.onStart()
        val metrics = resources.displayMetrics
        val width = minOf(metrics.widthPixels - dp(32), dp(560)).coerceAtLeast(dp(200))
        dialog?.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
}

private object ColorUtilsForAnnouncement {
    fun tint(surface: Int, accent: Int): Int =
        androidx.core.graphics.ColorUtils.blendARGB(surface, accent, .10f)
}
