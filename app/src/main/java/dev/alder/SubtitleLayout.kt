package dev.alder

import androidx.media3.common.MimeTypes
import androidx.media3.common.text.Cue

/**
 * Where subtitles go and how big they are, by the viewer's own percentages, which mean what they mean in Stremio:
 * at 100% text is 4% of the picture's height, and the position is the room left under it.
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

    class Box(val left: Float, val top: Float, val width: Float, val height: Float)

    /** A picture subtitle at [percent] of its own size, around the same middle. One in the lower half stands on [room]. */
    fun picture(box: Box, percent: Int, room: Float): Box {
        val scale = minOf(percent / 100f, 1f / box.width, 1f / box.height)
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
     */
    fun place(cues: List<Cue>, percent: Int, room: Float, top: Float?): List<Cue> {
        val placed = cues.map { place(it, percent, room) }
        if (top == null) return placed
        val low = placed.filterIndexed { i, cue ->
            if (cue.bitmap != null) cue.lineType == Cue.LINE_TYPE_FRACTION && cue.bitmapHeight != Cue.DIMEN_UNSET && cue.line + cue.bitmapHeight / 2 > 0.5f
            else cue !== cues[i]
        }
        val highest = low.minOfOrNull { it.line } ?: return placed
        return placed.map { cue ->
            if (low.none { it === cue }) cue
            else cue.buildUpon().setLine(top + cue.line - highest, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_START).build()
        }
    }

    private fun place(cue: Cue, percent: Int, room: Float): Cue {
        if (cue.bitmap != null) {
            if (cue.size == Cue.DIMEN_UNSET || cue.bitmapHeight == Cue.DIMEN_UNSET || cue.size <= 0 || cue.bitmapHeight <= 0 ||
                cue.position == Cue.DIMEN_UNSET || cue.line == Cue.DIMEN_UNSET || cue.lineType != Cue.LINE_TYPE_FRACTION) return cue
            fun start(at: Float, length: Float, anchor: Int) = when (anchor) {
                Cue.ANCHOR_TYPE_END -> at - length
                Cue.ANCHOR_TYPE_MIDDLE -> at - length / 2
                else -> at
            }
            val box = picture(Box(start(cue.position, cue.size, cue.positionAnchor), start(cue.line, cue.bitmapHeight, cue.lineAnchor),
                cue.size, cue.bitmapHeight), percent, room)
            return cue.buildUpon().setPosition(box.left).setPositionAnchor(Cue.ANCHOR_TYPE_START)
                .setLine(box.top, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_START)
                .setSize(box.width).setBitmapHeight(box.height).build()
        }
        val bottom = textBottom(cue.line, cue.lineType, cue.lineAnchor, percent, room) ?: return cue
        return cue.buildUpon().setLine(bottom, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_END).build()
    }
}
