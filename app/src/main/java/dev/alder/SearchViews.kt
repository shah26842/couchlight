package dev.alder

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.sin

/**
 * The look of the search page. Its three screens fill the TV edge to edge, so sizes are in 960ths of the screen's width
 * instead of dp: they stay in place at every Text and poster size.
 */
internal class SearchLook(val screen: Screen) {
    private val metrics = screen.resources.displayMetrics
    private val unit = minOf(metrics.widthPixels / 960f, metrics.heightPixels / 540f)

    /** Where the page starts: right of the menu's icons, whose size does follow the setting. */
    val left = screen.dp(SideMenu.EDGE)

    /** How far left of the page a row still shows, for the end of the previous card. */
    val peek = left - screen.dp(SideMenu.CUT)
    val width = metrics.widthPixels
    val height = metrics.heightPixels

    fun of(size: Number) = (size.toFloat() * unit).roundToInt()

    fun words(value: String, size: Number, color: Int = LIGHT, bold: Boolean = true): TextView = screen.text(value, 1f, bold, color).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, size.toFloat() * unit)
        includeFontPadding = false
    }

    fun oneLine(value: String, size: Number, color: Int = LIGHT, bold: Boolean = true) = words(value, size, color, bold).apply {
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
    }

    fun face(color: Int, radius: Number) = GradientDrawable().apply { setColor(color); cornerRadius = of(radius).toFloat() }

    fun round(view: View, radius: Number, width: () -> Int = { view.width }) {
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) = outline.setRoundRect(0, 0, width(), v.height, of(radius).toFloat())
        }
        view.clipToOutline = true
    }

    companion object {
        const val INK = 0xFF0B0A09.toInt()
        const val LIGHT = 0xFFFBF7F0.toInt()
        const val SOFT = 0xBDFBF7F0.toInt()
        const val WARM = 0xFFFFD79A.toInt()
        const val EMPTY_CARD = 0xFF1B1917.toInt()
        const val GLIDE_MS = 320L
        const val LOGO_W = 380 // units: every page has a title's logo made for this width, so the next one finds it in memory
        const val TURN_MS = 420L // from one page to the one above or below it
        const val STANDS_MS = 2_000L // a picture stands still this long before it slowly begins to move
        const val BEHIND = 0.4f // how much of the way the picture of the page above goes along
        val GLIDE = PathInterpolator(0.2f, 0.75f, 0.2f, 1f)

        /** At one speed, but gently from a standstill. */
        val SET_OFF = android.view.animation.Interpolator { setOff(it) }

        /**
         * A logo without the empty space around it, which would push it away from what it stands in line with. One drawn
         * for a light page (black, dark blue) turns white: these pages are dark.
         */
        val lightLogo = Images.Look(LOGO) { whole ->
            val src = trimmed(whole)
            if (!isDarkLogo(samplePixels(src, 32, 16) ?: intArrayOf())) src.toGpu() else Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888).also {
                Canvas(it).drawBitmap(src, null, Rect(0, 0, src.width, src.height), Paint().apply { colorFilter = PorterDuffColorFilter(LIGHT, PorterDuff.Mode.SRC_IN) })
                src.recycle()
            }.toGpu()
        }

        private fun trimmed(src: Bitmap): Bitmap {
            val pixels = IntArray(src.width * src.height).also { src.getPixels(it, 0, src.width, 0, 0, src.width, src.height) }
            val (left, top, right, bottom) = drawnPart(pixels, src.width) ?: return src
            return Bitmap.createBitmap(src, left, top, right - left, bottom - top).also { if (it !== src) src.recycle() }
        }
    }
}

/** Where a picture with see-through edges has something to see: left, top, right and bottom; null when it's nowhere. */
internal fun drawnPart(pixels: IntArray, width: Int): IntArray? {
    var left = width; var top = -1; var right = 0; var bottom = 0
    for (i in pixels.indices) if (pixels[i] ushr 24 > 40) {
        val x = i % width; val y = i / width
        if (top < 0) top = y
        bottom = y + 1
        if (x < left) left = x
        if (x >= right) right = x + 1
    }
    return if (top < 0) null else intArrayOf(left, top, right, bottom)
}

/** Whether a logo can't be seen on a dark page. One with bright or coloured parts can, and keeps its own colours. */
internal fun isDarkLogo(pixels: IntArray): Boolean {
    val dots = pixels.filter { it ushr 24 > 128 }
    if (dots.isEmpty()) return false
    fun light(p: Int) = (p shr 16 and 255) * 0.2126 + (p shr 8 and 255) * 0.7152 + (p and 255) * 0.0722
    return dots.sumOf(::light) / dots.size < 70 && dots.count { maxOf(it shr 16 and 255, it shr 8 and 255, it and 255) > 140 } < dots.size * 0.12
}

/** The wide picture of a title, with whatever stands in for it when there is none. */
internal fun Meta.widePicture() = background ?: Images.backgroundFor(id) ?: poster

/**
 * A title's logo at the left of its box or [centred] in it, as large as fits. It stands on the words below it, or in the
 * [middle] of a bar.
 */
@SuppressLint("ViewConstructor")
internal class LogoView(screen: Screen, private val middle: Boolean = false, private val centred: Boolean = false) : ImageView(screen) {
    override fun onDraw(canvas: Canvas) {
        val d = drawable?.takeIf { it.intrinsicWidth > 0 && it.intrinsicHeight > 0 } ?: return
        val shape = d.intrinsicWidth / d.intrinsicHeight.toFloat()
        val w = minOf(width.toFloat(), height * shape)
        val foot = if (middle) (height + w / shape) / 2 else height.toFloat()
        val left = if (centred) (width - w) / 2 else 0f
        d.setBounds(left.roundToInt(), (foot - w / shape).roundToInt(), (left + w).roundToInt(), foot.roundToInt())
        d.draw(canvas)
    }
}

private fun kindAndYear(screen: Screen, meta: Meta) =
    listOfNotNull(screen.getString(if (meta.type == "series") R.string.kind_show else R.string.kind_movie), meta.year?.take(4)).joinToString("  ·  ")

/** Beside what was searched for: a magnifying glass, or a coloured spark when the titles come from Gemini. */
@SuppressLint("ViewConstructor")
internal class AnsweredBy(private val look: SearchLook) : View(look.screen) {
    private val glass = look.screen.getDrawable(R.drawable.ic_search)?.mutate()?.apply { setTint(0xCCFBF7F0.toInt()) }
    private val spark = Paint(Paint.ANTI_ALIAS_FLAG)
    private val star = android.graphics.Path()
    private var gemini = false

    init { contentDescription = look.screen.getString(R.string.nav_search) }

    fun show(gemini: Boolean) {
        if (gemini == this.gemini) return
        this.gemini = gemini
        contentDescription = look.screen.getString(if (gemini) R.string.gemini else R.string.nav_search)
        invalidate()
        animate().cancel()
        scaleX = 1f; scaleY = 1f; rotation = 0f
        if (!gemini) return
        scaleX = .3f; scaleY = .3f; rotation = -90f
        animate().scaleX(1f).scaleY(1f).rotation(0f).setDuration(SearchLook.GLIDE_MS).setInterpolator(SearchLook.GLIDE).start()
    }

    /** Four points with hollow sides between them. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val s = minOf(w, h).toFloat()
        val near = .5f - .035f; val far = .5f + .035f
        star.reset()
        star.moveTo(.5f * s, 0f)
        star.cubicTo(far * s, .29f * s, .71f * s, near * s, s, .5f * s)
        star.cubicTo(.71f * s, far * s, far * s, .71f * s, .5f * s, s)
        star.cubicTo(near * s, .71f * s, .29f * s, far * s, 0f, .5f * s)
        star.cubicTo(.29f * s, near * s, near * s, .29f * s, .5f * s, 0f)
        star.close()
        spark.shader = android.graphics.LinearGradient(0f, s * .8f, s * .9f, s * .1f, intArrayOf(0xFF6FA8FF.toInt(), 0xFFB79BFF.toInt(), 0xFFFF9FB2.toInt()), null, android.graphics.Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        if (gemini) canvas.drawPath(star, spark)
        else glass?.run { setBounds(0, 0, width, height); draw(canvas) }
    }
}

/** Speak and Type, side by side at the top of every search screen. */
@SuppressLint("ViewConstructor")
internal class ModeSwitch(private val look: SearchLook, onSpeak: () -> Unit, onType: () -> Unit) : LinearLayout(look.screen) {
    val speak: View = part(R.string.search_speak, R.drawable.ic_mic, onSpeak)
    val type: View = part(R.string.search_type, R.drawable.ic_keyboard, onType)

    /** The mode in use: it stays marked while the remote is elsewhere. */
    var here: View = speak
        set(value) { field = value; style() }

    init {
        setPadding(look.of(3), look.of(3), look.of(3), look.of(3))
        background = look.face(0x1FFFFFFF, 19)
        for (view in listOf(speak, type)) addView(view, LayoutParams(-2, look.of(32)))
        style()
    }

    private fun part(name: Int, icon: Int, run: () -> Unit): TextView = look.oneLine(look.screen.getString(name), 14).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(look.of(12), 0, look.of(15), 0)
        compoundDrawablePadding = look.of(7)
        setCompoundDrawablesRelative(look.screen.getDrawable(icon)?.mutate()?.apply { setBounds(0, 0, look.of(16), look.of(16)) }, null, null, null)
        background = look.face(0, 16)
        isFocusable = true
        setOnFocusChangeListener { _, _ -> style() }
        setOnClickListener { run() }
    }

    private fun style() = listOf(speak, type).forEach { view ->
        view as TextView
        val color = if (view.isFocused) SearchLook.INK else SearchLook.LIGHT
        view.setTextColor(color)
        view.compoundDrawableTintList = ColorStateList.valueOf(color)
        (view.background as GradientDrawable).setColor(if (view.isFocused) SearchLook.LIGHT else if (view === here) 0x33FFFFFF else 0)
    }
}

/** Popular posters, tilted, drifting slowly behind the Speak screen. */
@SuppressLint("ViewConstructor")
internal class PosterWall(private val look: SearchLook) : FrameLayout(look.screen) {
    private val wall = FrameLayout(look.screen)
    private var drift: ObjectAnimator? = null
    private var shown = false

    init {
        val w = look.of(130.4)
        val h = look.of(192)
        val gap = look.of(12)
        repeat(COLUMNS * ROWS) { i ->
            wall.addView(ImageView(look.screen).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                look.round(this, 9)
                alpha = 0f
            }, LayoutParams(w, h).apply { leftMargin = (i % COLUMNS) * (w + gap); topMargin = (i / COLUMNS) * (h + gap) })
        }
        // One picture for the GPU to move, instead of 25 rounded ones in every frame.
        wall.setLayerType(LAYER_TYPE_HARDWARE, null)
        wall.rotation = -9f
        addView(wall, LayoutParams((w + gap) * COLUMNS, (h + gap) * ROWS).apply { leftMargin = look.of(425); topMargin = -look.of(95) })
        addView(ImageView(look.screen).apply { setImageBitmap(shades()); scaleType = ImageView.ScaleType.FIT_XY }, LayoutParams(-1, -1))
    }

    /** The dark towards the words and the edges, painted once: three full-screen gradients in every frame cost too much. */
    private fun shades(): Bitmap {
        val w = 480
        val h = 270
        fun ink(alpha: Float) = ((alpha * 255).roundToInt() shl 24) or (SearchLook.INK and 0xFFFFFF)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { out ->
            val canvas = Canvas(out)
            val paint = Paint(Paint.DITHER_FLAG)
            for (shade in listOf(
                LinearGradient(0f, 0f, w.toFloat(), 0f, intArrayOf(ink(1f), ink(1f), ink(.72f), ink(.25f)), floatArrayOf(0f, .42f, .62f, 1f), Shader.TileMode.CLAMP),
                LinearGradient(0f, 0f, 0f, h * .22f, ink(.85f), ink(0f), Shader.TileMode.CLAMP),
                LinearGradient(0f, h.toFloat(), 0f, h * .52f, intArrayOf(ink(1f), ink(1f), ink(0f)), floatArrayOf(0f, .12f, 1f), Shader.TileMode.CLAMP),
            )) canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint.apply { shader = shade })
        }
    }

    fun show(posters: List<String>) {
        if (shown || posters.isEmpty()) return
        shown = true
        repeat(wall.childCount) { i ->
            val picture = wall.getChildAt(i) as ImageView
            Images.load(posters[i % posters.size], picture, look.of(130.4)) {
                if (picture.alpha < 1f) picture.animate().alpha(1f).setDuration(Screen.FOCUS_MS).setInterpolator(Screen.EASE_OUT).start()
            }
            if (picture.drawable != null) { picture.animate().cancel(); picture.alpha = 1f } // it was in memory
        }
    }

    fun drift(on: Boolean) {
        val moving = drift ?: ObjectAnimator.ofFloat(wall, View.TRANSLATION_Y, 0f, -look.of(95).toFloat()).apply {
            duration = 50_000
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            drift = this
        }
        when {
            !on -> moving.pause()
            android.os.Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled() -> Unit
            moving.isPaused -> moving.resume()
            !moving.isStarted -> moving.start()
        }
    }

    override fun onDetachedFromWindow() {
        drift?.cancel()
        super.onDetachedFromWindow()
    }

    private companion object { const val COLUMNS = 5; const val ROWS = 5 }
}

/** The light that goes to and fro along a row of dots while something is looked up: where it is, 0 to 1, and how fast it goes. */
internal class Seeker {
    var at = 0f; private set
    private var pace = 0f
    private var since = 0.0

    /** [start] when it isn't seen yet: it sets out from the left. */
    fun move(start: Boolean) {
        val now = System.nanoTime() / 1e9
        if (start) since = now
        val turn = (now - since) / SWEEP * PI
        at = (.5 - .5 * cos(turn)).toFloat()
        pace = sin(turn).toFloat()
    }

    /** How much of the light falls on the dot at [place], 0 to 1. It draws a tail behind it, longer the faster it goes. */
    fun on(place: Float): Float {
        val ahead = (place - at) * if (pace < 0) -1 else 1
        val reach = if (ahead > 0) .03f else .03f + .16f * abs(pace)
        return exp(-(ahead / reach) * (ahead / reach))
    }

    private companion object { const val SWEEP = 1.3 } // seconds from one end to the other
}

/**
 * The light along the bottom edge and the dots in it. While the microphone comes on the dots are dim, and two lights run from the
 * ends to the middle. From there the waves grow that follow the voice, and then one light goes along the dots while it looks.
 */
@SuppressLint("ViewConstructor")
internal class VoiceLight(private val look: SearchLook, private val barsLeft: Int) : View(look.screen) {
    enum class State { STILL, WAKING, LISTENING, FINDING }

    var state = State.STILL
        set(value) {
            if (value != field && value == State.WAKING) woke = System.nanoTime()
            field = value
            if (value != State.LISTENING) level = 0f
            invalidate()
        }

    /** How loud the voice is, 0 to 1. */
    var level = 0f

    private var shown = 0f // follows [level] smoothly
    private var strength = 0f // of the waves; follows [state]
    private var seeking = 0f // how far the dots have turned from waves to the travelling light
    private var waking = 0f // and to the two that run to the middle
    private var woke = 0L
    private val seeker = Seeker()
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SearchLook.WARM }
    private val glow = Paint(Paint.DITHER_FLAG)
    private val box = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        glow.shader = RadialGradient(0f, 0f, 1f, intArrayOf(0xFFFFBE69.toInt(), 0x33FF9646, 0x00FF9646), floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        shown += (level - shown) * .25f
        val want = if (state == State.LISTENING) .45f + .55f * shown else 0f
        strength += (want - strength) * .15f
        seeker.move(start = seeking < .01f)
        seeking += ((if (state == State.FINDING) 1f else 0f) - seeking) * .1f
        waking += ((if (state == State.WAKING) 1f else 0f) - waking) * .3f

        // The glow is under the voice, or goes along with the light that looks.
        canvas.save()
        canvas.translate(width * (.5f + (.12f + .76f * seeker.at - .5f) * seeking), height - look.of(15).toFloat())
        canvas.scale(width * (.5f - .14f * seeking), look.of(225).toFloat())
        glow.alpha = (255 * (.22f + .4f * strength + .16f * seeking - .14f * waking)).roundToInt()
        canvas.drawRect(-1f, -1f, 1f, 1f, glow)
        canvas.restore()

        val time = System.nanoTime() / 1e9
        val from = barsLeft.toFloat()
        val each = (width - look.of(48) - from) / BARS
        val middle = height - look.of(58).toFloat()
        val runs = 1 - ((System.nanoTime() - woke) / 1e9 / GATHER % 1).toFloat() // how far from the middle the two are, 0 to 1
        for (i in 0 until BARS) {
            val wave = abs(sin(i * .55 + time * 5.1) * .6 + sin(i * 1.31 + 1 - time * 3.7) * .4)
            val tall = look.of(5) + look.of(68) * strength * wave.toFloat() * sin((i + .5) / BARS * PI).toFloat()
            val away = (abs(i / (BARS - 1f) * 2 - 1) - runs) / (if (abs(i / (BARS - 1f) * 2 - 1) < runs) .05f else .22f) // each draws a tail
            val lit = maxOf(seeker.on(i / (BARS - 1f)) * seeking, exp(-away * away) * waking * .8f)
            val more = look.of(4.5) * lit / 2 // a lit dot is larger, and hops
            val hop = look.of(13) * lit
            bar.alpha = (255 * (1 - .68f * maxOf(seeking, waking) * (1 - lit))).roundToInt().coerceIn(0, 255)
            box.set(from + i * each - more, middle - tall / 2 - more - hop, from + i * each + look.of(4.5) + more, middle + tall / 2 + more - hop)
            canvas.drawRoundRect(box, look.of(2.5) + more, look.of(2.5) + more, bar)
        }
        if (isShown && (state != State.STILL || strength > .01f || seeking > .01f || waking > .01f)) postInvalidateOnAnimation()
    }

    private companion object {
        const val BARS = 76
        const val GATHER = .9 // seconds from the ends to the middle
    }
}

/** What's typed, in the letters of the name it leads to, with the rest of that name ahead of the caret. */
@SuppressLint("ViewConstructor")
internal class TypedLine(private val look: SearchLook) : View(look.screen) {
    private var typed = ""
    private var ahead = ""
    private val paint = Paint(look.words("", 52).paint).apply { letterSpacing = -.034f }
    private val caret = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SearchLook.WARM }

    fun show(typed: String, ahead: String) {
        if (typed == this.typed && ahead == this.ahead) return
        this.typed = typed
        this.ahead = ahead
        contentDescription = typed + ahead
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val base = height / 2f - (paint.ascent() + paint.descent()) / 2
        val typedWidth = paint.measureText(typed)
        val room = width * .8f
        val from = if (typedWidth > room) room - typedWidth else 0f // a long one slides left, so its end stays in view
        paint.color = SearchLook.LIGHT
        canvas.drawText(typed, from, base, paint)
        val at = from + typedWidth + look.of(4)
        val half = look.of(24)
        canvas.drawRoundRect(at, height / 2f - half, at + look.of(3), height / 2f + half, look.of(1.5).toFloat(), look.of(1.5).toFloat(), caret)
        paint.color = 0x80FBF7F0.toInt()
        canvas.drawText(ahead, at + look.of(7), base, paint)
    }
}

/** The predicted titles above the keyboard. The eight cards stay and only change what they show, so typing never blinks. */
@SuppressLint("ViewConstructor")
internal class NameCards(private val look: SearchLook, private val onFocus: (Meta) -> Unit, private val onOpen: (Meta) -> Unit) : FrameLayout(look.screen) {
    private val strip = FrameLayout(look.screen)
    private val step = look.of(W + GAP)
    private val cards = List(COUNT) { Card(it) }
    var titles = emptyList<Meta>()
        private set
    private val inset = look.left - look.peek

    init {
        cards.forEachIndexed { i, card ->
            strip.addView(card, LayoutParams(look.of(W), -1).apply { leftMargin = look.peek + i * step })
        }
        strip.clipChildren = false
        addView(strip, LayoutParams(look.peek + COUNT * step, -1).apply { leftMargin = 0 })
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { clipBounds = Rect(0, 0, w, h) }

    fun place() = LayoutParams(look.width - inset, look.of(166)).apply { leftMargin = inset; topMargin = look.of(152 - ROOM) }

    /** Where the remote was last, or the first one. False when there's no title. */
    fun focus(): Boolean = titles.isNotEmpty() && cards[at.coerceAtMost(titles.lastIndex)].requestFocus()

    private var at = 0

    fun show(list: List<Meta>) {
        val same = titles.map { it.id } == list.take(COUNT).map { it.id }
        titles = list.take(COUNT)
        cards.forEachIndexed { i, card -> card.show(titles.getOrNull(i)) }
        if (!same && !hasFocus()) { at = 0; slide() }
    }

    /** One card left or right; false at the first one, going left. */
    fun step(by: Int): Boolean {
        val to = cards.indexOfFirst { it.isFocused } + by
        if (to < 0) return false
        if (to <= titles.lastIndex) cards[to].requestFocus()
        return true
    }

    private fun slide() {
        val most = (titles.size * step - (look.width - look.left - look.of(36))).coerceAtLeast(0)
        strip.animate().translationX(-(at * step).coerceAtMost(most).toFloat()).setDuration(SearchLook.GLIDE_MS).setInterpolator(SearchLook.GLIDE).start()
    }

    private inner class Card(index: Int) : FrameLayout(look.screen) {
        private var meta: Meta? = null
        private val ring = View(look.screen).apply { background = look.face(SearchLook.LIGHT, 12); visibility = INVISIBLE }
        private val picture = ImageView(look.screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private val face = FrameLayout(look.screen)
        private val logo = LogoView(look.screen)
        private val name = look.oneLine("", 13.5)
        private val kind = look.oneLine("", 12, 0xCCFBF7F0.toInt(), bold = false)

        init {
            isFocusable = true
            visibility = INVISIBLE
            clipChildren = false
            val r = look.of(2.5)
            addView(ring, LayoutParams(look.of(W) + 2 * r, look.of(H) + 2 * r).apply { leftMargin = -r; topMargin = look.of(ROOM) - r })
            addView(face.apply {
                setBackgroundColor(SearchLook.EMPTY_CARD)
                look.round(this, 10)
                addView(picture, LayoutParams(-1, -1))
                addView(View(look.screen).apply {
                    background = GradientDrawable(GradientDrawable.Orientation.BL_TR, intArrayOf(0xD1000000.toInt(), 0x1A000000, 0x1A000000))
                }, LayoutParams(-1, -1))
                addView(logo, LayoutParams(look.of(107), look.of(44), Gravity.BOTTOM).apply { leftMargin = look.of(11); bottomMargin = look.of(9) })
            }, LayoutParams(look.of(W), look.of(H)).apply { topMargin = look.of(ROOM) })
            addView(name, LayoutParams(-1, look.of(16)).apply { topMargin = look.of(ROOM + H + 6) })
            addView(kind, LayoutParams(-1, look.of(15)).apply { topMargin = look.of(ROOM + H + 22) })
            setOnFocusChangeListener { _, has ->
                ring.visibility = if (has) VISIBLE else INVISIBLE
                if (has) { at = index; slide(); meta?.let(onFocus) }
            }
            setOnClickListener { meta?.let(onOpen) }
        }

        fun show(next: Meta?) {
            if (next == null) { meta = null; visibility = INVISIBLE; return }
            visibility = VISIBLE
            if (meta?.id == next.id && meta?.type == next.type) return
            meta = next
            name.text = next.name
            kind.text = kindAndYear(look.screen, next)
            contentDescription = "${next.name}, ${kind.text}"
            face.markWatched(look, next.type, next.id, 20, 8)
            Images.load(next.widePicture(), picture, look.of(W), orElse = next.poster)
            Images.load(next.logo ?: Images.logoFor(next.id), logo, look.of(107), look = SearchLook.lightLogo)
            if (isFocused) onFocus(next)
        }
    }

    private companion object {
        const val COUNT = 8
        const val W = 212
        const val H = 119
        const val GAP = 12
        const val ROOM = 6 // above the cards, for the ring
    }
}

/** Three rows of letters, with the other keys beside them, on one panel. */
@SuppressLint("ViewConstructor")
internal class SearchKeys(
    private val look: SearchLook, private val onLetter: (Char) -> Unit, onDelete: () -> Unit, onClear: () -> Unit, onShowAll: () -> Unit,
) : FrameLayout(look.screen) {
    private inner class Key(val view: TextView, val column: Int, val span: Int, val letter: Char?, val rest: Int)

    private val wide = look.width - look.left - look.of(48)
    private val scale = wide / look.of(840).toFloat() // a bigger menu leaves less room
    private val glow = View(look.screen).apply {
        background = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = look.of(48).toFloat()
            colors = intArrayOf(0x99FFD79A.toInt(), 0x00FFD79A)
        }
        visibility = INVISIBLE
    }
    private var digits = false
    private var likely = emptySet<Char>()
    private var row = 0
    private var column = 0
    private val numbers: TextView
    private val rows: List<List<Key>>

    init {
        clipChildren = false
        background = look.face(0x17FFFFFF, 20)
        addView(glow, LayoutParams(look.of(96), look.of(96)))
        val delete = key(0, 10, 1, "", R.drawable.ic_backspace) { onDelete() }.apply {
            view.contentDescription = look.screen.getString(R.string.search_delete)
            view.setOnLongClickListener { onClear(); true }
        }
        val signs = key(0, 11, 1, "123") { switchDigits() }
        numbers = signs.view
        val space = key(1, 10, 2, look.screen.getString(R.string.search_space), letter = ' ') { onLetter(' ') }
        rows = listOf(
            letters(0) + delete + signs,
            letters(1) + space,
            letters(2) + key(2, 10, 2, look.screen.getString(R.string.search_show_all), rest = 0x3DFFD79A) { onShowAll() },
        )
        rows.flatten().forEach(::style)
    }

    fun place() = LayoutParams(wide, look.of(186)).apply { leftMargin = look.left; topMargin = look.of(320) }

    private fun letters(row: Int) = LETTERS[row].mapIndexed { i, c -> key(row, i, 1, c.toString(), letter = c) { onLetter(shown(row, i)) } }

    private fun shown(row: Int, column: Int) = (if (digits) SIGNS else LETTERS)[row][column]

    private fun key(row: Int, column: Int, span: Int, label: String, icon: Int = 0, letter: Char? = null, rest: Int = 0x1AFFFFFF, run: () -> Unit): Key {
        val side = column > 9
        val w = look.of(if (!side) 53 else if (span > 1) 224 else 109)
        val x = look.of(9 + 3) + if (side) look.of(590) + (column - 10) * look.of(115) else column * look.of(59)
        val view = look.oneLine(label, if (label.length > 1) 14.5 else 23).apply {
            gravity = Gravity.CENTER
            isFocusable = true
            background = look.face(0, 13)
            if (icon != 0) {
                val size = look.of(19)
                setCompoundDrawablesRelative(look.screen.getDrawable(icon)?.mutate()?.apply { setBounds(0, 0, size, size) }, null, null, null)
                compoundDrawablePadding = if (label.isEmpty()) 0 else look.of(7)
                // The icon and its word sit together in the middle of the key, not the icon at its edge.
                val words = if (label.isEmpty()) 0f else paint.measureText(label) + compoundDrawablePadding
                gravity = Gravity.CENTER_VERTICAL
                setPadding(((w * scale - size - words) / 2).toInt().coerceAtLeast(look.of(6)), 0, 0, 0)
            }
        }
        val key = Key(view, column, span, letter, if (side) rest else 0)
        view.setOnFocusChangeListener { v, has ->
            if (has) {
                this.row = row
                if (this.column !in column until column + span) this.column = column
                glow.translationX = v.left + v.width / 2f - glow.width / 2f
                glow.translationY = v.top + v.height / 2f - glow.height / 2f
            }
            glow.visibility = if (has) VISIBLE else INVISIBLE
            style(key)
            val grown = if (has && span == 1) 1.08f else 1f
            v.animate().scaleX(grown).scaleY(grown).setDuration(Screen.FOCUS_MS).setInterpolator(Screen.EASE_OUT).start()
        }
        view.setOnClickListener { run() }
        addView(view, LayoutParams((w * scale).toInt(), look.of(49)).apply { leftMargin = (x * scale).toInt(); topMargin = look.of(9 + 3.5 + row * 56) })
        return key
    }

    private fun style(key: Key) {
        val on = key.view.isFocused
        val guide = likely.isNotEmpty() && !digits && key.letter != null
        val lit = guide && key.letter in likely
        val color = if (on) SearchLook.INK else if (guide && !lit) 0x8FFBF7F0.toInt() else SearchLook.LIGHT
        key.view.setTextColor(color)
        key.view.compoundDrawableTintList = ColorStateList.valueOf(color)
        (key.view.background as GradientDrawable).setColor(if (on) SearchLook.LIGHT else if (lit) 0x3DFFD79A else key.rest)
    }

    private fun switchDigits() {
        digits = !digits
        rows.forEachIndexed { r, keys -> keys.filter { it.column < 10 }.forEach { it.view.text = shown(r, it.column).toString() } }
        numbers.text = if (digits) "ABC" else "123"
        rows.flatten().forEach(::style)
    }

    /** Lights up the letters that lead on to a title; with none, every key looks the same. */
    fun light(letters: Set<Char>) {
        if (letters == likely) return
        likely = letters
        rows.flatten().forEach(::style)
    }

    fun focus() = at(row, column).view.requestFocus()

    private fun at(row: Int, column: Int) = rows[row].first { column < it.column + it.span }

    /** One key further, round from one end of a row to the other and from the bottom row to the top; [held], it stops there. False when the remote leaves at the top. */
    fun step(code: Int, held: Boolean): Boolean {
        val key = at(row, column)
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (row == 0) return false else return at(row - 1, column).view.requestFocus()
            KeyEvent.KEYCODE_DPAD_DOWN -> if (row < rows.lastIndex || !held) at((row + 1) % rows.size, column).view.requestFocus()
            KeyEvent.KEYCODE_DPAD_LEFT -> if (key.column > 0 || !held) at(row, (key.column + COLUMNS - 1) % COLUMNS).view.requestFocus()
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (key.column + key.span < COLUMNS || !held) at(row, (key.column + key.span) % COLUMNS).view.requestFocus()
        }
        return true
    }

    private companion object {
        const val COLUMNS = 12
        val LETTERS = listOf("qwertyuiop", "asdfghjkl'", "zxcvbnm-&:")
        val SIGNS = listOf("1234567890", "@#$%&*()!?", ".,:/+='-&\"")
    }
}

/** The same poster in more pixels, from the two places that offer it in sizes. */
internal fun largerPoster(url: String?): String? = url?.replace("metahub.space/poster/small/", "metahub.space/poster/medium/")
    ?.replace("image.tmdb.org/t/p/w342/", "image.tmdb.org/t/p/w500/")

/** The same photo of a person as it was sent to TMDB; the cast shows a small copy. */
internal fun largerPortrait(url: String): String = url.replace("image.tmdb.org/t/p/w185/", "image.tmdb.org/t/p/original/")

/** The size between the two, for a card. */
internal fun middlePortrait(url: String): String = url.replace("image.tmdb.org/t/p/w185/", "image.tmdb.org/t/p/h632/")

/** A value on its way from one place to the next. */
/** How far something is at [t], a share of its time, that gets up to its speed first and keeps it. */
internal fun setOff(t: Float, ramp: Float = .12f) = (if (t < ramp) t * t / (2 * ramp) else t - ramp / 2) / (1 - ramp / 2)

internal class Slide {
    var now = 0f; private var from = 0f; private var to = 0f
    fun aim(value: Float, atOnce: Boolean = false) { to = value; if (atOnce) now = value; from = now }
    fun step(t: Float) { now = from + (to - from) * t }

    /** Where it is going. */
    val aimed get() = to
    val moves get() = from != to
    fun within(low: Float, high: Float) = maxOf(from, to) > low && minOf(from, to) < high
}

/**
 * Movies and Shows. The row with the remote is tall, and its title opens from a poster into its wide picture, with its
 * logo, facts and story. The other row waits below or above it, small. A row that can go on ends in a tile for more.
 * A title's page shows one such row, larger: [tall] is the height of its cards, [first] the top of its name in units,
 * [start] where they begin, [room] how far left of that the previous card shows, [drop] how far below the top of the name
 * the cards are, in units, and [indent] what the name leaves free at its left, for a face.
 */
@SuppressLint("ViewConstructor")
internal class TitleRows(
    private val look: SearchLook, private val label: (String) -> String,
    private val onFocus: (Meta) -> Unit, private val onOpen: (Meta) -> Unit,
    private val onMore: (String) -> Unit, private val start: Int = look.left, private val room: Int = look.peek,
    private val tall: Int = look.of(TALL), private val first: Int = 78, private val drop: Int = 29, private val indent: Int = 0,
) : FrameLayout(look.screen) {
    private inner class Row(val type: String, val name: TextView, var cards: List<Tile>) { var at = 0; val y = Slide(); val size = Slide() }

    private val strip = FrameLayout(look.screen)
    private var rows = emptyList<Row>()
    private var active = 0
    private var moved = false
    private var glide: ValueAnimator? = null
    private val poster = tall * 2 / 3
    private val open = tall * 16 / 9
    private val tail = look.of(4) // room for the tail of a y in a row's name
    private val larger = 1 + (tall / look.of(TALL).toFloat() - 1) * .62f // the words grow less than the cards

    init {
        addView(strip, LayoutParams(-1, -1).apply { leftMargin = start - room })
        strip.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.clipBounds = Rect(0, 0, v.width, v.height) }
    }

    /** Every title that's here. */
    val titles get() = rows.flatMap { row -> row.cards.mapNotNull { (it as? Card)?.meta } }

    val isEmpty get() = rows.isEmpty()
    fun has(meta: Meta) = rows.any { row -> row.cards.any { it.key == key(meta) } }

    private fun key(m: Meta) = "${m.type}:${m.id}"
    private fun moreOf(type: String) = rows.firstOrNull { it.type == type }?.cards?.lastOrNull() as? More

    /** The tile at the end of [type]'s row waits for its titles… */
    fun looking(type: String) { moreOf(type)?.look() }

    /** …or says why none came; with [again], OK tries once more. */
    fun tell(type: String, words: String, again: Boolean) { moreOf(type)?.tell(words, again) }

    fun clear() {
        glide?.cancel()
        strip.removeAllViews()
        rows.forEach { removeView(it.name) }
        rows = emptyList()
        active = 0
        moved = false
    }

    /**
     * Shows [next]. Titles already there keep their card, and the remote stays on its title once it has moved; until
     * then it's on the best match, also when a slower add-on brings a better one. The rows of the types in [more] end in
     * the tile that finds more for [query]; once they're there, the remote goes from it to the first of them.
     */
    fun show(next: List<Pair<String, List<Meta>>>, more: Set<String> = emptySet(), query: String = "") {
        fun keys(type: String, list: List<Meta>) = list.map(::key) + if (type in more) listOf("more:$type") else emptyList()
        // Once the remote is in a row, a late answer doesn't swap the rows around under it.
        val order = if (moved) next.sortedBy { (type, _) -> rows.indexOfFirst { it.type == type }.let { if (it < 0) rows.size else it } } else next
        if (order.map { (type, list) -> type to keys(type, list) } == rows.map { row -> row.type to row.cards.map { it.key } }) return
        val had = strip.hasFocus()
        val before = rows
        val spare = before.flatMap { it.cards }.associateBy { it.key }.toMutableMap()
        val on = before.getOrNull(active)?.type
        rows = order.map { (type, list) ->
            val old = before.firstOrNull { it.type == type }
            val cards = list.map { spare.remove(key(it)) ?: Card(it) } +
                if (type in more) listOf(spare.remove("more:$type") ?: More(type, query, list.take(FAN))) else emptyList()
            Row(type, old?.name ?: name(type), cards).apply {
                if (old != null) { y.aim(old.y.now, true); size.aim(old.size.now, true) }
                val tile = old?.cards?.getOrNull(old.at)
                if (moved && old != null) at = if (tile is More && cards.size > old.cards.size) old.at.also { tile.rest() }
                    else placeInRedrawnRow(old.cards.map { it.key }, old.at, keys(type, list)).coerceAtLeast(0)
                if (old != null && cards.size > old.cards.size) (cards.last() as? More)?.rest()
            }
        }
        active = if (moved) rows.indexOfFirst { it.type == on }.coerceAtLeast(0) else 0
        val fresh = rows.flatMap { it.cards }.filter { it.parent == null }
        fresh.forEach { strip.addView(it, LayoutParams(open, tall)) }
        aim(fresh)
        // The remote first, then the cards that went: removing the focused card would send it to the menu.
        if (had) focus()
        spare.values.forEach { strip.removeView(it) }
        before.filter { old -> rows.none { it.type == old.type } }.forEach { removeView(it.name) }
        run()
    }

    private fun name(type: String) = look.oneLine(label(type), 21).apply {
        letterSpacing = -.02f
        gravity = Gravity.CENTER_VERTICAL
        pivotX = 0f
        this@TitleRows.addView(this, LayoutParams(-2, look.of(24) + 2 * tail).apply { leftMargin = start + indent })
        pivotY = look.of(12).toFloat() + tail
    }

    fun focus(): Boolean = rows.getOrNull(active)?.let { it.cards[it.at].take() } == true

    /** One step with the remote; false when it leaves the rows at the top or left. */
    fun step(code: Int): Boolean {
        val row = rows.getOrNull(active) ?: return false
        val to = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> row.cards.getOrNull(row.at - 1) ?: return false
            KeyEvent.KEYCODE_DPAD_UP -> rows.getOrNull(active - 1)?.let { it.cards[it.at] } ?: return false
            KeyEvent.KEYCODE_DPAD_RIGHT -> row.cards.getOrNull(row.at + 1)
            else -> rows.getOrNull(active + 1)?.let { it.cards[it.at] }
        }
        moved = true
        to?.take()
        return true
    }

    /** Sets where everything goes; [fresh] cards come in from the right. */
    private fun aim(fresh: List<Tile> = emptyList()) {
        val gap = look.of(12)
        rows.forEachIndexed { r, row ->
            val on = r == active
            val scale = if (on) 1f else SMALL
            val w = poster * scale
            val top = look.of(if (r == 0) first else if (active == 0) 347 else 247).toFloat()
            val placed = row.name.alpha > 0f && row.size.now > 0f
            row.y.aim(top, !placed)
            row.size.aim(if (on) 1f else 16 / 21f, !placed)
            row.name.setTextColor(if (on) SearchLook.LIGHT else SearchLook.SOFT)
            row.cards.forEachIndexed { i, card ->
                val x = room + (i - row.at) * (w + gap) + if (on && i > row.at) open - poster else 0
                val new = card in fresh
                if (new) { card.left.aim(x + look.of(70), true); card.shown.aim(0f, true) }
                card.left.aim(x)
                card.top.aim(top + look.of(drop), new)
                card.size.aim(scale, new)
                card.shown.aim(1f)
                card.opened.aim(if (on && i == row.at) 1f else 0f)
                val near = card.left.within(-w - gap, look.width.toFloat())
                card.visibility = if (near || card.isFocused) VISIBLE else INVISIBLE
                if (card.left.within(-3 * w, look.width + 4 * w)) card.load()
                else if (!card.left.within(-12 * w, look.width + 12 * w)) card.unload()
                if (on && i == row.at) card.widen()
            }
            for (near in listOf(row.at + 1, row.at - 1)) if (on) (row.cards.getOrNull(near) as? Card)?.let { Images.prefetch(it.meta.widePicture(), open) }
        }
    }

    private fun run() {
        glide?.cancel()
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SearchLook.GLIDE_MS
            interpolator = SearchLook.GLIDE
            addUpdateListener { step(it.animatedValue as Float) }
            start()
        }
    }

    private fun step(t: Float) = rows.forEach { row ->
        row.y.step(t); row.size.step(t)
        row.name.translationY = row.y.now - tail
        row.name.scaleX = row.size.now; row.name.scaleY = row.size.now
        row.cards.forEach { it.step(t) }
    }

    /** One place in a row: as large as a poster, and wide while the remote is on it. */
    private abstract inner class Tile(val key: String) : FrameLayout(look.screen) {
        val left = Slide(); val top = Slide(); val size = Slide(); val opened = Slide(); val shown = Slide()
        protected var edge = poster // the tile's width as drawn
            private set

        init {
            isFocusable = true
            setBackgroundColor(SearchLook.EMPTY_CARD)
            pivotX = 0f; pivotY = 0f
            look.round(this, 11) { edge }
            setOnFocusChangeListener { _, has ->
                if (!has) return@setOnFocusChangeListener
                val r = rows.indexOfFirst { this in it.cards }
                if (r < 0) return@setOnFocusChangeListener
                active = r
                rows[r].at = rows[r].cards.indexOf(this)
                aim()
                run()
                reached()
            }
        }

        fun take(): Boolean { visibility = VISIBLE; return requestFocus() }

        open fun reached() {}
        abstract fun load()
        /** Far from the screen: a long row doesn't keep all its pictures. */
        open fun unload() {}
        open fun widen() {}

        open fun step(t: Float) {
            for (s in listOf(left, top, size, opened, shown)) s.step(t)
            translationX = left.now; translationY = top.now
            scaleX = size.now; scaleY = size.now
            alpha = shown.now
            val width = (poster + (open - poster) * opened.now).roundToInt()
            if (width != edge) { edge = width; invalidateOutline() }
        }
    }

    private inner class Card(val meta: Meta) : Tile(key(meta)) {
        private val picture = ImageView(look.screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private var name: View? = null
        private var wide: Wide? = null
        private var mark: View? = null // watched
        private var loaded = false

        init {
            addView(picture, LayoutParams(poster, tall))
            setOnClickListener { onOpen(meta) }
            WatchedTitles.follow(this, meta.type, meta.id, ::check)
            check(false)
        }

        /** A check mark in the corner, as on the episodes, if the title was watched. */
        private fun check(on: Boolean) {
            contentDescription = listOfNotNull(meta.name, kindAndYear(look.screen, meta), if (on) look.screen.getString(R.string.card_watched) else null).joinToString(", ")
            if (on == (mark != null)) return
            mark?.let(::removeView)
            mark = if (!on) null else View(look.screen).apply {
                background = WatchedMark(look.screen, look.of(24))
                pivotX = look.of(24).toFloat(); pivotY = 0f
            }.also { this@Card.addView(it, LayoutParams(look.of(24), look.of(24)).apply { topMargin = look.of(10) }) }
            place()
        }

        /** In the corner of the card as wide as it is now. In the small row it shrinks less than the card. */
        private fun place() {
            val mark = mark ?: return
            mark.translationX = (edge - look.of(34)).toFloat()
            mark.scaleX = 1 / sqrt(size.now.coerceIn(SMALL, 1f)); mark.scaleY = mark.scaleX
        }

        override fun hasOverlappingRendering() = false

        override fun reached() = onFocus(meta)

        override fun load() {
            if (loaded) return
            loaded = true
            val sharp = if (poster > SMALL_POSTER) largerPoster(meta.poster) else meta.poster
            Images.load(sharp, picture, poster, orElse = meta.poster?.takeIf { it != sharp } ?: meta.background, failed = {
                if (name == null) name = look.words(meta.name, 15).apply { maxLines = 4; ellipsize = TextUtils.TruncateAt.END }
                    .also { addView(it, 1, LayoutParams(poster - look.of(24), -2, Gravity.BOTTOM).apply { leftMargin = look.of(12); bottomMargin = look.of(12) }) }
            })
        }

        override fun unload() {
            if (!loaded) return
            loaded = false
            picture.tag = null // a picture still on its way is for nobody
            picture.setImageDrawable(null)
            wide?.let(::removeView)
            wide = null
        }

        override fun widen() {
            val made = wide ?: Wide(meta).also { wide = it; it.alpha = 0f; addView(it, mark?.let(::indexOfChild) ?: -1, LayoutParams(open, tall)) }
            made.fill()
        }

        override fun step(t: Float) {
            super.step(t)
            place()
            wide?.let { it.alpha = opened.now; it.visibility = if (opened.now > 0f) VISIBLE else INVISIBLE }
        }
    }

    /**
     * The end of a row that Gemini can go on with: the row's best posters as a hand of cards, in the light of Speak. With
     * the remote on it the hand spreads. OK looks for more, and the light goes along the dots as it does in Speak.
     */
    private inner class More(private val type: String, private val query: String, best: List<Meta>) : Tile("more:$type") {
        private val hand = best.asReversed().map { meta -> // the best one lies on top, in the middle
            meta to ImageView(look.screen).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(SearchLook.EMPTY_CARD)
                look.round(this, 7)
                elevation = look.of(8).toFloat()
            }
        }
        private val title = look.words(look.screen.getString(if (type == "movie") R.string.search_more_movies else R.string.search_more_shows), 30).apply {
            letterSpacing = -.03f
            gravity = Gravity.BOTTOM
            maxLines = 3
            val room = (poster - look.of(24)).toFloat()
            val size = listOf(30, 27, 24, 21, 18).firstOrNull { size ->
                setTextSize(TypedValue.COMPLEX_UNIT_PX, look.of(size).toFloat())
                text.split(' ').all { paint.measureText(it) <= room }
            } ?: 18
            setLineSpacing(look.of(size * 1.06) - paint.getFontMetricsInt(null).toFloat(), 1f)
        }
        private val line = look.words("", 12, SearchLook.SOFT, bold = false).apply {
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.BOTTOM
            setLineSpacing(look.of(15.5) - paint.getFontMetricsInt(null).toFloat(), 1f)
        }
        private var busy = false
        private var over = false
        private var seeking = 0f
        private val seeker = Seeker()
        private var loaded = false
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SearchLook.WARM }
        private val glow = Paint(Paint.DITHER_FLAG).apply {
            shader = RadialGradient(0f, 0f, 1f, intArrayOf(0xFFFFBE69.toInt(), 0x59FF9646, 0x00FF9646), floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
        }

        init {
            contentDescription = title.text
            hand.forEach { (_, picture) -> addView(picture, LayoutParams(look.of(CARD_W), look.of(CARD_H))) }
            addView(title, LayoutParams(poster - look.of(24), -2, Gravity.BOTTOM).apply { leftMargin = look.of(14); bottomMargin = look.of(14) })
            addView(line, LayoutParams(look.of(160), look.of(48), Gravity.BOTTOM).apply { leftMargin = look.of(17); bottomMargin = look.of(34) })
            // Above the posters' shadows, which would otherwise put them over the words.
            title.elevation = look.of(9).toFloat(); title.outlineProvider = null
            line.elevation = look.of(9).toFloat(); line.outlineProvider = null
            setWillNotDraw(false)
            rest()
            setOnClickListener { if (!busy && !over) onMore(type) }
        }

        fun rest() { busy = false; over = false; words("“$query”", SearchLook.SOFT) }

        fun look() { busy = true; words(look.screen.getString(R.string.gemini_looking), SearchLook.WARM) }

        fun tell(said: String, again: Boolean) { busy = false; over = !again; words(said, SearchLook.WARM) }

        private fun words(said: String, color: Int) {
            line.text = said
            line.setTextColor(color)
            if (color == SearchLook.WARM && isFocused) announceForAccessibility(said)
            invalidate()
        }

        override fun load() {
            if (loaded) return
            loaded = true
            hand.forEach { (meta, picture) -> Images.load(meta.poster, picture, poster, orElse = meta.background) } // the row's own size, so it's there already
        }

        override fun step(t: Float) {
            super.step(t)
            val on = opened.now
            fun mix(a: Number, b: Number) = a.toFloat() + (b.toFloat() - a.toFloat()) * on
            hand.forEachIndexed { i, (_, picture) ->
                val side = if (hand.size - 1 - i == 0) 0f else if ((hand.size - 1 - i) % 2 == 1) -1f else 1f
                picture.scaleX = mix(.92, 1.2); picture.scaleY = picture.scaleX
                picture.rotation = side * mix(11, 13)
                picture.translationX = look.of(mix(TALL / 3.0 - CARD_W / 2.0, 286 - CARD_W / 2.0) + side * mix(20, 46)).toFloat()
                picture.translationY = look.of(mix(14, 41) + (if (side == 0f) 0f else mix(6, 9))).toFloat()
            }
            title.translationY = -look.of(68) * on
            title.translationX = look.of(3) * on
            line.alpha = ((on - .4f) / .6f).coerceIn(0f, 1f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val on = opened.now
            seeker.move(start = seeking < .01f)
            seeking += ((if (busy) 1f else 0f) - seeking) * .1f
            val wide = poster + (open - poster) * on
            canvas.save()
            canvas.translate(wide * (.5f + (seeker.at - .5f) * .8f * seeking), height.toFloat())
            canvas.scale(wide * (.95f - .3f * seeking), look.of(190).toFloat())
            glow.alpha = (255 * (.3f + .12f * on + .2f * seeking)).roundToInt()
            canvas.drawRect(-1f, -1f, 1f, 1f, glow)
            canvas.restore()

            val from = look.of(17).toFloat()
            val each = (open - 2 * from) / DOTS
            val middle = height - look.of(19).toFloat()
            if (on > 0f) for (i in 0 until DOTS) {
                val lit = seeker.on(i / (DOTS - 1f)) * seeking
                val radius = look.of(3.6) / 2f * (1 + .9f * lit)
                dot.alpha = (255 * on * (1 - .68f * seeking * (1 - lit))).roundToInt().coerceIn(0, 255)
                canvas.drawCircle(from + i * each + look.of(3.6) / 2f, middle - look.of(8) * lit, radius, dot)
            }
            if (isShown && on > 0f && (busy || seeking > .01f)) postInvalidateOnAnimation()
        }
    }

    /** What a title opens into. */
    private inner class Wide(private val meta: Meta) : FrameLayout(look.screen) {
        private fun of(size: Number) = look.of(size.toFloat() * larger)
        private val lines = if (larger > 1.1f) 3 else 2 // of the story
        private val up = of(17) * (lines - 2) // what's above it makes room
        private val picture = ImageView(look.screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private val logo = LogoView(look.screen)
        private val name = look.words(meta.name, 24 * larger).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.BOTTOM }
        private val line = look.oneLine("", 12.5 * larger).apply { write(meta) }
        private val about = look.words(meta.description.orEmpty(), 12.5 * larger, 0xDBFBF7F0.toInt(), bold = false).apply {
            maxLines = lines
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(of(17) - paint.getFontMetricsInt(null).toFloat(), 1f)
        }
        private var filled = false
        private val ask = Runnable {
            look.screen.fullMeta(meta) { full ->
                filled = true
                line.write(full)
                about.text = full.description.orEmpty()
            }
        }

        init {
            setBackgroundColor(SearchLook.EMPTY_CARD)
            addView(picture, LayoutParams(-1, -1))
            addView(View(look.screen).apply {
                background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xEB000000.toInt(), 0xA6000000.toInt(), 0x33000000, 0))
            }, LayoutParams(-1, of(180) + 2 * up, Gravity.BOTTOM))
            val side = of(17)
            addView(logo, LayoutParams(of(176), of(72), Gravity.BOTTOM).apply { leftMargin = side; bottomMargin = of(79) + up })
            addView(name, LayoutParams(-1, -2, Gravity.BOTTOM).apply { leftMargin = side; rightMargin = side; bottomMargin = of(79) + up })
            addView(line, LayoutParams(-1, of(16), Gravity.BOTTOM).apply { leftMargin = side; rightMargin = side; bottomMargin = of(55) + up })
            addView(about, LayoutParams(-1, of(36) + up, Gravity.BOTTOM).apply { leftMargin = side; rightMargin = side; bottomMargin = of(14) })
            Images.load(meta.logo ?: Images.logoFor(meta.id), logo, of(176), urgent = true, look = SearchLook.lightLogo) { name.visibility = GONE }
        }

        private fun TextView.write(of: Meta) = fitGenres(open - 2 * of(17)) { look.screen.factsOf(of, it) }

        override fun hasOverlappingRendering() = false

        fun fill() {
            if (picture.drawable == null) Images.load(meta.widePicture(), picture, open, orElse = meta.poster, urgent = true)
            removeCallbacks(ask)
            if (!filled) postDelayed(ask, 150) // not for every title the remote passes
        }
    }

    private companion object {
        const val TALL = 220
        const val SMALL_POSTER = 330 // pixels: the posters of the catalogs are 300 wide
        const val SMALL = 120 / 220f
        const val FAN = 3 // posters in the tile for more
        const val CARD_W = 74
        const val CARD_H = 111
        const val DOTS = 42
    }
}
