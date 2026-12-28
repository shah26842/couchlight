package dev.alder

import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView

/** Where the logo from [url] can be seen on the screen, somewhere in [view]: its middle, its foot and its width, in pixels. */
internal fun logoOnScreen(view: View, url: String?): FloatArray? {
    if (url == null || view.visibility != View.VISIBLE || view.alpha < .5f) return null
    if (view is ViewGroup) return (view.childCount - 1 downTo 0).firstNotNullOfOrNull { logoOnScreen(view.getChildAt(it), url) }
    if (view !is ImageView || view.tag != url) return null
    val drawn = if (view is LogoView) view.drawn() else view.drawable?.let { d ->
        RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat()).also { view.imageMatrix.mapRect(it); it.offset(view.paddingLeft.toFloat(), view.paddingTop.toFloat()) }
    }
    if (drawn == null || drawn.width() < 1f) return null
    val size = generateSequence(view as View) { it.parent as? View }.fold(1f) { all, one -> all * one.scaleX }
    val (x, y) = IntArray(2).also(view::getLocationOnScreen)
    return floatArrayOf(x + drawn.centerX() * size, y + drawn.bottom * size, drawn.width() * size)
}

/**
 * How a title's page comes in. Its picture is there already and stays. The logo glides from where the page before showed it
 * to its own place, [wait] ms after the page was first drawn: by then the page before has faded away under it. What
 * belongs below the logo follows in its turn, [at] some time after that.
 */
internal class Entrance(private val page: View, val wait: Long) {
    private var came = 0L // when the page was first drawn
    private var first = ArrayList<() -> Unit>()

    /** Runs [then] just before the first picture of the page is drawn, when everything has its place. */
    fun begin(then: () -> Unit) = page.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
            page.viewTreeObserver.removeOnPreDrawListener(this)
            came = android.os.SystemClock.uptimeMillis()
            then()
            first.forEach { it() }
            first.clear()
            return true
        }
    })

    /** Does [run] when the logo has been on its way for [ms], or, when that's over, [late] from now. */
    fun at(ms: Long, late: Long = 0, run: () -> Unit) {
        if (came == 0L) first += { at(ms, late, run) }
        else page.postDelayed(run, (came + wait + ms - android.os.SystemClock.uptimeMillis()).coerceAtLeast(late))
    }

    companion object {
        const val FLIGHT_MS = 460L
        const val FACTS = 60L
        const val BUTTONS = 130L
        const val SPREAD_MS = 460L

        /** Comes up into its place from [by] pixels below it, or from above it. */
        fun rise(view: View, by: Int) {
            view.alpha = 0f
            view.translationY = by.toFloat()
            view.animate().alpha(1f).translationY(0f).setStartDelay(0).setDuration(SearchLook.GLIDE_MS).setInterpolator(SearchLook.GLIDE).start()
        }

        fun moves() = android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled()
    }
}
