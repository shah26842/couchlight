package dev.alder

import android.animation.ValueAnimator
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView

/**
 * What a video shows until its first picture: the title's logo, or its name without one, slowly breathing over the
 * backdrop. What's going on (which source, the next one after a failure) comes below only when it takes a while.
 * Once the video has played, a smaller one shows while it loads again, after a skip or a slow moment.
 */
internal class TitleCard(private val screen: Screen, name: String) : FrameLayout(screen) {
    private val logo = ImageView(screen).apply { scaleType = ImageView.ScaleType.FIT_CENTER; visibility = GONE }
    private val words = screen.text(name, Screen.SERIF_HERO, serif = true).apply {
        gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; visibility = GONE
    }
    private val title = FrameLayout(screen).apply {
        addView(logo, LayoutParams(-1, -1))
        addView(words, LayoutParams(-1, -2, Gravity.CENTER))
    }
    private val note: TextView = screen.text("", Screen.SMALL, color = Screen.TEXT_2).apply {
        gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; visibility = INVISIBLE
    }
    private val showNote = Runnable { note.visibility = VISIBLE }
    private val showName = Runnable { if (logo.visibility != VISIBLE) words.visibility = VISIBLE }
    private var breath: ValueAnimator? = null
    private var size = 1f
    var up = false
        private set

    init {
        visibility = GONE
        addView(View(screen).apply { setBackgroundColor(0x660E0C0A) }, LayoutParams(-1, -1))
        addView(title, LayoutParams(screen.dp(380), screen.dp(140), Gravity.CENTER))
        addView(note, LayoutParams(screen.dp(480), -2, Gravity.CENTER).apply { topMargin = screen.dp(220) })
    }

    /** The logo at [url]; the name stands in when there is none, or while it takes its time. */
    fun load(url: String?) {
        if (logo.visibility == VISIBLE) return
        removeCallbacks(showName)
        postDelayed(showName, NAME_AFTER)
        Images.load(url, logo, SearchLook(screen).of(SearchLook.LOGO_W), urgent = true, look = SearchLook.lightLogo, failed = { showName.run() }) {
            words.visibility = GONE
            logo.visibility = VISIBLE
        }
    }

    /** [still] is for when nothing is loading any more: [message] shows at once and the title holds its breath. */
    fun show(message: String, still: Boolean = false, small: Boolean = false) {
        size = if (small) SMALL_SIZE else 1f
        if (breath == null) rest()
        note.translationY = if (small) -screen.dp(50).toFloat() else 0f
        note.text = message
        if (!up) {
            up = true
            animate().cancel()
            if (visibility != VISIBLE) alpha = if (small) 0f else 1f // over a playing picture it fades in
            visibility = VISIBLE
            if (alpha < 1f) animate().alpha(1f).setDuration(Screen.FOCUS_MS).withEndAction(null).start()
            note.visibility = INVISIBLE
            postDelayed(showNote, NOTE_AFTER)
        }
        if (still) { removeCallbacks(showNote); showNote.run(); rest() } else breathe()
    }

    fun hide() {
        if (!up) return
        up = false
        removeCallbacks(showNote)
        animate().alpha(0f).setDuration(Screen.PAGE_MS).withEndAction { if (!up) { visibility = GONE; rest() } }.start()
    }

    private fun breathe() {
        if (breath != null) return
        breath = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = BREATH_MS
            interpolator = AccelerateDecelerateInterpolator()
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { out ->
                val f = out.animatedValue as Float
                title.alpha = 1f - 0.6f * f
                title.scaleX = size * (1f - 0.04f * f)
                title.scaleY = title.scaleX
            }
            start()
        }
    }

    private fun rest() {
        breath?.cancel()
        breath = null
        title.alpha = 1f
        title.scaleX = size
        title.scaleY = size
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(showNote)
        removeCallbacks(showName)
        rest()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val BREATH_MS = 1_300L // one way: in or out
        const val SMALL_SIZE = 0.55f
        const val NAME_AFTER = 700L
        const val NOTE_AFTER = 4_000L
    }
}
