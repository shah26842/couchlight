package dev.alder

import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.drawable.Drawable
import android.media.FaceDetector
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.widget.ImageView
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.FutureTask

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
 * what to cut and where by itself ([Slices]) and fades in; until then the title's poster shows, out of focus, or the
 * view's background. [foot] pixels at the bottom go over into the picture's dark colour, for a few words on them.
 */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
internal class SliceView(private val screen: Screen, private val w: Int, private val h: Int, private val foot: Int = 0) : ImageView(screen) {
    private var wanted: String? = null
    private val veil = ImageView(screen) // never on the screen: it only fetches
    private var ground: Drawable? = null // the background without a poster on it
    private var veiled = false
    private var fade: ObjectAnimator? = null

    init { scaleType = ScaleType.FIT_XY }

    fun show(id: String, type: String, wide: String?, poster: String?) {
        if (id == wanted) return
        clear()
        wanted = id
        val cut = Slices.known(id)
        if (poster != null && (cut == null || !Images.cached(cut.url, size(cut, wide, w, h), SceneArt.slice(cut, w, h, foot))))
            Images.load(poster, veil, VEIL_PX, look = SceneArt.veil(w, h, foot)) { if (wanted == id && drawable == null) veil() }
        Slices.find(screen, id, type, wide, poster, wanted = { wanted == id }) { if (wanted == id) put(id, it, wide, poster) }
    }

    private fun put(id: String, cut: Cut, wide: String?, poster: String?) {
        val look = SceneArt.slice(cut, w, h, foot)
        val size = size(cut, wide, w, h)
        val there = Images.cached(cut.url, size, look)
        Images.load(cut.url, this, size, look = look, failed = {
            Slices.forget(screen, id)
            listOfNotNull(wide, poster).firstOrNull { it != cut.url }?.takeIf { cut.url != poster }?.let { put(id, Cut(it, .5f), wide, poster) }
        }) {
            fade?.cancel()
            imageAlpha = if (there) 255 else 0
            if (there) unveil() else fade = ObjectAnimator.ofInt(this, "imageAlpha", 0, 255).apply {
                duration = FADE_MS
                addUpdateListener { if (it.animatedFraction >= 1f) unveil() }
                start()
            }
        }
    }

    private fun veil() {
        ground = background
        veiled = true
        background = veil.drawable
    }

    private fun unveil() {
        veil.tag = null
        veil.setImageDrawable(null)
        if (veiled) background = ground
        veiled = false
    }

    fun clear() { wanted = null; tag = null; fade?.cancel(); setImageDrawable(null); unveil() }

    companion object {
        private const val VEIL_PX = 120
        private const val FADE_MS = 260L

        private fun size(cut: Cut, wide: String?, w: Int, h: Int) = if (cut.url == wide) maxOf(h * 16 / 9, w) else maxOf(h * 2 / 3, w)

        /** Finds and fetches the slice of [item] in this size, so that it's there as soon as a view asks for it. */
        fun ready(screen: Screen, item: MainActivity.Item, w: Int, h: Int, foot: Int) =
            Slices.find(screen, item.id, item.type, item.art, item.poster, wanted = { true }) { cut ->
                Images.prefetch(cut.url, size(cut, item.art, w, h), look = SceneArt.slice(cut, w, h, foot))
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
    private const val POSTERS = 8 // looked through for a title at most
    private const val AT_ONCE = 4 // of them; the rest only when there's no good one among these
    private const val KEPT = 1_500
    private val pool = Images.newestFirst(3)
    private val quiet = Images.newestFirst(1)
    private val lookers = Executors.newFixedThreadPool(6) { r -> Thread { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() } }
    private val working = ConcurrentHashMap<String, FutureTask<Cut?>>()
    private val early: MutableSet<String> = java.util.Collections.newSetFromMap(ConcurrentHashMap())
    private val main = Handler(Looper.getMainLooper())
    private val found = ConcurrentHashMap<String, Cut>()

    fun known(id: String): Cut? = found[id]

    private var readyAt = 0L

    /** Home is there: the way to TMDB's pictures is opened, which else takes longer than the first slice itself. It stays open for minutes. */
    fun ready() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (readyAt != 0L && now - readyAt < 4 * 60_000L) return
        readyAt = now
        Tmdb.knock()
    }

    /** [done] runs on the main thread; [wanted] is asked, off it, right before the work: the remote may be far away by then. */
    fun find(c: Context, id: String, type: String, wide: String?, poster: String?, wanted: () -> Boolean, done: (Cut) -> Unit) {
        found[id]?.let { return done(it) }
        val app = c.applicationContext
        pool.execute {
            val cut = kept(app, id) ?: if (!wanted()) return@execute else search(app, id, type, wide)
                ?: (wide ?: poster)?.let { Cut(it, .5f) } // no network, or a title that TMDB doesn't know: asked again next time
                ?: return@execute
            main.post { done(cut) }
        }
    }

    /** Finds it for later, once and one at a time, so that it never holds up a picture that someone waits for. */
    fun early(c: Context, id: String, type: String, wide: String?) {
        if (found.containsKey(id) || !early.add(id)) return
        val app = c.applicationContext
        quiet.execute { kept(app, id) ?: search(app, id, type, wide) }
    }

    private fun kept(app: Context, id: String): Cut? = found[id]
        ?: app.getSharedPreferences("slices", Context.MODE_PRIVATE).getString(id, null)?.let(Cut::read)?.also { found[id] = it }

    /** Once, however many ask for it at the same time. */
    private fun search(app: Context, id: String, type: String, wide: String?): Cut? {
        val mine = FutureTask {
            runCatching { cut(id, type, wide) }.getOrNull()?.also {
                found[id] = it
                val kept = app.getSharedPreferences("slices", Context.MODE_PRIVATE)
                if (kept.all.size >= KEPT) kept.edit().clear().apply()
                kept.edit().putString(id, it.save()).apply()
            }
        }
        val task = working.putIfAbsent(id, mine) ?: mine
        if (task === mine) try { mine.run() } finally { working.remove(id) }
        return runCatching { task.get() }.getOrNull()
    }

    /** The picture of [id] couldn't be had after all: looked for again next time. */
    fun forget(c: Context, id: String) {
        found.remove(id)
        c.getSharedPreferences("slices", Context.MODE_PRIVATE).edit().remove(id).apply()
    }

    fun forget(c: Context) {
        found.clear()
        early.clear()
        c.getSharedPreferences("slices", Context.MODE_PRIVATE).edit().clear().apply()
    }

    /** How far along the picture at [url] the clearest face is. */
    fun faceIn(url: String): Float? =
        runCatching { load(url)?.let(::faces) }.getOrNull()?.maxByOrNull(::worth)?.takeIf { worth(it) > ENOUGH }?.x

    private fun cut(id: String, type: String, wide: String?): Cut? {
        val open = wide?.let { soon { load(it)?.let(::faces) } }
        val posters = (Tmdb.extras(id, type) ?: return null).posters
        val tried = ArrayList<Pair<String, Seen?>>()
        for (some in posters.take(POSTERS).chunked(AT_ONCE)) {
            tried += some.map { url -> soon { look(url) } }.mapNotNull { it.get() }
            if (tried.any { (_, face) -> face != null && worth(face) >= PLENTY }) break
        }
        val picture = open?.get()
        val seen = picture?.maxByOrNull(::worth)?.takeIf { worth(it) > ENOUGH }
        val face = seen?.x
        val (url, best) = tried.filter { it.second != null }.maxByOrNull { worth(it.second!!) } ?: (null to null)
        return when {
            best != null && worth(best) > ENOUGH -> Cut(url!!, best.x, best.y, face)
            tried.isNotEmpty() -> Cut(tried[0].first, .5f, face = face)
            picture != null -> Cut(wide, face ?: .5f, seen?.y ?: .5f, face)
            else -> null
        }
    }

    private const val ENOUGH = .3f
    private const val PLENTY = .5f // it hardly gets better

    private fun <T> soon(work: () -> T): Future<T> = lookers.submit(Callable { work() })

    /** The poster at [url] with the best face on it, if there's any; null when it can't be used. */
    private fun look(url: String): Pair<String, Seen?>? {
        val poster = load(url) ?: return null
        val best = faces(poster).filter { !framed(poster, it.x) }.maxByOrNull(::worth)
        return if (best == null && framed(poster, .5f)) null else url to best
    }

    private fun load(url: String): Bitmap? {
        val bytes = Http.bytes(smallImageUrl(url))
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
