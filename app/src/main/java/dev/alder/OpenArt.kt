package dev.alder

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.sqrt

/** A title's picture for a large place, and how far along it someone's face is; null without one, or when that isn't known. */
internal data class Open(val url: String?, val face: Float? = null)

/**
 * How much of a poster is in a wide picture. [laid] is how closely the one follows the other where they are most alike,
 * with the poster laid over the picture in many places and sizes: 1 is the same picture. [colours] is the share of their
 * colours that they have in common.
 */
internal class Echo(val laid: Float, val colours: Float) {
    /** To the eye it's the same picture. Tried on the pictures of 30 titles, where it was right for nearly all. */
    val same get() = laid >= .77f || colours >= .8f || laid >= .64f && laid + colours >= 1.27f

    /** It clearly shows something else. */
    val other get() = laid < .7f && colours < .72f && laid + colours < 1.15f
}

/**
 * The wide picture to show beside [poster]: [art], unless that has the same on it as the poster and one of [stills], the
 * best first, shows something else. Null when that can't be told now. [small] is a small copy of a picture, so wide and so high.
 */
internal fun besidePoster(art: String, poster: String, stills: List<String>, small: (String, Int, Int) -> IntArray?): String? {
    val cover = small(poster, POSTER_W, POSTER_H) ?: return null
    if (!echo(cover, small(art, WIDE_W, WIDE_H) ?: return null).same) return art
    return stills.firstOrNull { url -> small(url, WIDE_W, WIDE_H)?.let { echo(cover, it).other } == true } ?: art
}

internal const val POSTER_W = 24
internal const val POSTER_H = 36
internal const val WIDE_W = 48
internal const val WIDE_H = 27
private const val ABOVE = POSTER_H * 3 / 4 // the title is mostly below that

internal fun echo(poster: IntArray, wide: IntArray): Echo = Echo(laid(colours(poster), colours(wide)), shared(poster, wide))

private fun colours(pixels: IntArray) = FloatArray(pixels.size * 3) { (pixels[it / 3] shr (16 - it % 3 * 8) and 255).toFloat() }

private fun laid(a: FloatArray, b: FloatArray): Float {
    var best = 0f
    var scale = .45f
    while (scale <= 2.3f) {
        val w = POSTER_W * scale; val h = ABOVE * scale
        for (top in -(h * .5f).toInt()..WIDE_H - (h * .5f).toInt() step 2) for (left in -(w * .35f).toInt()..WIDE_W - (w * .65f).toInt() step 2)
            best = maxOf(best, laid(a, b, scale, left, top))
        scale *= 1.18f
    }
    return best
}

/** How the colours of [a], [scale] times as large and at [left] and [top], follow those of [b] below them. */
private fun laid(a: FloatArray, b: FloatArray, scale: Float, left: Int, top: Int): Float {
    val sumA = FloatArray(3); val sumB = FloatArray(3)
    var aa = 0f; var bb = 0f; var ab = 0f; var n = 0
    for (y in maxOf(0, top) until WIDE_H) {
        val row = ((y - top) / scale).toInt()
        if (row >= ABOVE) break
        for (x in maxOf(0, left) until WIDE_W) {
            val column = ((x - left) / scale).toInt()
            if (column >= POSTER_W) break
            val p = (row * POSTER_W + column) * 3; val q = (y * WIDE_W + x) * 3
            for (c in 0..2) { val i = a[p + c]; val j = b[q + c]; sumA[c] += i; sumB[c] += j; aa += i * i; bb += j * j; ab += i * j }
            n++
        }
    }
    // Enough of the poster, or of the picture, has to be in it.
    if (n < 200 || n < POSTER_W * ABOVE * scale * scale * .6f && n < WIDE_W * WIDE_H * .4f) return 0f
    for (c in 0..2) { aa -= sumA[c] * sumA[c] / n; bb -= sumB[c] * sumB[c] / n; ab -= sumA[c] * sumB[c] / n }
    return if (aa <= n || bb <= n) 0f else ab / sqrt(aa * bb)
}

/** What the two have in common of their colours: each one counts a little for those next to it too. */
private fun shared(poster: IntArray, wide: IntArray): Float {
    fun parts(pixels: IntArray, count: Int): FloatArray {
        val parts = FloatArray(512)
        for (i in 0 until count) {
            val r = pixels[i] shr 21 and 7; val g = pixels[i] shr 13 and 7; val b = pixels[i] shr 5 and 7
            for (x in maxOf(0, r - 1)..minOf(7, r + 1)) for (y in maxOf(0, g - 1)..minOf(7, g + 1)) for (z in maxOf(0, b - 1)..minOf(7, b + 1))
                parts[x * 64 + y * 8 + z] += 1f / (1 + 2 * (abs(x - r) + abs(y - g) + abs(z - b)))
        }
        val all = parts.sum()
        return FloatArray(512) { parts[it] / all }
    }
    val a = parts(poster, POSTER_W * ABOVE); val b = parts(wide, wide.size)
    return a.indices.sumOf { minOf(a[it], b[it]).toDouble() }.toFloat()
}

/** The wide pictures of titles whose posters stand beside them ([besidePoster]). Found once and kept on this TV. */
internal object OpenArt {
    private const val KEPT = 1_500
    private val pool = Images.newestFirst(2)
    private val main = Handler(Looper.getMainLooper())
    private val found = ConcurrentHashMap<String, Open>()

    fun known(id: String): Open? = found[id]

    /** [done] runs on the main thread, and only once [known] has an answer; [wanted] is asked, off it, right before the work. */
    fun find(c: Context, id: String, type: String, art: String?, poster: String?, wanted: () -> Boolean = { true }, done: (Open) -> Unit) {
        found[id]?.let { return done(it) }
        if (art == null || poster == null || !id.startsWith("tt")) return done(Open(art).also { if (art != null) found[id] = it })
        val app = c.applicationContext
        pool.execute {
            val open = found[id] ?: kept(app, id, art, poster) ?: if (!wanted()) return@execute else runCatching { look(app, id, type, art, poster) }.getOrNull()
                ?: Open(art) // no network: asked again the next time the app starts
            found[id] = open
            main.post { done(open) }
        }
    }

    // Kept with the pictures it was found for: with others it's looked for again, and when it turned out to be soft.
    private fun kept(app: Context, id: String, art: String, poster: String): Open? =
        prefs(app).getString(id, null)?.split("\n")?.takeIf { it.size == 4 && it[0] == art && it[1] == poster && (it[2] == art || !ClearArt.soft(it[2])) }?.let { Open(it[2], it[3].toFloatOrNull()) }

    private fun look(app: Context, id: String, type: String, art: String, poster: String): Open? {
        val url = besidePoster(art, poster, Stills(id, type), ::small) ?: return null
        val open = Open(url, if (url == art) null else Slices.faceIn(url))
        prefs(app).run {
            if (all.size >= KEPT) edit().clear().apply()
            edit().putString(id, listOf(art, poster, url, open.face ?: "").joinToString("\n")).apply()
        }
        return open
    }

    /** Only asked for when one is needed. */
    private class Stills(val id: String, val type: String) : AbstractList<String>() {
        private val all by lazy { Tmdb.extras(id, type)?.run { stills + more }.orEmpty().filterNot(ClearArt::soft) }
        override val size get() = all.size
        override fun get(index: Int) = all[index]
    }

    /** [id] has another wide picture now. */
    fun forget(c: Context, id: String) { found.remove(id); prefs(c).edit().remove(id).apply() }

    fun forget(c: Context) { found.clear(); prefs(c).edit().clear().apply() }

    private fun prefs(c: Context) = c.getSharedPreferences("open_art", Context.MODE_PRIVATE)

    private fun small(url: String, w: Int, h: Int): IntArray? = runCatching {
        val bytes = Http.bytes(smallImageUrl(url), strict = true)
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        // Made smaller while it's read, which takes the mean of the pixels; the rest of the way leaves some out.
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = 1
            while (size.outWidth / (inSampleSize * 2) >= w) inSampleSize *= 2
        }) ?: return null
        samplePixels(bitmap, w, h).also { bitmap.recycle() }
    }.getOrNull()
}
