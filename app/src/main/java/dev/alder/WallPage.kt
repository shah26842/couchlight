package dev.alder

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import dev.alder.MainActivity.Item
import kotlin.math.ceil
import kotlin.math.roundToInt

/** What Discover's wall asks of the screen it is on. */
internal interface WallHost : SayingHost {
    /** The remote is near the end of the titles there are. */
    fun more()
}

/** Where a picture of the wall is, and how large. */
internal class Cell(val x: Float, val y: Float, val w: Float, val h: Float)

/** The sizes of a wall: [w] by [h] for a picture, and [openW] by [openH] for the one that the remote is on. */
internal class WallShape(val columns: Int, val w: Float, val h: Float, val openW: Float, val openH: Float) {
    /** How much of the row above, and of the one below, the open picture covers. */
    val over = (openH - h) / 2

    /** How wide the others in its row are. */
    val beside = (columns * w - openW) / (columns - 1)

    /**
     * Where the picture at [place] is while the one at [chosen] is open; -1 when none is. Its row makes room for it. The
     * first row has nothing above it to cover, so there the picture grows down, and the rows below make room as well.
     */
    fun cell(place: Int, chosen: Int): Cell {
        val row = place / columns; val column = place % columns
        val openRow = if (chosen < 0) -1 else chosen / columns; val open = chosen.mod(columns)
        val down = if (openRow == 0 && row > 0) over else 0f
        return when {
            place == chosen -> Cell(open * beside, if (row == 0) 0f else row * h - over, openW, openH)
            row == openRow -> Cell(if (column < open) column * beside else openW + (column - 1) * beside, row * h, beside, if (row == 0) h + over else h)
            else -> Cell(column * w, row * h + down, w, h)
        }
    }

    /**
     * Where an arrow leads from [place] among [count] pictures: Left and Right read the wall like a page, on from the end of a
     * row to the start of the next. It's the same place at the end of the wall, and null where the arrow leaves it.
     */
    fun step(code: Int, place: Int, count: Int): Int? = when (code) {
        KeyEvent.KEYCODE_DPAD_LEFT -> (place - 1).takeIf { it >= 0 }
        KeyEvent.KEYCODE_DPAD_RIGHT -> minOf(place + 1, count - 1)
        KeyEvent.KEYCODE_DPAD_UP -> (place - columns).takeIf { it >= 0 }
        else -> if (place / columns == (count - 1) / columns) place else minOf(place + columns, count - 1)
    }

    /** How many rows have left the screen at the top: the open one has one row above it, until the last ones are in view. */
    fun gone(chosen: Int, count: Int): Int = if (chosen < 0) 0 else (chosen / columns - 1).coerceIn(0, ((count - 1) / columns - 2).coerceAtLeast(0))
}

/**
 * Discover: a wall of wide pictures with the names of their titles, from the menu to the edge of the screen. The one that
 * the remote is on is larger and says what it is; the others in its row make room for it. The sentence above says which
 * titles these are.
 */
@SuppressLint("ViewConstructor")
internal class WallPage(look: SearchLook, override val host: WallHost, clock: SoftClock) : SayingPage(look, host, clock, listOf(46f, 42f, 38f, 34f), TURNING.toFloat()) {
    private val wide = (look.width - look.left) / COLUMNS.toFloat()
    private val high = (wide * 9 / 16).roundToInt().toFloat()
    private val shape = WallShape(COLUMNS, wide, high, wide * OPEN, (wide * OPEN * 9 / 16).roundToInt().toFloat())
    private val stage = FrameLayout(look.screen).apply { clipChildren = false } // comes in as a whole
    private val wall = Wall()
    private val shade = View(look.screen).apply { background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xC70B0A09.toInt(), 0x000B0A09)); alpha = 0f } // behind the clock

    private var items = emptyList<Item>()
    private var whole = false // there are no more of them than these
    private var at = 0
    private val tiles = HashMap<Int, Tile>()
    private var glide: ValueAnimator? = null
    private val scroll = Slide()
    private val dark = Slide() // over the pictures while the remote is in the sentence

    // A short last row waits for the titles that follow it.
    override val count get() = if (whole) items.size else items.size / COLUMNS * COLUMNS
    override val item get() = items.getOrNull(at)

    init {
        stage.addView(wall, LayoutParams(-1, -1).apply { leftMargin = look.left })
        addView(stage, LayoutParams(-1, -1))
        addView(shade, LayoutParams(-1, look.of(110)))
        finish(noneTop = 360)
        scroll.aim(look.of(TOP).toFloat(), true)
    }

    // ---------- what there is ----------

    override fun clear() {
        super.clear()
        glide?.cancel()
        removeCallbacks(ahead)
        tiles.values.forEach { letGo(it) }
        tiles.clear()
        wall.removeAllViews()
        items = emptyList()
        at = 0
        scroll.aim(look.of(TOP).toFloat(), true)
        dark.aim(0f, true)
        stage.animate().cancel()
        lay()
    }

    /** Other titles: each picture melts over the one that was in its place. [from]: the one to be on. */
    fun show(list: List<Item>, whole: Boolean, from: Int = 0) {
        items = list
        this.whole = whole
        at = from.coerceIn(0, (count - 1).coerceAtLeast(0))
        tiles.entries.removeAll { (place, tile) -> (place >= count).also { if (it) wall.quit(tile) } }
        for ((place, tile) in tiles) tile.show(items[place])
        came()
        turn()
    }

    /** More of the same titles. */
    fun add(list: List<Item>, whole: Boolean) {
        items = list
        this.whole = whole
        turn()
    }

    /** Which title the remote is on, to come back to it. */
    val chosen get() = at

    /** The details of [item] are in. */
    fun filled(item: Item) { tiles.values.forEach { if (it.item === item) it.refresh() }; if (item === this.item) tell() }

    // ---------- the remote ----------

    override fun go(code: Int): Boolean {
        val to = shape.step(code, at, count) ?: return false
        if (to != at && to in 0 until count) goTo(to)
        return true
    }

    /** From further down to the first row; from there Back leads on. */
    override fun goBack(): Boolean = (at >= COLUMNS).also { if (it) goTo(at % COLUMNS) }

    private fun goTo(place: Int) {
        at = place
        turn()
        tell()
    }

    override fun turn() {
        val chosen = if (wording || count == 0) -1 else at
        val gone = shape.gone(chosen, count)
        val far = maxOf(0, gone - 2) * COLUMNS until (gone + 6) * COLUMNS
        tiles.entries.removeAll { (place, tile) -> (place !in far).also { if (it) wall.quit(tile) } }
        make(maxOf(0, gone - 1)..gone + (if (wording) 2 else 3))
        val lies = if (wording) look.of(LOW).toFloat() else look.of(TOP) - gone * high
        val moves = isShown && !comes
        for (tile in tiles.values) tile.aim(chosen, lies, !moves)
        scroll.aim(lies, !moves)
        dark.aim(if (wording) DIM else 0f, !moves)
        glide?.cancel()
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (moves) SearchLook.TURN_MS else 0
            interpolator = SearchLook.GLIDE
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                scroll.step(t); dark.step(t)
                tiles.values.forEach { it.step(t) }
                lay()
            }
            start()
        }
        removeCallbacks(ahead)
        if (!wording) postDelayed(ahead, if (moves) SearchLook.TURN_MS + 40L else 100L)
        rest()
        if (!wording && at / COLUMNS >= (count - 1) / COLUMNS - 4 && count > 0 && !whole) host.more()
    }

    /** The row below the screen is made ready once the wall lies still. */
    private val ahead = Runnable {
        if (wording || count == 0) return@Runnable
        val row = shape.gone(at, count) + 4
        make(row..row)
        for (tile in tiles.values) if (tile.fresh) tile.aim(at, scroll.aimed, true)
    }

    /** The pictures in these [rows]. The latest request comes first, so the first ones are asked for last. */
    private fun make(rows: IntRange) {
        for (place in (rows.first * COLUMNS until ((rows.last + 1) * COLUMNS).coerceAtMost(count)).reversed()) if (place !in tiles)
            tiles[place] = Tile(place).also { wall.addView(it, LayoutParams(ceil(shape.openW).toInt(), ceil(shape.openH).toInt())); it.show(items[place]) }
    }

    /** Puts the wall where the screen is. The sentence goes up with it. */
    private fun lay() {
        wall.translationY = scroll.now.roundToInt().toFloat()
        val up = (look.of(TOP) - scroll.now).coerceAtLeast(0f)
        top.translationY = -minOf(up, look.of(80).toFloat())
        top.alpha = 1 - (up / (high * .6f)).coerceAtMost(1f)
        shade.alpha = (up / high).coerceAtMost(1f)
        wall.invalidate()
    }

    override fun rested(item: Item) {
        if (!wording) tiles[at]?.tell()
        for (near in listOf(at + COLUMNS, at - COLUMNS, at - 1, at + 1)) items.getOrNull(near)?.let(host::fill)
        host.fill(item)
        scene(item.art, item.poster)
    }

    private var comes = false

    override fun arrive() {
        comes = true
        turn()
        comes = false
        val by = look.of(Entrance.TAB)
        Entrance.rise(stage, by)
    }

    // ---------- the pictures ----------

    private inner class Wall : FrameLayout(look.screen) {
        private val halo = Halo(16 / 9f)

        init { clipChildren = false }

        override fun hasOverlappingRendering() = false

        /** The open picture lies over the others and darkens them around it. */
        override fun drawChild(canvas: Canvas, child: View, time: Long): Boolean {
            if (child is Tile && child.open.now > 0f) halo.draw(canvas, child.x.now, child.y.now, child.w.now, child.h.now, SearchLook.INK, .5f * child.open.now)
            return super.drawChild(canvas, child, time)
        }

        fun quit(tile: Tile) { tile.animate().alpha(0f).setDuration(if (tile.isShown) 200 else 0).withEndAction { removeView(tile); letGo(tile) }.start() }
    }

    /** A place on the wall. Another title melts over the one that was in it. */
    private inner class Tile(val place: Int) : FrameLayout(look.screen) {
        val x = Slide(); val y = Slide(); val w = Slide(); val h = Slide(); val open = Slide()
        val rise = Slide() // of the name, out from under the open picture or up from the foot of the screen
        val sink = Slide() // of the mark
        val named = Slide()
        var fresh = true
            private set
        private var dim = 0f
        private var face: Face? = null
        val item get() = face?.item

        init {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, ceil(w.now).toInt(), ceil(h.now).toInt(), open.now * look.of(12))
                    outline.alpha = 0f // no shadow of its own
                }
            }
            clipToOutline = true
        }

        override fun hasOverlappingRendering() = false

        // Only the pictures are darkened: where there are none, the background stays as it is.
        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            dim = dark.now
            if (dim > 0f) canvas.drawColor((dim * 255).roundToInt() shl 24 or (SearchLook.INK and 0xFFFFFF))
        }

        fun show(item: Item) {
            val old = face
            if (old?.item === item) return
            val new = Face(item, this)
            face = new
            addView(new, LayoutParams(-1, -1))
            if (old == null) return new.load(null)
            // In a small wave, from the left to the right, each once its picture is there.
            new.alpha = 0f
            new.load {
                if (face !== new) return@load
                new.animate().alpha(1f).setStartDelay((place / COLUMNS).coerceAtMost(3) * 60L + place % COLUMNS * 45L).setDuration(320).withEndAction {
                    for (i in childCount - 1 downTo 0) getChildAt(i).let { if (it !== new) { removeView(it); letGo(it) } }
                }.start()
            }
        }

        fun aim(chosen: Int, top: Float, atOnce: Boolean) {
            val cell = shape.cell(place, chosen)
            val now = atOnce || fresh
            fresh = false
            x.aim(cell.x, now); y.aim(cell.y, now); w.aim(cell.w, now); h.aim(cell.h, now)
            open.aim(if (place == chosen) 1f else 0f, now)
            if (place != chosen) face?.hush()
            // A name or a mark that the open picture would cover steps aside, and so does one below the foot of the screen.
            val row = place / COLUMNS; val openRow = if (chosen < 0) -9 else chosen / COLUMNS
            val from = chosen.mod(COLUMNS) * shape.beside
            fun under(a: Float, b: Float) = a < from + shape.openW + look.of(7) && b > from - look.of(7)
            val lift = if (row == openRow - 1 && under(cell.x + look.of(SIDE), cell.x + look.of(SIDE + LOGO_W))) shape.over else 0f
            val foot = cell.y + top + cell.h
            val shown = minOf(look.height.toFloat(), foot) - maxOf(0f, cell.y + top)
            rise.aim(if (place == chosen || shown < look.of(95)) 0f else maxOf(lift, foot - look.height), now)
            named.aim(if (place == chosen || shown >= look.of(95)) 1f else 0f, now)
            sink.aim(if (row == openRow + 1 && under(cell.x + cell.w - look.of(30), cell.x + cell.w - look.of(10))) shape.over else 0f, now)
            if (now) step(1f, all = true)
        }

        private val spot = arrayOf(x, y)
        private val form = arrayOf(w, h, open, rise, sink, named)

        /** Only what changes is drawn again: with each step that's a few pictures of all those on the wall. */
        fun step(t: Float, all: Boolean = false) {
            if (dim != dark.now) invalidate()
            if (all || spot.any { it.moves }) {
                for (value in spot) value.step(t)
                translationX = x.now
                translationY = y.now
            }
            if (!all && form.none { it.moves }) return
            for (value in form) value.step(t)
            z = open.now // over the others
            invalidateOutline()
            for (i in 0 until childCount) (getChildAt(i) as Face).fit()
        }

        fun tell() { face?.tell() }
        fun refresh() { face?.refresh() }
    }

    /** What a title looks like in its [tile]: its picture, its name, and in the open one what it is. */
    private inner class Face(val item: Item, private val tile: Tile) : FrameLayout(look.screen) {
        private var own = hsl(ownHue(0, item.id.hashCode() and 0xFF), .14f, .1f + tile.place % 3 * .012f) // the dark colour of its picture
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val place = RectF()
        private var seen = false
        private var told: Told? = null
        private var sharp = false
        private var nameless = false

        private val art = object : ImageView(look.screen) {
            var clear = 1f
                set(value) { field = value; invalidate() }

            override fun onDraw(canvas: Canvas) {
                val w = tile.w.now; val h = tile.h.now
                canvas.drawColor(own)
                (drawable as? BitmapDrawable)?.bitmap?.let { bitmap ->
                    val scale = maxOf(w / bitmap.width, h / bitmap.height)
                    val x = (w - bitmap.width * scale) / 2; val y = (h - bitmap.height * scale) * if (bitmap.height > bitmap.width) .25f else .5f
                    place.set(x, y, x + bitmap.width * scale, y + bitmap.height * scale)
                    paint.alpha = (clear * 255).roundToInt()
                    canvas.drawBitmap(bitmap, null, place, paint)
                }
                val open = tile.open.now
                paint.color = own
                if (open < 1) {
                    paint.alpha = ((1 - open) * 51).roundToInt()
                    canvas.drawRect(0f, 0f, w, h, paint)
                    // The ground of the name goes up with it.
                    val foot = h - minOf(tile.rise.now, shape.over) + shape.over
                    place.set(0f, foot - look.of(155), w, foot)
                    paint.alpha = ((1 - open) * 255).roundToInt()
                    canvas.drawBitmap(Grounds.name, null, place, paint)
                    if (foot < h) canvas.drawRect(0f, foot, w, h, paint)
                }
                if (open > 0) {
                    place.set(0f, h * .2f, w, h)
                    paint.alpha = (open * 255).roundToInt()
                    canvas.drawBitmap(Grounds.words, null, place, paint)
                }
            }
        }

        private val logo = object : ImageView(look.screen) {
            override fun onDraw(canvas: Canvas) {
                val d = drawable?.takeIf { it.intrinsicWidth > 0 && it.intrinsicHeight > 0 } ?: return
                val form = d.intrinsicWidth / d.intrinsicHeight.toFloat()
                val open = tile.open.now
                fun between(a: Float, b: Float) = a + (b - a) * open
                val w = between(minOf(look.of(LOGO_W).toFloat(), look.of(LOGO_H) * form), minOf(look.of(OPEN_LOGO_W).toFloat(), look.of(OPEN_LOGO_H) * form))
                val x = between(look.of(SIDE).toFloat(), look.of(OPEN_SIDE).toFloat())
                val foot = foot()
                d.setBounds(x.roundToInt(), (foot - w / form).roundToInt(), (x + w).roundToInt(), foot.roundToInt())
                d.draw(canvas)
            }
        }

        // For a title without a logo.
        private val name = look.words(item.name, 16).apply {
            letterSpacing = -.02f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.BOTTOM
            visibility = GONE
        }
        private val mark = WatchedMark(look.screen, look.of(20))

        init {
            addView(art, LayoutParams(-1, -1))
            addView(logo, LayoutParams(-1, -1))
            addView(name, LayoutParams(look.of(LOGO_W + 24), look.of(NAME_H)))
            name.pivotX = 0f; name.pivotY = look.of(NAME_H).toFloat()
            WatchedTitles.follow(this, item.type, item.id) { seen = it; invalidate() }
        }

        override fun hasOverlappingRendering() = false

        /** Where the name stands, from the top of the tile. */
        private fun foot() = (tile.h.now - look.of(FOOT) - tile.rise.now).let { it + (tile.h.now - look.of(OPEN_FOOT) - it) * tile.open.now }

        fun fit() {
            art.invalidate(); logo.invalidate(); invalidate()
            logo.alpha = tile.named.now
            if (nameless) {
                name.alpha = tile.named.now
                name.scaleX = 1 + .7f * tile.open.now; name.scaleY = name.scaleX
                name.translationX = look.of(SIDE) + (look.of(OPEN_SIDE) - look.of(SIDE)) * tile.open.now
                name.translationY = foot() - look.of(NAME_H)
            }
        }

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            if (!seen) return
            mark.setBounds(0, (look.of(10) + tile.sink.now).roundToInt(), (tile.w.now - look.of(10)).roundToInt(), tile.h.now.roundToInt())
            mark.draw(canvas)
        }

        /** Gets its picture and its logo, and does [then] once there's something to see. */
        fun load(then: (() -> Unit)?) {
            var waits = then
            fun there() { waits?.let { waits = null; it() } }
            if (then != null) postDelayed(::there, 900)
            title()
            picture(ceil(wide).toInt(), ::there)
        }

        private fun title() {
            fun words() { nameless = true; name.visibility = VISIBLE; fit() }
            if (item.logo == null) { if (item.settled) words() else host.fill(item); return }
            Images.load(item.logo, logo, look.of(OPEN_LOGO_W), look = SearchLook.lightLogo, failed = ::words) { nameless = false; name.visibility = GONE }
        }

        private fun picture(width: Int, then: () -> Unit) {
            val had = art.drawable != null
            fun fades() { if (!had && isShown) ValueAnimator.ofFloat(0f, 1f).apply { duration = 180; addUpdateListener { art.clear = it.animatedValue as Float }; start() } }
            var empty = false
            Images.load(item.art ?: Images.backgroundFor(item.id), art, width, orElse = item.poster, urgent = width > ceil(wide), look = SceneArt.plain, failed = then) {
                SceneArt.colorOf(art)?.let { own = it }
                if (empty) fades()
                art.invalidate()
                then()
            }
            empty = art.drawable == null
        }

        /** The remote rests on it: what it is, and its picture in all its detail. */
        fun tell() {
            if (!sharp) { sharp = true; picture(ceil(shape.openW).toInt()) {} }
            // With all there is to say, if that's here soon: a rating that came later would be a jump.
            if (item.settled) say() else postDelayed(says, 600)
        }

        private val says = Runnable { say() }

        private fun say() {
            removeCallbacks(says)
            if (told != null) return
            told = Told(item).also {
                addView(it, LayoutParams(ceil(shape.openW).toInt() - 2 * look.of(OPEN_SIDE), look.of(OPEN_FOOT - 8 - 13)).apply { gravity = Gravity.BOTTOM or Gravity.START; leftMargin = look.of(OPEN_SIDE); bottomMargin = look.of(13) })
                it.alpha = 0f
                it.animate().alpha(1f).setDuration(260).start()
            }
        }

        /** The remote has gone on. */
        fun hush() { removeCallbacks(says); told?.let { told = null; it.animate().cancel(); it.animate().alpha(0f).setDuration(70).withEndAction { removeView(it) }.start() } }

        fun refresh() {
            told?.refresh()
            if (item.settled && tile.place == at && !wording && sharp) say()
            if (logo.tag == null && item.logo != null || logo.drawable == null && item.settled && !nameless) title()
            if (art.drawable == null && item.art != null) picture(ceil(wide).toInt()) {}
        }
    }

    /** What a title is, and how its story begins. */
    private inner class Told(private val item: Item) : LinearLayout(look.screen) {
        private val line = look.oneLine("", 13.5f)
        private var said: String? = null
        private val story = look.words("", 12.5f, 0xDBFBF7F0.toInt(), bold = false).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(look.of(17) - paint.getFontMetricsInt(null).toFloat(), 1f)
        }

        init {
            orientation = VERTICAL
            addView(line, LayoutParams(-1, look.of(18)))
            line.gravity = Gravity.CENTER_VERTICAL
            addView(story, LayoutParams(-1, -2).apply { topMargin = look.of(3) })
            refresh()
        }

        override fun hasOverlappingRendering() = false

        fun refresh() {
            val facts = host.facts(item, GENRES)
            if (facts == said) return
            // What comes to it later doesn't jump in.
            if (said != null && isShown) line.animate().alpha(0f).setDuration(90).withEndAction { write(); line.animate().alpha(1f).setDuration(200).start() }.start() else write()
            said = facts
        }

        private fun write() {
            line.fitGenres(ceil(shape.openW).toInt() - 2 * look.of(OPEN_SIDE), most = if (item.type == "movie") 2 else 1) { withStars(host.facts(item, it), look.screen) }
            story.text = item.about
        }
    }

    companion object { // units
        const val COLUMNS = 4
        private const val OPEN = 1.73f // how much larger the open picture is
        private const val TOP = 68 // of the wall
        private const val LOW = 312 // of the wall below the sentence
        private const val DIM = .42f
        private const val SIDE = 13
        private const val FOOT = 11
        private const val LOGO_W = 118
        private const val LOGO_H = 42
        private const val NAME_H = 44
        private const val OPEN_SIDE = 16
        private const val OPEN_FOOT = 76 // below the name in the open picture
        private const val OPEN_LOGO_W = 199
        private const val OPEN_LOGO_H = 68
    }
}

/** How dense the dark ground of a picture's words is from its top to its foot: drawn in the picture's own colour. */
private object Grounds {
    private const val H = 128

    /** Of a name. */
    val name = mask { shadeAt(1 - it, 0f to 0xFF, .29f to 0xF5, .52f to 0xD0, .73f to 0x78, 1f to 0) }

    /** Of all the words in the open picture. */
    val words = mask { shadeAt(1 - it, 0f to 0xF7, .42f to 0xC4, .62f to 0x7A, .8f to 0x32, .92f to 0x0C, 1f to 0) }

    private fun mask(dark: (Float) -> Float) = Bitmap.createBitmap(1, H, Bitmap.Config.ALPHA_8).apply {
        val alphas = java.nio.ByteBuffer.allocate(rowBytes * H)
        for (y in 0 until H) alphas.put(y * rowBytes, (dark((y + .5f) / H) * 255).roundToInt().toByte())
        copyPixelsFromBuffer(alphas)
    }
}
