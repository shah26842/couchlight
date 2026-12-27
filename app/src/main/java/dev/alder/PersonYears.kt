package dev.alder

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.math.roundToInt

/** A title that a person worked on: whom they played, if anyone, and the year of it. */
internal class Credit(val meta: Meta, val role: String?, val year: Int)

/** The years of a person's titles, the latest first; the titles of a year stay in the order they come in. */
internal fun creditYears(credits: List<Credit>): List<Pair<Int, List<Credit>>> =
    credits.distinctBy { it.meta.type to it.meta.id }.groupBy { it.year }.toList().sortedByDescending { it.first }

/** The first of [count] things shown when only [room] fit and the one at [at] must be among them, with one before it. */
internal fun firstShown(at: Int, count: Int, room: Int): Int = (at - 1).coerceIn(0, (count - room).coerceAtLeast(0))

/**
 * A person's titles, year by year, as pictures from the top of the screen to the bottom. The first is the person. Left
 * and Right go through the years, and the one with the remote opens wide; Up and Down go through the titles of a year.
 */
@SuppressLint("ViewConstructor")
internal class PersonYears(look: SearchLook, person: CastMember, years: List<Pair<Int, List<Credit>>>, count: String, private val onOpen: (Meta) -> Unit) :
    Stage(look) {
    override val barred = false // the pictures go up to the edge; the clock stays where it is

    private val tall = look.height
    private val slim = look.of(108)
    private val wide = maxOf(look.of(600), look.width - years.size * slim)
    private val line = look.of(2) // between two years
    private val across = tall * 16 / 9 // a picture's width
    private val panels: List<Panel> = listOf(Portrait(person, count)) + years.map { (year, credits) -> Year(year, credits) }
    private var active = 0
    private var glide: ValueAnimator? = null

    init {
        setBackgroundColor(SearchLook.INK)
        panels.forEach { addView(it, LayoutParams(wide, tall)) }
        addView(View(look.screen).apply { // behind the clock
            background = GradientDrawable().apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                setGradientCenter(1f, 0f)
                gradientRadius = look.of(200).toFloat()
                colors = intArrayOf(ink(.88f), ink(.6f), ink(0f))
            }
        }, LayoutParams(look.of(200), look.of(200), Gravity.TOP or Gravity.END))
        aim(atOnce = true)
        step(1f)
    }

    private fun ink(alpha: Float) = ((alpha * 255).roundToInt() shl 24) or (SearchLook.INK and 0xFFFFFF)
    private fun shade(from: GradientDrawable.Orientation, vararg colours: Int) = View(look.screen).apply { background = GradientDrawable(from, colours) }

    override fun focus() = panels[active].requestFocus()

    /** Every arrow stays on this page, also where there's nothing further: Back leaves it. */
    override fun step(code: Int): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> go(active - 1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> go(active + 1)
            KeyEvent.KEYCODE_DPAD_UP -> (panels[active] as? Year)?.move(-1)
            else -> (panels[active] as? Year)?.move(1)
        }
        return true
    }

    private fun go(to: Int) {
        if (to !in panels.indices) return
        active = to
        panels[to].visibility = VISIBLE
        panels[to].requestFocus()
        aim()
        run()
    }

    private fun aim(atOnce: Boolean = false) {
        val all = panels.size.dec() * slim + wide
        val shift = (active * slim - look.of(48)).coerceIn(0, (all - look.width).coerceAtLeast(0))
        panels.forEachIndexed { n, panel ->
            val x = n * slim + (if (n > active) wide - slim else 0) - shift
            panel.left.aim(x.toFloat(), atOnce)
            panel.opened.aim(if (n == active) 1f else 0f, atOnce)
            // A year that the screen's edge cuts has no number.
            panel.named.aim(if (n == active || x >= 0 && x + slim <= look.width + 2 * line) 1f else 0f, atOnce)
            panel.visibility = if (n == active || panel.left.within(-wide.toFloat(), look.width.toFloat())) VISIBLE else INVISIBLE
            val away = x.toFloat()
            if (away > -3 * slim && away < look.width + 2 * slim) panel.load() else if (away < -7 * slim || away > look.width + 6 * slim) panel.unload()
            panel.aim(n == active, atOnce)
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

    private fun step(t: Float) = panels.forEach { it.step(t) }

    /** One picture from top to bottom. It's always as wide as when open, and shows the part of that which it has. */
    private abstract inner class Panel : FrameLayout(look.screen) {
        val left = Slide(); val opened = Slide(); val named = Slide()
        protected var edge = slim - line // the width that shows

        init {
            isFocusable = true
            setBackgroundColor(SearchLook.EMPTY_CARD)
            look.round(this, 0) { edge }
        }

        abstract fun load()
        open fun unload() {}
        open fun aim(on: Boolean, atOnce: Boolean) {}

        open fun step(t: Float) {
            left.step(t); opened.step(t); named.step(t)
            translationX = left.now
            val width = (slim + (wide - slim) * opened.now).roundToInt() - line
            if (width != edge) { edge = width; invalidateOutline() }
        }
    }

    private inner class Portrait(private val person: CastMember, count: String) : Panel() {
        private val photoWide = tall * 2 / 3
        private val photo = FrameLayout(look.screen)
        private val soft = ImageView(look.screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private val sharp = ImageView(look.screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private val melt = View(look.screen) // the photo's left side goes over into the panel's colour
        private val words = LinearLayout(look.screen).apply { orientation = LinearLayout.VERTICAL }
        private val dark = shade(GradientDrawable.Orientation.BOTTOM_TOP, ink(.82f), ink(.4f), ink(0f))
        private var loaded = false

        init {
            contentDescription = "${person.name}, $count"
            photo.addView(look.words(person.initials, 150, 0x40FBF7F0).apply { gravity = Gravity.CENTER }, LayoutParams(-1, -1))
            photo.addView(soft, LayoutParams(-1, -1))
            photo.addView(sharp, LayoutParams(-1, -1))
            photo.addView(melt, LayoutParams(photoWide * 3 / 10, -1))
            addView(photo, LayoutParams(photoWide, -1))
            addView(dark, LayoutParams(-1, tall / 2, Gravity.BOTTOM))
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
            colour(SearchLook.EMPTY_CARD)
            setOnClickListener { go(1) }
        }

        private fun colour(value: Int) {
            setBackgroundColor(value)
            melt.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(value, value and 0xFFFFFF))
        }

        override fun load() {
            if (loaded) return
            loaded = true
            val url = person.photo?.takeIf { it.isNotBlank() } ?: return
            // The small one is here already, from the cast; the large one takes its place.
            Images.load(url, soft, look.of(93), urgent = true) {
                val bitmap = (soft.drawable as? BitmapDrawable)?.bitmap ?: return@load
                look.screen.background({ samplePixels(bitmap, 24, 36)?.let { sceneColor(it, most = .6f, lightness = .24f, browns = .3f) } }) { r -> r.getOrNull()?.let(::colour) }
            }
            Images.load(largerPortrait(url), sharp, photoWide, urgent = true)
        }

        override fun step(t: Float) {
            super.step(t)
            val open = opened.now
            photo.translationX = (slim - photoWide) / 2f + (wide - line - photoWide - (slim - photoWide) / 2f) * open
            melt.alpha = open; dark.alpha = open; words.alpha = open
        }
    }

    private inner class Year(private val year: Int, credits: List<Credit>) : Panel() {
        private val films = credits.map(::Film)
        private val stacked = minOf(films.size, 4) // how many a closed year shows, under each other
        private var at = 0
        private val foot = shade(GradientDrawable.Orientation.BOTTOM_TOP, ink(.94f), ink(.78f), ink(0f))
        private val dark = shade(GradientDrawable.Orientation.BOTTOM_TOP, ink(.94f), ink(.8f), ink(.42f), ink(0f))
        private val top = shade(GradientDrawable.Orientation.TOP_BOTTOM, ink(.82f), ink(0f))
        private val number = look.oneLine("$year", BIG).apply { letterSpacing = -.05f; pivotX = 0f; pivotY = 0f }
        private val ring = View(look.screen).apply {
            background = GradientDrawable().apply { setStroke(look.of(2), SearchLook.LIGHT); cornerRadius = look.of(10).toFloat() }
        }
        private val ringAt = Slide()

        init {
            films.forEach { addView(it.small, LayoutParams(across, tall)); addView(it.sharp, LayoutParams(across, tall)) }
            addView(foot, LayoutParams(-1, look.of(165), Gravity.BOTTOM))
            addView(dark, LayoutParams(-1, look.of(330), Gravity.BOTTOM))
            addView(top, LayoutParams(-1, look.of(172)))
            addView(number, LayoutParams(-2, -2))
            if (films.size > 1) {
                films.forEach { addView(it.poster, LayoutParams(look.of(POSTER), look.of(POSTER * 1.5f)).apply { leftMargin = wide - line - look.of(22 + POSTER) }) }
                addView(ring, LayoutParams(look.of(POSTER + 6), look.of(POSTER * 1.5f + 6)).apply { leftMargin = wide - line - look.of(25 + POSTER) })
            }
            setOnClickListener { onOpen(films[at].credit.meta) }
        }

        fun move(by: Int) {
            if (at + by !in films.indices) return
            at += by
            aim(true, atOnce = false)
            run()
        }

        override fun load() = films.take(stacked).forEach { it.load() }
        override fun unload() = films.forEach { it.unload() }

        override fun aim(on: Boolean, atOnce: Boolean) {
            val pitch = look.of(POSTER * 1.5f + 10)
            val shown = minOf(films.size, 4)
            val first = firstShown(at, films.size, shown)
            val from = (tall - shown * pitch + look.of(10)) / 2
            films.forEachIndexed { m, film ->
                film.y.aim((if (on) (m - at) * tall else if (m < stacked) m * tall / stacked else tall).toFloat(), atOnce)
                film.high.aim((if (on) tall else tall / stacked - if (m < stacked - 1) line else 0).toFloat(), atOnce)
                film.posterAt.aim((from + (m - first) * pitch).toFloat(), atOnce)
                film.see.aim(if (m !in first until first + shown) 0f else if (m == at) 1f else .6f, atOnce)
            }
            ringAt.aim((from + (at - first) * pitch - look.of(3)).toFloat(), atOnce)
            if (!on) return
            val film = films[at]
            contentDescription = listOfNotNull("$year", film.credit.meta.name, film.role).joinToString(", ")
            film.open()
            films.forEach { it.loadPoster() }
            for (near in listOf(at - 1, at + 1)) films.getOrNull(near)?.load()
        }

        override fun step(t: Float) {
            super.step(t)
            val open = opened.now
            films.forEach { it.step(t) }
            foot.alpha = 1 - open; dark.alpha = open; top.alpha = open
            ringAt.step(t)
            ring.translationY = ringAt.now; ring.alpha = open
            val size = SMALL / BIG + (1 - SMALL / BIG) * open
            number.scaleX = size; number.scaleY = size
            number.translationX = look.of(11 + 9 * open).toFloat()
            number.translationY = look.of(476 - 450 * open - .105f * BIG * size).toFloat()
            number.alpha = named.now
        }

        private inner class Film(val credit: Credit) {
            val y = Slide(); val high = Slide(); val posterAt = Slide(); val see = Slide()
            val role = credit.role?.let { look.screen.getString(R.string.person_role, it) }
            val small = picture()
            val sharp = picture()
            val poster = ImageView(look.screen).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(SearchLook.EMPTY_CARD)
                look.round(this, 8)
            }
            private var words: Words? = null
            private var loaded = false

            private fun picture() = ImageView(look.screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP; pivotX = 0f; pivotY = 0f }

            fun load() {
                if (loaded) return
                loaded = true
                small.setBackgroundColor(hsl(ownHue(year, credits().indexOf(credit)), .42f, .2f)) // shows where there's no picture
                val url = credit.meta.widePicture()
                // Beside others in its year it's shown small until that year opens.
                if (films.size > 1) Images.load(url?.replace("/t/p/w1280/", "/t/p/w780/"), small, across * 2 / 5, orElse = credit.meta.poster)
                else Images.load(url, small, across, orElse = credit.meta.poster)
            }

            private fun credits() = films.map { it.credit }

            fun loadPoster() { if (poster.tag == null) Images.load(credit.meta.poster, poster, look.of(POSTER), orElse = credit.meta.background) }

            fun open() {
                load()
                if (films.size > 1 && sharp.tag == null) Images.load(credit.meta.widePicture(), sharp, across)
                (words ?: Words(credit, role).also { words = it; it.alpha = 0f; addView(it, LayoutParams(look.of(460), -2, Gravity.BOTTOM).apply { leftMargin = look.of(24); bottomMargin = look.of(30) }) }).fill()
            }

            fun unload() {
                if (!loaded) return
                loaded = false
                for (view in listOf(small, sharp, poster)) { view.tag = null; view.setImageDrawable(null) } // one still on its way is for nobody
                words?.let(::removeView)
                words = null
            }

            fun step(t: Float) {
                y.step(t); high.step(t); posterAt.step(t); see.step(t)
                val size = high.now / tall
                val gone = y.now >= tall || y.now + high.now <= 0f
                for (view in listOf(small, sharp)) {
                    view.scaleX = size; view.scaleY = size
                    view.translationX = (edge - across * size) / 2
                    view.translationY = y.now
                    view.visibility = if (gone) INVISIBLE else VISIBLE
                }
                poster.translationY = posterAt.now
                poster.alpha = see.now * opened.now
                words?.let { it.translationY = y.now; it.alpha = opened.now; it.visibility = if (gone || opened.now == 0f) INVISIBLE else VISIBLE }
            }
        }
    }

    /** The logo, role, story and facts of a title in the open year. */
    private inner class Words(private val credit: Credit, role: String?) : LinearLayout(look.screen) {
        private val meta = credit.meta
        private val logo = LogoView(look.screen)
        private val name = look.words(meta.name, 38).apply { letterSpacing = -.03f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.BOTTOM }
        private val about = look.words(meta.description.orEmpty(), 15, 0xE0FBF7F0.toInt(), bold = false).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(look.of(21) - paint.getFontMetricsInt(null).toFloat(), 1f)
        }
        private val facts = look.oneLine(look.screen.factsOf(meta), 14)
        private var filled = false
        private val ask = Runnable {
            look.screen.fullMeta(meta) { full ->
                filled = true
                facts.text = look.screen.factsOf(full)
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

        /** The rest of the facts, once the remote stays here a moment. */
        fun fill() {
            removeCallbacks(ask)
            if (!filled) postDelayed(ask, 150)
        }
    }

    private companion object {
        const val BIG = 88f // units: the open year's number, and that of a closed one
        const val SMALL = 34f
        const val POSTER = 66
    }
}
