package dev.alder

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The names the search keyboard predicts, the letters it lights up, and the two rows a search shows. */
class TitleNamesTest {
    private val names = listOf("Doctor Strange", "Stranger Things", "The Strain", "Shōgun", "Dune: Part Two", "Dune",
        "Spider-Man: No Way Home", "The Bear", "Schindler's List")

    private fun found(typed: String) = predictTitles(typed, names) { it }

    private fun title(name: String, type: String, id: String = name) =
        Meta(JSONObject().put("id", id).put("type", type).put("name", name))

    private fun rows(query: String, found: List<Meta>, described: List<Meta> = emptyList()) =
        searchRows(query, found, described).map { (type, list) -> type to list.map { it.name } }

    @Test fun namesThatStartWithItComeBeforeLaterWords() =
        assertEquals(listOf("Stranger Things", "The Strain", "Doctor Strange"), found("stra").map { it.item })

    @Test fun theWholeNameComesFirst() = assertEquals(listOf("Dune", "Dune: Part Two"), found("dune").map { it.item })

    @Test fun accentsMarksAndALeadingTheNeedNotBeTyped() {
        assertEquals("Shōgun", found("shog").single().item)
        assertEquals("Dune: Part Two", found("dune part").single().item)
        assertEquals("The Bear", found("bea").single().item)
        assertEquals("The Bear", found("the be").single().item)
        for (typed in listOf("spider man", "spiderman", "spider-man")) assertEquals(typed, "Spider-Man: No Way Home", found(typed).single().item)
    }

    @Test fun theMiddleOfAWordIsNoMatch() {
        assertTrue(found("ranger").isEmpty())
        assertTrue(found("s list").isEmpty()) // the s of Schindler's isn't a word
        assertTrue(found("  ").isEmpty())
    }

    @Test fun theRestOfTheNameIsShownAhead() {
        assertEquals("nger Things", found("stra").first().rest("stra"))
        assertEquals(": Part Two", found("dune").last().rest("dune"))
        assertEquals("Part Two", found("dune ").last().rest("dune "))
        assertFalse(found("stra").first().late)
        assertTrue(found("stra").last().late)
    }

    @Test fun onlyLettersThatLeadToANameLightUp() {
        assertEquals(setOf('n', 'i'), nextLetters("stra", found("stra")))
        assertEquals(setOf(' '), nextLetters("dune", found("dune")))
        assertEquals(setOf('p'), nextLetters("dune ", found("dune ")))
        assertEquals(setOf('u'), nextLetters("shog", found("shog")))
    }

    @Test fun moviesAndShowsTakeTurns() = assertEquals(listOf("A", "X", "B", "C"),
        inTurn(listOf(title("A", "movie"), title("B", "movie"), title("C", "movie"), title("X", "series"))).map { it.name })

    @Test fun theKindWithTheBestMatchLeadsAndAnEmptyOneIsLeftOut() {
        val dune = title("Dune", "movie")
        val prophecy = title("Dune: Prophecy", "series")
        assertEquals(listOf("movie" to listOf("Dune"), "series" to listOf("Dune: Prophecy")), rows("dune", listOf(prophecy, dune)))
        assertEquals(listOf("series" to listOf("Dune: Prophecy"), "movie" to listOf("Dune")), rows("dune prophecy", listOf(dune, prophecy)))
        assertEquals(listOf("series" to listOf("Dune: Prophecy")), rows("dune prophecy", listOf(prophecy)))
        assertTrue(rows("dune", emptyList()).isEmpty())
    }

    @Test fun titlesWithoutAPosterComeLast() {
        fun names(query: String, bare: Set<String>, vararg found: Meta) =
            searchRows(query, found.toList(), emptyList(), hasPoster = { it.id !in bare }).map { (type, list) -> type to list.map { it.id } }
        val found = arrayOf(title("Ludwig", "movie", "a"), title("Ludwig", "movie", "b"), title("Ludwig II", "movie", "c"), title("Ludwigana", "movie", "d"))
        assertEquals(listOf("movie" to listOf("a", "c", "d", "b")), names("ludwig", setOf("b"), *found))
        assertEquals(listOf("movie" to listOf("c", "d", "a", "b")), names("ludwig", setOf("a", "b"), *found))
        // The one title with exactly the name asked for isn't hidden behind others.
        assertEquals(listOf("movie" to listOf("c", "a")), names("ludwig ii", setOf("c"), found[0], found[2]))
        // The movies lead no longer when only the show has a poster.
        assertEquals(listOf("series" to listOf("y"), "movie" to listOf("x")), names("the office", setOf("x"), title("The Office", "movie", "x"), title("The Office", "series", "y")))
        // They don't take a place from one that has a poster, either.
        assertEquals(listOf("a", "c"), searchRows("ludwig", found.toList(), emptyList(), perType = 2, hasPoster = { it.id != "b" }).single().second.map { it.id })
    }

    @Test fun geminisTitlesAreSplitIntoMoviesAndShowsToo() {
        val described = listOf(title("Monk", "series"), title("Knives Out", "movie"), title("Poker Face", "series"))
        assertEquals(listOf("series" to listOf("Monk", "Poker Face"), "movie" to listOf("Knives Out")),
            rows("something like ludwig but funnier", emptyList(), described))
    }

    @Test fun wordMatchesNeverMakeARowOfTheirOwnBesideADescription() {
        val described = listOf(title("Monk", "series"))
        val words = listOf(title("Something Wild", "movie"), title("Something Else", "series"))
        assertEquals(listOf("series" to listOf("Monk", "Something Else")), rows("a funny detective show", words, described))
        assertEquals(listOf("series" to listOf("Monk")), rows("something like ludwig", words, described))
    }

    @Test fun aTitleThatCarriesTheNameLeadsBeforeGemini() = assertEquals(
        listOf("movie" to listOf("The Same Day", "Groundhog Day")),
        rows("the same day", listOf(title("The Same Day", "movie")), listOf(title("Groundhog Day", "movie"))))

    @Test fun halfANameIsStillAName() {
        assertTrue(carriesName("dune p", listOf(title("Dune: Part Two", "movie"))))
        assertFalse(carriesName("something funny", listOf(title("Something Wild", "movie"))))
    }

    @Test fun silenceKeepsThePageListeningItself() {
        assertEquals(VoiceError.NOTHING, voiceError(7)) // no match
        assertEquals(VoiceError.NOTHING, voiceError(6)) // nothing said
        assertTrue(voiceError(9) != VoiceError.NOTHING) // no permission
        assertTrue(voiceError(5) != VoiceError.NOTHING) // the recogniser refused
        assertEquals(0f, voiceLevel(-5f), 0f)
        assertEquals(1f, voiceLevel(20f), 0f)
    }

    @Test fun anUnknownTitleDoesntTakeTheFirstPlaceFromTheOnesItBegins() {
        fun names(typed: String, vararg items: String) = predictTitles(typed, items.toList()) { it }.map { it.item }
        assertEquals(listOf("Severance", "Severed", "Sever", "The Severed Sun"), names("sever", "Severance", "Severed", "The Severed Sun", "Sever"))
        assertEquals(listOf("House", "The Housemaid", "House of Cards"), names("house", "The Housemaid", "House", "House of Cards"))
        assertEquals(listOf("Up", "Upgrade"), names("up", "Up", "Upgrade"))
        // The results rank what the predictions ranked already: nothing moves.
        val once = names("sever", "Severance", "Severed", "The Severed Sun", "Sever")
        assertEquals(once, names("sever", *once.toTypedArray()))
    }

    @Test fun theBetterKnownOfAMovieAndAShowLeads() {
        fun title(type: String, name: String) = Meta(org.json.JSONObject().put("id", "$type-$name").put("type", type).put("name", name))
        val titles = listOf(title("movie", "Severance"), title("movie", "Severed"), title("series", "Severance"))
        val lead = betterKnown("sever", titles) { if (it.type == "series") 1.5 else .1 }
        assertEquals("series", lead)
        assertEquals(listOf("series", "movie", "movie"), inTurn(titles, lead).map { it.type })
        assertEquals(listOf("series", "movie"), searchRows("sever", titles, emptyList(), lead = lead).map { it.first })
        assertNull(betterKnown("severed", titles) { 1.0 })
    }
}
