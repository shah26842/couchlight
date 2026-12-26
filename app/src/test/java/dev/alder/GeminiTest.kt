package dev.alder

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class GeminiTest {
    @After fun reset() = Gemini.init(null as android.content.SharedPreferences?)

    private fun answer(vararg parts: JSONObject) = JSONObject().put("candidates", JSONArray().put(JSONObject()
        .put("content", JSONObject().put("parts", JSONArray(parts.toList())))))

    private fun words(text: String) = JSONObject().put("text", text)

    @Test fun readsTheListAndSkipsThoughtsFencesAndRepeats() {
        val list = """[{"title":"Monk","year":2002,"type":"series"},{"title":" Knives Out ","year":2019,"type":"movie"},
            {"title":"Monk","year":2002,"type":"series"},{"title":"","year":1,"type":"movie"}]"""
        val found = Gemini.suggestions(answer(words("[thinking]").put("thought", true), words("```json\n$list\n```")))
        assertEquals(listOf(Gemini.Suggestion("Monk", 2002, false), Gemini.Suggestion("Knives Out", 2019, true)), found)
    }

    @Test fun anAnswerThatIsNoListGivesNothing() {
        assertTrue(Gemini.suggestions(answer(words("I can't help with that."))).isEmpty())
        assertTrue(Gemini.suggestions(JSONObject("""{"promptFeedback":{"blockReason":"OTHER"}}""")).isEmpty())
    }

    @Test fun sendsTheSearchAndNothingElse() {
        val request = JSONObject(Gemini.request("something like \"Ludwig\""))
        assertEquals("something like \"Ludwig\"", request.getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("text"))
        assertEquals(setOf("systemInstruction", "contents", "generationConfig"), request.keys().asSequence().toSet())
    }

    @Test fun aKeyThatCannotBeOneIsRefusedAndNotKept() {
        val prefs = TestPrefs()
        Gemini.init(prefs)
        for (typed in listOf("", "two words", "line\nbreak", "ключ")) {
            val error = runCatching { Gemini.signIn(typed) }.exceptionOrNull()
            assertEquals("API_KEY_INVALID", (error as Gemini.Refused).reason)
        }
        assertFalse(Gemini.isOn)
        prefs.edit().putString("key", "abcd").apply()
        assertTrue(Gemini.isOn)
        Gemini.forget()
        assertFalse(Gemini.isOn)
    }

    @Test fun aTitleGoesToTheAddonsAndADescriptionToGemini() {
        val found = listOf("The Lord of the Rings: The Two Towers", "Breaking Bad")
        assertFalse(describesTitles("breaking bad", found, submitted = true, settled = true))
        assertFalse(describesTitles("lord of the rings", found, submitted = true, settled = true))
        assertTrue(describesTitles("something like Ludwig but funnier", found, submitted = true, settled = false))
        assertTrue(describesTitles("heist films", found, submitted = true, settled = false))
        assertTrue(describesTitles("فیلم دزدی", found, submitted = true, settled = false))
    }

    @Test fun oneWordNeedsAnEmptySearchAndTypingNeedsThreeWords() {
        assertFalse(describesTitles("ludwik", emptyList(), submitted = true, settled = false))
        assertTrue(describesTitles("ludwik", emptyList(), submitted = true, settled = true))
        assertFalse(describesTitles("ludwik", listOf("Ludwig"), submitted = true, settled = true))
        assertFalse(describesTitles("funny heist", emptyList(), submitted = false, settled = true))
        assertTrue(describesTitles("a funny heist", emptyList(), submitted = false, settled = false))
        assertFalse(describesTitles("  ", emptyList(), submitted = true, settled = true))
    }

    private fun film(name: String, date: String) = JSONObject().put("title", name).put("release_date", date)

    @Test fun takesTheRightOneOfSeveralFilmsWithTheSameName() {
        val results = listOf(film("Serenity", "2019-01-24"), film("Serenity", "2005-09-25"), film("Serenity Now", "2005-01-01"))
        assertSame(results[1], matchSuggestion(results, Gemini.Suggestion("Serenity", 2005, true)))
        assertSame(results[0], matchSuggestion(results, Gemini.Suggestion("serenity", 2018, true)))
    }

    @Test fun anotherNameNeedsTheSameYearAndAnUnknownTitleIsLeftOut() {
        val results = listOf(film("Ziemlich beste Freunde", "2011-11-02"))
        assertSame(results[0], matchSuggestion(results, Gemini.Suggestion("The Intouchables", 2011, true)))
        assertNull(matchSuggestion(results, Gemini.Suggestion("The Intouchables", 1995, true)))
        assertNull(matchSuggestion(listOf(film("Serenity", "1950-01-01")), Gemini.Suggestion("Serenity", 2005, true)))
        assertNull(matchSuggestion(emptyList(), Gemini.Suggestion("Serenity", 2005, true)))
    }
}
