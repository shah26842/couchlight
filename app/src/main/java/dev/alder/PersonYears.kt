package dev.alder

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** A title that a person worked on: whom they played, if anyone, and the year of it. */
internal class Credit(val meta: Meta, val role: String?, val year: Int)

/** The years of a person's titles, the latest first; the titles of a year stay in the order they come in. */
internal fun creditYears(credits: List<Credit>): List<Pair<Int, List<Credit>>> =
    credits.distinctBy { it.meta.type to it.meta.id }.groupBy { it.year }.toList().sortedByDescending { it.first }

/** The first of [count] things shown when only [room] fit and the one at [at] must be among them, with one before it. */
internal fun firstShown(at: Int, count: Int, room: Int): Int = (at - 1).coerceIn(0, (count - room).coerceAtLeast(0))

/**
 * Where the open column begins and ends when the one at [at] of [count] is open: a closed one stays at its left and three
 * at its right, as far as there are any, so the open one takes what they leave and every year that shows is whole.
 */
internal fun openSpan(at: Int, count: Int, width: Int, slim: Int): Pair<Int, Int> =
    minOf(at, 1) * slim to width - (count - 1 - at).coerceIn(0, 3) * slim

/**
 * A person's titles, year by year, as pictures from the top of the screen to the bottom. The first is the person. Left
 * and Right go through the years, Up and Down through the titles of a year. The open picture stays where it is and melts
 * into the next one; only the closed years beside it move, one place along and under its edge.
 */
@SuppressLint("ViewConstructor")
internal class PersonYears(look: SearchLook, private val person: CastMember, years: List<Pair<Int, List<Credit>>>, private val count: String, private val onOpen: (Meta) -> Unit) :
    Stage(look) {
    override val glow = SearchLook.INK

    private val tall = look.height
    private val slim = look.of(96)
    private val line = look.of(2) // between two years
    private val across = maxOf(look.width, tall * 16 / 9) // a picture's width
    private val years = years.map { (year, credits) -> Year(year, credits) }
    private val strips: List<Strip> = listOf(Portrait()) + this.years.map(::Closed)
    private var active = 0
    private val left = Slide(); private val right = Slide() // the open column's edges
    private var edge = 0 // its width
    private val open = FrameLayout(look.screen)
    private val pictures = Melt(look)
    private val shades = listOf(shade(GradientDrawable.Orientation.BOTTOM_TOP, ink(.94f), ink(.8f), ink(.42f), ink(0f)), shade(GradientDrawable.Orientation.TOP_BOTTOM, ink(.82f), ink(0f)))
    private var label: Label? = null
    private var glide: ValueAnimator? = null
    private var tone: Int? = null // the portrait's colour

    init {
        setBackgroundColor(SearchLook.INK)
        strips.forEach { addView(it, LayoutParams(slim - line, tall)) }
        open.isFocusable = true
        open.noHighlight()
        look.round(open, 0) { edge }
        // Only the pictures melt. What lies over them is drawn once and stays, or fades by itself: a slow TV can do that.
        open.addView(pictures, LayoutParams(-1, -1))
        open.addView(shades[0], LayoutParams(-1, look.of(330), Gravity.BOTTOM))
        open.addView(shades[1], LayoutParams(-1, look.of(172)))
        open.setOnClickListener { if (active == 0) go(1) else years()?.let { onOpen(it.films[it.at].credit.meta) } }
        addView(open, LayoutParams(-1, -1))
        aim(0, atOnce = true)
        step(1f)
        turn(atOnce = true)
    }

    private fun years() = years.getOrNull(active - 1)
    private fun ink(alpha: Float) = ((alpha * 255).roundToInt() shl 24) or (SearchLook.INK and 0xFFFFFF)
    private fun shade(from: GradientDrawable.Orientation, vararg colours: Int) = View(look.screen).apply { background = GradientDrawable(from, colours) }
    private fun picture() = ImageView(look.screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }

    private fun View.mark(film: Film, size: Int, inset: Int) = markWatched(look, film.credit.meta.type, film.credit.meta.id, size, inset)

    override fun focus() = open.requestFocus()

    /** Every arrow stays on this page, also where there's nothing further: Back leaves it. */
    override fun step(code: Int): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> go(active - 1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> go(active + 1)
            KeyEvent.KEYCODE_DPAD_UP -> label?.move(-1)
            else -> label?.move(1)
        }
        return true
    }

    private fun go(to: Int) {
        if (to !in strips.indices) return
        aim(to)
        glide?.cancel()
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SearchLook.GLIDE_MS
            interpolator = SearchLook.GLIDE
            addUpdateListener { step(it.animatedValue as Float) }
            start()
        }
        turn()
    }

    private fun aim(to: Int, atOnce: Boolean = false) {
        val before = active
        active = to
        val (from, until) = openSpan(to, strips.size, look.width + line, slim) // the last one has no line after it
        // The year that closes comes out from under the edge of the open one, on the side that it goes to.
        if (before != to) strips[before].x.now = if (before < to) left.now else right.now - slim
        strips.forEachIndexed { n, strip ->
            strip.x.aim((if (n < to) from - (to - n) * slim else if (n > to) until + (n - to - 1) * slim else if (before < to) until - slim else from).toFloat(), atOnce)
            strip.visibility = if (strip.x.within(-slim.toFloat(), look.width.toFloat())) VISIBLE else INVISIBLE
            if (n in to - 3..to + 5) strip.load() else if (n !in to - 7..to + 9) strip.unload()
        }
        left.aim(from.toFloat(), atOnce); right.aim(until.toFloat(), atOnce)
    }

    private fun step(t: Float) {
        strips.forEach { it.x.step(t); it.translationX = it.x.now }
        left.step(t); right.step(t)
        open.translationX = left.now
        val width = (right.now - left.now).roundToInt() - line
        if (width == edge) return
        edge = width
        open.invalidateOutline()
        pictures.each { (it as Fits).fit(width) }
        label?.fit(width)
    }

    /** Shows what's in the open column now. */
    private fun turn(atOnce: Boolean = false) {
        val year = years()
        pictures.each { (it as? Face)?.leave() }
        label?.leave()
        label = year?.let(::Label)?.also { open.addView(it, LayoutParams(-1, -1)); it.fit(edge); it.arrive() }
        if (year == null) show(Face(), atOnce) else show(year)
        for (shade in shades) if (atOnce) shade.alpha = 0f else shade.animate().alpha(if (year == null) 0f else 1f).setDuration(SearchLook.GLIDE_MS).start()
        say(label?.said ?: "${person.name}, $count")
    }

    private fun show(year: Year) {
        show(Still(year, year.films[year.at]))
        for (near in listOf(year.at - 1, year.at + 1)) year.films.getOrNull(near)?.let { Images.prefetch(it.credit.meta.widePicture(), across) }
    }

    private fun <T> show(next: T, atOnce: Boolean = false) where T : View, T : Fits {
        next.fit(edge)
        pictures.show(next, atOnce)
    }

    /** The remote stays on the same view, so what's new there is read out by itself. */
    private fun say(words: String) {
        open.contentDescription = words
        if (open.isFocused) open.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)
    }

    private class Film(val credit: Credit, val role: String?, val hue: Int)

    private inner class Year(val number: Int, credits: List<Credit>) {
        val films = credits.mapIndexed { i, credit -> Film(credit, credit.role?.let { look.screen.getString(R.string.person_role, it) }, hsl(ownHue(number, i), .42f, .2f)) }
        var at = 0 // stays where it was when the remote comes back

        /** The picture as a closed year has it. Beside others in its year it's a small one until that year opens. */
        fun small(film: Film, into: ImageView, done: () -> Unit = {}) {
            val url = film.credit.meta.widePicture()
            if (films.size > 1) Images.load(url?.replace("/t/p/w1280/", "/t/p/w780/"), into, across * 2 / 5, orElse = film.credit.meta.poster, done = done)
            else Images.load(url, into, across, orElse = film.credit.meta.poster, done = done)
        }
    }

    /** A closed column. */
    private abstract inner class Strip : FrameLayout(look.screen) {
        val x = Slide()
        private var loaded = false

        init { setBackgroundColor(SearchLook.EMPTY_CARD) }

        abstract fun fill()
        fun load() { if (!loaded) { loaded = true; fill() } }
        fun unload() {
            if (!loaded) return
            loaded = false
            letGo(this)
        }
    }

    private inner class Portrait : Strip() {
        private val photo = picture()

        init {
            addView(look.words(person.initials, 40, 0x40FBF7F0).apply { gravity = Gravity.CENTER }, LayoutParams(-1, -1))
            addView(photo, LayoutParams(-1, -1))
        }

        override fun fill() { person.photo?.takeIf { it.isNotBlank() }?.let { Images.load(largerPortrait(it), photo, tall * 2 / 3, orElse = it) } }
    }

    private inner class Closed(private val year: Year) : Strip() {
        // Under each other; the colour shows where there's no picture. A title alone has all of the height, and a picture for that.
        private val cells = year.films.take(4).map { film -> (if (year.films.size == 1) SliceView(look.screen, slim - line, tall) else picture()).apply { setBackgroundColor(film.hue) } }

        init {
            val high = tall / cells.size
            cells.forEachIndexed { i, cell -> cell.mark(year.films[i], 18, 6); addView(cell, LayoutParams(-1, high - if (i < cells.size - 1) line else 0).apply { topMargin = i * high }) }
            addView(shade(GradientDrawable.Orientation.BOTTOM_TOP, ink(.94f), ink(.78f), ink(0f)), LayoutParams(-1, look.of(165), Gravity.BOTTOM))
            addView(look.oneLine("${year.number}", 31).apply { letterSpacing = -.05f; gravity = Gravity.CENTER }, LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = look.of(28) })
        }

        override fun fill() = cells.forEachIndexed { i, cell ->
            val meta = year.films[i].credit.meta
            if (cell is SliceView) cell.show(meta.id, meta.type, meta.widePicture(), meta.poster) else year.small(year.films[i], cell)
        }
    }

    /** What's in the open column is as wide as the screen; [fit] says how much of that can be seen. */
    private interface Fits { fun fit(width: Int) }

    private fun View.quit(then: () -> Unit = {}) { animate().alpha(0f).setStartDelay(0).setDuration(110).withEndAction(then).start() }
    private fun View.arrive() { alpha = 0f; animate().alpha(1f).setStartDelay(70).setDuration(SearchLook.GLIDE_MS - 70).start() }

    private inner class Face : FrameLayout(look.screen), Fits {
        private val photoWide = tall * 2 / 3
        private val photo = FrameLayout(look.screen)
        private val melt = View(look.screen) // the photo's left side goes over into the column's colour
        private val words = LinearLayout(look.screen).apply { orientation = LinearLayout.VERTICAL }

        init {
            val soft = picture(); val sharp = picture()
            photo.addView(look.words(person.initials, 150, 0x40FBF7F0).apply { gravity = Gravity.CENTER }, LayoutParams(-1, -1))
            photo.addView(soft, LayoutParams(-1, -1))
            photo.addView(sharp, LayoutParams(-1, -1))
            photo.addView(melt, LayoutParams(photoWide * 3 / 10, -1))
            addView(photo, LayoutParams(photoWide, -1))
            addView(shade(GradientDrawable.Orientation.BOTTOM_TOP, ink(.82f), ink(.4f), ink(0f)), LayoutParams(-1, tall / 2, Gravity.BOTTOM))
            val room = look.of(430).toFloat()
            words.addView(look.words(person.name, 66).apply {
                letterSpacing = -.055f
                maxLines = 3
                val size = listOf(66, 58, 50, 42, 34).firstOrNull { size ->
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, look.of(size).toFloat())
                    text.split(' ').all { paint.measureText(it) <= room }
                } ?: 34
                setLineSpacing(look.of(size * .94f) - paint.getFontMetricsInt(null).toFloat(), 1f)
            }, LinearLayout.LayoutParams(room.roundToInt(), -2))
            if (person.isDirector) words.addView(look.oneLine(look.screen.getString(R.string.cast_director), 20, SearchLook.WARM),
                LinearLayout.LayoutParams(-2, -2).apply { topMargin = look.of(12) })
            words.addView(look.oneLine(count, 17), LinearLayout.LayoutParams(-2, -2).apply { topMargin = look.of(if (person.isDirector) 4 else 14) })
            addView(words, LayoutParams(-2, -2, Gravity.BOTTOM).apply { leftMargin = look.of(48); bottomMargin = look.of(32) })
            colour(tone ?: SearchLook.EMPTY_CARD)
            person.photo?.takeIf { it.isNotBlank() }?.let { url ->
                // The small one is here already, from the cast; the large one takes its place.
                Images.load(url, soft, look.of(93), urgent = true) {
                    val bitmap = (soft.drawable as? BitmapDrawable)?.bitmap ?: return@load
                    if (tone == null) look.screen.background({ samplePixels(bitmap, 24, 36)?.let { sceneColor(it, most = .6f, lightness = .24f, browns = .3f) } }) { r ->
                        r.getOrNull()?.let { tone = it; colour(it) }
                    }
                }
                Images.load(largerPortrait(url), sharp, photoWide, urgent = true)
            }
        }

        private fun colour(value: Int) {
            setBackgroundColor(value)
            melt.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(value, value and 0xFFFFFF))
        }

        override fun fit(width: Int) { photo.translationX = (width - photoWide).toFloat() }

        /** The words go before the next ones are there, or the two would lie over each other. */
        fun leave() = words.quit()
    }

    /** A title's picture over the whole open column: the small one is here already, from the closed year. */
    @SuppressLint("AppCompatCustomView")
    private inner class Still(year: Year, film: Film) : ImageView(look.screen), Fits {
        private val coming = List(if (year.films.size > 1) 2 else 1) { ImageView(look.screen) }

        init {
            scaleType = ScaleType.CENTER_CROP
            setImageDrawable(ColorDrawable(film.hue))
            year.small(film, coming[0]) { if (coming.last() === coming[0] || coming[1].drawable == null) setImageDrawable(coming[0].drawable) }
            coming.getOrNull(1)?.let { Images.load(film.credit.meta.widePicture(), it, across, urgent = true) { setImageDrawable(it.drawable) } }
        }

        override fun fit(width: Int) { translationX = (width - look.width) / 2f }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            coming.forEach { it.tag = null; it.setImageDrawable(null) } // one still on its way is for nobody
        }
    }

    /** The number of the open year, what its title is, and at the right the posters of all its titles. */
    private inner class Label(private val year: Year) : FrameLayout(look.screen) {
        private val films = year.films
        private var words = Words(films[year.at].credit, films[year.at].role).also { if (films.size == 1) it.mark() }
        private val rail = object : FrameLayout(look.screen) { override fun hasOverlappingRendering() = false }
        private val posters = films.map { film ->
            picture().apply {
                setBackgroundColor(SearchLook.EMPTY_CARD)
                look.round(this, 8)
                if (films.size == 1) return@apply
                Images.load(film.credit.meta.poster, this, look.of(POSTER), orElse = film.credit.meta.background)
                mark(film, 16, 4)
            }
        }
        private val places = films.map { Slide() }; private val seen = films.map { Slide() }
        private val ring = View(look.screen).apply {
            background = GradientDrawable().apply { setStroke(look.of(2), SearchLook.LIGHT); cornerRadius = look.of(10).toFloat() }
        }
        private val ringAt = Slide()
        private var glide: ValueAnimator? = null

        val said get() = films[year.at].let { listOfNotNull("${year.number}", it.credit.meta.name, it.role).joinToString(", ") }

        init {
            addView(look.oneLine("${year.number}", 88).apply { letterSpacing = -.05f }, LayoutParams(-2, -2).apply { leftMargin = look.of(20); topMargin = look.of(17) })
            if (films.size > 1) {
                posters.forEach { rail.addView(it, LayoutParams(look.of(POSTER), look.of(POSTER * 1.5f)).apply { leftMargin = look.of(3) }) }
                rail.addView(ring, LayoutParams(look.of(POSTER + 6), look.of(POSTER * 1.5f + 6)))
                addView(rail, LayoutParams(look.of(POSTER + 6), -1))
            }
            aim(atOnce = true)
            slide(1f)
            put(words)
        }

        override fun hasOverlappingRendering() = false // it fades without a layer of its own

        private fun put(words: Words) {
            addView(words, LayoutParams(look.of(460), -2, Gravity.BOTTOM).apply { leftMargin = look.of(24); bottomMargin = look.of(30) })
            words.fill()
        }

        fun fit(width: Int) { rail.translationX = (width - look.of(25 + POSTER)).toFloat() }

        fun leave() = quit { open.removeView(this); letGo(this) }

        fun move(by: Int) {
            if (year.at + by !in films.indices) return
            year.at += by
            aim()
            glide?.cancel()
            glide = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SearchLook.GLIDE_MS
                interpolator = SearchLook.GLIDE
                addUpdateListener { slide(it.animatedValue as Float) }
                start()
            }
            words.let { last -> last.quit { removeView(last); letGo(last) } }
            words = Words(films[year.at].credit, films[year.at].role).also { put(it); it.arrive() }
            show(year)
            say(said)
        }

        private fun aim(atOnce: Boolean = false) {
            val pitch = look.of(POSTER * 1.5f + 10)
            val shown = minOf(films.size, 4)
            val first = firstShown(year.at, films.size, shown)
            val from = (tall - shown * pitch + look.of(10)) / 2
            films.indices.forEach { m ->
                places[m].aim((from + (m - first) * pitch).toFloat(), atOnce)
                seen[m].aim(if (m !in first until first + shown) 0f else if (m == year.at) 1f else .6f, atOnce)
            }
            ringAt.aim((from + (year.at - first) * pitch - look.of(3)).toFloat(), atOnce)
        }

        private fun slide(t: Float) {
            posters.forEachIndexed { m, poster -> places[m].step(t); seen[m].step(t); poster.translationY = places[m].now; poster.alpha = seen[m].now }
            ringAt.step(t)
            ring.translationY = ringAt.now
        }
    }

    /** The logo, role, story and facts of a title in the open year. */
    private inner class Words(private val credit: Credit, role: String?) : LinearLayout(look.screen) {
        override fun hasOverlappingRendering() = false

        private val meta = credit.meta
        private val logo = LogoView(look.screen)
        private val name = look.words(meta.name, 38).apply { letterSpacing = -.03f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.BOTTOM }
        private val about = look.words(meta.description.orEmpty(), 15, 0xE0FBF7F0.toInt(), bold = false).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(look.of(21) - paint.getFontMetricsInt(null).toFloat(), 1f)
        }
        private val facts = look.oneLine("", 14).apply { write(meta) }
        private var filled = false
        private val ask = Runnable {
            if (!isAttachedToWindow) return@Runnable // the remote went on
            look.screen.fullMeta(meta) { full ->
                filled = true
                facts.write(full)
                full.description?.let { about.text = it }
            }
        }

        init {
            orientation = VERTICAL
            val title = FrameLayout(look.screen)
            title.addView(name, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            title.addView(logo, FrameLayout.LayoutParams(look.of(300), look.of(85), Gravity.BOTTOM))
            addView(title, LayoutParams(-1, look.of(96)))
            role?.let { addView(look.oneLine(it, 20, SearchLook.WARM), LayoutParams(-1, -2).apply { topMargin = look.of(12) }) }
            addView(about, LayoutParams(-1, -2).apply { topMargin = look.of(if (role == null) 12 else 5) })
            addView(facts, LayoutParams(-1, -2).apply { topMargin = look.of(8) })
            Images.load(meta.logo ?: Images.logoFor(meta.id), logo, look.of(300), urgent = true, look = SearchLook.lightLogo) { name.visibility = GONE }
        }

        private fun TextView.write(of: Meta) = fitGenres(look.of(460 - 23)) { look.screen.factsOf(of, it) } // the mark of a watched one has room

        /** A title alone in its year has no poster that could have the mark of a watched one. */
        fun mark() = WatchedTitles.follow(facts, meta.type, meta.id) { on -> facts.leadWith(look, on) }

        /** The rest of the facts, once the remote stays here a moment. */
        fun fill() {
            removeCallbacks(ask)
            if (!filled) postDelayed(ask, 150)
        }
    }

    private companion object {
        const val POSTER = 66 // units
    }
}
