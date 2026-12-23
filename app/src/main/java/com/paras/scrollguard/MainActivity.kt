package com.paras.scrollguard

import android.app.DownloadManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.Window
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity

class MainActivity : ComponentActivity() {
    private lateinit var prefs: Prefs
    private lateinit var store: Store
    private lateinit var page: LinearLayout
    private var modelStatus: TextView? = null
    private val handler = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            if (checkDownload()) handler.postDelayed(this, 1500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        store = Store(this)
        val pad = dp(20)
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(page)
        })
    }

    override fun onResume() {
        super.onResume()
        render()
        handler.post(poll)
    }

    override fun onPause() {
        handler.removeCallbacks(poll)
        // Typed values are saved when a field loses focus.
        currentFocus?.clearFocus()
        super.onPause()
    }

    private fun render() {
        page.removeAllViews()
        text("ScrollGuard", 30f)
        if (!prefs.consented) { renderConsent(); return }
        renderSetup()
        renderGoal()
        renderRecap()
        renderSettings()
        renderSaved()
    }

    private fun renderConsent() {
        text("Before you turn it on", 20f)
        text(
            "ScrollGuard uses Android's Accessibility Service.\n\n" +
                "What it reads: text on screen in YouTube, Instagram and X. While looking for the current post, this can " +
                "include other text in those apps. It gets no events from any other app.\n\n" +
                "What it does: swipes past posts you chose to skip and shows full-screen reminders.\n\n" +
                "What it keeps: a tag and time per post, and the text of posts it saves for you.\n\n" +
                "What leaves your phone: nothing you view. The internet is used only to download the AI model once.\n\n" +
                "Voice: the microphone is on only while the Guard Voice popup says Listening. If offline speech is not " +
                "installed, your phone's speech service may process your voice online.\n\n" +
                "Automatic swiping may go against these apps' terms. Use it at your own risk."
        )
        val agree = CheckBox(this).apply { text = "I understand and agree" }
        page.addView(agree)
        button("Continue") { if (agree.isChecked) { prefs.consented = true; render() } }
    }

    private fun renderSetup() {
        text("Setup", 20f)
        val enabled = serviceEnabled()
        text(if (enabled) "1. Guard is on" else "1. Guard is off. Find ScrollGuard in the list and turn it on.")
        if (!enabled) {
            button("Turn on in Accessibility") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            text("Greyed out? Open App info, tap the three dots, choose Allow restricted settings, then try again.", 14f)
            button("Open App info") {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        }
        modelStatus = text("")
        if (!prefs.modelFile.exists()) {
            text("Without it, only simple keyword rules are used.", 14f)
            button("Download AI model (about 343 MB, Wi-Fi)") { startDownload() }
        }
    }

    private fun renderGoal() {
        text("Goal and voice", 20f)
        text(prefs.goalLine(store.recap()).ifEmpty { "No goal yet. Say: my goal is to learn Python for 30 minutes a day." })
        button("Talk") { startActivity(Intent(this, VoiceActivity::class.java)) }
        text(
            "You can also say: focus for 1 hour, pause for 10 minutes, stop after 10 reels, I did 20 minutes, " +
                "show me more fitness, hide spoilers for a show, how much did I scroll today.", 14f
        )
        button("Add the widget to my home screen") {
            val manager = getSystemService(android.appwidget.AppWidgetManager::class.java)
            if (manager.isRequestPinAppWidgetSupported) {
                manager.requestPinAppWidget(ComponentName(this, GuardWidget::class.java), null, null)
            }
        }
    }

    private fun renderRecap() {
        val r = store.recap()
        text("Today", 20f)
        if (r.total == 0 && r.skipped == 0) { text("Nothing yet."); return }
        fun min(seconds: Int) = if (seconds < 60) "$seconds sec" else "${seconds / 60} min"
        text(
            "You watched ${min(r.total)}\n" +
                "Learning: ${min(r.seconds(Verdict.LEARNING))}\n" +
                "Useful: ${min(r.seconds(Verdict.USEFUL))}\n" +
                "Everything else: ${min(r.total - r.seconds(Verdict.LEARNING, Verdict.USEFUL))}\n" +
                "Posts skipped for you: ${r.skipped}"
        )
    }

    private fun renderSettings() {
        text("Apps", 20f)
        Prefs.APPS.forEach { (key, label) -> toggle(key, label) }
        text("What it does", 20f)
        Prefs.TOGGLES.forEach { (key, label) -> toggle(key, label) }
        text("Limits", 20f)
        Prefs.NUMBERS.forEach { (key, value) ->
            field(value.first, prefs.number(key).toString(), InputType.TYPE_CLASS_NUMBER) { typed ->
                val max = if (key == Prefs.LATE_HOUR) 23 else 1000
                typed.toIntOrNull()?.takeIf { it in 1..max }?.let { prefs.sp.edit().putInt(key, it).apply() }
            }
        }
        text("Your topics", 20f)
        field("Show me more of (fitness, finance)", prefs.sp.getString(Prefs.TOPICS, "").orEmpty()) {
            prefs.sp.edit().putString(Prefs.TOPICS, it).apply()
        }
        field("Hide spoilers for (show or match names)", prefs.sp.getString(Prefs.SPOILERS, "").orEmpty()) {
            prefs.sp.edit().putString(Prefs.SPOILERS, it).apply()
        }
    }

    private fun renderSaved() {
        text("Saved for later", 20f)
        val posts = store.saved()
        if (posts.isEmpty()) { text("Good posts you watch will show up here."); return }
        posts.forEach { post ->
            text("${Prefs.APPS[post.app]}: ${post.text.take(160)}", 15f)
            button("Find it again") { openSearch(post) }
            button("Remove") { store.deleteSaved(post.id); render() }
        }
    }

    /** Android does not expose the post's link, so this searches for its caption. */
    private fun openSearch(post: SavedPost) {
        val query = Uri.encode(post.text.substringBefore(" | ").take(90))
        val url = when (post.app) {
            Prefs.YOUTUBE -> "https://www.youtube.com/results?search_query=$query"
            Prefs.X -> "https://x.com/search?q=$query"
            else -> "https://www.google.com/search?q=" + Uri.encode("instagram reel ") + query
        }
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    // ---- Model download ----

    private fun startDownload() {
        val manager = getSystemService(DownloadManager::class.java)
        if (prefs.downloadId != -1L) manager.remove(prefs.downloadId)
        prefs.partFile.delete()
        prefs.downloadId = manager.enqueue(
            DownloadManager.Request(Uri.parse(LocalModel.URL))
                .setTitle("ScrollGuard AI model")
                .setAllowedOverMetered(false)
                .setDestinationUri(Uri.fromFile(prefs.partFile))
        )
        handler.removeCallbacks(poll)
        handler.post(poll)
    }

    /** Returns true while a download is still running. */
    private fun checkDownload(): Boolean {
        val status = modelStatus ?: return false
        if (prefs.modelFile.exists()) { status.text = "2. AI model is ready"; return false }
        val id = prefs.downloadId
        if (id == -1L) { status.text = "2. AI model is not downloaded"; return false }
        getSystemService(DownloadManager::class.java).query(DownloadManager.Query().setFilterById(id)).use { c ->
            if (!c.moveToFirst()) { prefs.downloadId = -1L; status.text = "2. AI model is not downloaded"; return false }
            fun value(column: String) = c.getLong(c.getColumnIndexOrThrow(column))
            when (value(DownloadManager.COLUMN_STATUS).toInt()) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    prefs.partFile.renameTo(prefs.modelFile)
                    prefs.downloadId = -1L
                    render()
                    modelStatus?.text = if (prefs.modelFile.exists()) "2. AI model is ready" else "2. Could not save the model. Try again."
                    return false
                }
                DownloadManager.STATUS_FAILED -> {
                    prefs.downloadId = -1L
                    status.text = "2. Download failed (code ${value(DownloadManager.COLUMN_REASON)}). Try again."
                    return false
                }
                DownloadManager.STATUS_PAUSED -> status.text = "2. Waiting for Wi-Fi..."
                else -> {
                    val total = value(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                    val done = value(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                    status.text = if (total > 0) "2. Downloading AI model: ${done * 100 / total}%" else "2. Starting download..."
                }
            }
        }
        return true
    }

    private fun serviceEnabled(): Boolean {
        val mine = ComponentName(this, GuardService::class.java)
        return Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(":").any { ComponentName.unflattenFromString(it) == mine }
    }

    // ---- Small view helpers ----

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun text(value: String, size: Float = 16f): TextView = TextView(this).apply {
        text = value
        textSize = size
        setPadding(0, dp(if (size >= 20f) 20 else 4), 0, dp(6))
        page.addView(this)
    }

    private fun button(label: String, action: () -> Unit) {
        page.addView(Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { action() }
        })
    }

    private fun toggle(key: String, label: String) {
        page.addView(CheckBox(this).apply {
            text = label
            isChecked = prefs.on(key)
            setOnCheckedChangeListener { _, checked -> prefs.sp.edit().putBoolean(key, checked).apply() }
        })
    }

    private fun field(label: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT, save: (String) -> Unit) {
        text(label, 14f)
        page.addView(EditText(this).apply {
            inputType = type
            setSingleLine()
            setText(value)
            onFocusChangeListener = View.OnFocusChangeListener { _, focused -> if (!focused) save(text.toString()) }
        })
    }
}
