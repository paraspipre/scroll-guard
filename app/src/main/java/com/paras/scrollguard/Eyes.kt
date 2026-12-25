package com.paras.scrollguard

import android.content.Context
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream

/** Reads pictures with Gemma, the same model that talks. So text in Hindi and other scripts is read as well. */
object Eyes {
    /** What stands on a picture, and what can be seen in it. */
    class Seen(val text: String, val things: List<String>)

    private fun jpeg(picture: Bitmap) = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()

    /** All printed text, line by line. Empty if there is none, and null if the model can't run now. */
    suspend fun text(context: Context, picture: Bitmap): String? = Talker.shared(context).look(jpeg(picture), Config.copySystem, 1000)?.let(::unlessNone)

    /** Short notes for the photo search. Null if the model can't run now. */
    suspend fun notes(context: Context, picture: Bitmap): Seen? = Talker.shared(context).look(jpeg(picture), Config.lookSystem, 220)?.let(::parse)

    private fun unlessNone(text: String) = text.trim().removePrefix("```").removeSuffix("```").trim().let { if (Regex("(?i)\\W*none\\W*").matches(it)) "" else it }

    fun parse(answer: String): Seen {
        val parts = answer.split(Regex("(?i)\\**text:\\**"), limit = 2)
        val things = parts[0].replace(Regex("(?i)\\**things:\\**"), " ").lowercase().split(Regex("[^\\p{L}\\p{M}]+")).filter { it.length in 3..24 }.distinct().take(16)
        return Seen(unlessNone(parts.getOrElse(1) { "" }), things)
    }
}
