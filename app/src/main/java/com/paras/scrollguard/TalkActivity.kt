package com.paras.scrollguard

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.util.Locale
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** What the conversation is doing now. */
enum class Mood(val label: String) { LOADING("Waking up..."), LISTENING("Listening"), THINKING("Thinking"), TALKING("Talking. Tap to interrupt"), RESTING("Tap to talk") }

/** A soft moving circle that follows the voice. */
class Orb(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var level = 0f
    var loudness = 0f
    var mood = Mood.LOADING
        set(value) { field = value; loudness = 0f; contentDescription = value.label; invalidate() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val t = SystemClock.uptimeMillis() / 1000f
        val aim = when (mood) {
            Mood.LISTENING -> loudness
            Mood.TALKING -> 0.45f + 0.35f * sin(t * 7f) * sin(t * 3.1f)
            Mood.THINKING, Mood.LOADING -> 0.25f + 0.2f * sin(t * 3f)
            Mood.RESTING -> 0f
        }
        level += (aim - level) * 0.18f
        val base = minOf(width, height) / 2f
        paint.color = if (mood == Mood.LISTENING) Ui.LEARN else if (mood == Mood.RESTING) Ui.MUTED else Ui.ACCENT
        for (ring in 2 downTo 0) {
            paint.alpha = listOf(255, 70, 30)[ring]
            canvas.drawCircle(width / 2f, height / 2f, base * (0.5f + ring * (0.08f + 0.14f * level.coerceIn(0f, 1f))), paint)
        }
        // At rest nothing moves, so it costs no battery.
        if (mood != Mood.RESTING && isShown) postInvalidateDelayed(33)
    }
}

/** A hands-free conversation: it listens, thinks on the phone, answers aloud and listens again. */
class TalkActivity : ComponentActivity(), RecognitionListener {
    private lateinit var orb: Orb
    private lateinit var state: TextView
    private lateinit var lines: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var talker: Talker
    private var live: TextView? = null
    private var recognizer: SpeechRecognizer? = null
    private var onDevice = false
    private var speech: TextToSpeech? = null
    private var speechReady = false
    private var speaksHindi = false
    private var speaking = 0
    private var generating = false
    private var turn = 0
    private var silences = 0
    private var ready = false
    private var problem: String? = null
    private var waiting: String? = null
    private var job: Job? = null
    private val scope = MainScope()
    private var pending: List<Option> = emptyList()
    private var lastSaid = ""
    private val askFor = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        if (got.values.all { it }) think(lastSaid) else answer("Without that I can't do it. You can allow it in App info.")
    }
    private val handler = Handler(Looper.getMainLooper())

    private val askForMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listen() else rest("I need the microphone to hear you. You can allow it in App info.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Prefs(this).consented || !TalkModel.ready(this)) { startActivity(Intent(this, PixieActivity::class.java)); finish(); return }
        val pad = Ui.dp(this, 20)
        orb = Orb(this).apply { isClickable = true; isFocusable = true; setOnClickListener { tapped() } }
        state = Ui.text(this, "", 17f, Ui.MUTED).apply { gravity = Gravity.CENTER; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        lines = Ui.column(this)
        scroll = ScrollView(this).apply { addView(lines) }
        // Keeps the newest words in view, also when the text below the circle takes more room.
        val newest = View.OnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom -> if (bottom - top != oldBottom - oldTop) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) } }
        lines.addOnLayoutChangeListener(newest)
        scroll.addOnLayoutChangeListener(newest)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(Ui.BACKGROUND)
            setPadding(pad, pad, pad, pad)
            addView(Ui.text(this@TalkActivity, Config.assistantName, 30f, bold = true), Ui.full(this@TalkActivity, 8))
            addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = pad / 2 })
            addView(orb, LinearLayout.LayoutParams(Ui.dp(this@TalkActivity, 170), Ui.dp(this@TalkActivity, 170)).apply { gravity = Gravity.CENTER_HORIZONTAL })
            addView(state, Ui.full(this@TalkActivity))
            addView(Ui.button(this@TalkActivity, "End talk") { finish() }, Ui.full(this@TalkActivity, 16))
        })
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        speech = TextToSpeech(this) { status -> speechReady = status == TextToSpeech.SUCCESS; if (speechReady) voice() }
        speech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = spoken(utteranceId)
            @Deprecated("Required by Android")
            override fun onError(utteranceId: String?) = spoken(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) = spoken(utteranceId)
        })
        onDevice = SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
        talker = Talker.shared(this)
        mood(Mood.LOADING)
        waiting = intent.getStringExtra(SAID)
        if (waiting?.let(Talker::goodbye) == true) { finish(); return }
        waiting?.let { bubble(it, true) }
        waiting?.takeIf { Talker.inDanger(it) }?.let { waiting = null; answer(Talker.HELP) }
        load()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val said = intent.getStringExtra(SAID) ?: return
        // Danger, commands and goodbye need no model, so they never wait for it.
        if (ready || problem != null || Talker.inDanger(said) || Talker.goodbye(said)) heard(said) else { waiting = said; bubble(said, true) }
    }

    private fun load() {
        scope.launch {
            problem = talker.load()
            ready = problem == null
            if (isDestroyed) return@launch
            val first = waiting
            waiting = null
            when {
                problem != null -> { bubble(problem!!, false); rest() }
                first != null -> think(first)
                lines.childCount > 0 -> settle()
                else -> { bubble("Hi, I'm ${Config.assistantName}. What's on your mind?", false); say("Hi, I'm ${Config.assistantName}. What's on your mind?"); settle() }
            }
        }
    }

    private fun voice() {
        val wanted = listOf(Locale.forLanguageTag("en-IN"), Locale.getDefault(), Locale.US)
        wanted.firstOrNull { (speech?.isLanguageAvailable(it) ?: -2) >= TextToSpeech.LANG_COUNTRY_AVAILABLE }?.let { speech?.language = it }
    }

    private fun mood(now: Mood) { orb.mood = now; state.text = now.label }

    private fun rest(why: String? = null) {
        mood(Mood.RESTING)
        if (why != null) state.text = why
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun bubble(text: String, mine: Boolean): TextView {
        val view = Ui.text(this, text, 17f).apply {
            val p = Ui.dp(this@TalkActivity, 14)
            setPadding(p, p * 2 / 3, p, p * 2 / 3)
            background = Ui.shape(this@TalkActivity, if (mine) Ui.RAISED else Ui.CARD, 18)
            setTextIsSelectable(true)
        }
        lines.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = if (mine) Gravity.END else Gravity.START
            topMargin = Ui.dp(this@TalkActivity, 10)
            if (mine) marginStart = Ui.dp(this@TalkActivity, 40) else marginEnd = Ui.dp(this@TalkActivity, 40)
        })
        while (lines.childCount > 60) lines.removeViewAt(0)
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        return view
    }

    /** Interrupts the answer, or starts listening again. */
    private fun tapped() {
        if (!ready) { if (problem != null) { problem = null; mood(Mood.LOADING); load() }; return }
        if (orb.mood == Mood.LISTENING) { recognizer?.cancel(); rest(); return }
        quiet()
        silences = 0
        listen()
    }

    /** Ends the answer that is being made or spoken. */
    private fun quiet() {
        turn++
        talker.stop()
        generating = false
        speaking = 0
        speech?.stop()
    }

    // ---- Listening ----

    private fun listen() {
        if (isFinishing || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { askForMic.launch(Manifest.permission.RECORD_AUDIO); return }
        if (!onDevice && !SpeechRecognizer.isRecognitionAvailable(this)) { rest("Install or enable Speech Services by Google, then tap."); return }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        mood(Mood.LISTENING)
        recognizer?.destroy()
        recognizer = (if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(this) else SpeechRecognizer.createSpeechRecognizer(this)).apply {
            setRecognitionListener(this@TalkActivity)
            startListening(Ears.intent(this@TalkActivity))
        }
    }

    private fun words(results: Bundle?) = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()

    override fun onPartialResults(partialResults: Bundle?) { words(partialResults).takeIf { it.isNotEmpty() && orb.mood == Mood.LISTENING }?.let { state.text = it } }
    override fun onResults(results: Bundle?) { Ears.best(this, Ears.all(results)).let { if (it.isEmpty()) onError(SpeechRecognizer.ERROR_NO_MATCH) else heard(it) } }
    override fun onRmsChanged(rmsdB: Float) { orb.loudness = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f) }

    override fun onError(error: Int) {
        if (orb.mood != Mood.LISTENING) return
        val nothing = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
        if (nothing) { if (++silences < 2) handler.postDelayed({ if (orb.mood == Mood.LISTENING) listen() }, 300) else rest(); return }
        // Usually the offline language is not installed. Use the phone's normal speech service instead.
        if (onDevice) { onDevice = false; listen(); return }
        rest(if (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) "Offline speech isn't installed and there's no internet." else "I couldn't hear you. Tap to try again.")
    }

    // ---- Answering ----

    private fun heard(said: String) {
        silences = 0
        quiet()
        bubble(said, true)
        think(said)
    }

    private fun think(said: String) {
        val mine = ++turn
        mood(Mood.THINKING)
        if (Talker.goodbye(said)) { answer("Bye. Talk soon."); handler.postDelayed({ finish() }, 2500); return }
        if (Talker.inDanger(said)) { answer(Talker.HELP); settle(); return }
        job = scope.launch {
            // Opening, finding and searching work here as well.
            val chosen = pending.takeIf { it.isNotEmpty() }?.let { Answers.pick(said, it) }
            pending = emptyList()
            lastSaid = said
            val action = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { chosen?.run?.invoke() ?: Assistant(this@TalkActivity).action(said, talking = true) }.getOrNull() }
            if (mine != turn) return@launch
            if (action != null && !(action.unsure && ready)) { act(action); return@launch }
            // No fixed pattern fits. If it could be a request, the model works out which one.
            val understand = Understand(this@TalkActivity)
            if (ready && chosen == null && (action != null || understand.maybe(said))) {
                val meant = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { understand.request(said) }.getOrNull() }
                if (mine != turn) return@launch
                (meant?.takeUnless { it.unsure && action != null } ?: action)?.let { act(it); return@launch }
            }
            problem?.let { answer(it); rest(); return@launch }
            live = bubble("...", false)
            generating = true
            var shown = ""
            var rest = ""
            val began = SystemClock.elapsedRealtime()
            var first = 0L
            val whole = talker.ask(said) { piece ->
                runOnUiThread {
                    if (mine != turn) return@runOnUiThread
                    if (first == 0L) first = SystemClock.elapsedRealtime() - began
                    shown += piece
                    live?.text = shown.replace(Regex("[*#`]+"), "").trim()
                    val (ready, left) = Talker.sentences(rest + piece)
                    rest = left
                    ready.forEach(::say)
                }
            }
            // Pieces were posted to this same thread, so by now all of them have been handled.
            handler.post {
                if (mine != turn) return@post
                if (rest.isNotBlank()) say(rest)
                if (whole.isEmpty()) live?.text = "Say that again?"
                Trace.log("talk answer [${if (Trace.on) whole.replace("\n", " ") else ""}] first=$first ms=${SystemClock.elapsedRealtime() - began}")
                generating = false
                settle()
            }
        }
    }

    private fun act(reply: Reply) {
        Trace.log("talk action [${reply.say}] open=${reply.open?.data ?: reply.open?.component?.packageName} choices=${reply.choices.size}")
        answer(reply.say)
        reply.choices.forEach { found -> lines.addView(FoundRow.of(this, found) { go(Finder.view(found)) }, Ui.full(this, 10)) }
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        if (reply.needs.isNotEmpty()) { lines.addView(Ui.button(this, "Allow", primary = true) { askFor.launch(reply.needs.toTypedArray()) }, Ui.full(this, 10)); return }
        pending = reply.options
        reply.options.forEach { o -> lines.addView(Ui.button(this, o.label, primary = o.yes) { if (pending.isNotEmpty()) heard(o.label) }, Ui.full(this, 10)) }
        if (reply.then != null && reply.open == null) { rest(); moveTaskToBack(true) }
        if (reply.open != null) { rest(); go(reply.open) } else settle()
        reply.then?.let { GuardService.current?.perform(it) }
    }

    private fun go(open: Intent) { runCatching { startActivity(open) }.onFailure { bubble("No app on this phone can open that.", false) } }

    private fun answer(text: String) { bubble(text, false); say(text) }

    private fun say(text: String) {
        val clean = Talker.speakable(text)
        if (clean.isEmpty() || !speechReady) return
        val hindi = Regex("[\\u0900-\\u097F]").containsMatchIn(clean)
        if (hindi != speaksHindi) { speaksHindi = hindi; if (hindi) runCatching { speech?.language = Locale.forLanguageTag("hi-IN") } else voice() }
        if (speech?.speak(clean, TextToSpeech.QUEUE_ADD, null, "$turn") == TextToSpeech.SUCCESS) { speaking++; if (orb.mood != Mood.RESTING) mood(Mood.TALKING) }
    }

    private fun spoken(id: String?) {
        handler.post { if (id == "$turn") { speaking = (speaking - 1).coerceAtLeast(0); settle() } }
    }

    /** Listens again once everything has been said. */
    private fun settle() {
        if (generating || speaking > 0 || orb.mood == Mood.RESTING || orb.mood == Mood.LISTENING) return
        Trace.log("talk listens again")
        handler.postDelayed({ if (!generating && speaking == 0 && orb.mood != Mood.RESTING && orb.mood != Mood.LISTENING) listen() }, 250)
    }

    override fun onReadyForSpeech(params: Bundle?) = Unit
    override fun onBeginningOfSpeech() { silences = 0 }
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEndOfSpeech() = Unit
    override fun onEvent(eventType: Int, params: Bundle?) = Unit

    private val leave = Runnable { finish() }

    override fun onStart() {
        super.onStart()
        handler.removeCallbacks(leave)
        active = true
        WakeService.pause()
    }

    /** Never listens in the background, and gives the memory back if nobody returns. */
    override fun onStop() {
        super.onStop()
        active = false
        WakeService.resume()
        handler.postDelayed(leave, 2 * 60_000L)
        if (::orb.isInitialized && ready) { recognizer?.cancel(); quiet(); rest() }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        speech?.shutdown()
        scope.cancel()
        if (::talker.isInitialized) { talker.stop(); CoroutineScope(Dispatchers.Default).launch { talker.forget() } }
        super.onDestroy()
    }

    companion object {
        const val SAID = "said"
        /** True while the conversation is on screen. */
        @Volatile var active = false
            private set
        fun open(context: Context, said: String? = null) = Intent(context, TalkActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply { if (said != null) putExtra(SAID, said) }
        /** The conversation if it can run here, otherwise the quick popup for commands. */
        fun best(context: Context): Intent = if (ready(context)) open(context) else Intent(context, VoiceActivity::class.java)
        fun ready(context: Context) = TalkModel.ready(context) && TalkModel.fits(context) && !TalkModel.isBroken(context)
    }
}
