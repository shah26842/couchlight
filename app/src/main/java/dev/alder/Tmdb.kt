package dev.alder

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask

/**
 * Enriches movie and series cast metadata with full cast lists, directors, character names, and headshot photos from TMDB.
 */
object Tmdb {
    private const val KEY = "844dba0bfd8f3a4f3799f6130ef9e335"
    private const val BASE = "https://api.themoviedb.org/3"

    fun knock() { Http.knock("https://image.tmdb.org/", 4); Http.knock(BASE, 2) }
    private val memoryCache = ConcurrentHashMap<String, List<CastMember>>()
    private val creditsCache = ConcurrentHashMap<String, Set<String>>()
    private val similarCache = ConcurrentHashMap<String, List<Meta>>()
    private val languagesCache = ConcurrentHashMap<String, List<Pair<String, String>>>()

    /**
     * The first day a film could be had digitally, on disc or on TV, anywhere; null if TMDB lists none yet.
     * Throws if TMDB didn't answer. Blocks.
     */
    fun digital(imdbId: String): String? {
        if (!imdbId.startsWith("tt")) return null
        val found = JSONObject(Http.get("$BASE/find/$imdbId?api_key=$KEY&external_source=imdb_id"))
        val id = found.optJSONArray("movie_results")?.optJSONObject(0)?.optInt("id")?.takeIf { it > 0 } ?: return null
        return firstAtHome(JSONObject(Http.get("$BASE/movie/$id/release_dates?api_key=$KEY")))
    }

    /** TMDB's release types 4, 5 and 6 are digital, disc and TV; the ones below are cinemas and premieres. */
    internal fun firstAtHome(answer: JSONObject): String? {
        val countries = answer.optJSONArray("results") ?: return null
        return (0 until countries.length()).flatMap { i ->
            val dates = countries.optJSONObject(i)?.optJSONArray("release_dates") ?: JSONArray()
            (0 until dates.length()).mapNotNull { dates.optJSONObject(it) }
        }.filter { it.optInt("type") >= 4 }.map { it.optString("release_date") }.filter { it.length >= 10 }.minOrNull()
    }

    fun cast(imdbId: String, type: String): List<CastMember> {
        if (!imdbId.startsWith("tt")) return emptyList()
        memoryCache[imdbId]?.let { return it }
        return runCatching {
            val findUrl = "$BASE/find/$imdbId?api_key=$KEY&external_source=imdb_id"
            val findJson = JSONObject(Http.get(findUrl, keep = true))
            val isMovie = type != "series"
            val primaryKey = if (isMovie) "movie_results" else "tv_results"
            val fallbackKey = if (isMovie) "tv_results" else "movie_results"
            val target = findJson.optJSONArray(primaryKey)?.optJSONObject(0)
                ?: findJson.optJSONArray(fallbackKey)?.optJSONObject(0)
                ?: return emptyList()
            val tmdbId = target.optInt("id").takeIf { it > 0 } ?: return emptyList()
            val mediaType = if (target.has("title")) "movie" else "tv"
            val creditsUrl = "$BASE/$mediaType/$tmdbId/credits?api_key=$KEY"
            val creditsJson = JSONObject(Http.get(creditsUrl, keep = true))

            val directors = mutableListOf<CastMember>()
            val crewArray = creditsJson.optJSONArray("crew")
            if (crewArray != null) {
                for (i in 0 until crewArray.length()) {
                    val item = crewArray.optJSONObject(i) ?: continue
                    val job = item.optString("job").trim()
                    val isDir = if (isMovie) {
                        job.equals("Director", ignoreCase = true)
                    } else {
                        job.equals("Director", ignoreCase = true) ||
                            job.equals("Series Director", ignoreCase = true) ||
                            job.equals("Creator", ignoreCase = true)
                    }
                    if (isDir) {
                        val name = item.optString("name").trim().takeIf { it.isNotBlank() } ?: continue
                        val profilePath = item.optString("profile_path").trim().takeIf { it.isNotBlank() && it != "null" }
                        val photoUrl = profilePath?.let { "https://image.tmdb.org/t/p/w185$it" }
                        val id = item.optInt("id").takeIf { it > 0 }
                        directors.add(CastMember(name, "Director", photoUrl, role = "director", tmdbId = id))
                    }
                }
            }

            val castArray = creditsJson.optJSONArray("cast") ?: org.json.JSONArray()
            val actors = mutableListOf<CastMember>()
            for (i in 0 until castArray.length()) {
                val item = castArray.optJSONObject(i) ?: continue
                val name = item.optString("name").trim().takeIf { it.isNotBlank() } ?: continue
                val character = item.optString("character").trim().takeIf { it.isNotBlank() && it != "null" }
                val profilePath = item.optString("profile_path").trim().takeIf { it.isNotBlank() && it != "null" }
                val photoUrl = profilePath?.let { "https://image.tmdb.org/t/p/w185$it" }
                val id = item.optInt("id").takeIf { it > 0 }
                actors.add(CastMember(name, character, photoUrl, role = "actor", tmdbId = id))
            }

            val list = (directors.distinctBy { it.name } + actors.distinctBy { it.name })
            list.also { memoryCache[imdbId] = it }
        }.getOrDefault(emptyList())
    }

    /**
     * Resolves credited movie and TV titles for a person from TMDB to filter out search false-positives.
     */
    fun personCredits(personId: Int?, personName: String, isDirector: Boolean): Set<String> {
        val cacheKey = "${personId ?: personName}_$isDirector".lowercase()
        creditsCache[cacheKey]?.let { return it }

        return runCatching {
            val targetId = personId(personId, personName) ?: return emptySet()

            val combinedUrl = "$BASE/person/$targetId/combined_credits?api_key=$KEY"
            val combinedJson = JSONObject(Http.get(combinedUrl, keep = true))
            val set = mutableSetOf<String>()

            if (isDirector) {
                val crew = combinedJson.optJSONArray("crew")
                if (crew != null) {
                    for (i in 0 until crew.length()) {
                        val item = crew.optJSONObject(i) ?: continue
                        val job = item.optString("job")
                        val dept = item.optString("department")
                        if (job.equals("Director", ignoreCase = true) || dept.equals("Directing", ignoreCase = true)) {
                            val title = item.optString("title").ifEmpty { item.optString("name") }.trim().lowercase()
                            if (title.isNotBlank()) set.add(title)
                        }
                    }
                }
            } else {
                val cast = combinedJson.optJSONArray("cast")
                if (cast != null) {
                    for (i in 0 until cast.length()) {
                        val item = cast.optJSONObject(i) ?: continue
                        val title = item.optString("title").ifEmpty { item.optString("name") }.trim().lowercase()
                        if (title.isNotBlank()) set.add(title)
                    }
                }
            }
            set.also { creditsCache[cacheKey] = it }
        }.getOrDefault(emptySet())
    }

    private fun personId(known: Int?, name: String): Int? = known?.takeIf { it > 0 }
        ?: JSONObject(Http.get("$BASE/search/person?api_key=$KEY&query=${android.net.Uri.encode(name)}", keep = true))
            .optJSONArray("results")?.optJSONObject(0)?.optInt("id")?.takeIf { it > 0 }

    private val titlesCache = ConcurrentHashMap<String, List<Credit>>()

    /** What [person] directed or played in, the best known first; empty when TMDB doesn't know or doesn't answer. */
    internal fun personTitles(person: CastMember): List<Credit> {
        if (person.name.isBlank()) return emptyList()
        val cacheKey = "${person.tmdbId ?: person.name}_${person.isDirector}_$language".lowercase()
        titlesCache[cacheKey]?.let { return it }
        val mine = FutureTask { findTitles(person, cacheKey) }
        val task = titlesComing.putIfAbsent(cacheKey, mine) ?: mine // asked for ahead, and then by the viewer
        if (task === mine) try { mine.run() } finally { titlesComing.remove(cacheKey) }
        return task.get()
    }

    private val titlesComing = ConcurrentHashMap<String, FutureTask<List<Credit>>>()

    private fun findTitles(person: CastMember, cacheKey: String): List<Credit> {
        return runCatching {
            val id = personId(person.tmdbId, person.name) ?: return emptyList()
            val found = creditsToShow(JSONObject(Http.get("$BASE/person/$id/combined_credits?api_key=$KEY&language=$language", keep = true)),
                person.isDirector, Library.now().take(10))
            val names = listOf("movie", "tv").associateWith { media -> runCatching { genres(media).toMap() }.getOrDefault(emptyMap()) }
            found.zip(imdbIds(found.map { it.optString("media_type") to it.optInt("id") })).mapNotNull { (t, imdb) ->
                val media = t.optString("media_type")
                imdb?.let { Credit(discoverMeta(t, it, media == "movie", names[media].orEmpty()), t.text("character"), creditDate(t)!!.take(4).toInt()) }
            }.also { if (it.isNotEmpty()) titlesCache[cacheKey] = it }
        }.getOrDefault(emptyList())
    }

    /** The IMDb ids of films and shows ("movie" or "tv", and TMDB's id), in the same order. */
    internal fun imdbIds(titles: List<Pair<String, Int>>, keep: Boolean = true, atOnce: Int = Int.MAX_VALUE): List<String?> = titles.chunked(atOnce).flatMap { some ->
        pool.invokeAll(some.map { (media, id) ->
            java.util.concurrent.Callable {
                runCatching { JSONObject(Http.get("$BASE/$media/$id/external_ids?api_key=$KEY", keep = keep)).text("imdb_id") }.getOrNull()?.takeIf { it.startsWith("tt") }
            }
        }).map { runCatching { it.get() }.getOrNull() }
    }

    /** The films and shows with the most votes and those that are popular now, so many pages of each. Blocks; all of them or an error. */
    internal fun wellKnown(voted: Int, popular: Int): List<WellKnown.Found> {
        val pages = listOf("vote_count" to voted, "popularity" to popular).flatMap { (order, count) ->
            (1..count).flatMap { page -> listOf("movie", "tv").map { media -> media to "$BASE/discover/$media?api_key=$KEY&language=$language&sort_by=$order.desc&page=$page" } }
        }
        return pages.chunked(4).flatMap { some ->
            pool.invokeAll(some.map { (media, url) -> java.util.concurrent.Callable { JSONObject(Http.get(url)).optJSONArray("results").objects().mapNotNull { wellKnownTitle(it, media == "movie") } } })
                .flatMap { it.get() }
        }.distinctBy { it.type to it.number }
    }

    /** How well known one title is, by its IMDb number or TMDB's own; 0 when TMDB doesn't know it or doesn't answer. Blocks. */
    internal fun fame(id: String, type: String): Double = runCatching {
        val movie = type == "movie"
        fun ask(path: String) = JSONObject(Http.get("$BASE/$path", keep = true, timeoutMs = 2_000))
        when {
            id.startsWith("tt") -> ask("find/$id?api_key=$KEY&external_source=imdb_id").optJSONArray(if (movie) "movie_results" else "tv_results")?.optJSONObject(0)
            id.startsWith("tmdb:") -> ask("${if (movie) "movie" else "tv"}/${id.substringAfter(':').toInt()}?api_key=$KEY")
            else -> null
        }?.let(::fameOf) ?: 0.0
    }.getOrDefault(0.0)

    // ---------- Discover: every film and show, by TMDB's discover search ----------

    private val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
    private val language get() = java.util.Locale.getDefault().toLanguageTag()
    /** The TV's country, for "On Netflix" (streaming services differ by country); TMDB is told nothing else. */
    val region: String get() = java.util.Locale.getDefault().country.ifEmpty { "US" }

    /** TMDB's genres for films or shows ("movie" or "tv"), in the TV's language: id to name. */
    fun genres(media: String): List<Pair<Int, String>> =
        JSONObject(Http.get("$BASE/genre/$media/list?api_key=$KEY&language=$language", keep = true))
            .optJSONArray("genres").objects().map { it.optInt("id") to it.optString("name") }

    /** The streaming services TMDB knows in this country, most watched first: id to name. */
    fun services(media: String): List<Pair<Int, String>> =
        JSONObject(Http.get("$BASE/watch/providers/$media?api_key=$KEY&language=$language&watch_region=$region", keep = true))
            .optJSONArray("results").objects()
            .sortedBy { it.optJSONObject("display_priorities")?.optInt(region, 999) ?: it.optInt("display_priority", 999) }
            // Subscriptions only: rental stores and add-on channels ("Apple TV Store", "… Amazon Channel") aren't a place to browse.
            .filterNot { s -> listOf("Store", "Channel", "Amazon Video", "JustWatch").any { it in s.optString("provider_name") } }
            .take(SERVICES).map { it.optInt("provider_id") to it.optString("provider_name") }

    /** TMDB's languages in the TV's language, sorted by name: code to name. */
    fun languages(): List<Pair<String, String>> {
        val tag = language
        languagesCache[tag]?.let { return it }
        return parseLanguages(JSONArray(Http.get("$BASE/configuration/languages?api_key=$KEY&language=$tag", keep = true)))
            .also { languagesCache[tag] = it }
    }

    class Page(val titles: List<Meta>, val total: Int, val last: Boolean)

    /**
     * One page (20 titles) of [query]. Each title gets its IMDb id first (TMDB's external ids, saved on disk), so it
     * opens, plays and goes to My List like any other; titles without one are left out.
     */
    fun discover(query: DiscoverQuery, page: Int, genreNames: Map<Int, String>): Page {
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val answer = JSONObject(Http.get(discoverUrl(query, page, region, language, today, KEY)))
        val found = answer.optJSONArray("results").objects()
        val media = query.media
        // ponytail: one external-ids request per title, 8 at a time, kept on disk; ~20 small requests a page.
        val ids = pool.invokeAll(found.map { t ->
            java.util.concurrent.Callable {
                runCatching {
                    JSONObject(Http.get("$BASE/$media/${t.optInt("id")}/external_ids?api_key=$KEY", keep = true)).text("imdb_id")
                }.getOrNull()?.takeIf { it.startsWith("tt") }
            }
        }).map { runCatching { it.get() }.getOrNull() }
        val titles = found.zip(ids).mapNotNull { (t, imdb) -> imdb?.let { discoverMeta(t, it, query.type == "movie", genreNames) } }
        return Page(titles, answer.optInt("total_results"), page >= answer.optInt("total_pages"))
    }

    /** TMDB couldn't be asked about any of Gemini's titles. */
    class Unreachable(cause: Throwable?) : java.io.IOException("TMDB didn't answer", cause)

    private const val FIRST = 6
    private const val LOOKUP_SECONDS = 10L

    /**
     * The titles behind Gemini's [suggestions], in the same order; one that TMDB doesn't know is left out. [early] gets
     * the first few films and series, what fits on the screen, before the rest is looked up.
     */
    internal fun find(suggestions: List<Gemini.Suggestion>, early: (List<Meta>) -> Unit = {}): List<Meta> {
        val kinds = suggestions.groupBy { it.movie }.values
        val first = confirmed(kinds.flatMap { it.take(FIRST) })
        val rest = kinds.flatMap { it.drop(FIRST) }.ifEmpty { return first }
        if (first.isNotEmpty()) early(first)
        return (first + runCatching { confirmed(rest) }.getOrDefault(emptyList())).distinctBy { it.type to it.id }
    }

    private fun confirmed(suggestions: List<Gemini.Suggestion>): List<Meta> {
        val names = suggestions.map { it.movie }.distinct().associateWith { movie ->
            runCatching { genres(if (movie) "movie" else "tv").toMap() }.getOrDefault(emptyMap())
        }
        val asked = pool.invokeAll(suggestions.map { wanted ->
            java.util.concurrent.Callable {
                val media = if (wanted.movie) "movie" else "tv"
                val words = java.net.URLEncoder.encode(wanted.title, "UTF-8")
                val results = JSONObject(Http.get("$BASE/search/$media?api_key=$KEY&language=$language&query=$words", keep = true))
                    .optJSONArray("results").objects()
                matchSuggestion(results, wanted)?.let { t ->
                    JSONObject(Http.get("$BASE/$media/${t.optInt("id")}/external_ids?api_key=$KEY", keep = true)).text("imdb_id")
                        ?.takeIf { it.startsWith("tt") }?.let { discoverMeta(t, it, wanted.movie, names[wanted.movie].orEmpty()) }
                }
            }
        }, LOOKUP_SECONDS, java.util.concurrent.TimeUnit.SECONDS).map { done -> runCatching { done.get() } } // one slow title doesn't hold up the others
        // Every lookup failing is a lost connection, not a description that fits nothing.
        if (asked.isNotEmpty() && asked.all { it.isFailure }) throw Unreachable(asked.first().exceptionOrNull())
        return asked.mapNotNull { it.getOrNull() }.distinctBy { it.type to it.id }
    }

    private const val SERVICES = 14

    /**
     * Fallback recommendations from TMDB when installed Stremio add-ons do not advertise a `similar` catalog.
     */
    fun similar(imdbId: String, type: String): List<Meta> {
        val number = if (imdbId.startsWith("tmdb:")) imdbId.substringAfter(':').toIntOrNull() else null // as some add-ons name a title
        if (!imdbId.startsWith("tt") && number == null) return emptyList()
        val cacheKey = "${type}_$imdbId"
        similarCache[cacheKey]?.let { return it }
        return runCatching {
            val isMovie = type != "series"
            val (tmdbId, media) = if (number != null) number to (if (isMovie) "movie" else "tv") else {
                val findUrl = "$BASE/find/$imdbId?api_key=$KEY&external_source=imdb_id"
                val findJson = JSONObject(Http.get(findUrl, keep = true))
                val primaryKey = if (isMovie) "movie_results" else "tv_results"
                val fallbackKey = if (isMovie) "tv_results" else "movie_results"
                val target = findJson.optJSONArray(primaryKey)?.optJSONObject(0)
                    ?: findJson.optJSONArray(fallbackKey)?.optJSONObject(0)
                    ?: return emptyList()
                (target.optInt("id").takeIf { it > 0 } ?: return emptyList()) to (if (target.has("title")) "movie" else "tv")
            }
            val recUrl = "$BASE/$media/$tmdbId/recommendations?api_key=$KEY&language=$language&page=1"
            val found = JSONObject(Http.get(recUrl, keep = true)).optJSONArray("results").objects().take(12)
            if (found.isEmpty()) return emptyList()
            val genreNames = runCatching { genres(media).toMap() }.getOrDefault(emptyMap())
            val ids = imdbIds(found.map { media to it.optInt("id") })
            found.zip(ids).mapNotNull { (t, imdb) ->
                imdb?.takeIf { it != imdbId }?.let { discoverMeta(t, it, media == "movie", genreNames) }
            }.also { if (it.isNotEmpty()) similarCache[cacheKey] = it }
        }.getOrDefault(emptyList())
    }

    /** The stills and [posters] of a title without any words in them, the best rated first ([more] are the next ones), and who created it (a show). */
    internal class Extras(val stills: List<String>, val creators: List<String>, val posters: List<String> = emptyList(), val more: List<String> = emptyList())

    /** TMDB's own numbers of titles, by IMDb id, as add-ons send them: one question less for [extras]. */
    private val numbers = ConcurrentHashMap<String, Int>()

    internal fun learn(imdbId: String, number: Int) { if (number > 0 && imdbId.startsWith("tt")) numbers[imdbId] = number }

    internal fun extras(imdbId: String, type: String): Extras? {
        if (!imdbId.startsWith("tt")) return null
        val series = type == "series"
        fun about(id: Any) = answer("$BASE/${if (series) "tv" else "movie"}/$id?api_key=$KEY&append_to_response=images,external_ids&include_image_language=null", offline = false)
        // A film can be asked for by its IMDb id. A number from an add-on may be wrong, so the answer has to be about this title.
        val quick = if (series) numbers[imdbId]?.let(::about)?.takeIf { isAbout(it, imdbId) } else about(imdbId)
        val all = quick ?: answer("$BASE/find/$imdbId?api_key=$KEY&external_source=imdb_id", offline = false)
            ?.optJSONArray(if (series) "tv_results" else "movie_results")?.optJSONObject(0)?.optInt("id")?.takeIf { it > 0 }?.let(::about)
        return all?.let { Extras(stillsIn(it), it.optJSONArray("created_by").objects().mapNotNull { c -> c.text("name") }, postersIn(it), stillsIn(it, STILLS)) }
    }

    // ---------- Titles in the viewer's language: Cinemeta speaks only English ----------

    private const val MONTH_MS = 30L * 24 * 60 * 60 * 1000

    /** Whether Cinemeta's titles need translating: the app speaks something other than English. */
    val translates get() = java.util.Locale.getDefault().language != "en"

    /** Fetches for [offline] reads that found nothing on disk; their own threads, so rows waiting on [pool] don't queue behind. */
    private val warmer = java.util.concurrent.Executors.newFixedThreadPool(2)
    private val warming: MutableSet<String> = java.util.Collections.newSetFromMap(ConcurrentHashMap()) // newKeySet is API 24

    /**
     * TMDB's answer from disk when under a month old, else from the network (and kept). [offline] never waits on the
     * network: it fetches in the background instead, so a title Home drew from disk is translated on its next draw.
     */
    private fun answer(url: String, offline: Boolean): JSONObject? {
        val text = Http.savedAnswer(url, maxAgeMs = MONTH_MS) ?: when {
            !offline -> fetch(url)
            else -> { if (warming.add(url)) warmer.execute { try { fetch(url) } finally { warming.remove(url) } }; null }
        }
        return text?.let { runCatching { JSONObject(it) }.getOrNull() }
    }

    private fun fetch(url: String) = runCatching { Http.get(url, keep = true, timeoutMs = 5_000, strict = true) }.getOrNull()

    /** TMDB's details for a Cinemeta title in the app's language, with its logos in that language. Reads [json] only. */
    private fun details(json: JSONObject, offline: Boolean): Pair<Int, JSONObject>? {
        val series = json.optString("type") == "series"
        val media = if (series) "tv" else "movie"
        val id = json.optInt("moviedb_id").takeIf { it > 0 } ?: run {
            val imdb = json.text("imdb_id") ?: json.text("id")?.takeIf { it.startsWith("tt") } ?: return null
            answer("$BASE/find/$imdb?api_key=$KEY&external_source=imdb_id", offline)
                ?.optJSONArray(if (series) "tv_results" else "movie_results")?.optJSONObject(0)?.optInt("id")?.takeIf { it > 0 }
        } ?: return null
        val url = "$BASE/$media/$id?api_key=$KEY&language=$language&append_to_response=images" +
            "&include_image_language=${language.substringBefore('-')}"
        return answer(url, offline)?.let { id to it }
    }

    /**
     * Cinemeta's English [json], a catalog entry or a title's details, in the app's language: name, description, poster,
     * genres and title logo; [episodes] adds each season's episode names. Changes [json] in place; what TMDB lacks stays.
     */
    fun translate(json: JSONObject, episodes: Boolean = false, offline: Boolean = false) {
        val (id, found) = runCatching { details(json, offline) }.getOrNull() ?: return
        applyTranslation(json, found, language)
        if (!episodes || json.optString("type") != "series") return
        val videos = json.optJSONArray("videos").objects()
        val seasons = videos.map { it.optInt("season") }.filter { it > 0 }.distinct()
        fun season(s: Int) = answer("$BASE/tv/$id/season/$s?api_key=$KEY&language=$language", offline)
        // Disk reads stay on this thread: queued behind TMDB requests on [pool], a saved title would wait on the network.
        val answers = if (offline) seasons.map { it to season(it) }
            else pool.invokeAll(seasons.map { s -> java.util.concurrent.Callable { s to season(s) } }).mapNotNull { runCatching { it.get() }.getOrNull() }
        answers.forEach { (s, a) -> a?.let { applyEpisodes(videos, s, it) } }
    }

    /**
     * [translate] for a catalog's titles at once, without episodes. ponytail: whatever TMDB hasn't answered in [budgetMs]
     * stays English this time; its answer is on disk for the row's next load. A per-card fetch would lift that ceiling.
     */
    fun translateAll(titles: List<JSONObject>, offline: Boolean = false, budgetMs: Long = 3_000) {
        if (titles.isEmpty()) return
        // Disk only: on this thread, so saved rows never wait behind TMDB requests on [pool].
        if (offline) return titles.forEach { json -> runCatching { details(json, true) }.getOrNull()?.let { applyTranslation(json, it.second, language) } }
        // The workers only read; the titles change here, on the caller's thread, once each answer is in.
        val answers = pool.invokeAll(titles.map { java.util.concurrent.Callable { runCatching { details(it, offline) }.getOrNull() } },
            budgetMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        titles.zip(answers).forEach { (json, f) ->
            if (f.isDone && !f.isCancelled) runCatching { f.get() }.getOrNull()?.let { applyTranslation(json, it.second, language) }
        }
    }
}

/** Discover's list from an add-on, only there while such an add-on is installed ([Addon.Catalog.isForYou]). */
const val FOR_YOU = "foryou"

/** Discover's filters: [type] is [FOR_YOU] (an add-on's own list, so none of the filters apply), movie, series or anime; [decade] a year like 2010 (0: before 1970); [year] an exact year; [sort] popular, top or new; [language] an original language code; [alsoGenre] a second genre a title must have too. */
data class DiscoverQuery(val type: String = FOR_YOU, val genre: Int? = null, val decade: Int? = null,
                         val service: Int? = null, val sort: String = "popular", val year: Int? = null,
                         val language: String? = null, val alsoGenre: Int? = null) {
    val media get() = if (type == "movie") "movie" else "tv"
}

/** TMDB's language list as code to name, in the TV's language with English as fallback. */
internal fun parseLanguages(array: JSONArray): List<Pair<String, String>> =
    array.objects().mapNotNull { o ->
        val code = o.optString("iso_639_1").trim()
        val name = o.optString("name").trim().ifEmpty { o.optString("english_name").trim() }
        if (code.isEmpty() || name.isEmpty()) null else code to name
    }.sortedBy { it.second.lowercase() }

/** TMDB's discover search for [q]: films by release date, shows by first air date; anime is Japanese animation. */
internal fun discoverUrl(q: DiscoverQuery, page: Int, region: String, language: String, today: String, key: String): String {
    val movie = q.type == "movie"
    val date = if (movie) "primary_release_date" else "first_air_date"
    val params = linkedMapOf<String, String?>("api_key" to key, "language" to language, "include_adult" to "false", "page" to "$page")
    params["with_genres"] = listOfNotNull(16.takeIf { q.type == "anime" }, q.genre, q.alsoGenre).distinct().joinToString(",").ifEmpty { null }
    params["with_original_language"] = q.language ?: "ja".takeIf { q.type == "anime" }
    when {
        q.year != null -> { params["$date.gte"] = "${q.year}-01-01"; params["$date.lte"] = "${q.year}-12-31" }
        q.decade == 0 -> params["$date.lte"] = "1969-12-31"
        q.decade != null -> { params["$date.gte"] = "${q.decade}-01-01"; params["$date.lte"] = "${q.decade + 9}-12-31" }
    }
    if (q.service != null) { params["with_watch_providers"] = "${q.service}"; params["watch_region"] = region }
    when (q.sort) {
        "top" -> { params["sort_by"] = "vote_average.desc"; params["vote_count.gte"] = "300" }
        "new" -> {
            params["sort_by"] = "$date.desc"; params["vote_count.gte"] = "20"
            val lte = params["$date.lte"]
            if (lte == null || lte > today) params["$date.lte"] = today // not yet out: nothing to play
        }
        else -> params["sort_by"] = "popularity.desc"
    }
    return "https://api.themoviedb.org/3/discover/${q.media}?" +
        params.entries.filter { it.value != null }.joinToString("&") { (k, v) -> "$k=${java.net.URLEncoder.encode(v, "UTF-8")}" }
}

internal const val STILLS = 8 // follow one another on a title's page

/** The pictures large enough for the whole screen, and not so large that a TV has to work on them; without the first [skip]. */
internal fun stillsIn(details: JSONObject, skip: Int = 0): List<String> =
    details.optJSONObject("images")?.optJSONArray("backdrops").objects()
        .filter { it.optInt("width") in 1280..3840 && it.text("iso_639_1") == null }
        .mapNotNull { it.text("file_path") }.drop(skip).take(STILLS).map { "https://image.tmdb.org/t/p/original$it" }

/** Whether TMDB's answer is about the title with this IMDb id. */
internal fun isAbout(details: JSONObject, imdbId: String): Boolean = details.optJSONObject("external_ids")?.text("imdb_id") == imdbId

/** The posters without words. */
internal fun postersIn(details: JSONObject): List<String> =
    details.optJSONObject("images")?.optJSONArray("posters").objects()
        .filter { it.text("iso_639_1") == null }
        .mapNotNull { it.text("file_path") }.map { "https://image.tmdb.org/t/p/original$it" }

/** When a person was in a title: for a show the first episode with them, which can be years after it began. */
internal fun creditDate(credit: JSONObject): String? =
    (credit.text("first_credit_air_date") ?: credit.text("release_date") ?: credit.text("first_air_date"))?.takeIf { Regex("""\d{4}-.*""").matches(it) }

private val asThemselves = Regex("""\b(self|himself|herself|themselves)\b|archive footage|uncredited""", RegexOption.IGNORE_CASE)
private val talk = setOf(10767, 10763, 10764) // talk shows, news and reality

/**
 * The titles in TMDB's credits of a person that they directed or played in, the best known first: no talk shows, no
 * evenings as themselves, nothing that isn't out yet, and nothing so small that hardly anybody has rated it.
 */
internal fun creditsToShow(credits: JSONObject, directs: Boolean, today: String): List<JSONObject> =
    credits.optJSONArray(if (directs) "crew" else "cast").objects()
        .filter { !directs || it.optString("job") in setOf("Director", "Series Director", "Creator") }
        .filter { directs || !asThemselves.containsMatchIn(it.optString("character")) }
        .filter { c -> c.optJSONArray("genre_ids").let { ids -> ids == null || (0 until ids.length()).none { ids.optInt(it) in talk } } }
        .filter { c -> creditDate(c)?.let { it <= today } == true && (c.text("backdrop_path") ?: c.text("poster_path")) != null && c.optInt("vote_count") >= 15 }
        .sortedByDescending { it.optInt("vote_count") }
        .distinctBy { it.optString("media_type") to it.optInt("id") }
        .take(80)

/** A TMDB result as a Stremio meta, under its IMDb id; the meta add-on fills in the logo, runtime and rating. */
internal fun discoverMeta(t: JSONObject, imdb: String, movie: Boolean, genreNames: Map<Int, String>): Meta {
    val image = { path: String?, size: String -> path?.takeIf { it.startsWith("/") }?.let { "https://image.tmdb.org/t/p/$size$it" } }
    val date = t.text(if (movie) "release_date" else "first_air_date")
    return Meta(JSONObject()
        .put("id", imdb).put("type", if (movie) "movie" else "series")
        .put("name", t.text(if (movie) "title" else "name") ?: t.text("original_title") ?: t.text("original_name") ?: imdb)
        .putOpt("poster", image(t.text("poster_path"), "w342"))
        .putOpt("background", image(t.text("backdrop_path"), "w1280"))
        .putOpt("description", t.text("overview"))
        .putOpt("releaseInfo", date?.take(4))
        .put("genres", org.json.JSONArray(t.optJSONArray("genre_ids")?.let { ids -> (0 until ids.length()).mapNotNull { genreNames[ids.optInt(it)] } }.orEmpty())))
}

/**
 * TMDB's details [t] (a film or a show) over Cinemeta's English [json]. TMDB answers an untranslated title with its
 * original one, and 기생충 reads no better than Parasite: then the English name stays.
 */
internal fun applyTranslation(json: JSONObject, t: JSONObject, language: String) {
    val show = !t.has("title")
    val name = t.text(if (show) "name" else "title")
    val original = t.text(if (show) "original_name" else "original_title")
    val translated = name?.takeUnless { it == original && t.optString("original_language") !in setOf(language.substringBefore('-'), "en") }
    val logo = t.optJSONObject("images")?.optJSONArray("logos").objects().firstNotNullOfOrNull { it.text("file_path") }
    if (translated != null && translated != json.text("name")) {
        json.put("name", translated)
        if (logo == null) json.remove("logo") // Cinemeta's logo is the English title as a picture
    }
    logo?.let { json.put("logo", "https://image.tmdb.org/t/p/w500$it") }
    t.text("overview")?.let { json.put("description", it) }
    t.text("poster_path")?.let { json.put("poster", "https://image.tmdb.org/t/p/w342$it") }
    t.optJSONArray("genres").objects().mapNotNull { it.text("name") }.takeIf { it.isNotEmpty() }
        ?.let { json.put("genres", org.json.JSONArray(it)) }
}

/** "Épisode 3": TMDB's stand-in for a name nobody translated; the English one says more. */
private val placeholderEpisode = Regex("""^\S+ \d+$""")

/**
 * TMDB's [season] in the app's language over Cinemeta's episodes ([videos], all seasons). A season numbered differently
 * (anime, split seasons) is left alone: a name on the wrong episode is worse than English.
 */
internal fun applyEpisodes(videos: List<JSONObject>, season: Int, answer: JSONObject) {
    val own = videos.filter { it.optInt("season") == season }
    val theirs = answer.optJSONArray("episodes").objects().associateBy { it.optInt("episode_number") }
    if (own.size != theirs.size) return
    for (v in own) {
        val e = theirs[v.optInt("episode")] ?: continue
        e.text("name")?.takeUnless(placeholderEpisode::matches)?.let { v.put(if (v.has("title")) "title" else "name", it) }
        e.text("overview")?.let { v.put("overview", it) }
    }
}
