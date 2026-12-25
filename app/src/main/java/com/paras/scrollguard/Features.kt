package com.paras.scrollguard

import android.content.Context
import android.content.Intent

/** Everything the app can do, one page and one switch each. The first page lists them in this order. */
enum class Feature(val title: String, val icon: Int, val page: Class<*>) {
    FEED("Stop doomscrolling", R.drawable.ic_feed, FeedActivity::class.java),
    ADULT("Block adult content", R.drawable.ic_adult, AdultActivity::class.java),
    PIXIE("Pixie assistant", R.drawable.ic_mic, PixieActivity::class.java),
    JOBS("Jobs", R.drawable.ic_jobs, MissionActivity::class.java),
    FILES("Find my files", R.drawable.ic_files, FilesActivity::class.java),
    SCAM("Scam check", R.drawable.ic_scam, ScamActivity::class.java),
    DESK("AI server", R.drawable.ic_server, DeskActivity::class.java),
    LAB("Lab", R.drawable.ic_lab, LabActivity::class.java),
}

/** The switches. A group that is off does nothing at all: it doesn't run, listen, answer or use battery. */
object Features {
    private fun key(f: Feature) = "feature_${f.name.lowercase()}"

    fun on(context: Context, f: Feature): Boolean = Prefs(context).let { prefs ->
        when (f) {
            Feature.ADULT -> prefs.on(Prefs.BLOCK_ADULT)
            Feature.DESK -> prefs.sp.getBoolean(Desk.ON, false)
            else -> prefs.sp.getBoolean(key(f), true)
        }
    }

    /** False if it can't simply be switched on, because something has to be set up on its page first. */
    fun set(context: Context, f: Feature, on: Boolean): Boolean {
        val app = context.applicationContext
        if (f == Feature.DESK) {
            if (on && (Desk.key(app).isEmpty() || !TalkModel.ready(app))) return false
            DeskService.turn(app, on)
            return true
        }
        Prefs(app).sp.edit().putBoolean(if (f == Feature.ADULT) Prefs.BLOCK_ADULT else key(f), on).apply()
        Trace.log("feature ${f.name} on=$on")
        when (f) {
            Feature.FEED, Feature.ADULT -> { GuardService.current?.settingsChanged(); GuardWidget.refresh(app) }
            Feature.PIXIE -> if (on) WakeService.startIfOn(app) else WakeService.sleep(app)
            Feature.JOBS -> if (!on) { Crew.stop(); GuardService.current?.stopJobs() }
            Feature.FILES -> if (on) { if (Finder.allowed(app)) FinderJob.plan(app) } else { Finder.stop(); FinderJob.cancel(app) }
            else -> Unit
        }
        return true
    }

    /** The answer when something is asked for that is switched off. It can be switched on right there. */
    fun off(context: Context, f: Feature) = Reply("${f.title} is switched off.", stay = true, options = listOf(
        Option("Switch it on", yes = true) { set(context, f, true); Reply("It's on. Now say that again.", stay = true) },
        Option("Leave it off") { Reply("Okay.") }))

    /** One line for the list: how it is going, or what is missing. */
    fun status(context: Context, f: Feature): String {
        val prefs = Prefs(context)
        if (!on(context, f)) return if (f == Feature.DESK) "Off. For RetailMind" else "Off"
        val guard = GuardService.current != null
        return when (f) {
            Feature.FEED -> {
                val recap = Store(context).let { s -> try { s.recap() } finally { s.close() } }
                val used = (recap.total - recap.seconds(Verdict.LEARNING)) / 60
                when {
                    !guard -> "Needs the guard"
                    prefs.isFocused -> "Feeds are closed"
                    prefs.isPaused -> "Paused"
                    else -> "$used of ${prefs.number(Prefs.DAILY_MINUTES)} min today"
                }
            }
            Feature.ADULT -> if (guard) "Browsers, YouTube, Instagram, X" else "Needs the guard"
            Feature.PIXIE -> if (TalkModel.ready(context)) "Talk, messages, calls, taps" else "Commands only for now"
            Feature.JOBS -> Routines.all(context).size.let { if (it == 0) "Say it, or show it once" else if (it == 1) "1 job learned" else "$it jobs learned" }
            Feature.FILES -> if (!Finder.allowed(context)) "Not set up yet" else Finder(context).let { x -> try { x.progress() } finally { x.close() } }.let { (done, all) -> if (all == 0) "Ready" else "$done of $all pictures read" }
            Feature.SCAM -> "Check a call or message"
            Feature.DESK -> Desk.status
            Feature.LAB -> "${Trial.entries.size + 1} experiments"
        }
    }
}

// ---- Stop doomscrolling ----

class FeedActivity : PageActivity() {
    override fun build() {
        if (!group(Feature.FEED, "Pixie skips junk in YouTube Shorts, Instagram and X, and stops you when you've had enough.")) return
        val store = Store(this)
        val recap = try { store.recap() } finally { store.close() }
        needGuard()
        day(recap)
        closeFeeds()
        unlock()
        goal(recap)
        card(null).apply {
            link("Rules", "Apps, limits, what to skip, your topics") { open(Intent(this@FeedActivity, RulesActivity::class.java)) }
            link("Saved posts", "Good posts you can find again") { open(Intent(this@FeedActivity, SavedActivity::class.java)) }
            link("Your week", "A picture of your week to share") { open(Intent(this@FeedActivity, RecapActivity::class.java)) }
            link("Buddy", "Compare weeks with a friend") { open(Intent(this@FeedActivity, BuddyActivity::class.java)) }
        }
    }

    private fun day(recap: Recap) {
        val learning = recap.seconds(Verdict.LEARNING)
        val useful = recap.seconds(Verdict.USEFUL)
        val scrolling = recap.total - learning - useful
        val limit = prefs.number(Prefs.DAILY_MINUTES)
        val used = (recap.total - learning) / 60
        card(null).apply {
            addView(android.widget.LinearLayout(context).apply {
                gravity = android.view.Gravity.BOTTOM
                addView(Ui.text(context, "$used", 64f, if (used > limit) Ui.ALERT else Ui.TEXT, bold = true))
                addView(Ui.text(context, "min scrolled\nof $limit today", 15f, Ui.MUTED).apply { setPadding(dp(12), 0, 0, dp(8)) })
            }, Ui.full(context))
            strip(listOf(learning to Ui.LEARN, useful to Ui.USEFUL, scrolling to Ui.ALERT), limit * 60, 16, 18)
            fun time(seconds: Int) = if (seconds < 60) "$seconds sec" else "${seconds / 60} min"
            legend(Ui.LEARN, "Learning", time(learning), 16)
            legend(Ui.USEFUL, "Useful", time(useful), 8)
            legend(Ui.ALERT, "Everything else", time(scrolling), 8)
            legend(Ui.RAISED, "Skipped for you", "${recap.skipped} posts", 8)
        }
    }

    private fun android.widget.LinearLayout.strip(parts: List<Pair<Int, Int>>, whole: Int, height: Int, top: Int) =
        addView(Strip(context).apply { set(parts, whole) }, android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.MATCH_PARENT, dp(height)).apply { topMargin = dp(top) })

    private fun android.widget.LinearLayout.legend(color: Int, label: String, value: String, top: Int) = addView(android.widget.LinearLayout(context).apply {
        gravity = android.view.Gravity.CENTER_VERTICAL
        addView(android.view.View(context).apply { background = Ui.shape(context, color, 6) }, android.widget.LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(10) })
        addView(Ui.text(context, label, 15f, Ui.MUTED), Ui.share(context))
        addView(Ui.text(context, value, 15f, bold = true))
    }, Ui.full(context, top))

    private fun closeFeeds() = card("Close the feeds").run {
        note("Messages and search in YouTube and Instagram keep working.")
        val commands = Commands(context)
        fun run(action: () -> String): () -> Unit = { say(action()); GuardWidget.refresh(context); refresh() }
        addView(android.widget.LinearLayout(context).apply {
            addView(Ui.button(context, "30 min", action = run { commands.focus(30) }), Ui.share(context))
            addView(Ui.button(context, "1 hour", action = run { commands.focus(60) }), Ui.share(context, 10))
            addView(Ui.button(context, "2 hours", action = run { commands.focus(120) }), Ui.share(context, 10))
        }, Ui.full(context, 14))
        addView(if (prefs.isPaused) Ui.button(context, "Resume the guard", action = run { commands.resume() }) else Ui.button(context, "Pause the guard for 10 min", action = run { commands.pause(10) }), Ui.full(context, 10))
    }

    /** For testing. Shown only while a feed is closed. */
    private fun unlock() {
        val until = maxOf(prefs.focusUntil, prefs.lockUntil(false), prefs.lockUntil(true))
        if (System.currentTimeMillis() >= until) return
        card("Testing").apply {
            note("Feeds are closed until ${android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(until))}.")
            action("Unlock now") { prefs.unlockAll(); GuardWidget.refresh(context); refresh() }
        }
    }

    private fun goal(recap: Recap) = card(if (prefs.goal.isEmpty()) "Set a goal by talking" else prefs.goal).run {
        if (prefs.goal.isEmpty()) note("Say: my goal is to learn Python for 30 minutes a day.")
        else {
            val done = prefs.goalDone(recap)
            note("$done of ${prefs.goalMinutes} min today")
            strip(listOf(minOf(done, prefs.goalMinutes) to Ui.LEARN), prefs.goalMinutes, 10, 12)
        }
        if (Features.on(context, Feature.PIXIE)) action("Talk") { open(TalkActivity.best(context)) }
        note("Also try: focus for 1 hour, stop after 10 reels, show me more fitness, I did 20 minutes.")
    }
}

class RulesActivity : PageActivity() {
    override fun build() {
        heading("Rules", "What Pixie does in your feeds.")
        card("Guard these apps").apply { Prefs.APPS.forEach { (key, label) -> toggle(key, label) } }
        card("Skip for me").apply { listOf(Prefs.SKIP_JUNK, Prefs.SKIP_RAGE, Prefs.SKIP_COMPARE, Prefs.SKIP_ADS, Prefs.SKIP_SPOILERS).forEach { toggle(it) } }
        card("Help me stop").apply {
            toggle(Prefs.INTENT_CHECK)
            toggle(Prefs.FINITE_FEED)
            stepper(Prefs.FEED_LIMIT, "Posts", 5, 5..200)
            stepper(Prefs.LEARN_LIMIT, "Learning posts", 5, 5..200)
            toggle(Prefs.FRICTION)
            toggle(Prefs.LOOP_BREAKER)
            stepper(Prefs.LOOP_MINUTES, "Interrupt after", 5, 5..120) { "$it min" }
        }
        card("Get stricter").apply {
            note("In strict mode, only learning and useful posts get through.")
            stepper(Prefs.DAILY_MINUTES, "After scrolling", 5, 5..300) { "$it min" }
            toggle(Prefs.LATE_NIGHT)
            stepper(Prefs.LATE_HOUR, "Late night starts", 1, 18..23) { "${it - 12} PM" }
        }
        card("Your taste").apply {
            field(Prefs.TOPICS, "Keep posts about", "fitness, finance")
            field(Prefs.SPOILERS, "Hide spoilers for", "show or match names")
        }
        card("Extras").apply { toggle(Prefs.QUIZ); toggle(Prefs.SAVE_GOOD) }
    }
}

class SavedActivity : PageActivity() {
    override fun build() {
        heading("Saved posts", "Learning and useful posts you watched for a while.")
        val store = Store(this)
        val posts = try { store.saved() } finally { store.close() }
        if (posts.isEmpty()) { card("Nothing saved yet").note("Watch a learning or useful post for 8 seconds and it lands here."); return }
        posts.forEach { post ->
            card(null).apply {
                addView(Ui.text(context, Prefs.APPS[post.app].orEmpty(), 13f, Ui.ACCENT, bold = true), Ui.full(context))
                addView(Ui.text(context, post.text.substringBefore(" | "), 16f).apply { maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END }, Ui.full(context, 6))
                addView(android.widget.LinearLayout(context).apply {
                    addView(Ui.button(context, "Find it again") { search(post) }, Ui.share(context))
                    addView(Ui.button(context, "Remove") { Store(context).let { s -> try { s.deleteSaved(post.id) } finally { s.close() } }; refresh() }, Ui.share(context, 10))
                }, Ui.full(context, 14))
            }
        }
    }

    /** Android does not expose the post's link, so this searches for its caption. */
    private fun search(post: SavedPost) {
        val query = android.net.Uri.encode(post.text.substringBefore(" | ").take(90))
        open(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(when (post.app) {
            Prefs.YOUTUBE -> "https://www.youtube.com/results?search_query=$query"
            Prefs.X -> "https://x.com/search?q=$query"
            else -> "https://www.google.com/search?q=" + android.net.Uri.encode("instagram reel ") + query
        })))
    }
}

// ---- Block adult content ----

class AdultActivity : PageActivity() {
    override fun build() {
        if (!group(Feature.ADULT, "Pixie takes you out of adult pages and scrolls past adult posts. It works even while the guard is paused.")) return
        needGuard()
        card("How it works").note("It goes back in browsers and YouTube videos, scrolls past in Instagram, X and lists, and tells you why. Words, addresses and pictures are checked on this phone and then forgotten.")
        card("Pictures").apply {
            toggle(Prefs.CHECK_PICTURES)
            note("Pictures take about a second to check. Private browser tabs can't be checked for pictures.")
        }
        card("Stronger, in every app").apply {
            note("A family DNS stops adult sites in every app before they load.")
            action("Copy DNS name and open settings") {
                getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("DNS", "family.cloudflare-dns.com"))
                say("Copied. Open Private DNS, choose provider hostname, and paste.")
                open(Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS))
            }
        }
    }
}

// ---- Find my files ----

class FilesActivity : PageActivity() {
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val again = object : Runnable { override fun run() { refresh(); if (Finder.busy) handler.postDelayed(this, 1500) } }
    private val photos = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) {
        if (Finder.allowed(this)) read() else say("Without this I can't find photos. You can allow it in App info.")
        refresh()
    }
    private val folder = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            // Read access only. The write permission that Android offers here is not taken.
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            Finder(this).use { it.folder = uri }
            read()
        }
        refresh()
    }

    private fun read() { FinderJob.plan(this); Finder.start(this, 400); watch() }
    private fun watch() { handler.removeCallbacks(again); handler.postDelayed(again, 800) }
    override fun onResume() { super.onResume(); if (Finder.busy) watch() }
    override fun onPause() { handler.removeCallbacks(again); super.onPause() }

    override fun build() {
        if (!group(Feature.FILES, "Say \"find my Aadhaar card\" or \"show screenshots from yesterday\". I never delete or change your files.")) return
        val finder = Finder(this)
        val (done, all) = finder.progress()
        val chosen = finder.folder
        finder.close()
        card("Photos and videos").apply {
            if (!Finder.allowed(context)) {
                note("I read the text and things in your pictures on this phone, so \"Aadhaar card\" finds the right one. Nothing is sent. Numbers in the text are never written down.")
                action("Allow reading photos", true) { photos.launch(Finder.permissions()) }
            } else {
                note(if (all == 0) "No pictures looked at yet." else "$done of $all pictures read.", Ui.TEXT)
                val ready = TalkModel.ready(context)
                note(if (ready) "Each picture takes a few seconds. The rest are read while the phone is charging and you're not using it. I rest when it's warm or the battery is low." else "I find them by name and date for now. To know what's in them, I need the talking model. Get it on the first page.")
                if (Finder.busy) action("Stop reading") { Finder.stop(); watch() } else if (ready && (done < all || all == 0)) action("Read now") { read() }
            }
        }
        card("Documents").apply {
            note(if (chosen == null) "PDFs and other files need one folder that you choose. Android doesn't offer the main Downloads folder here, so pick a folder inside it, or Documents." else "Looking in: ${android.provider.DocumentsContract.getTreeDocumentId(chosen).substringAfter(':').ifEmpty { "your storage" }}")
            action(if (chosen == null) "Choose a folder" else "Choose another folder") {
                runCatching { folder.launch(android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents")) }.onFailure { say("This phone has no folder picker.") }
            }
        }
        if (Features.on(this, Feature.PIXIE)) card("Try it").apply { note("Say: find my PAN card."); action("Talk", true) { open(TalkActivity.best(context)) } }
        if (all > 0) card("Forget what I read").action("Clear my notes") { Finder.stop(); Finder(this).use { it.forget() }; say("Cleared. Your files are untouched."); refresh() }
    }
}

// ---- Lab ----

class LabActivity : PageActivity() {
    override fun build() {
        if (!group(Feature.LAB, "Play with the AI on your phone. Mark the ones worth building into an app.")) return
        val ready = TalkModel.ready(this)
        card("Hidden screen").apply {
            note("Jobs run on a second screen that nobody sees, and you keep using your phone.")
            if (HiddenScreen.on(context)) note(if (HiddenScreen.state(context) == HiddenScreen.State.READY) "On" else "Shizuku isn't running", Ui.USEFUL)
            addView(Ui.button(context, "Look") { open(Intent(context, HiddenActivity::class.java)) }.apply { contentDescription = "Open Hidden screen" }, Ui.full(context, 14))
        }
        Trial.entries.forEach { t ->
            card(t.title).apply {
                note(t.pitch)
                val mark = LabNotes.get(context, t)
                if (mark.isNotEmpty()) note(if (mark == "yes") "Worth building" else "Not useful", if (mark == "yes") Ui.USEFUL else Ui.MUTED)
                if (t.needsModel && !ready) note("Needs the talking model. Get it on the first page.")
                else addView(Ui.button(context, "Try it") { open(Intent(context, TrialActivity::class.java).putExtra("trial", t.name)) }.apply { contentDescription = "Try ${t.title}" }, Ui.full(context, 14))
            }
        }
    }
}
