package com.paras.scrollguard

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Helps the phone's speech recognizer with names it can't know. */
object Ears {
    fun intent(context: Context) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        // Names of contacts are far more likely than words that only sound like them.
        if (Build.VERSION.SDK_INT >= 33) runCatching { putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(listOf(Config.assistantName, "WhatsApp") + People.names(context).take(300))) }
    }

    fun all(results: Bundle?): List<String> = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().map { it.trim() }.filter { it.isNotEmpty() }

    /** The recognizer offers several guesses. One that names a real contact beats the first one. */
    fun best(context: Context, guesses: List<String>): String {
        if (guesses.size > 1 && People.allowed(context)) guesses.firstOrNull { g ->
            val name = when (val r = Reach.parse(g)) { is Reach.Message -> r.name; is Reach.Call -> r.name; else -> null }
            name != null && People.find(context, name, sounds = false).isNotEmpty()
        }?.let { return it }
        return guesses.firstOrNull().orEmpty()
    }
}
