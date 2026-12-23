package com.paras.scrollguard

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
    var ended = false
    var movingUntil = 0L
    var extraPosts = 0
    var watching: Watching? = null
    var lastKey: String? = null
    val learned = mutableListOf<Pair<Long, String>>()
    var pendingQuiz: List<Pair<Long, String>>? = null
}

class GuardService : AccessibilityService() {
    private lateinit var prefs: Prefs
    private lateinit var store: Store
    private lateinit var overlay: Overlay
    private lateinit var model: LocalModel
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())

    private var session: Session? = null
    private var lastSeen = 0L
    private var lastGesture = 0L
    private var inFeed = false
    private var misses = 0
    private var checkQueued = false
    private var classifying: Job? = null

    private val check = Runnable { checkQueued = false; safely { evaluate() } }
    private val unloadModel = Runnable { scope.launch { model.unload() } }
    private val tick = object : Runnable {
        override fun run() {
            safely { onSecond() }
            if (session != null) handler.postDelayed(this, 1000)
        }
    }

    override fun onServiceConnected() {
        prefs = Prefs(this)
        store = Store(this)
        overlay = Overlay(this)
        model = LocalModel(this)
        Trace.on = prefs.testing
        Trace.log("service on")
        Config.refresh(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Videos send a constant stream of events, so look at most about three times a second.
        if (!::prefs.isInitialized || checkQueued) return
        checkQueued = true
        handler.postDelayed(check, 300)
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (::overlay.isInitialized) overlay.hideAll()
        if (::model.isInitialized) CoroutineScope(Dispatchers.Default).launch { model.unload() }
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

    private fun openApp(): Pair<String, AccessibilityNodeInfo>? {
        val window = windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !it.isInPictureInPictureMode }
            .maxByOrNull { it.layer }
        val root = window?.root ?: return null
        val app = root.packageName?.toString() ?: return null
        return if (app in Prefs.APPS && prefs.on(app) && !Config.appDisabled(app)) app to root else null
    }

    private fun onSecond() {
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
        session = s
        handler.removeCallbacks(unloadModel)
        scope.launch { model.load(prefs.modelFile); model.prepare(prefs.topics) }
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
        if (item.key == s.watching?.item?.key) return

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
            val answer = model.classify(item.text, topics)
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

    /** X posts are much shorter than a video, so three of them count as one. */
    private fun scale(s: Session) = if (s.app == Prefs.X) 3 else 1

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
        overlay.hint("Skipped: $kind", 1500)
        swipePast(s, w)
    }

    private fun swipePast(s: Session, w: Watching) {
        if (!maySwipe()) { overlay.hint("Resting for a moment", 2000); return }
        val screen = resources.displayMetrics
        val height = screen.heightPixels.toFloat()
        val startY = height * 0.75f
        val isX = s.app == Prefs.X
        val distance = if (isX) (w.item.bounds.bottom - height * 0.3f).coerceIn(height * 0.1f, height * 0.6f) else height * 0.5f
        val x = screen.widthPixels * 0.5f
        val path = Path().apply { moveTo(x, startY); lineTo(x, startY - distance) }
        // A slow drag on X stops where it is told. A quick flick moves videos by exactly one.
        val duration = if (isX) 450L else 150L
        lastGesture = SystemClock.elapsedRealtime()
        dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build(),
            null, null
        )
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
        val video = if (s.app == Prefs.YOUTUBE) "Shorts" else if (s.app == Prefs.INSTAGRAM) "Reels" else "The feed"
        if (purpose == Purpose.BROWSE) {
            val end = if (prefs.on(Prefs.FINITE_FEED)) " will end after ${prefs.number(Prefs.FEED_LIMIT) * scale(s)} posts" else " is being guarded"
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
        val grace = if (s.app == Prefs.X) 30 else 5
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

    /** Ways out of a closed feed. On X the home screen is the feed, so going back would not leave it. */
    private fun exits(s: Session): List<Pair<String, () -> Unit>> =
        if (s.app != Prefs.X) listOf("Go back" to { performGlobalAction(GLOBAL_ACTION_BACK); Unit })
        else listOf(
            "Open messages" to { s.purpose = Purpose.REPLY; startPurpose(s, Purpose.REPLY) },
            "Open search" to { s.purpose = Purpose.LOOKUP; startPurpose(s, Purpose.LOOKUP) },
        )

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
