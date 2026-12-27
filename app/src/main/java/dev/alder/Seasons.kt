package dev.alder

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LightingColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import kotlin.math.roundToInt

/** An episode as its card shows it. [state]: watched, the time left, its length, or when it airs. */
internal class Episode(
    val video: Video, val title: String, val state: String, val date: String?,
    val seen: Boolean, val aired: Boolean, val progress: Float?, val blur: Boolean,
)

internal class Season(val number: Int, val name: String, val count: String, val done: Boolean, val episodes: List<Episode>)

/**
 * The top of each of [count] seasons while the one at [open] is open. The closed ones are [band] high, and the open one
 * takes the rest of [height] below [head]. One closed season stays in view on each side of it, or two on the same side
 * at the first and the last one.
 */
internal fun seasonTops(count: Int, open: Int, head: Int, band: Int, height: Int): List<Int> {
    val closed = minOf(2, count - 1)
    val above = when (open) { 0 -> 0; count - 1 -> closed; else -> 1 }
    val top = head + above * band
    return List(count) { if (it <= open) top - (open - it) * band else height - (closed - above) * band + (it - open - 1) * band }
}

/** Where a season that wasn't open yet begins: at its first episode, or where the viewer got to. */
internal fun startIn(seen: List<Boolean>): Int = if (seen.any { it }) seen.indexOf(false).coerceAtLeast(0) else 0

/** How far a row of [count] cards has moved for the one at [at], which is [extra] wider than the others: until its end is in view. */
internal fun rowScroll(at: Int, count: Int, step: Int, gap: Int, extra: Int, room: Int): Int =
    minOf(at * step, count * step - gap + extra - room).coerceAtLeast(0)

/** The colour for an episode without a picture, far from those of the ones beside it: a hue, 0 until 1. */
internal fun ownHue(season: Int, episode: Int): Float = (season * .13f + episode * .381966f).mod(1f)

/**
 * A show's seasons under each other and their episodes side by side. Up and Down go through the seasons, Left and Right
 * through the episodes. A closed season is a band of its picture. The open one is a row of cards, each in the colour of
 * its own picture, and the card with the remote on it opens wide, with the story. Only what's near the remote exists:
 * some seasons have two hundred episodes.
 */
@SuppressLint("ViewConstructor")
internal class SeasonRows(
    private val look: SearchLook, private val showName: String, logo: String?, private val showArt: String?,
    private val onOpen: (Video) -> Unit, private val onHold: (Video) -> Unit,
) : FrameLayout(look.screen) {
    private val inset = look.of(48)
    private val gap = look.of(12)
    private val slim = look.of(152)
    private val pitch = slim + gap
    private val panel = look.of(101)
    private val head = look.of(56)
    private val line = look.of(2)

    // These follow from the number of seasons.
    private var band = 0
    private var tall = 0 // the open season
    private var card = 0 // a card's height
    private var wide = 0 // the open card

    private val artBack = art()
    private val art = art()
    private val sections = FrameLayout(look.screen)
    private var rows = emptyList<Row>()
    private var active = 0
    private var glide: ValueAnimator? = null
    private val colours = HashMap<String, Int>() // of each episode's picture
    private val shade by lazy { shade() }
    private var ground = SearchLook.INK
    private var groundFrom = ground
    private var groundTo = ground

    init {
        setBackgroundColor(ground)
        addView(artBack, LayoutParams(-1, -1))
        addView(art, LayoutParams(-1, -1))
        addView(sections, LayoutParams(-1, -1))
        addView(View(look.screen).apply { setBackgroundColor(SearchLook.INK) }, LayoutParams(-1, head - line))
        val name = look.oneLine(showName, 22).apply { visibility = GONE }
        addView(name, LayoutParams(look.of(500), -2).apply { leftMargin = inset; topMargin = look.of(24) })
        val picture = LogoView(look.screen) // on the line that the clock stands on
        addView(picture, LayoutParams(look.of(250), look.of(38)).apply { leftMargin = inset; topMargin = look.of(11) })
        Images.load(logo, picture, look.of(250), urgent = true, look = SearchLook.lightLogo, failed = { name.visibility = VISIBLE })
    }

    private fun art() = ImageView(look.screen).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        colorFilter = LightingColorFilter(0x949494, 0)
        alpha = 0f
    }

    /** The dark behind a band's words, at its two ends. */
    private fun shade(): Bitmap {
        fun ink(alpha: Float) = ((alpha * 255).roundToInt() shl 24) or (SearchLook.INK and 0xFFFFFF)
        return Bitmap.createBitmap(480, 1, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawPaint(Paint(Paint.DITHER_FLAG).apply {
                shader = LinearGradient(0f, 0f, 480f, 0f, intArrayOf(ink(.86f), ink(.7f), ink(.06f), ink(.06f), ink(.74f), ink(.82f)),
                    floatArrayOf(0f, .24f, .52f, .66f, .88f, 1f), Shader.TileMode.CLAMP)
            })
        }
    }

    val current: Episode? get() = rows.getOrNull(active)?.let { it.season.episodes[it.at] }

    /**
     * Shows [next]. What's there already stays, with the remote where it is. With [to], the id of an episode, that
     * episode's season opens on it.
     */
    fun show(next: List<Season>, to: String?) {
        if (next.isEmpty()) return
        fun plan(seasons: List<Season>) = seasons.map { s -> s.number to s.episodes.map { it.video.id } }
        val same = plan(rows.map { it.season }) == plan(next)
        val on = to ?: current?.video?.id
        val had = sections.hasFocus()
        val before = rows
        if (same) rows.zip(next).forEach { (row, season) -> row.update(season) }
        else {
            glide?.cancel()
            measureFor(next.size)
            rows = next.map(::Row)
            rows.forEach { sections.addView(it, LayoutParams(-1, tall)) }
        }
        if (!same || to != null) {
            active = rows.indexOfFirst { row -> row.season.episodes.any { it.video.id == on } }.coerceAtLeast(0)
            rows[active].apply { season.episodes.indexOfFirst { it.video.id == on }.takeIf { it >= 0 }?.let { at = it } }
        }
        aim()
        if (same && isShown) run() else { step(1f); tidy() }
        // The remote first, then the old seasons: removing the focused card would send it elsewhere.
        if (had) focus()
        if (!same) before.forEach(sections::removeView)
    }

    private fun measureFor(count: Int) {
        band = look.of(if (count == 2) 80 else 54)
        tall = look.height - head - minOf(2, count - 1) * band
        card = minOf(look.of(if (count == 1) 380 else 330), tall - look.of(CARDS_TOP + 18))
        wide = (card - panel) * 16 / 9
    }

    fun focus(): Boolean = rows.getOrNull(active)?.let { go(active, it.at) } == true

    /** One step with the remote; false when there's nothing further that way. */
    fun step(code: Int): Boolean {
        val at = rows.getOrNull(active)?.at ?: return false
        return when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> go(active, at - 1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> go(active, at + 1)
            KeyEvent.KEYCODE_DPAD_UP -> go(active - 1, rows.getOrNull(active - 1)?.at ?: return false)
            else -> go(active + 1, rows.getOrNull(active + 1)?.at ?: return false)
        }
    }

    private fun go(r: Int, i: Int): Boolean {
        val row = rows.getOrNull(r) ?: return false
        if (i !in row.season.episodes.indices) return false
        row.visibility = VISIBLE
        row.strip.visibility = VISIBLE
        return row.card(i).requestFocus()
    }

    private fun aim() {
        val tops = seasonTops(rows.size, active, head, band, look.height)
        rows.forEachIndexed { r, row ->
            val on = r == active
            row.y.aim(tops[r].toFloat())
            row.high.aim((if (on) tall else band).toFloat())
            row.shown.aim(if (on) 1f else 0f)
            if (on) row.spread()
            if (r in active - 3..active + 3) row.picture() else row.dropPicture()
        }
        current?.let { episode -> colours[episode.video.id]?.let { groundTo = mix(SearchLook.INK, it, .62f) } }
        groundFrom = ground
        removeCallbacks(light)
        postDelayed(light, 120) // not for every episode the remote passes
    }

    private fun run() {
        glide?.cancel()
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SearchLook.GLIDE_MS
            interpolator = SearchLook.GLIDE
            addUpdateListener {
                val t = it.animatedValue as Float
                step(t)
                if (t == 1f) tidy()
            }
            start()
        }
    }

    private fun step(t: Float) {
        ground = mix(groundFrom, groundTo, t)
        setBackgroundColor(ground)
        rows.forEach { it.step(t) }
    }

    /** The cards of the closed seasons go. */
    private fun tidy() = rows.forEachIndexed { r, row -> if (r != active) row.clear() }

    /** The blurred picture of the episode in use, behind the open season. */
    private val light = Runnable {
        val url = current?.video?.thumbnail ?: showArt ?: return@Runnable
        if (url == art.tag) return@Runnable
        art.animate().cancel()
        if (art.drawable != null) { artBack.setImageDrawable(art.drawable); artBack.alpha = art.alpha }
        art.alpha = 0f
        Images.load(url, art, 480, orElse = showArt, look = Images.blurred) {
            art.animate().alpha(.5f).setDuration(Screen.ART_MS).setInterpolator(Screen.EASE_OUT)
                .withEndAction { artBack.setImageDrawable(null) }.start()
        }
    }

    /** Takes the colour of [episode]'s picture for its card, once. */
    private fun colour(episode: Episode, picture: ImageView, then: () -> Unit) {
        val id = episode.video.id
        if (id in colours) return
        val bitmap = (picture.drawable as? BitmapDrawable)?.bitmap ?: return
        look.screen.background({ samplePixels(bitmap, 48, 27)?.let { sceneColor(it, most = .58f, lightness = .21f, browns = .07f) } }) { r ->
            colours[id] = r.getOrNull() ?: return@background
            then()
            if (current?.video?.id == id && glide?.isRunning != true) { aim(); run() }
        }
    }

    /** Stands in for an episode's missing picture: the show's own, soft, in a colour of the episode's. */
    private fun standIn(video: Video, picture: ImageView) {
        val hue = ownHue(video.season, video.episode)
        colours[video.id] = hsl(hue, .5f, .21f)
        picture.setBackgroundColor(hsl(hue, .5f, .33f))
        picture.colorFilter = PorterDuffColorFilter(hsl(hue, .55f, .36f) and 0xB8FFFFFF.toInt(), PorterDuff.Mode.SRC_ATOP)
        Images.load(showArt, picture, 480, look = Images.blurred)
    }

    private inner class Row(var season: Season) : FrameLayout(look.screen) {
        val y = Slide(); val high = Slide(); val shown = Slide(); val scroll = Slide()
        var at = startIn(season.episodes.map { it.seen })
        val strip = Plain()
        private val cards = java.util.TreeMap<Int, Card>()
        private val closed = Plain()
        private val still = ImageView(look.screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private var pictured: Pair<String?, Boolean>? = null
        private val name = look.oneLine(season.name, 21).apply { letterSpacing = -.02f }
        private val count = look.oneLine("", 14)
        private val foot = View(look.screen).apply { setBackgroundColor(SearchLook.INK) }
        private val clip = Rect()

        init {
            // The picture has its own shape and shows a little above its middle, where the faces are.
            val whole = look.width * 9 / 16
            closed.addView(still, LayoutParams(-1, whole).apply { topMargin = -((whole - band) * .34f).roundToInt() })
            closed.addView(ImageView(look.screen).apply { scaleType = ImageView.ScaleType.FIT_XY; setImageBitmap(shade) }, LayoutParams(-1, -1))
            closed.setBackgroundColor(SearchLook.EMPTY_CARD)
            addView(closed, LayoutParams(-1, band))
            addView(strip, LayoutParams(-1, card).apply { topMargin = look.of(CARDS_TOP) })
            addView(name, LayoutParams(-2, look.of(26)).apply { leftMargin = inset })
            addView(count, LayoutParams(-2, look.of(26), Gravity.END).apply { rightMargin = inset })
            name.gravity = Gravity.CENTER_VERTICAL
            count.gravity = Gravity.CENTER_VERTICAL
            addView(foot, LayoutParams(-1, line))
            words()
        }

        fun update(next: Season) {
            season = next
            words()
            cards.forEach { (i, card) -> card.bind(next.episodes[i]) }
        }

        private fun words() {
            count.text = season.count
            count.check(season.done, SearchLook.LIGHT, 14)
        }

        fun card(i: Int) = cards.getOrPut(i) {
            Card(this, i).also { card ->
                strip.addView(card, LayoutParams(wide, this@SeasonRows.card))
                card.bind(season.episodes[i])
                if (i == at) { card.opened.aim(1f, true); card.widen() }
            }
        }

        /** Sets where the cards go, and makes those that come into view. */
        fun spread() {
            scroll.aim(rowScroll(at, season.episodes.size, pitch, gap, wide - slim, look.width - 2 * inset).toFloat(), shown.now == 0f)
            for (i in at - BEFORE..at + AFTER) if (i in season.episodes.indices) card(i)
            cards.keys.filter { it !in at - BEFORE - 3..at + AFTER + 3 }.forEach { strip.removeView(cards.remove(it)) }
            cards.forEach { (i, card) ->
                card.opened.aim(if (i == at) 1f else 0f)
                if (i == at) card.widen()
            }
        }

        fun clear() {
            if (cards.isEmpty()) return
            strip.removeAllViews()
            cards.clear()
        }

        fun picture() {
            val episode = season.episodes[at]
            val want = episode.video.id to episode.blur
            if (want == pictured) return
            pictured = want
            still.colorFilter = null
            Images.load(episode.video.thumbnail, still, look.width, look = if (episode.blur) Images.blurred else null, failed = { standIn(episode.video, still) })
        }

        fun dropPicture() {
            if (pictured == null) return
            pictured = null
            still.tag = null // one still on its way is for nobody
            still.setImageDrawable(null)
        }

        fun step(t: Float) {
            for (s in listOf(y, high, shown, scroll)) s.step(t)
            visibility = if (y.now + high.now > head && y.now < look.height) VISIBLE else INVISIBLE
            translationY = y.now
            clip.set(0, 0, look.width, high.now.roundToInt())
            clipBounds = clip
            foot.translationY = high.now - line
            closed.alpha = 1 - shown.now
            closed.visibility = if (shown.now < 1f) VISIBLE else INVISIBLE
            strip.alpha = shown.now
            strip.visibility = if (shown.now > 0f || strip.hasFocus()) VISIBLE else INVISIBLE
            val from = (band - line - look.of(26)) / 2f
            name.translationY = from + (look.of(12) - from) * shown.now
            count.translationY = name.translationY
            var x = inset - scroll.now
            var before = 0
            cards.forEach { (i, card) ->
                card.step(t)
                x += (i - before) * pitch
                before = i
                card.translationX = x
                x += (wide - slim) * card.opened.now
            }
        }
    }

    /** Its children fade each by itself, which needs no layer of its own. */
    private inner class Plain : FrameLayout(look.screen) { override fun hasOverlappingRendering() = false }

    private inner class Card(private val row: Row, private val at: Int) : FrameLayout(look.screen) {
        val opened = Slide()
        private lateinit var episode: Episode
        private val picture = ImageView(look.screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private val name = look.words("", 14).apply { letterSpacing = -.015f; ellipsize = TextUtils.TruncateAt.END }
        private val state = look.oneLine("", 12)
        private val mark = ImageView(look.screen).apply { // watched
            background = look.face(SearchLook.WARM, 12)
            setImageResource(R.drawable.ic_check)
            setColorFilter(SearchLook.INK)
            look.of(4).let { setPadding(it, it, it, it) }
            visibility = GONE
        }
        private var number: TextView? = null // in place of a missing picture
        private var open: Open? = null
        private var pictured: Pair<String?, Boolean>? = null
        private var edge = slim
        private val paint = Paint()

        init {
            isFocusable = true
            look.round(this, 14) { edge }
            addView(picture, LayoutParams(wide, card - panel))
            addView(name, LayoutParams(slim - look.of(23), -2).apply { leftMargin = look.of(12); topMargin = card - panel + look.of(9) })
            addView(state, LayoutParams(slim - look.of(23), -2, Gravity.BOTTOM).apply { leftMargin = look.of(12); bottomMargin = look.of(10) })
            addView(mark, LayoutParams(look.of(24), look.of(24)).apply { topMargin = look.of(10) })
            setOnFocusChangeListener { _, has ->
                val r = rows.indexOf(row)
                if (!has || r < 0) return@setOnFocusChangeListener
                active = r
                row.at = at
                aim()
                run()
            }
        }

        override fun hasOverlappingRendering() = false

        fun bind(next: Episode) {
            episode = next
            val color = if (next.aired) SearchLook.LIGHT else SearchLook.SOFT
            contentDescription = listOfNotNull(row.season.name, next.title, next.state.ifEmpty { null }).joinToString(", ")
            name.text = next.title
            name.setTextColor(color)
            // Three lines of a long title, or four smaller ones.
            for ((size, lines) in listOf(14 to 3, 12 to 4)) {
                name.fit(size, 1.24f)
                name.maxLines = 20
                name.measure(MeasureSpec.makeMeasureSpec(slim - look.of(23), MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED)
                val fits = name.lineCount <= lines
                name.maxLines = lines
                if (fits) break
            }
            state.text = next.state
            state.setTextColor(color)
            mark.visibility = if (next.seen) VISIBLE else GONE
            open?.bind(next)
            setOnClickListener(if (next.aired) OnClickListener { onOpen(episode.video) } else null)
            isClickable = next.aired
            setOnLongClickListener { onHold(episode.video); true }
            val want = next.video.id to next.blur
            if (want != pictured) {
                pictured = want
                picture.colorFilter = null
                number?.let(::removeView)
                number = null
                Images.load(next.video.thumbnail, picture, wide, look = if (next.blur) Images.blurred else null, failed = { numbered(next.video) }) {
                    colour(next, picture, ::tint)
                }
            }
            tint()
            invalidate()
        }

        private fun numbered(video: Video) {
            standIn(video, picture)
            tint()
            number = look.words("${video.episode}", 92).apply { gravity = Gravity.CENTER; letterSpacing = -.04f; translationX = picture.translationX }
                .also { addView(it, 1, LayoutParams(wide, card - panel)) }
        }

        fun widen() {
            if (open == null) open = Open().also { it.alpha = 0f; addView(it, LayoutParams(wide, panel, Gravity.BOTTOM)); it.bind(episode) }
        }

        fun step(t: Float) {
            opened.step(t)
            val now = opened.now
            val width = (slim + (wide - slim) * now).roundToInt()
            if (width != edge) { edge = width; invalidateOutline() }
            picture.translationX = (width - wide) / 2f
            number?.translationX = picture.translationX
            picture.alpha = if (episode.aired) 1f else .55f + .45f * now // not to be seen yet
            mark.translationX = (width - look.of(34)).toFloat()
            name.alpha = (1 - now * 2.2f).coerceAtLeast(0f)
            state.alpha = name.alpha
            open?.let { it.alpha = ((now - .4f) / .6f).coerceIn(0f, 1f); it.visibility = if (it.alpha > 0f) VISIBLE else INVISIBLE }
            tint()
        }

        /** From the picture's colour to light, as it opens. */
        private fun tint() = setBackgroundColor(mix(colours[episode.video.id] ?: PLAIN, SearchLook.LIGHT, opened.now))

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            val share = episode.progress ?: return
            val foot = (card - panel).toFloat()
            paint.color = 0x80000000.toInt() or (SearchLook.INK and 0xFFFFFF)
            canvas.drawRect(0f, foot - look.of(5), edge.toFloat(), foot, paint)
            paint.color = SearchLook.WARM
            canvas.drawRect(0f, foot - look.of(5), edge * share, foot, paint)
        }
    }

    /** What the open card says, in dark letters. */
    private inner class Open : FrameLayout(look.screen) {
        private val room = wide - look.of(32)
        private val name = look.words("", 18, SearchLook.INK).apply { letterSpacing = -.022f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        private val about = look.words("", 13, 0xE00B0A09.toInt(), bold = false).apply { ellipsize = TextUtils.TruncateAt.END; fit(13, 1.34f) }
        private val state = look.oneLine("", 12, SearchLook.INK)

        init {
            val side = look.of(16)
            addView(name, LayoutParams(room, -2).apply { leftMargin = side; topMargin = look.of(9) })
            addView(about, LayoutParams(room, -2).apply { leftMargin = side })
            addView(state, LayoutParams(room, -2, Gravity.BOTTOM).apply { leftMargin = side; bottomMargin = look.of(10) })
        }

        override fun hasOverlappingRendering() = false

        fun bind(episode: Episode) {
            name.text = episode.title
            // On one line, a little smaller if that helps; else on two, with one line of the story.
            val lines = if (listOf(18, 16).any { name.fit(it, 1.16f); name.paint.measureText(episode.title) <= room }) 1 else 2
            about.text = episode.video.overview.orEmpty()
            about.maxLines = if (lines == 1) 2 else 1
            (about.layoutParams as LayoutParams).topMargin = look.of(if (lines == 1) 33 else 49)
            about.requestLayout()
            state.text = listOfNotNull(episode.state.ifEmpty { null }, episode.date.takeIf { episode.aired }).joinToString("  ·  ")
        }
    }

    private fun TextView.fit(size: Number, leading: Float) {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, look.of(size).toFloat())
        setLineSpacing(look.of(size.toFloat() * leading) - paint.getFontMetricsInt(null).toFloat(), 1f)
    }

    /** A check mark before the words, or none. */
    private fun TextView.check(on: Boolean, color: Int, size: Int) {
        val mark = if (!on) null else look.screen.getDrawable(R.drawable.ic_check)?.mutate()?.apply { setTint(color); setBounds(0, 0, look.of(size), look.of(size)) }
        setCompoundDrawables(mark, null, null, null)
        compoundDrawablePadding = look.of(5)
    }

    private companion object {
        const val CARDS_TOP = 47 // units below the season's own top
        const val BEFORE = 5 // cards kept left of the remote's, and right of it
        const val AFTER = 7
        const val PLAIN = 0xFF2A2622.toInt() // a card whose picture isn't there yet
    }
}

/** [a] turning into [b], as [t] goes from 0 to 1. */
internal fun mix(a: Int, b: Int, t: Float): Int {
    fun part(shift: Int) = ((a ushr shift and 255) + ((b ushr shift and 255) - (a ushr shift and 255)) * t).roundToInt().coerceIn(0, 255) shl shift
    return part(24) or part(16) or part(8) or part(0)
}
