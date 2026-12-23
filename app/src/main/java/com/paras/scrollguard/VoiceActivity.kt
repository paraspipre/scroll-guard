package com.paras.scrollguard

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Window
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** A small popup: it listens once, does what was asked, answers aloud and closes. */
class VoiceActivity : ComponentActivity(), RecognitionListener {
    private lateinit var heard: TextView
    private lateinit var reply: TextView
    private lateinit var again: TextView
    private lateinit var list: LinearLayout
    private var recognizer: SpeechRecognizer? = null
    private var onDevice = false
    private var speech: TextToSpeech? = null
    private var speechReady = false
    private val handler = Handler(Looper.getMainLooper())
    private val close = Runnable { finish() }
    private val question = Regex("^(what|why|who|when|where|which|should|could|would|is|are|am|do|does|tell me|explain|hi|hello|good morning|good evening)\\b")
    private val starts = Regex("(let's |lets |let us |i want to |can we )?(talk|chat|discuss|have a (talk|chat|conversation|discussion))( to me| with me| with you| to you)?")

    private val askForMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listen() else reply.text = "I need the microphone to hear you. You can allow it in App info."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        super.onCreate(savedInstanceState)
        val pad = Ui.dp(this, 24)
        heard = Ui.text(this, "", 26f, bold = true)
        reply = Ui.text(this, "", 17f, Ui.MUTED)
        list = Ui.column(this)
        again = Ui.button(this, "Talk again", primary = true) { start() }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumWidth = Ui.dp(this@VoiceActivity, 320)
            background = Ui.shape(this@VoiceActivity, Ui.CARD, 28)
            setPadding(pad, pad, pad, pad)
            addView(heard, Ui.full(this@VoiceActivity))
            addView(reply, Ui.full(this@VoiceActivity, 10))
            addView(list, Ui.full(this@VoiceActivity))
            addView(again, Ui.full(this@VoiceActivity, 22))
        })
        speech = TextToSpeech(this) { status -> speechReady = status == TextToSpeech.SUCCESS }
        speech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) { handler.removeCallbacks(close) }
            override fun onDone(utteranceId: String?) { if (utteranceId == "reply") handler.postDelayed(close, 1200) }
            @Deprecated("Required by Android")
            override fun onError(utteranceId: String?) { handler.postDelayed(close, 3000) }
        })
        if (!Prefs(this).consented) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        WakeService.pause()
        // Automatic tests have no voice. This works only while testing is switched on.
        val typed = intent.getStringExtra("say")
        if (Trace.on && typed != null) answer(typed) else start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val typed = intent.getStringExtra("say")
        if (Trace.on && typed != null) answer(typed) else start()
    }

    private fun start() {
        handler.removeCallbacks(close)
        speech?.stop()
        list.removeAllViews()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            onDevice = SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
            listen()
        } else {
            onDevice = SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
            askForMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun listen() {
        recognizer?.destroy()
        if (!onDevice && !SpeechRecognizer.isRecognitionAvailable(this)) {
            heard.text = "No speech service found"
            reply.text = "Install or enable Speech Services by Google, then try again."
            return
        }
        heard.text = "Listening..."
        reply.text = "Try: find my Aadhaar card, or open WhatsApp"
        recognizer = (if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        else SpeechRecognizer.createSpeechRecognizer(this)).apply {
            setRecognitionListener(this@VoiceActivity)
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            })
        }
    }

    private fun words(results: Bundle?): String =
        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    override fun onPartialResults(partialResults: Bundle?) {
        words(partialResults).takeIf { it.isNotEmpty() }?.let { heard.text = it }
    }

    override fun onResults(results: Bundle?) {
        val said = words(results)
        if (said.isEmpty()) { onError(SpeechRecognizer.ERROR_NO_MATCH); return }
        answer(said)
    }

    /** Looking through files can take a moment, so it happens off the main thread. */
    private fun answer(said: String) {
        handler.removeCallbacks(close)
        speech?.stop()
        heard.text = said
        reply.text = "One moment..."
        list.removeAllViews()
        Thread {
            val talk = TalkActivity.ready(this)
            // Anything that is not a request becomes a conversation.
            if (talk && (starts.matches(Assistant.clean(said)) || runCatching { Assistant(this).action(said, talking = true) }.getOrNull()?.also { r -> runOnUiThread { if (!isDestroyed) show(r) } } == null)) {
                runOnUiThread { if (!isDestroyed) { startActivity(TalkActivity.open(this, said.takeUnless { starts.matches(Assistant.clean(it)) })); finish() } }
                return@Thread
            }
            if (talk) return@Thread
            // Say what is missing instead of "I didn't get that".
            val clean = Assistant.clean(said)
            val chatty = !Talker.inDanger(said) && runCatching { Assistant(this).action(said, talking = true) }.getOrNull() == null
            if (starts.matches(clean) || (chatty && (question.containsMatchIn(clean) || !Commands.knows(clean)))) { runOnUiThread { if (!isDestroyed) offerTalk() }; return@Thread }
            val result = runCatching { Assistant(this).handle(said) }.getOrElse { Trace.log("assistant failed ${it.javaClass.simpleName} ${it.message?.take(80)}"); Reply("Something went wrong. Try again.") }
            runOnUiThread { if (!isDestroyed) show(result) }
        }.start()
    }

    private fun offerTalk() {
        if (Config.talkFile.isEmpty() || !TalkModel.fits(this)) {
            show(Reply("This phone doesn't have enough memory for conversations. I can still find files, search the web and open apps.", stay = true))
            return
        }
        show(Reply(if (TalkModel.ready(this)) "My talking model couldn't start last time. You can try again on the first page." else "I need my talking model for that. You can download it on the first page.", stay = true))
        list.addView(Ui.button(this, "Go to the first page") {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            finish()
        }, Ui.full(this, 14))
    }

    private fun show(result: Reply) {
        Trace.log("reply [${result.say}] open=${result.open?.data ?: result.open?.component?.packageName} choices=${result.choices.size}")
        GuardWidget.refresh(this)
        reply.text = result.say
        result.choices.forEach { found -> list.addView(FoundRow.of(this, found) { go(Finder.view(found)); handler.postDelayed(close, 500) }, Ui.full(this, 10)) }
        // A list waits for a tap.
        if (result.choices.isEmpty() && !result.stay) handler.postDelayed(close, if (result.open != null) 2500 else 6000)
        if (speechReady) speech?.speak(result.say, TextToSpeech.QUEUE_FLUSH, null, if (result.choices.isEmpty() && !result.stay) "reply" else "list")
        result.open?.let(::go)
    }

    private fun go(open: Intent) {
        runCatching { startActivity(open) }.onFailure { reply.text = "No app on this phone can open that." }
    }

    override fun onError(error: Int) {
        if (onDevice && error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
            // Usually the offline language is not installed. Use the phone's normal speech service instead.
            onDevice = false
            listen()
            return
        }
        heard.text = "I didn't catch that"
        reply.text = if (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
            "Offline speech isn't installed and there's no internet." else "Tap Talk again and speak after it says Listening."
    }

    override fun onReadyForSpeech(params: Bundle?) = Unit
    override fun onBeginningOfSpeech() = Unit
    override fun onRmsChanged(rmsdB: Float) = Unit
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEndOfSpeech() = Unit
    override fun onEvent(eventType: Int, params: Bundle?) = Unit

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        speech?.shutdown()
        if (!TalkActivity.active) WakeService.resume()
        super.onDestroy()
    }
}
