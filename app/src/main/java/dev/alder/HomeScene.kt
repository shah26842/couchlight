package dev.alder

import android.animation.ArgbEvaluator
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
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
 * The picture behind Home, over the whole screen. On Continue Watching the next one melts in over it; along a [tall] row
 * it slides, with the tiles beside it. Both go over into their own dark colour where words stand on them: on a tall row's
 * page those are lower and longer. One that's left alone glides slowly, and other stills of the same title may follow.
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
    private var from = 0L // when the picture may begin to move
    private var open: Pane? = null // the one that shows
    private var slide: ValueAnimator? = null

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
     * With its [place] in a tall row it slides in from the side where that is; while a key is [held] it waits for the end.
     */
    fun show(art: String?, orElse: String?, open: Int, face: Float?, held: Boolean, soft: Boolean = true, place: Int? = null) {
        val url = art ?: orElse
        if (url == wanted) return
        wanted = url
        showing = null
        stills = emptyList()
        removeCallbacks(next)
        load?.let(::removeCallbacks)
        coming?.tag = null
        if (url == null) return put(Pane(blank(), null, place, open), null)
        panes.firstOrNull { place != null && it.place == place && it.url == url && it.view.drawable != null }?.let { back -> // it's still on its way out
            put(back, SceneArt.colorOf(back.view))
            showing = url
            return
        }
        val there = Images.cached(url, look.width, SceneArt.plain)
        val task = Runnable { bring(url, orElse, -startOf(open.toFloat(), look.width.toFloat(), face), soft || !there, place, open) }
        load = task
        if (there && !(held && place != null)) task.run() else postDelayed(task, if (held) 220 else 60)
    }

    private var load: Runnable? = null

    private fun bring(url: String, orElse: String?, shift: Float, soft: Boolean, place: Int?, open: Int) {
        val view = blank().apply { translationX = shift }
        coming = view
        Images.load(url, view, look.width, orElse = orElse, urgent = true, look = SceneArt.plain, failed = { if (wanted == url) put(Pane(view, null, place, open), null) }) {
            if (wanted == url) { put(Pane(view, url, place, open), SceneArt.colorOf(view), soft); showing = url }
        }
    }

    private fun blank() = ImageView(look.screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }

    /** [pane] is the one that shows from now on. Another picture of the same title, [still], goes on moving; the first one stands still for a moment. */
    private fun put(pane: Pane, colour: Int?, soft: Boolean = true, still: Boolean = false) {
        val view = pane.view
        val before = open
        val first = pictures.childCount == 0
        val slides = !first && pane.place != null && before?.place != null && before.place != pane.place && animates()
        if (!slides) slide?.takeIf { it.isRunning }?.end()
        coming = null
        picture.animate().cancel()
        picture = view
        open = pane
        if (!still) from = SystemClock.uptimeMillis() + SearchLook.STANDS_MS
        if (slides) slide(pane) else pictures.show(pane)
        if (first && soft) { view.alpha = 0f; view.animate().alpha(1f).setDuration(MELT_MS).setInterpolator(Screen.EASE_OUT).start() }
        paint(colour ?: SearchLook.INK, atOnce = first && !soft, if (slides) SearchLook.TURN_MS else MELT_MS)
        if (moving) { postOnAnimation { if (view === picture) glide(view) }; later() }
    }

    // ---------- along a row ----------

    private val panes get() = (0 until pictures.childCount).map { pictures.getChildAt(it) as Pane }

    /**
     * To [next]: a title further right opens from the edge of its tile and covers the one before it, which goes a part of
     * the way along. Back to the left the open one closes again to its tile, and the one before is there under it.
     */
    private fun slide(next: Pane) {
        slide?.cancel()
        for (pane in panes) {
            pane.animate().cancel()
            pane.alpha = 1f
            if (pane !== next && pane.at.now > .97f) { pictures.removeView(pane); letGo(pane) } // as good as closed
        }
        // What lies under one that's all open can't be seen.
        panes.run { take(indexOfLast { it !== next && it.at.now <= 0f }.coerceAtLeast(0)) }.forEach { if (it !== next) { pictures.removeView(it); letGo(it) } }
        val place = next.place ?: return
        if (next.parent == null) {
            next.at.aim(if (panes.any { (it.place ?: 0) > place }) -1f else 1f, true)
            pictures.addView(next, panes.count { (it.place ?: 0) < place }, LayoutParams(-1, -1))
        }
        val all = panes
        all.forEachIndexed { i, pane ->
            if (pane.at.now == 0f || pane === next) pane.edge = (all.getOrNull(i - 1) ?: pane).free // where its tile is, beside the title before it
            pane.at.aim((pane.place ?: 0).compareTo(place).toFloat())
            pane.step(0f)
        }
        slide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SearchLook.TURN_MS
            interpolator = SearchLook.GLIDE
            addUpdateListener { a ->
                panes.forEach { it.step(a.animatedValue as Float) }
                if (a.animatedFraction >= 1f) panes.forEach { if (it !== open) { pictures.removeView(it); letGo(it) } }
            }
            start()
        }
    }

    /** A picture with its [place] in the row. Beside it the tiles leave [free] pixels of the width. */
    private inner class Pane(val view: ImageView, val url: String?, val place: Int?, val free: Int) : FrameLayout(look.screen) {
        /** 0 when it shows, 1 while it's closed at the edge of its tile, -1 when it has gone to the left, under the next one. */
        val at = Slide()
        var edge = free
        val shift = view.translationX // from the middle of the screen, so that the tiles hide less of it
        private val cut = Rect()

        init {
            if (view.drawable == null) setBackgroundColor(SearchLook.INK)
            addView(view, LayoutParams(-1, -1))
        }

        fun step(t: Float) {
            at.step(t)
            val along = (at.now * edge * SearchLook.BEHIND).roundToInt()
            translationX = along.toFloat()
            if (at.now > 0f) { cut.set((at.now * edge).roundToInt() - along, 0, look.width, look.height); clipBounds = cut } else if (!cut.isEmpty) { cut.setEmpty(); clipBounds = null }
        }

        override fun hasOverlappingRendering() = false
    }

    private fun paint(to: Int, atOnce: Boolean, ms: Long) {
        colour = to
        onColour(to)
        recolour?.cancel()
        if (shade.colour == to) return
        if (atOnce) { shade.colour = to; return }
        recolour = ValueAnimator.ofObject(ArgbEvaluator(), shade.colour, to).apply {
            duration = ms
            addUpdateListener { shade.colour = it.animatedValue as Int }
            start()
        }
    }

    /** The open title's page comes: the picture goes to where that has it, over the whole screen. */
    fun whole(ms: Long) {
        removeCallbacks(drift)
        picture.animate().cancel()
        picture.alpha = 1f
        settle(0f, ms).scaleX(1f).scaleY(1f).start()
    }

    /** And back beside the tiles. */
    fun beside(ms: Long) = settle(open?.shift ?: 0f, ms).start()

    private fun settle(x: Float, ms: Long) = picture.animate().translationX(x).setStartDelay(0).setDuration(ms).setInterpolator(SearchLook.GLIDE)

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
        if (!on) { removeCallbacks(drift); picture.animate().cancel(); picture.alpha = 1f; return }
        usedAt = SystemClock.uptimeMillis()
        from = usedAt + SearchLook.STANDS_MS // the page has just come
        glide(picture)
        later()
    }

    /** The remote was used. A page that's left alone comes to rest after a while. */
    fun wake() {
        val rested = SystemClock.uptimeMillis() - usedAt > REST_MS
        usedAt = SystemClock.uptimeMillis()
        if (!moving) return
        if (rested) from = usedAt + SearchLook.STANDS_MS
        if (rested || picture.scaleX == 1f) glide(picture)
        if (rested) later()
    }

    private fun animates() = android.os.Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()

    private fun later() { removeCallbacks(next); if (moving && stills.size > 1) postDelayed(next, STAY_MS + (from - SystemClock.uptimeMillis()).coerceAtLeast(0)) }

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
                put(Pane(view, url, null, look.width), SceneArt.colorOf(view), still = true)
                this.showing = url
            }
        }
    }

    /** The picture that shows begins to move, or goes on; not before it has stood still for its moment. */
    private fun glide(view: ImageView) {
        if (!moving) return
        removeCallbacks(drift)
        val wait = from - SystemClock.uptimeMillis()
        if (wait <= 0) return drift(view, LinearInterpolator())
        postDelayed(drift, wait)
    }

    private val drift = Runnable { if (moving) drift(picture, SearchLook.SET_OFF) }

    private fun drift(view: ImageView, how: TimeInterpolator) {
        view.animate().scaleX(if (view.scaleX > 1.04f) 1.001f else NEAR).scaleY(if (view.scaleY > 1.04f) 1.001f else NEAR)
            .setDuration(GLIDE_MS).setInterpolator(how).start()
    }

    /** Lets go of everything: Home isn't the page any more. */
    fun clear() {
        wanted = null
        coming?.tag = null
        load?.let(::removeCallbacks)
        removeCallbacks(next)
        removeCallbacks(drift)
        recolour?.cancel()
        slide?.cancel()
        open = null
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
