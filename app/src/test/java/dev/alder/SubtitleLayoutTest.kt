package dev.alder

import androidx.media3.common.MimeTypes
import androidx.media3.common.text.Cue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleLayoutTest {
    private fun bottom(line: Float, type: Int, anchor: Int) = SubtitleLayout.textBottom(line, type, anchor, 100, 0.03f)

    @Test fun ordinaryLinesOfEveryFormatStandOnTheViewersPosition() {
        assertEquals(0.97f, bottom(Cue.DIMEN_UNSET, Cue.TYPE_UNSET, Cue.TYPE_UNSET)!!, 1e-5f) // SRT
        assertEquals(0.97f, bottom(-1f, Cue.LINE_TYPE_NUMBER, Cue.ANCHOR_TYPE_START)!!, 1e-5f) // WebVTT
        assertEquals(0.97f - 0.048f, bottom(-2f, Cue.LINE_TYPE_NUMBER, Cue.ANCHOR_TYPE_START)!!, 1e-5f)
        assertEquals(0.97f, bottom(0.95f, Cue.LINE_TYPE_FRACTION, Cue.ANCHOR_TYPE_END)!!, 1e-5f) // ASS
        assertEquals(0.97f, bottom(0.85f, Cue.LINE_TYPE_FRACTION, Cue.ANCHOR_TYPE_START)!!, 1e-5f) // MP4
    }

    @Test fun blurayAndDvdSubtitlesArePictures() {
        assertEquals(true, SubtitleLayout.isPicture(MimeTypes.APPLICATION_MEDIA3_CUES, MimeTypes.APPLICATION_PGS))
        assertEquals(true, SubtitleLayout.isPicture(MimeTypes.APPLICATION_VOBSUB, null))
        assertEquals(false, SubtitleLayout.isPicture(MimeTypes.APPLICATION_MEDIA3_CUES, MimeTypes.APPLICATION_SUBRIP))
        assertEquals(false, SubtitleLayout.isPicture(null, null))
    }

    @Test fun linesWithAPlaceOfTheirOwnStay() {
        assertNull(bottom(0.05f, Cue.LINE_TYPE_FRACTION, Cue.ANCHOR_TYPE_START))
        assertNull(bottom(0.4f, Cue.LINE_TYPE_FRACTION, Cue.ANCHOR_TYPE_END))
        assertNull(bottom(2f, Cue.LINE_TYPE_NUMBER, Cue.ANCHOR_TYPE_START))
    }

    @Test fun pictureSubtitlesShrinkAroundTheirMiddleAndStandOnThePosition() {
        val box = SubtitleLayout.picture(SubtitleLayout.Box(0.3f, 0.8f, 0.4f, 0.1f), 0.6f, 0.03f)
        assertEquals(0.24f, box.width, 1e-5f)
        assertEquals(0.06f, box.height, 1e-5f)
        assertEquals(0.38f, box.left, 1e-5f)
        assertEquals(0.91f, box.top, 1e-5f)
    }

    @Test fun pictureSubtitlesAtTheTopStayThereAndNeverLeaveTheScreen() {
        assertEquals(0.05f, SubtitleLayout.picture(SubtitleLayout.Box(0.3f, 0.05f, 0.4f, 0.1f), 0.6f, 0.03f).top, 1e-5f)
        val big = SubtitleLayout.picture(SubtitleLayout.Box(0.1f, 0.8f, 0.8f, 0.1f), 2f, 0.03f)
        assertEquals(1f, big.width, 1e-5f)
        assertEquals(0f, big.left, 1e-5f)
    }

    private fun line(at: Float, type: Int = Cue.LINE_TYPE_FRACTION, anchor: Int = Cue.ANCHOR_TYPE_START) =
        Cue.Builder().setText("Hello").setLine(at, type).setLineAnchor(anchor).build()

    @Test fun theControlsSendTheLinesAtTheBottomToTheTopInTheSameOrder() {
        val srt = Cue.Builder().setText("Hello").build()
        assertEquals(0.97f, SubtitleLayout.place(listOf(srt), 60, 0.03f, null).single().line, 1e-5f)
        val moved = SubtitleLayout.place(listOf(srt), 60, 0.03f, 0.15f).single()
        assertEquals(0.15f, moved.line, 1e-5f)
        assertEquals(Cue.ANCHOR_TYPE_START, moved.lineAnchor)
        val two = SubtitleLayout.place(listOf(line(-1f, Cue.LINE_TYPE_NUMBER), line(-2f, Cue.LINE_TYPE_NUMBER)), 60, 0.03f, 0.15f)
        assertEquals(0.15f, two[1].line, 1e-5f)
        assertEquals(0.15f + 0.0288f, two[0].line, 1e-5f)
    }

    @Test fun signsStayInPlaceWhileTheControlsShow() {
        val sign = line(0.4f)
        val placed = SubtitleLayout.place(listOf(sign, line(0.85f)), 60, 0.03f, 0.15f)
        assertEquals(0.4f, placed[0].line, 1e-5f)
        assertEquals(0.15f, placed[1].line, 1e-5f)
    }

    @Test fun aWideFilmsSignsStayInTheFilmAndItsLinesGoToTheScreensBottom() {
        val film = SubtitleLayout.Box(0f, 0.125f, 1f, 0.75f)
        val placed = SubtitleLayout.place(listOf(line(0.4f), line(0.85f)), 60, 0.03f, null, film)
        assertEquals(0.425f, placed[0].line, 1e-5f)
        assertEquals(0.97f, placed[1].line, 1e-5f)
        // The controls move the ordinary line only, also when the sign was moved into the film's frame.
        val moved = SubtitleLayout.place(listOf(line(0.4f), line(0.85f)), 60, 0.03f, 0.15f, film)
        assertEquals(0.425f, moved[0].line, 1e-5f)
        assertEquals(0.15f, moved[1].line, 1e-5f)
    }

    @Test fun theHeightOfALineComesFromItsBrightPixels() {
        val white = 0xFFFFFFFF.toInt(); val black = 0xFF000000.toInt()
        // Two lines of 3 and 4 rows, with their black outlines touching.
        val rows = listOf(0, black, white, white, white, black, black, white, white, white, white, black, 0)
        assertEquals(4, SubtitleLayout.lineHeight(rows.flatMap { c -> List(5) { c } }.toIntArray(), 5))
        assertEquals(0, SubtitleLayout.lineHeight(IntArray(20), 5))
    }

    @Test fun pictureSubtitlesGetTheSizeOfText() {
        val text = SubtitleLayout.PictureText()
        assertNull(text.line)
        assertEquals(0.6f, SubtitleLayout.pictureScale(null, 60), 1e-5f)
        repeat(9) { text.see(0.05f) }
        text.see(0.03f); text.see(0.09f); text.see(0.5f) // "no", a sign, and a whole drawing
        assertEquals(0.05f, text.line!!, 1e-5f)
        assertEquals(0.04f * 0.6f * 0.95f, 0.05f * SubtitleLayout.pictureScale(text.line, 60), 1e-5f)
    }
}
