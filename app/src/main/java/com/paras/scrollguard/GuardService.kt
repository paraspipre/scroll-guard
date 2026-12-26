package com.paras.scrollguard

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

enum class Purpose { REPLY, LOOKUP, LEARN, BROWSE }

/** The post on screen right now. */
private class Watching(val item: FeedItem) {
    var verdict: Verdict? = null
    var seconds = 0
    var skipped = false
    var counted = false
}

/** One visit to an app. It ends after a minute away. */
private class Session(val app: String, val earlierSeconds: Int) {
    val startedAt = System.currentTimeMillis()
    var purpose: Purpose? = null
    var scrollCount = 0
    var learnCount = 0
    var scrollSeconds = 0
    var secondsSinceBreak = 0
    var skipStreak = 0
    var inHome = false
    var ended = false
    var stuck = 0
    var movingUntil = 0L
    var extraPosts = 0
    var watching: Watching? = null
    var lastKey: String? = null
    val learned = mutableListOf<Pair<Long, String>>()
    var pendingQuiz: List<Pair<Long, String>>? = null
}

class GuardService : AccessibilityService() {
    companion object {
        /** Set while the guard is on. */
        @Volatile var current: GuardService? = null
            private set
    }

    private lateinit var prefs: Prefs
    private lateinit var store: Store
    private lateinit var overlay: Overlay
    private lateinit var model: LocalModel
    private lateinit var pictures: PictureCheck
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())

    private var session: Session? = null
    /** Someone is in a feed, so nothing else may use the model. */
    val inUse: Boolean get() = session != null
    private var lastSeen = 0L
    private var lastGesture = 0L
    private var inFeed = false
    private var misses = 0
    private var checkQueued = false
    private var classifying: Job? = null

    private val check = Runnable { checkQueued = false; safely { if (!guardAdult()) evaluate() } }
    // ---- Pixie's hands ----

    private var hands: Hands? = null
    @Volatile private var askedUntil = 0L

    /** A job runs on the hidden screen, and the person keeps their own. */
    private val away get() = (hands?.display ?: 0) != 0

    /** Does one thing on screen. A new request ends an unfinished one. */
    fun perform(step: Step) {
        hands?.stopped = true
        answer?.complete(false)
        val mine = Hands(this).also { hands = it }
        // Pixie was asked to open this app, so "why are you here" is already answered.
        askedUntil = android.os.SystemClock.elapsedRealtime() + 20_000
        Thread({
            Thread.sleep(700)
            runCatching { mine.step() }.onFailure { Trace.log("hands failed ${it.javaClass.simpleName} ${it.message?.take(100)}"); mine.say("That didn't work.") }
            if (hands === mine) banner(null)
        }, "hands").start()
    }

    /** Shows what the agent is doing, with a Stop button. Null removes it. */
    fun banner(text: String?) {
        // After Stop, nothing may look as if it still went on.
        if (text != null && hands?.stopped == true) return
        if (text != null) Trace.log("banner [$text]")
        handler.post { if (::overlay.isInitialized) if (text == null) overlay.clearBanner() else if (away) overlay.handle("In the background: $text", listOf("Stop" to ::halt)) else overlay.banner(text, listOf("Stop" to ::halt)) }
    }

    /** Ends whatever Pixie is doing on screen and gives the phone back. */
    fun halt() {
        Trace.log("hands stopped by the person")
        if (away) { Trace.log("hidden screen: stop"); Thread { HiddenScreen.close(this) }.start() }
        letGo()
        Crew.stop()
        overlay.hint("Stopped. It's all yours.", 2500)
    }

    /** Takes the hands off the screen, without a word about it. */
    fun letGo() {
        hands?.stopped = true
        Talker.shared(this).stopQuick()
        answer?.complete(false)
        handler.post { if (::overlay.isInitialized) overlay.clearBanner() }
    }

    @Volatile private var answer: java.util.concurrent.CompletableFuture<Boolean>? = null

    /** Asks before something reaches other people. No answer within three minutes means no. Call it off the main thread. */
    fun confirm(question: String, yes: String, small: Boolean = false, careful: Boolean = false): Boolean {
        val wait = java.util.concurrent.CompletableFuture<Boolean>().also { answer = it }
        Trace.log("confirm [$question]")
        // When something looks wrong, stopping is the first choice.
        val buttons = listOf<Pair<String, () -> Unit>>(yes.take(14) to { wait.complete(true); Unit }, "Stop" to ::halt).let { if (careful) it.reversed() else it }
        handler.post { if (small || away) overlay.handle(question, buttons) else overlay.banner(question, buttons) }
        return runCatching { wait.get(180, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(false).also { answer = null }
    }

    /** A choice that harms nobody either way. Without an answer it is the second one. Call it off the main thread. */
    fun choose(text: String, first: String, second: String, seconds: Long): Boolean {
        val wait = java.util.concurrent.CompletableFuture<Boolean>().also { answer = it }
        Trace.log("choose [$text]")
        handler.post { if (::overlay.isInitialized) overlay.handle(text, listOf(first to { wait.complete(true); Unit }, second to { wait.complete(false); Unit })) }
        return runCatching { wait.get(seconds, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(false).also { answer = null; handler.post { overlay.clearBanner() } }
    }

    fun tell(text: String) { handler.post { if (::overlay.isInitialized) overlay.hint(text, 2500) } }

    fun tapAt(x: Float, y: Float, display: Int = 0): Boolean = dispatchGesture(
        GestureDescription.Builder().setDisplayId(display).addStroke(GestureDescription.StrokeDescription(android.graphics.Path().apply { moveTo(x, y) }, 0, 60)).build(), null, null)

    fun swipeScreen(down: Boolean, display: Int = 0): Boolean {
        val screen = resources.displayMetrics
        val path = android.graphics.Path().apply { moveTo(screen.widthPixels / 2f, screen.heightPixels * if (down) 0.7f else 0.35f); lineTo(screen.widthPixels / 2f, screen.heightPixels * if (down) 0.3f else 0.75f) }
        return dispatchGesture(GestureDescription.Builder().setDisplayId(display).addStroke(GestureDescription.StrokeDescription(path, 0, 250)).build(), null, null)
    }

    /** Frees memory for a conversation. The next feed loads the small model again. */
    fun restModel() { if (::model.isInitialized) scope.launch { model.unload() } }

    /** The same, and it returns only once the memory is free. */
    suspend fun restModelNow() { if (::model.isInitialized) kotlinx.coroutines.withTimeoutOrNull(6000) { model.unload() } }

    private val unloadModel = Runnable { scope.launch { model.unload() } }
    private val tick = object : Runnable {
        override fun run() {
            safely { onSecond() }
            if (session != null) handler.postDelayed(this, 1000)
        }
    }

    override fun onServiceConnected() {
        current = this
        prefs = Prefs(this)
        store = Store(this)
        overlay = Overlay(this)
        model = LocalModel(this)
        pictures = PictureCheck(this)
        Trace.on = prefs.testing
        Trace.log("service on")
        watchApps()
        Config.refresh(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Videos send a constant stream of events, so look at most about three times a second.
        if (!::prefs.isInitialized) return
        watcher?.let { w -> if (event != null) runCatching { w.see(event) }; if (w.blocked != null) handler.post { taught() }; return }
        if (event?.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) scrolled = true
        if (checkQueued) return
        checkQueued = true
        handler.postDelayed(check, 300)
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        if (current === this) current = null
        hands?.stopped = true
        if (away) Thread { HiddenScreen.close(this) }.start()
        watcher?.end()
        watcher = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (current === this) current = null
        handler.removeCallbacksAndMessages(null)
        if (::overlay.isInitialized) overlay.hideAll()
        if (::model.isInitialized) CoroutineScope(Dispatchers.Default).launch { model.unload() }
        if (::pictures.isInitialized) pictureThread.execute { pictures.close() }
        pictureThread.shutdown()
        scope.cancel()
        super.onDestroy()
    }

    // ---- Protecting the phone ----

    private var errors = 0
    private val swipes = ArrayDeque<Long>()

    /** An error must never freeze or crash the phone. After several in a row the guard steps aside for ten minutes. */
    private fun safely(work: () -> Unit) {
        try {
            work()
            if (errors > 0) errors--
        } catch (e: Exception) {
            errors += 3
            Trace.log("error ${e.javaClass.simpleName} ${e.stackTrace.firstOrNull()}")
            prefs.lastError = "${e.javaClass.simpleName} at ${e.stackTrace.take(4).joinToString { "${it.fileName}:${it.lineNumber}" }}"
            overlay.hideAll()
            if (errors >= 15) { errors = 0; prefs.pausedUntil = System.currentTimeMillis() + 10 * 60_000L }
        }
    }

    /** At most 25 automatic swipes a minute, so it can never run away on its own. */
    private fun maySwipe(): Boolean {
        val now = SystemClock.elapsedRealtime()
        while (swipes.isNotEmpty() && now - swipes.first() > 60_000) swipes.removeFirst()
        if (swipes.size >= 25) return false
        swipes.addLast(now)
        return true
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Another app needs memory. Give back what the model uses. Levels 5 and up while running mean pressure.
        if (level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_BACKGROUND) scope.launch { model.unload() }
    }

    // ---- Which app is open ----

    /** The app in front, whichever it is. */
    private fun topApp(): Pair<String, AccessibilityNodeInfo>? {
        val window = windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !it.isInPictureInPictureMode }
            .maxByOrNull { it.layer }
        val root = window?.root ?: return null
        return (root.packageName?.toString() ?: return null) to root
    }

    /** Asks Android for events from these apps only. Browsers are included only while adult content is blocked. */
    private fun watchApps() {
        val adult = prefs.on(Prefs.BLOCK_ADULT) && prefs.consented
        // With both groups off, nothing is left to watch. Android needs at least one name, so that is this app itself.
        val apps = ((if (adult || Features.on(this, Feature.FEED)) Prefs.APPS.keys else emptySet()) + if (adult) Config.browsers.keys else emptySet()).ifEmpty { setOf(packageName) }
        val info = serviceInfo ?: return
        if (info.packageNames?.toSet() == apps.toSet()) return
        info.packageNames = apps.toTypedArray()
        serviceInfo = info
    }

    /** A group was switched on or off. */
    fun settingsChanged() = handler.post {
        if (!::overlay.isInitialized) return@post
        if (watcher == null) watchApps()
        if (!Features.on(this, Feature.FEED)) { overlay.clearLabel(); overlay.hideAll(); inFeed = false; endSession() }
    }

    fun stopJobs() = handler.post { if (watcher != null) stopWatching(); letGo() }

    // ---- Learning by watching ----

    private var watcher: Watcher? = null
    val watching: Watcher? get() = watcher

    /** Watches one job. The bar with Done stays on screen the whole time, so it is always clear that I'm looking. */
    fun teach(name: String) {
        // Android can take the service away for a moment. Then there is nothing to watch with.
        val info = serviceInfo ?: return overlay.hint("The guard is just restarting. Try again in a few seconds.", 3000)
        watcher = Watcher(this, name)
        serviceInfo = info.also(Watcher::listen)
        performGlobalAction(GLOBAL_ACTION_HOME)
        Trace.log("teaching")
        watchingBar()
    }

    private fun watchingBar() {
        val w = watcher ?: return
        overlay.handle("Watching: ${w.name.take(24)}", listOf("Done" to { taught() }, "More" to ::moreBar))
    }

    private fun moreBar() = overlay.banner("Shall I think here by myself, or stop watching?", listOf("AI step" to ::thinkingBar, "Cancel job" to { stopWatching(); overlay.hint("Okay, I forgot it.", 2000) }, "Go on" to ::watchingBar))

    /** Lets the person put a thinking step into the job they are showing. */
    private fun thinkingBar() {
        fun add(kind: String): () -> Unit = { watcher?.think(kind); watchingBar() }
        overlay.banner("What should I do here by myself?", listOf("Decide" to add(Shown.JUDGE), "Answer" to add(Shown.FILL), "Reply" to add(Shown.REPLY)))
    }

    private fun stopWatching() {
        watcher?.end()
        watcher = null
        serviceInfo?.let { serviceInfo = it.also(Watcher::rest) }
        watchApps()
        overlay.clearBanner()
    }

    private fun taught() {
        val w = watcher ?: return
        stopWatching()
        val r = w.result()
        Trace.log("taught ${r.steps.size} steps")
        if (r.steps.isEmpty()) { overlay.hint("I didn't see any taps. This app may not report them.", 3500); return }
        Routines.save(this, r)
        overlay.hint(w.blocked ?: "Got it. Say \"do ${r.name}\".", 3500)
        startActivity(JobActivity.open(this, r.name))
    }

    fun repeatRoutine(r: Routine, wish: String = "", times: Int = 1) = perform { replay(r, wish, times) }

    /** A longer message that stays until it was read. */
    fun notice(text: String) {
        Trace.log("notice [$text]")
        handler.postDelayed({ overlay.banner(text, listOf("OK" to { overlay.clearBanner() })) }, 500)
    }

    private fun openApp(): Pair<String, AccessibilityNodeInfo>? {
        if (!prefs.consented || !Features.on(this, Feature.FEED)) return null
        val (app, root) = topApp() ?: return null
        return if (app in Prefs.APPS && prefs.on(app) && !Config.appDisabled(app)) app to root else null
    }

    private fun guards(app: String) = prefs.on(app) && Features.on(this, Feature.FEED)

    private fun onSecond() {
        if (guardAdult()) return
        if (openApp() == null) {
            // One empty read can be a glitch. Two in a row means the app is gone.
            if (++misses < 2) return
            overlay.hideAll()
            inFeed = false
            if (SystemClock.elapsedRealtime() - lastSeen > 60_000) endSession()
            return
        }
        misses = 0
        evaluate()
        val s = session ?: return
        if (inFeed && !overlay.showing) {
            val w = s.watching ?: return
            w.seconds++
            s.secondsSinceBreak++
            if (w.verdict != Verdict.LEARNING) s.scrollSeconds++
        }
    }

    private fun startSession(app: String): Session {
        endSession()
        Config.refresh(this)
        val r = store.recap()
        val s = Session(app, r.total - r.seconds(Verdict.LEARNING))
        if (!prefs.on(Prefs.INTENT_CHECK)) s.purpose = Purpose.BROWSE
        if (android.os.SystemClock.elapsedRealtime() < askedUntil) s.purpose = Purpose.LOOKUP
        session = s
        handler.removeCallbacks(unloadModel)
        if (!Crew.busy) scope.launch { Talker.makeRoom(); model.load(prefs.modelFile); model.prepare(prefs.topics) }
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 1000)
        return s
    }

    private fun endSession() {
        val s = session ?: return
        finishWatching(s)
        overlay.hideAll()
        session = null
        GuardWidget.refresh(this)
        // Give the memory back if no app is opened again soon.
        handler.removeCallbacks(unloadModel)
        handler.postDelayed(unloadModel, 3 * 60_000L)
    }

    // ---- Adult content ----

    private var scrolled = false
    private var pictureOf = ""
    private var looks = 0
    private var lastPicture = 0L
    private var checkingPicture = false
    private var blockedAt = 0L
    private var blockedApp = ""
    private var blocking = false
    private val pictureThread = java.util.concurrent.Executors.newSingleThreadExecutor()

    /**
     * Runs before everything else, also during a pause. In browsers and in YouTube videos it goes back.
     * In lists it scrolls past. Returns true when it acted, so nothing else happens at the same time.
     */
    private fun guardAdult(): Boolean {
        watchApps()
        if (!prefs.on(Prefs.BLOCK_ADULT) || !prefs.consented) return false
        if (blocking) return true
        if (overlay.showing) return false
        val (app, root) = topApp() ?: return false
        if (app in Config.browsers) {
            if (adultPage(app, root)) { block(app); return true }
            checkPicture(app, screenArea(), ScreenReader.address(app, root).orEmpty())
            return false
        }
        if (app !in Prefs.APPS) return false
        val item = ScreenReader.read(app, root)
        if (item != null) {
            checkPicture(app, item.bounds, item.key)
            // Without a pause the main loop skips it and counts it.
            if (Adult.text(item.text) && (prefs.isPaused || !guards(app))) { passAdult(app, item.bounds.bottom, item.inList || app == Prefs.X); return true }
            return false
        }
        if (app == Prefs.YOUTUBE) {
            val page = ScreenReader.youTube(root)
            val half = resources.displayMetrics.heightPixels * 0.55f
            if (page.searched?.let(Adult::text) == true || (page.playing && page.adultTop != null && page.adultTop < half)) { block(app); return true }
            // The first card covers the list, so let the person answer it before scrolling.
            val cardFirst = guards(app) && !prefs.isPaused && session?.takeIf { it.app == app }?.purpose == null && prefs.on(Prefs.INTENT_CHECK)
            if (page.adultBottom != null && !cardFirst) { passAdult(app, page.adultBottom, true); return true }
        }
        if (!ScreenReader.isChat(root)) checkPicture(app, screenArea(), "page")
        return false
    }

    private fun adultPage(browser: String, root: AccessibilityNodeInfo): Boolean {
        val address = ScreenReader.address(browser, root)
        if (address != null && Adult.address(address)) return true
        val (texts, typed) = ScreenReader.pageTexts(root)
        return typed.any(Adult::text) || Adult.page(texts)
    }

    private fun screenArea(): Rect = resources.displayMetrics.let { Rect(0, (it.heightPixels * 0.1f).toInt(), it.widthPixels, (it.heightPixels * 0.92f).toInt()) }

    /** Covers the screen first, then goes back underneath. If the same page returns, it opens a clean page instead. */
    private fun block(app: String) {
        val again = blockedApp == app && SystemClock.elapsedRealtime() - blockedAt < 3 * 60_000L
        blockedApp = app
        blockedAt = SystemClock.elapsedRealtime()
        blocking = true
        Trace.log("adult blocked in $app again=$again")
        store.log(app, Verdict.ADULT, 0, true)
        overlay.show(
            "You're not allowed to watch this", "You asked me to keep adult content away.",
            listOf("OK" to { })
        )
        val browser = app in Config.browsers
        if (browser && again) openCleanPage(app) else performGlobalAction(GLOBAL_ACTION_BACK)
        handler.postDelayed({
            safely {
                val (now, root) = topApp() ?: return@safely
                if (now == app && browser && adultPage(app, root)) openCleanPage(app)
                else if (now == app && !browser && ScreenReader.youTube(root).let { it.playing || it.searched?.let(Adult::text) == true } && app == Prefs.YOUTUBE) performGlobalAction(GLOBAL_ACTION_BACK)
            }
        }, 900)
        handler.postDelayed({ blocking = false }, 2000)
    }

    private fun openCleanPage(browser: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/")).setPackage(browser).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { leave() }
    }

    private var lastPass = 0L
    private val passes = ArrayDeque<Long>()

    private fun passAdult(app: String, bottom: Int, list: Boolean) {
        if (SystemClock.elapsedRealtime() - lastPass < 900) return
        lastPass = SystemClock.elapsedRealtime()
        while (passes.isNotEmpty() && lastPass - passes.first() > 30_000) passes.removeFirst()
        passes.addLast(lastPass)
        if (passes.size > 5) {
            // Scrolling on and on would show more of it and leave no chance to tap anything.
            passes.clear()
            Trace.log("adult page left in $app")
            overlay.show("You're not allowed to watch this", "This page is full of it, so let's leave.", listOf("Take me out" to ::leave))
            return
        }
        Trace.log("adult passed in $app")
        overlay.cover("You're not allowed to watch this", 1600)
        if (!drag(bottom, list)) leave()
    }

    /**
     * Looks soon after something new appears, again shortly after because pictures load late, and then rarely.
     * [what] names the post or page. Scrolling a page counts as new.
     */
    private fun checkPicture(app: String, area: Rect, what: String) {
        if (!prefs.on(Prefs.CHECK_PICTURES)) return
        if (what != pictureOf || (scrolled && app !in Prefs.APPS)) { pictureOf = what; looks = 0 }
        scrolled = false
        val pause = when (looks) { 0 -> 900L; 1 -> 1800L; 2 -> 4000L; else -> 10_000L }
        // Pages without movement send no events, so come back by itself for the next looks.
        if (looks < 3) { handler.removeCallbacks(lookAgain); handler.postDelayed(lookAgain, pause + 100) }
        if (checkingPicture) return
        if (SystemClock.elapsedRealtime() - lastPicture < pause || SystemClock.elapsedRealtime() - lastGesture < 500) return
        val power = getSystemService(PowerManager::class.java)
        if (power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) return
        looks++
        checkingPicture = true
        lastPicture = SystemClock.elapsedRealtime()
        takeScreenshot(Display.DEFAULT_DISPLAY, pictureThread, object : TakeScreenshotCallback {
            override fun onSuccess(shot: ScreenshotResult) {
                val began = SystemClock.elapsedRealtime()
                val score = runCatching {
                    val hardware = shot.hardwareBuffer
                    val picture = Bitmap.wrapHardwareBuffer(hardware, shot.colorSpace)!!.copy(Bitmap.Config.ARGB_8888, false)
                    hardware.close()
                    val inside = Rect(area).apply { if (!intersect(0, 0, picture.width, picture.height)) setEmpty() }
                    pictures.score(picture, PictureCheck.pieces(inside)).also { picture.recycle() }
                }.onFailure { Trace.log("picture failed ${it.javaClass.simpleName} ${it.message?.take(120)}") }.getOrDefault(0f)
                Trace.log("picture score=%.2f ms=%d".format(score, SystemClock.elapsedRealtime() - began))
                handler.post { checkingPicture = false; if (score >= Config.pictureLimit) safely { adultPicture(app) } }
            }
            // Private tabs and some videos cannot be captured. Addresses and words are still checked there.
            override fun onFailure(code: Int) { handler.post { checkingPicture = false }; Trace.log("no picture code=$code") }
        })
    }

    private val lookAgain = Runnable { safely { if (!guardAdult()) Unit } }

    private fun adultPicture(app: String) {
        if (blocking || overlay.showing) return
        val (now, root) = topApp() ?: return
        if (now != app) return
        val item = if (app in Prefs.APPS) ScreenReader.read(app, root) else null
        when {
            item != null -> passAdult(app, item.bounds.bottom, item.inList || app == Prefs.X)
            app == Prefs.YOUTUBE && !ScreenReader.youTube(root).playing -> passAdult(app, (resources.displayMetrics.heightPixels * 0.8f).toInt(), true)
            else -> block(app)
        }
    }

    // ---- Main loop ----

    private fun evaluate() {
        val (app, root) = openApp() ?: return
        lastSeen = SystemClock.elapsedRealtime()
        val s = session?.takeIf { it.app == app && it.startedAt > prefs.resetAt && !(it.ended && lockIsOver()) } ?: startSession(app)
        if (prefs.isPaused) { overlay.hideAll(); finishWatching(s); inFeed = false; return }
        if (overlay.showing) return
        // On the way to messages or search. The feed is still visible for a moment.
        if (SystemClock.elapsedRealtime() < s.movingUntil) return

        val purpose = s.purpose
        if (purpose == null) { askPurpose(s); return }

        val item = ScreenReader.read(app, root)
        inFeed = item != null
        if (item == null) {
            finishWatching(s)
            if (prefs.testing) {
                overlay.label("${Prefs.APPS[app]}: no feed found on this screen")
                prefs.saveReport("${Prefs.APPS[app]}\n${ScreenReader.report(root)}")
            } else overlay.clearLabel()
            return
        }

        if (prefs.isFocused) { showFocus(s); return }
        val learningMode = purpose == Purpose.LEARN
        if (System.currentTimeMillis() < prefs.lockUntil(learningMode)) { showFeedEnded(s, learningMode); return }
        if (remindOfPurpose(s, purpose)) return
        if (breakLoop(s)) return

        // Let a swipe finish before reading what came next.
        if (SystemClock.elapsedRealtime() - lastGesture < 600) return
        val current = s.watching
        if (item.key == current?.item?.key) {
            // An adult post must not stay on screen if a swipe did not move it.
            if (current.verdict == Verdict.ADULT && SystemClock.elapsedRealtime() - lastGesture > 1500) {
                if (++s.stuck > 2) { s.stuck = 0; leave() } else swipePast(s, current)
            }
            return
        }
        s.stuck = 0

        finishWatching(s)
        // Fast swiping leaves before a verdict arrives. Those posts count too, so check the limit here as well.
        if (feedIsOver(s)) { endFeed(s, false); return }
        s.pendingQuiz?.let { s.pendingQuiz = null; runQuiz(s, it); return }
        begin(s, item)
    }

    /** Once a closed feed opens again, counting starts from zero. */
    private fun lockIsOver() = System.currentTimeMillis() >= maxOf(prefs.lockUntil(false), prefs.lockUntil(true))

    private fun begin(s: Session, item: FeedItem) {
        val w = Watching(item)
        s.inHome = item.inList
        showCount(s)
        s.watching = w
        // Coming back to the same post, for example after a card, is not a new post.
        w.counted = item.key == s.lastKey
        s.lastKey = item.key
        classifying?.cancel()
        val topics = prefs.topics
        val spoilers = if (prefs.on(Prefs.SKIP_SPOILERS) && Config.unlocked("skip_spoilers")) prefs.spoilers else emptyList()
        val quick = Rules.classify(item, topics, spoilers)
            ?: if (prefs.matchesGoal(item.text)) Verdict.LEARNING else null
        if (quick != null) { decide(s, w, quick); return }
        classifying = scope.launch {
            val began = SystemClock.elapsedRealtime()
            val answer = if (Crew.busy) null else model.classify(item.text, topics)
            Trace.log("model answer=$answer ms=${SystemClock.elapsedRealtime() - began}")
            val verdict = answer?.let { Rules.confirm(it, item) } ?: Rules.fallback(item)
            if (session === s && s.watching === w && inFeed) decide(s, w, verdict)
            if (answer != null) scope.launch { model.prepare(topics) }
        }
    }

    private fun decide(s: Session, w: Watching, verdict: Verdict) {
        w.verdict = verdict
        Trace.log("verdict $verdict")
        if (shouldSkip(s, verdict)) { skip(s, w); return }
        s.skipStreak = 0
        count(s, w)
    }

    private fun shouldSkip(s: Session, v: Verdict): Boolean {
        val strict = prefs.isLateNight() ||
            s.earlierSeconds + s.scrollSeconds > prefs.number(Prefs.DAILY_MINUTES) * 60
        return when (v) {
            Verdict.ADULT -> prefs.on(Prefs.BLOCK_ADULT)
            Verdict.AD -> prefs.on(Prefs.SKIP_ADS)
            Verdict.SPOILER -> prefs.on(Prefs.SKIP_SPOILERS)
            Verdict.LEARNING -> false
            Verdict.USEFUL -> s.purpose == Purpose.LEARN
            else -> s.purpose == Purpose.LEARN || strict || when (v) {
                Verdict.JUNK -> prefs.on(Prefs.SKIP_JUNK)
                Verdict.RAGE -> prefs.on(Prefs.SKIP_RAGE)
                Verdict.COMPARE -> prefs.on(Prefs.SKIP_COMPARE)
                else -> false
            }
        }
    }

    private fun count(s: Session, w: Watching) {
        if (w.counted) return
        w.counted = true
        if (w.verdict == Verdict.LEARNING) {
            s.learnCount++
            showCount(s)
            if (prefs.on(Prefs.FINITE_FEED) && s.learnCount > prefs.number(Prefs.LEARN_LIMIT) * scale(s)) endFeed(s, true)
            return
        }
        s.scrollCount++
        showCount(s)
        if (feedIsOver(s)) {
            endFeed(s, false)
        } else if (prefs.on(Prefs.FRICTION)) {
            val extra = s.scrollCount / scale(s) - 5
            if (extra > 0) overlay.pause("Still want this?", (1 + extra / 2).coerceAtMost(6))
        }
    }

    private fun feedIsOver(s: Session) =
        prefs.on(Prefs.FINITE_FEED) && s.scrollCount > (prefs.number(Prefs.FEED_LIMIT) + s.extraPosts) * scale(s)

    private fun showCount(s: Session) {
        val limited = prefs.on(Prefs.FINITE_FEED)
        overlay.label(
            if (s.purpose == Purpose.LEARN) "Learning ${s.learnCount}" + if (limited) " of ${prefs.number(Prefs.LEARN_LIMIT) * scale(s)}" else ""
            else "Post ${s.scrollCount}" + if (limited) " of ${(prefs.number(Prefs.FEED_LIMIT) + s.extraPosts) * scale(s)}" else ""
        )
    }

    /** X posts are much shorter than a video, so three of them count as one. Two in the Instagram home feed. */
    private fun scale(s: Session) = if (s.app == Prefs.X) 3 else if (s.watching?.item?.inList == true || s.inHome) 2 else 1

    private fun finishWatching(s: Session) {
        val w = s.watching ?: return
        s.watching = null
        classifying?.cancel()
        // Swiped away before the model answered.
        if (w.verdict == null) { w.verdict = Verdict.NEUTRAL; if (!w.counted) { w.counted = true; s.scrollCount++ } }
        val verdict = w.verdict ?: Verdict.NEUTRAL
        val id = store.log(s.app, verdict, w.seconds, w.skipped)
        val watched = !w.skipped && w.seconds >= 8
        if (watched && (verdict == Verdict.LEARNING || verdict == Verdict.USEFUL) && prefs.on(Prefs.SAVE_GOOD)) {
            store.save(s.app, w.item.text)
        }
        if (watched && verdict == Verdict.LEARNING && prefs.on(Prefs.QUIZ) && Config.unlocked("quiz")) {
            s.learned += id to w.item.text
            if (s.learned.size >= 5) { s.pendingQuiz = s.learned.toList(); s.learned.clear() }
        }
    }

    // ---- Skipping ----

    private fun skip(s: Session, w: Watching) {
        w.skipped = true
        w.counted = true
        s.skipStreak++
        if (s.skipStreak >= 8) {
            s.skipStreak = 0
            overlay.show(
                "Nothing good right now", "I skipped 8 posts in a row. Good time to stop.",
                listOf("Leave" to ::leave, "Keep looking" to { swipePast(s, w) })
            )
            return
        }
        val kind = when (w.verdict) {
            Verdict.AD -> "ad"
            Verdict.JUNK -> "junk"
            Verdict.RAGE -> "rage-bait"
            Verdict.COMPARE -> "flexing"
            Verdict.SPOILER -> "spoiler"
            else -> "not worth it now"
        }
        if (w.verdict == Verdict.ADULT) overlay.cover("You're not allowed to watch this", 1600) else overlay.hint("Skipped: $kind", 1500)
        swipePast(s, w)
    }

    private fun swipePast(s: Session, w: Watching) {
        if (!drag(w.item.bounds.bottom, s.app == Prefs.X || w.item.inList)) overlay.hint("Resting for a moment", 2000)
    }

    /** Moves the feed on. In a list just far enough to pass [bottom], in a video feed by one video. */
    private fun drag(bottom: Int, list: Boolean): Boolean {
        if (!maySwipe()) return false
        val screen = resources.displayMetrics
        val height = screen.heightPixels.toFloat()
        val startY = height * 0.75f
        val distance = if (list) (bottom - height * 0.2f).coerceIn(height * 0.15f, height * 0.6f) else height * 0.5f
        val x = screen.widthPixels * 0.5f
        val path = Path().apply { moveTo(x, startY); lineTo(x, startY - distance) }
        // A slow drag stops where it is told. A quick flick moves videos by exactly one.
        val duration = if (list) 450L else 150L
        lastGesture = SystemClock.elapsedRealtime()
        dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build(),
            null, null
        )
        return true
    }

    private fun leave() {
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    // ---- Cards ----

    private fun askPurpose(s: Session) {
        fun choose(p: Purpose): () -> Unit = { s.purpose = p; startPurpose(s, p) }
        val replies = if (s.app == Prefs.YOUTUBE) emptyList() else listOf("Reply to someone" to choose(Purpose.REPLY))
        overlay.show(
            "What are you here for?", prefs.goalLine(store.recap()),
            replies + listOf(
                "Look something up" to choose(Purpose.LOOKUP),
                "Learn something" to choose(Purpose.LEARN),
                "Just scroll a little" to choose(Purpose.BROWSE),
                "Nothing, take me out" to ::leave,
            ),
            highlight = false
        )
    }

    /** Takes the person to what they picked, and says what happens next. */
    private fun startPurpose(s: Session, purpose: Purpose) {
        val video = if (s.app == Prefs.YOUTUBE) "Shorts" else "The feed"
        if (purpose == Purpose.BROWSE) {
            val posts = prefs.number(Prefs.FEED_LIMIT) * if (s.app == Prefs.YOUTUBE) 1 else if (s.app == Prefs.X) 3 else 2
            val end = if (prefs.on(Prefs.FINITE_FEED)) " will end after $posts posts" else " is being guarded"
            overlay.hint(video + end, 3500)
            return
        }
        s.movingUntil = SystemClock.elapsedRealtime() + 2500
        // Wait for the card to go away before tapping what is under it.
        handler.postDelayed({
            val (app, root) = openApp() ?: return@postDelayed
            if (app != s.app) return@postDelayed
            val opened = ScreenReader.open(app, purpose, root)
            Trace.log("open $purpose worked=$opened")
            overlay.hint(when (purpose) {
                Purpose.REPLY -> if (opened) "Here are your messages" else "Go to your messages. I'll watch the feed."
                Purpose.LOOKUP -> if (opened) "Search for what you need" else "Tap search. I'll watch the feed."
                else -> "Only learning posts will stay"
            }, 3500)
        }, 350)
    }

    private fun remindOfPurpose(s: Session, purpose: Purpose): Boolean {
        if (purpose != Purpose.REPLY && purpose != Purpose.LOOKUP) return false
        // X opens straight on the feed, so allow time to get to messages or search.
        val grace = if (s.app == Prefs.X || s.inHome) 30 else 5
        if (s.secondsSinceBreak < grace) return false
        val reason = if (purpose == Purpose.REPLY) "reply to someone" else "look something up"
        overlay.show(
            "You came to $reason", "Is that done?",
            listOf(
                "Done, take me out" to ::leave,
                "Not yet" to { s.secondsSinceBreak = 0 },
                "I'm scrolling now" to { s.purpose = Purpose.BROWSE },
            )
        )
        return true
    }

    private fun breakLoop(s: Session): Boolean {
        val minutes = prefs.number(Prefs.LOOP_MINUTES)
        if (!prefs.on(Prefs.LOOP_BREAKER) || s.secondsSinceBreak < minutes * 60) return false
        overlay.show(
            "$minutes minutes straight", "Still worth it?",
            listOf("No, take me out" to ::leave, "Yes, keep going" to { s.secondsSinceBreak = 0 })
        )
        return true
    }

    /** Ways out of a closed feed. On X and Instagram the home screen is a feed, so going back would not leave it. */
    private fun exits(s: Session): List<Pair<String, () -> Unit>> =
        if (s.app == Prefs.YOUTUBE || (s.app == Prefs.INSTAGRAM && !onHome())) listOf("Go back" to { performGlobalAction(GLOBAL_ACTION_BACK); Unit })
        else listOf(
            "Open messages" to { s.purpose = Purpose.REPLY; startPurpose(s, Purpose.REPLY) },
            "Open search" to { s.purpose = Purpose.LOOKUP; startPurpose(s, Purpose.LOOKUP) },
        )

    private fun onHome(): Boolean = openApp()?.let { (app, root) -> ScreenReader.read(app, root)?.inList } == true

    private fun showFocus(s: Session) {
        val minutes = (prefs.focusUntil - System.currentTimeMillis() + 59_999) / 60_000L
        overlay.show(
            "Focus is on", "You closed the feeds. $minutes min left.\n${prefs.goalLine(store.recap())}",
            listOf<Pair<String, () -> Unit>>("Leave" to ::leave) + exits(s)
        )
    }

    private fun endFeed(s: Session, learning: Boolean) {
        s.ended = true
        prefs.setLock(learning, System.currentTimeMillis() + 30 * 60_000L)
        showFeedEnded(s, learning)
    }

    private fun showFeedEnded(s: Session, learning: Boolean) {
        val minutes = ((prefs.lockUntil(learning) - System.currentTimeMillis() + 59_999) / 60_000L).coerceAtLeast(1)
        val buttons = mutableListOf<Pair<String, () -> Unit>>("Leave" to ::leave)
        buttons += exits(s)
        val justEnded = s.scrollCount > 0 && s.extraPosts == 0
        if (!learning && justEnded) {
            buttons += "5 more, then stop" to { s.ended = false; s.extraPosts = 5; prefs.setLock(false, 0L) }
        }
        overlay.show(
            "You're all caught up",
            if (learning) "That's plenty to take in. The feed opens again in $minutes min."
            else "The feed opens again in $minutes min. Messages and search still work.",
            buttons
        )
    }

    private fun runQuiz(s: Session, watched: List<Pair<Long, String>>) {
        var declined = false
        overlay.show("One quick question...", "About what you just watched", listOf("Skip" to { declined = true }))
        scope.launch {
            val quiz = model.quiz(watched.map { it.second })
            // The person skipped it or left the app while the question was being written.
            if (declined || session !== s || !overlay.showing) return@launch
            val ids = watched.map { it.first }
            val failed = {
                store.countAsScrolling(ids)
                s.scrollCount += ids.size
                s.learnCount = (s.learnCount - ids.size).coerceAtLeast(0)
            }
            if (quiz == null) {
                overlay.show(
                    "Say one thing you just learned", "Out loud, in your own words.",
                    listOf("Done" to { }, "I can't remember" to { failed() })
                )
                return@launch
            }
            overlay.show(quiz.question, "", highlight = false, buttons = quiz.options.mapIndexed { i, option ->
                option to {
                    if (i == quiz.answer) {
                        overlay.show("Right!", "That one counts as learning.", listOf("Continue" to { }))
                    } else {
                        failed()
                        overlay.show(
                            "Not quite", "Answer: ${quiz.options[quiz.answer]}\n\nThese posts now count as scrolling.",
                            listOf("Continue" to { }, "Take me out" to ::leave)
                        )
                    }
                }
            })
        }
    }
}
