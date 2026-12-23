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
    private val again = object : Runnable { override fun run() { refresh(); if (Finder.busy || WakeModel.running || TalkDownload.running) handler.postDelayed(this, 1500) } }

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

    private fun read() { FinderJob.plan(this); Finder.start(this, 1000); watch() }
    private fun watch() { handler.removeCallbacks(again); handler.postDelayed(again, 800) }

    private fun wakeOn() {
        prefs.sp.edit().putBoolean(WakeService.KEY, true).apply()
        if (WakeModel.ready(this)) WakeService.startIfOn(this)
        else WakeModel.download(this) { runOnUiThread { if (!isDestroyed) { WakeService.startIfOn(this); refresh() } } }
        refresh()
        watch()
    }

    override fun onResume() { super.onResume(); WakeService.startIfOn(this); if (Finder.busy || WakeModel.running || TalkDownload.running) watch() }
    override fun onPause() { handler.removeCallbacks(again); super.onPause() }

    override fun build() {
        val name = Config.assistantName
        heading(name, "Ask for a photo, a file, a web search or an app. I can only look and open. I can't delete or change your files.")
        card("Try saying").apply {
            listOf("Find my Aadhaar card", "Show screenshots from yesterday", "Search paneer recipe on YouTube", "Open WhatsApp", "Focus for 30 minutes").forEach { note(it, Ui.TEXT) }
            action("Talk to $name", true) { open(Intent(this@PixieActivity, VoiceActivity::class.java)) }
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
                TalkDownload.running -> {
                    val all = maxOf(TalkDownload.total, Config.talkBytes)
                    note("${TalkDownload.done / 1_000_000} of ${all / 1_000_000} MB${if (TalkDownload.done >= all) ". Checking the file..." else ""}", Ui.ACCENT)
                    if (TalkDownload.note.isNotEmpty()) note(TalkDownload.note)
                    note("Keep the app open if you can. If it stops, it continues from the same place.")
                    action("Stop") { TalkDownload.stop(); watch() }
                }
                else -> {
                    note("This needs a second AI model, a $size download. Use Wi-Fi if your data is limited.")
                    if (TalkDownload.note.isNotEmpty()) note(TalkDownload.note, Ui.ACCENT)
                    action(if (TalkModel.part(this@PixieActivity).exists()) "Continue download" else "Download $size", true) {
                        TalkDownload.start(TalkModel.part(this@PixieActivity), TalkModel.file(this@PixieActivity)); refresh(); watch()
                    }
                }
            }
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
                note("The rest are read while the phone is charging. Reading rests when the phone is warm.")
                if (Finder.busy) action("Stop reading") { Finder.stop(); watch() } else if (done < all || all == 0) action("Read now") { read() }
            }
        }
        card("Find documents").apply {
            note(if (chosen == null) "PDFs and other files need one folder that you choose. Android doesn't offer the main Downloads folder here, so pick a folder inside it, or Documents." else "Looking in: ${DocumentsContract.getTreeDocumentId(chosen).substringAfter(':').ifEmpty { "the chosen folder" }}")
            action(if (chosen == null) "Choose a folder" else "Choose another folder") {
                runCatching { folder.launch(DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents")) }.onFailure { say("This phone has no folder picker.") }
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
        if (all > 0) card("Forget what I read").action("Clear my notes") { Finder.stop(); Finder(this).use { it.forget() }; say("Cleared. Your files are untouched."); refresh() }
    }
}
