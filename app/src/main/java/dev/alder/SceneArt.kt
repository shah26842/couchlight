package dev.alder

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.widget.ImageView
import kotlin.math.roundToInt

/**
 * The pictures behind a title's page, and behind the rows of Home: the art goes over into a dark colour taken from the art
 * itself wherever words stand on it, so no art can get in their way.
 * Painted once per picture, so the GPU draws one layer instead of the art and its shades.
 */
internal object SceneArt {
    const val SHINE_THROUGH = 0.2f // how much of the art still shows behind the line of facts, and at most below it

    // A long fade that starts and ends very gently (6t⁵ - 15t⁴ + 10t³), so neither end shows as a line.
    private const val STEPS = 24
    private val STOPS = FloatArray(STEPS + 1) { it / STEPS.toFloat() }
    private val EASED = IntArray(STEPS + 1) { val t = STOPS[it]; (255 * t * t * t * (t * (6 * t - 15) + 10)).roundToInt() shl 24 }

    private val colors = java.util.WeakHashMap<Bitmap, Int>()

    /** The colour that [view]'s picture melts into, or null when it isn't one of these. */
    fun colorOf(view: ImageView): Int? = (view.drawable as? BitmapDrawable)?.bitmap?.let(::colorOf)

    fun colorOf(bitmap: Bitmap): Int? = synchronized(colors) { colors[bitmap] }

    /** Of any picture; off the main thread. */
    fun findColor(src: Bitmap): Int = samplePixels(src, 32, 18)?.let(::sceneColor) ?: Screen.BASE

    private fun Bitmap.melting(color: Int) = toGpu().also { synchronized(colors) { colors[it] = color } }

    /** The art over the whole screen, darker behind the clock and below the title's logo. [LivingScene] has the same shade. */
    fun front(w: Int, h: Int) = Images.Look("front") { src -> whole(src, w, h) { color -> listOf(shade(h, color)) } }

    /** A picture as it is, whose colour is known ([colorOf]): Home puts its own shades over it. */
    val plain = Images.Look("plain") { src ->
        src.melting(findColor(src))
    }

    /**
     * The part of a picture around [cut]'s point that fills [w] by [h], as large as it can be; its last [foot] pixels turn
     * dark, for a few words.
     */
    fun slice(cut: Cut, w: Int, h: Int, foot: Int) = Images.Look("slice ${(cut.x * 1000).roundToInt()} ${(cut.y * 1000).roundToInt()} $w $h $foot") { src ->
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val scale = maxOf(h / src.height.toFloat(), w / src.width.toFloat())
        val wide = src.width * scale
        val high = src.height * scale
        val left = (cut.x * wide - w / 2f).coerceIn(0f, (wide - w).coerceAtLeast(0f))
        val top = (cut.y * high - h / 2f).coerceIn(0f, (high - h).coerceAtLeast(0f))
        canvas.drawBitmap(src, null, RectF(-left, -top, wide - left, high - top), Paint(Paint.FILTER_BITMAP_FLAG))
        val color = samplePixels(src, 24, 24)?.let(::sceneColor) ?: Screen.BASE
        if (foot > 0) canvas.drawRect(0f, (h - foot).toFloat(), w.toFloat(), h.toFloat(), Paint(Paint.DITHER_FLAG).apply {
            shader = LinearGradient(0f, h - foot * .18f, 0f, (h - foot).toFloat(), color, color and 0xFFFFFF, Shader.TileMode.CLAMP)
        })
        src.recycle()
        out.melting(color)
    }

    /** The middle of a poster, out of focus, in the shape of a [slice]: that is there sooner than the right cut. */
    fun veil(w: Int, h: Int, foot: Int) = Images.Look("veil $w $h $foot") { src ->
        slice(Cut("", .5f), w / 4, h / 4, foot / 4).paint(Images.frost(src, 60).also { if (it !== src) src.recycle() })
    }

    const val SOFT_W = 480 // px: enough for a picture out of focus

    /** Behind the story and the cast: out of focus and dark all over, most on the left, where the story is, and behind the faces. */
    val story = Images.Look("story") { src ->
        val w = SOFT_W
        val h = w * 9 / 16
        whole(Images.frost(src, 96).also { if (it !== src) src.recycle() }, w, h) { color ->
            fun ink(alpha: Float) = ((alpha * 255).roundToInt() shl 24) or (color and 0xFFFFFF)
            listOf(
                LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(ink(.84f), ink(.74f), ink(.62f)), floatArrayOf(0f, .56f, 1f), Shader.TileMode.CLAMP),
                LinearGradient(0f, h.toFloat(), 0f, h * .54f, ink(.8f), ink(0f), Shader.TileMode.CLAMP),
            )
        }
    }

    const val HAZE_W = 240 // px
    const val HAZE_INK = 0x940B0A09.toInt()

    /** Behind a wall of pictures: a title's own, so far out of focus that only its colours are left, and dark. */
    val haze = Images.Look("haze") { src ->
        whole(Images.frost(src, 48).also { if (it !== src) src.recycle() }, HAZE_W, HAZE_W * 9 / 16) { listOf(LinearGradient(0f, 0f, 1f, 0f, HAZE_INK, HAZE_INK, Shader.TileMode.CLAMP)) }
    }

    /** From the top of the screen to the bottom. */
    fun shade(h: Int, color: Int): LinearGradient {
        val stops = floatArrayOf(0f, .06f, .12f, .19f, .24f, .36f, .48f, .60f, .68f, 1f)
        val dark = floatArrayOf(.80f, .70f, .42f, .11f, 0f, .16f, .44f, .70f, 1 - SHINE_THROUGH, .96f)
        return LinearGradient(0f, 0f, 0f, h.toFloat(), IntArray(dark.size) { ((dark[it] * 255).roundToInt() shl 24) or (color and 0xFFFFFF) }, stops, Shader.TileMode.CLAMP)
    }

    private fun whole(src: Bitmap, w: Int, h: Int, shades: (Int) -> List<Shader>): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val color = samplePixels(src, 32, 18)?.let(::sceneColor) ?: Screen.BASE
        val scale = maxOf(w / src.width.toFloat(), h / src.height.toFloat())
        val dw = src.width * scale / 2
        val dh = src.height * scale / 2
        canvas.drawBitmap(src, null, RectF(w / 2f - dw, h / 2f - dh, w / 2f + dw, h / 2f + dh), Paint(Paint.FILTER_BITMAP_FLAG))
        val paint = Paint(Paint.DITHER_FLAG)
        for (shade in shades(color)) { paint.shader = shade; canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint) }
        src.recycle()
        return out.melting(color)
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

    private fun slanted(w: Int, h: Int): LinearGradient {
        val dx = 1f / w
        val dy = -CORNER_SLANT / h
        val reach = CORNER_FADE_W / (dx * dx + dy * dy)
        val from = w * CORNER_FADE_FROM
        return LinearGradient(from, 0f, from + dx * reach, dy * reach, EASED, STOPS, Shader.TileMode.CLAMP)
    }

    /** The art in the top right corner, in its own shape, above the posters; the words and the cards sit on its dark colour. */
    fun corner(w: Int, h: Int) = Images.Look("corner") { src ->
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
        paint.shader = slanted(w, h)
        canvas.drawRect(box, paint)
        // Only where it fades, from a whole pixel on: over all of the picture its first row came out as a thin bright line.
        val from = (box.bottom - box.height() * CORNER_BOTTOM_FADE).roundToInt().toFloat()
        paint.shader = LinearGradient(0f, box.bottom, 0f, from, EASED, STOPS, Shader.TileMode.CLAMP)
        canvas.drawRect(box.left, from, box.right, box.bottom, paint)
        canvas.restoreToCount(layer)

        paint.xfermode = null
        paint.shader = LinearGradient(0f, 0f, 0f, h * BAR_SHADE_H, BAR_SHADE, 0, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h * BAR_SHADE_H, paint)
        src.recycle()
        out.melting(color)
    }
}

/**
 * The dark colour that goes with a picture: the hue its colourful parts share most, always at the same low lightness,
 * so white text reads on it whatever the picture. A picture with little colour gives a nearly grey one.
 * [most] is the saturation that a colourful picture gets, and [browns] how much its oranges and browns count: skin, wood
 * and lamps are in most pictures.
 */
internal fun sceneColor(pixels: IntArray, most: Float = 0.45f, lightness: Float = 0.12f, browns: Float = 1f): Int {
    val weights = FloatArray(HUES)
    val sums = Array(HUES) { FloatArray(3) }
    var colourfulness = 0f
    for (p in pixels) {
        val rgb = floatArrayOf((p ushr 16 and 255) / 255f, (p ushr 8 and 255) / 255f, (p and 255) / 255f)
        val chroma = rgb.max() - rgb.min()
        colourfulness += chroma
        val exact = hueOf(rgb)
        val hue = (exact * HUES).toInt() % HUES
        val weight = chroma * chroma * if (exact in BROWNS) browns else 1f
        weights[hue] += weight
        for (i in 0..2) sums[hue][i] += rgb[i] * weight
    }
    fun around(hue: Int) = listOf((hue + HUES - 1) % HUES, hue, (hue + 1) % HUES)
    val best = (0 until HUES).maxByOrNull { hue -> around(hue).sumOf { weights[it].toDouble() } } ?: 0
    val hue = hueOf(FloatArray(3) { i -> around(best).map { sums[it][i] }.sum() })
    val saturation = most * minOf(1f, colourfulness / maxOf(1, pixels.size) / 0.08f)
    return hsl(hue, saturation, lightness)
}

/**
 * The colour of a title's name that stands in for its logo: that of the logo's most colourful part, made light enough to
 * read on a dark page. Null for a logo that is white or grey.
 */
internal fun logoColor(pixels: IntArray): Int? {
    fun part(c: Int, shift: Int) = (c ushr shift and 255) / 255f
    fun most(c: Int) = maxOf(part(c, 16), part(c, 8), part(c, 0))
    fun least(c: Int) = minOf(part(c, 16), part(c, 8), part(c, 0))
    val seen = pixels.filter { it ushr 24 > 127 }
    val vivid = seen.filter { most(it) - least(it) > .25f }
    if (vivid.isEmpty() || vivid.size < seen.size * .08f) return null
    val hue = sceneColor(vivid.toIntArray(), most = 1f, lightness = .5f).let { hueOf(floatArrayOf(part(it, 16), part(it, 8), part(it, 0))) }
    val saturation = vivid.map { (most(it) - least(it)) / (1 - kotlin.math.abs(most(it) + least(it) - 1)).coerceAtLeast(.01f) }.average().toFloat().coerceIn(.45f, .85f)
    // Yellow is light long before blue is.
    return generateSequence(.5f) { it + .02f }.map { hsl(hue, saturation, it) }.first { luminance(it) >= .22f }
}

/** The colour that an app is known by: that of its icon's most colourful part, as it is there. Null for a white, grey or black icon. */
internal fun iconColor(pixels: IntArray): Int? {
    fun rgb(c: Int) = floatArrayOf((c ushr 16 and 255) / 255f, (c ushr 8 and 255) / 255f, (c and 255) / 255f)
    val seen = pixels.filter { it ushr 24 > 127 }
    val vivid = seen.filter { rgb(it).run { max() - min() } > .25f }
    if (vivid.isEmpty() || vivid.size < seen.size * .08f) return null
    val hue = hueOf(rgb(sceneColor(vivid.toIntArray(), most = 1f, lightness = .5f)))
    val same = vivid.map(::rgb).filter { kotlin.math.abs(hueOf(it) - hue).let { d -> minOf(d, 1 - d) } < 1f / HUES }.ifEmpty { return null }
    fun part(i: Int) = (same.sumOf { it[i].toDouble() } / same.size * 255).roundToInt()
    val color = (0xFF shl 24) or (part(0) shl 16) or (part(1) shl 8) or part(2)
    return if (luminance(color) < .06f) lighter(color, .36f) else color // a very dark one would be lost on a dark page
}

/** The colour of a picture that a button fills up with: dark enough to be seen on a white one, and light enough for the black words on it. */
internal fun fillColor(pixels: IntArray): Int {
    val own = sceneColor(pixels, most = .6f, lightness = .5f, browns = .07f)
    return generateSequence(.3f) { it + .01f }.map { lighter(own, it) }.first { luminance(it) >= .3f }
}

/** What reads best on [color]: light words, or dark ones on a light colour. */
internal fun wordsOn(color: Int) = if (luminance(color) < .3f) SearchLook.LIGHT else SearchLook.INK

/** How light a colour looks, 0 to 1. */
internal fun luminance(color: Int): Float {
    fun part(shift: Int) = ((color ushr shift and 255) / 255.0).let { if (it <= .04045) it / 12.92 else Math.pow((it + .055) / 1.055, 2.4) }
    return (.2126 * part(16) + .7152 * part(8) + .0722 * part(0)).toFloat()
}

private const val HUES = 12
private val BROWNS = 10 / 360f..58 / 360f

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

/** The dark colour of a picture as a button on it: the same hue, up to a certain [lightness]. */
internal fun lighter(color: Int, lightness: Float): Int {
    val rgb = floatArrayOf((color ushr 16 and 255) / 255f, (color ushr 8 and 255) / 255f, (color and 255) / 255f)
    val saturation = (rgb.max() - rgb.min()) / (rgb.max() + rgb.min()).coerceAtLeast(.01f)
    return hsl(hueOf(rgb), saturation * 1.2f, lightness)
}

internal fun hsl(hue: Float, saturation: Float, lightness: Float): Int {
    val chroma = (1 - kotlin.math.abs(2 * lightness - 1)) * saturation
    fun channel(n: Int): Int {
        val k = (n + hue * 12) % 12
        return ((lightness - chroma / 2 * maxOf(-1f, minOf(k - 3, 9 - k, 1f))) * 255).toInt()
    }
    return (0xFF shl 24) or (channel(0) shl 16) or (channel(8) shl 8) or channel(4)
}
