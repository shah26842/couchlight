package dev.alder

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

// ---------- the stills of a title, gliding behind its page ----------

/**
 * Whether two small copies of pictures ([samplePixels], [ALIKE_W] × [ALIKE_H]) show the same: TMDB often has a still more
 * than once, moved to a side, enlarged or in another tone. The one is laid over the other in many places and two sizes up
 * and down. In the stills of six titles the same picture came to 0.84 and more this way, and two different ones to 0.79 at most.
 */
internal fun alike(a: IntArray, b: IntArray): Boolean {
    if (a.size != ALIKE_W * ALIKE_H || b.size != a.size) return false
    for (scale in floatArrayOf(1f, .85f, .7f, 1 / .85f, 1 / .7f)) for (dx in -12..12 step 2) for (dy in -4..4 step 2)
        if (likeness(a, b, scale, dx, dy) > .82f) return true
    return false
}

internal const val ALIKE_W = 32
internal const val ALIKE_H = 18

/** How closely the colours of [a] follow those of [b] where they lie over each other: 1 is the same picture, 0 has nothing to do with it. */
private fun likeness(a: IntArray, b: IntArray, scale: Float, dx: Int, dy: Int): Float {
    val sumA = FloatArray(3); val sumB = FloatArray(3)
    var together = 0f; var ownA = 0f; var ownB = 0f; var n = 0
    for (y in 0 until ALIKE_H) {
        val v = ((y - ALIKE_H / 2 + .5f) * scale + ALIKE_H / 2 - .5f).roundToInt() + dy
        if (v !in 0 until ALIKE_H) continue
        for (x in 0 until ALIKE_W) {
            val u = ((x - ALIKE_W / 2 + .5f) * scale + ALIKE_W / 2 - .5f).roundToInt() + dx
            if (u !in 0 until ALIKE_W) continue
            val p = a[y * ALIKE_W + x]; val q = b[v * ALIKE_W + u]
            n++
            for (c in 0..2) {
                val i = (p shr (8 * c) and 255).toFloat(); val j = (q shr (8 * c) and 255).toFloat()
                sumA[c] += i; sumB[c] += j
                together += i * j; ownA += i * i; ownB += j * j
            }
        }
    }
    if (n < a.size * .45f) return 0f
    for (c in 0..2) { together -= sumA[c] * sumB[c] / n; ownA -= sumA[c] * sumA[c] / n; ownB -= sumB[c] * sumB[c] / n }
    return if (ownA < 1f || ownB < 1f) 0f else (together / kotlin.math.sqrt(ownA.toDouble() * ownB)).toFloat()
}

/**
 * The stills of a title, one after the other. Each glides slowly, a little closer or further away, and melts into the
 * next. The same shade as over the page's still picture ([SceneArt.front]) lies over them, so the words can be read on
 * every one.
 */
@SuppressLint("ViewConstructor")
internal class LivingScene(private val screen: Screen) : FrameLayout(screen) {
    private val lower = picture()
    private val upper = picture()
    private val shade = object : View(screen) {
        private val paint = Paint(Paint.DITHER_FLAG)
        var color = Screen.BASE
            set(value) { field = value; paint.shader = null; invalidate() }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { paint.shader = null }

        override fun onDraw(canvas: Canvas) {
            if (paint.shader == null) paint.shader = SceneArt.shade(height, color)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        }
    }
    private var first: String? = null
    private var stills = emptyList<String>()
    private val seen = HashMap<String, IntArray>()
    private var at = 0
    private var top = false // whether the upper picture is the one that shows
    private var closer = true // whether the picture that shows comes closer; the next one moves away
    private var moving = false
    private var usedAt = 0L
    private var from = 0L // when the picture may begin to move
    private var drifting = false

    private var whole = false // whether the first picture is there in its full size

    /** The first picture is there and covers the page's still one. */
    var covers = false
        private set
    var onCover: (() -> Unit)? = null

    /** Another picture shows now. */
    var onStill: ((String) -> Unit)? = null

    /** Which picture shows. */
    val showing get() = stills.getOrNull(at).takeIf { covers }

    init {
        for (view in listOf(lower, upper, shade)) addView(view, LayoutParams(-1, -1))
        alpha = 0f
    }

    private fun picture() = ImageView(screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }

    /** Opens with a [copy] of [art] that the page before left in memory. [start] brings the picture itself if that's sharper. */
    fun lend(art: String, copy: Bitmap, color: Int) {
        if (covers) return
        whole = copy.width >= minOf(resources.displayMetrics.widthPixels, SHARP)
        lower.setImageBitmap(copy)
        begin(art, color)
    }

    /** Starts with [art], in its dark [color]. A picture that's there already stays until this one can melt in over it. */
    fun start(art: String, color: Int) {
        if (art == first && whole) return
        val before = first
        whole = true
        removeCallbacks(next)
        val into = if (covers && !top) upper else lower
        Images.load(art, into, resources.displayMetrics.widthPixels, urgent = true) {
            if (!covers) return@load begin(art, color)
            val old = shown()
            stills = listOf(art) + stills.filter { it != before && it != art }
            first = art
            at = 0
            shade.color = color
            seen.keys.remove(art)
            compare(art, into) {}
            onStill?.invoke(art)
            top = into === upper
            if (art == before) { into.scaleX = old.scaleX; into.scaleY = old.scaleY; into.translationX = old.translationX; into.translationY = old.translationY }
            if (!moving) return@load rest()
            glide(into, fresh = art != before)
            if (top) upper.animate().alpha(1f).setDuration(SHARPEN_MS).start()
            else { lower.alpha = 1f; upper.animate().alpha(0f).setDuration(SHARPEN_MS).start() }
            later()
        }
    }

    /** [lower] has the first picture. */
    private fun begin(art: String, color: Int) {
        stills = listOf(art) + stills.filter { it != first && it != art }
        first = art
        shade.color = color
        at = 0
        rest()
        top = false; lower.alpha = 1f; upper.alpha = 0f; alpha = 1f
        covers = true
        seen.keys.remove(art)
        compare(art, lower) {}
        onCover?.invoke()
        onStill?.invoke(art)
        if (moving) { stand(); glide(lower, fresh = true); later() }
    }

    /** The other stills of the title, once they're known. */
    fun add(others: List<String>) {
        stills = (stills + others).distinct()
        if (moving && covers) later()
    }

    fun move(on: Boolean) {
        if (on == moving || on && !animates()) return
        moving = on
        removeCallbacks(next)
        if (!on) return rest()
        usedAt = now()
        if (covers) { stand(); glide(shown()); later() }
    }

    /** The remote was used. A page that's left alone comes to rest after a while. */
    fun wake() {
        val rested = moving && covers && now() - usedAt > REST_MS
        usedAt = now()
        if (rested) { stand(); glide(shown()); later() }
    }

    private fun rest() {
        removeCallbacks(drift)
        drifting = false
        lower.animate().cancel(); upper.animate().cancel()
        if (covers) { lower.alpha = 1f; upper.alpha = if (top) 1f else 0f }
    }

    private fun shown() = if (top) upper else lower
    private fun now() = android.os.SystemClock.uptimeMillis()
    private fun animates() = android.os.Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()
    private fun later() { removeCallbacks(next); if (stills.size > 1) postDelayed(next, STAY_MS + (from - now()).coerceAtLeast(0)) }

    /** The picture that shows stands still for a moment: a page that opens or comes back is there first, and then its picture begins to move. */
    private fun stand() { from = now() + SearchLook.STANDS_MS; drifting = false }

    private val next = Runnable { if (now() - usedAt < REST_MS) forward() }

    /** Loads the next still into the picture that doesn't show. One that can't be had, or shows the same as another, is left out. */
    private fun forward() {
        if (!moving || stills.size < 2) return
        val url = stills[(at + 1) % stills.size]
        val into = if (top) lower else upper
        fun without() { val on = stills[at]; stills = stills - url; at = stills.indexOf(on).coerceAtLeast(0); forward() }
        if (into === lower && upper.alpha < 1f) return later() // still melting
        Images.load(url, into, resources.displayMetrics.widthPixels, failed = { if (url != first) without() else later() }) {
            compare(url, into) { double ->
                if (!moving || into.tag != url) return@compare
                if (double && url != first) return@compare without()
                at = stills.indexOf(url).coerceAtLeast(0)
                onStill?.invoke(url)
                closer = !closer
                top = into === upper
                glide(into, fresh = true)
                // The upper picture comes in over the lower one, or goes and leaves it there.
                if (top) upper.animate().alpha(1f).setDuration(MELT_MS).start()
                else { lower.alpha = 1f; upper.animate().alpha(0f).setDuration(MELT_MS).start() }
                later()
            }
        }
    }

    /** Whether the picture in [view] has been there already as another still; found out off the main thread, once for each. */
    private fun compare(url: String, view: ImageView, then: (Boolean) -> Unit) {
        if (url in seen) return then(false)
        val bitmap = (view.drawable as? BitmapDrawable)?.bitmap ?: return then(false)
        val others = seen.values.toList()
        screen.background({ (samplePixels(bitmap, ALIKE_W, ALIKE_H) ?: intArrayOf()).let { mine -> mine to others.any { alike(mine, it) } } }) { r ->
            val (mine, double) = r.getOrNull() ?: (intArrayOf() to false)
            if (!double) seen[url] = mine
            then(double)
        }
    }

    private val side = resources.displayMetrics.widthPixels * .012f

    /** Goes on from where the picture is, or starts anew for one that's [fresh]; not before the page has stood still for its moment. */
    private fun glide(view: ImageView, fresh: Boolean = false) {
        if (!animates()) return
        view.animate().cancel()
        removeCallbacks(drift)
        if (fresh) {
            view.scaleX = if (closer) 1f else NEAR; view.scaleY = view.scaleX
            view.translationX = if (closer) 0f else side; view.translationY = 0f
        }
        val wait = from - now()
        if (wait > 0) postDelayed(drift, wait) else drift.run()
    }

    private val drift = Runnable {
        val view = shown()
        val size = if (closer) NEAR else 1.02f
        view.animate().scaleX(size).scaleY(size).translationX(if (closer) -side else 0f).translationY(if (closer) -side / 2 else 0f)
            .setDuration(STAY_MS + 2 * MELT_MS).setInterpolator(if (drifting) LinearInterpolator() else SearchLook.SET_OFF).start()
        drifting = true
    }

    private companion object {
        const val STAY_MS = 9_000L
        const val MELT_MS = 1_600L
        const val SHARPEN_MS = 400L
        const val SHARP = 1_280 // px wide: the largest that TMDB's are fetched in
        const val REST_MS = 4 * 60_000L
        const val NEAR = 1.08f // more, and the page seems to move under the words
    }
}

// ---------- the buttons ----------

/**
 * The page's buttons from left to right. The main one is in the middle. Right of it is the trailer, or starting
 * over once a title is half watched: then the trailer has been seen. The others are always in the same place.
 */
internal fun dialOrder(
    resuming: Boolean, waiting: Boolean, sources: Boolean, trailer: Boolean, watched: Boolean, marks: Boolean,
): List<HeroControlFocus> = listOfNotNull(
    HeroControlFocus.SOURCES.takeIf { sources && !waiting },
    HeroControlFocus.WATCHED.takeIf { watched },
    HeroControlFocus.LIST,
    HeroControlFocus.PLAY,
    if (resuming) HeroControlFocus.START_OVER else HeroControlFocus.TRAILER.takeIf { trailer },
    HeroControlFocus.LIKE.takeIf { marks },
    HeroControlFocus.NOT_FOR_ME.takeIf { marks },
)

/** How much there is to watch from [resumeAt]: of the file's own [duration] once it has been opened, else of the title's usual [runtime]. 0 when that isn't known. */
internal fun msLeft(duration: Long, resumeAt: Long, runtime: String?): Long =
    ((duration.takeIf { resumeAt in 1 until it } ?: runtimeMs(runtime)) - resumeAt).coerceAtLeast(0)

/**
 * A button of a title's page. The main one always shows its [label], with more in [aside] and how much is watched in
 * [part]; the others show it while the remote is on them.
 */
internal class Choice(
    val control: HeroControlFocus, val label: String, val icon: Int, val aside: String? = null, val part: Float = 0f,
    val hold: (() -> Unit)? = null, val action: () -> Unit,
)

/** The buttons in a row whose middle stays in the middle of the screen: the one with the remote widens and shows its name. */
@SuppressLint("ViewConstructor")
internal class Dial(private val look: SearchLook) : FrameLayout(look.screen) {
    var tint = SearchLook.EMPTY_CARD
        set(value) { if (field != value) { field = value; knobs.values.forEach(Knob::paint) } }

    private val high = look.of(HIGH)
    private val gap = look.of(10)
    private val knobs = HashMap<HeroControlFocus, Knob>()
    private var order = emptyList<Knob>()
    private var on: Knob? = null
    private var glide: ValueAnimator? = null
    private var closed = false // the round buttons are still behind the main one

    init { clipChildren = false }

    val at: HeroControlFocus? get() = on?.choice?.control

    /**
     * Shows [choices]. A button that was there already stays, with the remote on it; when that's gone the remote goes to the
     * main one. The first ones may be [closed]: all behind the main one until they [spread].
     */
    fun show(choices: List<Choice>, closed: Boolean = false) {
        val before = order
        val had = hasFocus()
        order = choices.map { choice -> (knobs[choice.control] ?: Knob(choice).also { knobs[choice.control] = it }).also { it.set(choice) } }
        order.filter { it.parent == null }.forEach { addView(it, if (it.main) -1 else 0, it.layoutParams) }
        val gone = before - order.toSet()
        if (on == null || on in gone) on = order.firstOrNull { it.choice.control == HeroControlFocus.PLAY } ?: order.firstOrNull()
        if (had && on?.isFocused != true) on?.requestFocus()
        gone.forEach { removeView(it); knobs.remove(it.choice.control) }
        aim(fresh = order - before.toSet(), first = before.isEmpty())
        if (closed && before.isEmpty()) {
            this.closed = true
            order.forEach { if (!it.main) it.left.aim((look.width - high) / 2f, true) }
            step(0f)
            aim()
        } else if (before.isEmpty() || !isShown) step(1f) else run()
    }

    /** The round buttons come out from behind the main one, to both sides. */
    fun spread(ms: Long) {
        if (!closed) return
        closed = false
        aim()
        run(ms)
    }

    /** Puts the remote on [control], or on the main button without it. */
    fun take(control: HeroControlFocus? = at): Boolean =
        (order.firstOrNull { it.choice.control == control } ?: order.firstOrNull { it.choice.control == HeroControlFocus.PLAY })?.requestFocus() == true

    fun step(code: Int) {
        val to = order.indexOf(on) + if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
        order.getOrNull(to)?.requestFocus()
    }

    private fun aim(fresh: List<Knob> = emptyList(), first: Boolean = false) {
        val widths = order.map { if (it.wide) it.full else high }
        var x = (look.width - widths.sum() - gap * (order.size - 1)) / 2f
        order.forEachIndexed { i, knob ->
            val new = knob in fresh
            knob.left.aim(x, new)
            knob.edge.aim(widths[i].toFloat(), new)
            knob.lit.aim(if (knob.chosen) 1f else 0f, new)
            knob.said.aim(if (knob.wide) 1f else 0f, new)
            if (new && !first) knob.seen.aim(0f, true)
            knob.seen.aim(1f, first)
            x += widths[i] + gap
        }
    }

    private fun run(ms: Long = SearchLook.GLIDE_MS) {
        if (closed) return
        glide?.cancel()
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms
            interpolator = SearchLook.GLIDE
            addUpdateListener { step(it.animatedValue as Float) }
            start()
        }
    }

    private fun step(t: Float) = order.forEach { it.step(t) }

    private inner class Knob(var choice: Choice) : FrameLayout(look.screen) {
        val left = Slide(); val edge = Slide(); val lit = Slide(); val said = Slide(); val seen = Slide()
        val main = choice.control == HeroControlFocus.PLAY
        private val icon = ImageView(look.screen)
        private val label = look.oneLine("", if (main) 19 else 16).apply { letterSpacing = -.015f; gravity = Gravity.CENTER_VERTICAL }
        private val aside = look.oneLine("", 14).apply { gravity = Gravity.CENTER_VERTICAL; fontFeatureSettings = "tnum" } // as wide a minute later
        private val done = Paint()
        private val face = Paint()
        private var shown = high

        /** How wide it is with its name. */
        var full = high
            private set
        val wide get() = main || chosen

        /** With the remote on it, or where that will be when it comes to the buttons: it doesn't change its colour just then. */
        val chosen get() = isFocused || this === on && !this@Dial.hasFocus()

        init {
            isFocusable = true
            setWillNotDraw(false)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, shown, high, high / 2f)
            }
            clipToOutline = true
            addView(icon, LayoutParams(look.of(18), look.of(18), Gravity.CENTER_VERTICAL).apply { leftMargin = look.of(16) })
            addView(label, LayoutParams(-2, -1).apply { leftMargin = look.of(LABEL) })
            addView(aside, LayoutParams(-2, -1))
            setOnClickListener { choice.action() }
            setOnLongClickListener { choice.hold?.let { it(); true } ?: false }
            setOnFocusChangeListener { _, has ->
                if (has) on = this
                if (this !in order) return@setOnFocusChangeListener
                aim(); run()
            }
        }

        fun set(next: Choice) {
            choice = next
            contentDescription = listOfNotNull(next.label, next.aside).joinToString(", ")
            icon.setImageResource(next.icon)
            label.text = next.label
            aside.text = next.aside?.let { TextUtils.ellipsize(it, aside.paint, look.of(330).toFloat(), TextUtils.TruncateAt.END) } ?: ""
            val words = look.of(LABEL) + label.paint.measureText(next.label).roundToInt() + look.of(1)
            val asideWide = aside.paint.measureText(aside.text.toString()).roundToInt()
            full = if (next.aside.isNullOrEmpty()) words + look.of(if (main) 26 else 20)
                else words + look.of(26) + asideWide + look.of(21)
            if (main) full = maxOf(full, look.of(150))
            (aside.layoutParams as LayoutParams).leftMargin = full - look.of(20) - asideWide
            layoutParams?.let { it.width = full; requestLayout() } ?: run { layoutParams = LayoutParams(full, high) }
            paint()
        }

        fun paint() {
            val on = lit.now
            face.color = mix(tint, SearchLook.LIGHT, on)
            done.color = mix(mix(tint, SearchLook.LIGHT, .26f), SearchLook.WARM, on)
            val ink = mix(SearchLook.LIGHT, SearchLook.INK, on)
            icon.setColorFilter(ink); label.setTextColor(ink); aside.setTextColor(ink)
            invalidate()
        }

        fun step(t: Float) {
            for (s in listOf(left, edge, lit, said, seen)) s.step(t)
            alpha = (2 * seen.now - 1).coerceAtLeast(0f) // a new one comes once the others have made room
            translationX = left.now
            label.alpha = said.now
            val width = edge.now.roundToInt()
            if (width != shown) { shown = width; invalidateOutline() }
            paint()
        }

        override fun onDraw(canvas: Canvas) {
            // As wide as its shape, which is still on its way when the view already has its new width.
            canvas.drawRect(0f, 0f, shown.toFloat(), high.toFloat(), face)
            if (choice.part > 0f) canvas.drawRect(0f, 0f, shown * choice.part.coerceIn(.04f, 1f), high.toFloat(), done)
        }
    }

    companion object {
        const val HIGH = 50 // units
        private const val LABEL = 43 // where the name starts, right of the icon
    }
}

// ---------- the page ----------

/**
 * What a title is, in one line with dots between: certificate, year, length, genres, ratings beside a star, and who made it.
 * What comes in later, as ratings often do, fades in while the others glide aside for it.
 */
@SuppressLint("ViewConstructor")
internal class FactLine(private val look: SearchLook) : LinearLayout(look.screen) {
    private var said: Any? = null
    private var stood: Map<Any, Float>? = null // where the parts were before the line changed

    init { gravity = Gravity.CENTER_VERTICAL; clipChildren = false }

    /** With a genre less, or two, rather than wider than [room]. */
    fun show(certificate: String?, facts: List<String>, genres: List<String>, ratings: List<Pair<String, String>>, by: String?, room: Int) {
        val next = listOf(certificate, facts, genres, ratings, by, room)
        if (next == said) return
        said = next
        remember()
        for (count in genres.size downTo 0) {
            fill(certificate, facts + listOfNotNull(genres.take(count).joinToString(", ").ifEmpty { null }), ratings, by)
            measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
            if (measuredWidth <= room) return
        }
    }

    /** Keeps where everything is, for when the line has its new layout. Not for a line that nobody has seen yet. */
    private fun remember() {
        if (stood != null || childCount == 0 || !isLaidOut || !isShown || alpha == 0f || !Entrance.moves()) return
        stood = parts().associate { it.tag to left + it.x }
        viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                viewTreeObserver.removeOnPreDrawListener(this)
                val stood = stood ?: return true
                this@FactLine.stood = null
                for (part in parts()) {
                    val x = stood[part.tag]
                    if (x == null) { Entrance.rise(part, look.of(5), after = 140); continue }
                    part.translationX = x - left - part.left
                    part.animate().translationX(0f).setDuration(SearchLook.TURN_MS).setInterpolator(SearchLook.GLIDE).start()
                }
                return true
            }
        })
    }

    private fun parts() = (0 until childCount).map(::getChildAt)

    /** Every part has its words as its tag, and the dot before it has them too. */
    private fun fill(certificate: String?, facts: List<String>, ratings: List<Pair<String, String>>, by: String?) {
        removeAllViews()
        fun put(view: View, name: String, size: Int = -2, gap: Int = GAP) {
            view.tag = name
            addView(view, LayoutParams(size, size).apply { if (childCount > 0) marginStart = look.of(gap) })
        }
        fun add(view: View, name: String, size: Int = -2) {
            if (childCount > 0) put(look.oneLine("·", SIZE).apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }, "· $name")
            put(view, name, size)
        }
        certificate?.let {
            add(look.oneLine(it, 12.5).apply {
                setPadding(look.of(6), look.of(2), look.of(6), look.of(2))
                background = GradientDrawable().apply { cornerRadius = look.of(4.5).toFloat(); setStroke(look.of(1), 0x99FBF7F0.toInt()) }
            }, it)
        }
        facts.forEach { add(look.oneLine(it, SIZE), it) }
        ratings.forEach { (source, value) ->
            add(ImageView(look.screen).apply { setImageResource(R.drawable.ic_star); setColorFilter(SearchLook.WARM) }, "star $source", look.of(12))
            // Letterboxd's are out of 5, so they say whose they are.
            put(look.oneLine(if (source == LETTERBOXD) "$value $source" else value, SIZE).apply {
                contentDescription = "$value ${look.screen.getString(R.string.rating_on, source)}"
            }, "$source $value", gap = 5)
        }
        by?.let { add(look.oneLine(it, SIZE, SearchLook.WARM), "by $it") }
    }

    private companion object { // units
        const val SIZE = 15
        const val GAP = 7 // on each side of a dot
    }
}

/** What stands in front of the scene: the title's logo, a line of facts and the buttons, and what's above and below. */
@SuppressLint("ViewConstructor")
internal class TitleFront(private val look: SearchLook, onUp: () -> Unit, onDown: () -> Unit) : FrameLayout(look.screen) {
    val dial = Dial(look)
    private val name = look.words("", 44).apply {
        letterSpacing = -.035f
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        visibility = INVISIBLE
    }
    private val logo = LogoView(look.screen, centred = true)
    private val facts = FactLine(look)
    private val above = PageHint(look, up = true, onUp)
    private val below = PageHint(look, up = false, onDown)

    init {
        clipChildren = false
        fun middle(width: Int, height: Int, top: Number) = LayoutParams(width, height, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = look.of(top) }
        addView(name, middle(look.of(720), look.of(130), LOGO_FOOT - 130))
        addView(logo, middle(look.of(380), look.of(130), LOGO_FOOT - 130))
        addView(facts, middle(-2, look.of(20), 368))
        addView(dial, middle(-1, look.of(Dial.HIGH), 412))
        addView(above, above.place(Stage.FIRST_LINE)) // in line with the clock
        addView(below, below.place(540 - 14 - PageHint.HIGH / 2))
    }

    private var asked: String? = null
    private val missing = HashSet<String>()
    private var entrance: Entrance? = null
    private var bare = false // the page has come in without its logo

    /**
     * The page comes in: the logo in its place, then the facts and the buttons, once they're known. It's [quick] when the
     * page before has already made room. [then] is for when all of it is there.
     */
    fun enter(quick: Boolean, then: () -> Unit) {
        val entrance = Entrance(this, if (quick) 20 else 170).also { entrance = it }
        entrance.begin {
            val title = if (logo.drawable != null) logo else name
            if (title.visibility == VISIBLE && (title === logo || name.text.isNotEmpty())) Entrance.unfold(title, look.of(RISE), entrance.wait) else bare = true
        }
        entrance.at(Entrance.FACTS + 570, run = then)
    }

    /** Whether the facts and the buttons are there. */
    val told get() = dial.childCount > 0

    private fun titled(view: View, other: View) {
        view.visibility = VISIBLE; other.visibility = INVISIBLE
        if (bare) { bare = false; Entrance.unfold(view, look.of(RISE)) }
    }

    /** The logo is [picture], or [orElse] when that can't be had, or else the title in words. */
    fun title(title: String, picture: String?, orElse: String?) {
        name.text = title
        val url = listOfNotNull(picture, orElse).firstOrNull { it !in missing }
        if (url == null) { asked = null; logo.tag = null; logo.setImageDrawable(null); titled(name, logo); return }
        if (url == asked) return
        asked = url
        Images.load(url, logo, look.of(SearchLook.LOGO_W), urgent = true, look = SearchLook.lightLogo, failed = { missing += url; title(title, picture, orElse) }) { titled(logo, name) }
    }

    fun facts(certificate: String?, facts: List<String>, genres: List<String>, ratings: List<Pair<String, String>>) =
        this.facts.show(certificate, facts, genres, ratings, null, look.width - look.of(96))

    /** The buttons. The first time they come up after the facts, and the round ones spread out from behind the main one. */
    fun buttons(choices: List<Choice>) {
        if (told) return dial.show(choices)
        val entrance = entrance
        dial.show(choices, closed = entrance != null)
        if (entrance == null) return
        for (view in listOf(facts, dial)) view.alpha = 0f
        entrance.at(Entrance.FACTS) { Entrance.rise(facts, look.of(RISE)) }
        entrance.at(Entrance.BUTTONS, late = 70) { Entrance.rise(dial, look.of(RISE)); dial.spread(Entrance.SPREAD_MS) }
    }

    /** The page's own colour, for what stands on its picture without being what it's about. */
    fun tint(page: Int?) { above.tint(page); below.tint(page) }

    /** The names of the pages above and below; null when there's none. */
    fun around(up: String?, down: String?) { above.say(up); below.say(down) }

    private companion object {
        const val LOGO_FOOT = 348 // units
        const val RISE = 14
    }
}

/** An arrow with the name of the page above or below. */
@SuppressLint("ViewConstructor")
internal class PageHint(private val look: SearchLook, private val up: Boolean, open: () -> Unit) : LinearLayout(look.screen) {
    private val words = SoftWords(look, 12)
    private val arrow = ImageView(look.screen)

    init {
        gravity = Gravity.CENTER_VERTICAL
        arrow.setImageResource(R.drawable.ic_chevron_down)
        if (up) arrow.rotation = 180f
        addView(arrow, LayoutParams(look.of(15), look.of(15)))
        addView(words, LayoutParams(-2, -2).apply { marginStart = look.of(5) - words.room; marginEnd = -words.room })
        tint(null)
        visibility = GONE
        setOnClickListener { open() }
        isFocusable = false // the arrow that points there opens it
    }

    /** In the colour of the [page] it's on. */
    fun tint(page: Int?) {
        words.glow = page
        arrow.setColorFilter(SoftWords.quiet(page))
    }

    var name: String? = null
        private set

    /** Nothing at all without a [name]. The first one comes in from the side where its page is. */
    fun say(name: String?) {
        if (this.name == null && name != null) Entrance.rise(this, look.of(if (up) -8 else 8))
        this.name = name
        words.text = name.orEmpty()
        visibility = if (name == null) GONE else VISIBLE
    }

    /** In the middle of the screen, with its own middle [at] units down. */
    fun place(at: Int) = FrameLayout.LayoutParams(-2, look.of(HIGH), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = look.of(at - HIGH / 2) }

    companion object { const val HIGH = 42 } // units, with the room around it
}

/** The short lines at the right edge, one for each page above each other: the long one is where you are. */
@SuppressLint("ViewConstructor")
internal class PageMarks(private val look: SearchLook) : View(look.screen) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lengths = List(MOST) { Slide() }
    private var pages = 0
    private var at = -1
    private var glide: ValueAnimator? = null

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** [at] is the one of the [pages] that shows, from the top. */
    fun show(pages: Int, at: Int) {
        if (pages == this.pages && at == this.at) return
        val first = pages != this.pages
        this.pages = pages; this.at = at
        visibility = if (pages > 1) VISIBLE else INVISIBLE
        lengths.forEachIndexed { i, length -> length.aim(if (i == at) 1f else 0f, first) }
        glide?.cancel()
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SearchLook.GLIDE_MS
            interpolator = SearchLook.GLIDE
            addUpdateListener { v -> lengths.forEach { it.step(v.animatedValue as Float) }; invalidate() }
            start()
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val shown = 0 until pages
        val gap = look.of(6)
        fun high(i: Int) = look.of(14) + look.of(18) * lengths[i].now
        var y = (height - shown.sumOf { high(it).toDouble() }.toFloat() - gap * (pages - 1)) / 2
        val round = width / 2f
        for (i in shown) {
            val on = lengths[i].now
            paint.color = ((0x80 + 0x7F * on).roundToInt() shl 24) or (SearchLook.LIGHT and 0xFFFFFF)
            canvas.drawRoundRect(0f, y, width.toFloat(), y + high(i), round, round, paint)
            y += high(i) + gap
        }
    }

    /** At the right edge, in the middle of the screen. */
    fun place() = FrameLayout.LayoutParams(look.of(4), look.of(HIGH), Gravity.TOP or Gravity.RIGHT).apply {
        topMargin = (look.height - look.of(HIGH)) / 2; rightMargin = look.of(20)
    }

    private companion object {
        const val MOST = 4 // pages
        const val HIGH = 100 // units
    }
}
