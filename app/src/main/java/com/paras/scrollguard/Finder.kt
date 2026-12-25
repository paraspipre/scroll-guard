package com.paras.scrollguard

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking

enum class Kind { PHOTO, VIDEO, FILE }
data class Found(val uri: Uri, val name: String, val kind: Kind, val mime: String, val date: Long, val tag: String, val score: Int)

/**
 * Finds photos, videos and documents. It only ever reads: the app asks Android for read access alone, so Android itself
 * refuses any attempt to change or delete these files. Its own notes about them live in finder.db inside the app.
 */
class Finder(private val context: Context) : SQLiteOpenHelper(context, "finder.db", null, 1) {
    private val prefs = Prefs(context)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE files(uri TEXT PRIMARY KEY, name TEXT, folder TEXT, kind TEXT, mime TEXT, date INTEGER, tag TEXT DEFAULT '', words TEXT DEFAULT '', done INTEGER DEFAULT 0, seen INTEGER DEFAULT 0)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    // ---- Looking through the phone ----

    var folder: Uri?
        get() = prefs.sp.getString("finder_folder", null)?.let(Uri::parse)
        set(value) = prefs.sp.edit().putString("finder_folder", value?.toString()).apply()

    /** Lists what is there. Fast, because it opens no file. */
    fun list() {
        val round = System.currentTimeMillis()
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (allowed(context)) {
                media(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, Kind.PHOTO, round)
                media(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, Kind.VIDEO, round)
            }
            folder?.let { runCatching { documents(it, DocumentsContract.getTreeDocumentId(it), "", 0, round) } }
            // Files that are gone from the phone leave the notes too.
            db.delete("files", "seen<>?", arrayOf(round.toString()))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private fun remember(uri: Uri, name: String, folder: String, kind: Kind, mime: String, date: Long, round: Long) {
        val values = ContentValues().apply { put("uri", uri.toString()); put("name", name); put("folder", folder); put("kind", kind.name); put("mime", mime); put("date", date); put("seen", round) }
        if (writableDatabase.update("files", values, "uri=?", arrayOf(uri.toString())) == 0) writableDatabase.insert("files", null, values)
    }

    private fun media(source: Uri, kind: Kind, round: Long) {
        val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.BUCKET_DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.DATE_ADDED)
        context.contentResolver.query(source, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) remember(ContentUris.withAppendedId(source, c.getLong(0)), c.getString(1).orEmpty(), c.getString(2).orEmpty(), kind, c.getString(3).orEmpty(), c.getLong(4) * 1000, round)
        }
    }

    private fun documents(tree: Uri, parent: String, path: String, depth: Int, round: Long) {
        if (depth > 6) return
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        context.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent), columns, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0); val name = c.getString(1).orEmpty(); val mime = c.getString(2).orEmpty()
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) documents(tree, id, "$path $name", depth + 1, round)
                else remember(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, path, if (mime.startsWith("image/")) Kind.PHOTO else if (mime.startsWith("video/")) Kind.VIDEO else Kind.FILE, mime, c.getLong(3), round)
            }
        }
    }

    // ---- Reading what is in the pictures ----

    fun progress(): Pair<Int, Int> = readableDatabase.rawQuery("SELECT COUNT(*), COALESCE(SUM(done),0) FROM files WHERE kind='PHOTO' OR mime='application/pdf'", null).use { it.moveToFirst(); it.getInt(1) to it.getInt(0) }

    /**
     * Reads up to [limit] new pictures with Gemma, a few seconds for each. Documents come first, then the newest.
     * It makes way for a feed, a talk or a mission, and rests when the phone is warm or low on battery.
     */
    fun read(limit: Int, go: () -> Boolean) {
        // Without the model, files are still found by name, date and folder.
        if (!TalkModel.ready(context)) return
        val waiting = mutableListOf<Pair<Uri, String>>()
        val likely = listOf("scan", "doc", "aadh", "card", "licen", "passport", "bill", "invoice").joinToString(" OR ") { "lower(name || ' ' || folder) LIKE '%$it%'" }
        readableDatabase.rawQuery("SELECT uri, mime FROM files WHERE done=0 AND (kind='PHOTO' OR mime='application/pdf') ORDER BY (mime='application/pdf' OR $likely) DESC, date DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) waiting += Uri.parse(c.getString(0)) to c.getString(1)
        }
        for ((uri, mime) in waiting) {
            if (!go() || resting()) break
            val picture = runCatching { if (mime == "application/pdf") firstPage(uri) else picture(uri) }.getOrElse { Trace.log("could not open a file: ${it.javaClass.simpleName}"); null }
            var tag = ""
            var words = ""
            if (picture != null) {
                // If the model can't run now, this picture waits for the next time.
                val seen = try { runBlocking { Eyes.notes(context, picture) } } finally { picture.recycle() } ?: break
                if (!go()) break
                tag = tagOf(seen.text)
                if (Trace.on) Trace.log("notes tag=[$tag] things=${seen.things} letters=${seen.text.length}")
                words = (wordsOf(seen.text) + if (mime == "application/pdf") emptyList() else seen.things).distinct().joinToString(" ")
            }
            writableDatabase.update("files", ContentValues().apply { put("done", 1); put("tag", tag); put("words", words) }, "uri=?", arrayOf(uri.toString()))
        }
    }

    private fun resting(): Boolean {
        val power = context.getSystemService(PowerManager::class.java)
        val battery = context.getSystemService(BatteryManager::class.java)
        return power.isPowerSaveMode || power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE ||
            (!battery.isCharging && battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) in 1..29) ||
            GuardService.current?.inUse == true || TalkActivity.active || Crew.busy
    }

    private fun picture(uri: Uri): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val longest = maxOf(info.size.width, info.size.height)
        if (longest > 1600) decoder.setTargetSize((info.size.width * 1600L / longest).toInt().coerceAtLeast(1), (info.size.height * 1600L / longest).toInt().coerceAtLeast(1))
    }

    private fun firstPage(uri: Uri): Bitmap = context.contentResolver.openFileDescriptor(uri, "r")!!.use { file ->
        PdfRenderer(file).use { pdf ->
            pdf.openPage(0).use { page ->
                Bitmap.createBitmap(1200, (1200L * page.height / page.width).toInt().coerceIn(1, 2400), Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE)
                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }

    // ---- Searching ----

    fun search(request: String): List<Found> {
        val ask = Ask.from(request)
        val rows = mutableListOf<Found>()
        readableDatabase.rawQuery("SELECT uri,name,folder,kind,mime,date,tag,words FROM files", null).use { c ->
            while (c.moveToNext()) {
                val kind = Kind.valueOf(c.getString(3)); val date = c.getLong(5)
                if (ask.kind != null && ask.kind != kind) continue
                if (ask.from != null && (date < ask.from || date >= ask.until!!)) continue
                if (ask.screenshot && "screenshot" !in (c.getString(1) + c.getString(2)).lowercase()) continue
                val tag = c.getString(6)
                val name = " " + (c.getString(1).substringBeforeLast('.') + " " + c.getString(2)).lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ") + " "
                val words = " " + c.getString(7) + " "
                var score = 0
                if (ask.document != null) {
                    if (tag == ask.document.name) score += 10
                    if (ask.document.say.any { it.length > 3 && it in name }) score += 6
                }
                ask.words.forEach { w -> if (w in name) score += 4 else if (" $w" in words) score += 2 }
                if (score == 0 && ask.document == null && ask.words.isEmpty() && (ask.kind != null || ask.from != null || ask.screenshot)) score = 1
                if (score > 0) rows += Found(Uri.parse(c.getString(0)), c.getString(1), kind, c.getString(4), date, tag, score)
            }
        }
        return rows.sortedWith(compareByDescending<Found> { it.score }.thenByDescending { it.date }).take(20)
    }

    /** What was asked for, taken out of an ordinary sentence. */
    class Ask(val document: Config.Document?, val kind: Kind?, val screenshot: Boolean, val from: Long?, val until: Long?, val words: List<String>) {
        companion object {
            private val filler = setOf("the", "my", "me", "for", "and", "with", "that", "this", "from", "find", "open", "show", "search", "look", "get", "please", "where", "file", "files", "folder", "phone", "gallery", "one", "last", "card", "pdf", "document", "documents", "latest", "can", "you", "photo", "photos", "picture", "pictures", "image", "images", "pic", "pics", "video", "videos", "screenshot", "screenshots", "clip", "clips", "today", "yesterday", "week", "month", "of", "in", "a", "an", "is", "are", "to", "on")

            fun from(request: String, today: LocalDate = LocalDate.now()): Ask {
                val t = " " + request.lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ").trim() + " "
                val document = Config.documents.flatMap { d -> d.say.map { it to d } }.filter { " ${it.first} " in t }.maxByOrNull { it.first.length }
                fun has(p: String) = Regex(" ($p) ").containsMatchIn(t)
                val kind = when { document != null -> null; has("videos?|clips?|recording") -> Kind.VIDEO; has("photos?|pictures?|images?|pics?|screenshots?|selfies?") -> Kind.PHOTO; has("pdf|documents?") -> Kind.FILE; else -> null }
                val range: Pair<LocalDate, LocalDate>? = when {
                    has("today") -> today to today.plusDays(1)
                    has("yesterday") -> today.minusDays(1) to today
                    has("last week|this week") -> today.minusDays(7) to today.plusDays(1)
                    has("last month|this month") -> today.minusDays(31) to today.plusDays(1)
                    else -> null
                }
                fun ms(d: LocalDate) = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                val said = document?.first.orEmpty().split(' ')
                val words = t.trim().split(' ').filter { it.length > 2 && it !in filler && it !in said }.map { if (it.length > 4) it.removeSuffix("s") else it }
                return Ask(document?.second, kind, has("screenshots?"), range?.first?.let(::ms), range?.second?.let(::ms), words)
            }
        }
    }

    fun forget() { writableDatabase.delete("files", null, null) }

    companion object {
        fun permissions(): Array<String> = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO) else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        fun allowed(context: Context): Boolean = permissions().any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

        /** The kind of document, from the text on it. */
        fun tagOf(text: String): String {
            val t = text.lowercase().replace(Regex("\\s+"), " ")
            return Config.documents.firstOrNull { d -> d.text.any { it in t } || (d.pattern != null && d.pattern.containsMatchIn(t) && d.with.any { it in t }) }?.name.orEmpty()
        }

        /** Words for searching. Anything with a digit is dropped, so ID, card and phone numbers are never written down. */
        fun wordsOf(text: String): List<String> = text.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { w -> w.length in 3..24 && w.none { it.isDigit() } }.distinct().take(80)

        fun view(found: Found): Intent = Intent(Intent.ACTION_VIEW).setDataAndType(found.uri, found.mime.ifEmpty { "*/*" }).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

        @Volatile var busy = false
            private set
        @Volatile private var stopped = false
        fun stop() { stopped = true }

        /** Lists and reads in the background, one run at a time. */
        fun start(context: Context, limit: Int, minutes: Int = 30, done: () -> Unit = {}) {
            synchronized(this) { if (busy) return; busy = true; stopped = false }
            val app = context.applicationContext
            val end = System.currentTimeMillis() + minutes * 60_000L
            Thread {
                val finder = Finder(app)
                try { finder.list(); finder.read(limit) { !stopped && System.currentTimeMillis() < end } } catch (e: Exception) { Trace.log("finder failed ${e.javaClass.simpleName} ${e.message?.take(80)}") }
                finally { Trace.log("finder done ${runCatching { finder.progress() }.getOrNull()}"); finder.close(); busy = false; done() }
            }.start()
        }
    }
}

/** Reads the rest of the pictures while the phone is charging and nobody is using it. */
class FinderJob : android.app.job.JobService() {
    override fun onStartJob(job: android.app.job.JobParameters): Boolean {
        if (!Features.on(this, Feature.FILES) || !Finder.allowed(this) && Finder(this).use { it.folder } == null) return false
        // Android gives a job about ten minutes. What is left goes into the next one, as long as the phone is charging.
        Finder.start(this, 5000, minutes = 8) {
            val (done, all) = Finder(this).use { it.progress() }
            if (done < all && TalkModel.ready(this)) next(this)
            jobFinished(job, false)
        }
        return true
    }
    override fun onStopJob(job: android.app.job.JobParameters): Boolean { Finder.stop(); return true }

    companion object {
        fun cancel(context: Context) = context.getSystemService(android.app.job.JobScheduler::class.java).run { cancel(7); cancel(8) }
        fun plan(context: Context) {
            val job = android.app.job.JobInfo.Builder(7, android.content.ComponentName(context, FinderJob::class.java))
                .setRequiresCharging(true).setRequiresDeviceIdle(true).setPeriodic(12 * 60 * 60_000L).build()
            context.getSystemService(android.app.job.JobScheduler::class.java).schedule(job)
        }
        private fun next(context: Context) {
            val job = android.app.job.JobInfo.Builder(8, android.content.ComponentName(context, FinderJob::class.java))
                .setRequiresCharging(true).setRequiresDeviceIdle(true).setMinimumLatency(2 * 60_000L).build()
            context.getSystemService(android.app.job.JobScheduler::class.java).schedule(job)
        }
    }
}
