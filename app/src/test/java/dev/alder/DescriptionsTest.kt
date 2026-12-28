package dev.alder

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** A description still finds something when Gemini is out of quota or doesn't answer. */
class DescriptionsTest {
    private val film = listOf(28 to "Action", 35 to "Comedy", 80 to "Crime", 27 to "Horror", 878 to "Science Fiction", 10751 to "Family")
    private val tv = listOf(10759 to "Action & Adventure", 35 to "Comedy", 80 to "Crime", 9648 to "Mystery", 10765 to "Sci-Fi & Fantasy")

    @After fun reset() = Gemini.forget()

    @Test fun theTitleInADescriptionIsFound() {
        assertEquals(listOf("Ludwig"), titlesNamed("Something like Ludwig, but funnier"))
        assertEquals(listOf("ludwig"), titlesNamed("something like ludwig but funnier"))
        assertEquals(listOf("Severance"), titlesNamed("I loved Severance. What's next?"))
        assertEquals(listOf("The Bear"), titlesNamed("The feeling of The Bear, but a movie"))
        assertEquals(listOf("Dune"), titlesNamed("Algo como Dune, pero más divertido"))
        assertTrue(titlesNamed("a funny detective show").isEmpty())
        assertTrue(titlesNamed("a movie like that").isEmpty())
    }

    @Test fun onlyAWholeNameCounts() {
        assertTrue(startsWithTitle("the bear please", "The Bear"))
        assertTrue(startsWithTitle("shogun", "Shōgun"))
        assertFalse(startsWithTitle("bearing", "Bear"))
        assertFalse(startsWithTitle("dune", "Dune: Part Two"))
    }

    @Test fun aSharedNameMeansTheNewestTitleThatIsOut() {
        fun title(name: String, year: String?, id: String) = Meta(org.json.JSONObject().put("id", id).put("type", "movie").put("name", name).putOpt("releaseInfo", year))
        val titles = listOf(title("Ludwig", "1973", "old"), title("Ludwig", "2024–", "new"), title("Ludwig", "2027", "next"), title("Lud", "2025", "short"))
        assertEquals("new", meantTitle("Ludwig", titles, 2026)?.id)
        assertNull(meantTitle("Severance", titles, 2026))
    }

    @Test fun twoGenresAreAskedForTogether() {
        val url = discoverUrl(DiscoverQuery(type = "series", genre = 35, alsoGenre = 80, sort = "top"), 1, "US", "en-US", "2026-12-27", "k")
        assertTrue(url, "with_genres=35%2C80" in url)
    }

    @Test fun genresGoByTheirNameOrAUsualWord() {
        assertEquals(listOf(35), genresIn("a funny show for tonight", film))
        assertEquals(listOf(35, 80), genresIn("a funny detective show", tv))
        assertEquals(listOf(80), genresIn("a detective story in a small town", tv))
        assertEquals(listOf(10765), genresIn("something in space with a good ending", tv))
        assertEquals(listOf(35), genresIn("una comédie", listOf(35 to "Comédie")))
        assertTrue(genresIn("the one with the red car", film).isEmpty())
    }

    @Test fun aMovieIsNotTheGenreTvMovie() {
        val genres = listOf(10770 to "TV Movie", 35 to "Comedy", 10767 to "Talk Show")
        assertEquals(listOf(35), genresIn("a funny movie", genres))
        assertEquals(listOf(35), genresIn("a funny show", genres))
    }

    @Test fun whatIsntWantedIsNoGenre() {
        assertTrue(genresIn("a movie under two hours, nothing scary", film).isEmpty())
        assertEquals(listOf(35), genresIn("nothing scary, just something funny", film))
    }

    @Test fun moviesOrShowsWhenOnlyOneIsAskedFor() {
        assertEquals(listOf("movie"), kindsIn("A movie under two hours"))
        assertEquals(listOf("series"), kindsIn("a funny show I can finish"))
        assertNull(kindsIn("something funny"))
        assertNull(kindsIn("a movie or a show"))
    }

    @Test fun aSlowOrBusyGeminiIsAskedAgainNextTime() {
        for (why in listOf(Gemini.Refused("UNAVAILABLE"), HttpError(502), java.net.SocketTimeoutException(), java.net.UnknownHostException())) Gemini.failed(why)
        assertNull(Gemini.trouble)
    }

    @Test fun geminiIsLeftAloneForAWhileAfterARefusal() {
        val refused = Gemini.Refused("RESOURCE_EXHAUSTED")
        assertNull(Gemini.trouble)
        Gemini.failed(refused)
        assertSame(refused, Gemini.trouble)
        assertFalse(Gemini.isReady)
        assertEquals(listOf(1, 2, 4, 8, 16, 30, 30), (1..7).map(::restMinutes))
    }
}
