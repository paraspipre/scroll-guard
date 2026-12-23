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
        engine = start(file, Backend.GPU()) ?: start(file, Backend.CPU())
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
    suspend fun classify(text: String, topics: List<String>): Verdict? = withContext(thread) {
        val interests = if (topics.isEmpty()) "" else " The user also counts these topics as USEFUL: ${topics.joinToString()}."
        val answer = ask(
            system = "You label social media posts. Reply with exactly one word from this list. " +
                "LEARNING: teaches a skill or explains something. " +
                "USEFUL: practical information, news, health, cooking or money tips. " +
                "JUNK: pranks, memes, gossip, clickbait, mindless entertainment. " +
                "RAGE: written to make people angry. " +
                "COMPARE: showing off wealth, bodies or lifestyle. " +
                "NEUTRAL: anything else.$interests",
            prompt = "Post: \"${text.take(500)}\"\nLabel:",
            maxTokens = 12,
        )?.uppercase() ?: return@withContext null
        listOf(Verdict.LEARNING, Verdict.USEFUL, Verdict.JUNK, Verdict.RAGE, Verdict.COMPARE, Verdict.NEUTRAL)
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
            Log.w(TAG, "Model call failed", e)
            null
        }
    }

    companion object {
        private const val TAG = "ScrollGuard"
        // Open Apache-2.0 model, so friends need no Hugging Face account. About 343 MB.
        const val URL = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm"
    }
}
