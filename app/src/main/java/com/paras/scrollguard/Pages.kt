package com.paras.scrollguard

import android.Manifest
import android.animation.ValueAnimator
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognizerIntent
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** A scrolling page of cards. The smaller screens build on it. */
abstract class PageActivity : ComponentActivity() {
    protected lateinit var page: LinearLayout
    protected lateinit var prefs: Prefs
    protected lateinit var scroll: ScrollView
        private set
    protected abstract fun build()
    /** What stands around the scrolling page. */
    protected open fun frame(scroll: ScrollView): View = scroll

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        page = Ui.column(this).apply { setPadding(dp(20), dp(20), dp(20), dp(32)) }
        scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(page) }
        setContentView(frame(scroll).apply { fitsSystemWindows = true; setBackgroundColor(Ui.BACKGROUND) })
    }

    override fun onResume() { super.onResume(); refresh() }

    protected fun refresh() {
        val position = scroll.scrollY
        page.removeAllViews()
        build()
        scroll.post { scroll.scrollTo(0, position) }
    }
    protected fun dp(value: Int) = Ui.dp(this, value)
    protected fun heading(title: String, body: String) {
        page.addView(Ui.text(this, title, 30f, bold = true), Ui.full(this, 8))
        page.addView(Ui.text(this, body, 16f, Ui.MUTED), Ui.full(this, 8))
    }
    protected fun card(title: String?): LinearLayout = Ui.column(this).apply {
        background = Ui.shape(this@PageActivity, Ui.CARD, 24)
        setPadding(dp(20), dp(20), dp(20), dp(20))
        if (title != null) addView(Ui.text(this@PageActivity, title, 19f, bold = true), Ui.full(this@PageActivity))
        page.addView(this, Ui.full(this@PageActivity, 16))
    }
    protected fun LinearLayout.note(value: String, color: Int = Ui.MUTED) =
        addView(Ui.text(this@PageActivity, value, 15f, color), Ui.full(this@PageActivity, 8))
    protected fun LinearLayout.action(label: String, primary: Boolean = false, run: () -> Unit) =
        addView(Ui.button(this@PageActivity, label, primary, run), Ui.full(this@PageActivity, 14))
    protected fun input(hint: String, lines: Int = 1): EditText = EditText(this).apply {
        this.hint = hint
        contentDescription = hint
        setTextColor(Ui.TEXT)
        setHintTextColor(Ui.MUTED)
        background = Ui.shape(this@PageActivity, Ui.RAISED, 14)
        setPadding(dp(14), dp(14), dp(14), dp(14))
        inputType = InputType.TYPE_CLASS_TEXT or if (lines > 1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0
        if (lines > 1) { minLines = lines; gravity = Gravity.TOP }
    }

    /** The switch of a whole group, at the top of its page. False while it is off, and then nothing else is shown. */
    protected fun group(f: Feature, body: String): Boolean {
        val on = Features.on(this, f)
        page.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(Ui.text(context, f.title, 28f, bold = true), Ui.share(context))
            addView(groupSwitch(f), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(52)).apply { marginStart = dp(12) })
        }, Ui.full(this, 8))
        page.addView(Ui.text(this, body, 16f, Ui.MUTED), Ui.full(this, 8))
        if (!on) card("This is switched off").apply {
            note("Nothing here runs or uses battery, and ${Config.assistantName} won't do it by voice either. Your settings are kept.")
            action("Switch it on", true) { flip(f, true) }
        }
        return on
    }

    protected fun groupSwitch(f: Feature) = Ui.switch(this, Features.on(this, f)) { flip(f, it) }.apply { contentDescription = f.title }

    private fun flip(f: Feature, on: Boolean) {
        if (!Features.set(this, f, on)) { if (this::class.java != f.page) open(Intent(this, f.page)) else say("Follow the steps below to start it.") }
        page.post { refresh() }
    }

    /** Without the accessibility service these groups can't do anything. */
    protected fun needGuard() {
        if (GuardService.current != null) return
        card("Turn on the guard first").apply {
            note("Pixie needs it to see and act in other apps.")
            action("Set it up", true) { open(Intent(context, GuideActivity::class.java)) }
        }
    }

    protected fun LinearLayout.link(title: String, body: String, run: () -> Unit) = addView(Ui.column(context).apply {
        background = Ui.pressable(context, Ui.CARD, 14)
        minimumHeight = dp(56)
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isFocusable = true
        addView(Ui.text(context, title, 17f, bold = true))
        addView(Ui.text(context, body, 14f, Ui.MUTED))
        setOnClickListener { run() }
    }, Ui.full(context, if (childCount == 0) 0 else 10))

    protected fun LinearLayout.toggle(key: String, label: String = Prefs.TOGGLES.getValue(key)) =
        addView(Ui.switch(context, prefs.on(key)) { prefs.sp.edit().putBoolean(key, it).apply() }.apply { text = label }, Ui.full(context, 4))

    protected fun LinearLayout.stepper(key: String, label: String, step: Int, range: IntRange, show: (Int) -> String = { "$it" }) {
        val value = Ui.text(context, show(prefs.number(key)), 16f, bold = true).apply { gravity = Gravity.CENTER; minWidth = dp(72) }
        fun change(by: Int) {
            val next = (prefs.number(key) + by).coerceIn(range)
            prefs.sp.edit().putInt(key, next).apply()
            value.text = show(next)
        }
        val size = { LinearLayout.LayoutParams(dp(48), dp(48)) }
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(Ui.text(context, label, 15f, Ui.MUTED), Ui.share(context))
            addView(Ui.button(context, "−") { change(-step) }.apply { contentDescription = "Less, $label" }, size())
            addView(value)
            addView(Ui.button(context, "+") { change(step) }.apply { contentDescription = "More, $label" }, size())
        }, Ui.full(context, 8))
    }

    protected fun LinearLayout.field(key: String, label: String, hint: String) {
        addView(Ui.text(context, label, 14f, Ui.MUTED), Ui.full(context, 14))
        addView(input(hint).apply {
            setSingleLine()
            contentDescription = label
            setText(prefs.sp.getString(key, "").orEmpty())
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) = prefs.sp.edit().putString(key, s.toString()).apply()
            })
        }, Ui.full(context, 6))
    }

    protected fun open(intent: Intent) {
        runCatching { startActivity(intent) }.onFailure { say("This phone has no screen for that.") }
    }
    protected fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    /** True if the feature may be used. Otherwise shows how to get it. */
    protected fun allowed(feature: String): Boolean {
        if (Config.unlocked(feature)) return true
        card("Part of Plus").action("See plans", true) { open(Intent(this, PlansActivity::class.java)) }
        return false
    }
}

// ---- Setup guide ----

/** A drawn phone where a finger shows which row to tap. */
class GuideView(context: Context, private val rows: List<String>, private val target: Int, private val switches: Boolean) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var t = 0f
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 3200
        repeatCount = ValueAnimator.INFINITE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }
    init { contentDescription = "Tap ${rows[target]}" }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (ValueAnimator.areAnimatorsEnabled()) animator.start() else t = 0.75f }
    override fun onDetachedFromWindow() { animator.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val u = resources.displayMetrics.density
        val left = width / 2f - 130 * u
        val right = width / 2f + 130 * u
        paint.style = Paint.Style.FILL
        paint.color = Ui.BACKGROUND
        canvas.drawRoundRect(left, 0f, right, height + 40 * u, 28 * u, 28 * u, paint)
        val done = t > 0.62f
        rows.forEachIndexed { i, label ->
            val top = 22 * u + i * 52 * u
            val hit = i == target
            paint.color = if (hit && done) Ui.RAISED else Ui.CARD
            canvas.drawRoundRect(left + 14 * u, top, right - 14 * u, top + 44 * u, 12 * u, 12 * u, paint)
            paint.color = if (hit) Ui.TEXT else Ui.MUTED
            paint.textSize = 14 * u
            canvas.drawText(label, left + 28 * u, top + 27 * u, paint)
            if (switches && hit) {
                paint.color = if (done) Ui.ACCENT else Ui.MUTED
                canvas.drawRoundRect(right - 66 * u, top + 12 * u, right - 28 * u, top + 32 * u, 10 * u, 10 * u, paint)
                paint.color = Ui.BACKGROUND
                canvas.drawCircle(if (done) right - 38 * u else right - 56 * u, top + 22 * u, 7 * u, paint)
            }
        }
        val move = (t / 0.55f).coerceAtMost(1f)
        val endX = right - 47 * u
        val endY = 22 * u + target * 52 * u + 22 * u
        val x = left + 60 * u + (endX - left - 60 * u) * move
        val y = height - 6 * u + (endY - height + 6 * u) * move
        paint.color = Ui.ACCENT
        if (t in 0.55f..0.75f) { paint.alpha = 90; canvas.drawCircle(x, y, (10 + (t - 0.55f) * 110) * u, paint) }
        paint.alpha = 220
        canvas.drawCircle(x, y, 11 * u, paint)
    }
}

class GuideActivity : PageActivity() {
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { remind(it) }

    private fun remind(allowed: Boolean) {
        if (!allowed) { say("Notifications are off, so I can't remind you."); return }
        Reminders.protectionInOneHour(this)
        say("I'll remind you in about an hour.")
    }

    private fun step(number: Int, title: String, body: String, rows: List<String>, target: Int, switches: Boolean, label: String, intent: Intent) {
        val card = card("$number. $title")
        card.note(body)
        card.addView(GuideView(this, rows, target, switches), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(26 + rows.size * 52)).apply { topMargin = dp(16) })
        card.action(label, true) { open(intent) }
    }

    override fun build() {
        heading("Set up in four steps", "Names can differ a little between phones.")
        val info = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        step(1, "Allow restricted settings", "In App info, tap the three dots at the top, then this row. No such row? Skip this step.",
            listOf("App info        ⋮", "Allow restricted settings", "Uninstall"), 1, false, "Open App info", info)
        step(2, "Turn on the guard", "Find Pixie AI, sometimes under Downloaded apps, and switch it on.",
            listOf("Downloaded apps", "Pixie AI", "Other service"), 1, true, "Open Accessibility", Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        step(3, "Get the AI model", "One download of about ${Config.modelBytes / 1_000_000} MB on the Today screen.",
            listOf("Get the AI model", "Download", "Choose file"), 1, false, "Go to Today", Intent(this, MainActivity::class.java))
        step(4, "Turn your protection back on", "If you paused Play Protect to install this app, switch scanning on again. It protects you from harmful apps. Advanced Protection blocks apps like this one, so with it on, the guard may stop.",
            listOf("Play Protect", "Scan apps", "Improve detection"), 1, true, "Open Play Protect", Intent("com.google.android.gms.settings.VERIFY_APPS_SETTINGS"))
        card("Not now?").action("Remind me in an hour") {
            if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) else remind(true)
        }
    }
}

// ---- Weekly recap ----

class RecapActivity : PageActivity() {
    override fun build() {
        heading("Your week", "The last seven days, as a picture you can share.")
        if (!allowed("recap_card")) return
        val store = Store(this)
        val week = try { store.recap(7) } finally { store.close() }
        val picture = RecapCard.draw(week, prefs.goal)
        page.addView(android.widget.ImageView(this).apply {
            setImageBitmap(picture)
            adjustViewBounds = true
            contentDescription = RecapCard.lines(week, prefs.goal).joinToString(". ")
        }, Ui.full(this, 18))
        page.addView(Ui.button(this, "Share", true) {
            val uri = RecapCard.save(this, picture)
            if (uri == null) say("The picture could not be saved. Check your free space.")
            else open(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share your week"))
        }, Ui.full(this, 18))
    }
}

object RecapCard {
    private fun time(seconds: Int): String { val m = seconds / 60; return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min" }

    fun lines(week: Recap, goal: String): List<String> = listOf(
        "${week.skipped}", "junk posts skipped for me",
        time(week.seconds(Verdict.LEARNING)), if (goal.isEmpty()) "spent learning" else "spent learning · $goal",
        time(week.total - week.seconds(Verdict.LEARNING)), "spent scrolling"
    )

    fun draw(week: Recap, goal: String): Bitmap {
        val bitmap = Bitmap.createBitmap(1080, 1350, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Ui.BACKGROUND)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun text(value: String, y: Float, size: Float, color: Int, bold: Boolean = false) {
            paint.color = color
            paint.typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
            paint.textSize = size
            // Long goals shrink to fit the card.
            while (paint.measureText(value) > 920 && paint.textSize > 24) paint.textSize -= 2
            canvas.drawText(value, 80f, y, paint)
        }
        text("My week with Pixie AI", 150f, 48f, Ui.MUTED)
        val l = lines(week, goal)
        text(l[0], 400f, 200f, Ui.ACCENT, true); text(l[1], 470f, 46f, Ui.TEXT)
        text(l[2], 700f, 120f, Ui.LEARN, true); text(l[3], 770f, 46f, Ui.TEXT)
        text(l[4], 970f, 120f, Ui.ALERT, true); text(l[5], 1040f, 46f, Ui.TEXT)
        val total = week.total.coerceAtLeast(1).toFloat()
        val split = 80 + 920 * week.seconds(Verdict.LEARNING) / total
        paint.color = if (week.total == 0) Ui.RAISED else Ui.ALERT
        canvas.drawRoundRect(80f, 1160f, 1000f, 1200f, 20f, 20f, paint)
        if (split > 120) { paint.color = Ui.LEARN; canvas.drawRoundRect(80f, 1160f, split, 1200f, 20f, 20f, paint) }
        return bitmap
    }

    fun save(context: Context, bitmap: Bitmap): Uri? = runCatching {
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "scrollguard-week-${java.time.LocalDate.now()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Pixie AI")
        })!!
        context.contentResolver.openOutputStream(uri)!!.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        uri
    }.getOrNull()
}

// ---- Buddy ----

/** One person's week, passed between friends as a short code. There is no server and no account. */
data class BuddyWeek(val name: String, val day: String, val scrolled: Int, val learned: Int, val skipped: Int) {
    fun code(): String = "SG1-" + Base64.encodeToString(listOf(name, day, scrolled, learned, skipped).joinToString("\n").toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    companion object {
        fun read(message: String): BuddyWeek? = runCatching {
            val code = Regex("SG1-([A-Za-z0-9_-]+)").find(message)!!.groupValues[1]
            val p = String(Base64.decode(code, Base64.URL_SAFE)).split("\n")
            require(p.size == 5)
            java.time.LocalDate.parse(p[1])
            BuddyWeek(p[0].take(20), p[1], p[2].toInt().coerceIn(0, 10080), p[3].toInt().coerceIn(0, 10080), p[4].toInt().coerceIn(0, 100_000))
        }.getOrNull()
    }
}

class BuddyActivity : PageActivity() {
    override fun build() {
        heading("Buddy", "Swap weekly numbers with a friend who also has Pixie AI. You send a code in any chat app. Nothing goes through a server.")
        if (!allowed("buddy")) return
        val store = Store(this)
        val week = try { store.recap(7) } finally { store.close() }
        val learned = week.seconds(Verdict.LEARNING) / 60
        val mine = BuddyWeek(prefs.sp.getString("my_name", "").orEmpty().ifEmpty { "Me" }, java.time.LocalDate.now().toString(), week.total / 60 - learned, learned, week.skipped)
        val friend = BuddyWeek.read(prefs.sp.getString("buddy", "").orEmpty())

        val send = card("Send mine")
        val name = input("Your name").apply { setText(prefs.sp.getString("my_name", "")) }
        send.addView(name, Ui.full(this, 12))
        send.note("Your friend sees your name, minutes scrolled, minutes learned and posts skipped.")
        send.action("Send to a friend", true) {
            val typed = name.text.toString().replace("\n", " ").trim().take(20)
            prefs.sp.edit().putString("my_name", typed).apply()
            val code = mine.copy(name = typed.ifEmpty { "Me" }).code()
            open(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "My Pixie AI week. Copy this message into Buddy in your app: $code"), "Send to a friend"))
        }
        val get = card("Add theirs")
        val paste = input("Paste your friend's message", 2)
        get.addView(paste, Ui.full(this, 12))
        get.action("Add") {
            val found = BuddyWeek.read(paste.text.toString())
            if (found == null) say("I can't find a code in that message.")
            else { prefs.sp.edit().putString("buddy", found.code()).apply(); refresh() }
        }
        if (friend != null) {
            val both = card("${mine.name} and ${friend.name}")
            fun row(label: String, a: String, b: String) = both.addView(LinearLayout(this).apply {
                addView(Ui.text(this@BuddyActivity, label, 15f, Ui.MUTED), Ui.share(this@BuddyActivity))
                addView(Ui.text(this@BuddyActivity, a, 16f, bold = true), Ui.share(this@BuddyActivity))
                addView(Ui.text(this@BuddyActivity, b, 16f, bold = true), Ui.share(this@BuddyActivity))
            }, Ui.full(this, 12))
            row("", mine.name, friend.name)
            row("Scrolled", "${mine.scrolled} min", "${friend.scrolled} min")
            row("Learned", "${mine.learned} min", "${friend.learned} min")
            row("Skipped", "${mine.skipped}", "${friend.skipped}")
            both.note("${friend.name}'s numbers are from ${friend.day}.")
            both.action("Remove ${friend.name}") { prefs.sp.edit().remove("buddy").apply(); refresh() }
        }
    }
}

// ---- Scam check ----

object ScamCheck {
    private val links = Regex("(https?://|www\\.)\\S+|\\b\\S+\\.(apk|xyz|top|click|buzz|icu)\\b", RegexOption.IGNORE_CASE)

    /** Finds known scam patterns. An empty list does not prove that something is safe. */
    fun check(text: String): List<Config.Scam> {
        val lower = " " + text.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ") + " "
        val found = Config.scams.filter { scam -> scam.words.any { " ${it.lowercase()} " in lower } }.toMutableList()
        if (links.findAll(text).any { m -> val u = m.value.lowercase(); ".apk" in u || "xn--" in u || Regex("//\\d+\\.\\d+\\.\\d+").containsMatchIn(u) || Regex("bit\\.ly|tinyurl|\\.(xyz|top|click|buzz|icu)").containsMatchIn(u) }) {
            found += Config.Scam("Risky link", emptyList(), "Do not open it or install anything from it.")
        }
        return found
    }
}

class ScamActivity : PageActivity() {
    private lateinit var box: EditText
    private var typed = ""
    private var result: List<Config.Scam>? = null
    private val speak = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { typed = it; run() }
    }
    private val role = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Text shared from WhatsApp, Messages or any other app lands here.
        if (intent.action == Intent.ACTION_SEND) { typed = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().take(5000); result = ScamCheck.check(typed) }
    }

    override fun onPause() { if (::box.isInitialized) typed = box.text.toString(); super.onPause() }

    private fun run() { result = if (typed.isBlank()) null else ScamCheck.check(typed); refresh() }

    override fun build() {
        if (!group(Feature.SCAM, "Type, paste or say what the caller or message told you. It is checked on this phone and not saved.")) return
        if (!allowed("scam_check")) return
        result?.let { found ->
            if (found.isEmpty()) {
                card("No known scam pattern found").note("That doesn't mean it is safe. Never share a code or PIN, and call back on an official number.")
            } else found.forEach { card(it.name).apply { (getChildAt(0) as TextView).setTextColor(Ui.ALERT); note(it.advice, Ui.TEXT) } }
            if (found.isNotEmpty()) card("Already paid or shared something?").apply {
                note("In India, call the cyber crime helpline 1930 right away and tell your bank.")
                action("Call 1930") { open(Intent(Intent.ACTION_DIAL, Uri.parse("tel:1930"))) }
            }
        }
        val card = card("What did they say?")
        box = input("Example: your KYC has expired, share the OTP", 4).apply { setText(typed) }
        card.addView(box, Ui.full(this, 12))
        card.action("Check", true) { typed = box.text.toString(); run() }
        card.action("Say it instead") {
            runCatching {
                speak.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN"))
            }.onFailure { say("No speech service found on this phone.") }
        }
        val calls = card("Warn me about unknown callers")
        calls.note("Shows a safety reminder when a number that isn't in your contacts calls. Pixie AI does not listen to your calls.")
        val roles = getSystemService(RoleManager::class.java)
        when {
            !roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) -> calls.note("This phone doesn't support it.")
            roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) -> calls.note("It is on.", Ui.LEARN)
            else -> calls.action("Turn on") { runCatching { role.launch(roles.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)) } }
        }
    }
}

// ---- Plans, privacy, problems ----

class PlansActivity : PageActivity() {
    private val names = mapOf("quiz" to "Quiz on learning posts", "skip_spoilers" to "Spoiler blocker", "recap_card" to "Weekly recap picture", "buddy" to "Buddy", "scam_check" to "Scam check")

    override fun build() {
        heading("Plans", if (Config.everythingUnlocked) "Everything is unlocked while Pixie AI is being tested." else "Payments aren't open yet.")
        card("Free").note("Skip junk, rage-bait, flexing and ads. Post limit, focus, goals, voice and widget.")
        card("Plus").apply {
            note("${Config.price}, planned", Ui.ACCENT)
            Config.plusFeatures.forEach { note(names[it] ?: it, Ui.TEXT) }
            note(if (Config.everythingUnlocked) "You have Plus for free during testing." else "You can't buy this yet. No payment is taken.")
        }
    }
}

class PrivacyActivity : PageActivity() {
    override fun build() {
        heading("Privacy", "What Pixie AI can see, and what it does with it.")
        card("Reads").note("Text on screen in YouTube, Instagram and X, to find the current post, and the address and text of pages in your browser, to find adult content. That can include other text in those apps, such as an open chat. It is not saved, except for posts under Saved. Web addresses are never saved.")
        card("Looks at pictures").note("In the same apps, a picture of the screen is checked for adult content on this phone, soon after it appears and then now and again. It is never saved or sent. Turn it off under Block adult content.")
        card("Keeps on this phone").note("A tag, the app and the seconds watched per post. The text of saved posts. Your goal, topics and settings.")
        card("Uses the internet for").note("Downloading the AI models from Hugging Face, and checking GitHub for new rules a few times a day. Like any website, they see your internet address. Nothing you view or type is sent. Voice may use your phone's speech service online if offline speech is not installed.")
        card(Config.assistantName).note("If you allow it, reads your photos, videos and one folder that you choose, to find things for you. It asks Android for read access only, so it can't delete or change them. It keeps names, dates, kinds of documents and words without numbers, on this phone. If you turn on the wake phrase, the microphone listens for it while the screen is on, and the sound is never saved. When you ask it to use an app, it reads that screen to find the right button. Contacts are read only to find the person you name, and nothing from them is kept or sent.")
        card("Lab").note("Pictures, recordings and text that you try in the Lab are used for that one answer on this phone. They are not saved or sent. The hidden screen, if you set it up, throws its picture away at once. Pixie reads the text on it in the same way as in every other job.")
        card("Jobs").note("If you teach a job, its taps, the names of other buttons on those screens the words you typed, and a log of each step of the last runs, are kept on this phone until you tap Forget. Passwords and payment apps are left out. When you ask for research or prices, the app opens web pages like a browser does. The search engine, the websites and the shops see your search and your internet address. What the model reads and writes stays on this phone. Notifications are read only when you ask, one-time codes are left out, and they are never sent to anyone.")
        card("About me and applications").note("The facts you write, the answers you give and the list of applications stay on this phone. Pixie types them only into the form that is open when you ask for it. The website or app you apply on then receives them, as if you had typed them.")
        card("AI server").note("Off until you start it. The phone then asks the server address you entered for questions, answers them with its own model, and sends the answers back there. Questions can't use your apps, files or contacts, and are not saved.")
        card("Turn things off").apply {
            note("Each group on the first page has its own switch. A group that is off reads nothing, listens to nothing and uses no battery.")
            action("Turn the guard off") { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            action("Switch parts of the app off") { open(Intent(this@PrivacyActivity, MainActivity::class.java)) }
        }
        card("Delete my data").apply {
            note("Removes history, saved posts, goal and settings. The AI model stays.")
            var sure = false
            lateinit var button: TextView
            button = Ui.button(this@PrivacyActivity, "Delete everything") {
                if (!sure) { sure = true; button.text = "Tap again to delete. This can't be undone." }
                else {
                    val store = Store(this@PrivacyActivity)
                    try { store.clear() } finally { store.close() }
                    Finder.stop()
                    Finder(this@PrivacyActivity).use { it.forget() }
                    WakeService.turnOff(this@PrivacyActivity)
                    DeskService.turn(this@PrivacyActivity, false)
                    prefs.sp.edit().clear().apply()
                    GuardWidget.refresh(this@PrivacyActivity)
                    say("Deleted.")
                    open(Intent(this@PrivacyActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            addView(button, Ui.full(this@PrivacyActivity, 14))
        }
    }
}

class ReportActivity : PageActivity() {
    private fun details(): String {
        val version = packageManager.getPackageInfo(packageName, 0)
        val on = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(":").any { ComponentName.unflattenFromString(it) == ComponentName(this, GuardService::class.java) }
        val apps = Prefs.APPS.entries.joinToString { (id, name) -> "$name ${runCatching { packageManager.getPackageInfo(id, 0).versionName }.getOrNull() ?: "not installed"}" }
        return "Pixie AI ${version.versionName}, rules ${Config.revision}\n${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n" +
            "Guard on: $on, model ready: ${prefs.modelFile.exists()}\n$apps\nLast error: ${prefs.lastError.ifEmpty { "none" }}\nTalk and listening: ${Trouble.all(this).ifEmpty { "no problems" }}\n\nScreen report:\n${prefs.report.ifEmpty { "none" }.take(2500)}"
    }

    override fun build() {
        heading("Report a problem", "Say what went wrong. You see everything before it is sent.")
        val card = card("What happened?")
        val box = input("Example: nothing happens in Reels", 3)
        card.addView(box, Ui.full(this, 12))
        val info = details()
        fun full() = "${box.text}\n\n---\n$info"
        card.action("Open on GitHub", true) {
            val title = box.text.toString().lineSequence().first().take(70).ifBlank { "Problem report" }
            open(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/paraspipre/scroll-guard/issues/new?title=${Uri.encode(title)}&body=${Uri.encode(full())}")))
        }
        card.note("GitHub needs a free account, and reports there are public.")
        card.action("Send another way") {
            open(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, full()), "Send report"))
        }
        card("Also included").note(info)
        if (prefs.report.isEmpty()) card("Is a feed not detected?").apply {
            note("Turn on Testing in Settings, open that feed for a few seconds, then come back. The report then includes the names of the views on screen, never their text.")
            action("Open Settings") { open(Intent(this@ReportActivity, MainActivity::class.java).putExtra("tab", "SETTINGS")) }
        }
    }
}
