package dev.alder

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.media.FaceDetector
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import java.util.concurrent.ConcurrentHashMap

/**
 * What a title's tall, narrow picture is cut from: the picture at [url], around the point at [x] and [y], shares of its
 * width and height. [face] is how far along the title's wide picture someone's face is; null without one.
 */
internal data class Cut(val url: String, val x: Float, val y: Float = .5f, val face: Float? = null) {
    fun save() = "$x|$y|${face ?: ""}|$url"

    companion object {
        fun read(text: String): Cut? = text.split("|", limit = 4).takeIf { it.size == 4 }
            ?.let { (x, y, face, url) -> Cut(url.ifEmpty { return null }, x.toFloatOrNull() ?: return null, y.toFloatOrNull() ?: return null, face.toFloatOrNull()) }
    }
}

/**
 * A title's picture for any tall, narrow place, [w] by [h] pixels: a slice of a Home row, a year of a person. It finds
 * what to cut and where by itself ([Slices]) and fades in; until then the view's background shows. [foot] pixels at the
 * bottom go over into the picture's dark colour, for a few words on them; so do [lead] pixels at the left, for a menu.
 */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
internal class SliceView(private val screen: Screen, private val w: Int, private val h: Int, private val foot: Int = 0, private val lead: Int = 0) : ImageView(screen) {
    private var wanted: String? = null

    init { scaleType = ScaleType.FIT_XY }

    fun show(id: String, type: String, wide: String?, poster: String?) {
        if (id == wanted) return
        clear()
        wanted = id
        Slices.find(screen, id, type, wide, poster, wanted = { wanted == id }) { if (wanted == id) put(id, it, wide, poster) }
    }

    private fun put(id: String, cut: Cut, wide: String?, poster: String?) {
        val look = SceneArt.slice(cut, w, h, foot, lead)
        val size = size(cut, wide, w, h)
        val there = Images.cached(cut.url, size, look)
        animate().cancel()
        Images.load(cut.url, this, size, look = look, failed = {
            Slices.forget(screen, id)
            listOfNotNull(wide, poster).firstOrNull { it != cut.url }?.takeIf { cut.url != poster }?.let { put(id, Cut(it, .5f), wide, poster) }
        }) {
            alpha = if (there) 1f else 0f
            if (!there) animate().alpha(1f).setDuration(200).start()
        }
    }

    fun clear() { wanted = null; tag = null; setImageDrawable(null) }

    companion object {
        private fun size(cut: Cut, wide: String?, w: Int, h: Int) = if (cut.url == wide) maxOf(h * 16 / 9, w) else maxOf(h * 2 / 3, w)

        /** Finds and fetches the slice of [item] in this size, so that it's there as soon as a view asks for it. */
        fun ready(screen: Screen, item: MainActivity.Item, w: Int, h: Int, foot: Int, lead: Int) =
            Slices.find(screen, item.id, item.type, item.art, item.poster, wanted = { true }) { cut ->
                Images.prefetch(cut.url, size(cut, item.art, w, h), look = SceneArt.slice(cut, w, h, foot, lead))
            }
    }
}

/** A face in a picture: where the middle of its eyes is, [x] a share of the width and [y] of the height, the distance between the eyes as a share of the height, and how [sure] it is. */
internal class Seen(val x: Float, val y: Float, val eyes: Float, val sure: Float)

/** The better the more a face fills the cut without losing its sides, and high enough to be clear of the words at the foot. */
internal fun worth(face: Seen): Float {
    val wide = face.eyes * 2.3f / Slices.SHAPE // the face's width in cuts
    val fits = when { wide < .35f -> wide / .35f * .6f; wide <= 1.15f -> 1f; else -> (1.15f / wide).coerceAtLeast(.3f) }
    return face.sure.coerceAtMost(.56f) * fits * if (face.y in .06f.. .62f) 1f else .35f
}

/**
 * How far from its left edge a picture [whole] wide begins to show in an opening [open] wide: from the middle, or moved as
 * little as keeps the face at [face] clear of both sides.
 */
internal fun startOf(open: Float, whole: Float, face: Float?): Float {
    val room = (whole - open).coerceAtLeast(0f)
    val middle = room / 2
    if (face == null) return middle
    val clear = open * .16f
    return middle.coerceIn(minOf(face * whole - open + clear, face * whole - clear), maxOf(face * whole - open + clear, face * whole - clear)).coerceIn(0f, room)
}

/**
 * Finds the tall pictures of titles. There are none that narrow, so one is cut from a poster without words on it, where
 * someone's face is, or from the wide picture when there's no such poster. Found once and kept on this TV. [SliceView]
 * shows one anywhere; [find] says what it's cut from.
 */
internal object Slices {
    const val SHAPE = 102f / 540 // width over height
    private const val POSTERS = 8 // looked through for each title
    private const val KEPT = 1_500
    private val pool = Images.newestFirst(2)
    private val main = Handler(Looper.getMainLooper())
    private val found = ConcurrentHashMap<String, Cut>()

    fun known(id: String): Cut? = found[id]

    /** [done] runs on the main thread; [wanted] is asked, off it, right before the work: the remote may be far away by then. */
    fun find(c: Context, id: String, type: String, wide: String?, poster: String?, wanted: () -> Boolean, done: (Cut) -> Unit) {
        found[id]?.let { return done(it) }
        val app = c.applicationContext
        pool.execute {
            val kept = app.getSharedPreferences("slices", Context.MODE_PRIVATE)
            val cut = found[id] ?: kept.getString(id, null)?.let(Cut::read)?.also { found[id] = it }
                ?: if (!wanted()) return@execute else runCatching { cut(id, type, wide) }.getOrNull()?.also {
                    found[id] = it
                    if (kept.all.size >= KEPT) kept.edit().clear().apply()
                    kept.edit().putString(id, it.save()).apply()
                }
                ?: (wide ?: poster)?.let { Cut(it, .5f) } // no network, or a title that TMDB doesn't know: asked again next time
                ?: return@execute
            main.post { done(cut) }
        }
    }

    /** The picture of [id] couldn't be had after all: looked for again next time. */
    fun forget(c: Context, id: String) {
        found.remove(id)
        c.getSharedPreferences("slices", Context.MODE_PRIVATE).edit().remove(id).apply()
    }

    private fun cut(id: String, type: String, wide: String?): Cut? {
        val posters = (Tmdb.extras(id, type) ?: return null).posters
        val picture = wide?.let(::load)
        val seen = picture?.let(::faces)?.maxByOrNull(::worth)?.takeIf { worth(it) > ENOUGH }
        val face = seen?.x
        val tried = posters.take(POSTERS).mapNotNull { url ->
            val poster = load(small(url)) ?: return@mapNotNull null
            val best = faces(poster).filter { !framed(poster, it.x) }.maxByOrNull(::worth)
            if (best == null && framed(poster, .5f)) null else url to best
        }
        val (url, best) = tried.filter { it.second != null }.maxByOrNull { worth(it.second!!) } ?: (null to null)
        return when {
            best != null && worth(best) > ENOUGH -> Cut(url!!, best.x, best.y, face)
            tried.isNotEmpty() -> Cut(tried[0].first, .5f, face = face)
            picture != null -> Cut(wide, face ?: .5f, seen?.y ?: .5f, face)
            else -> null
        }
    }

    private const val ENOUGH = .3f

    private fun small(url: String) = url.replace("/original/", "/w342/")

    private fun load(url: String): Bitmap? {
        val bytes = Http.bytes(if ("/w342/" in url) url else Images.sized(url, 1280))
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = 1
            while (size.outHeight / (inSampleSize * 2) >= 480) inSampleSize *= 2
        })
    }

    private fun faces(src: Bitmap): List<Seen> {
        val h = 480
        val w = src.width * h / src.height / 2 * 2 // the finder only takes an even width
        val small = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
        Canvas(small).drawBitmap(src, Matrix().apply { setScale(w / src.width.toFloat(), h / src.height.toFloat()) }, Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
        val out = arrayOfNulls<FaceDetector.Face>(6)
        val count = FaceDetector(w, h, out.size).findFaces(small, out)
        small.recycle()
        return out.take(count).filterNotNull().map { f -> val at = PointF(); f.getMidPoint(at); Seen(at.x / w, at.y / h, f.eyesDistance() / h, f.confidence()) }
    }

    /** Whether the cut at [x] ends in a plain light band: a poster in a frame. A pale sky is never that even. */
    private fun framed(src: Bitmap, x: Float): Boolean {
        val pixels = samplePixels(src, 80, 120) ?: return false
        val wide = (80 * SHAPE * 1.5f).toInt()
        val left = (x * 80 - wide / 2f).toInt().coerceIn(0, 80 - wide)
        return listOf(0..1, 117..119).any { rows ->
            val light = rows.flatMap { y -> (left + 1 until left + wide - 1).map { pixels[y * 80 + it].let { p -> (p shr 16 and 255) * .3f + (p shr 8 and 255) * .59f + (p and 255) * .11f } } }
            light.average() > 215 && light.max() - light.min() < 14
        }
    }
}
