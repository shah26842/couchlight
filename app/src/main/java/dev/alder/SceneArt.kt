package dev.alder

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.roundToInt

/**
 * A title's art in the top right corner, whole and in its own shape, melting into a dark colour taken from the art
 * itself. The words sit on that colour instead of on the picture, so no art can get in their way.
 * Painted once per picture, so the GPU draws one layer instead of the art and its shades.
 */
internal object SceneArt {
    /**
     * One straight, slightly slanted fade, in shares of the screen, keeps the picture at the top and gives the words lower
     * down more of the colour. (A shape around the words showed as a bulge.) The bottom fades over a share of the picture's height.
     */
    private class Place(
        val width: Float, // of the picture
        val fadeFrom: Float, // where the slanted fade starts at the top: not left of the picture, whose edge would show
        val fadeWidth: Float,
        val slant: Float, // how far it moves right on the way down
        val bottomFade: Float,
        val topShade: Int, // under the clock
        val topShadeHeight: Float,
    )

    private val PAGE = Place(0.80f, 0.19f, 0.33f, 0.47f, 0.50f, 0x73000000, 0.14f)
    private val ROWS = Place(0.72f, 0.25f, 0.36f, 0.42f, 0.42f, 0xAA000000.toInt(), 0.155f)

    // A long fade that starts and ends very gently (6t⁵ - 15t⁴ + 10t³), so neither end shows as a line.
    private const val STEPS = 24
    private val STOPS = FloatArray(STEPS + 1) { it / STEPS.toFloat() }
    private val EASED = IntArray(STEPS + 1) { val t = STOPS[it]; (255 * t * t * t * (t * (6 * t - 15) + 10)).roundToInt() shl 24 }

    /** On a title's own page. */
    fun look(w: Int, h: Int) = Images.Look("scene") { paint(it, w, h, PAGE) }

    /** Behind the rows of Home, Shows and Movies, above their posters. */
    fun corner(w: Int, h: Int) = Images.Look("corner") { paint(it, w, h, ROWS) }

    private fun paint(src: Bitmap, w: Int, h: Int, place: Place): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(samplePixels(src, 32, 18)?.let(::sceneColor) ?: Screen.BASE)

        val box = RectF(w * (1 - place.width), 0f, w.toFloat(), w * place.width * 9 / 16)
        val layer = canvas.saveLayer(box, null)
        canvas.clipRect(box) // a poster standing in for missing art is cut to the same shape
        val scale = maxOf(box.width() / src.width, box.height() / src.height)
        val dw = src.width * scale / 2
        val dh = src.height * scale / 2
        canvas.drawBitmap(src, null, RectF(box.centerX() - dw, box.centerY() - dh, box.centerX() + dw, box.centerY() + dh), Paint(Paint.FILTER_BITMAP_FLAG))
        val paint = Paint(Paint.DITHER_FLAG)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        for (fade in listOf(
            slanted(w, h, place),
            LinearGradient(0f, box.bottom, 0f, box.bottom - box.height() * place.bottomFade, EASED, STOPS, Shader.TileMode.CLAMP),
        )) {
            paint.shader = fade
            canvas.drawRect(box, paint)
        }
        canvas.restoreToCount(layer)

        paint.xfermode = null
        paint.shader = LinearGradient(0f, 0f, 0f, h * place.topShadeHeight, place.topShade, 0, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h * place.topShadeHeight, paint)
        src.recycle()
        return out.toGpu()
    }

    private fun slanted(w: Int, h: Int, place: Place): LinearGradient {
        val dx = 1f / w
        val dy = -place.slant / h
        val reach = place.fadeWidth / (dx * dx + dy * dy)
        val from = w * place.fadeFrom
        return LinearGradient(from, 0f, from + dx * reach, dy * reach, EASED, STOPS, Shader.TileMode.CLAMP)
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
