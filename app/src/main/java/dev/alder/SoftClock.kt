package dev.alder

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextClock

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
        format12Hour = "h:mm a"
        format24Hour = "HH:mm"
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
        // A wide faint one, then a close one, twice as dense, that keeps the edge of each digit clear.
        glow?.let { for ((radius, alpha) in listOf(WIDE to 0xCC, CLOSE to 0xFF, CLOSE to 0xFF)) {
            paint.setShadowLayer(screen.dp(radius).toFloat(), 0f, 0f, (alpha shl 24) or (it and 0xFFFFFF))
            super.onDraw(canvas)
        } }
        paint.clearShadowLayer()
        super.onDraw(canvas)
    }

    private companion object { // dp
        const val ROOM = 12
        const val WIDE = 8
        const val CLOSE = 4
    }
}
