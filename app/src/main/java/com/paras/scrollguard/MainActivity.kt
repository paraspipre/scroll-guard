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
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts

/** The first page: everything the app can do, each with its own page and its own switch. The second tab holds the settings. */
class MainActivity : PageActivity() {
    private enum class Tab(val label: String) { HOME("Home"), SETTINGS("Settings") }

    private lateinit var tabs: LinearLayout
    private var tab = Tab.HOME

    private var modelStatus: TextView? = null
    private var modelBar: ProgressBar? = null
    private var modelNote = ""
    private var importing = false
    private var talkStatus: TextView? = null
    private var talkBar: ProgressBar? = null
    private var talkNote = ""
    private var talkImporting = false
    private val pickModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importModel(uri, talking = false)
    }
    private val pickTalk = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importModel(uri, talking = true)
    }
    private val handler = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            val feed = checkDownload()
            val talk = checkTalk()
            if (feed || talk) handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        intent.getStringExtra("tab")?.let { name -> tab = Tab.entries.firstOrNull { it.name == name } ?: tab }
        tabs = LinearLayout(this).apply { setPadding(Ui.dp(context, 16), Ui.dp(context, 8), Ui.dp(context, 16), Ui.dp(context, 10)) }
        super.onCreate(savedInstanceState)
        Config.refresh(this)
        Reminders.weekly(this)
    }

    override fun frame(scroll: ScrollView): View = Ui.column(this).apply {
        addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(tabs, Ui.full(context))
    }

    override fun onResume() {
        super.onResume()
        WakeService.startIfOn(this)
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

    private fun render() = refresh()

    override fun build() {
        tabs.removeAllViews()
        modelStatus = null
        modelBar = null
        talkStatus = null
        talkBar = null
        if (!prefs.consented) { renderWelcome(); return }
        if (tab == Tab.HOME) home() else settings()
        Tab.entries.forEach { t ->
            val selected = t == tab
            tabs.addView(Ui.text(this, t.label, 15f, if (selected) Ui.ACCENT else Ui.MUTED, bold = true).apply {
                gravity = Gravity.CENTER
                minHeight = dp(48)
                isSelected = selected
                background = Ui.pressable(context, if (selected) Ui.CARD else Ui.BACKGROUND, 16)
                setOnClickListener {
                    tab = t
                    render()
                    scroll.post { scroll.scrollTo(0, 0) }
                    startPolling()
                }
            }, Ui.share(this))
        }
    }

    // ---- First open ----

    private fun renderWelcome() {
        page.addView(Ui.text(this, "Hi, I'm Pixie.", 34f, bold = true), Ui.full(this, 28))
        page.addView(
            Ui.text(this, "I live on this phone. I skip junk in YouTube Shorts, Instagram and X, block adult content, and stop you when you've had enough. And when you ask, I do things for you in other apps.", 17f, Ui.MUTED),
            Ui.full(this, 12)
        )
        val facts = card("How it uses Accessibility")
        fact(facts, "Reads", "Text on screen in YouTube, Instagram and X, and the address and text of pages in your browser. This can include other text in those apps. It gets no events from any other app.")
        fact(facts, "Looks at", "Pictures in those apps, to find adult content. They are checked on this phone, then forgotten. Chats are left out where they can be recognised. You can turn this off under Block adult content.")
        fact(facts, "Does", "Swipes past posts you chose to skip, goes back from adult content, and shows full-screen reminders. This may go against those apps' terms, so there could be a risk to your account.")
        fact(facts, "When you ask ${Config.assistantName}", "Reads the screen that's open, taps, scrolls and types, fills in forms, replies, sends messages, makes calls and reads your notifications. It checks with you before it sends, submits or calls, unless you switch that off. It never deletes, and stays out of payment apps.")
        fact(facts, "Keeps", "A tag and time per post, and the text of posts it saves for you. All on this phone.")
        fact(facts, "Sends", "Nothing you view. The internet is used to download the AI models, to check GitHub for new rules, and to open web pages when you ask for research or prices. Those websites then see your search, as in a browser.")
        fact(facts, "Listens", "Only while the voice popup says Listening, unless you turn on \"${Config.wakeTitle}\". Without offline speech installed, your phone's speech service may process your voice online.")
        page.addView(Ui.button(this, "I understand and agree", primary = true) {
            prefs.consented = true
            render()
            scroll.scrollTo(0, 0)
        }, Ui.full(this, 20))
    }

    private fun fact(card: LinearLayout, title: String, body: String) {
        card.addView(Ui.text(this, title, 14f, Ui.ACCENT, bold = true), Ui.full(this, 12))
        card.addView(Ui.text(this, body, 15f), Ui.full(this, 2))
    }

    // ---- Home ----

    private fun home() {
        val guardOn = serviceEnabled()
        val state = when {
            !guardOn -> "Guard is off" to Ui.ALERT
            prefs.isFocused -> "Focus is on" to Ui.ACCENT
            prefs.isPaused -> "Paused" to Ui.ALERT
            else -> "Guard is on" to Ui.LEARN
        }
        page.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(Ui.text(context, "Pixie AI", 28f, bold = true), Ui.share(context))
            addView(Ui.text(context, state.first, 13f, state.second, bold = true).apply {
                background = Ui.shape(context, Ui.CARD, 20)
                setPadding(dp(14), dp(7), dp(14), dp(7))
            })
        }, Ui.full(this))

        val installed = packageManager.getPackageInfo(packageName, 0).longVersionCode
        if (Config.latestCode > installed) card("Update ready: ${Config.latestName}").apply {
            note("If your phone says it can't be installed, go to Settings, save copies of the AI models to Downloads, uninstall this version, and then install the new one.")
            action("Get the update", true) { open(Intent(Intent.ACTION_VIEW, Uri.parse(Config.apkUrl))) }
        }
        if (Config.message.isNotEmpty()) card("News").note(Config.message)
        if (!guardOn) renderGuardSetup()
        val on = Feature.entries.filter { Features.on(this, it) }
        if (Feature.FEED in on && !prefs.modelFile.exists()) renderModel()
        if (on.any { it in setOf(Feature.PIXIE, Feature.JOBS, Feature.FILES, Feature.LAB, Feature.DESK) }) renderTalk()
        if (Feature.PIXIE in on && TalkModel.ready(this)) page.addView(Ui.button(this, "Talk to ${Config.assistantName}", primary = true) { open(TalkActivity.best(this)) }, Ui.full(this, 16))
        Feature.entries.forEach(::row)
    }

    /** One group: tap it for its page, or switch it off right here. */
    private fun row(f: Feature) {
        val on = Features.on(this, f)
        page.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.pressable(context, Ui.CARD, 22)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            minimumHeight = dp(76)
            isClickable = true
            isFocusable = true
            contentDescription = "Open ${f.title}"
            setOnClickListener { open(Intent(context, f.page)) }
            addView(ImageView(context).apply {
                setImageResource(f.icon)
                imageTintList = ColorStateList.valueOf(if (on) Ui.ACCENT else Ui.MUTED)
                background = Ui.shape(context, Ui.RAISED, 14)
                setPadding(dp(11), dp(11), dp(11), dp(11))
            }, LinearLayout.LayoutParams(dp(46), dp(46)))
            addView(Ui.column(context).apply {
                addView(Ui.text(context, f.title, 17f, if (on) Ui.TEXT else Ui.MUTED, bold = true))
                addView(Ui.text(context, Features.status(context, f), 14f, Ui.MUTED))
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14); marginEnd = dp(8) })
            addView(groupSwitch(f), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(52)))
        }, Ui.full(this, if (f == Feature.entries.first()) 16 else 10))
    }

    private fun renderGuardSetup() {
        val card = card("Turn on the guard")
        note(card, "Pixie needs it to see and act in other apps. Find Pixie AI in the list and switch it on.")
        card.addView(Ui.button(this, "Open Accessibility", primary = true) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }, Ui.full(this, 14))
        card.addView(Ui.button(this, "Show me how") { startActivity(Intent(this, GuideActivity::class.java)) }, Ui.full(this, 10))
        note(card, "Greyed out or denied? In App info, tap the three dots and choose Allow restricted settings.")
        card.addView(Ui.button(this, "Open App info") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }, Ui.full(this, 12))
    }

    // ---- Settings ----

    private fun settings() {
        page.addView(Ui.text(this, "Settings", 28f, bold = true), Ui.full(this))
        card("AI models").apply {
            val feed = prefs.modelFile.exists()
            val talk = TalkModel.ready(context)
            note("Feed model: ${if (feed) "on this phone" else "not downloaded"}\nTalking model, Gemma 4: ${if (talk) "on this phone" else if (TalkModel.fits(context)) "not downloaded" else "needs a phone with 6 GB of memory"}", Ui.TEXT)
            note("App updates keep them. Uninstalling deletes them, so save copies first if you plan to reinstall. A copy needs as much space again.")
            if (feed) action("Save the feed model to Downloads") { saveCopy(prefs.modelFile, "PixieAI-model.litertlm") }
            if (talk) {
                action("Save the talking model to Downloads") { saveCopy(TalkModel.file(context), "PixieAI-talking-model.litertlm") }
                var sure = false
                lateinit var button: TextView
                button = Ui.button(context, "Remove the talking model") { if (!sure) { sure = true; button.text = "Tap again to remove ${"%.1f GB".format(Config.talkBytes / 1e9)}" } else { TalkModel.file(context).delete(); render() } }
                addView(button, Ui.full(context, 14))
            }
        }
        card("The app").apply {
            link("Setup guide", "Animated, step by step") { open(Intent(context, GuideActivity::class.java)) }
            link("Privacy", "What it reads, and how to delete it") { open(Intent(context, PrivacyActivity::class.java)) }
            link("Report a problem", "Tell us what broke") { open(Intent(context, ReportActivity::class.java)) }
            link("Plans", "Free and Plus") { open(Intent(context, PlansActivity::class.java)) }
        }
        val manager = getSystemService(AppWidgetManager::class.java)
        if (manager.isRequestPinAppWidgetSupported) card("Widget").apply {
            note("Your goal, focus and talk on the home screen.")
            action("Add widget to home screen") { manager.requestPinAppWidget(ComponentName(context, GuardWidget::class.java), null, null) }
        }
        card("Testing").apply {
            note("Turn this on if the guard does nothing in Reels, Shorts or X. Open that feed for a few seconds, come back and share the report. It lists view names, never what you were watching.")
            action(if (prefs.testing) "Turn testing off" else "Turn testing on") { prefs.testing = !prefs.testing; Trace.on = prefs.testing; render() }
            if (prefs.report.isNotEmpty()) action("Share report") { open(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, prefs.report), "Share report")) }
        }
        card("Rules from GitHub").apply {
            note("Version ${Config.revision}. New ones arrive by themselves.")
            action("Check now") { Config.refresh(context, force = true) { answer -> runOnUiThread { say(answer); render() } } }
        }
        card("Phone safety").note(Safety(this).restReason(loading = false)?.let { "$it, so the AI model is resting. Simple rules are used." }
            ?: "The AI model rests by itself when the phone is warm, below 15% battery, in battery saver or low on memory.")
    }

    // ---- AI model ----

    private fun renderModel() {
        if (importing) {
            note(card("Copying the AI model for your feed"), "Keep this screen open.")
            return
        }
        if (ModelDownload.running) {
            val card = card("Downloading the AI model for your feed")
            modelBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                isIndeterminate = true
                progressTintList = ColorStateList.valueOf(Ui.ACCENT)
                indeterminateTintList = ColorStateList.valueOf(Ui.ACCENT)
            }
            card.addView(modelBar, Ui.full(this, 12))
            modelStatus = Ui.text(this, "Starting...", 16f, bold = true)
            card.addView(modelStatus, Ui.full(this, 6))
            note(card, "If it gets interrupted, it continues from where it stopped.")
            card.addView(Ui.button(this, "Stop") { ModelDownload.stop() }, Ui.full(this, 14))
            return
        }
        val card = card("Get the AI model for your feed")
        if (modelNote.isNotEmpty()) card.addView(Ui.text(this, modelNote, 15f, Ui.ALERT, bold = true), Ui.full(this, 8))
        if (prefs.partFile.length() > 0) note(card, "${prefs.partFile.length() / 1_000_000} MB is already on this phone.")
        note(card, "One download of about ${Config.modelBytes / 1_000_000} MB, on Wi-Fi or mobile data. It judges posts. Until then, the guard uses simple keyword rules.")
        card.addView(Ui.button(this, "Download", primary = true) { startDownload() }, Ui.full(this, 14))
        note(card, "Already have the file on this phone, or the download is not working? Choose the file, or get it with your browser.")
        card.addView(LinearLayout(this).apply {
            addView(Ui.button(this@MainActivity, "Use browser") {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Config.modelUrl))) }
            }, Ui.share(this@MainActivity))
            addView(Ui.button(this@MainActivity, "Choose file") { pickModel.launch(arrayOf("*/*")) }, Ui.share(this@MainActivity, 10))
        }, Ui.full(this, 12))
    }

    /** On the first page, because without this file the assistant can follow commands but can't hold a conversation. */
    private fun renderTalk() {
        if (Config.talkFile.isEmpty() || !TalkModel.fits(this)) return
        val name = Config.assistantName
        if (TalkModel.ready(this)) {
            if (!TalkModel.isBroken(this)) return
            val card = card("The talking model couldn't start")
            note(card, "That was the last time. You can try again.")
            card.addView(Ui.button(this, "Try again") { startActivity(TalkActivity.open(this)) }, Ui.full(this, 14))
            return
        }
        if (talkImporting) { note(card("Copying the talking model"), "Keep this screen open. It's a big file, so this can take a few minutes."); return }
        if (TalkDownload.running) {
            val card = card("Downloading the talking model")
            talkBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                isIndeterminate = true
                progressTintList = ColorStateList.valueOf(Ui.ACCENT)
                indeterminateTintList = ColorStateList.valueOf(Ui.ACCENT)
            }
            card.addView(talkBar, Ui.full(this, 12))
            talkStatus = Ui.text(this, "Starting...", 16f, bold = true)
            card.addView(talkStatus, Ui.full(this, 6))
            note(card, "Keep the app open if you can. If it stops, it continues from the same place.")
            card.addView(Ui.button(this, "Stop") { TalkDownload.stop() }, Ui.full(this, 14))
            return
        }
        val size = "%.1f GB".format(Config.talkBytes / 1e9)
        val card = card("Get the talking model")
        if (talkNote.isNotEmpty()) card.addView(Ui.text(this, talkNote, 15f, Ui.ALERT, bold = true), Ui.full(this, 8))
        val part = TalkModel.part(this).length()
        if (part > 0) note(card, "${part / 1_000_000} MB is already on this phone.")
        note(card, "$name needs this second model to have a conversation with you. Without it, $name can still find files, search the web and open apps. It's a $size download, so use Wi-Fi if your data is limited.")
        card.addView(Ui.button(this, if (part > 0) "Continue download" else "Download $size", primary = true) {
            talkNote = ""
            TalkDownload.start(TalkModel.part(this), TalkModel.file(this))
            render()
            startPolling()
        }, Ui.full(this, 14))
        card.addView(Ui.button(this, "Choose talking file") { pickTalk.launch(arrayOf("*/*")) }, Ui.full(this, 10))
    }

    /** Updates the talking model's progress. Returns true while it is still downloading. */
    private fun checkTalk(): Boolean {
        if (talkBar == null) return false
        if (!TalkDownload.running) {
            talkNote = TalkDownload.note
            if (TalkModel.ready(this)) Toast.makeText(this, "${Config.assistantName} is ready to talk", Toast.LENGTH_LONG).show()
            render()
            return false
        }
        val done = TalkDownload.done
        val total = TalkDownload.total
        talkBar?.isIndeterminate = total <= 0 || done >= total
        if (total > 0) talkBar?.progress = (done * 100 / total).toInt()
        talkStatus?.text = when {
            TalkDownload.note.isNotEmpty() -> TalkDownload.note
            total in 1..done -> "Checking the file..."
            total > 0 -> "${done * 100 / total}%, ${done / 1_000_000} of ${total / 1_000_000} MB"
            else -> "Connecting..."
        }
        return true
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
            if (prefs.modelFile.exists()) prefs.removeOldModels()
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

    private fun saveCopy(file: java.io.File, name: String) {
        Toast.makeText(this, "Saving a copy. Wait for the message that it's saved.", Toast.LENGTH_LONG).show()
        Thread {
            var target: Uri? = null
            val message = try {
                target = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                })!!
                contentResolver.openOutputStream(target)!!.use { to -> file.inputStream().use { it.copyTo(to, 1 shl 20) } }
                "Saved in Downloads. After reinstalling, tap Choose file."
            } catch (e: Exception) {
                target?.let { runCatching { contentResolver.delete(it, null, null) } }
                "The copy could not be saved. Check your free space."
            }
            runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
        }.start()
    }

    private fun importModel(uri: Uri, talking: Boolean) {
        val part = if (talking) TalkModel.part(this) else prefs.partFile
        val model = if (talking) TalkModel.file(this) else prefs.modelFile
        val size = if (talking) Config.talkBytes else Config.modelBytes
        if ((if (talking) TalkDownload.running else ModelDownload.running) || importing || talkImporting) return
        fun state(busy: Boolean, note: String) {
            if (talking) { talkImporting = busy; talkNote = note } else { importing = busy; modelNote = note }
            render()
        }
        state(true, "")
        Thread {
            val note = try {
                // Only the exact file works, so a wrong one is noticed before anything is copied.
                val found = contentResolver.openFileDescriptor(uri, "r")!!.use { it.statSize }
                if (found > 0 && found != size) "That's a different file. This one should be about ${size / 1_000_000} MB, but it's ${found / 1_000_000} MB."
                else if (part.parentFile!!.usableSpace + part.length() < size + 200_000_000L) "Free up some space first. This needs ${(size + 200_000_000L) / 1_000_000} MB."
                else {
                    contentResolver.openInputStream(uri)!!.use { from -> part.outputStream().use { from.copyTo(it, 1 shl 20) } }
                    when {
                        part.length() != size -> { part.delete(); "The file is incomplete. Download it instead." }
                        part.renameTo(model) -> ""
                        else -> { part.delete(); "The file could not be saved. Try again." }
                    }
                }
            } catch (e: Exception) {
                "The file could not be copied: ${e.message}"
            }
            runOnUiThread { state(false, note) }
        }.start()
    }

    // ---- Helpers ----

    private fun serviceEnabled(): Boolean {
        val mine = ComponentName(this, GuardService::class.java)
        return Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(":").any { ComponentName.unflattenFromString(it) == mine }
    }

    private fun note(card: LinearLayout, value: String) =
        card.addView(Ui.text(this, value, 14f, Ui.MUTED), Ui.full(this, 8))
}
