package dev.alder

import android.text.SpannableStringBuilder
import android.text.Spanned
import androidx.media3.common.MimeTypes
import androidx.media3.common.text.Cue

/**
 * Where subtitles go and how big they are, by the viewer's own percentages, which mean what they mean in Stremio:
 * at 100% text is 4% of the screen's height, and the position is the room left under it. The screen's, not the film's:
 * a wide film leaves black bars, and would get smaller subtitles than a series that fills the screen.
 *
 * Media3 only moves text that names no place of its own, and never resizes picture subtitles (Blu-ray's PGS). So each
 * line that sits at the bottom anyway, however its format says so, is put at the viewer's position here.
 */
internal object SubtitleLayout {
    const val SIZE = 60
    const val OFFSET = 3
    val SIZES = 20..200
    const val SIZE_STEP = 5
    val OFFSETS = 0..40

    private val PICTURES = setOf(MimeTypes.APPLICATION_PGS, MimeTypes.APPLICATION_VOBSUB, MimeTypes.APPLICATION_DVBSUBS)

    /** Whether a track is pictures of text. Media3 gives a track it has parsed its own type, and keeps the first one in [codecs]. */
    fun isPicture(mime: String?, codecs: String?) = mime in PICTURES || codecs in PICTURES

    fun textFraction(percent: Int) = 0.04f * percent / 100f

    /** Room under the subtitles as a part of the height. */
    fun room(offset: Int) = offset / 100f

    /** A place on the screen, in parts of its width and height. */
    class Box(val left: Float, val top: Float, val width: Float, val height: Float) {
        /** The same place when this one was given in parts of [frame]. */
        fun within(frame: Box) = Box(frame.left + left * frame.width, frame.top + top * frame.height, width * frame.width, height * frame.height)
    }

    val SCREEN = Box(0f, 0f, 1f, 1f)

    /** From one line of text to the next, in text sizes. */
    private const val LINE = 1.2f

    /** The height of a capital in the app's own text, as a part of the text size. */
    private const val CAPITAL = 0.71f

    /** Whole lines of capitals look larger than other text of the same size, so they're drawn a little smaller. */
    private const val ALL_CAPITALS = 0.9f

    /** [height]: of a capital, in pixels. [capitals]: whether the line has nothing but capitals. */
    class Letters(val height: Int, val capitals: Boolean)

    /**
     * The letters of the tallest line in a picture subtitle, or null for an empty one. A capital reaches from the line's top
     * to where the letters stand. Tails, as in "p" or a comma, don't count: many lines have none, and would seem smaller.
     */
    fun letters(pixels: IntArray, width: Int): Letters? {
        fun light(p: Int) = if (p ushr 24 < 128) -1 else ((p shr 16 and 255) * 3 + (p shr 8 and 255) * 6 + (p and 255)) / 10
        val bright = pixels.maxOfOrNull(::light)?.takeIf { it >= 0 } ?: return null
        // How many bright pixels each row has. The dark outline doesn't count, so two lines don't touch.
        val ink = IntArray(pixels.size / width) { y -> (0 until width).count { light(pixels[y * width + it]) > bright * 0.6f } }
        var best: Letters? = null
        var y = 0
        while (y < ink.size) {
            if (ink[y] < 2) { y++; continue }
            var end = y
            while (end < ink.size && ink[end] >= 2) end++
            val line = ink.copyOfRange(y, end)
            y = end
            val full = line.sorted()[line.size * 7 / 10] // a row through the middle of the letters
            val top = line.indexOfFirst { it >= full * 0.1f }
            val foot = line.indexOfLast { it >= full * 0.5f }
            val height = foot - top + 1
            if (height <= (best?.height ?: 0)) continue
            // Few letters of ordinary text reach the top. All capitals do.
            fun rows(from: Float, to: Float) = line.slice(top + (height * from).toInt()..(top + (height * to).toInt()).coerceAtMost(foot)).average()
            best = Letters(height, rows(0.08f, 0.18f) > 0.8f * rows(0.35f, 0.95f))
        }
        return best
    }

    /**
     * The text size of one track of picture subtitles, learned from its lines, so it can be shown at the viewer's size.
     * A line can lack capitals, and a sign can be huge: the middle one of the last lines decides.
     */
    class PictureText {
        private class Seen(val height: Float, val capitals: Boolean)
        private val seen = ArrayDeque<Seen>()

        /** The height of a capital as a part of the disc's own picture, or null before the first line. */
        val height: Float? get() {
            if (seen.isEmpty()) return null
            val middle = seen.map { it.height }.sorted()[seen.size / 2]
            return if (seen.count { it.capitals } * 2 > seen.size) middle / ALL_CAPITALS else middle
        }

        fun clear() = seen.clear()

        fun see(height: Float, capitals: Boolean = false) {
            if (height !in 0.015f..0.08f) return
            if (seen.size == 30) seen.removeFirst()
            seen.addLast(Seen(height, capitals))
        }

        fun see(cues: List<Cue>) = cues.forEach { cue ->
            val bitmap = cue.bitmap ?: return@forEach
            if (cue.bitmapHeight == Cue.DIMEN_UNSET || bitmap.width == 0 || bitmap.height == 0) return@forEach
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val letters = letters(pixels, bitmap.width) ?: return@forEach
            see(letters.height * cue.bitmapHeight / bitmap.height, letters.capitals)
        }
    }

    /** How much larger a picture has to be for its capitals of [height] (a part of the screen's) to match text at [percent]. */
    fun pictureScale(height: Float?, percent: Int) =
        if (height == null) percent / 100f else (textFraction(percent) * CAPITAL / height).coerceIn(0.2f, 3f)

    /** A picture subtitle at [wanted] times its own size, around the same middle. One in the lower half stands on [room]. */
    fun picture(box: Box, wanted: Float, room: Float): Box {
        val scale = minOf(wanted, 1f / box.width, 1f / box.height)
        val width = box.width * scale
        val height = box.height * scale
        val left = (box.left + (box.width - width) / 2).coerceIn(0f, 1f - width)
        val low = box.top + box.height / 2 > 0.5f
        val top = if (low) 1f - room - height else box.top
        return Box(left, top.coerceIn(0f, 1f - height), width, height)
    }

    /** Where the bottom of a text line belongs, or null when it has a place of its own (the top, beside a speaker, a sign). */
    fun textBottom(line: Float, type: Int, anchor: Int, percent: Int, room: Float): Float? = when {
        line == Cue.DIMEN_UNSET -> 1f - room
        // WebVTT counts lines up from the bottom: -1 is the last, -2 the one above it.
        type == Cue.LINE_TYPE_NUMBER && line < 0 -> 1f - room - (-line - 1) * textFraction(percent) * LINE
        // ASS (0.95, its bottom) and MP4 (0.85, its top) name their usual place as if it were chosen.
        type == Cue.LINE_TYPE_FRACTION && anchor == Cue.ANCHOR_TYPE_END && line == 0.95f -> 1f - room
        type == Cue.LINE_TYPE_FRACTION && anchor == Cue.ANCHOR_TYPE_START && line >= 0.8f -> 1f - room
        else -> null
    }

    /**
     * The lines on screen now, each in its place. While the player's controls and title cover the lower half, the lines
     * that stand at the bottom go to [top] instead, in the same order; signs and lines at the top stay where they are.
     * [frame] is where the film is on the screen, [letters] what [PictureText] learned.
     */
    fun place(shown: List<Cue>, percent: Int, room: Float, top: Float?, frame: Box = SCREEN, letters: Float? = null): List<Cue> {
        val cues = joined(shown, percent, room)
        val ordinary = cues.map { it.bitmap == null && textBottom(it.line, it.lineType, it.lineAnchor, percent, room) != null }
        val placed = stacked(cues.map { place(it, percent, room, frame, letters) }, ordinary, percent)
        if (top == null) return placed
        val low = placed.filterIndexed { i, cue ->
            if (cue.bitmap != null) cue.lineType == Cue.LINE_TYPE_FRACTION && cue.bitmapHeight != Cue.DIMEN_UNSET && cue.line + cue.bitmapHeight / 2 > 0.5f
            else ordinary[i]
        }
        // A picture is placed by its top already, text by its bottom.
        fun head(cue: Cue) = if (cue.bitmap != null) cue.line else cue.line - height(cue, percent)
        val highest = low.minOfOrNull(::head) ?: return placed
        return placed.map { cue ->
            if (low.none { it === cue }) cue
            else cue.buildUpon().setLine(top + head(cue) - highest, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_START).build()
        }
    }

    /** How high a text line is on the screen, by the line breaks it brings. */
    private fun height(cue: Cue, percent: Int) = (1 + (cue.text?.count { it == '\n' } ?: 0)) * textFraction(percent) * LINE

    /** Whether two lines are in the same column, so one could lie over the other. Two speakers side by side aren't. */
    private fun sameColumn(a: Cue, b: Cue) = a.position == b.position && a.positionAnchor == b.positionAnchor && a.size == b.size &&
        a.textAlignment == b.textAlignment && a.verticalType == b.verticalType

    /**
     * Some files give the lines of one moment as entries of their own, each at the usual place, where they'd be drawn over
     * each other. They become one text, the first on top. Joined, long lines that wrap keep their room too. Files that draw
     * a line twice (once for its shadow) get it once.
     */
    private fun joined(cues: List<Cue>, percent: Int, room: Float): List<Cue> {
        val out = mutableListOf<Pair<Float?, Cue>>()
        for (cue in cues) {
            val bottom = if (cue.bitmap != null) null else textBottom(cue.line, cue.lineType, cue.lineAnchor, percent, room)
            val at = if (bottom == null) -1 else out.indexOfFirst { it.first == bottom && sameColumn(it.second, cue) }
            if (at < 0) { out.add(Pair(bottom, cue)); continue }
            val above = out[at].second.text ?: ""
            val text = cue.text ?: ""
            if (text.isBlank() || "\n$above".endsWith("\n$text")) continue
            val both: CharSequence = if (above is Spanned || text is Spanned) SpannableStringBuilder(above).append("\n").append(text) else "$above\n$text"
            out[at] = Pair(bottom, out[at].second.buildUpon().setText(both).build())
        }
        return out.map { it.second }
    }

    /** [placed] with each ordinary line above the whole of the one below it: a file counts places, not how many lines one takes. */
    private fun stacked(placed: List<Cue>, ordinary: List<Boolean>, percent: Int): List<Cue> {
        val out = placed.toMutableList()
        val fromBelow = placed.indices.filter { ordinary[it] }.sortedByDescending { placed[it].line }
        fromBelow.forEachIndexed { n, i ->
            val limit = fromBelow.take(n).filter { sameColumn(out[it], out[i]) }.minOfOrNull { out[it].line - height(out[it], percent) } ?: return@forEachIndexed
            if (out[i].line > limit) out[i] = out[i].buildUpon().setLine(limit, Cue.LINE_TYPE_FRACTION).build()
        }
        return out
    }

    private fun place(cue: Cue, percent: Int, room: Float, frame: Box, letters: Float?): Cue {
        val bitmap = cue.bitmap
        if (bitmap != null) {
            if (cue.size == Cue.DIMEN_UNSET || cue.bitmapHeight == Cue.DIMEN_UNSET || cue.size <= 0 || cue.bitmapHeight <= 0 ||
                cue.position == Cue.DIMEN_UNSET || cue.line == Cue.DIMEN_UNSET || cue.lineType != Cue.LINE_TYPE_FRACTION) return cue
            fun start(at: Float, length: Float, anchor: Int) = when (anchor) {
                Cue.ANCHOR_TYPE_END -> at - length
                Cue.ANCHOR_TYPE_MIDDLE -> at - length / 2
                else -> at
            }
            // Blu-ray subtitles are drawn for a full 16:9 screen, also when the film's black bars were cut off. A DVD's are
            // drawn for the film's own frame.
            val shape = (bitmap.width / cue.size) / (bitmap.height / cue.bitmapHeight)
            val drawnFor = if (shape in 1.7f..1.86f) SCREEN else frame
            val own = Box(start(cue.position, cue.size, cue.positionAnchor), start(cue.line, cue.bitmapHeight, cue.lineAnchor),
                cue.size, cue.bitmapHeight).within(drawnFor)
            val box = picture(own, pictureScale(letters?.times(drawnFor.height), percent), room)
            return cue.buildUpon().setPosition(box.left).setPositionAnchor(Cue.ANCHOR_TYPE_START)
                .setLine(box.top, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_START)
                .setSize(box.width).setBitmapHeight(box.height).build()
        }
        val bottom = textBottom(cue.line, cue.lineType, cue.lineAnchor, percent, room) ?: return inFrame(cue, frame)
        return cue.buildUpon().setLine(bottom, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_END).build()
    }

    /** A line with a place of its own (a sign, a second speaker) names it in parts of the film, not of the screen. */
    private fun inFrame(cue: Cue, frame: Box): Cue {
        if (frame === SCREEN) return cue
        val moved = cue.buildUpon()
        if (cue.lineType == Cue.LINE_TYPE_FRACTION) moved.setLine(frame.top + cue.line * frame.height, Cue.LINE_TYPE_FRACTION)
        if (cue.position != Cue.DIMEN_UNSET) moved.setPosition(frame.left + cue.position * frame.width)
        if (cue.size != Cue.DIMEN_UNSET) moved.setSize(cue.size * frame.width)
        return moved.build()
    }
}
