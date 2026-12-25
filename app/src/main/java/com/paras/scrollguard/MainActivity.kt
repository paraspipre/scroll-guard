package com.paras.scrollguard

import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ClipboardManager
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
    private enum class Tab(val label: String) { TODAY("Today"), RULES("Rules"), SAVED("Saved"), LAB("Lab"), MORE("More") }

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
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        store = Store(this)
        intent.getStringExtra("tab")?.let { name -> tab = Tab.entries.firstOrNull { it.name == name } ?: tab }
        Config.refresh(this)
        Reminders.weekly(this)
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
        WakeService.startIfOn(this)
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
        talkStatus = null
        talkBar = null
        if (!prefs.consented) { renderWelcome(); return }
        when (tab) {
            Tab.TODAY -> renderToday()
            Tab.RULES -> renderRules()
            Tab.SAVED -> renderSaved()
            Tab.LAB -> renderLab()
            Tab.MORE -> renderMore()
        }
        Tab.entries.forEach { t ->
            val selected = t == tab
            tabs.addView(Ui.text(this, t.label, 15f, if (selected) Ui.ACCENT else Ui.MUTED, bold = true).apply {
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
        page.addView(Ui.text(this, "Hi, I'm Pixie.", 34f, bold = true), Ui.full(this, 28))
        page.addView(
            Ui.text(this, "I live on this phone. I skip junk in YouTube Shorts, Instagram and X, block adult content, and stop you when you've had enough. And when you ask, I do things for you in other apps.", 17f, Ui.MUTED),
            Ui.full(this, 12)
        )
        val facts = card("How it uses Accessibility")
        fact(facts, "Reads", "Text on screen in YouTube, Instagram and X, and the address and text of pages in your browser. This can include other text in those apps. It gets no events from any other app.")
        fact(facts, "Looks at", "Pictures in those apps, to find adult content. They are checked on this phone, then forgotten. Chats are left out where they can be recognised. You can turn this off in Rules.")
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

    // ---- Today ----

    private fun renderToday() {
        val guardOn = serviceEnabled()
        val recap = store.recap()
        val state = when {
            !guardOn -> "Guard is off" to Ui.ALERT
            prefs.isFocused -> "Focus is on" to Ui.ACCENT
            prefs.isPaused -> "Paused" to Ui.ALERT
            else -> "Guard is on" to Ui.LEARN
        }
        page.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(Ui.text(this@MainActivity, "Pixie AI", 22f, bold = true), Ui.share(this@MainActivity))
            addView(Ui.text(this@MainActivity, state.first, 13f, state.second, bold = true).apply {
                background = Ui.shape(this@MainActivity, Ui.CARD, 20)
                setPadding(dp(14), dp(7), dp(14), dp(7))
            })
        }, Ui.full(this))

        val installed = packageManager.getPackageInfo(packageName, 0).longVersionCode
        if (Config.latestCode > installed) {
            val card = card("Update ready: ${Config.latestName}")
            note(card, "If your phone says it can't be installed, go to Rules, save copies of the AI models to Downloads, uninstall this version, and then install the new one.")
            card.addView(Ui.button(this, "Get the update", primary = true) {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Config.apkUrl))) }
            }, Ui.full(this, 14))
        }
        if (Config.message.isNotEmpty()) note(card("News"), Config.message)
        if (!guardOn) renderGuardSetup()
        if (!prefs.modelFile.exists()) renderModel()
        renderTalk()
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
        note(card, "Find Pixie AI in the list and switch it on.")
        card.addView(Ui.button(this, "Open Accessibility", primary = true) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }, Ui.full(this, 14))
        card.addView(Ui.button(this, "Show me how") { startActivity(Intent(this, GuideActivity::class.java)) }, Ui.full(this, 10))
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
            addView(Ui.text(this@MainActivity, "$used", 64f, if (used > limit) Ui.ALERT else Ui.TEXT, bold = true))
            addView(Ui.text(this@MainActivity, "min scrolled\nof $limit today", 15f, Ui.MUTED).apply {
                setPadding(dp(12), 0, 0, dp(8))
            })
        }, Ui.full(this))
        card.addView(Strip(this).apply {
            set(listOf(learning to Ui.LEARN, useful to Ui.USEFUL, scrolling to Ui.ALERT), limit * 60)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(16)).apply { topMargin = dp(18) })
        legend(card, Ui.LEARN, "Learning", time(learning), 16)
        legend(card, Ui.USEFUL, "Useful", time(useful), 8)
        legend(card, Ui.ALERT, "Everything else", time(scrolling), 8)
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
            card.addView(Strip(this).apply { set(listOf(minOf(done, prefs.goalMinutes) to Ui.LEARN), prefs.goalMinutes) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(10)).apply { topMargin = dp(12) })
        }
        card.addView(Ui.button(this, "Talk", primary = true) {
            startActivity(TalkActivity.best(this))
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

        val adult = card("Adult content")
        note(adult, "Goes back in browsers and YouTube videos, scrolls past in Instagram, X and lists, and tells you why. It works even while the guard is paused.")
        toggle(adult, Prefs.BLOCK_ADULT)
        toggle(adult, Prefs.CHECK_PICTURES)
        note(adult, "Pictures take about a second to check, and private browser tabs can't be checked for pictures. For a stronger block, also use a family DNS: it stops adult sites in every app before they load.")
        adult.addView(Ui.button(this, "Copy DNS name and open settings") {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("DNS", "family.cloudflare-dns.com"))
            Toast.makeText(this, "Copied. Open Private DNS, choose provider hostname, and paste.", Toast.LENGTH_LONG).show()
            runCatching { startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
        }, Ui.full(this, 12))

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
            note(model, "Already on this phone. App updates keep it. Uninstalling deletes it, so save a copy first if you plan to reinstall. The copy needs as much space again.")
            model.addView(Ui.button(this, "Save a copy to Downloads") { saveCopy(prefs.modelFile, "PixieAI-model.litertlm") }, Ui.full(this, 14))
            if (TalkModel.ready(this)) model.addView(Ui.button(this, "Save the talking model too") { saveCopy(TalkModel.file(this), "Pixie AI-talking-model.litertlm") }, Ui.full(this, 10))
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
            thumbTintList = ColorStateList(states, intArrayOf(Ui.ACCENT, Ui.MUTED))
            trackTintList = ColorStateList(states, intArrayOf(android.graphics.Color.rgb(124, 84, 78), Ui.RAISED))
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

    // ---- More ----

    private fun renderMore() {
        page.addView(Ui.text(this, "More", 30f, bold = true), Ui.full(this))
        fun link(card: LinearLayout, title: String, body: String, screen: Class<*>) = card.addView(Ui.column(this).apply {
            background = Ui.pressable(this@MainActivity, Ui.CARD, 14)
            minimumHeight = dp(56)
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            addView(Ui.text(this@MainActivity, title, 17f, bold = true))
            addView(Ui.text(this@MainActivity, body, 14f, Ui.MUTED))
            setOnClickListener { startActivity(Intent(this@MainActivity, screen)) }
        }, Ui.full(this, 10))
        val pixie = card("Assistant")
        link(pixie, Config.assistantName, "Finds your files, searches the web, opens apps", PixieActivity::class.java)
        link(pixie, "AI server for RetailMind", "Answers its questions with Gemma 4 on this phone", DeskActivity::class.java)
        val you = card("You")
        link(you, "Your week", "A picture of your week to share", RecapActivity::class.java)
        link(you, "Buddy", "Compare weeks with a friend", BuddyActivity::class.java)
        link(you, "Scam check", "Check a call or message", ScamActivity::class.java)
        val app = card("The app")
        link(app, "Setup guide", "Animated, step by step", GuideActivity::class.java)
        link(app, "Privacy", "What it reads, and how to delete it", PrivacyActivity::class.java)
        link(app, "Plans", "Free and Plus", PlansActivity::class.java)
        link(app, "Report a problem", "Tell us what broke", ReportActivity::class.java)
        val rules = card("Rules from GitHub")
        note(rules, "Version ${Config.revision}. New ones arrive by themselves.")
        rules.addView(Ui.button(this, "Check now") {
            Config.refresh(this, force = true) { answer -> runOnUiThread { Toast.makeText(this, answer, Toast.LENGTH_LONG).show(); render() } }
        }, Ui.full(this, 14))
        val safe = card("Phone safety")
        note(safe, Safety(this).restReason(loading = false)?.let { "$it, so the AI model is resting. Simple rules are used." }
            ?: "The AI model rests by itself when the phone is warm, below 15% battery, in battery saver or low on memory.")
    }

    // ---- Lab ----

    private fun renderLab() {
        page.addView(Ui.text(this, "Lab", 30f, bold = true), Ui.full(this))
        note(card("Play with the AI on your phone"), "${Trial.entries.size} experiments. Everything runs on this phone. Mark the ones worth building into an app.")
        Trial.entries.forEach { t ->
            val card = card(t.title)
            note(card, t.pitch)
            val mark = LabNotes.get(this, t)
            if (mark.isNotEmpty()) card.addView(Ui.text(this, if (mark == "yes") "Worth building" else "Not useful", 13f, if (mark == "yes") Ui.USEFUL else Ui.MUTED, bold = true), Ui.full(this, 8))
            if (t.needsModel && !TalkModel.ready(this)) note(card, "Needs the talking model. Get it on Today.")
            else card.addView(Ui.button(this, "Try it") { startActivity(Intent(this, TrialActivity::class.java).putExtra("trial", t.name)) }.apply { contentDescription = "Try ${t.title}" }, Ui.full(this, 14))
        }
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
            card.addView(Ui.text(this, Prefs.APPS[post.app].orEmpty(), 13f, Ui.ACCENT, bold = true), Ui.full(this))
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
            val card = card("Talk with $name")
            note(card, if (TalkModel.isBroken(this)) "The talking model couldn't start last time. You can try again." else "Discuss anything, or ask for a file, a web search or an app.")
            card.addView(Ui.button(this, "Start talking", primary = true) { startActivity(TalkActivity.open(this)) }, Ui.full(this, 14))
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
