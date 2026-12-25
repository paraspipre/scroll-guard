package com.paras.scrollguard

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PersistableBundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Base64
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Timer
import kotlin.concurrent.schedule
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/**
 * Lets this phone answer questions for RetailMind with its own Gemma 4.
 *
 * The phone calls the server and asks for work, so nobody can connect to the phone, and it works on any network.
 * It only turns text into text. A question can't open anything, read files or use other apps.
 */
object Desk {
    const val ON = "desk_on"
    const val CHARGING = "desk_only_charging"
    private const val KEY = "desk_key"
    private const val ADDRESS = "desk_address"
    const val DEFAULT_ADDRESS = "https://retailmind-api-yp4j.onrender.com/v1"
    const val MODEL = "gemma-4-e2b"
    /** The model reads 4,096 tokens, answer included. The server sends longer questions to its other model. */
    private const val MOST_LETTERS = 11_000
    private const val MOST_TOKENS = 700
    /** The server stops waiting after 150 seconds. */
    private const val GIVE_UP = 135_000L

    @Volatile var status = "Off"
    @Volatile var answered = 0
    @Volatile var last = ""

    fun address(context: Context) = Prefs(context).sp.getString(ADDRESS, "").orEmpty().ifEmpty { DEFAULT_ADDRESS }
    /** Null when saved, otherwise what is wrong. The key must never travel unencrypted. */
    fun setAddress(context: Context, typed: String): String? {
        val clean = typed.trim().trimEnd('/')
        val url = runCatching { URL(clean) }.getOrNull()
        if (url == null || url.protocol != "https" || url.host.isEmpty()) return "The address must start with https://"
        Prefs(context).sp.edit().putString(ADDRESS, if (clean.endsWith("/v1")) clean else "$clean/v1").apply()
        return null
    }
    fun key(context: Context) = Prefs(context).sp.getString(KEY, "").orEmpty()
    fun newKey(context: Context): String {
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP).also { Prefs(context).sp.edit().putString(KEY, it).apply() }
    }

    enum class Step { ANSWERED, NOTHING, REFUSED, OFFLINE }

    /** Waits for one question, answers it and sends the answer. [think] returns the text, or null and the reason. */
    fun step(address: String, key: String, think: (JSONObject) -> Pair<String?, String?>): Step {
        val who = "name=${enc(Build.MODEL ?: "phone")}&model=${enc(MODEL)}&max_chars=$MOST_LETTERS"
        val (code, body) = try { call("$address/device/work?$who", key, null, 75_000) } catch (e: IOException) { Trace.log("desk offline ${e.message}"); return Step.OFFLINE }
        when (code) {
            200 -> Unit
            204 -> return Step.NOTHING
            401, 404 -> return Step.REFUSED
            else -> return Step.OFFLINE
        }
        val job = try { JSONObject(body) } catch (e: org.json.JSONException) { return Step.OFFLINE }
        status = "Answering a question"
        val began = System.currentTimeMillis()
        val (text, problem) = think(job)
        val answer = JSONObject().put("text", text.orEmpty()).put("model", MODEL)
        if (text.isNullOrBlank()) answer.put("error", problem ?: "The phone gave no answer")
        val id = job.getString("id").filter { it.isLetterOrDigit() }
        val sent = try { call("$address/device/work/$id", key, answer.toString(), 30_000).first == 200 } catch (e: IOException) { false }
        if (!text.isNullOrBlank() && sent) { answered++; last = "Last answer took ${(System.currentTimeMillis() - began) / 1000} seconds" }
        else last = problem ?: if (sent) "The last question got no answer" else "The last answer could not be sent"
        return Step.ANSWERED
    }

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")

    private fun call(url: String, key: String, body: String?, wait: Int): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20_000
            c.readTimeout = wait
            // A redirect could carry the key to another address.
            c.instanceFollowRedirects = false
            c.setRequestProperty("Authorization", "Bearer $key")
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            return code to if (code == 200) c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) } else ""
        } finally { c.disconnect() }
    }

    /** Why the phone should rest, or null. Stricter than for a talk, because nobody is watching. */
    fun rest(context: Context): String? {
        val power = context.getSystemService(PowerManager::class.java)
        if (power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) return "The phone is hot"
        if (Prefs(context).sp.getBoolean(CHARGING, true) && !context.getSystemService(BatteryManager::class.java).isCharging) return "Waiting for the charger"
        if (power.isPowerSaveMode) return "Battery saver is on"
        return null
    }

    /** The real model. Runs one question at a time. */
    fun think(context: Context, job: JSONObject): Pair<String?, String?> {
        if (TalkActivity.active) return null to "Someone is talking with Pixie"
        val talker = Talker.shared(context)
        val timer = Timer(true)
        return try {
            runBlocking {
                talker.load(talking = false)?.let { return@runBlocking null to it }
                timer.schedule(GIVE_UP) { talker.stopQuick() }
                talker.quick(job.getString("system"), job.getString("prompt"), job.optInt("max_tokens", MOST_TOKENS).coerceIn(16, MOST_TOKENS)) to "The model couldn't answer"
            }
        } catch (e: Exception) { Trace.log("desk think ${e.message?.take(200)}"); null to "The model couldn't answer" } finally { timer.cancel() }
    }
}

/** Keeps the desk open while the person uses other apps or the screen is off. */
class DeskService : Service() {
    private var worker: Thread? = null
    @Volatile private var open = false
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) Prefs(this).sp.edit().putBoolean(Desk.ON, false).apply()
        if (!Prefs(this).sp.getBoolean(Desk.ON, false) || Desk.key(this).isEmpty()) { stopSelf(); return START_NOT_STICKY }
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(ID, note())
        } catch (e: Exception) { Trace.log("desk service ${e.javaClass.simpleName}"); Desk.status = "Android didn't allow it. Open this page and start again."; stopSelf(); return START_NOT_STICKY }
        if (worker == null) { open = true; worker = Thread(::work, "desk").also { it.start() } }
        return START_STICKY
    }

    private fun work() {
        var pause = 2_000L
        while (open) {
            val rest = Desk.rest(this)
            // While resting it doesn't ask for work, so the server uses its other model at once.
            if (rest != null) { say(rest); awake(false); nap(20_000); continue }
            awake(true)
            if (Desk.status != "Ready for questions") say("Ready for questions")
            when (Desk.step(Desk.address(this), Desk.key(this)) { Desk.think(this, it) }) {
                Desk.Step.ANSWERED, Desk.Step.NOTHING -> { pause = 2_000L; if (open) say("Ready for questions") }
                Desk.Step.REFUSED -> { say("The server refused the key. Paste the same key into DEVICE_KEY."); nap(60_000) }
                Desk.Step.OFFLINE -> { say("No connection to the server. Trying again."); nap(pause); pause = (pause * 2).coerceAtMost(60_000) }
            }
        }
        awake(false)
    }

    private fun nap(ms: Long) { try { Thread.sleep(ms) } catch (e: InterruptedException) { Thread.currentThread().interrupt() } }

    private fun awake(on: Boolean) {
        if (on && lock == null) lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pixie:desk").apply { setReferenceCounted(false) }
        // Renewed on every round, so a stuck round can't keep the phone awake for ever.
        runCatching { if (on) lock?.acquire(10 * 60_000L) else lock?.release() }
    }

    private fun say(text: String) {
        if (Desk.status == text) return
        Desk.status = text
        runCatching { getSystemService(NotificationManager::class.java).notify(ID, note()) }
    }

    private fun note(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "AI server", NotificationManager.IMPORTANCE_LOW))
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_pixie_small).setContentTitle("AI server for RetailMind").setContentText(Desk.status).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(this, ID, Intent(this, DeskActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
            .addAction(Notification.Action.Builder(null, "Stop", PendingIntent.getService(this, ID, Intent(this, DeskService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)).build())
            .build()
    }

    override fun onDestroy() { open = false; worker?.interrupt(); worker = null; awake(false); Desk.status = "Off"; super.onDestroy() }

    companion object {
        private const val ID = 47
        private const val STOP = "stop"
        private const val CHANNEL = "desk"

        fun turn(context: Context, on: Boolean) {
            Prefs(context).sp.edit().putBoolean(Desk.ON, on).apply()
            val intent = Intent(context, DeskService::class.java)
            runCatching { if (on) { Desk.status = "Starting"; context.startForegroundService(intent) } else context.stopService(intent) }
        }
    }
}

class DeskActivity : PageActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private var line: TextView? = null
    private var field: EditText? = null
    private val tick = object : Runnable { override fun run() { show(); handler.postDelayed(this, 1000) } }
    private val notes = registerForActivityResult(ActivityResultContracts.RequestPermission()) { begin() }

    override fun onResume() { super.onResume(); handler.post(tick) }
    override fun onPause() { handler.removeCallbacks(tick); super.onPause() }

    private fun show() {
        line?.text = listOfNotNull(Desk.status, "${Desk.answered} answered since it started".takeIf { Desk.answered > 0 }, Desk.last.takeIf { it.isNotEmpty() }).joinToString("\n")
    }

    private fun begin() {
        field?.let { Desk.setAddress(this, it.text.toString()) }?.let { say(it); return }
        DeskService.turn(this, true)
        refresh()
    }

    override fun build() {
        line = null; field = null
        heading("AI server", "This phone can answer questions for RetailMind with its own Gemma 4.")
        if (!TalkModel.ready(this)) {
            card("First, the talking model").apply {
                note("RetailMind uses the same Gemma 4 model that ${Config.assistantName} talks with.")
                action("Get it", true) { open(Intent(this@DeskActivity, PixieActivity::class.java)) }
            }
            return
        }
        val on = prefs.sp.getBoolean(Desk.ON, false)
        val key = Desk.key(this)
        card("1. Share a key").apply {
            note("Both sides need the same secret key. Copy it here, then in Render open your API, choose Environment, and paste it as DEVICE_KEY. Don't send it to anyone.")
            action(if (key.isEmpty()) "Make a key and copy it" else "Copy the key", key.isEmpty()) {
                val clip = ClipData.newPlainText("key", Desk.key(this@DeskActivity).ifEmpty { Desk.newKey(this@DeskActivity) })
                // Android then hides it in the clipboard preview.
                clip.description.extras = PersistableBundle().apply { putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true) }
                getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                say("Copied. Paste it into DEVICE_KEY in Render.")
                refresh()
            }
            action("Open Render") { open(Intent(Intent.ACTION_VIEW, Uri.parse("https://dashboard.render.com"))) }
            if (key.isNotEmpty() && !on) action("Make a new key") { Desk.newKey(this@DeskActivity); say("Copy the new key and change DEVICE_KEY too."); refresh() }
        }
        card("2. Server address").apply {
            if (on) note(Desk.address(this@DeskActivity), Ui.TEXT)
            else addView(input("https://...").apply { setText(Desk.address(this@DeskActivity)); field = this }, Ui.full(this@DeskActivity, 12))
        }
        card("3. Start").apply {
            line = Ui.text(this@DeskActivity, "", 16f, Ui.TEXT).also { addView(it, Ui.full(this@DeskActivity, 8)) }
            val charging = prefs.sp.getBoolean(Desk.CHARGING, true)
            when {
                on -> action("Stop") { DeskService.turn(this@DeskActivity, false); refresh() }
                key.isNotEmpty() -> action("Start", true) {
                    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) notes.launch(Manifest.permission.POST_NOTIFICATIONS) else begin()
                }
                else -> note("Make the key first.")
            }
            action(if (charging) "Only while charging: yes" else "Only while charging: no") { prefs.sp.edit().putBoolean(Desk.CHARGING, !charging).apply(); refresh() }
            if (!getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) {
                note("Android may pause it when the screen is off. Allow Pixie AI to run without battery limits.")
                action("Open battery settings") { open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            }
        }
        card("Good to know").note("The phone gets warm while it answers, and rests by itself when it is hot. Questions and the few data rows they need come here, and answers go only to the address above. If this phone is off or busy, RetailMind uses its other model.")
        show()
    }
}
