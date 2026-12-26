package dev.alder

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader

/**
 * A title page's backdrop: the art smaller, whole, in the top right corner, melting into a dark colour taken from the
 * art itself. The words and buttons sit on that colour instead of on the picture, so no art can get in their way.
 * Painted once per picture, so the GPU draws one layer instead of the art and its shades.
 */
internal object CornerArt {
    private const val SHARE = 0.70f // of the screen's width and height
    private const val LEFT_FADE = 0.34f // of the art's width
    private const val BOTTOM_FADE = 0.42f // of the art's height
    private const val CLOCK_SHADE = 0x73000000

    // Where the words are, as an oval in shares of the screen: no art inside [WORDS_CLEAR] of it, all of it at its edge.
    private const val WORDS_Y = 0.62f
    private const val WORDS_W = 0.80f
    private const val WORDS_H = 0.60f
    private const val WORDS_CLEAR = 0.68f

    // A fade that starts and ends gently (3t² - 2t³), so neither edge shows as a line.
    private val STOPS = FloatArray(9) { it / 8f }
    private val EASED = IntArray(9) { val t = it / 8f; (255 * t * t * (3 - 2 * t)).toInt() shl 24 }

    fun look(w: Int, h: Int) = Images.Look("corner") { src ->
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(samplePixels(src, 32, 18)?.let(::sceneColor) ?: Screen.BASE)

        val art = RectF(w * (1 - SHARE), 0f, w.toFloat(), h * SHARE)
        val layer = canvas.saveLayer(art, null)
        val scale = maxOf(art.width() / src.width, art.height() / src.height)
        val dw = src.width * scale / 2
        val dh = src.height * scale / 2
        canvas.drawBitmap(src, null, RectF(art.centerX() - dw, art.centerY() - dh, art.centerX() + dw, art.centerY() + dh),
            Paint(Paint.FILTER_BITMAP_FLAG))
        val paint = Paint()
        paint.shader = LinearGradient(0f, 0f, 0f, h * 0.14f, CLOCK_SHADE, 0, Shader.TileMode.CLAMP)
        canvas.drawRect(art, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        val fades = listOf(
            LinearGradient(art.left, 0f, art.left + art.width() * LEFT_FADE, 0f, EASED, STOPS, Shader.TileMode.CLAMP),
            LinearGradient(0f, art.bottom, 0f, art.bottom - art.height() * BOTTOM_FADE, EASED, STOPS, Shader.TileMode.CLAMP),
            RadialGradient(0f, 0f, 1f, EASED, FloatArray(9) { WORDS_CLEAR + (1 - WORDS_CLEAR) * STOPS[it] }, Shader.TileMode.CLAMP)
                .apply { setLocalMatrix(Matrix().apply { setScale(w * WORDS_W, h * WORDS_H); postTranslate(0f, h * WORDS_Y) }) },
        )
        for (fade in fades) {
            paint.shader = fade
            canvas.drawRect(art, paint)
        }
        canvas.restoreToCount(layer)
        src.recycle()
        out.toGpu()
    }
}

/**
 * The dark colour that goes with a picture: the hue its colourful parts share most, always at the same low lightness,
 * so white text reads on it whatever the picture. A picture with little colour gives a nearly grey one.
 */
internal fun sceneColor(pixels: IntArray): Int {
    val weights = FloatArray(HUES)
    val sums = Array(HUES) { FloatArray(3) }
    var colourfulness = 0f
    for (p in pixels) {
        val rgb = floatArrayOf((p ushr 16 and 255) / 255f, (p ushr 8 and 255) / 255f, (p and 255) / 255f)
        val chroma = rgb.max() - rgb.min()
        colourfulness += chroma
        val hue = (hueOf(rgb) * HUES).toInt() % HUES
        weights[hue] += chroma * chroma
        for (i in 0..2) sums[hue][i] += rgb[i] * chroma * chroma
    }
    fun around(hue: Int) = listOf((hue + HUES - 1) % HUES, hue, (hue + 1) % HUES)
    val best = (0 until HUES).maxByOrNull { hue -> around(hue).sumOf { weights[it].toDouble() } } ?: 0
    val hue = hueOf(FloatArray(3) { i -> around(best).map { sums[it][i] }.sum() })
    val saturation = 0.45f * minOf(1f, colourfulness / maxOf(1, pixels.size) / 0.08f)
    return hsl(hue, saturation, 0.12f)
}

private const val HUES = 12

/** 0 until 1, red at 0; a grey counts as red. */
private fun hueOf(rgb: FloatArray): Float {
    val (r, g, b) = rgb
    val max = maxOf(r, g, b)
    val chroma = max - minOf(r, g, b)
    if (chroma <= 0f) return 0f
    val sixth = when (max) {
        r -> (g - b) / chroma
        g -> (b - r) / chroma + 2
        else -> (r - g) / chroma + 4
    }
    return ((sixth + 6) % 6) / 6
}

private fun hsl(hue: Float, saturation: Float, lightness: Float): Int {
    val chroma = (1 - kotlin.math.abs(2 * lightness - 1)) * saturation
    fun channel(n: Int): Int {
        val k = (n + hue * 12) % 12
        return ((lightness - chroma / 2 * maxOf(-1f, minOf(k - 3, 9 - k, 1f))) * 255).toInt()
    }
    return (0xFF shl 24) or (channel(0) shl 16) or (channel(8) shl 8) or channel(4)
}
