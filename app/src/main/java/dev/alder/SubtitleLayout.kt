package dev.alder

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

    /** From the top of an "h" to the bottom of a "p", as a part of the text size. */
    private const val INK = 0.95f

    /**
     * How tall a line of text is in a picture subtitle, in its pixels: the tallest band of rows with bright pixels. The
     * dark outline doesn't count, so two lines never touch. 0 for an empty picture.
     */
    fun lineHeight(pixels: IntArray, width: Int): Int {
        fun light(p: Int) = if (p ushr 24 < 128) -1 else ((p shr 16 and 255) * 3 + (p shr 8 and 255) * 6 + (p and 255)) / 10
        val bright = pixels.maxOfOrNull(::light)?.takeIf { it >= 0 } ?: return 0
        var tallest = 0
        var run = 0
        for (y in 0 until pixels.size / width) {
            val inked = (0 until width).count { light(pixels[y * width + it]) > bright * 0.6f } >= 2
            run = if (inked) run + 1 else 0
            tallest = maxOf(tallest, run)
        }
        return tallest
    }

    /**
     * The text size of one track of picture subtitles, learned from its lines, so it can be shown at the viewer's size.
     * A line like "no" is lower than one with an "h" and a "p", and a sign can be huge: most lines decide, not the last.
     */
    class PictureText {
        private val seen = ArrayDeque<Float>()

        /** The height of a line as a part of the disc's own picture, or null before the first one. */
        val line: Float? get() = if (seen.isEmpty()) null else seen.sorted()[(seen.size - 1) * 3 / 4]

        fun clear() = seen.clear()

        fun see(height: Float) {
            if (height !in 0.02f..0.1f) return
            if (seen.size == 30) seen.removeFirst()
            seen.addLast(height)
        }

        fun see(cues: List<Cue>) = cues.forEach { cue ->
            val bitmap = cue.bitmap ?: return@forEach
            if (cue.bitmapHeight == Cue.DIMEN_UNSET || bitmap.width == 0 || bitmap.height == 0) return@forEach
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            see(lineHeight(pixels, bitmap.width) * cue.bitmapHeight / bitmap.height)
        }
    }

    /** How much larger a picture has to be for its lines of [line] (a part of the screen's height) to match text at [percent]. */
    fun pictureScale(line: Float?, percent: Int) = if (line == null) percent / 100f else (textFraction(percent) * INK / line).coerceIn(0.2f, 3f)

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
        type == Cue.LINE_TYPE_NUMBER && line < 0 -> 1f - room - (-line - 1) * textFraction(percent) * 1.2f
        // ASS (0.95, its bottom) and MP4 (0.85, its top) name their usual place as if it were chosen.
        type == Cue.LINE_TYPE_FRACTION && anchor == Cue.ANCHOR_TYPE_END && line == 0.95f -> 1f - room
        type == Cue.LINE_TYPE_FRACTION && anchor == Cue.ANCHOR_TYPE_START && line >= 0.8f -> 1f - room
        else -> null
    }

    /**
     * The lines on screen now, each in its place. While the player's controls and title cover the lower half, the lines
     * that stand at the bottom go to [top] instead, in the same order; signs and lines at the top stay where they are.
     * [frame] is where the film is on the screen, [line] what [PictureText] learned.
     */
    fun place(cues: List<Cue>, percent: Int, room: Float, top: Float?, frame: Box = SCREEN, line: Float? = null): List<Cue> {
        val ordinary = cues.map { it.bitmap == null && textBottom(it.line, it.lineType, it.lineAnchor, percent, room) != null }
        val placed = cues.map { place(it, percent, room, frame, line) }
        if (top == null) return placed
        val low = placed.filterIndexed { i, cue ->
            if (cue.bitmap != null) cue.lineType == Cue.LINE_TYPE_FRACTION && cue.bitmapHeight != Cue.DIMEN_UNSET && cue.line + cue.bitmapHeight / 2 > 0.5f
            else ordinary[i]
        }
        val highest = low.minOfOrNull { it.line } ?: return placed
        return placed.map { cue ->
            if (low.none { it === cue }) cue
            else cue.buildUpon().setLine(top + cue.line - highest, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_START).build()
        }
    }

    private fun place(cue: Cue, percent: Int, room: Float, frame: Box, line: Float?): Cue {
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
            val box = picture(own, pictureScale(line?.times(drawnFor.height), percent), room)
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
