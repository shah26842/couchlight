package dev.alder

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.roundToInt

/** How see-through a shade is [at] a share of the way, between the two of its [stops] (a share and an alpha) around it. */
internal fun shadeAt(at: Float, vararg stops: Pair<Float, Int>): Float {
    val next = stops.indexOfFirst { it.first >= at }
    if (next < 0) return stops.last().second / 255f
    if (next == 0) return stops[0].second / 255f
    val (from, a) = stops[next - 1]
    val (to, b) = stops[next]
    return (a + (b - a) * (at - from) / (to - from)) / 255f
}

/**
 * The picture behind Home, over the whole screen. The next one melts in over it, and both go over into their own dark
 * colour where words stand on them: on a [tall] row's page those are lower and longer than on Continue Watching. One
 * that's left alone glides slowly, and other stills of the same title may follow.
 */
@SuppressLint("ViewConstructor")
internal class HomeScene(private val look: SearchLook, tall: Boolean, private val onColour: (Int) -> Unit) : FrameLayout(look.screen) {
    private val pictures = Melt(look, MELT_MS)
    private val shade = Shade(if (tall) Shades.high else Shades.low) // stays where it is while the pictures melt: only its colour changes
    private var wanted: String? = null
    private var coming: ImageView? = null
    private var recolour: ValueAnimator? = null
    private var stills = emptyList<String>()
    private var at = 0
    private val seen = HashMap<String, IntArray>()
    private var moving = false
    private var usedAt = SystemClock.uptimeMillis()

    /** Which picture shows. */
    var showing: String? = null
        private set

    /** The dark colour of the picture. */
    var colour = SearchLook.INK
        private set

    /** The picture that shows, for the glass of a menu over it. */
    var picture: ImageView = ImageView(look.screen)
        private set

    init {
        setBackgroundColor(SearchLook.INK)
        addView(pictures, LayoutParams(-1, -1))
        addView(shade, LayoutParams(-1, -1))
    }

    /**
     * Shows [art], or [orElse] when it can't be had. The page leaves [open] pixels of the width to it, from the left: what
     * a tall row covers at the right doesn't count, and [face], a share of the picture's width, stays clear of it.
     * The first picture comes up out of the dark if it's to be [soft]; one on a page that comes in is there with it.
     */
    fun show(art: String?, orElse: String?, open: Int, face: Float?, wait: Long, soft: Boolean = true) {
        val url = art ?: orElse
        if (url == wanted) return
        wanted = url
        showing = null
        stills = emptyList()
        removeCallbacks(next)
        load?.let(::removeCallbacks)
        coming?.tag = null
        if (url == null) return put(ImageView(look.screen), null)
        val there = Images.cached(url, look.width, SceneArt.plain)
        val task = Runnable { bring(url, orElse, -startOf(open.toFloat(), look.width.toFloat(), face), soft || !there) }
        load = task
        if (wait == 0L || there) task.run() else postDelayed(task, wait)
    }

    private var load: Runnable? = null

    private fun bring(url: String, orElse: String?, shift: Float, soft: Boolean) {
        val view = blank().apply { translationX = shift }
        coming = view
        Images.load(url, view, look.width, orElse = orElse, urgent = true, look = SceneArt.plain, failed = { if (wanted == url) put(view, null) }) {
            if (wanted == url) { put(view, SceneArt.colorOf(view), soft); showing = url }
        }
    }

    private fun blank() = ImageView(look.screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }

    private fun put(view: ImageView, colour: Int?, soft: Boolean = true) {
        coming = null
        picture.animate().cancel()
        picture = view
        val first = pictures.childCount == 0
        pictures.show(view)
        if (first && soft) { view.alpha = 0f; view.animate().alpha(1f).setDuration(MELT_MS).setInterpolator(Screen.EASE_OUT).start() }
        paint(colour ?: SearchLook.INK, atOnce = first && !soft)
        if (moving) { postOnAnimation { if (view === picture) glide(view) }; later() }
    }

    private fun paint(to: Int, atOnce: Boolean) {
        colour = to
        onColour(to)
        recolour?.cancel()
        if (shade.colour == to) return
        if (atOnce) { shade.colour = to; return }
        recolour = ValueAnimator.ofObject(ArgbEvaluator(), shade.colour, to).apply {
            duration = MELT_MS
            addUpdateListener { shade.colour = it.animatedValue as Int }
            start()
        }
    }

    // ---------- a picture that is left alone ----------

    /** Other pictures of the title that shows, for while the remote rests. */
    fun follow(others: List<String>) {
        val first = wanted ?: return
        stills = (listOf(first) + others).distinct()
        at = 0
        seen.clear()
        later()
    }

    /** Whether the page is there to be seen. */
    fun move(on: Boolean) {
        if (moving == on || on && !animates()) return
        moving = on
        removeCallbacks(next)
        if (on) wake() else picture.animate().cancel()
    }

    /** The remote was used. A page that's left alone comes to rest after a while. */
    fun wake() {
        val rested = SystemClock.uptimeMillis() - usedAt > REST_MS
        usedAt = SystemClock.uptimeMillis()
        if (!moving) return
        if (rested || picture.scaleX == 1f) glide(picture)
        if (rested) later()
    }

    private fun animates() = android.os.Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()

    private fun later() { removeCallbacks(next); if (moving && stills.size > 1) postDelayed(next, STAY_MS) }

    private val next = Runnable { if (moving && SystemClock.uptimeMillis() - usedAt < REST_MS) forward() }

    /** The next still. One that can't be had, or shows the same as one before, is left out. */
    private fun forward() {
        if (stills.size < 2) return
        val showing = stills[at]
        val url = stills[(at + 1) % stills.size]
        val title = wanted
        fun without() { stills = stills - url; at = stills.indexOf(showing).coerceAtLeast(0); forward() }
        val view = blank()
        coming = view
        Images.load(url, view, look.width, look = SceneArt.plain, failed = { if (title == wanted) without() }) {
            val before = (picture.drawable as? BitmapDrawable)?.bitmap
            val bitmap = (view.drawable as? BitmapDrawable)?.bitmap ?: return@load
            val others = seen.toMap()
            look.screen.background({
                val old = others[showing] ?: before?.let { samplePixels(it, ALIKE_W, ALIKE_H) } ?: intArrayOf()
                val new = others[url] ?: samplePixels(bitmap, ALIKE_W, ALIKE_H) ?: intArrayOf()
                Triple(old, new, url !in others && (others - showing).values.plus(old).any { alike(new, it) })
            }) { answer ->
                if (title != wanted || !moving) return@background
                val (old, new, double) = answer.getOrNull() ?: return@background
                seen[showing] = old
                if (double) return@background without()
                seen[url] = new
                at = stills.indexOf(url).coerceAtLeast(0)
                put(view, SceneArt.colorOf(view))
                this.showing = url
            }
        }
    }

    private fun glide(view: ImageView) {
        if (!moving) return
        view.animate().scaleX(if (view.scaleX > 1.04f) 1.001f else NEAR).scaleY(if (view.scaleY > 1.04f) 1.001f else NEAR)
            .setDuration(GLIDE_MS).setInterpolator(LinearInterpolator()).start()
    }

    /** Lets go of everything: Home isn't the page any more. */
    fun clear() {
        wanted = null
        coming?.tag = null
        load?.let(::removeCallbacks)
        removeCallbacks(next)
        recolour?.cancel()
        shade.colour = SearchLook.INK
        stills = emptyList()
        picture.animate().cancel()
        letGo(pictures)
        pictures.removeAllViews()
        picture = ImageView(look.screen)
    }

    /** One colour, more or less see-through as [mask] says. */
    private inner class Shade(private val mask: Bitmap) : View(look.screen) {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply { color = SearchLook.INK }
        private val all = RectF()
        var colour: Int
            get() = paint.color
            set(value) { paint.color = value; invalidate() }

        override fun onDraw(canvas: Canvas) {
            all.set(0f, 0f, width.toFloat(), height.toFloat())
            canvas.drawBitmap(mask, null, all, paint)
        }

        override fun hasOverlappingRendering() = false
    }

    private companion object {
        const val MELT_MS = 600L
        const val STAY_MS = 9_000L
        const val GLIDE_MS = 27_000L
        const val REST_MS = 4 * 60_000L
        const val NEAR = 1.09f
    }
}

/** How dark Home's pages are at each place: worked out once, small, and drawn large. */
private object Shades {
    private const val W = 240
    private const val H = 135
    private const val SIDE = 1920 / 1400f // the shade at the left belongs to the part of the picture that a tall row leaves free

    val low = mask { x, y -> 1 - (1 - shadeAt(x, 0f to 0xE0, .09f to 0x8C, .46f to 0)) * (1 - shadeAt(1 - y, 0f to 0xFA, .24f to 0xE0, .44f to 0x7A, .68f to 0)) * (1 - shadeAt(y, 0f to 0xB8, .222f to 0)) }
    val high = mask { x, y -> 1 - (1 - shadeAt(x * SIDE, 0f to 0xD9, .1f to 0x80, .46f to 0)) * (1 - shadeAt(1 - y, 0f to 0xFA, .28f to 0xE6, .48f to 0x8C, .74f to 0)) * (1 - shadeAt(y, 0f to 0xA6, .204f to 0)) }

    /** See-through by what [dark] says for a share of the width and height. */
    private fun mask(dark: (Float, Float) -> Float) = Bitmap.createBitmap(W, H, Bitmap.Config.ALPHA_8).apply {
        val alphas = java.nio.ByteBuffer.allocate(rowBytes * H)
        for (y in 0 until H) for (x in 0 until W) alphas.put(y * rowBytes + x, (dark((x + .5f) / W, (y + .5f) / H) * 255).roundToInt().toByte())
        copyPixelsFromBuffer(alphas)
    }
}
