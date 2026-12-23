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
import android.view.Gravity
import android.view.Window
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** A small popup: it listens once, does what was asked, answers aloud and closes. */
class VoiceActivity : ComponentActivity(), RecognitionListener {
    private lateinit var heard: TextView
    private lateinit var reply: TextView
    private lateinit var again: Button
    private var recognizer: SpeechRecognizer? = null
    private var onDevice = false
    private var speech: TextToSpeech? = null
    private var speechReady = false
    private val handler = Handler(Looper.getMainLooper())
    private val close = Runnable { finish() }

    private val askForMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listen() else reply.text = "I need the microphone to hear you. You can allow it in App info."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        super.onCreate(savedInstanceState)
        val pad = (24 * resources.displayMetrics.density).toInt()
        heard = TextView(this).apply { textSize = 22f; gravity = Gravity.CENTER }
        reply = TextView(this).apply { textSize = 17f; gravity = Gravity.CENTER; setPadding(0, pad / 2, 0, pad / 2) }
        again = Button(this).apply {
            text = "Talk again"
            isAllCaps = false
            setOnClickListener { start() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumWidth = (300 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            addView(heard)
            addView(reply)
            addView(again)
        })
        speech = TextToSpeech(this) { status -> speechReady = status == TextToSpeech.SUCCESS }
        speech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) { handler.removeCallbacks(close) }
            override fun onDone(utteranceId: String?) { handler.postDelayed(close, 1200) }
            @Deprecated("Required by Android")
            override fun onError(utteranceId: String?) { handler.postDelayed(close, 3000) }
        })
        if (!Prefs(this).consented) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        start()
    }

    private fun start() {
        handler.removeCallbacks(close)
        speech?.stop()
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
        reply.text = "Try: focus for 30 minutes"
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
        heard.text = said
        val answer = Commands(this).run(said)
        GuardWidget.refresh(this)
        reply.text = answer
        handler.postDelayed(close, 6000)
        if (speechReady) speech?.speak(answer, TextToSpeech.QUEUE_FLUSH, null, "reply")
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
        super.onDestroy()
    }
}
