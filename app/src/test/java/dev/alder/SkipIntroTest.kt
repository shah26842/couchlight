package dev.alder

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipIntroTest {
    private fun chapters(vararg c: Pair<Int, String>) = c.map { MkvChapter(it.first * 1000L, it.second) }
    private fun find(c: List<MkvChapter>, known: List<IntroSegment> = emptyList(), episodic: Boolean = true) =
        SkipIntro.find(c, known, 2_700_000L, episodic)
    private val database = IntroSegment("Skip intro", 200_000L, 260_000L)

    @Test fun aNamedChapterWinsAndIsSure() {
        val s = find(chapters(0 to "Cold open", 130 to "Intro", 200 to "Part 1"), listOf(database)).single()
        assertEquals(130_000L to 200_000L, s.startMs to s.endMs)
        assertTrue(s.sure)
    }

    @Test fun storyIsNeverSkippedByItself() {
        assertFalse(find(chapters(0 to "Prologue", 100 to "Part 1")).single().sure)
        val both = find(chapters(0 to "Intro", 60 to "Opening", 150 to "Part A"))
        assertEquals(listOf(false, true), both.map { it.sure })
        assertFalse("a film", find(chapters(0 to "Opening", 100 to "Part 1"), episodic = false).single().sure)
        assertFalse("five minutes", find(chapters(0 to "Intro", 300 to "Part 1")).single().sure)
    }

    @Test fun aNamedRecapKeepsTheDatabasesIntro() {
        val s = find(chapters(0 to "Recap", 150 to "Part 1", 900 to "Part 2"), listOf(database))
        assertEquals(listOf("Skip recap", "Skip intro"), s.map { it.label })
        assertTrue(s.all { it.sure })
    }

    @Test fun numberedChaptersOnlyGiveAGuess() {
        val s = find(chapters(0 to "Chapter 1", 240 to "Chapter 2", 330 to "Chapter 3", 1200 to "Chapter 4")).single()
        assertEquals(240_000L to 330_000L, s.startMs to s.endMs)
        assertFalse(s.sure)
        assertEquals(listOf(database), find(chapters(0 to "Chapter 1", 130 to "Chapter 2", 190 to "Chapter 3"), listOf(database)))
    }

    @Test fun noGuessFromNamesFilmsOrShortChapters() {
        assertTrue(find(chapters(0 to "The Arrival", 240 to "The Street", 330 to "The House")).isEmpty())
        assertTrue(find(chapters(0 to "1", 240 to "2", 330 to "3"), episodic = false).isEmpty())
        assertTrue(find(chapters(0 to "1", 60 to "2", 120 to "3", 180 to "4", 240 to "5")).isEmpty())
    }

    @Test fun aDatabaseIntroAtTheStartIsNotTrustedAfterAColdOpen() {
        val atStart = IntroSegment("Skip intro", 0L, 60_000L)
        assertEquals(listOf(atStart), find(emptyList(), listOf(atStart)))
        assertTrue(find(chapters(0 to "Teaser", 100 to "Show"), listOf(atStart)).isEmpty())
    }

    @Test fun aDatabaseTimingThatCannotBeRightIsNotSkippedByItself() {
        assertTrue(find(emptyList(), listOf(IntroSegment("Skip intro", 2_690_000L, 2_760_000L))).isEmpty())
        assertFalse(find(emptyList(), listOf(IntroSegment("Skip intro", 60_000L, 400_000L))).single().sure)
    }

    @Test fun theButtonGoesAtTheEarliestEnd() {
        fun intro(from: Long, to: Long) = IntroSegment("Skip intro", from, to)
        val s = intro(0L, 31_000L)
        assertEquals(31_000L, SkipIntro.buttonEnd(s, emptyList(), listOf(s)))
        assertEquals(15_583L, SkipIntro.buttonEnd(s, emptyList(), listOf(s, intro(0L, 15_583L))))
        assertEquals("another kind, another moment", 31_000L,
            SkipIntro.buttonEnd(s, emptyList(), listOf(IntroSegment("Skip recap", 0L, 9_000L), intro(40_000L, 50_000L))))
        assertEquals("a new chapter", 8_000L, SkipIntro.buttonEnd(s, chapters(0 to "1", 2 to "2", 8 to "3", 60 to "4"), listOf(s)))
    }

    @Test fun readsTheIntroDb() {
        val (parts, credits) = SkipIntro.fromTheIntroDb(JSONObject("""{"recap":[{"start_ms":null,"end_ms":45000}],
            "intro":[{"start_ms":60000,"end_ms":150000},{"start_ms":0,"end_ms":0},{"start_ms":5000,"end_ms":null}],
            "credits":[{"start_ms":2600000,"end_ms":null}]}"""))
        assertEquals(listOf(IntroSegment("Skip recap", 0L, 45_000L), IntroSegment("Skip intro", 60_000L, 150_000L)), parts)
        assertEquals(2_600_000L, credits)
        assertEquals(emptyList<IntroSegment>() to 0L, SkipIntro.fromTheIntroDb(JSONObject("{}")))
    }
}
