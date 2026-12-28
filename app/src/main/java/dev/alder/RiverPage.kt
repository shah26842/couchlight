package dev.alder

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.alder.MainActivity.Item
import kotlin.math.abs
import kotlin.math.roundToInt

/** What My library asks of the screen it is on. */
internal interface RiverHost : SayingHost {
    /** None once the title has left the library. */
    fun item(id: String): Item?

    /** Where the viewer is in a title, or when it came into the library; null when there's nothing to say. */
    fun state(item: Item): String?
}

/** Titles of the library that are at the same point: [rows] of them, one above the other. */
internal data class Shoal(val name: String, val rows: Int, val ids: List<String>)

/** Where a poster of the river is: in which group and column, how far down in how many [rows], and its place and size. */
internal class Berth(val group: Int, val column: Int, val row: Int, val rows: Int, val x: Float, val y: Float, val w: Float, val h: Float) {
    val middle get() = y + h / 2
}

/** Where a group begins, and how far it reaches. */
internal class Reach(val x: Float, val w: Float)

/** The whole river: the [berths] of all posters in their order, which of them are in each of the [columns], and how [wide] it is. */
internal class River(val berths: List<Berth>, val columns: List<IntRange>, val groups: List<Reach>, val wide: Float) {
    /** The poster of [column] that is nearest to a height; null when there's no such column. */
    fun near(column: Int, height: Float): Int? = columns.getOrNull(column)?.minByOrNull { abs(berths[it].middle - height) }

    /** The posters in the columns that can be seen from [from] to [until]: they lie in a row, whatever their number. */
    fun seen(from: Float, until: Float): IntRange {
        val first = columns.binarySearch { if (berths[it.first].run { x + w } > from) 1 else -1 }.let { -it - 1 }
        val end = columns.binarySearch { if (berths[it.first].x >= until) 1 else -1 }.let { -it - 1 }
        return if (first >= end) IntRange.EMPTY else columns[first].first..columns[end - 1].last
    }
}

/**
 * Sets the groups of a library beside each other. [groups] says how many titles each has and in how many rows they stand;
 * all of them are [high] together, so the more rows, the smaller the posters. A single row leaves room for the poster in use
 * to grow. A group is at least as wide as its name in [heads].
 */
internal fun river(groups: List<Pair<Int, Int>>, heads: List<Float>, high: Float, gap: Float, between: Float): River {
    val berths = ArrayList<Berth>(); val columns = ArrayList<IntRange>(); val reaches = ArrayList<Reach>()
    var x = 0f
    groups.forEachIndexed { g, (count, rows) ->
        val h = if (rows == 1) high * ALONE else (high - (rows - 1) * gap) / rows
        val w = h * 2 / 3; val top = if (rows == 1) (high - h) / 2 else 0f
        var used = 0f
        for (from in 0 until count step rows) {
            val first = berths.size
            for (row in 0 until minOf(rows, count - from)) berths += Berth(g, columns.size, row, rows, x + used, top + row * (h + gap), w, h)
            columns += first until berths.size
            used += w + gap
        }
        val wide = if (count == 0) 0f else maxOf(used - gap, heads[g])
        reaches += Reach(x, wide)
        if (count > 0) x += wide + between
    }
    return River(berths, columns, reaches, (x - between).coerceAtLeast(0f))
}

private const val ALONE = .8f // how much of the height the posters of a single row have

/**
 * My library, from now to then: a river of posters that flows to the right. Shows with new episodes come first, and are the
 * largest. Then in two rows what the viewer is in the middle of, in three what isn't started, and in four, small,
 * everything that's watched. The one that the remote is on is a bit larger and stays bright. The line at the
 * foot says what it is.
 */
@SuppressLint("ViewConstructor")
internal class RiverPage(look: SearchLook, override val host: RiverHost, clock: SoftClock) : SayingPage(look, host, clock, listOf(40f, 36f, 32f), 127f) {
    private val stage = FrameLayout(look.screen).apply { clipChildren = false } // comes in as a whole
    private val flow = Flow()
    private val bank = Bank()
    private val heads = FrameLayout(look.screen).apply { clipChildren = false }
    private val foot = FrameLayout(look.screen)
    private var ids = emptyList<String>()
    private var shoals = emptyList<Shoal>()
    private var keys = emptyList<String>() // of the posters: a title that goes to another group gets another one
    private var river = River(emptyList(), emptyList(), emptyList(), 0f)
    private var names = emptyList<Head>()
    private val posters = HashMap<String, Poster>()
    private var at = 0
    private var lane = 0f // the height that the remote keeps to on its way to the side
    private var line: Line? = null
    private var glide: ValueAnimator? = null
    private val scroll = Slide(); private val down = Slide()
    private val view = look.width - look.left - look.of(24) // how much of the river the screen shows
    private var comes = false
    private val pen = look.oneLine("", HEAD).paint

    override val count get() = ids.size
    override val item get() = ids.getOrNull(at)?.let(host::item)

    init {
        bank.addView(flow, LayoutParams(-1, -1))
        stage.addView(bank, LayoutParams(-1, -1).apply { leftMargin = look.of(EDGE) })
        stage.addView(heads, LayoutParams(-1, -1))
        addView(stage, LayoutParams(-1, -1))
        addView(foot, LayoutParams(-1, look.of(30)).apply { leftMargin = look.left; topMargin = look.of(LINE - 15) })
        finish(noneTop = 330)
    }

    // ---------- what there is ----------

    override fun clear() {
        super.clear()
        glide?.cancel()
        removeCallbacks(writes)
        posters.values.forEach(::letGo)
        posters.clear()
        flow.removeAllViews()
        heads.removeAllViews()
        foot.removeAllViews()
        names = emptyList()
        ids = emptyList()
        shoals = emptyList()
        keys = emptyList()
        river = River(emptyList(), emptyList(), emptyList(), 0f)
        line = null
        at = 0
        lane = 0f
        scroll.aim(0f, true); down.aim(0f, true)
        stage.animate().cancel()
    }

    /** The library as it is now. The remote stays on its title, or on the one that takes its place in the group; when it's [anew], it goes to the first. */
    fun show(list: List<Shoal>, anew: Boolean = false) {
        // Nothing moved: only what's on the posters can be different.
        if (known && !anew && list == shoals) { came(); posters.values.forEach { it.update() }; return write() }
        val before = keys
        ids = list.flatMap { it.ids }
        shoals = list
        keys = list.flatMapIndexed { group, shoal -> shoal.ids.map { "$group:$it" } }
        // From the first title nobody has gone anywhere yet, so the page stays at its start. A title that goes to another
        // group, because it was marked as watched say, leaves the remote with those that were beside it.
        at = if (anew || !known || at == 0) 0 else placeInRedrawnRow(before, at, keys).coerceAtLeast(0)
        val wide = list.map { head -> pen.measureText(head.name + "  " + head.ids.size) }
        river = river(list.map { it.ids.size to it.rows }, wide, look.of(HIGH).toFloat(), look.of(GAP).toFloat(), look.of(BETWEEN).toFloat())
        lane = river.berths.getOrNull(at)?.middle ?: 0f
        heads.removeAllViews()
        names = list.mapIndexed { i, shoal -> Head(shoal, wide[i], river.groups[i]).also { if (shoal.ids.isNotEmpty()) heads.addView(it.view, LayoutParams(-2, look.of(20))) } }
        came()
        turn()
    }

    /** The details of [item] are in. */
    fun filled(item: Item) { if (item.id == ids.getOrNull(at)) { line?.takeIf { it.item.id == item.id }?.refresh(item); tell() } }

    // ---------- the remote ----------

    override fun go(code: Int): Boolean {
        val berth = river.berths.getOrNull(at) ?: return false
        val to = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> river.near(berth.column - 1, lane) ?: return false
            KeyEvent.KEYCODE_DPAD_RIGHT -> river.near(berth.column + 1, lane) ?: return true
            KeyEvent.KEYCODE_DPAD_UP -> if (berth.row == 0) return false else at - 1
            else -> if (at == river.columns[berth.column].last) return true else at + 1
        }
        at = to
        if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) lane = river.berths[at].middle
        turn()
        tell()
        return true
    }

    override fun turn() {
        val moves = isShown && !comes
        val berth = river.berths.getOrNull(at)
        // In a single row the others make room for the poster in use; in the smaller ones it lies over them.
        val room = berth?.takeIf { !wording && it.rows == 1 }?.let { it.w * (GROW[0] - 1) } ?: 0f
        val shift = berth?.takeIf { !wording }?.let { it.x + (it.w + room) / 2 - look.of(400) }?.coerceIn(0f, (river.wide + room - view).coerceAtLeast(0f)) ?: 0f
        val lies = if (phrase.form == Phrase.Form.ROLL) look.of(AWAY) else if (wording) look.of(DOWN) else 0
        val near = river.seen(shift - look.of(130), shift + look.width + look.of(60))
        // Those that the river takes past the screen on the way there stay until they are out of sight.
        val passing = river.seen(minOf(shift, scroll.now) - look.of(260), maxOf(shift, scroll.now) + look.width + look.of(260))
        val stay = HashSet<String>()
        // The latest request for a picture comes first, so the first posters are asked for last.
        for (i in passing.reversed()) {
            val key = keys[i]
            val had = posters[key]
            if (had == null && i !in near) continue
            stay += key
            val item = host.item(ids[i]) ?: continue
            val b = river.berths[i]
            // Another size is another poster: this one isn't stretched into it.
            val poster = had?.takeIf { it.fits(b) } ?: Poster(item, b).also { new ->
                had?.let(flow::quit)
                posters[key] = new
                flow.addView(new, LayoutParams(b.w.roundToInt(), b.h.roundToInt()))
                if (moves && known) { new.alpha = 0f; new.animate().alpha(1f).setDuration(200).start() }
            }
            poster.item = item
            poster.aim(b, i == at && !wording, if (berth != null && b.column > berth.column) room else 0f, shift, !moves)
        }
        posters.entries.removeAll { (key, poster) -> (key !in stay).also { if (it) flow.quit(poster) } }
        names.forEachIndexed { group, name -> name.aim(if (berth != null && group > berth.group) room else 0f, !moves) }
        scroll.aim(shift, !moves)
        down.aim(lies.toFloat(), !moves)
        glide?.cancel()
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (!moves) 0 else if (lies.toFloat() != down.now) SearchLook.TURN_MS else SearchLook.GLIDE_MS
            interpolator = SearchLook.GLIDE
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                scroll.step(t); down.step(t)
                posters.values.forEach { it.step(t) }
                names.forEach { it.step(t) }
                lay()
            }
            start()
        }
        write()
        rest()
    }

    private fun lay() {
        flow.translationX = (look.left - look.of(EDGE) - scroll.now).roundToInt().toFloat()
        flow.translationY = look.of(TOP) + down.now
        flow.invalidate()
        bank.edge = (scroll.now / look.of(20)).coerceIn(0f, 1f)
        for (name in names) name.lay(scroll.now)
        heads.translationY = look.of(HEADS) + down.now
    }

    override fun rested(item: Item) {
        val poster = keys.getOrNull(at)?.let(posters::get)
        poster?.sharpen()
        host.fill(item)
        scene(item.poster, item.art) { line?.tint(it); poster?.tint(it) }
    }

    override fun arrive() {
        comes = true
        turn()
        comes = false
        val by = look.of(Entrance.TAB)
        Entrance.rise(stage, by)
        Entrance.rise(foot, by, after = 50)
    }

    // ---------- the line at the foot ----------

    private fun write() {
        val item = item.takeIf { !wording }
        val old = line
        if (old != null && old.item.id == item?.id) return old.refresh(item)
        removeCallbacks(writes)
        old?.run { line = null; leave() }
        if (item != null) postDelayed(writes, if (held) 200 else 70)
    }

    private val writes = Runnable {
        val item = item?.takeIf { !wording && line == null } ?: return@Runnable
        line = Line(item).also { foot.addView(it, LayoutParams(-2, -1)); it.alpha = 0f; it.animate().alpha(1f).setDuration(260).start() }
    }

    /** The name of a title in its own colour, where the viewer is in it, and what it is. */
    private inner class Line(item: Item) : LinearLayout(look.screen) {
        var item = item
            private set
        private val name = look.oneLine(item.name, 18, colours[item.id] ?: SearchLook.LIGHT).apply { letterSpacing = -.028f; maxWidth = look.of(440) }
        private val state = look.oneLine("", 14, SearchLook.WARM)
        private val facts = look.oneLine("", 14)

        init {
            gravity = Gravity.CENTER_VERTICAL
            addView(name)
            addView(state, LayoutParams(-2, -2).apply { marginStart = look.of(12) })
            addView(facts, LayoutParams(-2, -2).apply { marginStart = look.of(7) })
            refresh(item)
        }

        override fun hasOverlappingRendering() = false

        fun refresh(now: Item) {
            item = now
            val said = host.state(item)
            state.text = said.orEmpty()
            state.visibility = if (said == null) GONE else VISIBLE
            val used = minOf(name.paint.measureText(item.name), look.of(440).toFloat()) + state.paint.measureText(said.orEmpty())
            facts.fitGenres(view - used.roundToInt() - look.of(40)) { genres ->
                val what = host.facts(item, genres)
                withStars(if (said == null || what.isEmpty()) what else Screen.DOT.trimStart() + what, look.screen)
            }
        }

        fun tint(colour: Int) {
            val to = lighter(colour, .76f)
            if (colours.put(item.id, to) == null) ValueAnimator.ofFloat(0f, 1f).apply { duration = 300; addUpdateListener { name.setTextColor(mix(SearchLook.LIGHT, to, it.animatedValue as Float)) }; start() }
        }

        fun leave() { animate().alpha(0f).setStartDelay(0).setDuration(110).withEndAction { foot.removeView(this) }.start() }
    }

    private val colours = HashMap<String, Int>() // of the titles that the remote was on

    // ---------- the river ----------

    /** Where the posters leave the page they fade, before they reach the menu. */
    private inner class Bank : FrameLayout(look.screen) {
        var edge = 0f
            set(value) { if (field != value) { field = value; invalidate() } }

        init { clipChildren = false; isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(look.left - look.of(EDGE) + look.of(3)); setWillNotDraw(false) }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { clipBounds = android.graphics.Rect(0, 0, w, h) }

        override fun getLeftFadingEdgeStrength() = edge
        override fun getRightFadingEdgeStrength() = 0f
        override fun hasOverlappingRendering() = false
    }

    private inner class Flow : FrameLayout(look.screen) {
        private val halo = Halo(2 / 3f)

        init { clipChildren = false }

        override fun hasOverlappingRendering() = false

        /** The chosen poster stands before the others, in its own light. */
        override fun drawChild(canvas: Canvas, child: View, time: Long): Boolean {
            if (child is Poster && child.lit.now > 0f) {
                val w = child.width * child.scaleX; val h = child.height * child.scaleY
                val x = child.translationX + (child.width - w) / 2; val y = child.translationY + (child.height - h) / 2
                halo.draw(canvas, x, y, w, h, SearchLook.INK, .6f * child.lit.now)
                child.light?.let { halo.draw(canvas, x, y, w, h, it, .4f * child.lit.now) }
            }
            return super.drawChild(canvas, child, time)
        }

        fun quit(poster: Poster) { poster.animate().alpha(0f).setDuration(if (poster.isShown) 160 else 0).withEndAction { removeView(poster); letGo(poster) }.start() }
    }

    /** The name of a group and how many titles it has. It stays at the left while the group passes. */
    private inner class Head(shoal: Shoal, private val wide: Float, private val reach: Reach) {
        val view: TextView = look.oneLine("", HEAD).apply {
            gravity = Gravity.CENTER_VERTICAL
            text = android.text.SpannableString("${shoal.name}  ${shoal.ids.size}").apply { setSpan(android.text.style.ForegroundColorSpan(0x80FBF7F0.toInt()), shoal.name.length, length, 0) }
        }

        private val aside = Slide()

        fun aim(room: Float, atOnce: Boolean) = aside.aim(room, atOnce)
        fun step(t: Float) = aside.step(t)

        fun lay(shift: Float) {
            val from = reach.x + aside.now
            val x = shift.coerceIn(from, (from + reach.w - wide).coerceAtLeast(from)) - shift
            view.translationX = look.left + x
            view.alpha = (1 + x / (wide * .4f)).coerceIn(0f, 1f)
            view.visibility = if (view.alpha > 0f && x < look.width) VISIBLE else INVISIBLE
        }
    }

    private inner class Poster(var item: Item, private var berth: Berth) : ImageView(look.screen) {
        private val x = Slide(); private val y = Slide(); private val size = Slide(); private val shade = Slide()
        val lit = Slide()
        private var fresh = true
        private var seen = false
        private var lost = false
        private val mark = look.of(listOf(20, 16, 14, 12)[berth.rows - 1]).let { WatchedMark(look.screen, it, it * 2 / 5) }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        /** The light shade of its colour, once that's known. */
        var light = colours[item.id]
            private set

        init {
            scaleType = ScaleType.CENTER_CROP
            setBackgroundColor(hsl(ownHue(0, item.id.hashCode() and 0xFF), .14f, .13f))
            look.round(this, CORNERS[berth.rows - 1])
            WatchedTitles.follow(this, item.type, item.id) { seen = it; invalidate() }
            var empty = false
            Images.load(item.poster, this, (berth.w * 1.2f).roundToInt(), orElse = item.art, failed = { lost = true; invalidate() }) {
                if (empty) android.animation.ObjectAnimator.ofInt(this, "imageAlpha", 0, 255).setDuration(160).start()
            }
            empty = drawable == null
        }

        private var sharp = false
        private val frame = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; color = SearchLook.WARM }

        /** The one that the remote stays on gets its picture in full size; the many others do with small ones. */
        fun sharpen() {
            if (sharp || lost) return
            sharp = true
            Images.load(item.poster, this, maxOf((berth.w * GROW[berth.rows - 1]).roundToInt(), 320), orElse = item.art)
        }

        /** Another state of the same title. */
        fun update() { host.item(item.id)?.let { if (it !== item) { item = it; invalidate() } } }

        override fun hasOverlappingRendering() = false

        fun fits(b: Berth) = b.w.roundToInt() == berth.w.roundToInt()

        fun tint(colour: Int) { light = lighter(colour, .76f); flow.invalidate() }

        fun aim(b: Berth, on: Boolean, aside: Float, shift: Float, atOnce: Boolean) {
            berth = b
            val now = atOnce || fresh
            fresh = false
            // It grows from its middle, but stays on the page.
            val grown = if (on) GROW[b.rows - 1] else 1f
            val w = b.w * grown; val h = b.h * grown
            val cx = if (!on) b.x + b.w / 2 + aside else if (b.rows == 1) b.x + w / 2 else (b.x + b.w / 2).coerceIn(shift + w / 2, maxOf(shift + w / 2, shift + view + look.of(12) - w / 2))
            val cy = if (on && b.rows > 1) b.middle.coerceIn(h / 2 - look.of(4), look.of(HIGH + 4) - h / 2) else b.middle
            x.aim(cx - b.w / 2, now); y.aim(cy - b.h / 2, now); size.aim(grown, now)
            lit.aim(if (on) 1f else 0f, now)
            shade.aim(if (on) 0f else if (wording) .3f else .2f, now)
            if (now) step(1f)
        }

        fun step(t: Float) {
            for (value in listOf(x, y, size, lit)) value.step(t)
            translationX = x.now; translationY = y.now
            scaleX = size.now; scaleY = size.now
            z = lit.now // before the others
            if (shade.now != shade.aimed || seen && size.now != size.aimed) { shade.step(t); invalidate() }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (lost && drawable == null) name(canvas)
            if (item.progress > 0f) {
                val side = width * .05f; val thick = look.of(if (berth.rows == 1) 4 else 3).toFloat()
                val from = height - side - thick; val whole = width - 2 * side
                paint.color = 0x9E0B0A09.toInt()
                canvas.drawRoundRect(side, from, side + whole, from + thick, thick / 2, thick / 2, paint)
                paint.color = SearchLook.WARM
                canvas.drawRoundRect(side, from, side + maxOf(thick, whole * item.progress.coerceAtMost(1f)), from + thick, thick / 2, thick / 2, paint)
            }
            if (seen) { // it doesn't grow as much as the poster
                val less = 1 - (1 - .62f) * (size.now - 1).coerceIn(0f, 1f)
                mark.setBounds(0, 0, (width / less).roundToInt(), (height / less).roundToInt())
                canvas.save(); canvas.scale(less, less); mark.draw(canvas); canvas.restore()
            }
            if (shade.now > 0f) canvas.drawColor(((shade.now * 255).roundToInt() shl 24) or (SearchLook.INK and 0xFFFFFF))
            if (lit.now > 0f) { // a thin frame around the one in use: among bright posters a dark one would hardly show without
                val thick = look.of(2) / size.now
                val round = look.of(CORNERS[berth.rows - 1]) - thick / 2
                frame.strokeWidth = thick
                frame.alpha = (lit.now * 255).roundToInt()
                canvas.drawRoundRect(thick / 2, thick / 2, width - thick / 2, height - thick / 2, round, round, frame)
            }
        }

        /** In place of a poster that can't be had. */
        private fun name(canvas: Canvas) {
            val room = width - look.of(10)
            val pen = TextPaint(this@RiverPage.pen).apply { textSize = look.of(listOf(24, 14, 11, 9)[berth.rows - 1]).toFloat(); color = SearchLook.LIGHT }
            val words = StaticLayout.Builder.obtain(item.name, 0, item.name.length, pen, room).setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(5).setEllipsize(TextUtils.TruncateAt.END).build()
            canvas.save()
            canvas.translate(look.of(5).toFloat(), (height - words.height) / 2f)
            words.draw(canvas)
            canvas.restore()
        }
    }

    private companion object { // units
        const val TOP = 104 // of the posters
        const val EDGE = 48 // where the last of them is gone, beside the menu
        const val HIGH = 368
        const val GAP = 8
        const val BETWEEN = 28 // two groups
        const val HEADS = 78 // the names of the groups
        const val HEAD = 14
        const val LINE = 504 // the middle of the line at the foot
        const val DOWN = 122 // how far the river goes down below the large sentence
        const val AWAY = 228 // and below an open word
        val CORNERS = listOf(13, 10, 8, 6) // of the posters, by the rows of their group
        val GROW = listOf(1.12f, 1.2f, 1.3f, 1.5f) // the poster in use, by the rows of its group: a bit larger than the others, not more
    }
}
