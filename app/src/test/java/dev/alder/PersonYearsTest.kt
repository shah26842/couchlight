package dev.alder

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PersonYearsTest {
    private fun credit(id: Int, votes: Int, more: String) =
        """{"id":$id,"vote_count":$votes,"poster_path":"/p$id.jpg",$more}"""

    private fun shown(credits: String, directs: Boolean = false) =
        creditsToShow(JSONObject("""{"${if (directs) "crew" else "cast"}":[$credits]}"""), directs, "2026-12-27").map { it.optInt("id") }

    @Test fun theirPartsButNotTheirTalkShows() {
        assertEquals(listOf(1, 2), shown(listOf(
            credit(2, 100, """"media_type":"movie","release_date":"2019-10-11","character":"Hal","genre_ids":[18]"""),
            credit(1, 900, """"media_type":"movie","release_date":"2021-09-15","character":"Paul Atreides","genre_ids":[878]"""),
            credit(3, 900, """"media_type":"tv","first_air_date":"1975-10-11","character":"Self - Host","genre_ids":[35]"""),
            credit(4, 900, """"media_type":"tv","first_air_date":"2014-02-17","character":"","genre_ids":[35,10767]"""),
            credit(5, 900, """"media_type":"movie","release_date":"2020-01-01","character":"Passerby (uncredited)""""),
            credit(6, 900, """"media_type":"movie","release_date":"2020-01-01","character":"Hero (archive footage)"""")).joinToString(",")))
    }

    @Test fun onlyWhatIsOutAndKnown() {
        assertEquals(listOf(1), shown(listOf(
            credit(1, 15, """"media_type":"movie","release_date":"2026-12-27","character":"A""""),
            credit(2, 500, """"media_type":"movie","release_date":"2027-03-18","character":"B""""),
            credit(3, 500, """"media_type":"movie","release_date":"","character":"C""""),
            credit(4, 3, """"media_type":"movie","release_date":"2008-10-11","character":"D"""")).joinToString(",")))
    }

    @Test fun aTitleWithTwoPartsIsThereOnce() {
        assertEquals(listOf(7), shown(credit(7, 50, """"media_type":"tv","first_air_date":"2011-10-02","character":"One"""") + "," +
            credit(7, 50, """"media_type":"tv","first_air_date":"2011-10-02","character":"Two"""")))
    }

    @Test fun aDirectorsPageHasWhatTheyDirected() {
        assertEquals(listOf(1), shown(credit(1, 50, """"media_type":"movie","release_date":"2016-11-10","job":"Director"""") + "," +
            credit(2, 50, """"media_type":"movie","release_date":"2016-11-10","job":"Producer""""), directs = true))
        assertEquals(emptyList<Int>(), creditsToShow(JSONObject("{}"), true, "2026-12-27"))
    }

    @Test fun aGuestRoleCountsFromTheirOwnEpisode() {
        assertEquals("2009-01-21", creditDate(JSONObject("""{"first_air_date":"1990-09-13","first_credit_air_date":"2009-01-21"}""")))
        assertEquals("1990-09-13", creditDate(JSONObject("""{"first_air_date":"1990-09-13"}""")))
        assertNull(creditDate(JSONObject("""{"release_date":""}""")))
        assertNull(creditDate(JSONObject("""{"release_date":"soon"}""")))
    }

    @Test fun theLatestYearComesFirst() {
        fun title(id: String, year: Int) = Credit(Meta(JSONObject().put("id", id).put("type", "movie").put("name", id)), null, year)
        val years = creditYears(listOf(title("a", 2019), title("b", 2024), title("c", 2019), title("b", 2024)))
        assertEquals(listOf(2024 to listOf("b"), 2019 to listOf("a", "c")), years.map { (year, titles) -> year to titles.map { it.meta.id } })
    }

    @Test fun thePostersKeepTheOneInUseInView() {
        assertEquals(0, firstShown(0, 3, 4))
        assertEquals(0, firstShown(3, 4, 4))
        assertEquals(1, firstShown(2, 6, 4))
        assertEquals(2, firstShown(5, 6, 4))
    }

    @Test fun theOpenYearTakesWhatTheClosedOnesLeave() {
        assertEquals(0 to 672, openSpan(0, 12, 960, 96)) // the person, with three years beside them
        assertEquals(96 to 672, openSpan(1, 12, 960, 96))
        assertEquals(96 to 672, openSpan(8, 12, 960, 96)) // in between it stays where it is
        assertEquals(96 to 768, openSpan(9, 12, 960, 96))
        assertEquals(96 to 960, openSpan(11, 12, 960, 96)) // the last goes on to the edge
        assertEquals(0 to 864, openSpan(0, 2, 960, 96))
    }

    @Test fun aPortraitIsTheLargePhoto() {
        assertEquals("https://image.tmdb.org/t/p/original/a.jpg", largerPortrait("https://image.tmdb.org/t/p/w185/a.jpg"))
        assertEquals("https://example.com/a.jpg", largerPortrait("https://example.com/a.jpg"))
    }
}
