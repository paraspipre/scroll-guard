package com.paras.scrollguard

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

class MainActivity : ComponentActivity() {
    private enum class Tab(val label: String) { TODAY("Today"), RULES("Rules"), SAVED("Saved") }

    private lateinit var prefs: Prefs
    private lateinit var store: Store
    private lateinit var page: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var tabs: LinearLayout
    private var tab = Tab.TODAY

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
            if (checkDownload()) handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        store = Store(this)
        page = Ui.column(this).apply { setPadding(dp(20), dp(20), dp(20), dp(28)) }
        scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(page) }
        tabs = LinearLayout(this).apply { setPadding(dp(16), dp(8), dp(16), dp(10)) }
        setContentView(Ui.column(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(Ui.BACKGROUND)
            addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(tabs, Ui.full(this@MainActivity))
        })
    }

    override fun onResume() {
        super.onResume()
        render()
        startPolling()
    }

    override fun onPause() {
        handler.removeCallbacks(poll)
        super.onPause()
    }

    private fun startPolling() {
        handler.removeCallbacks(poll)
        handler.post(poll)
    }

    private fun render() {
        val position = scroll.scrollY
        page.removeAllViews()
        tabs.removeAllViews()
        modelStatus = null
        modelBar = null
        if (!prefs.consented) { renderWelcome(); return }
        when (tab) {
            Tab.TODAY -> renderToday()
            Tab.RULES -> renderRules()
            Tab.SAVED -> renderSaved()
        }
        Tab.entries.forEach { t ->
            val selected = t == tab
            tabs.addView(Ui.text(this, t.label, 15f, if (selected) Ui.GOLD else Ui.MUTED, bold = true).apply {
                gravity = Gravity.CENTER
                minHeight = dp(48)
                isSelected = selected
                background = Ui.pressable(this@MainActivity, if (selected) Ui.CARD else Ui.BACKGROUND, 16)
                setOnClickListener {
                    tab = t
                    render()
                    scroll.scrollTo(0, 0)
                    startPolling()
                }
            }, Ui.share(this))
        }
        scroll.post { scroll.scrollTo(0, position) }
    }

    // ---- First open ----

    private fun renderWelcome() {
        page.addView(Ui.text(this, "Your feed should have an end.", 34f, bold = true), Ui.full(this, 28))
        page.addView(
            Ui.text(this, "ScrollGuard skips junk in YouTube Shorts, Instagram Reels and X, and stops you when you've had enough.", 17f, Ui.MUTED),
            Ui.full(this, 12)
        )
        val facts = card("How it uses Accessibility")
        fact(facts, "Reads", "Text on screen in YouTube, Instagram and X. This can include other text in those apps. It gets no events from any other app.")
        fact(facts, "Does", "Swipes past posts you chose to skip and shows full-screen reminders. This may go against those apps' terms, so there could be a risk to your account.")
        fact(facts, "Keeps", "A tag and time per post, and the text of posts it saves for you. All on this phone.")
        fact(facts, "Sends", "Nothing you view. The internet is used to download the AI model once.")
        fact(facts, "Listens", "Only while the voice popup says Listening. Without offline speech installed, your phone's speech service may process your voice online.")
        page.addView(Ui.button(this, "I understand and agree", primary = true) {
            prefs.consented = true
            render()
            scroll.scrollTo(0, 0)
        }, Ui.full(this, 20))
    }

    private fun fact(card: LinearLayout, title: String, body: String) {
        card.addView(Ui.text(this, title, 14f, Ui.GOLD, bold = true), Ui.full(this, 12))
        card.addView(Ui.text(this, body, 15f), Ui.full(this, 2))
    }

    // ---- Today ----

    private fun renderToday() {
        val guardOn = serviceEnabled()
        val recap = store.recap()
        val state = when {
            !guardOn -> "Guard is off" to Ui.CORAL
            prefs.isFocused -> "Focus is on" to Ui.GOLD
            prefs.isPaused -> "Paused" to Ui.CORAL
            else -> "Guard is on" to Ui.MINT
        }
        page.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(Ui.text(this@MainActivity, "ScrollGuard", 22f, bold = true), Ui.share(this@MainActivity))
            addView(Ui.text(this@MainActivity, state.first, 13f, state.second, bold = true).apply {
                background = Ui.shape(this@MainActivity, Ui.CARD, 20)
                setPadding(dp(14), dp(7), dp(14), dp(7))
            })
        }, Ui.full(this))

        if (!guardOn) renderGuardSetup()
        if (!prefs.modelFile.exists()) renderModel()
        renderDay(recap)
        renderGoal(recap)
        renderFocus()
        renderUnlock()
    }

    /** For testing. Shown only while a feed is closed. */
    private fun renderUnlock() {
        val until = maxOf(prefs.focusUntil, prefs.lockUntil(false), prefs.lockUntil(true))
        if (System.currentTimeMillis() >= until) return
        val card = card("Testing")
        note(card, "Feeds are closed until ${android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(until))}.")
        card.addView(Ui.button(this, "Unlock now") {
            prefs.unlockAll()
            GuardWidget.refresh(this)
            render()
        }, Ui.full(this, 14))
    }

    private fun renderGuardSetup() {
        val card = card("Turn on the guard")
        note(card, "Find ScrollGuard in the list and switch it on.")
        card.addView(Ui.button(this, "Open Accessibility", primary = true) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }, Ui.full(this, 14))
        note(card, "Greyed out or denied? In App info, tap the three dots and choose Allow restricted settings.")
        card.addView(Ui.button(this, "Open App info") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }, Ui.full(this, 12))
    }

    private fun renderDay(recap: Recap) {
        val learning = recap.seconds(Verdict.LEARNING)
        val useful = recap.seconds(Verdict.USEFUL)
        val scrolling = recap.total - learning - useful
        val limit = prefs.number(Prefs.DAILY_MINUTES)
        val used = (recap.total - learning) / 60
        val card = card(null)
        card.addView(LinearLayout(this).apply {
            gravity = Gravity.BOTTOM
            addView(Ui.text(this@MainActivity, "$used", 64f, if (used > limit) Ui.CORAL else Ui.TEXT, bold = true).apply {
                includeFontPadding = false
            })
            addView(Ui.text(this@MainActivity, "min scrolled\nof $limit today", 15f, Ui.MUTED).apply {
                setPadding(dp(12), 0, 0, dp(8))
            })
        }, Ui.full(this))
        card.addView(Strip(this).apply {
            set(listOf(learning to Ui.MINT, useful to Ui.SKY, scrolling to Ui.CORAL), limit * 60)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(16)).apply { topMargin = dp(18) })
        legend(card, Ui.MINT, "Learning", time(learning), 16)
        legend(card, Ui.SKY, "Useful", time(useful), 8)
        legend(card, Ui.CORAL, "Everything else", time(scrolling), 8)
        legend(card, Ui.RAISED, "Skipped for you", "${recap.skipped} posts", 8)
    }

    private fun time(seconds: Int) = if (seconds < 60) "$seconds sec" else "${seconds / 60} min"

    private fun legend(card: LinearLayout, color: Int, label: String, value: String, top: Int) {
        card.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(android.view.View(this@MainActivity).apply { background = Ui.shape(this@MainActivity, color, 6) },
                LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(10) })
            addView(Ui.text(this@MainActivity, label, 15f, Ui.MUTED), Ui.share(this@MainActivity))
            addView(Ui.text(this@MainActivity, value, 15f, bold = true))
        }, Ui.full(this, top))
    }

    private fun renderGoal(recap: Recap) {
        val card = card(if (prefs.goal.isEmpty()) "Set a goal by talking" else prefs.goal)
        if (prefs.goal.isEmpty()) {
            note(card, "Say: my goal is to learn Python for 30 minutes a day.")
        } else {
            val done = prefs.goalDone(recap)
            note(card, "$done of ${prefs.goalMinutes} min today")
            card.addView(Strip(this).apply { set(listOf(minOf(done, prefs.goalMinutes) to Ui.MINT), prefs.goalMinutes) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(10)).apply { topMargin = dp(12) })
        }
        card.addView(Ui.button(this, "Talk", primary = true) {
            startActivity(Intent(this, VoiceActivity::class.java))
        }, Ui.full(this, 16))
        note(card, "Also try: focus for 1 hour, stop after 10 reels, show me more fitness, I did 20 minutes.")
        val manager = getSystemService(AppWidgetManager::class.java)
        if (manager.isRequestPinAppWidgetSupported) {
            card.addView(Ui.button(this, "Add widget to home screen") {
                manager.requestPinAppWidget(ComponentName(this, GuardWidget::class.java), null, null)
            }, Ui.full(this, 12))
        }
    }

    private fun renderFocus() {
        val card = card("Close the feeds")
        note(card, "Messages and search in YouTube and Instagram keep working.")
        val commands = Commands(this)
        fun run(action: () -> String): () -> Unit = {
            Toast.makeText(this, action(), Toast.LENGTH_LONG).show()
            GuardWidget.refresh(this)
            render()
        }
        card.addView(LinearLayout(this).apply {
            addView(Ui.button(this@MainActivity, "30 min", action = run { commands.focus(30) }), Ui.share(this@MainActivity))
            addView(Ui.button(this@MainActivity, "1 hour", action = run { commands.focus(60) }), Ui.share(this@MainActivity, 10))
            addView(Ui.button(this@MainActivity, "2 hours", action = run { commands.focus(120) }), Ui.share(this@MainActivity, 10))
        }, Ui.full(this, 14))
        card.addView(
            if (prefs.isPaused) Ui.button(this, "Resume the guard", action = run { commands.resume() })
            else Ui.button(this, "Pause the guard for 10 min", action = run { commands.pause(10) }),
            Ui.full(this, 10)
        )
    }

    // ---- Rules ----

    private fun renderRules() {
        page.addView(Ui.text(this, "Rules", 30f, bold = true), Ui.full(this))

        val apps = card("Guard these apps")
        Prefs.APPS.forEach { (key, label) -> toggle(apps, key, label) }

        val skip = card("Skip for me")
        listOf(Prefs.SKIP_JUNK, Prefs.SKIP_RAGE, Prefs.SKIP_COMPARE, Prefs.SKIP_ADS, Prefs.SKIP_SPOILERS)
            .forEach { toggle(skip, it) }

        val stop = card("Help me stop")
        toggle(stop, Prefs.INTENT_CHECK)
        toggle(stop, Prefs.FINITE_FEED)
        stepper(stop, Prefs.FEED_LIMIT, "Posts", 5, 5..200)
        stepper(stop, Prefs.LEARN_LIMIT, "Learning posts", 5, 5..200)
        toggle(stop, Prefs.FRICTION)
        toggle(stop, Prefs.LOOP_BREAKER)
        stepper(stop, Prefs.LOOP_MINUTES, "Interrupt after", 5, 5..120) { "$it min" }

        val strict = card("Get stricter")
        note(strict, "In strict mode, only learning and useful posts get through.")
        stepper(strict, Prefs.DAILY_MINUTES, "After scrolling", 5, 5..300) { "$it min" }
        toggle(strict, Prefs.LATE_NIGHT)
        stepper(strict, Prefs.LATE_HOUR, "Late night starts", 1, 18..23) { "${it - 12} PM" }

        val taste = card("Your taste")
        field(taste, Prefs.TOPICS, "Keep posts about", "fitness, finance")
        field(taste, Prefs.SPOILERS, "Hide spoilers for", "show or match names")

        val extras = card("Extras")
        toggle(extras, Prefs.QUIZ)
        toggle(extras, Prefs.SAVE_GOOD)

        if (prefs.modelFile.exists()) {
            val model = card("AI model")
            note(model, "Already on this phone. App updates keep it. Uninstalling deletes it, so save a copy first if you plan to reinstall. The copy uses another 343 MB.")
            model.addView(Ui.button(this, "Save a copy to Downloads") { saveCopy() }, Ui.full(this, 14))
        }

        val test = card("Testing")
        note(test, "Turn this on if the guard does nothing in Reels, Shorts or X. Open that feed for a few seconds, come back and share the report. It lists view names, never what you were watching.")
        test.addView(Ui.button(this, if (prefs.testing) "Turn testing off" else "Turn testing on") {
            prefs.testing = !prefs.testing
            Trace.on = prefs.testing
            render()
        }, Ui.full(this, 14))
        if (prefs.report.isNotEmpty()) {
            test.addView(Ui.button(this, "Share report") {
                startActivity(Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, prefs.report), "Share report"
                ))
            }, Ui.full(this, 10))
        }
    }

    @Suppress("UseSwitchCompatOrMaterialCode")
    private fun toggle(card: LinearLayout, key: String, label: String = Prefs.TOGGLES.getValue(key)) {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        card.addView(Switch(this).apply {
            text = label
            textSize = 16f
            setTextColor(Ui.TEXT)
            minHeight = dp(52)
            switchPadding = dp(16)
            thumbTintList = ColorStateList(states, intArrayOf(Ui.GOLD, Ui.MUTED))
            trackTintList = ColorStateList(states, intArrayOf(android.graphics.Color.rgb(122, 104, 54), Ui.RAISED))
            isChecked = prefs.on(key)
            setOnCheckedChangeListener { _, checked -> prefs.sp.edit().putBoolean(key, checked).apply() }
        }, Ui.full(this, 4))
    }

    private fun stepper(
        card: LinearLayout, key: String, label: String, step: Int, range: IntRange, show: (Int) -> String = { "$it" }
    ) {
        val value = Ui.text(this, show(prefs.number(key)), 16f, bold = true).apply { gravity = Gravity.CENTER; minWidth = dp(72) }
        fun change(by: Int) {
            val next = (prefs.number(key) + by).coerceIn(range)
            prefs.sp.edit().putInt(key, next).apply()
            value.text = show(next)
        }
        val size = { LinearLayout.LayoutParams(dp(48), dp(48)) }
        card.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(Ui.text(this@MainActivity, label, 15f, Ui.MUTED), Ui.share(this@MainActivity))
            addView(Ui.button(this@MainActivity, "−") { change(-step) }.apply { contentDescription = "Less, $label" }, size())
            addView(value)
            addView(Ui.button(this@MainActivity, "+") { change(step) }.apply { contentDescription = "More, $label" }, size())
        }, Ui.full(this, 8))
    }

    private fun field(card: LinearLayout, key: String, label: String, hint: String) {
        card.addView(Ui.text(this, label, 14f, Ui.MUTED), Ui.full(this, 14))
        card.addView(EditText(this).apply {
            setSingleLine()
            textSize = 16f
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.MUTED)
            this.hint = hint
            contentDescription = label
            background = Ui.shape(this@MainActivity, Ui.RAISED, 14)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setText(prefs.sp.getString(key, "").orEmpty())
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) = prefs.sp.edit().putString(key, s.toString()).apply()
            })
        }, Ui.full(this, 6))
    }

    // ---- Saved ----

    private fun renderSaved() {
        page.addView(Ui.text(this, "Saved", 30f, bold = true), Ui.full(this))
        val posts = store.saved()
        if (posts.isEmpty()) {
            val card = card("Nothing saved yet")
            note(card, "Watch a learning or useful post for 8 seconds and it lands here.")
            return
        }
        posts.forEach { post ->
            val card = card(null)
            card.addView(Ui.text(this, Prefs.APPS[post.app].orEmpty(), 13f, Ui.GOLD, bold = true), Ui.full(this))
            card.addView(Ui.text(this, post.text.substringBefore(" | "), 16f).apply {
                maxLines = 4
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, Ui.full(this, 6))
            card.addView(LinearLayout(this).apply {
                addView(Ui.button(this@MainActivity, "Find it again") { openSearch(post) }, Ui.share(this@MainActivity))
                addView(Ui.button(this@MainActivity, "Remove") { store.deleteSaved(post.id); render() }, Ui.share(this@MainActivity, 10))
            }, Ui.full(this, 14))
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

    // ---- AI model ----

    private fun renderModel() {
        if (importing) {
            note(card("Copying the AI model"), "Keep this screen open.")
            return
        }
        if (ModelDownload.running) {
            val card = card("Downloading the AI model")
            modelBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                isIndeterminate = true
                progressTintList = ColorStateList.valueOf(Ui.GOLD)
                indeterminateTintList = ColorStateList.valueOf(Ui.GOLD)
            }
            card.addView(modelBar, Ui.full(this, 12))
            modelStatus = Ui.text(this, "Starting...", 16f, bold = true)
            card.addView(modelStatus, Ui.full(this, 6))
            note(card, "If it gets interrupted, it continues from where it stopped.")
            card.addView(Ui.button(this, "Stop") { ModelDownload.stop() }, Ui.full(this, 14))
            return
        }
        val card = card("Get the AI model")
        if (modelNote.isNotEmpty()) card.addView(Ui.text(this, modelNote, 15f, Ui.CORAL, bold = true), Ui.full(this, 8))
        if (prefs.partFile.length() > 0) note(card, "${prefs.partFile.length() / 1_000_000} MB is already on this phone.")
        note(card, "One download of about 343 MB, on Wi-Fi or mobile data. Until then, the guard uses simple keyword rules.")
        card.addView(Ui.button(this, "Download", primary = true) { startDownload() }, Ui.full(this, 14))
        note(card, "Already have the file on this phone, or the download is not working? Choose the file, or get it with your browser.")
        card.addView(LinearLayout(this).apply {
            addView(Ui.button(this@MainActivity, "Use browser") {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(LocalModel.URL))) }
            }, Ui.share(this@MainActivity))
            addView(Ui.button(this@MainActivity, "Choose file") { pickModel.launch(arrayOf("*/*")) }, Ui.share(this@MainActivity, 10))
        }, Ui.full(this, 12))
    }

    private fun startDownload() {
        modelNote = ""
        ModelDownload.start(prefs.partFile, prefs.modelFile)
        render()
        startPolling()
    }

    /** Updates the progress bar. Returns true while a download is still running. */
    private fun checkDownload(): Boolean {
        if (modelBar == null) return false
        if (!ModelDownload.running) {
            modelNote = ModelDownload.note
            if (prefs.modelFile.exists()) Toast.makeText(this, "AI model is ready", Toast.LENGTH_LONG).show()
            render()
            return false
        }
        val done = ModelDownload.done
        val total = ModelDownload.total
        modelBar?.isIndeterminate = total <= 0
        if (total > 0) modelBar?.progress = (done * 100 / total).toInt()
        modelStatus?.text = when {
            ModelDownload.note.isNotEmpty() -> ModelDownload.note
            total > 0 -> "${done * 100 / total}%, ${done / 1_000_000} of ${total / 1_000_000} MB"
            else -> "Connecting..."
        }
        return true
    }

    private fun saveCopy() {
        Toast.makeText(this, "Saving a copy...", Toast.LENGTH_SHORT).show()
        Thread {
            var target: Uri? = null
            val message = try {
                target = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, "ScrollGuard-model.litertlm")
                    put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                })!!
                contentResolver.openOutputStream(target)!!.use { to -> prefs.modelFile.inputStream().use { it.copyTo(to) } }
                "Saved in Downloads. After reinstalling, tap Choose file."
            } catch (e: Exception) {
                target?.let { runCatching { contentResolver.delete(it, null, null) } }
                "The copy could not be saved. Check your free space."
            }
            runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
        }.start()
    }

    private fun importModel(uri: Uri) {
        if (ModelDownload.running) return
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

    // ---- Helpers ----

    private fun serviceEnabled(): Boolean {
        val mine = ComponentName(this, GuardService::class.java)
        return Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(":").any { ComponentName.unflattenFromString(it) == mine }
    }

    private fun dp(value: Int) = Ui.dp(this, value)

    private fun card(title: String?): LinearLayout = Ui.column(this).apply {
        background = Ui.shape(this@MainActivity, Ui.CARD, 24)
        setPadding(dp(20), dp(20), dp(20), dp(20))
        if (title != null) addView(Ui.text(this@MainActivity, title, 19f, bold = true), Ui.full(this@MainActivity))
        page.addView(this, Ui.full(this@MainActivity, 16))
    }

    private fun note(card: LinearLayout, value: String) =
        card.addView(Ui.text(this, value, 14f, Ui.MUTED), Ui.full(this, 8))
}
