package dev.alder

import android.annotation.SuppressLint
import android.graphics.LightingColorFilter
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView

/** For a page that takes the remote as a whole: no highlight of the system's own over it. */
internal fun View.noHighlight() { if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false }

/** Lets go of every picture in [view], and of those still on their way. */
internal fun letGo(view: View) {
    if (view is SliceView) view.clear() else if (view is ImageView) { view.tag = null; view.setImageDrawable(null) }
    if (view is ViewGroup) for (i in 0 until view.childCount) letGo(view.getChildAt(i))
}

/** Shows one thing at a time, over its whole size: the next one melts in over the last, and nothing moves. */
@SuppressLint("ViewConstructor")
internal class Melt(look: SearchLook, private val ms: Long = SearchLook.GLIDE_MS) : FrameLayout(look.screen) {
    fun show(next: View, atOnce: Boolean = false) {
        // Racing through many leaves two of them behind the newest at most.
        while (childCount > 2) drop()
        getChildAt(0)?.run { animate().cancel(); alpha = 1f }
        addView(next, LayoutParams(-1, -1))
        if (atOnce || childCount == 1) { while (childCount > 1) drop(); return }
        next.alpha = 0f
        next.animate().alpha(1f).setDuration(ms).setInterpolator(Screen.EASE_OUT)
            .apply { if (next.hasOverlappingRendering()) withLayer() }
            .withEndAction { while (childCount > 1 && getChildAt(0) !== next && indexOfChild(next) >= 0) drop() }.start()
    }

    fun each(run: (View) -> Unit) { for (i in 0 until childCount) run(getChildAt(i)) }

    private fun drop() {
        val last = getChildAt(0)
        last.animate().cancel()
        removeViewAt(0)
        letGo(last)
    }
}

/** What comes up over a title's page and takes the arrows: its story, its episodes, titles like it, or a person's titles. */
internal abstract class Stage(protected val look: SearchLook) : FrameLayout(look.screen) {
    /** How far down the middle of its first line is, in units: the page's clock goes there. */
    open val firstLine = FIRST_LINE

    /** The colour around the clock's digits; none on a black bar. */
    open val glow: Int? = null

    /** Puts the remote where it was here, or at the start. */
    abstract fun focus(): Boolean

    /** One step with the remote; false when there's nothing further that way: up and down then lead to the next page. */
    abstract fun step(code: Int): Boolean

    companion object { const val FIRST_LINE = 41 } // where the clock is on every other page
}

/**
 * A title's episodes or the titles like it, over the soft picture of whatever the remote is on.
 * With a [name] there's a black bar on top, for what passes below it. It has the title's logo at the left, and the page's
 * clock moves to its middle, at the right.
 */
@SuppressLint("ViewConstructor")
internal abstract class TitleStage(look: SearchLook, private val art: String?, name: String? = null, logo: String? = null) : Stage(look) {
    override val firstLine = if (name == null) FIRST_LINE else HEAD / 2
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
        if (name != null) addView(bar(name, logo), LayoutParams(-1, head))
    }

    private fun bar(name: String, logo: String?) = FrameLayout(look.screen).also { bar ->
        bar.setBackgroundColor(SearchLook.INK)
        val words = look.oneLine(name, 22).apply { gravity = Gravity.CENTER_VERTICAL; visibility = GONE }
        bar.addView(words, LayoutParams(look.of(600), -1).apply { leftMargin = inset })
        val picture = LogoView(look.screen, middle = true)
        bar.addView(picture, LayoutParams(look.of(230), look.of(LOGO_H), Gravity.CENTER_VERTICAL).apply { leftMargin = inset })
        Images.load(logo, picture, look.of(SearchLook.LOGO_W), urgent = true, look = SearchLook.lightLogo, failed = { words.visibility = VISIBLE })
    }

    private fun scene() = ImageView(look.screen).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        colorFilter = LightingColorFilter(0x949494, 0)
        alpha = 0f
    }

    /** The soft picture that the page opens over: it's there from the first moment. */
    fun behind(url: String?) {
        removeCallbacks(change)
        wanted = url ?: art
        show(atOnce = true)
    }

    /** The soft picture of what the remote is on, once it rests there a moment. */
    protected fun light(url: String?) {
        wanted = url ?: art
        removeCallbacks(change)
        postDelayed(change, 120)
    }

    private val change = Runnable { show(atOnce = false) }

    private fun show(atOnce: Boolean) {
        val url = wanted ?: return
        if (url == now.tag) return
        now.animate().cancel()
        val there = atOnce && Images.cached(url, SceneArt.SOFT_W, Images.blurred)
        before.animate().cancel()
        before.setImageDrawable(now.drawable.takeUnless { there })
        before.alpha = now.alpha
        now.alpha = if (there) SOFT else 0f
        Images.load(url, now, SceneArt.SOFT_W, orElse = art, urgent = true, look = Images.blurred) {
            if (there) return@load
            for ((view, to) in listOf(now to SOFT, before to 0f)) view.animate().alpha(to).setDuration(Screen.ART_MS).setInterpolator(Screen.EASE_OUT).start()
        }
    }

    companion object {
        const val HEAD = 60 // units
        private const val SOFT = .5f
        private const val LOGO_H = 36
    }
}

/**
 * A row of titles under [heading], as large as a title page's own rows: the one with the remote opens wide, with its logo
 * and story. Beside the heading is the title they belong to, as a round [icon].
 */
@SuppressLint("ViewConstructor")
internal class TitlesStage(
    look: SearchLook, art: String?, icon: String?, heading: String, titles: List<Meta>, onOpen: (Meta) -> Unit,
) : TitleStage(look, art) {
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
        behind(titles.firstOrNull()?.widePicture()) // the one that the remote will be on
    }

    override fun focus() = rows.focus()

    override fun step(code: Int) = code != KeyEvent.KEYCODE_DPAD_DOWN && rows.step(code)

    companion object {
        /** The pictures of the first three titles, each with its width: the first one's wide picture too. With them the page can open; the others come by themselves. */
        fun first(look: SearchLook, titles: List<Meta>): List<Pair<String, Int>> =
            listOfNotNull(titles.firstOrNull()?.widePicture()?.let { it to look.of(TALL) * 16 / 9 }) +
                titles.take(3).mapNotNull { largerPoster(it.poster) }.map { it to look.of(TALL) * 2 / 3 }

        private const val TALL = 330
        private const val CARDS = 131 // their top; as much stays free below them as above the heading
        private const val DROP = 51 // from the heading's top to theirs, with some air below the icon
        private const val ICON = 38
    }
}
