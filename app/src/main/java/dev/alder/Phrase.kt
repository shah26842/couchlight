package dev.alder

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextPaint
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * A word of a page's sentence that the viewer can change. Each of its [choices] may have quiet words around it, set apart by
 * bars: "from |the 2010s". The one [at] is chosen; the [open] one leaves everything in, and -1 says that none does.
 */
internal class Word(val id: String, val choices: List<String>, val at: Int, val open: Int = -1)

/** A part of the sentence: a [word] itself, or what stands before it (0) or after it (2). */
internal class Part(val word: Word, val slot: Int, val text: String) {
    val id = "${word.id}.$slot"
    val own = slot == 1

    /** It limits nothing, so the small sentence does without it. */
    val loose = word.at == word.open

    /** A comma stays with the word before it. */
    val tight = !own && text.first() in ",،"
}

/** What stands before a word, the word, and what stands after it. */
internal fun partsOf(choice: String): List<String> = choice.split('|').map { it.trim() }.let { if (it.size == 1) listOf("", it[0], "") else (it + "").take(3) }

internal fun partsOf(words: List<Word>): List<Part> {
    val parts = words.flatMap { word -> partsOf(word.choices[word.at]).mapIndexedNotNull { slot, text -> text.takeIf { it.isNotEmpty() }?.let { Part(word, slot, it) } } }
    return parts.mapIndexed { i, part -> if (i == 0) Part(part.word, part.slot, part.text.capital()) else part }
}

internal fun String.capital() = replaceFirstChar { it.titlecase() }

/** Where a part begins, in which line, and how wide it is. */
internal class Spot(val x: Float, val line: Int, val wide: Float)

/** The sentence as it is set: the [size] of its letters, how many [lines] it takes, and where each part is. */
internal class Setting(val size: Float, val lines: Int, val spots: Map<String, Spot>)

/**
 * Sets [parts] in lines of [room], in the largest of [sizes] that needs three lines at most. [wide] says how wide a part is
 * at size 1. The word in [use] has some air around it. A sentence that is read from right to left runs [back].
 */
internal fun setWords(parts: List<Part>, wide: (Part) -> Float, sizes: List<Float>, room: Float, use: String? = null, back: Boolean = false): Setting {
    val groups = ArrayList<MutableList<Part>>() // what stays together in a line
    for (part in parts) {
        val before = groups.lastOrNull()?.last()
        if (before != null && (part.tight || before.word === part.word && !before.tight)) groups.last() += part else groups += mutableListOf(part)
    }
    for (size in sizes) {
        val gap = GAP * size; val air = AIR * size
        fun Part.used() = own && word.id == use
        val spots = LinkedHashMap<String, Spot>()
        var x = 0f; var line = 0
        for (group in groups) {
            val needs = group.sumOf { (wide(it) * size + (if (it.used()) 2 * air else 0f) + if (it.tight) 0f else gap).toDouble() }.toFloat()
            if (x > 0 && x + needs > room) { x = 0f; line++ }
            for (part in group) {
                if (x > 0 && !part.tight) x += gap
                if (x > 0 && part.used()) x += air
                spots[part.id] = Spot(x, line, wide(part) * size)
                x += wide(part) * size + if (part.used()) air else 0f
            }
        }
        if (line > 2 && size != sizes.last()) continue
        if (!back) return Setting(size, line + 1, spots)
        val ends = spots.values.groupBy { it.line }.mapValues { (_, all) -> all.maxOf { it.x + it.wide } }
        return Setting(size, line + 1, spots.mapValues { (_, s) -> Spot(ends.getValue(s.line) - s.x - s.wide, s.line, s.wide) })
    }
    return Setting(sizes.last(), 0, emptyMap())
}

private const val GAP = .26f // between two words, of the size of the letters
private const val AIR = .2f // beside the word in use

/** How much of a word that goes to another line can be seen at [t]: it's gone from [out] of the way until [back]. */
internal fun dip(t: Float, out: Float, back: Float) = if (t < out) 1 - t / out else if (t > back) (t - back) / (1 - back) else 0f

/** How much of a choice shows that is [far] from the chosen one. */
internal fun rollFade(far: Float): Float = floatArrayOf(1f, .55f, .28f, 0f).let { f -> if (far >= 3) 0f else far.toInt().let { f[it] + (f[it + 1] - f[it]) * (far - it) } }

/**
 * A sentence that says what a page shows, and is its filter. While the viewer is with the titles it's one small line beside
 * the clock, with only the words that limit something. The remote makes it large, with all of its words. Left and Right go
 * from word to word; OK opens one, and Up and Down then turn it through its choices, which stand above and below it.
 */
@SuppressLint("ViewConstructor")
internal class Phrase(
    private val look: SearchLook, private val sizes: List<Float>, private val small: Float, private val large: Float, private val turning: Float, private val clock: Int,
) : FrameLayout(look.screen) {
    enum class Form { SMALL, LARGE, ROLL }

    var form = Form.SMALL
        private set
    private var use = "" // the word that the remote is on
    private var words = emptyList<Word>()
    private var set: Setting? = null // in the large form
    private val bits = LinkedHashMap<String, Bit>()
    private var roll: Roll? = null
    private var glide: ValueAnimator? = null
    private val unit = look.of(960) / 960f
    private val tall = ceil(sizes[0] * 1.7f * unit).toInt() // of a line's view: also for dots far below their letters
    private val back = android.text.TextUtils.getLayoutDirectionFromLocale(java.util.Locale.getDefault()) == View.LAYOUT_DIRECTION_RTL
    private val left = look.left.toFloat()
    private val pen = TextPaint(line(1f).paint).apply { textSize = 100f }
    private val pill = Pill()
    private var accent = SearchLook.LIGHT
    private var recolour: ValueAnimator? = null

    init { clipChildren = false; setWillNotDraw(false) }

    override fun hasOverlappingRendering() = false

    private fun line(size: Float) = look.oneLine("", size).apply {
        letterSpacing = -.034f; ellipsize = null; gravity = Gravity.CENTER_VERTICAL; pivotX = 0f; pivotY = tall / 2f
        if (back && android.os.Build.VERSION.SDK_INT >= 24) forceHasOverlappingRendering(true) // letters that are joined lie over each other
    }
    private fun wide(text: String) = pen.measureText(text) / 100f // units, at size 1

    /** The word that the remote is on. */
    val word get() = words.firstOrNull { it.id == use } ?: words.firstOrNull()

    /** The sentence as it's read out; while a word is in use, that one. */
    val said: String get() {
        val all = partsOf(words)
        if (form == Form.SMALL) return all.filter { !it.loose }.joinToString(" ") { it.text }
        return all.firstOrNull { it.own && it.word === word }?.text.orEmpty()
    }

    /** What the sentence says now. */
    fun say(words: List<Word>, glide: Boolean = isShown) {
        this.words = words
        if (words.none { it.id == use }) use = words.firstOrNull()?.id.orEmpty()
        roll?.let { roll -> word?.let { roll.at.aim(it.at.toFloat()); roll.word = it; roll.rename() } }
        lay(glide, if (form == Form.ROLL) TURN_MS else SearchLook.TURN_MS)
    }

    /** Large, for the remote to go through its words, or small again. */
    fun grow(on: Boolean) { to(if (on) Form.LARGE else Form.SMALL) }

    /** Opens the word in use, or closes it. */
    fun turn(on: Boolean) {
        if (on == (form == Form.ROLL)) return
        val word = word ?: return
        if (on) roll = Roll(word).also { addView(it, LayoutParams(-1, -1)) }
        to(if (on) Form.ROLL else Form.LARGE)
        if (!on) roll?.let { roll = null; it.leave() }
    }

    private fun to(next: Form) {
        if (next == form) return
        if (next == Form.SMALL) roll?.let { roll = null; it.leave() }
        val shrinks = form != Form.SMALL && next == Form.SMALL
        val grows = form == Form.SMALL
        form = next
        lay(isShown, SearchLook.TURN_MS, grows, shrinks)
    }

    /** To the word before or after this one; false when there's none. */
    fun move(by: Int): Boolean {
        val at = words.indexOfFirst { it.id == use } + if (back) -by else by
        use = words.getOrNull(at)?.id ?: return false
        lay(isShown, SearchLook.GLIDE_MS)
        return true
    }

    /** To the word above this one, in the line before; false when it's in the first. */
    fun up(): Boolean {
        val spots = set?.spots ?: return false
        fun middle(s: Spot) = s.x + s.wide / 2
        val here = spots["$use.1"] ?: return false
        use = words.filter { spots["${it.id}.1"]?.line == here.line - 1 }.minByOrNull { abs(middle(spots.getValue("${it.id}.1")) - middle(here)) }?.id ?: return false
        lay(isShown, SearchLook.GLIDE_MS)
        return true
    }

    /** The choice that is [by] further on, or null at the end. */
    fun next(by: Int): Int? = word?.let { (it.at + by).takeIf(it.choices.indices::contains) }

    /** The page's colour is another one now: the word in use has a light shade of it, and stands on a dark one. */
    fun tint(colour: Int) {
        val from = accent; val to = lighter(colour, .76f)
        val pillFrom = pill.paint.color; val pillTo = lighter(colour, .24f)
        recolour?.cancel()
        recolour = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (isShown && form != Form.SMALL) 400 else 0
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                accent = mix(from, to, t)
                pill.paint.color = mix(pillFrom, pillTo, t)
                bits.values.forEach { it.paint() }
                roll?.step()
                invalidate()
            }
            start()
        }
    }

    fun clear() {
        glide?.cancel()
        recolour?.cancel()
        removeAllViews()
        bits.clear()
        roll = null
        words = emptyList()
        use = ""
        form = Form.SMALL
        pill.seen.aim(0f, true)
    }

    /** Brings every part to where it belongs in this form. */
    private fun lay(moves: Boolean, ms: Long, grows: Boolean = false, shrinks: Boolean = false) {
        val parts = partsOf(words)
        val measure = { part: Part -> wide(part.text) }
        val room = minOf(ROOM.toFloat(), (look.width - left - look.screen.dp(Screen.PAD)) / unit)
        val big = setWords(parts, measure, sizes, room, use.takeIf { form == Form.LARGE }, back).also { set = it }
        val one = parts.filter { !it.loose }
        val whole = setWords(one, measure, listOf(1f), Float.MAX_VALUE).spots.values.maxOfOrNull { it.x + it.wide } ?: 1f
        val slim = setWords(one, measure, listOf(minOf(SMALL, ((clock - left) / unit - 24) / whole)), Float.MAX_VALUE, back = back)
        val high = big.size * LINE * unit
        val mine = big.spots["$use.1"]
        val turns = form == Form.ROLL
        val was = bits["$use.1"]?.x?.now
        for (part in parts) {
            val fresh = part.id !in bits
            val bit = bits.getOrPut(part.id) { Bit().also { addView(it.view, LayoutParams(-2, tall)) } }
            bit.say(part.text)
            val spot = big.spots.getValue(part.id)
            val little = slim.spots[part.id]
            val y = if (turns) turning + (spot.line - (mine?.line ?: 0)) * look.of(20) else large + (spot.line - (big.lines - 1) / 2f) * high
            val chosen = part.own && part.word.id == use
            val alone = turns && part.tight && big.spots["${part.word.id}.1"]?.line != spot.line // a comma whose word has gone with its line
            val level = if (alone) 0f else if (part.loose) .62f else if (part.own) 1f else .42f
            bit.late = false; bit.dips = false
            when {
                form == Form.SMALL && little != null -> {
                    bit.aim(left + little.x * unit, small, slim.size, if (part.own) .84f else .5f, atOnce = fresh || !moves)
                    bit.dips = shrinks && spot.line > 0
                }
                form == Form.SMALL -> bit.seen.aim(0f, !moves)
                // One that wasn't there comes up in its place.
                fresh || bit.seen.now == 0f && !(chosen && roll != null) -> {
                    bit.aim(left + spot.x * unit, y, big.size, 0f, atOnce = true)
                    bit.seen.aim(if (turns && spot.line != mine?.line) 0f else if (turns && chosen) 0f else level, !moves)
                    bit.late = grows
                }
                else -> {
                    bit.aim(left + spot.x * unit, y, big.size, if (turns && (chosen || spot.line != mine?.line)) 0f else level, atOnce = !moves)
                    // A word that comes to stand on the other side of the open one isn't seen on its way past it.
                    bit.dips = grows && spot.line > 0 || turns && !chosen && was != null && mine != null && (bit.x.now < was) != (spot.x < mine.x)
                }
            }
            // The open word stands in the roll, in just the same place: the two change over at once.
            if (chosen && form != Form.SMALL && (turns || roll != null)) bit.seen.aim(if (turns) 0f else 1f, true)
            bit.hot.aim(if (chosen && form != Form.SMALL) 1f else 0f, !moves || fresh)
        }
        val here = parts.mapTo(HashSet()) { it.id }
        for ((id, bit) in bits) if (id !in here) { bit.seen.aim(0f, !moves); bit.late = false; bit.dips = false }
        aimPill(mine, slim.spots["$use.1"], slim.size, if (turns) turning else large + ((mine?.line ?: 0) - (big.lines - 1) / 2f) * high, high, moves)
        roll?.high = high
        glide?.cancel()
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (moves) ms else 0
            interpolator = LinearInterpolator()
            addUpdateListener { a ->
                step(a.animatedValue as Float)
                if (a.animatedFraction >= 1f) bits.entries.removeAll { (id, bit) -> (id !in here).also { if (it) removeView(bit.view) } }
            }
            // While they grow, the words are pictures of themselves: a TV would have to draw every letter anew in every size.
            if (moves && (grows || shrinks)) {
                bits.values.forEach { it.view.setLayerType(LAYER_TYPE_HARDWARE, null) }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) = bits.values.forEach { it.view.setLayerType(LAYER_TYPE_NONE, null) }
                })
            }
            start()
        }
    }

    private fun aimPill(mine: Spot?, little: Spot?, slim: Float, y: Float, high: Float, moves: Boolean) {
        if (mine == null) return
        val on = form == Form.LARGE
        val atOnce = !moves || pill.seen.now == 0f
        if (form == Form.SMALL && little != null) pill.aim(left + little.x * unit - look.of(4), small, little.wide * unit + look.of(8), slim * LINE * unit, atOnce)
        else pill.aim(left + mine.x * unit - look.of(11), y, mine.wide * unit + look.of(22), high, atOnce)
        pill.seen.aim(if (on) 1f else 0f, !moves)
    }

    private fun step(f: Float) {
        val t = SearchLook.GLIDE.getInterpolation(f)
        bits.values.forEach { it.step(t, f) }
        pill.step(t, f)
        roll?.run { at.step(t); step() }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) = pill.draw(canvas)

    /** A part of the sentence on the screen. */
    private inner class Bit {
        val view: TextView = line(sizes[0]).apply { alpha = 0f }
        val x = Slide(); val y = Slide(); val size = Slide(); val seen = Slide(); val hot = Slide()
        var late = false // comes once the others have found their places
        var dips = false // goes to another line, and isn't seen on the way

        fun say(text: String) { if (!view.text.contentEquals(text)) view.text = text }

        fun aim(toX: Float, toY: Float, toSize: Float, level: Float, atOnce: Boolean) {
            x.aim(toX, atOnce); y.aim(toY, atOnce); size.aim(toSize, atOnce)
            if (!atOnce) seen.now = view.alpha
            seen.aim(level, atOnce)
        }

        fun paint() { view.setTextColor(mix(SearchLook.LIGHT, accent, hot.now)) }

        fun step(t: Float, f: Float) {
            x.step(t); y.step(t); size.step(t)
            seen.step(if (late) ((f - .35f) / .65f).coerceIn(0f, 1f) else (f * 3).coerceAtMost(1f))
            view.translationX = x.now
            view.translationY = y.now - view.pivotY
            view.scaleX = size.now / sizes[0]; view.scaleY = view.scaleX
            view.alpha = seen.now * if (dips) dip(f, .12f, .52f) else 1f
            if (hot.now != hot.aimed || f == 0f || f == 1f) { hot.step(t); paint() }
        }
    }

    /** The dark ground of the word in use. */
    private inner class Pill {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SearchLook.EMPTY_CARD }
        private val x = Slide(); private val y = Slide(); private val w = Slide(); private val h = Slide()
        val seen = Slide()

        fun aim(toX: Float, middle: Float, wide: Float, high: Float, atOnce: Boolean) { x.aim(toX, atOnce); y.aim(middle, atOnce); w.aim(wide, atOnce); h.aim(high, atOnce) }

        fun step(t: Float, f: Float) {
            x.step(t); y.step(t); w.step(t); h.step(t)
            seen.step(if (seen.aimed > 0) ((f - .4f) / .6f).coerceIn(0f, 1f) else (f * 4).coerceAtMost(1f))
        }

        fun draw(canvas: Canvas) {
            if (seen.now <= 0f) return
            paint.alpha = (seen.now * 255).roundToInt()
            val round = 13 * unit * h.now / (sizes[0] * LINE * unit)
            canvas.drawRoundRect(x.now, y.now - h.now / 2, x.now + w.now, y.now + h.now / 2, round, round, paint)
        }
    }

    /** The choices of the open word, one above the other. The chosen one is where the word was. */
    private inner class Roll(var word: Word) : FrameLayout(look.screen) {
        val at = Slide().apply { aim(word.at.toFloat(), true) }
        var high = 0f
        private val rows = HashMap<Int, TextView>()
        private var spread = 0f // how much of the others is there yet
        private val first get() = word.id == words.firstOrNull()?.id && partsOf(word.choices[word.at])[0].isEmpty()
        private val comes = ValueAnimator.ofFloat(0f, 1f).apply { duration = 280; startDelay = 90; addUpdateListener { spread = it.animatedValue as Float; this@Roll.step() }; start() }

        override fun hasOverlappingRendering() = false

        private fun name(i: Int) = partsOf(word.choices[i])[1].let { if (first) it.capital() else it }

        /** The word may have come to the start of the sentence, or gone from there. */
        fun rename() = rows.forEach { (i, view) -> name(i).let { if (!view.text.contentEquals(it)) view.text = it } }

        fun step() {
            val place = bits["${word.id}.1"] ?: return
            val from = floor(at.now - 2.99f).toInt().coerceAtLeast(0); val until = ceil(at.now + 2.99f).toInt().coerceAtMost(word.choices.lastIndex)
            rows.entries.removeAll { (i, view) -> (i !in from..until).also { if (it) removeView(view) } }
            for (i in from..until) {
                val view = rows.getOrPut(i) {
                    line(sizes[0]).apply {
                        text = name(i)
                        this@Roll.addView(this, LayoutParams(-2, tall))
                    }
                }
                val far = abs(i - at.now)
                val near = far.coerceAtMost(1f)
                view.translationX = place.x.now
                view.translationY = place.y.now + (i - at.now) * high * .94f - view.pivotY
                view.scaleX = place.size.now / sizes[0] * (1 - .14f * near); view.scaleY = view.scaleX
                val hidden = view.translationY + view.pivotY - high * .4f < small + look.of(10) && place.x.now + wide(view.text.toString()) * place.size.now * unit > clock
                view.alpha = if (hidden) 0f else rollFade(far) * (1 - (1 - spread) * near)
                view.setTextColor(mix(accent, SearchLook.LIGHT, near))
            }
        }

        /** The word itself is there again: only the others have to go. */
        fun leave() {
            comes.cancel()
            rows.minByOrNull { (i, _) -> abs(i - at.aimed) }?.value?.visibility = INVISIBLE
            animate().alpha(0f).setDuration(120).withEndAction { this@Phrase.removeView(this) }.start()
        }
    }

    private companion object { // units, or of the size of the letters
        const val LINE = 1.24f
        const val SMALL = 18f
        const val ROOM = 850
        const val TURN_MS = 260L
    }
}
