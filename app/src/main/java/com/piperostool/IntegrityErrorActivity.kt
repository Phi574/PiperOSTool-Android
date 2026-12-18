package com.piperostool

import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/** Shown when the installed Tool APK cannot be verified locally. */
class IntegrityErrorActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(40), dp(28), dp(40))
            addView(ImageView(this@IntegrityErrorActivity).apply {
                setImageResource(R.drawable.ic_integrity_warning)
                contentDescription = getString(R.string.integrity_error_title)
            }, LinearLayout.LayoutParams(dp(88), dp(88)))
            addView(TextView(this@IntegrityErrorActivity).apply {
                text = getString(R.string.integrity_error_title)
                textSize = 23f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
            addView(TextView(this@IntegrityErrorActivity).apply {
                text = getString(R.string.integrity_error_message)
                textSize = 16f
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            addView(Button(this@IntegrityErrorActivity).apply {
                text = getString(R.string.integrity_error_close)
                setOnClickListener { finishAffinity() }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(24) })
        }
        setContentView(ScrollView(this).apply { isFillViewport = true; addView(content) })
    }
}