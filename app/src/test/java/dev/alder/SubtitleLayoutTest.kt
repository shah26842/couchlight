package dev.alder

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

    @Test fun linesWithAPlaceOfTheirOwnStay() {
        assertNull(bottom(0.05f, Cue.LINE_TYPE_FRACTION, Cue.ANCHOR_TYPE_START))
        assertNull(bottom(0.4f, Cue.LINE_TYPE_FRACTION, Cue.ANCHOR_TYPE_END))
        assertNull(bottom(2f, Cue.LINE_TYPE_NUMBER, Cue.ANCHOR_TYPE_START))
    }

    @Test fun pictureSubtitlesShrinkAroundTheirMiddleAndStandOnThePosition() {
        val box = SubtitleLayout.picture(SubtitleLayout.Box(0.3f, 0.8f, 0.4f, 0.1f), 60, 0.03f)
        assertEquals(0.24f, box.width, 1e-5f)
        assertEquals(0.06f, box.height, 1e-5f)
        assertEquals(0.38f, box.left, 1e-5f)
        assertEquals(0.91f, box.top, 1e-5f)
    }

    @Test fun pictureSubtitlesAtTheTopStayThereAndNeverLeaveTheScreen() {
        assertEquals(0.05f, SubtitleLayout.picture(SubtitleLayout.Box(0.3f, 0.05f, 0.4f, 0.1f), 60, 0.03f).top, 1e-5f)
        val big = SubtitleLayout.picture(SubtitleLayout.Box(0.1f, 0.8f, 0.8f, 0.1f), 200, 0.03f)
        assertEquals(1f, big.width, 1e-5f)
        assertEquals(0f, big.left, 1e-5f)
    }

    @Test fun theControlsPushSubtitlesUpButNeverDown() {
        assertEquals(0.03f, SubtitleLayout.room(3, controls = false), 1e-5f)
        assertEquals(0.28f, SubtitleLayout.room(3, controls = true), 1e-5f)
        assertEquals(0.4f, SubtitleLayout.room(40, controls = true), 1e-5f)
    }
}
