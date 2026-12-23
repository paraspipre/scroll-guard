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
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

class MainActivity : ComponentActivity() {
    private lateinit var prefs: Prefs
    private lateinit var store: Store
    private lateinit var page: LinearLayout
    private var modelStatus: TextView? = null
    private var modelBar: ProgressBar? = null
    private var modelNote = ""
    private var importing = false
    private val pickModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importModel(uri)
    }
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
        renderModel()
    }

    private fun renderModel() {
        modelStatus = null
        modelBar = null
        if (prefs.modelFile.exists()) { text("2. AI model is ready"); return }
        if (importing) { text("2. Copying the model into the app. Keep this screen open."); return }
        if (prefs.downloadId != -1L) {
            modelStatus = text("2. Starting download...", 18f)
            modelBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                isIndeterminate = true
                page.addView(this, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(24)))
            }
            text("You can leave the app. The download keeps going.", 14f)
            button("Use mobile data too") { startDownload(allowMobileData = true) }
            button("Cancel download") { cancelDownload(); modelNote = ""; render() }
            return
        }
        text("2. AI model is not downloaded")
        if (modelNote.isNotEmpty()) text(modelNote, 18f)
        text("Without it, only simple keyword rules are used. About 343 MB.", 14f)
        button("Download on Wi-Fi") { startDownload(allowMobileData = false) }
        button("Download with mobile data") { startDownload(allowMobileData = true) }
        text("Not working? Download it in your browser, then choose the file here.", 14f)
        button("Download in browser") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(LocalModel.URL))) }
        }
        button("Choose downloaded file") { pickModel.launch(arrayOf("*/*")) }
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

    private fun cancelDownload() {
        if (prefs.downloadId != -1L) getSystemService(DownloadManager::class.java).remove(prefs.downloadId)
        prefs.downloadId = -1L
        prefs.partFile.delete()
    }

    private fun startDownload(allowMobileData: Boolean) {
        cancelDownload()
        modelNote = ""
        try {
            prefs.downloadId = getSystemService(DownloadManager::class.java).enqueue(
                DownloadManager.Request(Uri.parse(LocalModel.URL))
                    .setTitle("ScrollGuard AI model")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setAllowedOverMetered(allowMobileData)
                    .setAllowedOverRoaming(false)
                    .setDestinationUri(Uri.fromFile(prefs.partFile))
            )
        } catch (e: Exception) {
            modelNote = "The download could not start: ${e.message}"
        }
        render()
        handler.removeCallbacks(poll)
        handler.post(poll)
    }

    private fun downloadEnded(note: String) {
        prefs.downloadId = -1L
        modelNote = note
        render()
    }

    /** Updates the progress bar. Returns true while a download is still running. */
    private fun checkDownload(): Boolean {
        val id = prefs.downloadId
        val status = modelStatus
        if (id == -1L || status == null) return false
        getSystemService(DownloadManager::class.java).query(DownloadManager.Query().setFilterById(id)).use { c ->
            if (c == null || !c.moveToFirst()) { downloadEnded("The download was cancelled."); return false }
            fun value(column: String) = c.getLong(c.getColumnIndexOrThrow(column))
            val total = value(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val done = value(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val reason = value(DownloadManager.COLUMN_REASON).toInt()
            val soFar = if (total > 0) "${done / 1_000_000} of ${total / 1_000_000} MB (${done * 100 / total}%)" else "${done / 1_000_000} MB"
            modelBar?.isIndeterminate = total <= 0
            if (total > 0) modelBar?.progress = (done * 100 / total).toInt()
            when (value(DownloadManager.COLUMN_STATUS).toInt()) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    val saved = prefs.partFile.renameTo(prefs.modelFile)
                    downloadEnded(if (saved) "" else "The model downloaded but could not be saved. Try again.")
                    return false
                }
                DownloadManager.STATUS_FAILED -> {
                    downloadEnded(when (reason) {
                        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Download failed: not enough free space."
                        else -> "Download failed (code $reason). Try again or use the browser."
                    })
                    return false
                }
                DownloadManager.STATUS_PAUSED -> status.text = when (reason) {
                    DownloadManager.PAUSED_QUEUED_FOR_WIFI -> "2. Waiting for Wi-Fi. $soFar"
                    DownloadManager.PAUSED_WAITING_FOR_NETWORK -> "2. Waiting for internet. $soFar"
                    else -> "2. Paused, will retry. $soFar"
                }
                DownloadManager.STATUS_PENDING -> status.text = "2. Waiting to start. If this stays, check your Wi-Fi or use mobile data."
                else -> status.text = "2. Downloading: $soFar"
            }
        }
        return true
    }

    private fun importModel(uri: Uri) {
        cancelDownload()
        importing = true
        modelNote = ""
        render()
        Thread {
            val note = try {
                contentResolver.openInputStream(uri)!!.use { from -> prefs.partFile.outputStream().use { from.copyTo(it) } }
                when {
                    prefs.partFile.length() < 100_000_000L -> "That file is too small to be the model. Choose the .litertlm file."
                    prefs.partFile.renameTo(prefs.modelFile) -> ""
                    else -> "The file could not be saved. Try again."
                }
            } catch (e: Exception) {
                "The file could not be copied: ${e.message}"
            }
            if (note.isNotEmpty()) prefs.partFile.delete()
            runOnUiThread { importing = false; modelNote = note; render() }
        }.start()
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
