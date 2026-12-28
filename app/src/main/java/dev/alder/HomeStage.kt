package dev.alder

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.alder.MainActivity.Item
import kotlin.math.abs
import kotlin.math.roundToInt

/** What Home's page asks of the screen it is on. */
internal interface HomeHost : PageHost {
    /** On the ticket: the episode and its name, or a film's year and length. */
    fun place(item: Item): String

    /** On the ticket of an episode that isn't started: how long it is; null while that isn't known. */
    fun length(item: Item): String?

    /** Behind the ticket's words: the episode's own picture, or one of a film's other than its wide one; null while that isn't known. */
    fun picture(item: Item): String?

    /** Below the logo in Continue Watching: what it is, its ratings, and when it would end. With up to so many [genres]. */
    fun line(item: Item, genres: Int): String

    /** The number alone, for the narrow slices: the first of those in [facts]. */
    fun rating(item: Item): String?
    fun stills(item: Item, done: (List<String>) -> Unit)
    fun play(item: Item)

    /** The remote went to another row, or further along one. */
    fun moved()
}

/** How far the shelf of [count] posters has moved to the left when the one at [at] is open, in units: until its end is in view. */
internal fun shelfShift(at: Int, count: Int, step: Int, open: Int, room: Int): Int = minOf(at * step, open + (count - 1) * step - room).coerceAtLeast(0)

/** What a poster on the pile does when another title opens: its [place], how much of it is [seen], its [layer] from below, and whether it [stays]. */
internal class Dealt(val place: Float, val seen: Float, val layer: Int, val stays: Boolean)

/** For the title at [index] in a row while the one at [at] opens; [top]: its poster was on top, or is still leaving from there. */
internal fun dealt(index: Int, at: Int, top: Boolean) = when {
    index == at -> Dealt(0f, 1f, 3, true)
    index == at - 1 -> Dealt(1f, 1f, 1, true)
    index < at -> Dealt(1f, 1f, 0, false) // the one that goes back covers it
    top -> Dealt(-1f, 1f, 4, false)
    else -> Dealt(1f, 0f, 2, false)
}

/** How many titles stand as slices after the one at [at] of [count]: fewer near the end of a row, and none after its last title. */
internal fun slicesAfter(at: Int, count: Int): Int = (count - 1 - at).coerceIn(0, HomeStage.SLICES)

/**
 * How far down the middle of a row's name is when its page is [away] pages below the one on the screen, which is [page]
 * high: at the [top] of its own page, and before that at the [foot] of the page above, where it says what comes next.
 */
internal fun nameAt(away: Float, top: Float, foot: Float, page: Float): Float = when {
    away <= 0f -> top + away * page
    away >= 1f -> foot + (away - 1) * page
    else -> top + away * (foot - top)
}

/**
 * Home. It opens on Continue Watching: a line that says something else every time, the picture of the title in use over
 * the whole screen, and below it a shelf of small posters, where the one in use is as wide as a ticket and says where the
 * viewer stopped. The TV's apps are above it, beside the clock. Every other row has a page of its own below: the title in
 * use as a large picture with its poster and its story, and the next two as tall slices at the right. Near the end of a
 * row there are fewer, and the picture grows into their place. The poster of the title before comes out from behind the
 * open one's, at the left: that's where the others are.
 *
 * The pages stand one below the other, and the screen goes up and down between them, as on a title's page.
 *
 * The remote is on the page as a whole. Up and Down go from part to part, Left and Right along it.
 */
@SuppressLint("ViewConstructor")
internal class HomeStage(look: SearchLook, private val host: HomeHost, clock: SoftClock) : OwnPage(look) {
    private enum class Part { APPS, CONTINUE, ROWS }

    private class Row(val key: String, val title: String, var items: List<Item>, var more: ((Int) -> List<Item>)?) {
        val first = items.map { it.id }
        var at = 0
        var asking = false
    }

    private val middle = clockMiddle(look, clock) // of the clock's digits, which the title and the apps share
    private val pages = FrameLayout(look.screen)
    private val names = FrameLayout(look.screen)
    private val shelf = Shelf()
    private val dial = AppDial(look, middle, clockLeft(look, clock))
    private val title = look.oneLine("", TITLE).apply { letterSpacing = -.026f }
    private val ink = android.text.TextPaint(title.paint) // measures a line before it's there
    private var greeting: String? = null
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
    private var asked = false // the viewer is on the way to another page: the screen goes there
    private var moving = false
    private var near = emptyList<Item>() // what the pages above and below open with

    private val front = Sheet(null)
    private var sheet = front // the page the remote is on
    private var scroll = 0f // which page the screen is at, and between which two on its way
    private var going: ValueAnimator? = null
    private val labels = HashMap<String, Label>()

    private val rows get() = order.mapNotNull(found::get)
    private val row get() = rowKey?.let(found::get)

    /** What is below the apps. */
    private val under get() = if (items.isEmpty() && rows.isNotEmpty()) Part.ROWS else Part.CONTINUE
    private val tall get() = (if (part == Part.APPS) under else part) == Part.ROWS
    private val item: Item? get() = if (tall) row?.run { items.getOrNull(at) } else items.getOrNull(at)

    private var later = emptyList<Item>() // further along the row: their slices are made before the remote gets there

    override val filled get() = known && (items.isNotEmpty() || rows.isNotEmpty()) || part == Part.APPS

    override val picture get() = sheet.scene.picture

    init {
        addView(pages, LayoutParams(-1, -1))
        pages.addView(front, LayoutParams(-1, -1))
        front.addView(shelf, LayoutParams(-1, look.of(SHELF_ROOM), Gravity.TOP).apply { leftMargin = look.left - look.peek; topMargin = look.of(SHELF_TOP) })
        front.addView(title.apply { gravity = Gravity.CENTER_VERTICAL }, line(look.left))
        front.addView(empty, LayoutParams(look.of(480), -2, Gravity.BOTTOM).apply { leftMargin = look.left; bottomMargin = look.of(110) })
        addView(names, LayoutParams(-1, -1))
        addView(dim, LayoutParams(-1, -1))
        addView(dial, LayoutParams(-1, -1))
        dial.onChange = { if (wantsApps && dial.ready) { wantsApps = false; if (hasFocus()) goTo(Part.APPS) } else if (known && item == null) turn() else greet() }
        setOnClickListener {
            if (!away) when (part) {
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

    /** A line around the middle of the clock's digits, whatever the size of its letters. */
    private fun line(left: Int) = LayoutParams(look.of(480), look.of(LINE)).apply { leftMargin = left; topMargin = middle - look.of(LINE) / 2 }

    // ---------- what there is ----------

    override fun clear() {
        going?.cancel()
        going = null
        sheet = front
        front.place = 0
        scroll = 0f
        for (page in sheets) page.drop()
        pages.addView(front, LayoutParams(-1, -1))
        front.said?.let { front.words.removeView(it); letGo(it) }
        front.said = null
        labels.clear()
        names.removeAllViews()
        near = emptyList()
        later = emptyList()
        shelf.show(emptyList())
        part = Part.CONTINUE
        chosen = false; known = false; wantsApps = false
        items = emptyList(); at = 0
        order = emptyList(); found.clear(); waiting.clear(); rowKey = null
        empty.visibility = GONE
        dial.on = false
        dial.rewind()
        // The line at the top and the apps come in anew too, not with what they said before.
        for (view in listOf(title, dial)) { view.animate().cancel(); view.tag = null; view.alpha = 0f }
        greeting = null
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
        val line = items.getOrNull(at)?.fresh?.let(look.screen::newAloud) ?: greeting ?: return
        val free = !dial.on || dial.reach > look.left + ink.measureText(line).coerceAtMost(look.of(478).toFloat()) + look.of(12)
        write(title, line.takeIf { free })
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

    /** Titles that come in behind the first one wouldn't move anything under the remote. */
    val calm get() = at == 0 || part != Part.CONTINUE

    /** The marks for new episodes, after their rule changed or a title's details came in. */
    fun badges() = shelf.each { it.refresh() }

    private fun listen(item: Item) { item.onFill += { filledIn(item) } }

    private fun filledIn(item: Item) {
        shelf.each { if (it.item === item) it.refresh() }
        sheet.strips?.refresh(item)
        if (item in near) ready(item)
        if (item in later) slice(item)
        if (item !== this.item) return
        sheet.said?.refresh()
        picture(item)
    }

    // ---------- the remote ----------

    /** To the first title, as when Home opens; the apps start over too. */
    fun toStart() {
        chosen = false
        at = 0
        row?.let { it.at = 0 }
        rowKey = null
        asked = true
        settle()
        dial.rewind()
        turn()
    }

    override fun step(code: Int, held: Boolean): Boolean {
        if (away) return true
        this.held = held
        sheet.scene.wake()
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
                        if (row.at + by <= row.items.lastIndex) { row.at += by; go() } else if (!row.asking) bump(sheet.words)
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
        asked = true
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
        leaf(row?.key.takeIf { tall })
        shelf.turn()
        dim.fade(part == Part.APPS && isFocused, to = DIM)
        greet()
        empty.visibility = if (known && item == null && empty.text.isNotEmpty()) VISIBLE else GONE
        row?.takeIf { tall }?.let(sheet::strips)
        if (item != null) {
            host.fill(item)
            picture(item)
        }
        tell(item, tall)
        rest()
        speak()
        host.colour(if (tall) SearchLook.INK else front.scene.colour)
        host.moved()
    }

    // ---------- from page to page ----------

    private val sheets get() = (0 until pages.childCount).map { pages.getChildAt(it) as Sheet }

    /** The page of the row with [key], or Continue Watching, is the one to be on: the screen goes there if the viewer [asked]. */
    private fun leaf(key: String?) {
        val list = leaves
        val place = list.indexOf(key).coerceAtLeast(0)
        val glide = asked && isShown && height > 0
        asked = false
        val old = sheet
        if (old.key != key) {
            val next = if (key == null) front else sheets.firstOrNull { it.key == key } ?: Sheet(key)
            // From far down the list straight to its start: the two pages are next to each other for this once.
            if (glide && abs(old.place - place) > 1) {
                old.place = if (old.place > place) place + 1 else place - 1
                scroll = old.place.toFloat()
                for (page in sheets) if (page !== old) page.drop()
            }
            next.place = place
            sheet = next
            if (next.parent == null) pages.addView(next, sheets.count { it.place < place }, LayoutParams(-1, -1))
            old.scene.move(false)
            next.scene.move(moving)
            dial.fade(key == null || part == Part.APPS, if (key == null) 0 else SearchLook.TURN_MS)
            if (glide) return glideTo(place)
        } else {
            dial.fade(key == null || part == Part.APPS)
            if (old.place == place) return lay() // on its way there, or there
            old.place = place // pages came in above it, or went
        }
        going?.cancel()
        going = null
        scroll = place.toFloat()
        lay()
    }

    private fun glideTo(place: Int) {
        going?.cancel()
        val glide = ValueAnimator.ofFloat(scroll, place.toFloat())
        going = glide // before it starts, which already lays the pages out
        glide.duration = SearchLook.TURN_MS
        glide.interpolator = SearchLook.GLIDE
        glide.addUpdateListener { a ->
            scroll = a.animatedValue as Float
            if (a.animatedFraction >= 1f) going = null
            lay()
        }
        glide.start()
    }

    /** Puts everything where it is while the screen is at [scroll]. A page that has left the screen goes. */
    private fun lay() {
        val high = look.height
        for (page in sheets) {
            val away = page.place - scroll
            if (page !== sheet && (going == null || abs(away) >= 1f)) { page.drop(); continue }
            page.visibility = if (abs(away) < 1f) VISIBLE else INVISIBLE
            page.translationY = (away * high).roundToInt().toFloat()
            // The picture of the page above stays a little behind, as if it were farther away.
            page.scene.translationY = if (away < 0) (-away * high * (1 - SearchLook.BEHIND)).roundToInt().toFloat() else 0f
        }
        dial.translationY = (-scroll * high).roundToInt().toFloat().coerceAtMost(0f)
        val list = leaves
        val shown = HashSet<String>()
        list.forEachIndexed { place, key ->
            val away = place - scroll
            val row = key?.let(found::get) ?: return@forEachIndexed
            if (away <= -1f || away >= 2f || !known) return@forEachIndexed
            shown += key
            labels.getOrPut(key) { Label().also { names.addView(it.view, line(0).apply { topMargin = 0 }) } }.run {
                put(row.title, away)
                view.fade(part != Part.APPS || place <= sheet.place)
            }
        }
        for (key in labels.keys - shown) names.removeView(labels.remove(key)?.view)
    }

    /** Continue Watching, unless there's nothing to continue, and the rows, from the top down; each by its key. */
    private val leaves get() = rows.map { it.key }.let { if (items.isEmpty() && it.isNotEmpty()) it else listOf(null) + it }

    /** A page: Continue Watching, or the row with [key]. */
    private inner class Sheet(val key: String?) : FrameLayout(look.screen) {
        val scene = HomeScene(look, tall = key != null) { colour ->
            if (key == null) shelf.tint = lighter(colour, .25f)
            if (this === sheet) { dial.tint = lighter(colour, .25f); if (key == null) host.colour(colour) }
        }
        val slices = FrameLayout(look.screen)
        val words = FrameLayout(look.screen).apply { clipChildren = false }
        var place = 0
        var strips: Strips? = null
            private set
        var said: Words? = null
        val covers = Covers()

        init {
            for (view in listOf(scene, slices, words)) addView(view, LayoutParams(-1, -1))
            if (key != null) words.addView(covers, LayoutParams(look.of(COVER_W), look.of(COVER_H), Gravity.BOTTOM).apply { leftMargin = look.left; bottomMargin = look.of(WORDS_UP) })
        }

        /** The slices of [row], beside its open title. */
        fun strips(row: Row) {
            val old = strips
            if (old?.row === row) return old.aim()
            old?.let { it.stop(); slices.removeView(it); letGo(it) }
            strips = Strips(row).also { slices.addView(it, LayoutParams(SLICES * look.of(SLICE), -1, Gravity.END)); it.aim(fresh = true) }
        }

        /** Goes, with its pictures. Continue Watching keeps its shelf for the next time. */
        fun drop() {
            pages.removeView(this)
            scene.move(false)
            scene.clear()
            if (this === front) return
            strips?.stop()
            covers.stop()
            letGo(this)
        }

        override fun hasOverlappingRendering() = false
    }

    /** The name of a row. At the foot of the page above it's what comes next, with an arrow; from there it goes to the top of its own. */
    private inner class Label {
        private val arrow = look.screen.getDrawable(R.drawable.ic_chevron_down)?.mutate()?.apply { setTint(QUIET); setBounds(0, 0, look.of(15), look.of(15)) }
        private val room = look.of(15) + look.of(5) // of the arrow

        val view = look.oneLine("", 12, QUIET).apply {
            gravity = Gravity.CENTER_VERTICAL
            setCompoundDrawablesRelative(arrow, null, null, null)
            compoundDrawablePadding = look.of(5)
            alpha = 0f
        }

        /** [away] is how many pages below the screen its own is. */
        fun put(title: String, away: Float) {
            if (!view.text.contentEquals(title)) view.text = title
            val out = away.coerceIn(0f, 1f)
            view.translationX = look.left - room + (room - look.of(2)) * out
            view.translationY = nameAt(away, middle.toFloat(), look.of(FOOT_LINE).toFloat(), look.height.toFloat()) - look.of(LINE) / 2
            arrow?.alpha = (out * Color.alpha(QUIET)).roundToInt()
        }
    }

    private fun picture(item: Item) {
        if (item.art == null && !item.settled) return // its details are on their way
        if (!tall) return sheet.scene.show(item.art, item.poster, look.width, null, held, soft = going == null)
        if (hurried !== item) hurried = null
        // Which picture it is mostly was found out while the title was still a slice.
        val art = if (hurried != null || item.art == null) Open(item.art) else OpenArt.known(item.id) ?: run {
            removeCallbacks(hurry)
            postDelayed(hurry, HURRY_MS)
            return OpenArt.find(look.screen, item.id, item.type, item.art, item.poster, wanted = { item === this.item }) { if (item === this.item) picture(item) }
        }
        val open = look.width - (row?.run { slicesAfter(at, items.size) } ?: 0) * look.of(SLICE)
        val face = if (art.url == item.art) Slices.known(item.id)?.face else art.face
        sheet.scene.show(art.url, item.poster, open, face, held, soft = going == null, place = row?.at)
    }

    private var hurried: Item? = null // the title that shows its own wide picture because the search took too long: that one stays
    private val hurry = Runnable { item?.takeIf { tall && OpenArt.known(it.id) == null }?.let { hurried = it; picture(it) } }

    /** What goes with a title once the remote rests on it: what's beside it, and its other stills. */
    private fun rest() {
        removeCallbacks(rested)
        postDelayed(rested, if (going == null) 350 else SearchLook.TURN_MS + 50)
    }

    private val rested = Runnable {
        val item = item ?: return@Runnable
        val list = if (tall) row?.items.orEmpty() else items
        val here = list.indexOf(item)
        val beside = listOf(here - 1, here + 1).mapNotNull(list::getOrNull)
        // The pages above and below open with their title and the slices beside it all there.
        val at = leaves.indexOf(sheet.key)
        near = listOf(at - 1, at + 1).mapNotNull { place -> leaves.getOrNull(place)?.let(found::get) }
            .flatMap { row -> (row.at..row.at + SLICES).mapNotNull(row.items::getOrNull) }
        for (one in beside + near) host.fill(one)
        if (tall && at == 1) items.getOrNull(this.at)?.let { Images.prefetch(it.art, look.width, look = SceneArt.plain) }
        for (one in near + beside) ready(one)
        if (tall) for (by in listOf(3, 2, -2)) list.getOrNull(here + by)?.let { Images.prefetch(it.poster, look.of(COVER_W)) } // the next ones on the pile
        // The slices have ratings, which not every list sends. The nearest one is asked for last: that's the first to come.
        later = if (tall) (here + 1..here + SLICES + AHEAD).mapNotNull(list::getOrNull).asReversed() else emptyList()
        for (one in later) { host.fill(one); slice(one) }
        // The other rows start with slices too.
        for (row in rows) for (place in row.at + 1..row.at + SLICES) row.items.getOrNull(place)?.takeIf { it.art != null || it.settled }?.let { Slices.early(look.screen, it.id, it.type, it.art) }
        if (!tall) host.stills(item) { if (item === this.item && !tall) front.scene.follow(it) }
        row?.takeIf { tall && it.at >= it.items.size - 8 }?.let(::more)
    }

    /** Fetches the pictures that [item] needs when the screen gets to it. One whose details aren't in yet follows when they are. */
    private fun ready(item: Item) {
        if (item.art == null && !item.settled) return
        val row = near.takeIf { item in it }?.let { rows.firstOrNull { row -> item in row.items } }
        if (row == null || row.items.getOrNull(row.at) === item) {
            if (row == null && !tall) Images.prefetch(item.art, look.width, look = SceneArt.plain)
            else OpenArt.find(look.screen, item.id, item.type, item.art, item.poster) { Images.prefetch(it.url, look.width, look = SceneArt.plain) }
            Images.prefetch(item.logo, look.of(SearchLook.LOGO_W), look = SearchLook.lightLogo)
            Images.prefetch(item.poster, look.of(COVER_W))
        } else slice(item)
    }

    /** Fetches the slice of [item]. */
    private fun slice(item: Item) {
        if (item.art == null && !item.settled) return
        SliceView.ready(look.screen, item, look.of(SLICE - LINE_W), look.height, look.of(FOOT))
        OpenArt.find(look.screen, item.id, item.type, item.art, item.poster) {}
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
            sheet.strips?.takeIf { it.row === row }?.aim()
        }
    }

    private fun speak() {
        val item = item
        val words = when {
            part == Part.APPS -> dial.said
            item == null -> greeting
            else -> listOf(item.name, item.fresh?.let(look.screen::newOf).orEmpty(), if (tall) host.facts(item, GENRES) else host.place(item)).filter { it.isNotEmpty() }.joinToString(", ")
        }
        speak(words.orEmpty())
    }

    /** The page of the open title is in front, or on its way. */
    var away = false
        private set
    private val notGone = Runnable { if (moving) returned() } // the page didn't come

    /**
     * The page of the open title comes, by [then]: the tiles go off to the right, the words fade, and the picture takes the
     * whole screen as it does on that page. Continue Watching stays as it is; [then] is told whether there's room.
     */
    fun leave(then: (Boolean) -> Unit) {
        if (away) return
        if (!tall || going != null || !Entrance.moves()) return then(false)
        away = true
        val ms = 220L
        sheet.scene.whole(ms)
        sheet.strips?.run { animate().translationX(width.toFloat()).setStartDelay(0).setDuration(ms).setInterpolator(SearchLook.GLIDE).start() }
        for (view in listOfNotNull(sheet.covers, names)) view.animate().alpha(0f).setStartDelay(0).setDuration(OUT_MS).start()
        sheet.said?.fade(false)
        postDelayed({ then(true) }, 140) // the page takes a moment to come, and by then the picture is there
        postDelayed(notGone, 1_500)
    }

    /** Home opens: what's on its picture comes up into its place. */
    override fun arrive() {
        val by = look.of(Entrance.TAB)
        // The words come with the rest, not after it.
        if (item != null && sheet.said == null) { removeCallbacks(tell); tell.run() }
        sheet.said?.run { animate().cancel(); alpha = 1f }
        Entrance.rise(sheet.words, by)
        if (tall) Entrance.rise(sheet.slices, 0, after = 50) else Entrance.rise(shelf, by, after = 50)
        Entrance.rise(names, by, after = 100)
    }

    /** Home is in front again. */
    fun returned() {
        if (!away) return
        away = false
        removeCallbacks(notGone)
        val ms = SearchLook.TURN_MS
        sheet.scene.beside(ms)
        sheet.strips?.run { animate().translationX(0f).setStartDelay(0).setDuration(ms).setInterpolator(SearchLook.GLIDE).start() }
        for (view in listOfNotNull(sheet.covers, names)) view.animate().alpha(view.tag as? Float ?: 1f).setStartDelay(0).setDuration(ms).start()
        sheet.said?.fade(true)
    }

    /** The wide picture of [item] that's on the screen; null when it isn't there. */
    fun showing(item: Item): String? = sheet.scene.showing.takeIf { item === this.item && part != Part.APPS }

    fun load() = dial.load()

    override fun move(on: Boolean) {
        moving = on
        sheet.scene.move(on)
        removeCallbacks(minute)
        if (on) postDelayed(minute, MINUTE_MS)
    }

    private val minute: Runnable = object : Runnable {
        override fun run() { sheet.said?.refresh(); postDelayed(this, MINUTE_MS) } // when a title would end moves on with the clock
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

    /** One line in place of another: the old one leaves before the new one is there. */
    private fun write(view: TextView, line: String?) {
        if (line == view.tag) return
        view.tag = line
        view.animate().cancel()
        val come = { if (line != null) { fit(line); view.text = line; view.animate().alpha(1f).setStartDelay(0).setDuration(SearchLook.GLIDE_MS).start() } }
        if (view.alpha == 0f) come() else view.animate().alpha(0f).setStartDelay(0).setDuration(OUT_MS).withEndAction { come() }.start()
    }

    private fun tell(item: Item?, tall: Boolean) {
        val old = sheet.said
        if (tall && !held) deal() // racing along a row, the posters wait with the words
        if (old != null && old.item === item) return old.refresh()
        old?.leave()
        sheet.said = null
        removeCallbacks(tell)
        // Racing along a row, only the title that the remote stops at gets its words. Those of a page come with it.
        if (item != null) if (old == null && going != null && !held) tell.run() else postDelayed(tell, if (held) 200 else 70)
    }

    private val tell = Runnable {
        val item = item ?: return@Runnable
        val tall = sheet.key != null
        if (tall) deal()
        sheet.said = Words(item, tall).also {
            sheet.words.addView(it, LayoutParams(-2, -2, Gravity.BOTTOM).apply { leftMargin = look.left; bottomMargin = look.of(if (tall) WORDS_UP else 540 - 362) })
            it.arrive()
        }
    }

    private fun deal() { row?.takeIf { sheet.key == it.key }?.let(sheet.covers::aim) }

    /**
     * The posters of a row, on a pile: the open title's is on top, and a little of the one before shows at its left. With the
     * next title that one's poster comes in over the open one, which goes back to where the one before was. The other way
     * round it leaves again. So none of them ever goes away only to come back.
     */
    private inner class Covers : FrameLayout(look.screen) {
        private val cards = LinkedHashMap<String, Cover>() // by the id of the title
        private val without = HashSet<String>() // whose poster can't be had
        private var open: String? = null
        private var last = 0
        private var glide: ValueAnimator? = null

        init { clipChildren = false }

        /** Whether there's a poster of [item] here. */
        fun has(item: Item) = !item.live && item.poster != null && item.id !in without

        fun aim(row: Row) {
            val fresh = open == null
            val at = row.at
            val title = row.items.getOrNull(at)
            fade(title != null && has(title))
            if (title?.id == open && title != null && (at == 0 || row.items[at - 1].id in cards || !has(row.items[at - 1]))) return
            val forward = at >= last
            val step = abs(at - last) <= 1
            val was = open
            open = title?.id
            last = at
            val before = row.items.getOrNull(at - 1)?.takeIf { it.id != title?.id }
            val top = cards[was]?.place?.now ?: 0f
            // Those that weren't here: the open one comes from the right, or was below all the time; the one before was there
            // all the time too, unless the remote has jumped: then it takes the place of the last one on its way back.
            if (title != null && has(title)) cards.getOrPut(title.id) { Cover(title).apply { place.aim(if (fresh || !forward) 0f else -1f, true); seen.aim(1f, true) } }
            if (before != null && has(before)) cards.getOrPut(before.id) {
                Cover(before).apply { place.aim(if (fresh || !forward) 1f else top.coerceIn(0f, 1f), true); seen.aim(if (fresh || !forward || step) 1f else 0f, true) }
            }
            val deals = cards.mapValues { (id, card) ->
                val index = if (id == title?.id) at else if (id == before?.id) at - 1 else row.items.indexOfFirst { it.id == id }
                dealt(index, at, id == was || card.place.aimed < 0f)
            }
            for ((id, deal) in deals.entries.sortedBy { it.value.layer }) cards.getValue(id).run {
                if (parent == null) this@Covers.addView(this, LayoutParams(-1, -1)) else bringToFront()
                place.aim(deal.place, fresh); seen.aim(deal.seen, fresh)
                step(0f)
            }
            glide?.cancel()
            if (fresh) return
            glide = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SearchLook.GLIDE_MS
                interpolator = SearchLook.GLIDE
                addUpdateListener { a ->
                    cards.values.forEach { it.step(a.animatedValue as Float) }
                    if (a.animatedFraction >= 1f) for ((id, deal) in deals) if (!deal.stays) cards.remove(id)?.let { removeView(it); letGo(it) }
                }
                start()
            }
        }

        fun stop() { glide?.cancel() }

        private fun lost(item: Item) {
            without += item.id
            cards.remove(item.id)?.let { removeView(it); letGo(it) }
            if (open == item.id) { fade(false); sheet.said?.refresh() }
        }

        private fun fade(on: Boolean) {
            if (tag == null && on && going == null && isShown) alpha = 0f
            fade(on, 300)
        }

        override fun hasOverlappingRendering() = false

        /** One poster. Its place is 0 on top of the pile, 1 behind it, and -1 where it comes from and leaves to. */
        private inner class Cover(item: Item) : ImageView(look.screen) {
            val place = Slide()
            val seen = Slide()
            private val shade = ColorDrawable(Color.BLACK).apply { alpha = 0 }

            init {
                scaleType = ScaleType.CENTER_CROP
                setBackgroundColor(SearchLook.EMPTY_CARD)
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, look.of(11).toFloat())
                }
                clipToOutline = true
                foreground = shade
                WatchedTitles.follow(this, item.type, item.id) { on ->
                    foreground = if (on) LayerDrawable(arrayOf(WatchedMark(look.screen, look.of(22), look.of(8)), shade)) else shade
                }
                var empty = false
                Images.load(item.poster, this, look.of(COVER_W), urgent = true, failed = { lost(item) }) {
                    if (empty) ObjectAnimator.ofInt(this, "imageAlpha", 0, 255).setDuration(160).start()
                }
                empty = drawable == null
            }

            fun step(t: Float) {
                place.step(t); seen.step(t)
                val back = place.now.coerceAtLeast(0f)
                val away = (-place.now).coerceAtLeast(0f)
                translationX = look.of(COMES) * away - (look.of(PEEK) + look.of(COVER_W) * (1 - BEFORE) / 2) * back
                scaleX = 1 - (1 - BEFORE) * back; scaleY = scaleX
                shade.alpha = (255 * PAST * back).roundToInt()
                alpha = seen.now * ((1 - away) * SOLID).coerceAtMost(1f)
            }
        }
    }

    /** The logo of a title and a line about it; in a tall row also its story, and room for its poster beside them. */
    private inner class Words(val item: Item, val tall: Boolean) : LinearLayout(look.screen) {
        private val logo = LogoView(look.screen)
        private val name = look.words(item.name, 38).apply { letterSpacing = -.03f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.BOTTOM }
        private val line = look.oneLine("", 15)
        private val story = look.words("", 14, 0xE6FBF7F0.toInt(), bold = false).apply {
            maxLines = STORY
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(look.of(20) - paint.getFontMetricsInt(null).toFloat(), 1f)
        }
        private var shown: String? = null
        private val room = View(look.screen) // of the poster
        private var seen = false

        init {
            gravity = Gravity.BOTTOM
            if (tall) addView(room, LayoutParams(look.of(COVER_W), look.of(COVER_H)).apply { marginEnd = look.of(COVER_GAP) })
            val text = LinearLayout(look.screen).apply { orientation = VERTICAL }
            val top = FrameLayout(look.screen)
            top.addView(name, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            top.addView(logo, FrameLayout.LayoutParams(look.of(if (tall) LOGO_W else 280), look.of(85), Gravity.BOTTOM))
            text.addView(top, LayoutParams(-1, look.of(96)))
            text.addView(line, LayoutParams(-1, look.of(20)).apply { topMargin = look.of(13) })
            line.gravity = Gravity.CENTER_VERTICAL
            if (tall) text.addView(story, LayoutParams(-1, look.of(20 * STORY)).apply { topMargin = look.of(3) })
            addView(text, LayoutParams(look.of(if (tall) 440 else 550), -2))
            refresh()
            if (tall && !item.live) WatchedTitles.follow(this, item.type, item.id) { seen = it; refresh() }
        }

        override fun hasOverlappingRendering() = false

        fun refresh() {
            if (tall) story.text = item.about
            val cover = sheet.covers.has(item)
            room.visibility = if (cover) INVISIBLE else GONE
            line.leadWith(look, seen && !cover) // else the poster has the mark
            line.fitGenres(look.of(if (tall) 440 else 550) - if (seen && !cover) look.of(23) else 0) { withTags(if (tall) host.facts(item, it) else host.line(item, it)) }
            val url = item.logo ?: return
            if (url == shown) return
            shown = url
            if (!isAttachedToWindow) Entrance.awaitLogo(name) { logo.drawable == null }
            Images.load(url, logo, look.of(SearchLook.LOGO_W), urgent = true, look = SearchLook.lightLogo, failed = { name.visibility = VISIBLE }) { name.visibility = GONE }
        }

        /** Goes while the title's page is in front, and comes back after it. */
        fun fade(on: Boolean) { for (view in listOf(name, logo, line, story)) view.animate().alpha(if (on) 1f else 0f).setDuration(if (on) 300 else OUT_MS).start() }

        /** With its page, or on it after the words of another title have left. */
        fun arrive() {
            if (going != null && (logo.drawable != null || item.logo == null && item.settled)) return
            alpha = 0f
            animate().alpha(1f).setStartDelay(if (going == null) 110 else 0).setDuration(300).start()
        }

        fun leave() = animate().alpha(0f).setStartDelay(0).setDuration(OUT_MS).withEndAction { (parent as? ViewGroup)?.removeView(this); letGo(this) }.start()
    }

    // ---------- Continue Watching ----------

    private inner class Shelf : FrameLayout(look.screen) {
        private var tickets = emptyList<Ticket>()
        private var glide: ValueAnimator? = null
        private val before = look.peek // where the first one begins in here: the end of the one before it shows beside the menu

        var tint = SearchLook.EMPTY_CARD
            set(value) { field = value; tickets.forEach { it.paint() } }

        /** Every title has a place, and only those near the screen their pictures. */
        fun show(list: List<Item>) {
            val old = tickets.associateBy { it.item.id }
            tickets = list.map { item -> old[item.id]?.takeIf { it.item === item } ?: Ticket(item).also { new -> old[item.id]?.let(new::follow) } }
            for (ticket in old.values) if (ticket !in tickets) { removeView(ticket); ticket.sign?.let(::removeView); letGo(ticket) }
            for (ticket in tickets) if (ticket.parent == null) {
                addView(ticket, LayoutParams(look.of(OPEN), look.of(POSTER_H)))
                ticket.sign?.let { addView(it, LayoutParams(look.of(SIGN_W), look.of(LINE)).apply { topMargin = look.of(FOOT_LINE - SHELF_TOP) - look.of(LINE) / 2 }) }
            }
        }

        fun each(run: (Ticket) -> Unit) = tickets.forEach(run)

        fun turn() {
            val step = look.of(STEP)
            val open = look.of(OPEN)
            val shift = shelfShift(at, tickets.size, step, open, look.width - look.left - look.of(60))
            val first = shift / step // the posters before it have left the screen
            var changed = false
            tickets.forEachIndexed { i, ticket ->
                val here = i == at
                changed = ticket.aim((before + i * step - shift + if (i > at) open - look.of(POSTER_W) else 0).toFloat(), if (here) 1f else 0f, if (here && part != Part.APPS && this@HomeStage.isFocused) 1f else 0f, if (i > at) 1f else 0f) || changed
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
        private val x = Slide(); private val open = Slide(); private val lit = Slide(); private val told = Slide()
        private var placed = false
        private var loaded = false
        private var edge = look.of(POSTER_W)
        private val poster = ImageView(look.screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private val name = look.words(item.name, 11).apply { gravity = Gravity.CENTER; setPadding(look.of(6), 0, look.of(6), 0); maxLines = 5; ellipsize = TextUtils.TruncateAt.END }
        private val go = look.oneLine(item.fresh?.let(look.screen::newOf) ?: look.screen.getString(if (item.resumeAt > 0) R.string.action_resume else R.string.action_play), 19).apply { letterSpacing = -.02f; gravity = Gravity.CENTER_VERTICAL }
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

        /** Below the poster of a show with new episodes, on the line of the next page's name, which the open ticket is above. */
        val sign = item.fresh?.let { look.oneLine(look.screen.newInShort(it), 12, SearchLook.WARM).apply { letterSpacing = -.02f; gravity = Gravity.CENTER; alpha = 0f } }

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
            poster.markWatched(look, item.type, item.id, 18, 5)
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
        fun follow(old: Ticket) { own = old.own; placed = true; x.now = old.x.now; open.now = old.open.now; lit.now = old.lit.now; told.now = old.told.now; paint() }

        fun refresh() {
            place.text = host.place(item)
            state.text = item.fresh?.let(look.screen::outSince) ?: item.timeLeft ?: if (item.nextEpisodePending || item.type == "series")
                listOfNotNull(look.screen.getString(R.string.player_next_episode), host.length(item)).joinToString(Screen.DOT) else ""
            if (pictured != null) picture(true)
            val new = if (item.fresh == null) item.newEpisodeCount else 0 // that one has words for it
            badge.text = if (new > 0) "$new" else ""
            badge.visibility = if (new > 0) VISIBLE else GONE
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

        /** Where to be, how far open and how light, and whether its [sign] shows; whether that's anything new. */
        fun aim(to: Float, wide: Float, light: Float, signed: Float): Boolean {
            val changed = !placed || x.aimed != to || open.aimed != wide || lit.aimed != light || told.aimed != signed
            x.aim(to, !placed); open.aim(wide, !placed); lit.aim(light, !placed); told.aim(signed, !placed)
            placed = true
            return changed
        }

        fun step(t: Float) {
            x.step(t); open.step(t); lit.step(t); told.step(t)
            translationX = x.now
            sign?.let { it.translationX = x.now - look.of(SIGN_W - POSTER_W) / 2f; it.alpha = told.now }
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
            veil.colors = intArrayOf(lighter(colour, .22f) and 0xE6FFFFFF.toInt(), lighter(colour, .24f) and 0xA8FFFFFF.toInt(), lighter(colour, .2f) and 0x61FFFFFF.toInt())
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

    /** The titles beside the open one of a tall row: the next two, at the right. */
    private inner class Strips(val row: Row) : FrameLayout(look.screen) {
        private val step = look.of(SLICE)
        private val strips = HashMap<Item, Strip>()
        private var glide: ValueAnimator? = null

        fun aim(fresh: Boolean = false) {
            val fit = slicesAfter(row.at, row.items.size)
            // Those that show, the one that just went or comes back, and the one that comes next. The one that opens leaves
            // to the left, under the edge of the picture. At the end of a row nothing takes its place: it stays where it is
            // and goes, and the picture is there.
            val near = (0..fit + 1).mapNotNull { place -> row.items.getOrNull(row.at + place)?.let { it to place } }.toMap()
            for ((item, strip) in strips.toMap()) if (item !in near) { strips.remove(item); removeView(strip); letGo(strip) }
            for ((item, place) in near) {
                val x = ((SLICES - fit + place - 1) * step).toFloat()
                val seen = if (place > 0 || fit == SLICES) 1f else 0f
                val strip = strips[item] ?: Strip(item).also { strips[item] = it; it.aim(x, seen, true); addView(it, LayoutParams(step, -1)) }
                strip.aim(x, seen, fresh)
            }
            glide?.cancel()
            if (fresh) return
            glide = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SearchLook.GLIDE_MS
                interpolator = SearchLook.GLIDE
                addUpdateListener { a -> strips.values.forEach { it.step(a.animatedValue as Float) } }
                start()
            }
        }

        /** The details of [item] are in. */
        fun refresh(item: Item) { strips[item]?.refresh() }

        fun stop() { glide?.cancel() }
    }

    /** A title's tall picture with its name at the foot, and a thin dark line at its left. */
    private inner class Strip(val item: Item) : FrameLayout(look.screen) {
        private val x = Slide(); private val seen = Slide()
        private val face = FrameLayout(look.screen)
        private val picture = SliceView(look.screen, look.of(SLICE - LINE_W), look.height, foot = look.of(FOOT))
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
            val mark = View(look.screen).apply { background = WatchedMark(look.screen, look.of(20)); visibility = GONE }
            foot.addView(mark, LinearLayout.LayoutParams(look.of(20), look.of(20)).apply { bottomMargin = look.of(8) })
            if (!item.live) WatchedTitles.follow(this, item.type, item.id) { mark.visibility = if (it) VISIBLE else GONE }
            foot.addView(look.words(item.name, 14).apply { letterSpacing = -.018f; maxLines = 3; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(look.of(17) - paint.getFontMetricsInt(null).toFloat(), 1f) })
            foot.addView(rating, LinearLayout.LayoutParams(-1, -2).apply { topMargin = look.of(4) })
            face.addView(foot, LayoutParams(look.of(SLICE - LINE_W - 2 * 11), -2, Gravity.BOTTOM).apply { leftMargin = look.of(11); bottomMargin = look.of(30) })
            addView(face, LayoutParams(-1, -1).apply { leftMargin = look.of(LINE_W) })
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
    }

    companion object { // units
        const val SLICES = 2
        private const val AHEAD = 4 // more titles whose slices are made while the remote rests
        private const val SLICE = 136 // with the line at its left
        private const val COVER_W = 128
        private const val COVER_H = 192
        private const val COVER_GAP = 24
        private const val PEEK = 19 // what shows of the poster behind it
        private const val BEFORE = .91f // its size
        private const val PAST = .2f // how much darker it is
        private const val COMES = 52 // how far from the right the next one comes
        private const val SOLID = 1.8f // it stops being see-through long before it is there: else two posters show through each other
        private const val WORDS_UP = 55 // from the foot of the page, in a tall row
        private const val STORY = 3 // lines
        private const val LINE_W = 2
        private const val FOOT = 210
        private const val TITLE = 23
        private const val LINE = 30
        private const val POSTER_W = 72
        private const val POSTER_H = 108
        private const val STEP = 82
        private const val ON_SCREEN = 12 // posters from one edge to the other, and the next one
        private const val OPEN = 320
        private const val RING = 2
        private const val DIM = .5f
        private const val SHELF_TOP = 384
        private const val SHELF_ROOM = 150 // with the words below the posters
        private const val FOOT_LINE = 515 // the middle of the line at the foot of a page
        private const val SIGN_W = 80
        private const val LOGO_W = 300
        private const val OUT_MS = 110L
        private const val HURRY_MS = 900L
        private const val MINUTE_MS = 20_000L
        private const val QUIET = 0xBDFBF7F0.toInt()
    }
}
