package dev.alder

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * Finds titles from a description ("something like Ludwig, but funnier"), with the viewer's own Google AI Studio key.
 * Off until they enter one (Settings › Add-ons). The key stays in this app's private storage, and in the viewer's own
 * database if they have one ([OwnSettings]). It is used only with Google, in a header, so it's in no address or log. Google gets the words of the search and nothing else.
 */
internal object Gemini {
    private const val MODEL = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite"
    private const val ADDRESS = "$MODEL:generateContent"
    private const val KEPT = 7 * 24 * 3600_000L
    private const val PER_KIND = 20 // films, and as many series: a full row of each
    private const val LONGEST_QUERY = 300
    private const val LONGEST_WAIT = 20_000 // ms; it usually takes a few seconds, and Descriptions shows other titles meanwhile
    private const val ASK_AGAIN = 5_000L // a request this slow is often stuck, and a second one overtakes it
    private const val TRIES = 3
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

    // After a refusal that stays for a while (no quota left, a key that Google doesn't accept) searches do without Gemini
    // for some time. One that was only slow or busy is asked again at the next search.
    private class Rest(val failures: Int, val until: Long, val why: Throwable)
    @Volatile private var rest: Rest? = null

    /** Why Gemini is left alone at the moment, or null. */
    val trouble: Throwable? get() = rest?.takeIf { System.currentTimeMillis() < it.until }?.why
    val isReady get() = isOn && trouble == null

    internal fun failed(why: Throwable) {
        if (why !is Refused || passes(why)) return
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

    /** Whether the same request may well work a moment later: Google was busy, or the answer got lost on the way. */
    internal fun passes(why: Throwable): Boolean = when (why) {
        is Refused -> why.reason in setOf("UNAVAILABLE", "INTERNAL", "DEADLINE_EXCEEDED", "500", "503", "504")
        is HttpError -> why.code >= 500 || why.code == 408
        is java.net.UnknownHostException -> false // no internet
        else -> why is IOException || why is org.json.JSONException
    }

    /**
     * Blocks. The titles [query] describes, best first; only those TMDB knows, so each opens and plays like any other.
     * [early] gets the first ones as soon as TMDB has confirmed them.
     */
    fun find(query: String, early: (List<Meta>) -> Unit = {}): List<Meta> {
        val asked = query.trim().take(LONGEST_QUERY)
        answers[asked]?.let { return it }
        return titles(request(asked), early).also { if (it.isNotEmpty()) answers[asked] = it }
    }

    /** Blocks. Films ([movie]) or series that fit [query] too, besides those Gemini has [given]; none when that was all. */
    fun more(query: String, movie: Boolean, given: List<Meta>): List<Meta> {
        val had = given.map { it.id }.toSet()
        return titles(request(query.trim().take(LONGEST_QUERY), given.map { it.name to it.year?.take(4) }, movie)) {}
            .filter { it.type == (if (movie) "movie" else "series") && it.id !in had }
    }

    private fun titles(request: String, early: (List<Meta>) -> Unit): List<Meta> {
        val key = key ?: return emptyList()
        // Asked in the last week: the answer is still on the TV, also when the limit is reached.
        runCatching { suggestions(JSONObject(Http.savedAnswer(ADDRESS, request, KEPT)!!)) }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?.let { return Tmdb.find(it, early) }
        trouble?.let { throw it }
        val answer = try {
            persist(google, LONGEST_WAIT.toLong(), ASK_AGAIN, TRIES, passes = ::passes) {
                checked(Http.post(ADDRESS, request, keep = true, timeoutMs = LONGEST_WAIT, headers = mapOf("x-goog-api-key" to key)))
            }
        } catch (e: InterruptedException) { throw e } catch (e: Exception) { failed(e); throw e }
        rest = null
        return Tmdb.find(suggestions(answer), early)
    }

    private fun checked(text: String): JSONObject {
        val json = JSONObject(text)
        val error = json.optJSONObject("error") ?: return json
        val reason = error.optJSONArray("details").objects().firstNotNullOfOrNull { it.text("reason") }
        throw Refused(reason ?: error.text("status") ?: error.optInt("code").toString())
    }

    /** [given]: the names and years of Gemini's own titles so far, to get other films ([movie]) or series than those. */
    internal fun request(query: String, given: List<Pair<String, String?>> = emptyList(), movie: Boolean = true): String {
        // Names only, a list for each row: twenty of both take Gemini hardly longer than a dozen with every field named.
        val names = JSONObject().put("type", "ARRAY").put("items", JSONObject().put("type", "STRING"))
        val order = JSONArray(listOf("best", "movies", "series"))
        val answer = JSONObject().put("type", "OBJECT")
            .put("properties", JSONObject()
                .put("best", JSONObject().put("type", "STRING").put("enum", JSONArray(listOf("movies", "series"))))
                .put("movies", names).put("series", names))
            .put("required", order).put("propertyOrdering", order)
        fun says(who: String, words: String) = JSONObject().put("role", who).put("parts", JSONArray().put(JSONObject().put("text", words)))
        val talk = JSONArray().put(says("user", query))
        if (given.isNotEmpty()) {
            val list = if (movie) "movies" else "series"
            val before = JSONArray(given.map { (name, year) -> if (year == null) name else "$name ($year)" })
            talk.put(says("model", JSONObject().put("best", list).put("movies", if (movie) before else JSONArray())
                .put("series", if (movie) JSONArray() else before).toString()))
            talk.put(says("user", "Up to $PER_KIND other ${if (movie) "films" else "series"} that fit what I asked for first, best match first. " +
                "None that you have already named, and leave the other list empty. If no more fit, leave both empty."))
        }
        return JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", INSTRUCTION))))
            .put("contents", talk)
            .put("generationConfig", JSONObject().put("responseMimeType", "application/json")
                .put("responseSchema", answer))
            .toString()
    }

    private const val INSTRUCTION = "You are the search of a TV app. The user's message is what a viewer typed or said, in any " +
        "language, perhaps misheard by speech recognition. List the real films (movies) and TV series (series) that fit it, " +
        "each list best match first and up to $PER_KIND titles long. Fill both lists as far as titles really fit, and add none " +
        "that don't. If it describes one particular title, put that first and add only close alternatives. If it asks for " +
        "something like a title, leave that title itself out. If it asks for only films or only series, leave the other list " +
        "empty. In best, name the list with the best match. Write each title's English name as TMDB has it, or its original " +
        "name if it has none, and then the year it first came out in brackets, like this: Knives Out (2019). Never invent a title."

    private val named = Regex("(.*\\S)\\s*\\((\\d{4})[^)]*\\)")

    /** The titles in Gemini's [answer], the list with the best match first. An answer that isn't what we asked for gives none. */
    internal fun suggestions(answer: JSONObject): List<Suggestion> {
        val words = answer.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts").objects()
            .filterNot { it.optBoolean("thought") }.joinToString("") { it.optString("text") }
        val lists = runCatching { JSONObject(words.substring(words.indexOf('{'), words.lastIndexOf('}') + 1)) }.getOrNull() ?: return emptyList()
        return listOf("movies", "series").sortedBy { if (it == lists.optString("best")) 0 else 1 }.flatMap { list ->
            lists.optJSONArray(list).strings().map { it.trim() }.filter { it.isNotEmpty() }.map { title ->
                val (name, year) = named.matchEntire(title)?.destructured ?: return@map Suggestion(title, null, list == "movies")
                Suggestion(name, year.toInt(), list == "movies")
            }.distinct().take(PER_KIND)
        }
    }
}

/**
 * Blocks. What [ask] gives, asked up to [tries] times within [longest] ms: again when there's no answer after [again] ms,
 * with the first request still under way, and after a [pause] when it failed in a way that [passes]. The first answer counts.
 */
internal fun <T> persist(pool: ExecutorService, longest: Long, again: Long, tries: Int, pause: Long = 700, passes: (Throwable) -> Boolean, ask: () -> T): T {
    fun now() = System.nanoTime() / 1_000_000
    val end = now() + longest
    val answers = ExecutorCompletionService<T>(pool)
    val asked = mutableListOf<Future<T>>()
    var failed = 0
    var why: Throwable = IOException("no answer in time")
    try {
        while (true) {
            if (asked.size < tries) asked += answers.submit(Callable { ask() })
            // Until an answer comes, or it's time to ask again.
            do {
                val left = end - now()
                if (left <= 0) throw why
                val answer = answers.poll(if (asked.size < tries) minOf(again, left) else left, TimeUnit.MILLISECONDS) ?: break
                try { return answer.get() } catch (e: ExecutionException) { why = e.cause ?: e }
                if (!passes(why)) throw why
                failed++
            } while (failed < asked.size)
            if (failed == asked.size) {
                if (asked.size == tries) throw why
                Thread.sleep((pause shl (failed - 1)).coerceIn(0, maxOf(0, end - now())))
            }
        }
    } finally {
        asked.forEach { it.cancel(true) }
    }
}

/** How long to do without Gemini after so many refusals ([failures]) in a row: a minute, then twice as long each time, up to half an hour. */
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
