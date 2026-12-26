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
import kotlin.math.roundToInt

/**
 * A title page's backdrop: the art over the whole screen, melting into a dark colour taken from the art itself towards
 * the bottom and around the words. They sit on that colour instead of on the picture, so no art can get in their way.
 * Painted once per picture, so the GPU draws one layer instead of the art and its shades.
 */
internal object SceneArt {
    private const val BOTTOM_FADE = 0.62f // of the screen's height
    private const val CLOCK_SHADE = 0x73000000

    // Where the words are, as an oval from the left edge, in shares of the screen: no art inside [WORDS_CLEAR] of it.
    private const val WORDS_Y = 0.80f
    private const val WORDS_W = 1.02f
    private const val WORDS_H = 0.82f
    private const val WORDS_CLEAR = 0.50f

    // A long fade that starts and ends very gently (6t⁵ - 15t⁴ + 10t³), so neither end shows as a line.
    private const val STEPS = 24
    private val STOPS = FloatArray(STEPS + 1) { it / STEPS.toFloat() }
    private val EASED = IntArray(STEPS + 1) { val t = STOPS[it]; (255 * t * t * t * (t * (6 * t - 15) + 10)).roundToInt() shl 24 }

    fun look(w: Int, h: Int) = Images.Look("scene") { src ->
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(samplePixels(src, 32, 18)?.let(::sceneColor) ?: Screen.BASE)

        val all = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val layer = canvas.saveLayer(all, null)
        val scale = maxOf(w / src.width.toFloat(), h / src.height.toFloat())
        val dw = src.width * scale / 2
        val dh = src.height * scale / 2
        canvas.drawBitmap(src, null, RectF(w / 2f - dw, h / 2f - dh, w / 2f + dw, h / 2f + dh), Paint(Paint.FILTER_BITMAP_FLAG))
        val paint = Paint(Paint.DITHER_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, h * 0.14f, CLOCK_SHADE, 0, Shader.TileMode.CLAMP)
        canvas.drawRect(all, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        val fades = listOf(
            LinearGradient(0f, all.bottom, 0f, h * (1 - BOTTOM_FADE), EASED, STOPS, Shader.TileMode.CLAMP),
            RadialGradient(0f, 0f, 1f, EASED, FloatArray(STEPS + 1) { WORDS_CLEAR + (1 - WORDS_CLEAR) * STOPS[it] }, Shader.TileMode.CLAMP)
                .apply { setLocalMatrix(Matrix().apply { setScale(w * WORDS_W, h * WORDS_H); postTranslate(0f, h * WORDS_Y) }) },
        )
        for (fade in fades) {
            paint.shader = fade
            canvas.drawRect(all, paint)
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
