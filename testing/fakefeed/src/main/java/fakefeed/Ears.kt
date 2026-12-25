package fakefeed

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.util.Log
import java.io.File

/** A speech service that is as difficult as real ones: busy at first, then silent, and only then it hears something. */
class Ears : RecognitionService() {
    private val handler = Handler(Looper.getMainLooper())

    override fun onStartListening(intent: Intent, back: Callback) {
        calls++
        Log.i("FakeFeed", "ears call $calls offline=${intent.getBooleanExtra("android.speech.extra.PREFER_OFFLINE", false)}")
        val n = calls
        when {
            n == 1 -> back.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
            n == 2 -> Unit
            n == 3 -> {
                back.readyForSpeech(Bundle())
                handler.postDelayed({ runCatching {
                    back.beginningOfSpeech()
                    val said = File(filesDir, "say.txt").takeIf { it.exists() }?.readText()?.trim() ?: "what should I cook tonight"
                    Log.i("FakeFeed", "ears heard [$said]")
                    back.results(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(said)) })
                } }, 1500)
            }
            else -> { back.readyForSpeech(Bundle()); handler.postDelayed({ runCatching { back.error(SpeechRecognizer.ERROR_SPEECH_TIMEOUT) } }, 4000) }
        }
    }
    override fun onCancel(back: Callback) { handler.removeCallbacksAndMessages(null) }
    override fun onStopListening(back: Callback) = Unit

    companion object { private var calls = 0 }
}

/** Android lets a service use the microphone behind another app only if it was started while its own app was open. */
class EarsAwake : android.app.Service() {
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(android.app.NotificationManager::class.java).createNotificationChannel(android.app.NotificationChannel("ears", "ears", android.app.NotificationManager.IMPORTANCE_LOW))
        startForeground(1, android.app.Notification.Builder(this, "ears").setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("ears").build(), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        Log.i("FakeFeed", "ears awake")
        return START_STICKY
    }
}
