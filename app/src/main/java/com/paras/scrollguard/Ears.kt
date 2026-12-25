package com.paras.scrollguard

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Helps the phone's speech recognizer with names it can't know. */
object Ears {
    fun intent(context: Context, offline: Boolean) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        // This doesn't mean "if possible". It forbids the internet, so without the offline language nothing would work.
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, offline)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        // Names of contacts are far more likely than words that only sound like them.
        if (Build.VERSION.SDK_INT >= 33) runCatching { putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(listOf(Config.assistantName, "WhatsApp") + People.names(context).take(300))) }
    }

    fun all(results: Bundle?): List<String> = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().map { it.trim() }.filter { it.isNotEmpty() }

    /** The recognizer offers several guesses. One that names a real contact beats the first one. */
    fun best(context: Context, guesses: List<String>): String {
        if (guesses.size > 1 && People.allowed(context)) guesses.firstOrNull { g ->
            val name = when (val r = Reach.parse(g)) { is Reach.Message -> r.name; is Reach.Call -> r.name; else -> null }
            name != null && People.find(context, name, sounds = false).isNotEmpty()
        }?.let { return it }
        return guesses.firstOrNull().orEmpty()
    }
}

/** What a screen wants to know while it listens. */
interface Listener {
    fun words(soFar: String)
    fun loud(level: Float) = Unit
    fun heard(said: String)
    fun silence()
    fun failed(why: String)
}

/**
 * Listens for one sentence. The first try often fails for reasons nobody can see: the wake phrase still holds the
 * microphone, the offline language isn't installed, or the speech service was asleep. Those are solved here quietly.
 */
class Hearing(private val context: Context, private val screen: Listener) {
    private val handler = Handler(Looper.getMainLooper())
    private val sp = Prefs(context).sp
    private var recognizer: SpeechRecognizer? = null
    private var round = 0
    private var tries = 0
    private var avoidOffline = false

    fun start() {
        stop()
        tries = 0
        WakeService.pause()
        waitForMicrophone(++round, 0)
    }

    fun stop() {
        round++
        handler.removeCallbacksAndMessages(null)
        runCatching { recognizer?.cancel(); recognizer?.destroy() }
        recognizer = null
    }

    private fun waitForMicrophone(mine: Int, waited: Int) {
        if (mine != round) return
        if (WakeService.holding && waited < 2000) handler.postDelayed({ waitForMicrophone(mine, waited + 50) }, 50) else begin()
    }

    private fun offline() = !avoidOffline && SpeechRecognizer.isOnDeviceRecognitionAvailable(context) &&
        System.currentTimeMillis() - sp.getLong(NO_OFFLINE, 0L) > WEEK

    private fun begin() {
        val mine = ++round
        val offline = offline()
        if (!offline && !SpeechRecognizer.isRecognitionAvailable(context)) { screen.failed("Install or enable Speech Services by Google, then try again."); return }
        runCatching { recognizer?.destroy() }
        var started = false
        recognizer = (if (offline) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { started = true }
                override fun onBeginningOfSpeech() { started = true }
                override fun onRmsChanged(rmsdB: Float) { if (mine == round) screen.loud(((rmsdB + 2f) / 12f).coerceIn(0f, 1f)) }
                override fun onPartialResults(partialResults: Bundle?) { if (mine == round) Ears.all(partialResults).firstOrNull()?.let(screen::words) }
                override fun onResults(results: Bundle?) {
                    if (mine != round) return
                    started = true
                    val said = Ears.best(context, Ears.all(results))
                    if (said.isEmpty()) screen.silence() else screen.heard(said)
                }
                override fun onError(error: Int) { if (mine == round) { started = true; trouble(error, offline) } }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            startListening(Ears.intent(context, offline))
        }
        // A service that was asleep sometimes never answers the first time.
        handler.postDelayed({ if (mine == round && !started) trouble(SILENT, offline) }, 5000)
    }

    private fun trouble(error: Int, offline: Boolean) {
        val network = error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
        if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) Trouble.note(context, "listening error=$error offline=$offline try=$tries")
        when (next(error, offline, tries)) {
            Next.SILENCE -> screen.silence()
            Next.ONLINE -> { sp.edit().putLong(NO_OFFLINE, System.currentTimeMillis()).apply(); begin() }
            Next.AGAIN -> {
                tries++
                if (offline && tries >= 2) avoidOffline = true
                val mine = ++round
                handler.postDelayed({ if (mine == round) begin() }, 250L * tries)
            }
            Next.GIVE_UP -> screen.failed(when {
                network -> "Offline speech isn't installed and there's no internet."
                error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "The speech service isn't allowed to use the microphone. Allow it for Speech Services by Google in App info."
                else -> "I couldn't hear you. Tap to try again."
            })
        }
    }

    enum class Next { SILENCE, ONLINE, AGAIN, GIVE_UP }

    companion object {
        private const val NO_OFFLINE = "speech_no_offline"
        private const val WEEK = 7 * 24 * 3_600_000L
        const val SILENT = -1

        /** What to do about a problem. Kept apart so it can be tested. */
        fun next(error: Int, offline: Boolean, tries: Int): Next = when {
            error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> Next.SILENCE
            offline && (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) -> Next.ONLINE
            error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> Next.GIVE_UP
            !offline && (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) && tries >= 1 -> Next.GIVE_UP
            tries < 3 -> Next.AGAIN
            else -> Next.GIVE_UP
        }
    }
}

/** The last few hiccups, without anything that was said. They go into the report, so a problem can be found. */
object Trouble {
    fun note(context: Context, what: String) {
        Trace.log(what)
        val sp = Prefs(context).sp
        val time = java.text.SimpleDateFormat("d MMM HH:mm:ss", java.util.Locale.ENGLISH).format(java.util.Date())
        sp.edit().putString("trouble", (sp.getString("trouble", "").orEmpty().lines().filter { it.isNotEmpty() } + "$time $what").takeLast(12).joinToString("\n")).apply()
    }
    fun all(context: Context) = Prefs(context).sp.getString("trouble", "").orEmpty()
}
