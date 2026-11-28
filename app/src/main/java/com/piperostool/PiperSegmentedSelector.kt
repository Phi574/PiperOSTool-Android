package com.piperostool

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils

/** A reusable accent-aware sliding selector matching the Settings theme control. */
internal class PiperSegmentedSelector private constructor(
    private val root: View,
    private val selector: FrameLayout,
    private val options: LinearLayout,
    private val indicator: View,
    private val itemIds: List<Int>,
    initialSelection: Int,
    private val onSelection: (Int) -> Unit
) {
    var selectedId: Int = initialSelection
        private set

    init {
        listOf(selector, options, indicator).forEach {
            it.setTag(R.id.piper_preserve_modern_colors, true)
        }
        itemIds.forEach { id ->
            root.findViewById<View>(id).apply {
                setTag(R.id.piper_preserve_modern_colors, true)
                setOnClickListener { select(id, animate = true) }
            }
        }
        refresh(animate = false)
    }

    fun select(id: Int, animate: Boolean = true) {
        if (id !in itemIds || selectedId == id) return
        selectedId = id
        refresh(animate)
        onSelection(id)
    }

    fun refresh(animate: Boolean = false) {
        val context = root.context
        val accent = PiperModernUi.accentColor(context)
        val surface = PiperModernUi.surfaceColor(context)
        val secondary = PiperModernUi.secondaryTextColor(context)
        selector.background = shape(
            ColorUtils.blendARGB(surface, accent, 0.045f),
            ColorUtils.setAlphaComponent(accent, 34),
            dp(22f)
        )
        indicator.background = shape(surface, ColorUtils.setAlphaComponent(accent, 45), dp(18f))
        itemIds.forEach { id ->
            val item = root.findViewById<TextView>(id)
            val selected = id == selectedId
            item.isSelected = selected
            item.setTextColor(if (selected) accent else secondary)
            item.setTypeface(item.typeface, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
        selector.post {
            if (selector.width <= 0 || options.width <= 0 || options.height <= 0) return@post
            val contentWidth = options.width - options.paddingLeft - options.paddingRight
            val contentHeight = options.height - options.paddingTop - options.paddingBottom
            val itemWidth = contentWidth / itemIds.size
            if (itemWidth <= 0 || contentHeight <= 0) return@post
            val inset = dp(3f)
            indicator.layoutParams = (indicator.layoutParams as FrameLayout.LayoutParams).apply {
                width = (itemWidth - inset * 2).coerceAtLeast(0)
                height = (contentHeight - inset * 2).coerceAtLeast(0)
                gravity = Gravity.TOP or Gravity.START
                leftMargin = options.paddingLeft + inset
                topMargin = options.paddingTop + inset
            }
            val selectedIndex = itemIds.indexOf(selectedId).coerceAtLeast(0)
            val targetX = (selectedIndex * itemWidth).toFloat()
            if (animate) {
                indicator.animate().cancel()
                indicator.animate()
                    .translationX(targetX)
                    .setDuration(280L)
                    .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
                    .start()
            } else {
                indicator.translationX = targetX
            }
        }
    }

    private fun shape(fill: Int, stroke: Int, radius: Int) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fill)
        cornerRadius = radius.toFloat()
        setStroke(dp(1f), stroke)
    }

    private fun dp(value: Float): Int = (value * root.resources.displayMetrics.density).toInt()

    companion object {
        fun bind(
            root: View,
            selectorId: Int,
            optionsId: Int,
            indicatorId: Int,
            itemIds: List<Int>,
            initialSelection: Int,
            onSelection: (Int) -> Unit = {}
        ): PiperSegmentedSelector = PiperSegmentedSelector(
            root = root,
            selector = root.findViewById(selectorId),
            options = root.findViewById(optionsId),
            indicator = root.findViewById(indicatorId),
            itemIds = itemIds,
            initialSelection = initialSelection,
            onSelection = onSelection
        )
    }
}
