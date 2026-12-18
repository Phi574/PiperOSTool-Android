package com.piperostool

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.button.MaterialButton

object PiperDialog {
    fun showMessage(
        context: Context,
        title: String,
        message: String,
        icon: Int? = null,
        positiveLabel: String = context.getString(android.R.string.ok),
        onPositive: (() -> Unit)? = null
    ): Dialog = showCustom(
        context = context,
        title = title,
        message = message,
        icon = icon,
        positiveLabel = positiveLabel,
        negativeLabel = null,
        onPositive = {
            onPositive?.invoke()
            true
        }
    )

    fun showConfirm(
        context: Context,
        title: String,
        message: String,
        positiveLabel: String,
        negativeLabel: String = context.getString(android.R.string.cancel),
        destructive: Boolean = false,
        onConfirm: () -> Unit
    ): Dialog = showCustom(
        context = context,
        title = title,
        message = message,
        positiveLabel = positiveLabel,
        negativeLabel = negativeLabel,
        destructive = destructive,
        onPositive = {
            onConfirm()
            true
        }
    )

    fun showCustom(
        context: Context,
        title: String,
        message: String? = null,
        icon: Int? = null,
        content: View? = null,
        positiveLabel: String,
        negativeLabel: String? = context.getString(android.R.string.cancel),
        neutralLabel: String? = null,
        destructive: Boolean = false,
        requiresNetwork: Boolean = false,
        onPositive: () -> Boolean,
        onNeutral: (() -> Unit)? = null,
        onNegative: (() -> Unit)? = null
    ): Dialog {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 20), dp(context, 18), dp(context, 20), dp(context, 14))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(PiperModernUi.dialogSurfaceColor(context))
                cornerRadius = dp(context, 8).toFloat()
                setStroke(dp(context, 1), PiperModernUi.borderColor(context))
            }
        }
        root.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
            icon?.let { resource ->
                addView(ImageView(context).apply {
                    setImageResource(resource)
                    imageTintList = if (resource in setOf(R.drawable.a2tn, R.drawable.a3tn, R.drawable.browser, R.drawable.nhacvideo)) {
                        null
                    } else ColorStateList.valueOf(PiperModernUi.accentColor(context))
                    contentDescription = null
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                }, LinearLayout.LayoutParams(dp(context, 34), dp(context, 34)).apply {
                    marginEnd = dp(context, 12)
                })
            }
            addView(TextView(context).apply {
                text = title
                textSize = 20f
                setTextColor(PiperModernUi.textColor(context))
                setTypeface(typeface, Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        })
        message?.let { value ->
            root.addView(ScrollView(context).apply {
                addView(TextView(context).apply {
                    text = value
                    textSize = 14f
                    setLineSpacing(0f, 1.15f)
                    setTextColor(PiperModernUi.secondaryTextColor(context))
                    setPadding(0, dp(context, 16), 0, dp(context, 4))
                })
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                if (value.length > 320) {
                    (context.resources.displayMetrics.heightPixels * 0.38f).toInt()
                } else {
                    ViewGroup.LayoutParams.WRAP_CONTENT
                }
            ))
        }
        content?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
            root.addView(view, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(context, 14) })
        }
        val buttons = LinearLayout(context).apply {
            gravity = Gravity.END
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(context, 14), 0, 0)
        }
        neutralLabel?.let { label ->
            buttons.addView(dialogButton(context, label, false) {
                dialog.dismiss()
                onNeutral?.invoke()
            })
        }
        negativeLabel?.let { label ->
            buttons.addView(dialogButton(context, label, false) {
                dialog.dismiss()
                onNegative?.invoke()
            })
        }
        val positiveButton = dialogButton(context, positiveLabel, true, destructive) {
            if ((!requiresNetwork || NetworkAccess.isOnline(context)) && onPositive()) dialog.dismiss()
        }
        if (requiresNetwork) {
            positiveButton.isEnabled = NetworkAccess.isOnline(context)
            positiveButton.alpha = if (positiveButton.isEnabled) 1f else 0.55f
        }
        buttons.addView(positiveButton)
        root.addView(buttons)
        PiperModernUi.applyDialog(root)
        PiperAutoFont.apply(root)
        dialog.setContentView(root)
        dialog.setCanceledOnTouchOutside(true)
        var stopNetworkWatch: (() -> Unit)? = null
        dialog.setOnDismissListener { stopNetworkWatch?.invoke() }
        dialog.setOnShowListener {
            if (requiresNetwork) {
                stopNetworkWatch = NetworkAccess.watch(context) { online ->
                    positiveButton.isEnabled = online
                    positiveButton.alpha = if (online) 1f else 0.55f
                }
            }
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                attributes = attributes.apply { dimAmount = 0.58f }
                setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                setLayout(
                    (context.resources.displayMetrics.widthPixels * 0.9f).toInt().coerceAtMost(dp(context, 560)),
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                setGravity(Gravity.CENTER)
            }
        }
        dialog.show()
        return dialog
    }

    /** Custom feature dialogs keep their existing click handlers and dismiss semantics. */
    fun createContent(context: Context, content: View): Dialog {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val panel = com.google.android.material.card.MaterialCardView(android.view.ContextThemeWrapper(context, R.style.Theme_PiperOSTool)).apply {
            radius = dp(context, 24).toFloat()
            cardElevation = 0f
            preventCornerOverlap = false
        }
        val scroll = androidx.core.widget.NestedScrollView(context).apply {
            isFillViewport = false
            addView(
                content,
                android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        panel.addView(
            scroll,
            android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        dialog.setContentView(
            panel,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        dialog.setOnShowListener {
            PiperModernUi.applyDialog(panel)
            PiperAutoFont.apply(content)
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout((context.resources.displayMetrics.widthPixels * 0.92f).toInt().coerceAtMost(dp(context, 560)), -2)
                setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
            val maxHeight = (context.resources.displayMetrics.heightPixels * 0.8f).toInt()
            scroll.post {
                if (scroll.height > maxHeight) scroll.layoutParams = scroll.layoutParams.apply { height = maxHeight }
            }
        }
        return dialog
    }

    private fun dialogButton(
        context: Context,
        label: String,
        primary: Boolean,
        destructive: Boolean = false,
        click: () -> Unit
    ) = MaterialButton(android.view.ContextThemeWrapper(context, R.style.Theme_PiperOSTool)).apply {
        text = label
        isAllCaps = false
        minWidth = dp(context, 84)
        minimumHeight = dp(context, 44)
        cornerRadius = dp(context, 8)
        val fill = when {
            destructive -> Color.rgb(190, 52, 60)
            primary -> PiperModernUi.accentColor(context)
            else -> PiperModernUi.dialogSurfaceColor(context)
        }
        backgroundTintList = ColorStateList.valueOf(fill)
        strokeColor = ColorStateList.valueOf(
            if (primary || destructive) fill else PiperModernUi.borderColor(context)
        )
        strokeWidth = dp(context, 1)
        setTextColor(if (primary || destructive) Color.WHITE else PiperModernUi.textColor(context))
        setOnClickListener { click() }
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private fun activityFrom(context: Context): android.app.Activity? {
        var current = context
        while (current is android.content.ContextWrapper) {
            if (current is android.app.Activity) return current
            current = current.baseContext
        }
        return current as? android.app.Activity
    }
}
