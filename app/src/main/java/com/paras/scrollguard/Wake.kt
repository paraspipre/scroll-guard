package com.paras.scrollguard

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.PowerManager
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

/** The small speech model that listens for the name. About 41 MB, downloaded once. */
object WakeModel {
    fun folder(context: Context) = File(context.filesDir, "wake/${Config.wakeFolder}")
    fun ready(context: Context) = File(folder(context), "ready").exists()
    @Volatile var note = ""
        private set
    @Volatile var running = false
        private set

    fun download(context: Context, done: () -> Unit) {
        synchronized(this) { if (running || ready(context)) return; running = true; note = "Downloading..." }
        val app = context.applicationContext
        Thread {
            note = try { fetch(app); "" } catch (e: Exception) { "The download failed: ${e.message ?: "no connection"}. Try again." }
            running = false
            done()
        }.start()
    }

    private fun fetch(context: Context) {
        val root = File(context.filesDir, "wake").apply { mkdirs() }
        val zip = File(root, "part.zip")
        val digest = MessageDigest.getInstance("SHA-256")
        val connection = URL(Config.wakeUrl).openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 30_000
        try {
            val total = connection.contentLengthLong
            var got = 0L
            connection.inputStream.use { input -> zip.outputStream().use { output ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n); digest.update(buffer, 0, n); got += n
                    if (total > 0) note = "Downloading: ${got * 100 / total}%"
                }
            } }
        } finally { connection.disconnect() }
        check(digest.digest().joinToString("") { "%02x".format(it) } == Config.wakeHash) { zip.delete(); "the file arrived damaged" }
        note = "Unpacking..."
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val entry = z.nextEntry ?: break
                val target = File(root, entry.name)
                // A prepared zip could try to write outside its folder.
                check(target.canonicalPath.startsWith(root.canonicalPath + File.separator)) { "the file is not valid" }
                if (entry.isDirectory) target.mkdirs() else { target.parentFile!!.mkdirs(); target.outputStream().use { z.copyTo(it) } }
            }
        }
        zip.delete()
        File(folder(context), "ready").createNewFile()
    }
}

/** Decides whether a piece of sound contains the phrase. Kept apart from the microphone so it can be tested. */
class WakeEar(folder: File) : AutoCloseable {
    private val model = Model(folder.absolutePath)
    private val recognizer = Recognizer(model, 16000f, JSONArray(listOf(Config.wakePhrase, "[unk]")).toString()).apply { setWords(true) }
    private var noise = 200.0
    private var quiet = 100
    private val before = ArrayDeque<ShortArray>()

    /** Takes 100 ms of sound. Silence costs almost nothing, because only louder parts reach the recognizer. */
    fun hear(sound: ShortArray, count: Int): Boolean {
        var sum = 0.0
        for (i in 0 until count) sum += sound[i].toDouble() * sound[i]
        val loud = sqrt(sum / count.coerceAtLeast(1))
        val speech = loud > noise * 2.2 && loud > 120
        if (!speech) noise = (noise * 0.97 + loud * 0.03).coerceIn(40.0, 3000.0)
        if (!speech && quiet > 8) {
            before.addLast(sound.copyOf(count))
            while (before.size > 4) before.removeFirst()
            return false
        }
        // The first moments of a word are soft, so what came just before is included.
        while (before.isNotEmpty()) before.removeFirst().let { recognizer.acceptWaveForm(it, it.size) }
        quiet = if (speech) 0 else quiet + 1
        val ended = recognizer.acceptWaveForm(sound, count)
        val result = if (ended) recognizer.result else if (quiet > 8) recognizer.finalResult else return false
        return matches(result)
    }

    override fun close() { recognizer.close(); model.close() }

    companion object {
        fun matches(result: String): Boolean {
            val json = JSONObject(result)
            if (Config.wakePhrase !in json.optString("text")) return false
            val words = json.optJSONArray("result") ?: return false
            val name = Config.wakePhrase.split(' ')
            return (0 until words.length()).map { words.getJSONObject(it) }.filter { it.optString("word") in name }.all { it.optDouble("conf") >= Config.wakeConfidence }
        }
    }
}

/** Listens for the name while the screen is on. Off unless switched on. Sound is never saved or sent. */
class WakeService : Service() {
    @Volatile private var alive = false
    private var thread: Thread? = null
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { if (intent.action == Intent.ACTION_SCREEN_ON) listen() else rest() }
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == OFF) { Prefs(this).sp.edit().putBoolean(KEY, false).apply(); stopSelf(); return START_NOT_STICKY }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Listening for the name", NotificationManager.IMPORTANCE_LOW))
        val off = PendingIntent.getService(this, 1, Intent(this, WakeService::class.java).setAction(OFF), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Say \"${Config.wakeTitle}\"").setContentText("Listening on this phone only, while the screen is on.")
            .addAction(Notification.Action.Builder(null, "Turn off", off).build()).setOngoing(true).build()
        try {
            startForeground(9, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (e: Exception) {
            // Android lets the microphone start only while the app is open, for example not right after a restart.
            Trace.log("wake could not start ${e.javaClass.simpleName}")
            askToOpen(this)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!alive) {
            alive = true
            current = this
            registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) })
            listen()
        }
        return START_NOT_STICKY
    }

    @Synchronized private fun listen() {
        if (!alive || thread != null || !WakeModel.ready(this) || !getSystemService(PowerManager::class.java).isInteractive) return
        thread = Thread({ loop() }, "wake").also { it.start() }
    }

    @Synchronized private fun rest() { val t = thread; thread = null; t?.interrupt() }

    private fun mine() = thread === Thread.currentThread()

    private fun loop() {
        var heard = false
        try {
            WakeEar(WakeModel.folder(this)).use { ear ->
                Trace.log("wake listening")
                val test = File(getExternalFilesDir(null), "wake_test.pcm")
                if (Trace.on && test.exists()) test.inputStream().use { heard = fromFile(ear, it) } else heard = fromMicrophone(ear)
            }
        } catch (e: Throwable) { Trace.log("wake stopped ${e.javaClass.simpleName} ${e.message?.take(80)}") }
        if (heard && mine()) {
            synchronized(this) { thread = null }
            Trace.log("wake heard")
            // The accessibility service may open a screen from the background. Without it a notification has to do.
            val popup = Intent(this, VoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            GuardService.current?.startActivity(popup) ?: run { Reminders.notify(this, 5, "Yes?", "Tap to talk to ${Config.assistantName}.", popup); listenSoon() }
        }
    }

    private fun fromFile(ear: WakeEar, input: InputStream): Boolean {
        val bytes = ByteArray(3200); val sound = ShortArray(1600)
        while (mine()) {
            var n = 0
            while (n < bytes.size) { val r = input.read(bytes, n, bytes.size - n); if (r < 0) break; n += r }
            if (n < 2) return false
            for (i in 0 until n / 2) sound[i] = ((bytes[2 * i + 1].toInt() shl 8) or (bytes[2 * i].toInt() and 255)).toShort()
            if (ear.hear(sound, n / 2)) return true
        }
        return false
    }

    private fun fromMicrophone(ear: WakeEar): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false
        val size = maxOf(AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 12800)
        val microphone = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
        holding = true
        val audio = getSystemService(AudioManager::class.java)
        val power = getSystemService(PowerManager::class.java)
        try {
            microphone.startRecording()
            val sound = ShortArray(1600)
            while (mine()) {
                // Never during a call, and not while the phone needs to save power or cool down.
                if (audio.mode != AudioManager.MODE_NORMAL || power.isPowerSaveMode || power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) {
                    microphone.stop()
                    Thread.sleep(5000)
                    microphone.startRecording()
                    continue
                }
                val n = microphone.read(sound, 0, sound.size)
                if (n < 0) return false
                if (n > 0 && ear.hear(sound, n)) return true
            }
        } catch (e: InterruptedException) { return false } finally { runCatching { microphone.stop() }; microphone.release(); holding = false }
        return false
    }

    private fun listenSoon() { android.os.Handler(mainLooper).postDelayed({ listen() }, 1500) }

    override fun onDestroy() {
        if (alive) { alive = false; unregisterReceiver(screen) }
        rest()
        if (current === this) current = null
        super.onDestroy()
    }

    companion object {
        const val KEY = "wake_on"
        private const val OFF = "off"
        private const val CHANNEL = "wake"
        @Volatile private var current: WakeService? = null

        /** True while the microphone is still open here, also for a moment after [pause]. */
        @Volatile var holding = false
            private set

        /** The popup needs the microphone for itself. */
        fun pause() { current?.rest() }
        fun resume() { current?.listenSoon() }

        /** Call only while a screen of the app is open. */
        fun startIfOn(context: Context) {
            if (Prefs(context).sp.getBoolean(KEY, false) && Features.on(context, Feature.PIXIE) && WakeModel.ready(context) && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                runCatching { context.startForegroundService(Intent(context, WakeService::class.java)) }
        }
        /** Stops listening, but remembers that the person wants it. */
        fun sleep(context: Context) { context.stopService(Intent(context, WakeService::class.java)) }
        fun turnOff(context: Context) { Prefs(context).sp.edit().putBoolean(KEY, false).apply(); context.stopService(Intent(context, WakeService::class.java)) }
        fun askToOpen(context: Context) = Reminders.notify(context, 5, "${Config.assistantName} is asleep", "Tap once so I can hear you again.", Intent(context, PixieActivity::class.java))
    }
}
