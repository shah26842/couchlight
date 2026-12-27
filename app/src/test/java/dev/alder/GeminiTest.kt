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

    @Test fun readsBothListsAndSkipsThoughtsFencesAndRepeats() {
        val lists = """{"best":"series","movies":[" Knives Out (2019) ","1917 (2019)",""],"series":["Monk (2002)","Monk (2002)","Ludwig (2024–)","Psych"]}"""
        val found = Gemini.suggestions(answer(words("{thinking}").put("thought", true), words("```json\n$lists\n```")))
        assertEquals(listOf(Gemini.Suggestion("Monk", 2002, false), Gemini.Suggestion("Ludwig", 2024, false), Gemini.Suggestion("Psych", null, false),
            Gemini.Suggestion("Knives Out", 2019, true), Gemini.Suggestion("1917", 2019, true)), found)
    }

    @Test fun takesAFullRowOfEach() {
        fun list(name: String) = JSONArray((1..30).map { "$name $it (2001)" })
        val found = Gemini.suggestions(answer(words(JSONObject().put("best", "movies").put("movies", list("Film")).put("series", list("Show")).toString())))
        assertEquals(20, found.count { it.movie })
        assertEquals(20, found.count { !it.movie })
        assertTrue(found.first().movie)
    }

    private val pool = java.util.concurrent.Executors.newCachedThreadPool()

    /** Asks [answers] in turn; each gives its answer or its failure. Returns what came, and how often it was asked. */
    private fun ask(vararg answers: () -> String, longest: Long = 3_000): Pair<Result<String>, Int> {
        val asked = java.util.concurrent.atomic.AtomicInteger()
        val got = runCatching { persist(pool, longest, again = 80, tries = 3, pause = 5, passes = Gemini::passes) { answers[asked.getAndIncrement()]() } }
        return got to asked.get()
    }

    private fun slow(): String { Thread.sleep(2_000); return "late" }
    private fun busy(): String = throw Gemini.Refused("UNAVAILABLE")

    @Test fun asksAgainWhenGeminiIsBusyOrSlow() {
        assertEquals("titles" to 1, ask({ "titles" }).let { it.first.getOrNull() to it.second })
        assertEquals("titles" to 3, ask(::busy, { throw HttpError(502) }, { "titles" }).let { it.first.getOrNull() to it.second })
        assertEquals("titles" to 2, ask(::slow, { "titles" }).let { it.first.getOrNull() to it.second })
        assertEquals("titles" to 3, ask(::slow, ::busy, { "titles" }).let { it.first.getOrNull() to it.second })
    }

    @Test fun givesUpInTheEndAndAtOnceWhenAskingAgainIsNoUse() {
        val (busy, times) = ask(::busy, ::busy, ::busy)
        assertEquals("UNAVAILABLE", (busy.exceptionOrNull() as Gemini.Refused).reason)
        assertEquals(3, times)
        val (limit, once) = ask({ throw Gemini.Refused("RESOURCE_EXHAUSTED") }, { "titles" })
        assertEquals("RESOURCE_EXHAUSTED", (limit.exceptionOrNull() as Gemini.Refused).reason)
        assertEquals(1, once)
        assertEquals(1, ask({ throw java.net.UnknownHostException() }, { "titles" }).second)
        val before = System.nanoTime()
        assertTrue(ask(::slow, ::slow, ::slow, longest = 400).first.exceptionOrNull() is java.io.IOException)
        assertTrue((System.nanoTime() - before) / 1_000_000 < 1_500)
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

    @Test fun asksForOtherTitlesThanItsOwnSoFar() {
        val request = JSONObject(Gemini.request("something like Ludwig", listOf("Monk" to "2002", "Psych" to null), movie = false))
        val talk = request.getJSONArray("contents")
        fun said(i: Int) = talk.getJSONObject(i).getJSONArray("parts").getJSONObject(0).getString("text")
        assertEquals(listOf("user", "model", "user"), (0 until talk.length()).map { talk.getJSONObject(it).getString("role") })
        assertEquals("something like Ludwig", said(0))
        val before = JSONObject(said(1))
        assertEquals("""["Monk (2002)","Psych"]""", before.getJSONArray("series").toString())
        assertEquals(0, before.getJSONArray("movies").length())
        assertTrue(said(2).contains("other series"))
        assertFalse(said(2).contains("films"))
        // The same words and titles make the same request, so the answer kept on the TV is found again.
        assertEquals(request.toString(), Gemini.request("something like Ludwig", listOf("Monk" to "2002", "Psych" to null), movie = false))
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
