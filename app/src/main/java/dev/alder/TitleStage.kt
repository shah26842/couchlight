package dev.alder

import android.annotation.SuppressLint
import android.graphics.LightingColorFilter
import android.view.Gravity
import android.view.KeyEvent
import android.widget.FrameLayout
import android.widget.ImageView

/** What comes up over a title's page and takes the arrows: its episodes, titles like it, or a person's titles. */
internal abstract class Stage(protected val look: SearchLook) : FrameLayout(look.screen) {
    /** Whether it has a bar on top, into which the page's clock moves. */
    open val barred = true

    /** The arrow that leads back to the title's page, where there's nothing further that way here. */
    open val back = KeyEvent.KEYCODE_DPAD_UP

    /** The colour around the clock's digits; none on a black bar. */
    open val glow: Int? = null

    /** Puts the remote where it was here, or at the start. */
    abstract fun focus(): Boolean

    /** One step with the remote; false when there's nothing further that way. */
    abstract fun step(code: Int): Boolean
}

/**
 * What lies below a title's page: its episodes or titles like it. A black bar on top has the title's
 * logo at the left; the page's clock moves to its middle, at the right. Behind the rest is the soft picture of whatever
 * the remote is on.
 */
@SuppressLint("ViewConstructor")
internal abstract class TitleStage(look: SearchLook, name: String, logo: String?, protected val art: String?) : Stage(look) {
    protected val inset = look.of(48)
    protected val head = look.of(HEAD)
    private val before = scene()
    private val now = scene()
    private var wanted: String? = null

    /** Everything but the bar. */
    protected val body = FrameLayout(look.screen)

    init {
        setBackgroundColor(SearchLook.INK)
        addView(before, LayoutParams(-1, -1))
        addView(now, LayoutParams(-1, -1))
        addView(body, LayoutParams(-1, -1))
        val bar = FrameLayout(look.screen).apply { setBackgroundColor(SearchLook.INK) }
        val words = look.oneLine(name, 22).apply { gravity = Gravity.CENTER_VERTICAL; visibility = GONE }
        bar.addView(words, LayoutParams(look.of(600), -1).apply { leftMargin = inset })
        val picture = LogoView(look.screen, middle = true)
        bar.addView(picture, LayoutParams(look.of(230), look.of(LOGO_H), Gravity.CENTER_VERTICAL).apply { leftMargin = inset })
        Images.load(logo, picture, look.of(230), urgent = true, look = SearchLook.lightLogo, failed = { words.visibility = VISIBLE })
        addView(bar, LayoutParams(-1, head))
    }

    private fun scene() = ImageView(look.screen).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        colorFilter = LightingColorFilter(0x949494, 0)
        alpha = 0f
    }

    /** The soft picture of what the remote is on, once it rests there a moment. */
    protected fun light(url: String?) {
        wanted = url ?: art
        removeCallbacks(change)
        postDelayed(change, 120)
    }

    private val change = Runnable {
        val url = wanted ?: return@Runnable
        if (url == now.tag) return@Runnable
        now.animate().cancel()
        if (now.drawable != null) { before.setImageDrawable(now.drawable); before.alpha = now.alpha }
        now.alpha = 0f
        Images.load(url, now, 480, orElse = art, look = Images.blurred) {
            now.animate().alpha(.5f).setDuration(Screen.ART_MS).setInterpolator(Screen.EASE_OUT)
                .withEndAction { before.setImageDrawable(null) }.start()
        }
    }

    companion object {
        const val HEAD = 60 // units
        private const val LOGO_H = 36
    }
}

/**
 * A row of titles under [heading], as large as a title page's own rows: the one with the remote opens wide, with its logo
 * and story. Beside the heading is the title they belong to, as a round [icon].
 */
@SuppressLint("ViewConstructor")
internal class TitlesStage(
    look: SearchLook, name: String, logo: String?, art: String?, icon: String?, heading: String, titles: List<Meta>, onOpen: (Meta) -> Unit,
) : TitleStage(look, name, logo, art) {
    private val rows = TitleRows(look, label = { heading }, onFocus = { light(it.widePicture()) }, onOpen = onOpen, onMore = {},
        start = inset, room = inset, tall = look.of(TALL), first = CARDS - DROP, drop = DROP, indent = look.of(ICON + 11))

    init {
        body.addView(rows, LayoutParams(-1, -1))
        val picture = ImageView(look.screen).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(SearchLook.EMPTY_CARD)
            look.round(this, ICON / 2)
        }
        // Its middle is the middle of the heading, which is 24 units high.
        body.addView(picture, LayoutParams(look.of(ICON), look.of(ICON)).apply { leftMargin = inset; topMargin = look.of(CARDS - DROP + 12 - ICON / 2) })
        Images.load(icon, picture, look.of(ICON), orElse = art)
        rows.show(listOf("titles" to titles))
    }

    override fun focus() = rows.focus()

    override fun step(code: Int) = code != KeyEvent.KEYCODE_DPAD_DOWN && rows.step(code)

    private companion object {
        const val TALL = 330
        const val CARDS = 139 // their top; 71 stay free below them
        const val DROP = 39
        const val ICON = 38
    }
}
