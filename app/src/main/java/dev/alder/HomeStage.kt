package dev.alder

import android.animation.ValueAnimator
import android.annotation.SuppressLint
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
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.alder.MainActivity.Item
import kotlin.math.roundToInt

/** What Home's page asks of the screen it is on. */
internal interface HomeHost {
    /** Gets the details that [item] doesn't have yet. */
    fun fill(item: Item)

    /** On the ticket: the episode and its name, or a film's year and length. */
    fun place(item: Item): String

    /** On the ticket of an episode that isn't started: how long it is; null while that isn't known. */
    fun length(item: Item): String?

    /** Behind the ticket's words: the episode's own picture, or one of a film's other than its wide one; null while that isn't known. */
    fun picture(item: Item): String?

    /** Below the logo in Continue Watching: what it is, its ratings, and when it would end. */
    fun line(item: Item): String

    /** Below the logo in the other rows. */
    fun facts(item: Item): String

    /** The number alone, for the narrow slices: the first of those in [facts]. */
    fun rating(item: Item): String?
    fun stills(item: Item, done: (List<String>) -> Unit)
    fun play(item: Item)
    fun open(item: Item)

    /** OK is held on [item], in the row called [row] or in Continue Watching. */
    fun hold(item: Item, row: String?)

    /** The page's colour is another one now. */
    fun colour(value: Int)

    /** The remote went to another row, or further along one. */
    fun moved()
}

/** How far the shelf of [count] posters has moved to the left when the one at [at] is open, in units: until its end is in view. */
internal fun shelfShift(at: Int, count: Int, step: Int, open: Int, room: Int): Int = minOf(at * step, open + (count - 1) * step - room).coerceAtLeast(0)

/** How many titles stand as slices after the one at [at] of [count]: fewer near the end of a row, and none after its last title. */
internal fun slicesAfter(at: Int, count: Int): Int = (count - 1 - at).coerceIn(0, HomeStage.SLICES)

/**
 * Home. It opens on Continue Watching: a line that says something else every time, the picture of the title in use over
 * the whole screen, and below it a shelf of small posters, where the one in use is as wide as a ticket and says where the
 * viewer stopped. The TV's apps are above it, beside the clock. Every other row has a page of its own below: the title in
 * use as a large picture, the next three as tall slices at the right, and the one before it as a slice at the left, which
 * goes on under the menu. Near the end of a row there are fewer, and the picture grows into their place.
 *
 * The remote is on the page as a whole. Up and Down go from part to part, Left and Right along it.
 */
@SuppressLint("ViewConstructor")
internal class HomeStage(private val look: SearchLook, private val host: HomeHost, clock: SoftClock) : FrameLayout(look.screen) {
    private enum class Part { APPS, CONTINUE, ROWS }

    private class Row(val key: String, val title: String, var items: List<Item>, var more: ((Int) -> List<Item>)?) {
        val first = items.map { it.id }
        var at = 0
        var asking = false
    }

    private val middle = look.screen.dp(Screen.CLOCK_TOP) + clock.paint.run { -fontMetrics.top - textSize * DIGITS / 2 }.roundToInt() // of the clock's digits, which the title and the apps share
    private val scene = HomeScene(look) { colour -> dial.tint = lighter(colour, .25f); shelf.tint = lighter(colour, .25f); if (!tall) host.colour(colour) }
    private val slices = FrameLayout(look.screen)
    private val words = FrameLayout(look.screen)
    private val shelf = Shelf()
    private val dial = AppDial(look, middle, look.width - look.screen.dp(Screen.PAD) - clock.paint.measureText(if (android.text.format.DateFormat.is24HourFormat(look.screen)) "00:00" else "00:00 PM").roundToInt())
    private val title = look.oneLine("", TITLE).apply { letterSpacing = -.026f }
    private val ink = android.text.TextPaint(title.paint) // measures a line before it's there
    private var greeting: String? = null
    private val name = look.oneLine("", 12, QUIET)
    private val hint = look.oneLine("", 12, QUIET)
    private val dim = View(look.screen).apply { setBackgroundColor(SearchLook.INK); alpha = 0f } // over all but the apps, while the remote is there
    private val empty = look.words("", 17, SearchLook.SOFT, bold = false).apply { visibility = GONE; setLineSpacing(look.of(5).toFloat(), 1f) }

    private var part = Part.CONTINUE
    private var chosen = false // the viewer went somewhere: what comes in now doesn't move the remote
    private var known = false // whether there is something to continue
    private var items = emptyList<Item>()
    private var at = 0
    private var order = emptyList<String>()
    private val found = HashMap<String, Row>()
    private val waiting = HashMap<String, () -> Unit>()
    private var rowKey: String? = null
    private var wantsApps = false
    private var held = false
    private var said: Words? = null
    private var strips: Strips? = null

    private val rows get() = order.mapNotNull(found::get)
    private val row get() = rowKey?.let(found::get)

    /** What is below the apps. */
    private val under get() = if (items.isEmpty() && rows.isNotEmpty()) Part.ROWS else Part.CONTINUE
    private val tall get() = (if (part == Part.APPS) under else part) == Part.ROWS
    private val item: Item? get() = if (tall) row?.run { items.getOrNull(at) } else items.getOrNull(at)

    private val lead = look.left - look.of(26) // of the slice at the left: what is under the menu
    private val back = lead + look.of(SLICE) // the width of that slice
    private val led get() = tall && (row?.at ?: 0) > 0 // whether there is one
    private val start get() = if (led) back + look.of(24) else look.left // where the words of the page begin

    /** There is something for the remote here. */
    val filled get() = known && (items.isNotEmpty() || rows.isNotEmpty()) || part == Part.APPS

    /** The picture behind the page, for the glass of a menu over it. */
    val picture get() = scene.picture

    init {
        setBackgroundColor(SearchLook.INK)
        isFocusable = true
        noHighlight()
        addView(scene, LayoutParams(-1, -1))
        addView(slices, LayoutParams(-1, -1))
        addView(words, LayoutParams(-1, -1))
        addView(shelf, LayoutParams(-1, look.of(SHELF_ROOM), Gravity.TOP).apply { leftMargin = look.left - look.peek; topMargin = look.of(SHELF_TOP) })
        // Lines of one height around their middle, whatever the size of their letters.
        for (view in listOf(title, name)) addView(view.apply { gravity = Gravity.CENTER_VERTICAL }, LayoutParams(look.of(480), look.of(LINE)).apply { leftMargin = look.left; topMargin = middle - look.of(LINE) / 2 })
        val arrow = look.screen.getDrawable(R.drawable.ic_chevron_down)?.mutate()?.apply { setTint(QUIET); setBounds(0, 0, look.of(15), look.of(15)) }
        hint.setCompoundDrawablesRelative(arrow, null, null, null)
        hint.compoundDrawablePadding = look.of(5)
        hint.gravity = Gravity.CENTER_VERTICAL
        addView(hint, LayoutParams(look.of(480), look.of(16), Gravity.TOP).apply { leftMargin = look.left - look.of(2); topMargin = look.of(507) })
        addView(empty, LayoutParams(look.of(480), -2, Gravity.BOTTOM).apply { leftMargin = look.left; bottomMargin = look.of(110) })
        addView(dim, LayoutParams(-1, -1))
        addView(dial, LayoutParams(-1, -1))
        for (view in listOf(name, hint)) view.alpha = 0f
        dial.onChange = { if (wantsApps && dial.ready) { wantsApps = false; if (hasFocus()) goTo(Part.APPS) } else if (known && item == null) turn() else greet() }
        setOnClickListener {
            when (part) {
                Part.APPS -> dial.open()
                Part.CONTINUE -> item?.let(host::play)
                Part.ROWS -> item?.let { if (it.live) host.play(it) else host.open(it) }
            }
        }
        setOnLongClickListener {
            if (part == Part.APPS) dial.hold() else item?.let { host.hold(it, row?.title.takeIf { tall }) }
            true
        }
    }

    // ---------- what there is ----------

    /** Starts anew, with nothing on the page. */
    fun clear() {
        scene.clear()
        shelf.show(emptyList())
        strips?.let { slices.removeView(it); letGo(it) }
        strips = null
        said?.let { words.removeView(it); letGo(it) }
        said = null
        part = Part.CONTINUE
        chosen = false; known = false; wantsApps = false
        items = emptyList(); at = 0
        order = emptyList(); found.clear(); waiting.clear(); rowKey = null
        empty.visibility = GONE
        scene.tall(false)
        dial.on = false
        dial.rewind()
        turn()
    }

    /** What the viewer is watching; empty when that's known to be nothing. The remote stays on its title, wherever that is now. */
    fun show(list: List<Item>) {
        val to = if (chosen) placeInRedrawnRow(items.map { it.id }, at, list.map { it.id }).coerceAtLeast(0) else 0
        known = true
        items = list
        at = to
        list.forEach(::listen)
        shelf.show(list)
        if (part == Part.CONTINUE && list.isEmpty()) settle()
        turn()
    }

    /** Nothing more is known about what to continue: the page goes on with what it has. */
    fun give() { if (!known) show(emptyList()) }

    /** A row of titles. While the remote is in it, a new list for it waits until it leaves. */
    fun show(key: String, name: String, list: List<Item>, more: ((Int) -> List<Item>)?) {
        val old = found[key]
        val new = Row(key, name, list, more)
        if (old != null && old.first == new.first && old.title == name) return
        if (old != null && key == rowKey && tall && chosen) { waiting[key] = { show(key, name, list, more) }; return }
        new.at = old?.let { placeInRedrawnRow(it.items.map(Item::id), it.at, new.first) }?.coerceAtLeast(0) ?: 0
        list.forEach(::listen)
        found[key] = new
        if (key == rowKey) strips?.let { if (it.row === old) { slices.removeView(it); letGo(it); strips = null } }
        turn()
    }

    /** The rows from the top down; those that aren't in [keys] go. */
    fun order(keys: List<String>) {
        if (keys == order) return
        order = keys
        found.keys.retainAll(keys.toSet())
        waiting.keys.retainAll(keys.toSet())
        turn()
    }

    /** Whether another few rows should come in: the remote is near the last of those there are. */
    val nearLast get() = rows.size - (if (tall) rows.indexOf(row) else -1) <= 3

    /** What to say while there's nothing at all here. */
    fun say(nothing: String?) { empty.text = nothing.orEmpty(); turn() }

    /** The line at the top; the one before it leaves first. */
    fun greet(line: String) { greeting = line; greet() }

    /** Shows the line at the top, unless a long name of an app needs its place. */
    private fun greet() {
        val line = greeting ?: return
        val free = !dial.on || dial.reach > look.left + ink.measureText(line).coerceAtMost(look.of(478).toFloat()) + look.of(12)
        write(title, line.takeIf { !tall && free })
    }

    /** Takes [item] off Continue Watching while the viewer watches. */
    fun remove(item: Item): Boolean {
        val index = items.indexOf(item)
        if (index < 0) return false
        items = items - item
        if (at > index || at > items.lastIndex) at = (at - 1).coerceAtLeast(0)
        shelf.show(items)
        if (items.isEmpty()) settle()
        turn()
        return true
    }

    val titles get() = items

    /** The marks for new episodes, after their rule changed or a title's details came in. */
    fun badges() = shelf.each { it.refresh() }

    private fun listen(item: Item) { item.onFill += { filledIn(item) } }

    private fun filledIn(item: Item) {
        shelf.each { if (it.item === item) it.refresh() }
        strips?.refresh(item)
        if (item !== this.item) return
        said?.refresh()
        picture(item)
    }

    // ---------- the remote ----------

    /** To the first title, as when Home opens; the apps start over too. */
    fun toStart() {
        chosen = false
        at = 0
        row?.let { it.at = 0 }
        rowKey = null
        settle()
        dial.rewind()
        turn()
    }

    /** One step with the remote; false when there's nothing further that way. */
    fun step(code: Int, held: Boolean): Boolean {
        this.held = held
        scene.wake()
        val list = rows
        val now = list.indexOf(row)
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> when {
                part == Part.APPS -> return false
                part == Part.ROWS && now > 0 -> goTo(Part.ROWS, list[now - 1].key)
                part == Part.ROWS && items.isNotEmpty() -> goTo(Part.CONTINUE)
                held -> Unit // a held Up stops here
                dial.ready -> goTo(Part.APPS)
                else -> { wantsApps = true; dial.load() }
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> when (part) {
                Part.APPS -> if (items.isNotEmpty() || list.isNotEmpty()) goTo(under)
                Part.CONTINUE -> list.firstOrNull()?.let { goTo(Part.ROWS, it.key) }
                Part.ROWS -> list.getOrNull(now + 1)?.let { goTo(Part.ROWS, it.key) }
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val by = if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                when (part) {
                    Part.APPS -> return dial.step(by).also { if (it) speak() }
                    Part.CONTINUE -> if (at + by < 0) return false else if (at + by <= items.lastIndex) { at += by; go() } else bump(shelf)
                    Part.ROWS -> row?.let { row ->
                        if (row.at + by < 0) return false
                        if (row.at + by <= row.items.lastIndex) { row.at += by; go() } else if (!row.asking) bump(words)
                    }
                }
            }
            else -> return false
        }
        return true
    }

    private fun go() { chosen = true; turn() }

    /** There's nothing further to the right. */
    private fun bump(view: View) {
        if (held) return
        view.animate().translationX(-look.of(5).toFloat()).setStartDelay(0).setDuration(70).withEndAction { view.animate().translationX(0f).setDuration(160).start() }.start()
    }

    private fun goTo(to: Part, key: String? = rowKey) {
        val left = rowKey
        part = to
        rowKey = key
        dial.on = to == Part.APPS && isFocused
        go()
        // What came in for the row while the remote was there.
        if (left != null && (left != key || !tall)) waiting.remove(left)?.invoke()
    }

    /** The part to be in while the viewer hasn't chosen one, or the one in use is gone. */
    private fun settle() {
        part = if (items.isEmpty() && rows.isEmpty() && dial.ready && known && hasFocus()) Part.APPS else under
        dial.on = part == Part.APPS && isFocused
        if (part == Part.ROWS && row == null) rowKey = rows.firstOrNull()?.key
    }

    /** Only what the remote is on is lit: nothing here while it's in the menu. */
    override fun onFocusChanged(gained: Boolean, direction: Int, from: android.graphics.Rect?) {
        super.onFocusChanged(gained, direction, from)
        dial.on = part == Part.APPS && gained
        if (known) turn()
    }

    /** Brings the page in line with where the remote is. */
    private fun turn() {
        if (tall && row == null || !chosen || items.isEmpty() && rows.isEmpty()) { rowKey = if (chosen) rowKey?.takeIf(found::containsKey) ?: rows.firstOrNull()?.key else rows.firstOrNull()?.key; if (known) settle() }
        val tall = tall && known
        val item = item.takeIf { known }
        scene.tall(tall)
        shelf.turn(!tall)
        dial.fade(!tall || part == Part.APPS, if (tall) 160 else SearchLook.GLIDE_MS)
        dim.fade(part == Part.APPS && isFocused, to = DIM)
        greet()
        empty.visibility = if (known && item == null && empty.text.isNotEmpty()) VISIBLE else GONE
        val list = rows
        for (view in listOf(name, hint)) shift(view, (start - look.left).toFloat())
        write(name, row?.title.takeIf { tall })
        write(hint, when { !known || part == Part.APPS -> null; tall -> list.getOrNull(list.indexOf(row) + 1)?.title; else -> list.firstOrNull()?.title })
        strips(row.takeIf { tall })
        if (item != null) {
            host.fill(item)
            picture(item)
        }
        tell(item, tall)
        rest()
        speak()
        host.colour(if (tall) SearchLook.INK else scene.colour)
        host.moved()
    }

    private fun picture(item: Item) {
        if (item.art == null && !item.settled) return // its details are on their way
        val from = if (led) back else 0
        val open = look.width - from - if (tall) (row?.run { slicesAfter(at, items.size) } ?: 0) * look.of(SLICE) else 0
        val face = if (tall) Slices.known(item.id)?.face else null
        scene.show(item.art, item.poster, from, open, face, if (held) 220 else 60)
    }

    /** What goes with a title once the remote rests on it: what's beside it, and its other stills. */
    private fun rest() {
        removeCallbacks(rested)
        postDelayed(rested, 350)
    }

    private val rested = Runnable {
        val item = item ?: return@Runnable
        val list = if (tall) row?.items.orEmpty() else items
        val here = list.indexOf(item)
        for (near in listOf(here + 1, here - 1).mapNotNull(list::getOrNull)) {
            host.fill(near)
            Images.prefetch(near.art, look.width, look = SceneArt.plain)
            Images.prefetch(near.logo, look.of(LOGO_W), look = SearchLook.lightLogo)
        }
        // The slices have ratings, which not every list sends. Those of the next row are ready before it opens.
        if (tall) list.subList((here - 1).coerceAtLeast(0), (here + SLICES + 2).coerceAtMost(list.size)).forEach(host::fill)
        rows.getOrNull(if (tall) rows.indexOf(row) + 1 else 0)?.let { next -> next.items.drop((next.at - 1).coerceAtLeast(0)).take(SLICES + 2).forEach(host::fill) }
        // The first picture of the next part, too.
        if (!tall) rows.firstOrNull()?.let { next -> next.items.getOrNull(next.at)?.let { Images.prefetch(it.art, look.width, look = SceneArt.plain) } }
        if (!tall) host.stills(item) { if (item === this.item && !tall) scene.follow(it) }
        row?.takeIf { tall && it.at >= it.items.size - 8 }?.let(::more)
    }

    private fun more(row: Row) {
        val ask = row.more?.takeIf { !row.asking } ?: return
        row.asking = true
        val from = row.items.size
        look.screen.background({ ask(from) }) { result ->
            row.asking = false
            val had = row.items.mapTo(HashSet()) { it.id }
            val fresh = result.getOrElse { return@background }.filter { it.id !in had } // a page that failed can be asked for again
            if (fresh.isEmpty()) { row.more = null; return@background }
            fresh.forEach(::listen)
            row.items += fresh
            strips?.takeIf { it.row === row }?.aim()
        }
    }

    /** The remote stays on the same view, so what's new there is read out by itself. */
    private fun speak() {
        val item = item
        val words = when {
            part == Part.APPS -> dial.said
            item == null -> greeting
            else -> listOf(item.name, if (tall) host.facts(item) else host.place(item)).filter { it.isNotEmpty() }.joinToString(", ")
        }
        if (words.contentEquals(contentDescription ?: "")) return
        contentDescription = words
        if (isFocused) sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)
    }

    fun load() = dial.load()

    /** Whether the page is there to be seen. */
    fun move(on: Boolean) {
        scene.move(on)
        removeCallbacks(minute)
        if (on) postDelayed(minute, MINUTE_MS)
    }

    private val minute: Runnable = object : Runnable {
        override fun run() { said?.refresh(); postDelayed(this, MINUTE_MS) } // when a title would end moves on with the clock
    }

    // ---------- words ----------

    private fun View.fade(on: Boolean, ms: Long = SearchLook.GLIDE_MS, to: Float = 1f) {
        val to = if (on) to else 0f
        if (tag == to) return
        tag = to
        animate().alpha(to).setStartDelay(0).setDuration(if (on) ms else minOf(ms, 160L)).start()
    }

    /** The line at the top is a little smaller when it's a long one. */
    private fun fit(line: String) =
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ink.textSize * (look.of(478) / ink.measureText(line)).coerceAtMost(1f))

    /** Moves a line at the top or the bottom aside for the slice at the left, or back. */
    private fun shift(view: View, to: Float) {
        val on = moves[view]
        if (on == null && view.translationX == to || on?.second == to) return
        on?.first?.cancel()
        if (view.alpha == 0f) { moves.remove(view); view.translationX = to; return }
        val move = android.animation.ObjectAnimator.ofFloat(view, View.TRANSLATION_X, to).apply { duration = SearchLook.GLIDE_MS; interpolator = SearchLook.GLIDE }
        moves[view] = move to to
        move.start()
    }

    private val moves = HashMap<View, Pair<ValueAnimator, Float>>() // not with the view's own animator, which [write] stops

    /** One line in place of another: the old one leaves before the new one is there. */
    private fun write(view: TextView, line: String?) {
        if (line == view.tag) return
        view.tag = line
        view.animate().cancel()
        val come = { if (line != null) { if (view === title) fit(line); view.text = line; view.animate().alpha(1f).setStartDelay(0).setDuration(SearchLook.GLIDE_MS).start() } }
        if (view.alpha == 0f) come() else view.animate().alpha(0f).setStartDelay(0).setDuration(OUT_MS).withEndAction { come() }.start()
    }

    private fun tell(item: Item?, tall: Boolean) {
        val old = said
        if (old != null && old.item === item && old.tall == tall) return old.refresh()
        old?.leave()
        said = null
        removeCallbacks(tell)
        // Racing along a row, only the title that the remote stops at gets its words.
        if (item != null) postDelayed(tell, if (held) 200 else 70)
    }

    private val tell = Runnable {
        val item = item ?: return@Runnable
        said = Words(item, tall).also {
            words.addView(it, LayoutParams(look.of(if (led) 460 else 550), -2, Gravity.BOTTOM).apply { leftMargin = start; bottomMargin = look.of(if (tall) 55 else 540 - 362) })
            it.arrive()
        }
    }

    /** The logo of a title and a line about it; in a tall row also its story. */
    private inner class Words(val item: Item, val tall: Boolean) : LinearLayout(look.screen) {
        private val logo = LogoView(look.screen)
        private val name = look.words(item.name, 38).apply { letterSpacing = -.03f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.BOTTOM }
        private val line = look.oneLine("", 15)
        private val story = look.words("", 14, 0xE6FBF7F0.toInt(), bold = false).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(look.of(20) - paint.getFontMetricsInt(null).toFloat(), 1f)
        }
        private var shown: String? = null

        init {
            orientation = VERTICAL
            val top = FrameLayout(look.screen)
            top.addView(name, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            top.addView(logo, FrameLayout.LayoutParams(look.of(if (tall) LOGO_W else 280), look.of(85), Gravity.BOTTOM))
            addView(top, LayoutParams(-1, look.of(96)))
            addView(line, LayoutParams(-1, look.of(20)).apply { topMargin = look.of(13) })
            line.gravity = Gravity.CENTER_VERTICAL
            if (tall) addView(story, LayoutParams(look.of(440), look.of(40)).apply { topMargin = look.of(3) })
            refresh()
        }

        override fun hasOverlappingRendering() = false

        fun refresh() {
            line.text = withTags(if (tall) host.facts(item) else host.line(item))
            if (tall) story.text = item.about
            val url = item.logo ?: return
            if (url == shown) return
            shown = url
            Images.load(url, logo, look.of(LOGO_W), urgent = true, look = SearchLook.lightLogo) { name.visibility = GONE }
        }

        fun arrive() { alpha = 0f; animate().alpha(1f).setStartDelay(110).setDuration(300).start() }

        fun leave() = animate().alpha(0f).setStartDelay(0).setDuration(OUT_MS).withEndAction { words.removeView(this); letGo(this) }.start()
    }

    // ---------- Continue Watching ----------

    private inner class Shelf : FrameLayout(look.screen) {
        private var tickets = emptyList<Ticket>()
        private var glide: ValueAnimator? = null
        private var up = true
        private val before = look.peek // where the first one begins in here: the end of the one before it shows beside the menu

        var tint = SearchLook.EMPTY_CARD
            set(value) { field = value; tickets.forEach { it.paint() } }

        /** Every title has a place, and only those near the screen their pictures. */
        fun show(list: List<Item>) {
            val old = tickets.associateBy { it.item.id }
            tickets = list.map { item -> old[item.id]?.takeIf { it.item === item } ?: Ticket(item).also { new -> old[item.id]?.let(new::follow) } }
            for (ticket in old.values) if (ticket !in tickets) { removeView(ticket); letGo(ticket) }
            for (ticket in tickets) if (ticket.parent == null) addView(ticket, LayoutParams(look.of(OPEN), look.of(POSTER_H)))
        }

        fun each(run: (Ticket) -> Unit) = tickets.forEach(run)

        fun turn(shown: Boolean) {
            if (shown != up) {
                up = shown
                animate().alpha(if (shown) 1f else 0f).translationY(if (shown) 0f else -look.of(24).toFloat()).setDuration(SearchLook.GLIDE_MS).setInterpolator(SearchLook.GLIDE).start()
            }
            val step = look.of(STEP)
            val open = look.of(OPEN)
            val shift = shelfShift(at, tickets.size, step, open, look.width - look.left - look.of(60))
            val first = shift / step // the posters before it have left the screen
            var changed = false
            tickets.forEachIndexed { i, ticket ->
                val here = i == at
                changed = ticket.aim((before + i * step - shift + if (i > at) open - look.of(POSTER_W) else 0).toFloat(), if (here) 1f else 0f, if (here && part == Part.CONTINUE && this@HomeStage.isFocused) 1f else 0f) || changed
                ticket.near(i in first - 1..first + ON_SCREEN)
                ticket.picture(i in at - 1..at + 1)
            }
            if (!changed) return
            glide?.cancel()
            if (!isShown) return tickets.forEach { it.step(1f) }
            glide = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SearchLook.GLIDE_MS
                interpolator = SearchLook.GLIDE
                addUpdateListener { a -> tickets.forEach { it.step(a.animatedValue as Float) } }
                start()
            }
        }

        override fun hasOverlappingRendering() = false
    }

    /** A title on the shelf: a poster, or with the remote on it as wide as a ticket, with where the viewer stopped. */
    private inner class Ticket(val item: Item) : FrameLayout(look.screen) {
        private val x = Slide(); private val open = Slide(); private val lit = Slide()
        private var placed = false
        private var loaded = false
        private var edge = look.of(POSTER_W)
        private val poster = ImageView(look.screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private val name = look.words(item.name, 11).apply { gravity = Gravity.CENTER; setPadding(look.of(6), 0, look.of(6), 0); maxLines = 5; ellipsize = TextUtils.TruncateAt.END }
        private val go = look.oneLine(look.screen.getString(if (item.resumeAt > 0) R.string.action_resume else R.string.action_play), 19).apply { letterSpacing = -.02f; gravity = Gravity.CENTER_VERTICAL }
        private val icon = look.screen.getDrawable(R.drawable.ic_play)?.mutate()?.apply { setTint(SearchLook.LIGHT); setBounds(0, 0, look.of(21), look.of(21)) }
        private val place = look.oneLine("", 14).apply { gravity = Gravity.CENTER_VERTICAL }
        private val state = look.oneLine("", 14).apply { gravity = Gravity.CENTER_VERTICAL }
        private val still = ImageView(look.screen).apply { scaleType = ImageView.ScaleType.FIT_XY }
        private val veil = GradientDrawable().apply { orientation = GradientDrawable.Orientation.LEFT_RIGHT } // the poster's colour, thinner to the right
        private var pictured: String? = null
        private var own: Int? = null // the poster's colour
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * look.of(RING) }
        private val done = Done(0x57FBF7F0)
        private val said = FrameLayout(look.screen)
        private val small = Done()
        private val badge = look.oneLine("", 11, SearchLook.WARM).apply { gravity = Gravity.CENTER; background = look.face(0xE60B0A09.toInt(), 9); setPadding(look.of(5), 0, look.of(5), 0); minWidth = look.of(18); visibility = GONE }

        init {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, edge, look.of(POSTER_H), look.of(11).toFloat())
            }
            clipToOutline = true
            // As wide as the words' part of the ticket. The picture keeps its shape and shows a little above its middle, where the faces are.
            val side = look.of(OPEN - POSTER_W)
            val high = side * 9 / 16
            val window = FrameLayout(look.screen)
            window.addView(still, LayoutParams(side, high).apply { topMargin = -((high - look.of(POSTER_H)) * .34f).roundToInt() })
            window.addView(View(look.screen).apply { background = veil }, LayoutParams(-1, -1))
            addView(window, LayoutParams(side, -1).apply { leftMargin = look.of(POSTER_W) })
            addView(name, LayoutParams(look.of(POSTER_W), -1))
            addView(poster, LayoutParams(look.of(POSTER_W), -1))
            addView(small, LayoutParams(look.of(60), look.of(3), Gravity.BOTTOM).apply { leftMargin = look.of(6); bottomMargin = look.of(6) })
            addView(badge, LayoutParams(-2, look.of(18)).apply { gravity = Gravity.TOP or Gravity.START; leftMargin = look.of(5); topMargin = look.of(5) })
            go.setCompoundDrawablesRelative(icon, null, null, null)
            go.compoundDrawablePadding = look.of(4)
            said.addView(go, LayoutParams(-1, look.of(24)).apply { topMargin = look.of(14); leftMargin = -look.of(5) })
            said.addView(place, LayoutParams(-1, look.of(20)).apply { topMargin = look.of(41) })
            val foot = LinearLayout(look.screen).apply { gravity = Gravity.CENTER_VERTICAL }
            if (item.progress > 0f) foot.addView(done, LinearLayout.LayoutParams(0, look.of(4), 1f).apply { marginEnd = look.of(10) })
            foot.addView(state, LinearLayout.LayoutParams(-2, -1))
            said.addView(foot, LayoutParams(-1, look.of(18), Gravity.BOTTOM).apply { bottomMargin = look.of(14) })
            addView(said, LayoutParams(look.of(220), -1).apply { leftMargin = look.of(86) })
            refresh()
            paint()
        }

        /** Takes the place of the one that showed the same title. */
        fun follow(old: Ticket) { own = old.own; placed = true; x.now = old.x.now; open.now = old.open.now; lit.now = old.lit.now }

        fun refresh() {
            place.text = host.place(item)
            state.text = item.timeLeft ?: if (item.nextEpisodePending || item.type == "series")
                listOfNotNull(look.screen.getString(R.string.player_next_episode), host.length(item)).joinToString(Screen.DOT) else ""
            if (pictured != null) picture(true)
            badge.text = if (item.newEpisodeCount > 0) "${item.newEpisodeCount}" else ""
            badge.visibility = if (item.newEpisodeCount > 0) VISIBLE else GONE
            if (loaded && poster.drawable == null) { loaded = false; near(true) }
        }

        fun near(on: Boolean) {
            if (on == loaded) return
            loaded = on
            // Without a poster its wide picture has to do, which comes with the details.
            if (on) Images.load(item.poster, poster, look.of(POSTER_W), orElse = item.art, failed = { host.fill(item) }, done = ::colour) else { poster.tag = null; poster.setImageDrawable(null) }
        }

        private fun colour() {
            val bitmap = (poster.drawable as? BitmapDrawable)?.bitmap ?: return
            if (own == null) look.screen.background({ samplePixels(bitmap, 24, 36)?.let { sceneColor(it, most = .7f, lightness = .3f, browns = .3f) } }) { r -> own = r.getOrNull(); paint() }
        }

        /** The picture behind the words is there for the open ticket and the ones beside it; until it is, only the poster's colour is. */
        fun picture(on: Boolean) {
            val url = if (on) host.picture(item).orEmpty() else null // empty: wanted, but not known yet
            if (url == pictured) return
            pictured = url
            still.animate().cancel()
            still.alpha = 0f
            if (url.isNullOrEmpty()) { still.tag = null; still.setImageDrawable(null); return }
            Images.load(url, still, look.of(OPEN - POSTER_W), orElse = item.art) { still.animate().alpha(1f).setDuration(200).start() }
        }

        /** Where to be, how far open and how light; whether that's anything new. */
        fun aim(to: Float, wide: Float, light: Float): Boolean {
            val changed = !placed || x.aimed != to || open.aimed != wide || lit.aimed != light
            x.aim(to, !placed); open.aim(wide, !placed); lit.aim(light, !placed)
            placed = true
            return changed
        }

        fun step(t: Float) {
            x.step(t); open.step(t); lit.step(t)
            translationX = x.now
            visibility = if (x.now + look.of(OPEN) < 0 || x.now > look.width) INVISIBLE else VISIBLE
            val wide = (look.of(POSTER_W) + (look.of(OPEN) - look.of(POSTER_W)) * open.now).roundToInt()
            if (wide != edge) { edge = wide; invalidateOutline() }
            said.alpha = open.now
            small.alpha = if (item.progress > 0f) 1 - open.now else 0f
            invalidate()
        }

        fun paint() {
            val colour = own ?: shelf.tint
            setBackgroundColor(colour)
            veil.colors = intArrayOf(lighter(colour, .22f) and 0xF2FFFFFF.toInt(), lighter(colour, .24f) and 0xC2FFFFFF.toInt(), lighter(colour, .2f) and 0x80FFFFFF.toInt())
            ring.color = lighter(colour, .72f)
            invalidate()
        }

        /** The ticket has a line around it in its own colour while the remote is on it, and is darker while it isn't. */
        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            canvas.drawColor(((open.now * (1 - lit.now) * 110).roundToInt().coerceIn(0, 255) shl 24) or (SearchLook.INK and 0xFFFFFF))
            if (lit.now <= 0f) return
            ring.alpha = (lit.now * 255).roundToInt()
            canvas.drawRoundRect(0f, 0f, edge.toFloat(), look.of(POSTER_H).toFloat(), look.of(11).toFloat(), look.of(11).toFloat(), ring) // its outer half is cut off
        }

        /** How much of it is watched. */
        private inner class Done(track: Int = 0x990B0A09.toInt()) : View(look.screen) {
            private val all = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = track }
            private val part = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SearchLook.WARM }

            override fun onDraw(canvas: Canvas) {
                val round = height / 2f
                canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), round, round, all)
                canvas.drawRoundRect(0f, 0f, maxOf(height.toFloat(), width * item.progress.coerceAtMost(1f)), height.toFloat(), round, round, part)
            }
        }
    }

    // ---------- the tall slices ----------

    private fun strips(row: Row?) {
        val old = strips
        if (old?.row === row) return old?.aim() ?: Unit
        strips = row?.let(::Strips)?.also { new ->
            slices.addView(new, LayoutParams(-1, -1))
            new.enter(aside = old == null)
        }
        old?.leave(aside = row == null)
    }

    /** The titles beside the open one of a tall row: the next three at the right, and the one before it at the left. */
    private inner class Strips(val row: Row) : FrameLayout(look.screen) {
        private val step = look.of(SLICE)
        private val after = Belt(step)
        private val before = Belt(back, lead)
        private var glide: ValueAnimator? = null

        init {
            addView(after, LayoutParams(SLICES * step, -1, Gravity.END))
            addView(before, LayoutParams(back, -1))
        }

        private fun stops(places: IntRange, x: (Int) -> Int, seen: (Int) -> Boolean) =
            places.mapNotNull { place -> row.items.getOrNull(row.at + place)?.let { Stop(it, x(place).toFloat(), if (seen(place)) 1f else 0f) } }

        fun aim(fresh: Boolean = false) {
            val fit = slicesAfter(row.at, row.items.size)
            // Those that show, the one that just went or comes back, and the one that comes next. The one that opens leaves
            // to the left, under the edge of the picture. At the end of a row nothing takes its place: it stays where it is
            // and goes, and the picture is there.
            after.aim(stops(0..fit + 1, { (SLICES - fit + it - 1) * step }, { it > 0 || fit == SLICES }), fresh)
            // The one before comes out from under the picture, on its other side.
            before.aim(stops(-2..0, { (it + 1) * back }, { true }), fresh)
            glide?.cancel()
            if (fresh) return
            glide = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SearchLook.GLIDE_MS
                interpolator = SearchLook.GLIDE
                addUpdateListener { a -> for (belt in listOf(after, before)) belt.step(a.animatedValue as Float) }
                start()
            }
        }

        /** The details of [item] are in. */
        fun refresh(item: Item) { for (belt in listOf(after, before)) belt.strips[item]?.refresh() }

        /** Comes in from both sides, or over the slices of the last row, one after the other. */
        fun enter(aside: Boolean) {
            aim(fresh = true)
            if (aside) { after.translationX = (SLICES * step).toFloat(); before.translationX = -back.toFloat(); for (belt in listOf(after, before)) belt.go(0f) }
            else {
                for (strip in after.strips.values) strip.enter(((strip.translationX / step).roundToInt() * 70L).coerceAtLeast(0))
                for (strip in before.strips.values) strip.enter(0)
            }
        }

        fun leave(aside: Boolean) {
            if (aside) { before.go(-back.toFloat()); after.go((SLICES * step).toFloat()).withEndAction(::drop) }
            else animate().alpha(0f).setStartDelay(200).setDuration(SearchLook.GLIDE_MS).withEndAction(::drop).start()
        }

        private fun View.go(to: Float) = animate().translationX(to).setDuration(SearchLook.GLIDE_MS).setInterpolator(SearchLook.GLIDE)

        private fun drop() { glide?.cancel(); slices.removeView(this); letGo(this) }
    }

    /** Where a title's slice has to be on its [Belt], and whether it shows. */
    private class Stop(val item: Item, val x: Float, val seen: Float)

    /** Slices [wide] pixels wide that move along together. */
    private inner class Belt(private val wide: Int, private val lead: Int = 0) : FrameLayout(look.screen) {
        val strips = HashMap<Item, Strip>()

        fun aim(stops: List<Stop>, fresh: Boolean) {
            val near = stops.mapTo(HashSet()) { it.item }
            for ((item, strip) in strips.toMap()) if (item !in near) { strips.remove(item); removeView(strip); letGo(strip) }
            for (stop in stops) {
                val strip = strips[stop.item] ?: Strip(stop.item, wide, lead).also { strips[stop.item] = it; it.aim(stop.x, stop.seen, true); addView(it, LayoutParams(wide, -1)) }
                strip.aim(stop.x, stop.seen, fresh)
            }
        }

        fun step(t: Float) = strips.values.forEach { it.step(t) }
    }

    /** A title's tall picture with its name at the foot, and a thin dark line between it and the open one. The first [lead] pixels are under the menu. */
    private inner class Strip(val item: Item, wide: Int, lead: Int) : FrameLayout(look.screen) {
        private val x = Slide(); private val seen = Slide()
        private val face = FrameLayout(look.screen)
        private val picture = SliceView(look.screen, wide - look.of(LINE_W), look.height, foot = look.of(210), lead = lead)
        private val rating = look.oneLine("", 12, 0xC7FBF7F0.toInt()).apply {
            val star = look.screen.getDrawable(R.drawable.ic_star)?.mutate()?.apply { setTint(SearchLook.WARM); setBounds(0, 0, look.of(11), look.of(11)) }
            setCompoundDrawablesRelative(star, null, null, null)
            compoundDrawablePadding = look.of(4)
            gravity = Gravity.CENTER_VERTICAL
        }

        init {
            setBackgroundColor(SearchLook.INK)
            face.setBackgroundColor(hsl(ownHue(item.id.hashCode(), 0), .3f, .12f))
            face.addView(picture, LayoutParams(-1, -1))
            val foot = LinearLayout(look.screen).apply { orientation = LinearLayout.VERTICAL }
            foot.addView(look.words(item.name, 14).apply { letterSpacing = -.018f; maxLines = 3; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(look.of(17) - paint.getFontMetricsInt(null).toFloat(), 1f) })
            foot.addView(rating, LinearLayout.LayoutParams(-1, -2).apply { topMargin = look.of(4) })
            face.addView(foot, LayoutParams(look.of(86), -2, Gravity.BOTTOM).apply { leftMargin = lead + look.of(9); bottomMargin = look.of(30) })
            addView(face, LayoutParams(-1, -1).apply { if (lead > 0) rightMargin = look.of(LINE_W) else leftMargin = look.of(LINE_W) })
            picture.show(item.id, item.type, item.art, item.poster)
            refresh()
        }

        /** Its rating is the one it has when it's open. The line keeps its place until it's known that there is none. */
        fun refresh() {
            val said = host.rating(item)
            rating.text = said.orEmpty()
            rating.visibility = if (said != null) VISIBLE else if (item.settled) GONE else INVISIBLE
        }

        fun aim(to: Float, shown: Float, atOnce: Boolean) { x.aim(to, atOnce); seen.aim(shown, atOnce); if (atOnce) step(1f) }

        fun step(t: Float) { x.step(t); seen.step(t); translationX = x.now; alpha = seen.now; visibility = if (seen.now > 0f) VISIBLE else INVISIBLE }

        fun enter(wait: Long) { face.alpha = 0f; face.animate().alpha(1f).setStartDelay(wait).setDuration(SearchLook.GLIDE_MS).start() }
    }

    companion object { // units
        const val SLICES = 3
        private const val SLICE = 104 // with the line at its left
        private const val LINE_W = 2
        private const val TITLE = 23
        private const val DIGITS = .727f // their height in Inter, of the size of the letters
        private const val LINE = 30
        private const val POSTER_W = 72
        private const val POSTER_H = 108
        private const val STEP = 82
        private const val ON_SCREEN = 12 // posters from one edge to the other, and the next one
        private const val OPEN = 320
        private const val RING = 2
        private const val DIM = .5f
        private const val SHELF_TOP = 384
        private const val SHELF_ROOM = 112
        private const val LOGO_W = 300
        private const val OUT_MS = 110L
        private const val MINUTE_MS = 20_000L
        private const val QUIET = 0xBDFBF7F0.toInt()
    }
}
