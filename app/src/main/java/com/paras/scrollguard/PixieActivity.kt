package com.paras.scrollguard

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContracts

/** Sets up the assistant. Everything here is off until it is switched on. */
class PixieActivity : PageActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private val again = object : Runnable { override fun run() { refresh(); if (Finder.busy || WakeModel.running) handler.postDelayed(this, 1500) } }

    private val photos = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (Finder.allowed(this)) read() else say("Without this I can't find photos. You can allow it in App info.")
        refresh()
    }
    private val folder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            // Read access only. The write permission that Android offers here is not taken.
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            Finder(this).use { it.folder = uri }
            read()
        }
        refresh()
    }
    private val microphone = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.RECORD_AUDIO] == true) wakeOn() else say("I need the microphone to hear my name.")
    }

    private val reaching = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }

    private fun read() { FinderJob.plan(this); Finder.start(this, 400); watch() }
    private fun watch() { handler.removeCallbacks(again); handler.postDelayed(again, 800) }

    private fun wakeOn() {
        prefs.sp.edit().putBoolean(WakeService.KEY, true).apply()
        if (WakeModel.ready(this)) WakeService.startIfOn(this)
        else WakeModel.download(this) { runOnUiThread { if (!isDestroyed) { WakeService.startIfOn(this); refresh() } } }
        refresh()
        watch()
    }

    override fun onResume() { super.onResume(); WakeService.startIfOn(this); if (Finder.busy || WakeModel.running) watch() }
    override fun onPause() { handler.removeCallbacks(again); super.onPause() }

    override fun build() {
        val name = Config.assistantName
        heading(name, "Ask for a file, a video, a message, a call or an app. I never delete or change your files.")
        card("Try saying").apply {
            listOf("Find my Aadhaar card", "Show screenshots from yesterday", "Search paneer recipe on YouTube", "Message hi to Rahul on WhatsApp", "Call Mummy", "Play Python tutorial on YouTube", "Open YouTube in Brave", "Skip the ad", "Turn on dark mode in settings", "Focus for 30 minutes").forEach { note(it, Ui.TEXT) }
            action("Talk to $name", true) { open(TalkActivity.best(this@PixieActivity)) }
        }

        card("Talk with $name").apply {
            note("A real back-and-forth by voice. Discuss a decision, an idea or your day. English works best, and simple Hinglish works too.", Ui.TEXT)
            val size = "%.1f GB".format(Config.talkBytes / 1e9)
            when {
                Config.talkFile.isEmpty() -> note("Not available right now.")
                !TalkModel.fits(this@PixieActivity) -> note("This phone doesn't have enough memory for it. It needs at least 6 GB of RAM.")
                TalkModel.ready(this@PixieActivity) -> {
                    note("It thinks on this phone and forgets the talk when you end it. It can get facts wrong and doesn't know today's news, so say \"search for\" when it matters.")
                    action("Start talking", true) { open(TalkActivity.open(this@PixieActivity)) }
                    action("Remove the talking model ($size)") { TalkModel.file(this@PixieActivity).delete(); refresh() }
                }
                else -> {
                    note("This needs a second AI model, a $size download. You'll find it on the first page.")
                    action(if (TalkDownload.running) "See the download" else "Get the talking model", true) { open(Intent(this@PixieActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) }
                }
            }
        }

        card("Wake me by voice").apply {
            val on = prefs.sp.getBoolean(WakeService.KEY, false)
            note("Say \"${Config.wakeTitle}\", wait for the popup, then ask.", Ui.TEXT)
            note("The microphone then listens for the name while the screen is on. It uses some battery, and Android shows its microphone dot. Sound stays on this phone and is never saved. The first time, about 41 MB is downloaded.")
            if (WakeModel.note.isNotEmpty()) note(WakeModel.note, Ui.ACCENT)
            if (on) action("Turn off") { WakeService.turnOff(this@PixieActivity); refresh() }
            else action("Turn on", true) { microphone.launch(listOfNotNull(Manifest.permission.RECORD_AUDIO, if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null).toTypedArray()) }
            if (GuardService.current == null) note("Turn on the guard as well. Without it I can only show a notification when you call me.")
        }
        card("Message, call and tap").apply {
            val contacts = People.allowed(this@PixieActivity)
            val calls = checkSelfPermission(Manifest.permission.CALL_PHONE) == android.content.pm.PackageManager.PERMISSION_GRANTED
            note("I can send a WhatsApp message, call someone, play a YouTube video, skip an ad, scroll, go back, type, or tap a button you name. I stay out of payment apps and never delete.")
            note("With the talking model, say it in your own words, in English or Hinglish. For longer jobs I go through the app step by step, and you can watch and press Stop at any time. This part is experimental, so keep an eye on it.")
            if (GuardService.current == null) note("Turn on the guard for this. It's what lets me tap.", Ui.ACCENT)
            if (!contacts || !calls) action("Allow contacts and calls", true) { reaching.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)) }
            val asks = prefs.sp.getBoolean(Assistant.ASK_FIRST, true)
            note(if (asks) "I check with you before I send or call." else "I send and call at once, even if I heard it wrong.", Ui.TEXT)
            action(if (asks) "Stop checking first" else "Check with me first") { prefs.sp.edit().putBoolean(Assistant.ASK_FIRST, !asks).apply(); refresh() }
        }

        val finder = Finder(this)
        val (done, all) = finder.progress()
        val chosen = finder.folder
        finder.close()
        card("Find photos and videos").apply {
            if (!Finder.allowed(this@PixieActivity)) {
                note("I read the text and things in your pictures on this phone, so \"Aadhaar card\" finds the right one. Nothing is sent. Numbers in the text are never written down.")
                action("Allow reading photos", true) { photos.launch(Finder.permissions()) }
            } else {
                note(if (all == 0) "No pictures looked at yet." else "$done of $all pictures read.", Ui.TEXT)
                val ready = TalkModel.ready(this@PixieActivity)
                note(if (ready) "Each picture takes a few seconds. The rest are read while the phone is charging and you're not using it. I rest when it's warm or the battery is low." else "I find them by name and date for now. To read what's in them I need my talking model, which you can get on Today.")
                if (Finder.busy) action("Stop reading") { Finder.stop(); watch() } else if (ready && (done < all || all == 0)) action("Read now") { read() }
            }
        }
        card("Find documents").apply {
            note(if (chosen == null) "PDFs and other files need one folder that you choose. Android doesn't offer the main Downloads folder here, so pick a folder inside it, or Documents." else "Looking in: ${DocumentsContract.getTreeDocumentId(chosen).substringAfter(':').ifEmpty { "the chosen folder" }}")
            action(if (chosen == null) "Choose a folder" else "Choose another folder") {
                runCatching { folder.launch(DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents")) }.onFailure { say("This phone has no folder picker.") }
            }
        }
        card("Missions").apply {
            note("For jobs with several parts, a team of agents makes a plan, does it step by step and checks the result.", Ui.TEXT)
            note("Try: \"what did I miss\", \"research the best time to visit Coorg\", or \"compare prices of Sony headphones and send the best one to Rahul\".")
            action("Open Missions", true) { open(Intent(this@PixieActivity, MissionActivity::class.java)) }
        }
        card("Think and do").apply {
            note("I can read a page and judge it for you, fill in forms, reply in a chat, and apply for jobs that fit you.", Ui.TEXT)
            note("Try: \"is this job good for me\", \"fill this form\", \"reply to this\", or \"apply for data scientist jobs in Bangalore on LinkedIn\".")
            note("I answer only from what you told me. If I don't know, I ask you.")
            action(if (Me.facts(this@PixieActivity).isBlank()) "Tell me about you" else "About me", true) { open(Intent(this@PixieActivity, AboutActivity::class.java)) }
            action("Applications") { open(Intent(this@PixieActivity, AppliedActivity::class.java)) }
        }
        if (all > 0) card("Forget what I read").action("Clear my notes") { Finder.stop(); Finder(this).use { it.forget() }; say("Cleared. Your files are untouched."); refresh() }
    }
}
