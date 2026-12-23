package com.paras.scrollguard

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

data class Quiz(val question: String, val options: List<String>, val answer: Int)

/** Runs the on-device model. All calls share one thread because the engine handles one chat at a time. */
class LocalModel(private val context: Context) {
    private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private var engine: Engine? = null

    private val safety = Safety(context)
    @Volatile private var lastLoadTry = 0L

    /** Starts the model unless the phone is hot, low on power or memory, or a start crashed before. */
    suspend fun load(file: File) = withContext(thread) {
        if (engine != null || !file.exists() || Talker.inUse) return@withContext
        lastLoadTry = SystemClock.elapsedRealtime()
        safety.restReason(loading = true)?.let { Trace.log("model rests: $it"); return@withContext }
        // Some phones start the model on the graphics chip but get nonsense from it. Keep it only if it can label an easy post.
        for (backend in listOf(Backend.GPU(), Backend.CPU(threadCount = 4))) {
            if (safety.crashedBefore(backend.name)) { Trace.log("model skips ${backend.name}, it crashed before"); continue }
            if (safety.useless(backend.name)) continue
            if (Talker.inUse) { Trace.log("model waits for the talking model"); return@withContext }
            safety.beforeStart(backend.name)
            engine = start(file, backend)
            val works = engine != null && label("Learn Python lists in this free coding lesson", emptyList(), trace = true) == Verdict.LEARNING
            safety.afterStart(backend.name)
            Trace.log("model on ${backend.name} works=$works")
            if (works) break
            // Do not spend three seconds and battery on the same failure at every start.
            if (engine == null || !works) safety.rememberUseless(backend.name)
            endChat()
            runCatching { engine?.close() }
            engine = null
        }
        if (Trace.on && engine != null) samples.forEach { if (!Talker.inUse) label(it, emptyList(), trace = true) }
    }

    private fun start(file: File, backend: Backend): Engine? {
        val candidate = Engine(
            EngineConfig(
                modelPath = file.absolutePath,
                backend = backend,
                maxNumTokens = 1024,
                cacheDir = context.cacheDir.absolutePath,
            )
        )
        return try {
            candidate.initialize()
            candidate
        } catch (e: Exception) {
            Trace.log("model start failed on ${backend.name}: ${e.message?.take(300)}")
            Log.w(TAG, "Model did not start on ${backend.name}", e)
            runCatching { candidate.close() }
            null
        }
    }

    suspend fun unload() = withContext(thread) {
        endChat()
        runCatching { engine?.close() }
        engine = null
    }

    /** Returns null when the model is missing, still loading, or gave no usable answer. */
    suspend fun classify(text: String, topics: List<String>): Verdict? = withContext(thread) {
        if (Talker.inUse) return@withContext null
        val reason = safety.restReason(loading = false)
        when {
            reason != null -> {
                Trace.log("model rests: $reason")
                endChat()
                if (engine != null) { runCatching { engine?.close() }; engine = null }
                null
            }
            // It rested earlier. Try again now and then, once the phone has recovered.
            engine == null && SystemClock.elapsedRealtime() - lastLoadTry > 120_000 -> { load(Prefs(context).modelFile); label(text, topics) }
            else -> label(text, topics)
        }
    }

    /** With [trace], logs the raw answer. Used only for the fixed examples, never for real posts. */
    private fun label(text: String, topics: List<String>, trace: Boolean = false): Verdict? {
        val began = SystemClock.elapsedRealtime()
        // Every post gets a fresh chat. Earlier posts in the same chat made the model mislabel good ones.
        if (chat == null || chatTopics != topics) startChat(topics)
        val raw = try {
            chat?.sendMessage("Caption: ${text.take(250)}")?.toString()?.let(::clean)
        } catch (e: Exception) {
            Trace.log("model call failed: ${e.message?.take(200)}")
            Log.w(TAG, "Model call failed", e)
            null
        }
        endChat()
        if (trace) Trace.log("sample [${text.take(30)}] raw=[${raw?.take(40)?.replace("\n", " ")}] ms=${SystemClock.elapsedRealtime() - began}")
        val answer = raw?.lowercase() ?: return null
        return Config.promptAnswers.filterKeys { it in answer }.minByOrNull { answer.indexOf(it.key) }?.value
    }

    private var chat: Conversation? = null
    private var chatTopics: List<String> = emptyList()

    /** Reads the examples in advance, so the next answer comes quickly. */
    suspend fun prepare(topics: List<String>) = withContext(thread) {
        if (engine != null && chat == null && safety.restReason(loading = false) == null) runCatching { startChat(topics) }
    }

    private fun startChat(topics: List<String>) {
        endChat()
        val examples = topics.take(3).map { "About $it" to "useful" } + Config.promptExamples
        chat = engine?.createConversation(settings(Config.promptSystem, 8, examples.map { "Caption: ${it.first}" to it.second }))
        chatTopics = topics
    }

    private fun endChat() {
        runCatching { chat?.close() }
        chat = null
    }

    private fun settings(system: String, maxTokens: Int, examples: List<Pair<String, String>> = emptyList()) = ConversationConfig(
        systemInstruction = Contents.of(system),
        initialMessages = examples.flatMap { listOf(Message.user(it.first), Message.model(it.second)) },
        samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0),
        maxOutputToken = maxTokens,
        thinkingConfig = ThinkingConfig(enableThinking = false),
        extraContext = mapOf("enable_thinking" to false),
        prefillPrefaceOnInit = examples.isNotEmpty(),
    )

    private fun clean(answer: String) = answer.replace(Regex("<think>.*?(</think>|$)", RegexOption.DOT_MATCHES_ALL), "").trim()

    suspend fun quiz(captions: List<String>): Quiz? = withContext(thread) {
        val answer = ask(
            system = "You write one short multiple-choice question that checks what someone learned.",
            prompt = "Captions of posts they just watched:\n" +
                captions.joinToString("\n") { "- ${it.take(250)}" } +
                "\n\nAsk about one fact stated in a caption. Use exactly this format:\n" +
                "Q: question\nA: option\nB: option\nC: option\nANSWER: letter",
            maxTokens = 160,
        ) ?: return@withContext null

        fun line(tag: String) = answer.lineSequence().map { it.trim() }
            .firstOrNull { it.startsWith("$tag:", ignoreCase = true) }?.substringAfter(":")?.trim()
            ?.takeIf { it.isNotEmpty() }

        val question = line("Q") ?: return@withContext null
        val options = listOf("A", "B", "C").map { line(it) ?: return@withContext null }
        val letter = line("ANSWER")?.uppercase()?.firstOrNull { it in 'A'..'C' } ?: return@withContext null
        // Options that say nearly the same thing make an unfair question.
        if (alike(options)) return@withContext null
        Quiz(question, options, letter - 'A')
    }

    private fun ask(system: String, prompt: String, maxTokens: Int): String? {
        // The engine holds one chat at a time.
        endChat()
        return try {
            engine?.createConversation(settings(system, maxTokens))?.use { clean(it.sendMessage(prompt).toString()) }
        } catch (e: Exception) {
            Trace.log("model call failed: ${e.message?.take(200)}")
            Log.w(TAG, "Model call failed", e)
            null
        }
    }

    companion object {
        internal fun alike(options: List<String>): Boolean {
            val sets = options.map { o -> o.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.toSet() }
            return sets.indices.any { i -> (0 until i).any { j -> sets[i].intersect(sets[j]).size * 2 > minOf(sets[i].size, sets[j].size) } }
        }

        private const val TAG = "ScrollGuard"
        private val samples = listOf(
            "3 stretches that fix back pain from sitting", "He slapped his friend with a fish, wait till the end",
            "This politician betrayed us all, share if you are angry", "My new Lamborghini at 22, what is your excuse",
            "How compound interest works, explained in 60 seconds", "Evening walk by the lake with my old friends",
            "Easy paneer recipe in 10 minutes", "Bhai ne to had kar di, comedy reel",
        )
    }
}
