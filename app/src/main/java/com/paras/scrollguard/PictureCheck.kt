package com.paras.scrollguard

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import java.nio.FloatBuffer

/**
 * Tells whether a picture looks like adult content. It runs on this phone. Pictures stay in memory for a moment
 * and are never saved or sent. Model: Marqo/nsfw-image-detection-384, Apache-2.0.
 */
class PictureCheck(private val context: Context) {
    private val environment = OrtEnvironment.getEnvironment()
    private var session: OrtSession? = null

    private fun ready(): OrtSession = session ?: environment.createSession(
        context.assets.open("adult_pictures.onnx").use { it.readBytes() },
        OrtSession.SessionOptions().apply { setIntraOpNumThreads(2) }
    ).also { session = it }

    /** The highest score among [areas], from 0 (fine) to 1 (adult). */
    fun score(screen: Bitmap, areas: List<Rect>): Float {
        // Automatic tests cannot use real adult pictures. In testing, a plain magenta picture stands in for one.
        if (Trace.on && areas.any { screen.getPixel(it.centerX(), it.centerY()).let { c -> Color.red(c) > 200 && Color.green(c) < 90 && Color.blue(c) > 200 } }) return 1f
        return areas.maxOfOrNull { one(screen, it) } ?: 0f
    }

    private fun one(screen: Bitmap, area: Rect): Float {
        val small = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        Canvas(small).drawBitmap(screen, area, Rect(0, 0, SIZE, SIZE), Paint(Paint.FILTER_BITMAP_FLAG))
        val pixels = IntArray(SIZE * SIZE)
        small.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        small.recycle()
        val input = FloatBuffer.allocate(3 * SIZE * SIZE)
        for (shift in intArrayOf(16, 8, 0)) for (p in pixels) input.put(((p shr shift and 255) / 255f - 0.5f) / 0.5f)
        input.rewind()
        val session = ready()
        return OnnxTensor.createTensor(environment, input, longArrayOf(1, 3, SIZE.toLong(), SIZE.toLong())).use { tensor ->
            session.run(mapOf("x" to tensor)).use { (it[0].value as Array<*>).let { rows -> (rows[0] as FloatArray)[ADULT] } }
        }
    }

    fun close() {
        session?.close()
        session = null
    }

    companion object {
        private const val SIZE = 384
        private const val ADULT = 0

        /** Square pieces from top to bottom. A whole tall screen would squeeze the pictures too much. */
        fun pieces(area: Rect): List<Rect> {
            val side = minOf(area.width(), area.height())
            if (side < 100) return emptyList()
            val count = ((area.height() + side / 2) / side).coerceIn(1, 3)
            if (count == 1) return listOf(Rect(area.left, area.top, area.right, area.bottom))
            val step = (area.height() - side) / (count - 1)
            return (0 until count).map { Rect(area.left, area.top + it * step, area.left + side, area.top + it * step + side) }
        }
    }
}
