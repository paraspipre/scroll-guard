package com.paras.scrollguard

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Small experiments with the models on this phone, to find out which ideas are worth building into a product. */
enum class Trial(val title: String, val pitch: String, val needsModel: Boolean = true) {
    TEAM("Missions", "A team of agents for bigger jobs: research a question, compare prices, sort your notifications, and pass the answer on."),
    PHOTO("Ask about a photo", "Take or pick a picture and ask anything about it."),
    HEAR("Speak any language", "Say something in Hindi, Kannada or English. See what was said, in English."),
    SCREEN("Explain my screen", "Say \"Hey Pixie, explain this screen\" in any app."),
    REWRITE("Fix my message", "Paste a rough message and choose how it should sound."),
    PLAN("Text to calendar", "Paste a message with a date and add it to your calendar."),
    QUIZ("Quiz me", "Paste notes, or read them from a photo, and get questions."),
    READ("Read a photo aloud", "Reads printed text from a picture. Works at once.", needsModel = false),
    TEACH("Teach Pixie", "Show a job once. Pixie repeats it, and can decide, answer and write along the way.", needsModel = false),
}

/** What people thought of each experiment. Stays on this phone. */
object LabNotes {
    fun get(context: Context, t: Trial) = Prefs(context).sp.getString("lab_${t.name}", "").orEmpty()
    fun set(context: Context, t: Trial, value: String) = Prefs(context).sp.edit().putString("lab_${t.name}", value).apply()
}

/** One experiment. The page is built once, so nothing typed gets lost when another app was open in between. */
class TrialActivity : PageActivity() {
    private lateinit var trial: Trial
    private var made: List<View>? = null
    private var picture: ImageView? = null
    private var answer: TextView? = null
    private var speakButton: View? = null
    private var question: EditText? = null
    private var photo: ByteArray? = null
    private var bitmap: Bitmap? = null
    private var shot: Uri? = null
    private var recorder: Voice? = null
    private var speech: TextToSpeech? = null
    private var speechReady = false
    private var turn = 0
    private val scope = MainScope()

    private val pick = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(::use) }
    private val take = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) shot?.let(::use) }
    private val mic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) record() else say("I need the microphone for this.") }

    override fun onCreate(savedInstanceState: Bundle?) {
        trial = Trial.entries.firstOrNull { it.name == intent.getStringExtra("trial") } ?: Trial.PHOTO
        super.onCreate(savedInstanceState)
        speech = TextToSpeech(this) { speechReady = it == TextToSpeech.SUCCESS }
    }

    override fun build() {
        // Teach shows a list that changes, so that page is always fresh.
        made?.takeIf { trial != Trial.TEACH }?.let { views -> views.forEach { page.addView(it) }; return }
        heading(trial.title, trial.pitch)
        when (trial) {
            Trial.PHOTO -> { photoCard(); ask("What is this?", "Explain it simply", "Read the text", "Add up the bill") }
            Trial.READ -> { photoCard(); result() }
            Trial.HEAR -> hear()
            Trial.SCREEN -> screen()
            Trial.REWRITE -> write("Paste your message", "Polite" to "Rewrite this message so that it sounds polite and warm.", "Shorter" to "Rewrite this message in as few words as possible.",
                "Firm" to "Rewrite this message so that it is firm but respectful.", "To English" to "Translate this message into natural English.", "To Hinglish" to "Translate this message into casual Hinglish in Latin letters.")
            Trial.PLAN -> plan()
            Trial.QUIZ -> { photoCard("Read notes from a photo"); write("Paste your notes", "Make a quiz" to QUIZ) }
            Trial.TEACH -> teach()
            Trial.TEAM -> { startActivity(Intent(this, MissionActivity::class.java)); finish() }
        }
        if (trial != Trial.TEACH) { verdict(); made = (0 until page.childCount).map(page::getChildAt) }
        intent.getStringExtra("text")?.let { if (trial == Trial.SCREEN) explain(it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra("text")?.let { if (trial == Trial.SCREEN) explain(it) }
    }

    // ---- Parts of a page ----

    private fun result() {
        card("Answer").apply {
            answer = Ui.text(this@TrialActivity, "Nothing yet.", 17f).apply { setTextIsSelectable(true) }
            addView(answer, Ui.full(this@TrialActivity, 8))
            speakButton = Ui.button(this@TrialActivity, "Read it aloud") { aloud(answer?.text.toString()) }.apply { visibility = View.GONE }
            addView(speakButton, Ui.full(this@TrialActivity, 14))
        }
    }

    private fun verdict() = card("Is this worth building?").run {
        val row = LinearLayout(this@TrialActivity)
        row.addView(Ui.button(this@TrialActivity, "Yes") { LabNotes.set(this@TrialActivity, trial, "yes"); say("Marked as worth building.") }, Ui.share(this@TrialActivity))
        row.addView(Ui.button(this@TrialActivity, "Not useful") { LabNotes.set(this@TrialActivity, trial, "no"); say("Marked as not useful.") }, Ui.share(this@TrialActivity, 10))
        addView(row, Ui.full(this@TrialActivity, 12))
    }

    private fun photoCard(title: String = "Picture") = card(title).run {
        picture = ImageView(this@TrialActivity).apply { adjustViewBounds = true; maxHeight = dp(260); visibility = View.GONE; contentDescription = "Your picture" }
        addView(picture, Ui.full(this@TrialActivity, 12))
        action("Take a photo", true) {
            val file = File(File(cacheDir, "lab").apply { mkdirs() }, "photo.jpg")
            shot = FileProvider.getUriForFile(this@TrialActivity, "$packageName.lab", file)
            runCatching { take.launch(shot!!) }.onFailure { say("This phone has no camera app for that.") }
        }
        action("Choose a picture") { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    }

    private fun ask(vararg ready: String) {
        card("Your question").apply {
            question = input("Ask about the picture", 2)
            addView(question, Ui.full(this@TrialActivity, 12))
            action("Ask", true) { look(question?.text.toString().ifBlank { "What is in this picture?" }) }
            ready.forEach { q -> action(q) { question?.setText(q); look(q) } }
        }
        result()
    }

    private fun write(hint: String, vararg styles: Pair<String, String>) {
        card("Text").apply {
            question = input(hint, 5)
            addView(question, Ui.full(this@TrialActivity, 12))
            styles.forEachIndexed { i, (label, order) -> action(label, i == 0) {
                val text = question?.text.toString().trim()
                if (text.length < 3) say("Add some text first.") else think(order + " Reply with only the result, without quotes or comments.", text)
            } }
        }
        result()
    }

    // ---- Experiments ----

    /** Small enough for the model, large enough for printed text. */
    private fun use(uri: Uri) {
        Thread {
            val made = runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val longest = maxOf(info.size.width, info.size.height)
                    if (longest > 1280) decoder.setTargetSize((info.size.width * 1280L / longest).toInt().coerceAtLeast(1), (info.size.height * 1280L / longest).toInt().coerceAtLeast(1))
                }
            }.getOrNull()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (made == null) { say("I couldn't open that picture."); return@runOnUiThread }
                bitmap = made
                photo = ByteArrayOutputStream().also { made.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
                picture?.setImageBitmap(made); picture?.visibility = View.VISIBLE
                Trace.log("lab picture ${made.width}x${made.height}")
                if (trial == Trial.READ) readText { text -> show(text.ifEmpty { "I found no printed text." }); if (text.isNotEmpty()) aloud(text) }
                if (trial == Trial.QUIZ) readText { text -> question?.setText(text) }
            }
        }.start()
    }

    private fun readText(done: (String) -> Unit) {
        val b = bitmap ?: return
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(InputImage.fromBitmap(b, 0))
            .addOnSuccessListener { if (!isDestroyed) done(it.text.trim()) }.addOnFailureListener { if (!isDestroyed) say("I couldn't read that.") }
    }

    private fun look(q: String) {
        val bytes = photo ?: return say("Take or choose a picture first.")
        run("Look at the picture and answer in one to four short sentences. If something is unclear in the picture, say so instead of guessing.", q, image = bytes)
    }

    private fun think(order: String, text: String) = run(order, text.take(6000))

    /** Streams an answer into the page. A new question ends the one before. */
    private fun run(order: String, text: String, image: ByteArray? = null, sound: ByteArray? = null, done: (String) -> Unit = {}) {
        val mine = ++turn
        show("Thinking...", final = false)
        val talker = Talker.shared(this)
        scope.launch {
            val began = System.currentTimeMillis()
            var shown = ""
            val whole = talker.sense(order, text, image, sound) { piece -> runOnUiThread { if (mine == turn && !isDestroyed) { shown += piece; show(shown.trim(), final = false) } } }
            if (mine != turn || isDestroyed) return@launch
            Trace.log("lab answer [${if (Trace.on) whole.first.replace("\n", " ") else ""}] problem=${whole.second} ms=${System.currentTimeMillis() - began}")
            show(whole.second ?: whole.first.ifEmpty { "No answer this time. Try again." }, final = whole.second == null)
            if (whole.second == null) done(whole.first)
        }
    }

    private fun show(text: String, final: Boolean = true) { answer?.text = text; speakButton?.visibility = if (final) View.VISIBLE else View.GONE }

    private fun hear() {
        card("Record").apply {
            note("Up to 25 seconds. The recording stays on this phone and is not saved.")
            lateinit var button: TextView
            button = Ui.button(this@TrialActivity, "Start recording", primary = true) {
                val r = recorder
                if (r != null) { r.stop(); return@button }
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record() else mic.launch(Manifest.permission.RECORD_AUDIO)
            }
            recordButton = button
            addView(button, Ui.full(this@TrialActivity, 14))
        }
        result()
    }

    private var recordButton: TextView? = null

    private fun record() {
        // The virtual test phone has no voice, so it brings a recording. Only while testing is switched on.
        File(getExternalFilesDir(null), "lab_voice.wav").takeIf { Trace.on && it.exists() }?.let { heard(it.readBytes()); return }
        WakeService.pause()
        recordButton?.text = "Stop and understand"
        show("Listening...", final = false)
        recorder = Voice { wav ->
            runOnUiThread {
                recorder = null
                if (isDestroyed) return@runOnUiThread
                recordButton?.text = "Start recording"
                if (!TalkActivity.active) WakeService.resume()
                if (wav == null) show("I couldn't record. Is another app using the microphone?") else heard(wav)
            }
        }.also { it.start() }
    }

    private fun heard(wav: ByteArray) =
        run("Listen to the recording. First write exactly what was said, in its own language. Then write a new line that starts with English: and the translation.", "What was said?", sound = wav)

    private fun screen() {
        card("How to try it").apply {
            note("1. Open any app, for example a long article or a confusing settings page.", Ui.TEXT)
            note("2. Say \"Hey Pixie\", then \"explain this screen\".", Ui.TEXT)
            note("I read only the text on that one screen, and forget it after answering. I don't do this in payment apps.")
            if (GuardService.current == null) note("Turn on the guard first. It lets me read the screen.", Ui.ACCENT)
        }
        result()
    }

    private fun explain(text: String) {
        intent.removeExtra("text")
        run("The text below was read from a phone screen. Explain in two to five short sentences what this screen is about and what matters on it. Mention anything that looks like a scam or a hidden cost.", text) { aloud(it) }
    }

    private fun plan() {
        card("Text").apply {
            question = input("Paste a message, for example: dinner with Neha on Saturday at 8 pm, Toit", 4)
            addView(question, Ui.full(this@TrialActivity, 12))
            action("Find the event", true) {
                val text = question?.text.toString().trim()
                if (text.length < 5) { say("Add some text first."); return@action }
                val now = LocalDateTime.now()
                run("Today is ${now.dayOfWeek.name.lowercase()} ${now.toLocalDate()}. Find the event in the text. Reply with only three lines:\nTITLE: short title\nSTART: YYYY-MM-DDTHH:MM\nPLACE: place or none", text) { found ->
                    val event = Event.parse(found)
                    if (event == null) { show("I found no clear date in that."); return@run }
                    show("${event.title}\n${event.start.toLocalDate()}, ${event.start.toLocalTime()}${if (event.place.isEmpty()) "" else "\n${event.place}"}")
                    // Android's own calendar page opens filled in, and nothing is saved until the person taps save there.
                    val at = event.start.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    open(Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, at).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, at + 3_600_000)
                        .putExtra(CalendarContract.Events.TITLE, event.title).putExtra(CalendarContract.Events.EVENT_LOCATION, event.place))
                }
            }
        }
        result()
    }

    private fun teach() {
        val guard = GuardService.current
        card("Show a new job").apply {
            note("Give it a name, tap Start, then do the job yourself. I note what you tap and type. Tap Done when you're finished.")
            note("Tap AI step where I should think for myself: Decide reads the page and stops if it doesn't fit you, Answer fills in the questions, Reply writes a message.")
            note("I leave out passwords, payment apps, and buttons that pay or delete. Some apps don't report their buttons, so this won't work everywhere.")
            if (guard == null) { note("Turn on the guard first. It lets me see what you tap.", Ui.ACCENT); return@apply }
            val name = input("Name, for example: morning playlist")
            addView(name, Ui.full(this@TrialActivity, 12))
            action("Start", true) { val n = name.text.toString().trim(); if (n.length < 3) say("Give it a name first.") else GuardService.current?.teach(n) ?: say("Turn on the guard first.") }
        }
        Routines.all(this).forEach { r ->
            card(r.name).apply {
                note(r.steps.mapIndexed { i, s -> "${i + 1}. ${s.line()}" }.take(12).joinToString("\n"), Ui.TEXT)
                note("Say \"Hey Pixie, do ${r.name}\".${if (r.steps.any { it.typed != null }) " You can change the words: \"do ${r.name} with something else\"." else ""}")
                action("Run it now", true) { if (GuardService.current == null) say("Turn on the guard first.") else GuardService.current?.repeatRoutine(r) }
                action("Forget this job") { Routines.forget(this@TrialActivity, r.name); refresh() }
            }
        }
        verdict()
    }

    private fun aloud(text: String) {
        if (!speechReady) return say("This phone has no voice installed.")
        val hindi = Regex("[\\u0900-\\u097F]").containsMatchIn(text)
        runCatching { speech?.language = if (hindi) Locale.forLanguageTag("hi-IN") else Locale.forLanguageTag("en-IN") }
        speech?.speak(Talker.speakable(text).take(3900), TextToSpeech.QUEUE_FLUSH, null, "lab")
    }

    override fun onStop() { super.onStop(); recorder?.stop(); speech?.stop() }

    override fun onDestroy() {
        turn++
        Talker.shared(this).stopQuick()
        scope.cancel()
        speech?.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val QUIZ = "Write three multiple choice questions about the most important facts in these notes. Give options A, B and C for each, and put all the answers together in the last line."
    }
}

/** A date found in a message. */
class Event(val title: String, val start: LocalDateTime, val place: String) {
    companion object {
        fun parse(text: String): Event? {
            fun line(tag: String) = text.lineSequence().map { it.trim().trim('*') }.firstOrNull { it.startsWith("$tag:", ignoreCase = true) }?.substringAfter(":")?.trim().orEmpty()
            val start = runCatching { LocalDateTime.parse(line("START").replace(' ', 'T').take(16)) }.getOrNull() ?: return null
            return Event(line("TITLE").ifEmpty { "Event" }.take(80), start, line("PLACE").takeUnless { it.equals("none", true) }.orEmpty().take(100))
        }
    }
}

/** Records up to 25 seconds in the form the model expects. Nothing is written to storage. */
class Voice(private val done: (ByteArray?) -> Unit) {
    @Volatile private var going = true

    fun stop() { going = false }

    @android.annotation.SuppressLint("MissingPermission")
    fun start() {
        Thread {
            val sound = ByteArrayOutputStream()
            val ok = runCatching {
                val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), 6400)
                val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
                try {
                    mic.startRecording()
                    val buffer = ByteArray(3200)
                    while (going && sound.size() < RATE * 2 * 25) { val n = mic.read(buffer, 0, buffer.size); if (n <= 0) break; sound.write(buffer, 0, n) }
                    mic.stop()
                } finally { mic.release() }
            }.isSuccess
            done(if (ok && sound.size() > RATE / 2) wav(sound.toByteArray()) else null)
        }.start()
    }

    companion object {
        const val RATE = 16000
        /** The usual 44 byte header in front of plain 16 bit sound. */
        fun wav(pcm: ByteArray): ByteArray {
            val head = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            head.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm.size)
            return head.array() + pcm
        }
    }
}
