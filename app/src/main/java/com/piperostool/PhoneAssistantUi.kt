package com.piperostool

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.card.MaterialCardView
import com.google.android.material.button.MaterialButton

internal object PhoneAssistantUi {
    fun page(activity: AppCompatActivity, title: String): LinearLayout {
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        val scroll = ScrollView(activity).apply {
            clipToPadding = false
            isFillViewport = true
            setPadding(dp(activity, 18), dp(activity, 16), dp(activity, 18), dp(activity, 28))
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(activity).apply {
                text = "‹    $title"
                textSize = 20f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(PiperModernUi.textColor(activity))
                setPadding(0, dp(activity, 4), 0, dp(activity, 12))
                isClickable = true
                setOnClickListener { activity.finish() }
            })
        }
        scroll.addView(content)
        activity.setContentView(scroll)
        PiperModernUi.watch(activity)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val navigation = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            view.setPadding(
                safe.left + dp(activity, 18),
                safe.top + dp(activity, 16),
                safe.right + dp(activity, 18),
                navigation.bottom + dp(activity, 28)
            )
            insets
        }
        ViewCompat.requestApplyInsets(scroll)
        return content
    }

    fun card(context: Context, padding: Int = 16): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(context, padding), dp(context, padding), dp(context, padding), dp(context, padding))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, 20).toFloat()
            setColor(PiperModernUi.surfaceColor(context))
            setStroke(dp(context, 1), PiperModernUi.borderColor(context))
        }
    }

    fun section(context: Context, text: String): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(context, 2), dp(context, 18), dp(context, 2), dp(context, 9))
        addView(View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, 2).toFloat()
                setColor(PiperModernUi.accentColor(context))
            }
        }, LinearLayout.LayoutParams(dp(context, 3), dp(context, 19)))
        addView(TextView(context).apply {
            this.text = text
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(PiperModernUi.textColor(context))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(context, 9)
        })
    }

    fun iconBadge(context: Context, iconResource: Int): View = android.widget.FrameLayout(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(context, 14).toFloat()
            val accent = PiperModernUi.accentColor(context)
            setColor(Color.argb(30, Color.red(accent), Color.green(accent), Color.blue(accent)))
            setStroke(dp(context, 1), Color.argb(115, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }
        addView(android.widget.ImageView(context).apply {
            setImageResource(iconResource)
            imageTintList = android.content.res.ColorStateList.valueOf(PiperModernUi.accentColor(context))
        }, android.widget.FrameLayout.LayoutParams(dp(context, 25), dp(context, 25), Gravity.CENTER))
    }

    fun title(context: Context, text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 16f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(PiperModernUi.textColor(context))
    }

    fun body(context: Context, text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 13f
        setLineSpacing(dp(context, 2).toFloat(), 1.08f)
        setTextColor(PiperModernUi.secondaryTextColor(context))
    }

    fun button(context: Context, text: String, onClick: () -> Unit): MaterialButton =
        MaterialButton(context).apply {
            this.text = text
            isAllCaps = false
            cornerRadius = dp(context, 14)
            strokeWidth = dp(context, 1)
            strokeColor = android.content.res.ColorStateList.valueOf(PiperModernUi.borderColor(context))
            backgroundTintList = android.content.res.ColorStateList.valueOf(PiperModernUi.surfaceColor(context))
            setTextColor(PiperModernUi.textColor(context))
            setOnClickListener { onClick() }
        }

    fun row(context: Context, leading: View, text: View, trailing: View? = null): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(leading, LinearLayout.LayoutParams(dp(context, 30), dp(context, 30)).apply {
                marginEnd = dp(context, 12)
            })
            addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            trailing?.let { addView(it) }
        }

    fun addGap(parent: LinearLayout, context: Context, height: Int = 10) {
        parent.addView(View(context), LinearLayout.LayoutParams(1, dp(context, height)))
    }

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
