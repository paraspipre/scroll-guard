package com.paras.scrollguard

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads the AI model on any network. One download at a time, however often it is started.
 * A partly downloaded file is kept, so the next attempt continues from there.
 */
object ModelDownload : Download({ Config.modelUrl }, { Config.modelBytes }, { Config.modelHash })

/** The optional model for conversations. */
object TalkDownload : Download({ Config.talkUrl }, { Config.talkBytes }, { Config.talkHash })

open class Download(private val url: () -> String, private val bytes: () -> Long, private val hash: () -> String) {
    internal var testUrl: String? = null
    @Volatile var running = false
        private set
    @Volatile var done = 0L
        private set
    @Volatile var total = 0L
        private set
    /** What went wrong, or a short state such as "Reconnecting". */
    @Volatile var note = ""
        private set
    @Volatile private var cancelled = false

    @Synchronized
    fun start(part: File, model: File) {
        if (running || model.exists()) return
        val needed = bytes() - part.length() + Safety.SPARE_BYTES
        if (testUrl == null && part.parentFile!!.usableSpace < needed) {
            note = "Free up some space first. The download needs ${needed / 1_000_000} MB free, including a safety margin."
            return
        }
        running = true
        cancelled = false
        note = ""
        done = part.length()
        total = 0L
        Thread {
            try {
                note = download(part, model)
            } finally {
                running = false
            }
        }.start()
    }

    /** Stops the download and keeps what is already on the phone. */
    fun stop() { cancelled = true }

    private fun download(part: File, model: File): String {
        var failures = 0
        while (true) {
            val before = part.length()
            try {
                fetch(part)
                if (cancelled) return ""
                if (testUrl == null && !genuine(part)) {
                    part.delete()
                    return "The file arrived damaged, so I deleted it. Tap Download to try again."
                }
                return if (part.renameTo(model)) "" else "The model downloaded but could not be saved. Check your free space."
            } catch (e: WrongFile) {
                return "The file on the server has changed, so I didn't download it. Check for new rules in Settings, then try again."
            } catch (e: ServerRefused) {
                return "The server refused the download (code ${e.code}). Try the browser instead."
            } catch (e: IOException) {
                if (cancelled) return ""
                if (part.parentFile!!.usableSpace < 20_000_000L) return "Not enough free space. The model needs about ${bytes() / 1_000_000} MB."
                // Give up only after several attempts in a row that brought nothing new.
                failures = if (part.length() > before) 0 else failures + 1
                if (failures >= 6) return "The download stopped: ${e.message ?: "no connection"}. Tap Download to continue."
                note = "Reconnecting..."
                repeat(failures.coerceAtLeast(1) * 2) { if (!cancelled) Thread.sleep(1000) }
                if (cancelled) return ""
            }
        }
    }

    /** Compares the file's fingerprint with the one published on GitHub. */
    private fun genuine(file: File): Boolean {
        val expected = hash()
        if (expected.isEmpty()) return true
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == expected
    }

    private class WrongFile : Exception()
    private class ServerRefused(val code: Int) : Exception()

    private fun fetch(part: File) {
        val have = part.length()
        val connection = URL(testUrl ?: url()).openConnection() as HttpURLConnection
        connection.connectTimeout = 20_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("Accept-Encoding", "identity")
        if (have > 0) connection.setRequestProperty("Range", "bytes=$have-")
        try {
            val code = connection.responseCode
            if (code == 416) { part.delete(); throw IOException("restarting") }
            if (code in 400..499 && code != 408 && code != 429) throw ServerRefused(code)
            if (code != 200 && code != 206) throw IOException("server code $code")
            val resumed = code == 206
            Trace.log("download code=$code from=${if (resumed) have else 0L}")
            done = if (resumed) have else 0L
            total = connection.contentLengthLong.let { if (it > 0) it + done else 0L }
            // A different size means a different file. Better to know now than after the whole download.
            if (testUrl == null && total > 0 && total != bytes()) { Trace.log("download size $total, expected ${bytes()}"); throw WrongFile() }
            connection.inputStream.use { input ->
                FileOutputStream(part, resumed).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (!cancelled) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        done += count
                        note = ""
                    }
                }
            }
            if (!cancelled && total > 0 && done < total) throw IOException("connection closed early")
        } finally {
            connection.disconnect()
        }
    }
}
