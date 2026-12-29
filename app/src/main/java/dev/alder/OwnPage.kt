package dev.alder

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.ImageView
import dev.alder.MainActivity.Item
import kotlin.math.roundToInt

/** What a page of the menu that shows itself asks of the screen it is on. */
internal interface PageHost {
    /** Gets the details that [item] doesn't have yet. */
    fun fill(item: Item)

    /** What a title is, as on its page, with up to so many [genres]. */
    fun facts(item: Item, genres: Int): String
    fun open(item: Item)

    /** OK is held on [item], in the row called [row] if it's in one. */
    fun hold(item: Item, row: String?)

    /** The page's colour is another one now. */
    fun colour(value: Int)
}

/** A page of the menu that takes the whole screen, and the remote as a whole: none of the main screen's rows show then. */
internal abstract class OwnPage(protected val look: SearchLook) : FrameLayout(look.screen) {
    /** There is something for the remote here. */
    abstract val filled: Boolean

    /** The remote can go to the page. */
    open val ready get() = filled

    /** The picture behind the page, for the glass of a menu over it. */
    abstract val picture: ImageView

    init {
        setBackgroundColor(SearchLook.INK)
        isFocusable = true
        noHighlight()
    }

    /** One step with the remote; false when there's nothing further that way. */
    abstract fun step(code: Int, held: Boolean): Boolean

    /** Back stays on the page if there's something to go back from. */
    open fun back(): Boolean = false

    /** Starts anew, with nothing on the page. */
    abstract fun clear()

    /** The page opens: what's on it comes up into its place. */
    abstract fun arrive()

    /** Whether the page is there to be seen. */
    open fun move(on: Boolean) {}

    /** The remote stays on the same view, so what's new there is read out by itself. */
    protected fun speak(words: String) {
        if (words.contentEquals(contentDescription ?: "")) return
        contentDescription = words
        if (isFocused) sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)
    }

    companion object {
        private const val DIGITS = .727f // their height in Inter, of the size of the letters

        /** How far down the middle of the clock's digits is: a page's first line shares it. */
        fun clockMiddle(look: SearchLook, clock: SoftClock) =
            look.screen.dp(Screen.CLOCK_TOP) + clock.paint.run { -fontMetrics.top - textSize * DIGITS / 2 }.roundToInt()

        fun clockLeft(look: SearchLook, clock: SoftClock) = look.width - look.screen.dp(Screen.PAD) - clock.paint.measureText("00:00").roundToInt()
    }
}

/** What a page with a sentence asks of the screen it is on. */
internal interface SayingHost : PageHost {
    /** The [word] is turned to another choice. */
    fun turn(word: String, to: Int)

    /** The word is as the viewer wants it, or it goes [back] to what it was. */
    fun turned(back: Boolean)

    /** The remote stays on [item]: its own page may well be next. */
    fun stays(item: Item)
}

/**
 * A page of titles below a sentence that says which ones they are ([Phrase]). Up from the titles makes it large, and its
 * words can be changed; Down or Back goes to the titles again. Behind it all is the picture of the title in use, far out
 * of focus.
 */
@SuppressLint("ViewConstructor")
internal abstract class SayingPage(look: SearchLook, protected open val host: SayingHost, clock: SoftClock, sizes: List<Float>, large: Float) : OwnPage(look) {
    private val behind = Melt(look, 500)
    protected val phrase = Phrase(look, sizes, clockMiddle(look, clock).toFloat(), large * look.of(960) / 960f, look.of(TURNING).toFloat(), clockLeft(look, clock))
    protected val top = FrameLayout(look.screen).apply { clipChildren = false }
    private val none = look.words("", 20, SearchLook.SOFT).apply { alpha = 0f }

    /** The remote is in the sentence, not with the titles. */
    protected var wording = false
        private set
    private var wantsDown = false
    private var scene: String? = null
    protected var held = false
        private set

    /** Other titles are on their way: those on the page are what was asked for before. */
    var waiting = false
        set(value) { field = value; if (!value && wantsDown) { wantsDown = false; if (wording && count > 0) toTitles() } }

    /** What is on the page is known, even if it's nothing. */
    protected var known = false

    /** How many titles there are. */
    protected abstract val count: Int
    val bare get() = count == 0

    /** A card says that the titles couldn't be loaded: then the page doesn't say that there are none. */
    var troubled = false
        set(value) { field = value; sayNone(); if (!value) phrase.alpha = 1f }

    /** The title that the remote is on, or was last. */
    protected abstract val item: Item?
    override val filled get() = known
    override val ready get() = phrase.word != null
    override var picture = ImageView(look.screen)
        protected set

    init {
        addView(behind, LayoutParams(-1, -1))
        setOnClickListener { press() }
        setOnLongClickListener { if (wording) press() else item?.let { host.hold(it, null) }; true }
    }

    // While the remote is on that card, no word looks as if it were in use.
    override fun onFocusChanged(gain: Boolean, direction: Int, from: android.graphics.Rect?) {
        super.onFocusChanged(gain, direction, from)
        if (troubled) phrase.animate().alpha(if (gain) 1f else .45f).setDuration(200).start()
    }

    /** What lies over the titles. */
    protected fun finish(noneTop: Int) {
        addView(none, LayoutParams(look.of(700), -2).apply { leftMargin = look.left; topMargin = look.of(noneTop) })
        top.addView(phrase, LayoutParams(-1, -1))
        addView(top, LayoutParams(-1, -1))
    }

    /** Brings the page in line with where the remote is. */
    protected abstract fun turn()

    /** One step among the titles; false when there's nothing further that way. */
    protected abstract fun go(code: Int): Boolean

    /** Back leads from the titles to the sentence, and from there to the menu. */
    protected open val wordsFirst get() = false

    /** What the sentence says. On a page that has just opened it comes in first, for the titles can take a moment. */
    fun say(words: List<Word>) {
        val first = phrase.word == null
        phrase.say(words, glide = isShown && !first)
        if (first && Entrance.moves()) Entrance.rise(phrase, look.of(Entrance.TAB))
        tell()
    }

    /** What to say when there are no titles. */
    fun none(words: String) { none.text = words }

    /** Titles came in, or none did. */
    protected fun came() {
        known = true
        if (count == 0 && !wording) toWords()
        sayNone()
        waiting = false
    }

    private fun sayNone() { none.animate().alpha(if (known && count == 0 && !troubled) 1f else 0f).setDuration(200).start() }

    private fun press() {
        when {
            phrase.form == Phrase.Form.ROLL -> { phrase.turn(false); host.turned(back = false); tell() }
            wording -> { phrase.turn(true); turn(); tell() }
            else -> item?.let(host::open)
        }
    }

    override fun step(code: Int, held: Boolean): Boolean {
        this.held = held
        if (phrase.form == Phrase.Form.ROLL) {
            val by = when (code) { KeyEvent.KEYCODE_DPAD_UP -> -1; KeyEvent.KEYCODE_DPAD_DOWN -> 1; else -> return true }
            phrase.next(by)?.let { host.turn(phrase.word!!.id, it); tell() }
            return true
        }
        if (!wording) {
            if (go(code)) return true
            // A held Up stops at the first titles: the sentence takes a press of its own.
            if (code != KeyEvent.KEYCODE_DPAD_UP) return false
            if (!held) toWords()
            return true
        }
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (!phrase.move(-1)) return false
            KeyEvent.KEYCODE_DPAD_RIGHT -> phrase.move(1)
            KeyEvent.KEYCODE_DPAD_UP -> if (!phrase.up()) return false
            else -> if (bare && !waiting) return false else down()
        }
        tell()
        return true
    }

    private fun down() { if (waiting) wantsDown = true else if (count > 0) toTitles() }

    private fun toWords() { wording = true; phrase.grow(true); turn(); tell() }
    private fun toTitles() { wording = false; phrase.grow(false); turn(); tell() }

    override fun back(): Boolean {
        if (phrase.form == Phrase.Form.ROLL) { phrase.turn(false); host.turned(back = true); turn(); tell(); return true }
        if (!wording) return wordsFirst.also { if (it) toWords() }
        if (count == 0 || wordsFirst) return false
        down()
        return true
    }

    protected fun tell() = speak(if (wording) phrase.said else item?.let { listOf(it.name, host.facts(it, GENRES)).filter(String::isNotEmpty).joinToString(", ") } ?: phrase.said)

    /** Once the remote is on another title: what goes with it, a moment later. */
    protected fun rest() {
        removeCallbacks(rests); removeCallbacks(stays)
        postDelayed(rests, if (held) 300 else 140)
        postDelayed(stays, 450)
    }

    private val rests = Runnable { item?.let(::rested) }
    private val stays = Runnable { if (!wording) item?.let(host::stays) }

    /** The remote rests on [item], or it's the one that the page takes its look from. */
    protected abstract fun rested(item: Item)

    /** The page opens over the [picture] of the page before, darkened at first and then out of focus, until it has titles of its own. A [soft] one is both already. */
    fun open(picture: Drawable, url: String?, soft: Boolean) {
        behind.show(ImageView(look.screen).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageDrawable(picture.constantState?.newDrawable(resources) ?: picture)
            if (!soft) setColorFilter(SceneArt.HAZE_INK)
        }, atOnce = true)
        if (soft) scene = url else scene(url, null)
    }

    /** The page takes on the look of a title: its [art], or [orElse]. */
    protected fun scene(art: String?, orElse: String?, colour: (Int) -> Unit = {}) {
        val url = art ?: orElse
        if (url == null || url == scene) return
        scene = url
        val view = ImageView(look.screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        Images.load(url, view, SceneArt.HAZE_W, orElse = orElse, urgent = true, look = SceneArt.haze) {
            if (scene != url) return@load
            behind.show(view)
            picture = view
            val own = SceneArt.colorOf(view) ?: return@load
            phrase.tint(own)
            colour(own)
            host.colour(mix(SearchLook.INK, own, .5f))
        }
    }

    override fun clear() {
        wording = false
        wantsDown = false
        waiting = false
        known = false
        scene = null
        removeCallbacks(rests); removeCallbacks(stays)
        phrase.clear()
        letGo(behind)
        behind.removeAllViews()
        none.animate().cancel()
        none.alpha = 0f
        contentDescription = null
    }

    protected companion object { // units
        const val TURNING = 172 // the middle of the open word
    }
}

/** A soft shape in a colour, around something with round corners: its shadow, or its light. Made once for things as wide for their height as [shape] says. */
internal class Halo(private val shape: Float) {
    private val soft: Bitmap by lazy {
        val high = 72; val wide = (high * shape).roundToInt()
        Bitmap.createBitmap(wide + 2 * ROOM, high + 2 * ROOM, Bitmap.Config.ALPHA_8).also {
            Canvas(it).drawRoundRect(ROOM.toFloat(), ROOM.toFloat(), (wide + ROOM).toFloat(), (high + ROOM).toFloat(), 4f, 4f, Paint(Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(ROOM * .8f, BlurMaskFilter.Blur.NORMAL) })
        }
    }
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val place = RectF()

    /** Around what is [wide] by [high] at [x] and [y]. */
    fun draw(canvas: Canvas, x: Float, y: Float, wide: Float, high: Float, colour: Int, alpha: Float) {
        val beside = high * ROOM / 72
        place.set(x - beside, y - beside, x + wide + beside, y + high + beside)
        paint.color = colour
        paint.alpha = (alpha * 255).roundToInt()
        canvas.drawBitmap(soft, null, place, paint)
    }

    private companion object { const val ROOM = 16 }
}
