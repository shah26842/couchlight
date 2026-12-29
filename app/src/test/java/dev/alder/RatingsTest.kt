package dev.alder

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RatingsTest {
    private fun answer(vararg ratings: JSONObject) = JSONObject().put("ratings", JSONArray(ratings.toList()))
    private fun rating(source: String, value: Any?, score: Any?) =
        JSONObject().put("source", source).put("value", value ?: JSONObject.NULL).put("score", score ?: JSONObject.NULL)

    @Test fun letterboxdOutOfFive() =
        assertEquals("4.5", parseLetterboxd(answer(rating("imdb", 9.2, 92), rating("letterboxd", 4.5, 90))))

    @Test fun batchScaleValueFallsBackToScore() =
        assertEquals("4.5", parseLetterboxd(answer(rating("letterboxd", 9, 90))))

    @Test fun missingOrEmptyLetterboxdIsNull() {
        assertNull(parseLetterboxd(answer(rating("imdb", 7.9, 79))))
        assertNull(parseLetterboxd(answer(rating("letterboxd", null, null))))
        assertNull(parseLetterboxd(JSONObject()))
    }

    @Test fun choiceDecidesWhatShows() {
        assertEquals(listOf("IMDb" to "7.9"), shownRatings("imdb", "7.9", "3.9"))
        assertEquals(listOf(LETTERBOXD to "3.9"), shownRatings("letterboxd", "7.9", "3.9"))
        assertEquals(listOf("IMDb" to "7.9", LETTERBOXD to "3.9"), shownRatings("both", "7.9", "3.9"))
    }

    @Test fun imdbStandsInWhenLetterboxdHasNothing() {
        assertEquals(listOf("IMDb" to "7.9"), shownRatings("letterboxd", "7.9", null))
        assertEquals(listOf("IMDb" to "7.9"), shownRatings("both", "7.9", null))
        assertEquals(emptyList<Pair<String, String>>(), shownRatings("both", null, null))
    }

    @Test fun noRatingIsNothingToSee() {
        for (none in listOf(null, "", " ", "NA", "N/A", "n/a", "-", "0", "0.0", "null", "undefined", "NaN", "Not rated")) {
            assertEquals("$none", null, ratingIn(none))
            assertEquals("$none", emptyList<Pair<String, String>>(), shownRatings("imdb", none, null))
            assertEquals("$none", listOf(LETTERBOXD to "3.9"), shownRatings("both", none, "3.9"))
        }
        for ((sent, shown) in listOf("8.1" to "8.1", "8" to "8", "10" to "10", " 7.9 " to "7.9", "7,9" to "7.9", "8.1/10" to "8.1")) assertEquals(sent, shown, ratingIn(sent))
        assertEquals(null, Meta(org.json.JSONObject("""{"id":"tt1","type":"movie","name":"A","imdbRating":"NA"}""")).rating)
        assertEquals("8.1", Meta(org.json.JSONObject("""{"id":"tt1","type":"movie","name":"A","imdbRating":8.1}""")).rating)
    }
}
