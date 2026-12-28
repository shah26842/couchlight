package dev.alder

import android.view.View
import android.view.ViewTreeObserver

/**
 * How a title's page comes in. Its picture is there already and stays. The logo comes up in its place [wait] ms after the
 * page was first drawn: by then the page before, with a logo somewhere else, has faded away under it. What belongs below
 * the logo follows in its turn, [at] some time after that.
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

    /** Does [run] when the logo has been coming for [ms], or, when that's over, [late] from now. */
    fun at(ms: Long, late: Long = 0, run: () -> Unit) {
        if (came == 0L) first += { at(ms, late, run) }
        else page.postDelayed(run, (came + wait + ms - android.os.SystemClock.uptimeMillis()).coerceAtLeast(late))
    }

    companion object {
        private const val LOGO_MS = 560L
        const val FACTS = 110L
        const val BUTTONS = 180L
        const val SPREAD_MS = 460L

        /** The logo, or the name in its place: grows a little into its size, from its foot up, as it becomes visible. */
        fun unfold(view: View, by: Int, after: Long = 0) {
            view.alpha = 0f
            view.pivotX = view.width / 2f; view.pivotY = view.height.toFloat()
            view.scaleX = .88f; view.scaleY = .88f
            view.translationY = by.toFloat()
            view.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setStartDelay(after).setDuration(LOGO_MS).setInterpolator(SearchLook.GLIDE).start()
        }

        const val TAB = 20 // units a tab's titles come up by, as it opens

        /** Comes up into its place from [by] pixels below it, [after] so many ms; it only moves when something else has it [fade] in. */
        fun rise(view: View, by: Int, after: Long = 0, fade: Boolean = true) {
            if (fade) view.alpha = 0f
            view.translationY = by.toFloat()
            view.animate().translationY(0f).apply { if (fade) alpha(1f) }.setStartDelay(after).setDuration(SearchLook.GLIDE_MS).setInterpolator(SearchLook.GLIDE).start()
        }

        /** The name in words waits a moment for the logo that takes its place, so that it doesn't flash before it. */
        fun awaitLogo(name: View, still: () -> Boolean) {
            name.visibility = View.INVISIBLE
            name.postDelayed({ if (name.visibility == View.INVISIBLE && still()) name.visibility = View.VISIBLE }, 300)
        }

        fun moves() = android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled()
    }
}
