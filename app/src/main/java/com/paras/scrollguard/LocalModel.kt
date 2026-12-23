package com.paras.scrollguard

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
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

    suspend fun load(file: File) = withContext(thread) {
        if (engine != null || !file.exists()) return@withContext
        // Some phones start the model on the graphics chip but get nonsense from it. Keep it only if it can label an easy post.
        for (backend in listOf(Backend.GPU(), Backend.CPU())) {
            engine = start(file, backend) ?: continue
            val works = label("Learn Python lists in this free coding lesson", emptyList(), trace = true) != null
            Trace.log("model on ${backend.name} works=$works")
            if (works) break
            runCatching { engine?.close() }
            engine = null
        }
        if (Trace.on && engine != null) samples.forEach { label(it, emptyList(), trace = true) }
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
        runCatching { engine?.close() }
        engine = null
    }

    /** Returns null when the model is missing, still loading, or gave no usable answer. */
    suspend fun classify(text: String, topics: List<String>): Verdict? = withContext(thread) { label(text, topics) }

    /** With [trace], logs the raw answer. Used only for the fixed examples, never for real posts. */
    private fun label(text: String, topics: List<String>, trace: Boolean = false): Verdict? {
        val began = System.currentTimeMillis()
        val interests = if (topics.isEmpty()) "" else " The user also counts these topics as USEFUL: ${topics.joinToString()}."
        val raw = ask(
            system = "You label social media posts. Reply with exactly one word from this list. " +
                "LEARNING: teaches a skill or explains something. " +
                "USEFUL: practical information, news, health, cooking or money tips. " +
                "JUNK: pranks, memes, gossip, clickbait, mindless entertainment. " +
                "RAGE: written to make people angry. " +
                "COMPARE: showing off wealth, bodies or lifestyle. " +
                "NEUTRAL: anything else.$interests",
            prompt = "Post: \"${text.take(500)}\"\nLabel: /no_think",
            maxTokens = 12,
        )
        if (trace) Trace.log("sample [${text.take(30)}] raw=[${raw?.take(60)?.replace("\n", " ")}] ms=${System.currentTimeMillis() - began}")
        val answer = raw?.uppercase() ?: return null
        return listOf(Verdict.LEARNING, Verdict.USEFUL, Verdict.JUNK, Verdict.RAGE, Verdict.COMPARE, Verdict.NEUTRAL)
            .filter { answer.contains(it.name) }
            .minByOrNull { answer.indexOf(it.name) }
    }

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
        Quiz(question, options, letter - 'A')
    }

    private fun ask(system: String, prompt: String, maxTokens: Int): String? {
        val current = engine ?: return null
        return try {
            current.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(system),
                    samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0),
                    maxOutputToken = maxTokens,
                    thinkingConfig = ThinkingConfig(enableThinking = false),
                    extraContext = mapOf("enable_thinking" to false),
                )
            ).use { it.sendMessage(prompt).toString() }
                .replace(Regex("<think>.*?(</think>|$)", RegexOption.DOT_MATCHES_ALL), "")
                .trim()
        } catch (e: Exception) {
            Trace.log("model call failed: ${e.message?.take(300)}")
            Log.w(TAG, "Model call failed", e)
            null
        }
    }

    companion object {
        private const val TAG = "ScrollGuard"
        private val samples = listOf(
            "3 stretches that fix back pain from sitting", "He slapped his friend with a fish, wait till the end",
            "This politician betrayed us all, share if you are angry", "My new Lamborghini at 22, what is your excuse",
            "How compound interest works, explained in 60 seconds", "Evening walk by the lake with my old friends",
            "Easy paneer recipe in 10 minutes", "Bhai ne to had kar di, comedy reel",
        )
        // Open Apache-2.0 model, so friends need no Hugging Face account. About 343 MB.
        const val URL = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm"
    }
}
