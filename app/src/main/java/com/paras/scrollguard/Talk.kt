package com.paras.scrollguard

import android.app.ActivityManager
import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The larger model that can hold a conversation. Optional, and separate from the small one that judges posts. */
object TalkModel {
    fun file(context: Context) = File(context.getExternalFilesDir(null), Config.talkFile)
    fun part(context: Context) = File(context.getExternalFilesDir(null), Config.talkFile + ".part")
    fun ready(context: Context) = Config.talkFile.isNotEmpty() && file(context).exists()

    private fun version(context: Context) = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
    fun broken(context: Context, value: Boolean) = Prefs(context).sp.edit().putLong("talk_broken", if (value) version(context) else 0L).apply()
    fun isBroken(context: Context) = Prefs(context).sp.getLong("talk_broken", 0L) == version(context)

    /** Phones with less memory would slow down or close other apps. */
    fun fits(context: Context): Boolean {
        val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        return memory.totalMem >= Config.talkMemory
    }
}

/** The on-device model for conversation, for understanding requests and for choosing steps. Nothing it hears is saved. */
class Talker private constructor(private val context: Context) {
    private val pool = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue())
    private val thread = pool.asCoroutineDispatcher()
    private val safety = Safety(context, Config.talkFile, 1_600_000_000L, asked = true)
    private var engine: Engine? = null
    @Volatile private var chat: Conversation? = null
    @Volatile private var stopped = false
    private val turns = ArrayList<Pair<String, String>>()

    /** Null when ready, otherwise a sentence that says why not. */
    suspend fun load(talking: Boolean = true, see: Boolean = false, hear: Boolean = false): String? = withContext(thread) {
        busy()
        // Seeing and hearing need extra parts of the model, so they are loaded only for the experiments that use them.
        if ((see && !sees) || (hear && !hears)) { endChat(); runCatching { engine?.close() }; engine = null }
        if (engine != null) { if (talking && chat == null) runCatching { begin() }; return@withContext null }
        // Both models together can be too much for a phone.
        GuardService.current?.restModelNow()
        // Android needs a moment to give the memory back, so the first look can be wrong.
        var why = safety.restReason(loading = true)
        var waits = 0
        while (why != null && "emory" in why && waits++ < 16) { Thread.sleep(500); why = safety.restReason(loading = true) }
        if (waits > 0) Trouble.note(context, "talk waited for memory: $waits times, now ${why ?: "fine"}")
        why?.let { return@withContext "$it, so I can't talk right now." }
        for (backend in listOf(Backend.GPU(), Backend.CPU(threadCount = 4))) {
            if (safety.crashedBefore(backend.name) || safety.useless(backend.name)) continue
            safety.beforeStart(backend.name)
            val candidate = Engine(EngineConfig(modelPath = TalkModel.file(context).absolutePath, backend = backend, visionBackend = if (see) backend else null, audioBackend = if (hear) Backend.CPU() else null, maxNumImages = if (see) 1 else null, maxNumTokens = TOKENS, cacheDir = context.cacheDir.absolutePath))
            // Some graphics chips start the model and then return nonsense, so one easy question decides.
            val works = try {
                candidate.initialize()
                candidate.createConversation(ConversationConfig(samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0)))
                    .use { it.sendMessage("What is two plus two? Answer with one word.").toString().lowercase() }.let { "four" in it || "4" in it }
            } catch (e: Exception) { Trace.log("talk failed on ${backend.name}: ${e.message?.take(700)?.replace("\n", " ")}"); false }
            safety.afterStart(backend.name)
            Trace.log("talk on ${backend.name} works=$works")
            if (works) { engine = candidate; sees = see; hears = hear; TalkModel.broken(context, false); runCatching { if (talking) begin() else make(Config.requestSystem) }; return@withContext null }
            safety.rememberUseless(backend.name)
            runCatching { candidate.close() }
        }
        // Until the app is updated or the person tries again, questions stay with the simple commands.
        TalkModel.broken(context, true)
        "The talking model doesn't run on this phone. Finding, opening and searching still work."
    }

    /** Streams the answer. [piece] gets each new bit of text, off the main thread. */
    suspend fun ask(said: String, piece: (String) -> Unit): String = withContext(thread) {
        stopped = false
        busy()
        safety.restReason(loading = false)?.let { return@withContext "$it, so let's take a break from talking.".also(piece) }
        val answer = StringBuilder()
        for (attempt in 0..1) {
            // The model can only look back so far. Before that runs out, start fresh with the latest turns.
            if (chat == null || turns.sumOf { it.first.length + it.second.length } > MEMORY) begin()
            try {
                // The engine's Flow version needs another coroutines release and would crash, so this uses its plain callback.
                val finished = CountDownLatch(1)
                var failure: Throwable? = null
                chat!!.sendMessageAsync(said, object : MessageCallback {
                    override fun onMessage(message: Message) {
                        val text = message.toString()
                        if (!stopped && text.isNotEmpty()) { answer.append(text); piece(text) }
                    }
                    override fun onDone() = finished.countDown()
                    override fun onError(throwable: Throwable) { failure = throwable; finished.countDown() }
                })
                if (!finished.await(120, TimeUnit.SECONDS)) { runCatching { chat?.cancelProcess() }; finished.await(5, TimeUnit.SECONDS) }
                failure?.let { throw IllegalStateException(it.message, it) }
                break
            } catch (e: Exception) {
                Trace.log("talk call failed: ${e.message?.take(200)}")
                endChat()
                if (stopped || answer.isNotEmpty()) break
                if (attempt == 1) return@withContext "Sorry, I lost my train of thought. Say that again?".also(piece)
            }
        }
        answer.toString().trim().also { if (it.isNotEmpty()) turns += said to it }
    }

    // ---- Short questions with fixed instructions ----

    private var prepared: Pair<String, Conversation>? = null
    @Volatile private var quickChat: Conversation? = null

    /** The engine holds one chat at a time, so this ends any other. */
    private fun make(system: String, most: Int = 60, shots: List<Pair<String, String>> = emptyList()) {
        endChat()
        prepared = engine?.createConversation(
            ConversationConfig(systemInstruction = Contents.of(system), initialMessages = shots.flatMap { listOf(Message.user(it.first), Message.model(it.second)) }, samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0), maxOutputToken = most, prefillPrefaceOnInit = true)
        )?.let { "$most $system" to it }
    }

    /** Reads the instructions ahead of time, so the next [quick] answers sooner. */
    suspend fun prepare(system: String) = withContext(thread) { busy(); if (engine != null && prepared?.first != "60 $system") runCatching { make(system) }; Unit }

    /** One question, one short answer. Null if the model can't run now. */
    suspend fun quick(system: String, question: String, most: Int = 60, shots: List<Pair<String, String>> = emptyList()): String? = withContext(thread) {
        busy()
        if (load(talking = false) != null || safety.restReason(loading = false) != null) return@withContext null
        try {
            if (prepared?.first != "$most $system") make(system, most, shots)
            val c = prepared?.second ?: return@withContext null
            quickChat = c
            val began = android.os.SystemClock.elapsedRealtime()
            c.sendMessage(question).toString().trim().also { Trace.log("quick ms=${android.os.SystemClock.elapsedRealtime() - began}") }
        } catch (e: Exception) { Trace.log("quick failed: ${e.message?.take(200)}"); null } finally { quickChat = null; endChat() }
    }

    private var sees = false
    private var hears = false

    /** One order about a text, a picture (JPEG) or a recording (WAV). Returns the answer, and what went wrong if it did. */
    suspend fun sense(order: String, text: String, image: ByteArray?, sound: ByteArray?, piece: (String) -> Unit): Pair<String, String?> = withContext(thread) {
        busy()
        load(talking = false, see = image != null, hear = sound != null)?.let { return@withContext "" to it }
        safety.restReason(loading = false)?.let { return@withContext "" to "$it, so let's wait a moment." }
        val answer = StringBuilder()
        try {
            endChat()
            val c = engine!!.createConversation(ConversationConfig(systemInstruction = Contents.of(order), samplerConfig = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.3), maxOutputToken = 500))
            quickChat = c
            val finished = CountDownLatch(1)
            var failure: Throwable? = null
            val parts = listOfNotNull(image?.let { Content.ImageBytes(it) }, sound?.let { Content.AudioBytes(it) }, Content.Text(text))
            c.sendMessageAsync(Contents.of(parts), object : MessageCallback {
                override fun onMessage(message: Message) { val t = message.toString(); if (t.isNotEmpty()) { answer.append(t); piece(t) } }
                override fun onDone() = finished.countDown()
                override fun onError(throwable: Throwable) { failure = throwable; finished.countDown() }
            })
            if (!finished.await(240, TimeUnit.SECONDS)) { runCatching { c.cancelProcess() }; finished.await(5, TimeUnit.SECONDS) }
            quickChat = null
            runCatching { c.close() }
            busy()
            if (failure != null && answer.isEmpty()) { Trace.log("sense failed: ${failure?.message?.take(400)}"); "" to "The model couldn't do that on this phone." } else answer.toString().trim() to null
        } catch (e: Exception) { quickChat = null; Trace.log("sense failed: ${e.message?.take(400)}"); "" to "The model couldn't do that on this phone." }
    }

    /** One question about one picture (JPEG), always answered the same way. Null if the model can't run now, empty if it failed on this picture. */
    suspend fun look(picture: ByteArray, order: String, most: Int): String? = withContext(thread) {
        busy()
        if (load(talking = false, see = true) != null || safety.restReason(loading = false) != null) return@withContext null
        try {
            endChat()
            val began = android.os.SystemClock.elapsedRealtime()
            engine!!.createConversation(ConversationConfig(samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0), maxOutputToken = most)).use { c ->
                quickChat = c
                c.sendMessage(Contents.of(listOf(Content.ImageBytes(picture), Content.Text(order)))).toString().trim()
            }.also { Trace.log("look ms=${android.os.SystemClock.elapsedRealtime() - began}") }
        } catch (e: Exception) { Trace.log("look failed: ${e.message?.take(300)}"); "" } finally { quickChat = null; busy() }
    }

    fun stopQuick() { runCatching { quickChat?.cancelProcess() } }

    /** Ends the conversation and forgets it. The model itself stays ready for a little while. */
    suspend fun forget() = withContext(thread) { turns.clear(); endChat() }

    private fun begin() {
        endChat()
        while (turns.isNotEmpty() && turns.sumOf { it.first.length + it.second.length } > MEMORY / 2) turns.removeAt(0)
        val now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, h:mm a", Locale.ENGLISH))
        chat = engine?.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of("${Config.talkSystem} It is $now."),
                initialMessages = turns.flatMap { listOf(Message.user(it.first), Message.model(it.second)) },
                samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.7),
                maxOutputToken = 220,
                // Reads the instructions while saying hello, so the first answer comes sooner.
                prefillPrefaceOnInit = true,
            )
        )
    }

    /** Stops the current answer at once. Safe from any thread. */
    fun stop() { stopped = true; runCatching { chat?.cancelProcess() } }

    private fun endChat() { runCatching { chat?.close() }; chat = null; runCatching { prepared?.second?.close() }; prepared = null }

    suspend fun close() = withContext(thread) { endChat(); runCatching { engine?.close() }; engine = null; turns.clear() }

    companion object {
        @Volatile private var one: Talker? = null
        private val handler = android.os.Handler(android.os.Looper.getMainLooper())
        private val sleep: Runnable = Runnable { if (TalkActivity.active) busy() else one?.let { t -> kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch { t.close() } } }

        /** Everyone shares one model, because it is large. */
        @Synchronized fun shared(context: Context): Talker = one ?: Talker(context.applicationContext).also { one = it }
        /** Gives the memory back after three quiet minutes. */
        @Volatile private var used = -60_000L
        /** The small model for the feed waits while this one works or was just asked something. Together they slow the phone down. */
        val inUse: Boolean get() = TalkActivity.active || (one?.pool?.activeCount ?: 0) > 0 || android.os.SystemClock.elapsedRealtime() - used < 10_000
        /** Gives the memory back at once when the feed needs it, unless someone is talking. */
        suspend fun makeRoom() { if (!inUse) one?.close() }
        private fun busy() { used = android.os.SystemClock.elapsedRealtime(); handler.removeCallbacks(sleep); handler.postDelayed(sleep, 3 * 60_000L) }

        private const val TOKENS = 4096
        /** In letters. About 4 letters make a token, but Hindi needs more tokens, so this leaves plenty of room. */
        private const val MEMORY = 6000

        /** Cuts finished sentences off the front of [text], so speaking can start before the answer is complete. */
        fun sentences(text: String): Pair<List<String>, String> {
            val done = ArrayList<String>()
            var start = 0
            for (m in Regex("[.!?।]+[\"')]*\\s+|\\n+").findAll(text)) {
                val sentence = text.substring(start, m.range.last + 1)
                // "Dr. " or "3. " alone is not a sentence.
                if (sentence.trim().length < 12 && '\n' !in m.value) continue
                done += sentence.trim(); start = m.range.last + 1
            }
            return done.filter { it.isNotEmpty() } to text.substring(start)
        }

        /** Signs that a voice would read out loud. */
        fun speakable(text: String) = text.replace(Regex("[*_#`>|]+"), "").replace(Regex("[\\p{So}\\p{Cs}\\uFE0F\\u200D]"), "").replace(Regex("\\s+"), " ").trim()

        private val danger = Regex("\\b(kill myself|killing myself|suicide|suicidal|end my life|want to die|wanna die|hurt myself|hurting myself|harm myself|self harm|marna chahta|marna chahti|khudkushi|jaan de d)")
        /** Too important to leave to a small model. */
        fun inDanger(said: String) = danger.containsMatchIn(said.lowercase().replace('-', ' '))
        const val HELP = "I'm really glad you told me. I'm only an app, and you deserve a real person with you right now. " +
            "Please call Tele MANAS on 14416, it's free and open day and night in India, or 112 if you're in danger. " +
            "Is there someone near you that you can call or sit with?"
        fun goodbye(said: String) = Regex("^(ok |okay |thanks |thank you )*(bye|bye bye|goodbye|good night|stop talking|end( the)? (talk|chat|conversation|call)|that's all|that is all|thats all)( pixie| for now| now)*$")
            .matches(said.lowercase().replace(Regex("[.,!?]"), "").replace(Regex("\\s+"), " ").trim())
    }
}
