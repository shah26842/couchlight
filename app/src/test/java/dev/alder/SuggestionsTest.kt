package dev.alder

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** What's suggested while typing, and which add-ons are asked for it, whichever are installed. */
class SuggestionsTest {
    private fun title(name: String, type: String = "movie", id: String = "tt-$name", year: String? = null) =
        Meta(JSONObject().put("id", id).put("type", type).put("name", name).putOpt("releaseInfo", year))

    private fun addon(url: String, catalogs: String) =
        Addon(JSONObject("""{"transportUrl":"$url","manifest":{"id":"$url","name":"$url","types":["movie","series"],"catalogs":$catalogs}}"""))

    private val search = """[{"type":"movie","id":"m","extra":[{"name":"search","isRequired":true}]}]"""

    // ---------- which add-ons can search ----------

    @Test fun anyAddOnWithASearchCatalogCanBeAsked() {
        assertTrue(addon("a", search).searches)
        assertTrue(addon("a", """[{"type":"series","id":"s","extraSupported":["search","skip"]}]""").searches)
        assertFalse(addon("a", "[]").searches)
        assertFalse(addon("a", """[{"type":"movie","id":"m","extra":[{"name":"skip"}]}]""").searches)
        // It wants more than the words, or finds something else than films and shows.
        assertFalse(addon("a", """[{"type":"movie","id":"m","extra":[{"name":"search"},{"name":"genre","isRequired":true}]}]""").searches)
        assertFalse(addon("a", """[{"type":"channel","id":"c","extra":[{"name":"search"}]}]""").searches)
        assertFalse(Addon(JSONObject("""{"transportUrl":"x"}""")).searches)
    }

    @Test fun aSearchForAnimeCountsAsMoviesAndShows() {
        fun catalog(type: String) = """{"type":"$type","id":"search.$type","extra":[{"name":"search","isRequired":true},{"name":"skip"}]}"""
        // AIOMetadata's shape: anime has its own two, and the others needn't wait for them.
        val both = addon("a", "[${listOf("movie", "series", "anime.series", "anime.movie").joinToString(",") { catalog(it) }}]")
        assertTrue(both.searches && both.searchesAnime)
        val only = addon("a", "[${catalog("anime")}]") // Anime Kitsu's
        assertTrue(only.searches)
        assertFalse(only.searchesAnime) // nothing else to wait for it
        assertTrue(only.onlyAnime)
        assertFalse(both.onlyAnime || addon("a", "[]").onlyAnime)
        assertFalse(addon("a", "[${catalog("movie")}]").searchesAnime)
        assertFalse(addon("a", "[${catalog("collection")},${catalog("tv")},${catalog("other")}]").searches)
        assertEquals(listOf("movie", "series", "movie", null, null), listOf("anime.movie", "anime.series", "movie", "anime", "tv").map(::searchKind))
    }

    private class Clock { var ms = 0L }

    private fun Pace.takes(id: String, ms: Long, clock: Clock) = timed(id) { clock.ms += ms }

    @Test fun theQuickOnesAreAskedInTheirOrderAndTheSlowOnesLeftOut() {
        val clock = Clock(); val pace = Pace { clock.ms }
        assertEquals(listOf("a", "b", "c"), pace.toAsk(listOf("a", "b", "c")))
        pace.takes("a", 6_000, clock); pace.takes("b", 300, clock)
        assertEquals(listOf("b", "c"), pace.toAsk(listOf("a", "b", "c")))
        clock.ms += Pace.FORGET + 1 // maybe it was only the connection
        assertEquals(listOf("a", "b", "c"), pace.toAsk(listOf("a", "b", "c")))
    }

    @Test fun whenAllAreSlowTheQuickestIsAsked() {
        val clock = Clock(); val pace = Pace { clock.ms }
        pace.takes("a", 6_000, clock); pace.takes("b", 3_000, clock)
        assertEquals(listOf("b"), pace.toAsk(listOf("a", "b")))
        assertTrue(pace.toAsk(emptyList()).isEmpty())
    }

    @Test fun aBusyAddOnIsntAskedForMore() {
        val pace = Pace { 0 }
        pace.timed("a") {
            assertEquals(listOf("a"), pace.toAsk(listOf("a")))
            pace.timed("a") { assertTrue(pace.toAsk(listOf("a")).isEmpty()) }
            runCatching { pace.timed("a") { throw IOException() } } // a failure counts as an end
            assertEquals(listOf("a"), pace.toAsk(listOf("a")))
        }
    }

    // ---------- a title that a description names ----------

    @Test fun theNamedTitleComesFromWhicheverAddOnFindsIt() {
        val addons = listOf(addon("fails", search), addon("empty", search), addon("finds", search), addon("cannot", "[]"))
        val asked = mutableListOf<String>()
        fun named(words: String, wellKnown: List<Meta> = emptyList()) = namedTitle(words, addons, wellKnown, 2026, pace = Pace { 0 }) {
            asked += it.id
            when (it.id) { "fails" -> throw IOException(); "finds" -> listOf(title("Dune")); else -> emptyList() }
        }?.name
        assertEquals("Dune", named("dune but funnier"))
        assertEquals(listOf("fails", "empty", "finds"), asked)
        assertNull(named("ludwig"))
        assertEquals("Ludwig", named("ludwig", listOf(title("Ludwig")))) // no add-on finds it, but it's well known
        assertEquals("Dark", namedTitle("dark", emptyList(), listOf(title("Dark")), 2026)?.name)
    }

    @Test fun aMovieLikeFargoMeansTheFilm() {
        val fargo = listOf(title("Fargo", "series", "show", "2014"), title("Fargo", "movie", "film", "1996"))
        fun meant(kinds: List<String>) = meantTitle("fargo but funnier", fargo, 2026, kinds)?.id
        assertEquals("film", meant(listOf("movie")))
        assertEquals("show", meant(listOf("series")))
        assertEquals("show", meant(listOf("movie", "series"))) // either will do: the newest
        assertEquals("show", meantTitle("fargo", fargo.take(1), 2026, listOf("movie"))?.id)
        // The one that everyone knows, not a newer one that nobody does.
        val pilot = fargo + title("Fargo", "movie", "pilot", "2003")
        assertEquals("film", meantTitle("fargo", pilot, 2026, listOf("movie")) { if (it.id == "film") 900.0 else 0.0 }?.id)
    }

    // ---------- the names ----------

    @Test fun wellKnownTitlesAreThereBeforeAnyAnswer() {
        val names = Names({ if (it.name == "Severance") 900.0 else 0.0 }) { listOf(title("Severance", "series"), title("Dune")) }
        assertTrue(names.matches("sev").isEmpty())
        names.sort()
        assertEquals(listOf("Severance"), names.matches("sev").map { it.name })
        names.learn(listOf(title("Sever"), title("Severed")))
        assertEquals(listOf("Severance", "Sever", "Severed"), names.matches("sever").map { it.name })
        assertTrue(names.matches(" ").isEmpty())
    }

    @Test fun namesWithoutAnyPictureComeLast() {
        fun pictured(name: String) = Meta(JSONObject().put("id", "tt-$name").put("type", "movie").put("name", name).put("poster", "p"))
        val names = Names({ 0.0 }) { emptyList() }
        names.learn(listOf(title("Sopranos: Handel"), pictured("Sopranos"), pictured("Sophomore")))
        assertEquals(listOf("Sopranos", "Sophomore", "Sopranos: Handel"), names.matches("sop").map { it.name })
    }

    @Test fun everyWordOfANameCanBeTyped() {
        val names = Names({ 0.0 }) { listOf(title("And Just Like That"), title("Shōgun"), title("Spider-Man & Friends"), title("L'Été"), title("기생충")) }
        names.sort()
        fun found(typed: String) = names.matches(typed).map { it.name }
        assertEquals(listOf("And Just Like That"), found("and j"))
        assertEquals(listOf("Shōgun"), found("sho"))
        assertEquals(listOf("Spider-Man & Friends"), found("man"))
        assertEquals(listOf("Spider-Man & Friends"), found("spiderman"))
        assertEquals(listOf("Spider-Man & Friends"), found("spider man & f"))
        assertTrue(found("ider").isEmpty())
        assertEquals(listOf("L'Été"), found("l'e"))
        assertEquals(listOf("기생충"), found("기생"))
    }

    @Test fun aTitleThatTwoAddOnsNumberDifferentlyIsThereOnce() {
        val imdb = title("Breaking Bad", "series", "tt0903747", "2008–2013")
        val tmdb = title("Breaking Bad", "series", "tmdb:1396", "2008")
        assertEquals(listOf(imdb), withoutTwins(listOf(tmdb, imdb)))
        assertEquals(listOf(tmdb), withoutTwins(listOf(tmdb)))
        // Another year, another kind, or two IMDb numbers: not the same title.
        val others = listOf(imdb, title("Breaking Bad", "movie", "tmdb:1", "2008"), title("Breaking Bad", "series", "tmdb:2", "1990"), title("Breaking Bad", "series", "tt1", "2008"))
        assertEquals(others, withoutTwins(others))
    }

    @Test fun fameIsVotesAndAttentionTogether() {
        fun fame(popularity: Double, votes: Int) = fameOf(JSONObject().put("popularity", popularity).put("vote_count", votes))
        assertTrue(fame(30.0, 30_000) > fame(300.0, 100)) // an old favourite before this week's news
        assertTrue(isFamous(fameOf(JSONObject())))
        val found = wellKnownTitle(JSONObject("""{"id":7,"name":"Dark","original_name":"Dark","first_air_date":"2017-12-01","poster_path":"/p.jpg","vote_count":1}"""), movie = false)!!
        assertEquals("series 7 Dark null 2017 /p.jpg null", found.run { "$type $number $name $original $year $poster $picture" })
        assertEquals("tt5753856", found.title("tt5753856").meta.id)
        assertNull(wellKnownTitle(JSONObject("""{"id":7}"""), movie = true))
    }
}
