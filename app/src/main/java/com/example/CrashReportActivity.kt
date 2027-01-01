package com.example

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class CrashReportActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val rawTrace = intent?.getStringExtra(EXTRA_TRACE).orEmpty().ifBlank {
            "No stacktrace available."
        }
        val deviceHeader = "Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})\n" +
            "Package: $packageName\n\n"
        val fullReport = deviceHeader + rawTrace

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0C10"))
            setPadding(40, 80, 40, 48)
        }

        val title = TextView(this).apply {
            text = "AI Movie Maker — Crash Report"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F59E0B"))
            setPadding(0, 0, 0, 16)
        }

        val subtitle = TextView(this).apply {
            text = "Please screenshot or copy this error and share it so it can be fixed immediately."
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(0, 0, 0, 24)
        }

        val copyBtn = Button(this).apply {
            text = "Copy Error Report"
            setBackgroundColor(Color.parseColor("#F59E0B"))
            setTextColor(Color.parseColor("#0B0C10"))
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("Crash Report", fullReport))
                Toast.makeText(this@CrashReportActivity, "Error copied!", Toast.LENGTH_SHORT).show()
            }
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ).apply {
                topMargin = 24
            }
        }

        val traceView = TextView(this).apply {
            text = fullReport
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#FCA5A5"))
            setBackgroundColor(Color.parseColor("#181A20"))
            setPadding(24, 24, 24, 24)
            setTextIsSelectable(true)
        }

        scroll.addView(traceView)
        root.addView(title)
        root.addView(subtitle)
        root.addView(copyBtn)
        root.addView(scroll)

        setContentView(root)
    }

    companion object {
        const val EXTRA_TRACE = "extra_crash_trace"
    }
}
