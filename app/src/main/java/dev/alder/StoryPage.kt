package dev.alder

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.math.roundToInt

/** The people of a title in the order of its page: the leads, then who directed it, still on the first screen, then the others. */
internal fun peopleInOrder(all: List<CastMember>): List<CastMember> {
    val (directors, actors) = all.partition { it.isDirector }
    return (actors.take(LEADS) + directors.take(2) + actors.drop(LEADS)).take(40)
}

private const val LEADS = 5

/** What a title has won, out of Cinemeta's line: "Won 6 Oscars. 177 wins & 299 nominations total". */
internal data class Awards(val oscars: Int, val wins: Int, val nominations: Int)

internal fun awardsIn(line: String?): Awards {
    fun number(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).find(line.orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: 0
    return Awards(number("""Won (\d+) Oscars?"""), number("""(\d+) wins?\b"""), number("""(\d+) nominations?\b"""))
}

/** What the story page says about a title. */
internal class Story(
    val text: String?, val certificate: String?, val facts: List<String>, val genres: List<String>, val by: String?,
    val ratings: List<Pair<String, String>>, val awards: String?, val people: List<CastMember>,
)

/**
 * The story and the cast, above a title's page: the story in large words with the rating beside it, and the faces below.
 * The face with the remote widens and says who it is; OK opens what they've been in.
 */
@SuppressLint("ViewConstructor")
internal class StoryPage(look: SearchLook, name: String, logo: String?, onUp: () -> Unit, private val onOpen: (CastMember) -> Unit) : Stage(look) {
    private val inset = look.of(48)
    private val art = ImageView(look.screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
    private val words = look.words("", 20).apply { ellipsize = TextUtils.TruncateAt.END; letterSpacing = -.012f }
    private val title = look.oneLine(name, NAME).apply { gravity = Gravity.CENTER_VERTICAL; letterSpacing = -.02f }
    private val above = PageHint(look, up = true, onUp)
    private val facts = FactLine(look)
    private val score = LinearLayout(look.screen).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL or Gravity.RIGHT }
    private var faces = emptyList<Face>()
    private var people = emptyList<Triple<String, String?, String?>>()
    private var at = 0
    private var glide: ValueAnimator? = null
    private var picture: String? = null

    override val glow get() = SceneArt.colorOf(art)

    init {
        clipChildren = false
        setBackgroundColor(SearchLook.INK)
        isFocusable = true // for a title without a cast
        noHighlight()
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        addView(art, LayoutParams(-1, -1))
        addView(above, above.place(FIRST_LINE))
        addView(title, LayoutParams(look.of(700), look.of(40)).apply { leftMargin = inset; topMargin = look.of(FIRST_LINE - 20) })
        // The name in plain words, in the colour of the logo, which is here already: the title's page shows it at this size.
        val its = ImageView(look.screen)
        Images.load(logo, its, look.of(SearchLook.LOGO_W), look = SearchLook.lightLogo) {
            val bitmap = (its.drawable as? BitmapDrawable)?.bitmap ?: return@load
            look.screen.background({ samplePixels(bitmap, 64, 32)?.let(::logoColor) }) { found -> found.getOrNull()?.let(title::setTextColor) }
        }
        addView(LinearLayout(look.screen).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(words, LinearLayout.LayoutParams(-1, -2))
            addView(facts, LinearLayout.LayoutParams(-2, look.of(20)).apply { topMargin = look.of(13) })
        }, LayoutParams(look.of(STORY), look.of(ROW - TOP)).apply { leftMargin = inset; topMargin = look.of(TOP) })
        addView(score, LayoutParams(look.of(190), look.of(ROW - TOP), Gravity.TOP or Gravity.RIGHT).apply { rightMargin = inset; topMargin = look.of(TOP) })
    }

    fun show(story: Story) {
        fit(story.text.orEmpty())
        facts.show(story.certificate, story.facts, story.genres, emptyList(), story.by, look.of(STORY))
        score.removeAllViews()
        fun line(value: String, size: Number, top: Number) = score.addView(look.oneLine(value, size), LinearLayout.LayoutParams(-2, -2).apply { topMargin = look.of(top) })
        story.ratings.forEachIndexed { i, (source, value) ->
            if (i == 0) {
                val imdb = source != LETTERBOXD
                line("", 66, 0)
                (score.getChildAt(0) as android.widget.TextView).run { letterSpacing = -.05f; text = if (imdb) withStars("$source $value", look.screen, .4f) else value }
                if (!imdb) line(look.screen.getString(R.string.rating_on, source), 14, 2)
            } else line("$value ${look.screen.getString(R.string.rating_on, source)}", 14, 4)
        }
        story.awards?.let { line(it, 13, 5) }
        faces(story.people)
    }

    /** The [name] of the page above, at the top in the middle; null when there's none. A long title then has smaller letters. */
    fun above(name: String?) {
        if (above.name == name) return
        above.say(name)
        above.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
        val room = if (name == null) look.of(700) else (look.width - above.measuredWidth) / 2 - inset - look.of(18)
        for (size in NAME downTo 16 step 3) {
            title.setTextSize(TypedValue.COMPLEX_UNIT_PX, look.of(size).toFloat())
            if (title.paint.measureText(title.text.toString()) <= room) break
        }
        if (title.layoutParams.width != room) { title.layoutParams.width = room; title.requestLayout() }
    }

    /** The whole story: a long one in smaller words. */
    private fun fit(story: String) {
        if (words.text.toString() == story && story.isNotEmpty()) return
        words.text = story
        words.visibility = if (story.isEmpty()) GONE else VISIBLE
        for ((size, line, lines) in SIZES) {
            words.setTextSize(TypedValue.COMPLEX_UNIT_PX, look.of(size).toFloat())
            words.setLineSpacing(look.of(line) - words.paint.getFontMetricsInt(null).toFloat(), 1f)
            words.maxLines = Int.MAX_VALUE
            words.measure(MeasureSpec.makeMeasureSpec(look.of(STORY), MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED)
            val fits = words.lineCount <= lines
            words.maxLines = lines
            if (fits) return
        }
    }

    /** The picture behind it, out of focus: the one that the title's page shows as this one opens. */
    fun light(url: String?) {
        if (url == null || url == picture) return
        picture = url
        art.animate().cancel()
        val there = Images.cached(url, SceneArt.SOFT_W, SceneArt.story)
        art.alpha = if (there) 1f else 0f
        Images.load(url, art, SceneArt.SOFT_W, urgent = true, look = SceneArt.story) {
            if (!there) art.animate().alpha(1f).setDuration(SearchLook.GLIDE_MS).start()
            above.tint(glow)
            onLight?.invoke()
        }
    }

    var onLight: (() -> Unit)? = null

    /** The remote rests on someone, whose page may be next. */
    var onRest: ((CastMember) -> Unit)? = null
    private val rest = Runnable { if (hasFocus()) faces.getOrNull(at)?.let { onRest?.invoke(it.person) } }
    private fun rests() { removeCallbacks(rest); postDelayed(rest, 500) }

    private fun faces(all: List<CastMember>) {
        val next = all.map { Triple(it.name, it.character, it.photo) }
        if (next == people) return
        val had = hasFocus()
        val name = people.getOrNull(at)?.first
        people = next
        if (had) requestFocus() // while the faces change
        faces.forEach(::removeView)
        faces = all.mapIndexed { i, person -> Face(i, person).also { addView(it, LayoutParams(look.of(WIDE), look.of(HIGH)).apply { topMargin = look.of(ROW) }) } }
        at = next.indexOfFirst { it.first == name }.coerceAtLeast(0).takeIf { had } ?: 0
        aim(); step(1f)
        if (had) focus()
    }

    override fun focus() = (faces.getOrNull(at)?.requestFocus() ?: requestFocus()).also { rests() }

    override fun step(code: Int): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> go(at - 1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> go(at + 1)
            else -> return false
        }
        return true
    }

    private fun go(to: Int) {
        if (to !in faces.indices) return
        at = to
        faces[to].requestFocus()
        rests()
        aim()
        glide?.cancel()
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SearchLook.GLIDE_MS
            interpolator = SearchLook.GLIDE
            addUpdateListener { step(it.animatedValue as Float) }
            start()
        }
    }

    /** The row stays where it is until the remote gets past what fits: one wide face and five others. */
    private fun aim() {
        val each = look.of(SLIM + GAP)
        val shift = (at - 5).coerceAtLeast(0) * each
        faces.forEachIndexed { i, face ->
            face.left.aim((inset + i * each + (if (i > at) look.of(WIDE - SLIM) else 0) - shift).toFloat())
            face.opened.aim(if (i == at) 1f else 0f)
            if (i in at - 8..at + 9) face.load() else if (i !in at - 14..at + 15) face.unload()
            face.visibility = if (face.left.within(-look.of(WIDE).toFloat(), look.width.toFloat())) VISIBLE else INVISIBLE
        }
    }

    private fun step(t: Float) = faces.forEach { it.step(t) }

    private inner class Face(index: Int, val person: CastMember) : FrameLayout(look.screen) {
        val left = Slide(); val opened = Slide()
        private val wide = look.of(WIDE); private val slim = look.of(SLIM); private val tall = look.of(HIGH); private val said = look.of(SAID)
        private val photo = ImageView(look.screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private val initials = look.words(person.initials, 60, 0x66FBF7F0).apply { gravity = Gravity.CENTER }
        private val melt = View(look.screen)
        private val short = LinearLayout(look.screen).apply { orientation = LinearLayout.VERTICAL }
        private val full = LinearLayout(look.screen).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(SearchLook.LIGHT) }
        private var edge = slim
        private var loaded = false

        init {
            isFocusable = true
            val role = if (person.isDirector) look.screen.getString(R.string.cast_director) else person.character?.takeIf { it.isNotBlank() }
            contentDescription = listOfNotNull(person.name, role).joinToString(", ")
            look.round(this, 14) { edge }
            addView(initials, LayoutParams(slim, tall - said))
            addView(photo, LayoutParams(wide, wide * 3 / 2))
            addView(melt, LayoutParams(-1, look.of(110), Gravity.BOTTOM))
            short.addView(look.words(person.name, 13.5).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; letterSpacing = -.015f }, LinearLayout.LayoutParams(-1, -2))
            role?.let { short.addView(look.words(it, 12, bold = false).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = look.of(2) }) }
            addView(short, LayoutParams(slim - look.of(17), -2, Gravity.BOTTOM).apply { leftMargin = look.of(10); bottomMargin = look.of(11) })
            full.setPadding(look.of(14), 0, look.of(10), 0)
            full.addView(look.oneLine(person.name, 17, SearchLook.INK).apply {
                letterSpacing = -.02f
                val over = paint.measureText(person.name) / (wide - full.paddingLeft - full.paddingRight)
                if (over > 1) setTextSize(TypedValue.COMPLEX_UNIT_PX, maxOf(textSize / over * .99f, look.of(13).toFloat())) // a long name whole
            })
            role?.let { full.addView(look.oneLine(if (person.isDirector) it else look.screen.getString(R.string.person_role, it), 13, SearchLook.INK, bold = false), LinearLayout.LayoutParams(-2, -2).apply { topMargin = look.of(2) }) }
            full.addView(look.oneLine(look.screen.getString(R.string.person_open), 12, SearchLook.INK), LinearLayout.LayoutParams(-2, -2).apply { topMargin = look.of(3) })
            addView(full, LayoutParams(wide, said, Gravity.BOTTOM))
            colour(hsl(ownHue(1, index + 1), .4f, .22f))
            setOnClickListener { onOpen(person) }
        }

        private fun colour(value: Int) {
            setBackgroundColor(value)
            melt.background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(value, value, value and 0xFFFFFF))
        }

        fun load() {
            if (loaded) return
            loaded = true
            val url = person.photo?.takeIf { it.isNotBlank() } ?: return
            Images.load(middlePortrait(url), photo, wide, orElse = url) {
                initials.visibility = INVISIBLE
                val bitmap = (photo.drawable as? BitmapDrawable)?.bitmap ?: return@load
                look.screen.background({ samplePixels(bitmap, 24, 36)?.let { sceneColor(it, most = .6f, lightness = .24f, browns = .3f) } }) { r -> r.getOrNull()?.let(::colour) }
            }
        }

        fun unload() {
            if (!loaded) return
            loaded = false
            photo.tag = null
            photo.setImageDrawable(null)
            initials.visibility = VISIBLE
        }

        fun step(t: Float) {
            left.step(t); opened.step(t)
            val open = opened.now
            translationX = left.now
            val width = (slim + (wide - slim) * open).roundToInt()
            if (width != edge) { edge = width; invalidateOutline() }
            photo.translationX = (width - wide) / 2f
            photo.translationY = -look.of(24 + 24 * open).toFloat() // a little lower in the picture while its foot is covered
            initials.translationX = (width - slim) / 2f
            short.alpha = (1 - 2 * open).coerceAtLeast(0f); melt.alpha = 1 - open
            full.translationY = said * (1 - open)
            full.visibility = if (open > 0f) VISIBLE else INVISIBLE
        }
    }

    private companion object { // units
        const val NAME = 25
        const val TOP = 68
        const val ROW = 248
        const val HIGH = 246
        const val STORY = 650
        const val WIDE = 214
        const val SLIM = 118
        const val GAP = 12
        const val SAID = 78
        val SIZES = listOf(Triple(20f, 27f, 5), Triple(17f, 23f, 6), Triple(15f, 20.5f, 7), Triple(13f, 17.5f, 8))
    }
}
