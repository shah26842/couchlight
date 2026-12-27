package dev.alder

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Finds titles from a description ("something like Ludwig, but funnier"), with the viewer's own Google AI Studio key.
 * Off until they enter one (Settings › Add-ons). The key stays in this app's private storage and goes only to Google,
 * in a header, so it's in no address or log. Google gets the words of the search and nothing else.
 */
internal object Gemini {
    private const val MODEL = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite"
    private const val TITLES = 12
    private const val LONGEST_QUERY = 300
    private const val LONGEST_WAIT = 6_000 // ms; it usually takes two seconds
    private val google = Executors.newCachedThreadPool { Thread(it, "gemini").apply { isDaemon = true } }

    /** Why Google refused, by its own code (API_KEY_INVALID, RESOURCE_EXHAUSTED…). */
    class Refused(val reason: String) : IOException("Gemini: $reason")

    /** A title as Gemini names it, before TMDB has confirmed that it exists. */
    data class Suggestion(val title: String, val year: Int?, val movie: Boolean)

    private var prefs: SharedPreferences? = null
    private val answers = ConcurrentHashMap<String, List<Meta>>() // the same search again costs no request

    fun init(context: Context) = init(context.getSharedPreferences("gemini", Context.MODE_PRIVATE))
    internal fun init(store: SharedPreferences?) { prefs = store }

    val key: String? get() = prefs?.getString("key", null)
    val isOn get() = key != null

    // After a failure (no quota left, a key that Google refuses, no answer) searches do without Gemini for a while, instead
    // of waiting on it every time.
    private class Rest(val failures: Int, val until: Long, val why: Throwable)
    @Volatile private var rest: Rest? = null

    /** Why Gemini is left alone at the moment, or null. */
    val trouble: Throwable? get() = rest?.takeIf { System.currentTimeMillis() < it.until }?.why
    val isReady get() = isOn && trouble == null

    internal fun failed(why: Throwable) {
        val failures = (rest?.failures ?: 0) + 1
        rest = Rest(failures, System.currentTimeMillis() + restMinutes(failures) * 60_000L, why)
    }

    fun forget() {
        rest = null
        prefs?.edit()?.remove("key")?.apply()
        answers.clear()
    }

    /** Blocks. Keeps [typed] once Google accepts it, else throws; asking about the model uses up no requests. */
    fun signIn(typed: String) {
        // A key is plain ASCII without spaces; anything else can't even be sent as a header.
        if (typed.isEmpty() || typed.any { it !in '!'..'~' }) throw Refused("API_KEY_INVALID")
        checked(Http.get(MODEL, headers = mapOf("x-goog-api-key" to typed)))
        rest = null
        prefs?.edit()?.putString("key", typed)?.apply()
    }

    /** Blocks. The titles [query] describes, best first; only those TMDB knows, so each opens and plays like any other. */
    fun find(query: String): List<Meta> {
        val asked = query.trim().take(LONGEST_QUERY)
        answers[asked]?.let { return it }
        val key = key ?: return emptyList()
        trouble?.let { throw it }
        val answer = try {
            val call = google.submit<JSONObject> { checked(Http.post("$MODEL:generateContent", request(asked), timeoutMs = LONGEST_WAIT, headers = mapOf("x-goog-api-key" to key))) }
            try { call.get(LONGEST_WAIT.toLong(), TimeUnit.MILLISECONDS) } catch (e: ExecutionException) { throw e.cause ?: e } catch (e: TimeoutException) {
                call.cancel(true)
                throw IOException("Gemini took too long", e)
            }
        } catch (e: InterruptedException) { throw e } catch (e: Exception) { failed(e); throw e }
        rest = null
        return Tmdb.find(suggestions(answer)).also { if (it.isNotEmpty()) answers[asked] = it }
    }

    private fun checked(text: String): JSONObject {
        val json = JSONObject(text)
        val error = json.optJSONObject("error") ?: return json
        val reason = error.optJSONArray("details").objects().firstNotNullOfOrNull { it.text("reason") }
        throw Refused(reason ?: error.text("status") ?: error.optInt("code").toString())
    }

    internal fun request(query: String): String {
        val title = JSONObject().put("type", "OBJECT")
            .put("properties", JSONObject()
                .put("title", JSONObject().put("type", "STRING"))
                .put("year", JSONObject().put("type", "INTEGER"))
                .put("type", JSONObject().put("type", "STRING").put("enum", JSONArray(listOf("movie", "series")))))
            .put("required", JSONArray(listOf("title", "year", "type")))
        return JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", INSTRUCTION))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", query)))))
            .put("generationConfig", JSONObject().put("responseMimeType", "application/json")
                .put("responseSchema", JSONObject().put("type", "ARRAY").put("items", title)))
            .toString()
    }

    private const val INSTRUCTION = "You are the search of a TV app. The user's message is what a viewer typed or said, in any " +
        "language, perhaps misheard by speech recognition. List the real films and TV series that fit it, best match first, " +
        "$TITLES at most. If it describes one particular title, put that first and add only close alternatives. If it asks for " +
        "something like a title, leave that title itself out. If it asks for only films or only series, list only those. " +
        "Give each title's English name as TMDB has it, or its original name if it has none, and the year it first came out. " +
        "Never invent a title."

    /** The titles in Gemini's [answer]. An answer that isn't the list we asked for gives none. */
    internal fun suggestions(answer: JSONObject): List<Suggestion> {
        val words = answer.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts").objects()
            .filterNot { it.optBoolean("thought") }.joinToString("") { it.optString("text") }
        val list = runCatching { JSONArray(words.substring(words.indexOf('['), words.lastIndexOf(']') + 1)) }.getOrNull()
        return list.objects().mapNotNull { o ->
            o.text("title")?.trim()?.takeIf { it.isNotEmpty() }?.let { title ->
                Suggestion(title, o.optInt("year").takeIf { it > 1800 }, o.optString("type") != "series")
            }
        }.distinct().take(TITLES)
    }
}

/** How long to do without Gemini after so many [failures] in a row: a minute, then twice as long each time, up to half an hour. */
internal fun restMinutes(failures: Int) = minOf(30, 1 shl (failures - 1).coerceIn(0, 5))

/**
 * Whether [query] reads as a description to give to Gemini: some words that no found title carries. A [submitted]
 * search (spoken, or entered with OK) needs two of them, or one that found nothing at all once every add-on has
 * [settled]. While someone is still typing it takes three, so half a title isn't sent.
 */
internal fun describesTitles(query: String, found: List<String>, submitted: Boolean, settled: Boolean): Boolean {
    val words = query.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
    return when {
        words == 0 || found.any { namesTitle(query, it) } -> false
        submitted -> words >= 2 || (settled && found.isEmpty())
        else -> words >= 3
    }
}

/** TMDB's search result that is [wanted]: the same name, then the nearest year; without the name, only the same year or one off. */
internal fun matchSuggestion(results: List<JSONObject>, wanted: Gemini.Suggestion): JSONObject? {
    fun plain(s: String?) = s.orEmpty().lowercase(java.util.Locale.ROOT).filter { it.isLetterOrDigit() }
    fun yearsOff(t: JSONObject): Int {
        val year = t.text(if (wanted.movie) "release_date" else "first_air_date")?.take(4)?.toIntOrNull()
        return if (year == null || wanted.year == null) 2 else kotlin.math.abs(year - wanted.year)
    }
    val named = results.filter { t ->
        listOf("title", "name", "original_title", "original_name").any { plain(t.text(it)) == plain(wanted.title) && plain(wanted.title).isNotEmpty() }
    }
    return named.minByOrNull(::yearsOff)?.takeIf { yearsOff(it) <= 3 } ?: results.firstOrNull { yearsOff(it) <= 1 }
}
