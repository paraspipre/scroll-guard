package com.paras.scrollguard

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Full-screen card shown over the feed. Only one is visible at a time. */
class Overlay(private val service: AccessibilityService) {
    private val windows = service.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var view: View? = null

    val showing: Boolean get() = view != null

    fun show(title: String, body: String, buttons: List<Pair<String, () -> Unit>>) {
        hide()
        val pad = (28 * service.resources.displayMetrics.density).toInt()
        val card = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(Color.rgb(18, 55, 42))
            isClickable = true
            addView(label(title, 26f, Color.rgb(244, 201, 93)))
            if (body.isNotEmpty()) addView(label(body, 17f, Color.WHITE))
        }
        buttons.forEach { (text, action) ->
            card.addView(Button(service).apply {
                this.text = text
                isAllCaps = false
                setOnClickListener { hide(); action() }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = pad / 3 })
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.OPAQUE
        )
        runCatching { windows.addView(card, params) }.onSuccess { view = card }
    }

    /** A short pause that closes by itself. */
    fun pause(title: String, seconds: Int) {
        show(title, "Next one in $seconds s", emptyList())
        val mine = view
        handler.postDelayed({ if (view === mine) hide() }, seconds * 1000L)
    }

    fun hide() {
        view?.let { runCatching { windows.removeView(it) } }
        view = null
    }

    private fun label(value: String, size: Float, color: Int) = TextView(service).apply {
        text = value
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
        setPadding(0, 0, 0, (14 * resources.displayMetrics.density).toInt())
    }
}
