package dev.alder

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.roundToInt

/** How many of [count] circles have their full size: five, or four and a small one that says that there are more. */
internal fun wholeCircles(count: Int): Int = if (count <= AppDial.SHOWN) count else AppDial.SHOWN - 1

/** The first of [count] circles that shows when only [room] fit: the row goes on under the remote once it is at the last but one. */
internal fun firstCircle(at: Int, count: Int, room: Int): Int = (at - room + 2).coerceIn(0, (count - room).coerceAtLeast(0))

/**
 * The TV's apps, small, in a row that ends beside the clock. The one with the remote widens to the left and says its
 * name, on the colour of its icon. Five fit; with more, the row slides under the remote, and a small dim circle at an end says
 * that there are more.
 */
@SuppressLint("ViewConstructor")
internal class AppDial(private val look: SearchLook, middle: Int, clockFrom: Int) : FrameLayout(look.screen) {
    private val tv = TvApps(look.screen)
    private val round = look.of(36)
    private val step = look.of(43)
    private val top = middle - round / 2
    private val end = minOf(look.of(828), clockFrom - look.of(20)) // the right side of the last circle
    private var apps: List<TvApps.App>? = null
    private var discs = emptyList<Disc>()
    private var at = 0
    private var glide: ValueAnimator? = null

    /** The remote is here. */
    var on = false
        set(value) { if (field != value) { field = value; turn() } }

    /** The colour behind the icons that have none of their own. */
    var tint = SearchLook.EMPTY_CARD
        set(value) { field = mix(value, SearchLook.LIGHT, .2f); discs.forEach { it.invalidate() } }

    var onChange: () -> Unit = {}

    val ready get() = discs.isNotEmpty()

    /** How far to the left it reaches now. */
    val reach get() = end - wholeCircles(discs.size) * step + (step - round) - (if (discs.size > SHOWN) look.of(43) else 0) - if (on) discs[at].full - round else 0

    val said get() = discs.getOrNull(at)?.name.orEmpty()

    init { clipChildren = false }

    /** Lists the apps again: one may have been installed or removed since. */
    fun load() = look.screen.background({ tv.list() }) { r ->
        val now = r.getOrNull() ?: return@background
        if (now.map { it.screen } != apps?.map { it.screen }) put(now)
    }

    private fun put(now: List<TvApps.App>) {
        apps = now
        val before = discs
        val here = before.getOrNull(at)?.key
        discs = now.map { app -> before.firstOrNull { it.key == app.id } ?: Disc(app.id, app.name, app, null) } +
            tv.actions.map { action -> before.firstOrNull { it.key == action.words } ?: Disc(action.words, look.screen.getString(action.words), null, action) }
        (before - discs.toSet()).forEach(::removeView)
        val fresh = discs - before.toSet()
        fresh.forEach { addView(it, LayoutParams(it.full, round).apply { topMargin = top }) }
        at = discs.indexOfFirst { it.key == here }.takeIf { it >= 0 } ?: at.coerceAtMost(discs.lastIndex)
        aim(atOnce = fresh)
        if (before.isEmpty()) slide(1f) else run()
        onChange()
    }

    /** Left or right by one; false at the first, where the menu is next. */
    fun step(by: Int): Boolean {
        if (at + by < 0) return false
        if (at + by <= discs.lastIndex) { at += by; turn() }
        return true
    }

    /** Starts at the first circle again. */
    fun rewind() { if (at != 0) { at = 0; turn() } }

    fun open() { discs.getOrNull(at)?.run { app?.let(tv::start) ?: action?.open?.invoke() } }

    fun hold(focus: Int = R.string.apps_move_left) {
        val app = discs.getOrNull(at)?.app ?: return
        val list = apps ?: return
        val place = list.indexOf(app)
        tv.menu(app, place, list.size, focus) { by, choice ->
            val moved = list.toMutableList().apply { add(place + by, removeAt(place)) }
            tv.keepOrder(moved)
            put(moved)
            postDelayed({ if (on && !look.screen.isFinishing && discs.getOrNull(at)?.app === app) hold(choice) }, SearchLook.GLIDE_MS)
        }
    }

    private fun turn() {
        if (discs.isEmpty()) return
        aim()
        run()
        onChange()
    }

    private fun aim(atOnce: List<Disc> = emptyList()) {
        val count = wholeCircles(discs.size)
        val first = firstCircle(at, discs.size, count)
        val last = if (discs.size > SHOWN) end - look.of(21) else end // room for the small one after it
        val grow = if (on) discs[at].full - round else 0
        discs.forEachIndexed { i, disc ->
            val slot = i - first
            val here = on && i == at
            val whole = slot in 0 until count
            val x = when {
                whole -> last - (count - 1 - slot) * step - round - if (i <= at) grow else 0
                slot >= count -> last + look.of(14.5f) - round / 2
                else -> last - count * step - grow + (step - round) - look.of(14.5f) - round / 2
            }
            val now = disc in atOnce
            disc.left.aim(x.toFloat(), now)
            disc.edge.aim((if (here) disc.full else round).toFloat(), now)
            disc.lit.aim(if (here) 1f else 0f, now)
            disc.size.aim(if (whole) 1f else SMALL, now)
            disc.shown.aim(if (whole) 1f else if (slot == count || slot == -1) .8f else 0f, now)
        }
    }

    private fun run() {
        glide?.cancel()
        if (!isShown) return slide(1f)
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SearchLook.GLIDE_MS
            interpolator = SearchLook.GLIDE
            addUpdateListener { slide(it.animatedValue as Float) }
            start()
        }
    }

    private fun slide(t: Float) = discs.forEach { it.step(t) }

    private inner class Disc(val key: Any, val name: String, val app: TvApps.App?, val action: TvApps.Action?) : FrameLayout(look.screen) {
        val left = Slide(); val edge = Slide(); val lit = Slide(); val size = Slide(); val shown = Slide()
        private val picture = ImageView(look.screen)
        private var own: Int? = null // the colour of its icon
        private val label = look.oneLine(name, 14).apply { letterSpacing = -.015f; gravity = Gravity.CENTER_VERTICAL }
        private val face = Paint()

        /** How wide it is with its name. */
        val full: Int

        init {
            setWillNotDraw(false)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, edge.now.roundToInt(), round, round / 2f)
            }
            clipToOutline = true
            val from = look.of(if (app != null) 38 else 34)
            label.maxWidth = look.of(190)
            label.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
            full = from + label.measuredWidth + look.of(15)
            addView(picture, LayoutParams(round, round))
            addView(label, LayoutParams(-2, -1).apply { leftMargin = from })
            pivotX = round / 2f
            pivotY = round / 2f
            if (app != null) look.screen.background({ tv.circle(app, round) to tv.pixels(app)?.let(::iconColor) }) { r ->
                val (circle, icon) = r.getOrNull() ?: return@background
                val color = icon?.let { mix(it, SearchLook.INK, .28f) } // deeper than the icon, which stays visible on it
                picture.setImageBitmap(circle)
                own = color
                label.setTextColor(wordsOn(color ?: tint))
                invalidate()
            }
            else if (action != null) {
                val room = (round - look.of(17)) / 2
                picture.setPadding(room, room, room, room)
                picture.setImageDrawable(look.screen.getDrawable(action.icon)?.mutate()?.apply { setTint(SearchLook.LIGHT) })
            }
        }

        fun step(t: Float) {
            for (value in listOf(left, edge, lit, size, shown)) value.step(t)
            translationX = left.now
            scaleX = size.now; scaleY = size.now
            alpha = shown.now
            visibility = if (shown.now > 0f) VISIBLE else INVISIBLE
            val small = 1 - .22f * lit.now
            picture.scaleX = small; picture.scaleY = small
            label.alpha = lit.now
            invalidateOutline()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            face.color = mix(tint, own ?: tint, lit.now)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), face)
        }
    }

    companion object {
        const val SHOWN = 5
        private const val SMALL = .4167f
    }
}
