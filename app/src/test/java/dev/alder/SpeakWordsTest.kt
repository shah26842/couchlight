package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import kotlin.random.Random

/** The Speak screen says something else at every visit. */
class SpeakWordsTest {
    private val anytime = listOf("a", "b", "c", "d")
    private val now = listOf("tonight", "long day")
    private val general = (1..8).map { "example $it" }
    private val like = listOf("Like %1\$s, but funnier", "As good as %1\$s")

    @Test fun theQuestionIsNeverTheSameTwiceInARow() {
        val random = Random(7)
        val shown = mutableListOf<String>()
        repeat(200) {
            val next = speakPrompt(anytime, now, shown, random)
            assertNotEquals(shown.lastOrNull(), next)
            shown += next
        }
        assertEquals((anytime + now).toSet(), shown.toSet())
    }

    @Test fun theQuestionChangesAlsoWithExamplesInBetween() {
        val random = Random(3)
        var shown = emptyList<String>()
        var last = ""
        repeat(100) {
            val next = speakPrompt(anytime, listOf("tonight"), shown, random)
            assertNotEquals(last, next)
            last = next
            shown = (shown + next + "example 1" + "example 2").takeLast(16)
        }
    }

    @Test fun oneExampleIsAboutSomethingWatchedLately() {
        val lines = speakExamples(general, like, listOf("Severance"), emptyList(), Random(1))
        assertEquals(3, lines.size)
        assertTrue(lines.first().contains("Severance"))
        assertFalse(lines.drop(1).any { it.contains("Severance") })
        assertEquals(3, speakExamples(general, like, emptyList(), emptyList(), Random(1)).distinct().size)
    }

    @Test fun theNextVisitHasOtherExamplesAndAnotherTitle() {
        val first = speakExamples(general, like, listOf("Severance", "Dune"), emptyList(), Random(2))
        val second = speakExamples(general, like, listOf("Severance", "Dune"), first, Random(2))
        assertTrue(first.intersect(second.toSet()).isEmpty())
        assertNotEquals("Severance" in first.first(), "Severance" in second.first())
    }

    @Test fun theWeekendStartsOnFridayEvening() {
        assertEquals(listOf(Moment.AFTERNOON), momentsAt(Calendar.FRIDAY, 16))
        assertEquals(listOf(Moment.EVENING, Moment.WEEKEND), momentsAt(Calendar.FRIDAY, 20))
        assertEquals(listOf(Moment.MORNING, Moment.WEEKEND), momentsAt(Calendar.SUNDAY, 9))
        assertEquals(listOf(Moment.EVENING), momentsAt(Calendar.SUNDAY, 20))
        assertEquals(listOf(Moment.NIGHT), momentsAt(Calendar.TUESDAY, 2))
    }
}
