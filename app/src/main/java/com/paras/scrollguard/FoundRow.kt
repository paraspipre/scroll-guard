package com.paras.scrollguard

import android.app.Activity
import android.util.Size
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import java.text.DateFormat
import java.util.Date

/** One found file with a small picture. */
object FoundRow {
    fun of(screen: Activity, found: Found, tapped: () -> Unit): View = LinearLayout(screen).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = Ui.pressable(screen, Ui.RAISED, 14)
        val pad = Ui.dp(screen, 10)
        setPadding(pad, pad, pad, pad)
        isClickable = true
        isFocusable = true
        val size = Ui.dp(screen, 52)
        val picture = ImageView(screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        addView(picture, LinearLayout.LayoutParams(size, size).apply { marginEnd = pad })
        val day = DateFormat.getDateInstance().format(Date(found.date))
        addView(Ui.text(screen, "${found.tag.ifEmpty { found.name }}\n$day", 14f).apply { maxLines = 3 }, Ui.share(screen))
        setOnClickListener { tapped() }
        Thread { runCatching { screen.contentResolver.loadThumbnail(found.uri, Size(size, size), null) }.onSuccess { screen.runOnUiThread { picture.setImageBitmap(it) } } }.start()
    }
}
