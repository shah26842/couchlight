package dev.alder

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.util.TypedValue
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextClock
import android.widget.TextView

/**
 * The clock at the top right of a page. Over a picture, the page's own colour follows the shape of the digits and fades
 * right after them, so they read on a bright sky without a patch behind them.
 */
@SuppressLint("ViewConstructor")
internal class SoftClock(private val screen: Screen) : TextClock(screen) {
    /** The colour around the digits; null for none. */
    var glow: Int? = null
        set(value) { if (field != value) { field = value; invalidate() } }

    init {
        format12Hour = Screen.TIME
        format24Hour = Screen.TIME
        typeface = screen.text("", Screen.BODY).typeface
        textSize = Screen.BODY
        setTextColor(Screen.TEXT)
        setPadding(screen.dp(ROOM), screen.dp(ROOM), screen.dp(ROOM), screen.dp(ROOM)) // a view can't draw past its edges
        setShadowLayer(screen.dp(WIDE).toFloat(), 0f, 0f, 0) // only makes room; onDraw sets the real ones
    }

    fun place() = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
        topMargin = screen.dp(Screen.CLOCK_TOP - ROOM); rightMargin = screen.dp(Screen.PAD - ROOM)
    }

    override fun onDraw(canvas: Canvas) {
        softly(paint, glow, screen::dp) { super.onDraw(canvas) }
    }

    companion object { // dp
        const val ROOM = 12
        const val WIDE = 8
        const val CLOSE = 4

        /** Draws words with [glow] around their shape: a wide faint one, then a close one, twice as dense, that keeps the edge of each letter clear. */
        fun softly(paint: Paint, glow: Int?, dp: (Int) -> Int, draw: () -> Unit) {
            glow?.let { for ((radius, alpha) in listOf(WIDE to 0xCC, CLOSE to 0xFF, CLOSE to 0xFF)) {
                paint.setShadowLayer(dp(radius).toFloat(), 0f, 0f, (alpha shl 24) or (it and 0xFFFFFF))
                draw()
            } }
            paint.clearShadowLayer()
            draw()
        }
    }
}

/** One quiet line over a picture, with the page's colour around its letters as the clock has it. */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
internal class SoftWords(private val look: SearchLook, size: Number) : TextView(look.screen) {
    val room = look.of(SoftClock.ROOM) // around the words: a view can't draw past its edges

    /** The colour of the page; the words are a light shade of it, less bright than what the page is about. */
    var glow: Int? = null
        set(value) { field = value; setTextColor(quiet(value)) }

    init {
        typeface = look.words("", size).typeface
        setTextSize(TypedValue.COMPLEX_UNIT_PX, look.of(size).toFloat())
        includeFontPadding = false
        setSingleLine()
        setPadding(room, room, room, room)
        setShadowLayer(look.of(SoftClock.WIDE).toFloat(), 0f, 0f, 0) // only makes room; onDraw sets the real ones
        setTextColor(quiet(null))
    }

    override fun onDraw(canvas: Canvas) = SoftClock.softly(paint, glow, look::of) { super.onDraw(canvas) }

    companion object {
        /** Not see-through: the words are drawn a few times over each other. */
        fun quiet(page: Int?) = mix(page ?: SearchLook.INK, SearchLook.LIGHT, .72f)
    }
}
