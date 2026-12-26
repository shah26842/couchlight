package dev.alder

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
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
 * the bottom and around the words. They sit on that colour, with only a hint of the picture in it, so no art can get in their way.
 * Painted once per picture, so the GPU draws one layer instead of the art and its shades.
 */
internal object SceneArt {
    const val SHINE_THROUGH = 0.22f // how much of the art still shows where the colour is at its fullest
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

    private const val SPOT_BLUR = 0.7f // of the clock's height
    private const val SPOT_ALPHA = 0xC0

    /** A little of the page's [color], very soft, just around the [clock], so its digits also read on a bright picture. */
    private fun clockSpot(canvas: Canvas, clock: RectF, color: Int) {
        val spot = RectF(clock).apply { inset(-clock.height() * 0.35f, -clock.height() * 0.1f) }
        val round = spot.height() / 2
        canvas.drawRoundRect(spot, round, round, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            alpha = SPOT_ALPHA
            maskFilter = BlurMaskFilter(clock.height() * SPOT_BLUR, BlurMaskFilter.Blur.NORMAL)
        })
    }

    fun look(w: Int, h: Int, clock: RectF) = Images.Look("scene") { src ->
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val color = samplePixels(src, 32, 18)?.let(::sceneColor) ?: Screen.BASE
        canvas.drawColor(color)

        val all = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val scale = maxOf(w / src.width.toFloat(), h / src.height.toFloat())
        val dw = src.width * scale / 2
        val dh = src.height * scale / 2
        val place = RectF(w / 2f - dw, h / 2f - dh, w / 2f + dw, h / 2f + dh)
        val picture = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(src, null, place, picture.apply { alpha = (255 * SHINE_THROUGH).roundToInt() })
        val layer = canvas.saveLayer(all, null)
        canvas.drawBitmap(src, null, place, picture.apply { alpha = 255 })
        val paint = Paint(Paint.DITHER_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, h * 0.14f, CLOCK_SHADE, 0, Shader.TileMode.CLAMP)
        canvas.drawRect(all, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        val fades = listOf(
            LinearGradient(0f, all.bottom, 0f, h * (1 - BOTTOM_FADE), EASED, STOPS, Shader.TileMode.CLAMP),
            oval(w, h, WORDS_Y, WORDS_W, WORDS_H, WORDS_CLEAR),
        )
        for (fade in fades) {
            paint.shader = fade
            canvas.drawRect(all, paint)
        }
        canvas.restoreToCount(layer)
        clockSpot(canvas, clock, color)
        src.recycle()
        out.toGpu()
    }

    // Behind the rows of Home, Shows and Movies. One straight, slightly slanted fade, in shares of the screen, keeps the
    // picture at the top and gives the words lower down more of the colour. A shape around the words showed as a bulge.
    // The bottom fades over a share of the picture's own height.
    private const val CORNER_W = 0.72f // of the screen
    private const val CORNER_FADE_FROM = 0.25f // where it starts at the top of the screen
    private const val CORNER_FADE_W = 0.36f
    private const val CORNER_SLANT = 0.42f // how far it moves right on the way down
    private const val CORNER_BOTTOM_FADE = 0.42f
    private const val BAR_SHADE = 0xAA000000.toInt()
    private const val BAR_SHADE_H = 0.155f

    /** Clears the art around the words: an oval from the left edge, empty inside [clear] of it. */
    private fun oval(w: Int, h: Int, y: Float, width: Float, height: Float, clear: Float) =
        RadialGradient(0f, 0f, 1f, EASED, FloatArray(STEPS + 1) { clear + (1 - clear) * STOPS[it] }, Shader.TileMode.CLAMP)
            .apply { setLocalMatrix(Matrix().apply { setScale(w * width, h * height); postTranslate(0f, h * y) }) }

    private fun slanted(w: Int, h: Int): LinearGradient {
        val dx = 1f / w
        val dy = -CORNER_SLANT / h
        val reach = CORNER_FADE_W / (dx * dx + dy * dy)
        val from = w * CORNER_FADE_FROM
        return LinearGradient(from, 0f, from + dx * reach, dy * reach, EASED, STOPS, Shader.TileMode.CLAMP)
    }

    /** The art in the top right corner, in its own shape, above the posters; the words and the cards sit on its dark colour. */
    fun corner(w: Int, h: Int, clock: RectF) = Images.Look("corner") { src ->
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val color = samplePixels(src, 32, 18)?.let(::sceneColor) ?: Screen.BASE
        canvas.drawColor(color)

        val box = RectF(w * (1 - CORNER_W), 0f, w.toFloat(), w * CORNER_W * 9 / 16)
        val layer = canvas.saveLayer(box, null)
        canvas.clipRect(box) // a poster standing in for missing art is cut to the same shape
        val scale = maxOf(box.width() / src.width, box.height() / src.height)
        val dw = src.width * scale / 2
        val dh = src.height * scale / 2
        canvas.drawBitmap(src, null, RectF(box.centerX() - dw, box.centerY() - dh, box.centerX() + dw, box.centerY() + dh), Paint(Paint.FILTER_BITMAP_FLAG))
        val paint = Paint(Paint.DITHER_FLAG)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        val fades = listOf(
            slanted(w, h),
            LinearGradient(0f, box.bottom, 0f, box.bottom - box.height() * CORNER_BOTTOM_FADE, EASED, STOPS, Shader.TileMode.CLAMP),
        )
        for (fade in fades) {
            paint.shader = fade
            canvas.drawRect(box, paint)
        }
        canvas.restoreToCount(layer)

        paint.xfermode = null
        paint.shader = LinearGradient(0f, 0f, 0f, h * BAR_SHADE_H, BAR_SHADE, 0, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h * BAR_SHADE_H, paint)
        clockSpot(canvas, clock, color)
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
