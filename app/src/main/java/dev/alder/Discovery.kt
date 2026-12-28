package dev.alder

import android.content.Context
import dev.alder.MainActivity.Item
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** A word of a sentence with what each of its choices stands for. A [value] that's none of them counts as the first. */
internal class Choices(private val id: String, val options: List<Pair<String, Any?>>, value: Any?, private val open: Boolean = true) {
    private val at = options.indexOfFirst { it.second == value }.coerceAtLeast(0)
    val word get() = Word(id, options.map { it.first }, at, if (open) 0 else -1)
}

/** The words in the order that the language wants ([order] names all there may be); one that there's no word for is left out. */
internal fun inOrder(order: String, words: Map<String, Choices>): List<Word> = order.split(' ').mapNotNull { words[it]?.word }

/** The times to choose from, as a decade and a year: any, this year, each one back to 2020, whole decades, and all before 1970 (0). */
internal fun timesUntil(year: Int): List<Pair<Int?, Int?>> =
    listOf<Pair<Int?, Int?>>(null to null) + (year downTo 2020).map { null to it } + (2020 downTo 1970 step 10).map { it to null } + (0 to null)

/** A genre as it's written within a sentence. */
internal fun genreInSentence(name: String, language: String): String = name.removeSuffix(" Movie").split(' ').joinToString(" ") { word ->
    if (language == "de" || word.length > 1 && word == word.uppercase()) word else word.lowercase()
}

private val WELL_KNOWN = listOf("en", "ko", "ja", "es", "fr", "de", "it", "hi", "zh", "fa", "tr", "pt", "ar", "ru", "sv", "da", "no", "pl", "nl", "th")

/** The languages of films: the viewer's [own] first, then those with the most of them, then the others. */
internal fun languagesInOrder(all: List<Pair<String, String>>, own: String): List<Pair<String, String>> {
    val first = (listOf(own) + WELL_KNOWN).distinct()
    val (known, others) = all.filter { it.first != "xx" }.partition { it.first in first }
    return known.sortedBy { first.indexOf(it.first) } + others
}

internal fun Context.timeChoices(): List<Pair<String, Any?>> {
    val now = Calendar.getInstance().get(Calendar.YEAR)
    return timesUntil(now).map { time ->
        val (decade, year) = time
        when {
            year == now -> getString(R.string.say_this_year)
            year != null -> getString(R.string.say_year, "$year")
            decade == null -> getString(R.string.say_any_year)
            decade == 0 -> getString(R.string.say_before, "1970")
            else -> getString(R.string.say_decade, "$decade")
        } to time
    }
}

/** What Discover needs of the screen it is on. */
internal interface DiscoverHost {
    fun item(meta: Meta): Item

    /** The page has something for the remote. */
    fun ready()

    /** Nothing came for the words there are; null takes the message away again. */
    fun trouble(error: Throwable?, again: () -> Unit)
}

/**
 * What Discover shows, and the words that say so: every film and show that TMDB knows, by its kind, genre, time, streaming
 * service and language, or a list of the viewer's own when an add-on brings one. The words are kept for each profile.
 */
internal class Discovery(private val screen: Screen, private val profile: Profile, private val wall: WallPage, private val host: DiscoverHost) {
    private class Lists(val genres: List<Pair<Int, String>>, val services: List<Pair<Int, String>>, val languages: List<Pair<String, String>>)

    /** The titles there are for a choice of words, as far as they were asked for. */
    private class Found(val at: Long) {
        val items = ArrayList<Item>()
        val ids = HashSet<String>()
        var next = 1
        var whole = false
        var asking = false
        var place = 0 // of the remote in them
    }

    private var query: DiscoverQuery? = null
    private var picked = DiscoverQuery(type = "movie") // the last one that wasn't the viewer's own list
    private var own = false // an add-on has a list for the viewer
    private var before: DiscoverQuery? = null // while a word is open
    private val lists = ConcurrentHashMap<String, Lists>()
    private val found = HashMap<DiscoverQuery, Found>()
    private var shown: DiscoverQuery? = null
    private var visit = 0 // to the page; 0 or less when it's closed
    private var visits = 0

    // ---------- the page opens and closes ----------

    fun open(addonsAsked: Boolean = false) {
        val mine = ++visits
        visit = mine
        val saved = Stremio.savedAddons(profile.authKey)
        // The first page after signing in: the add-ons aren't known yet, and they decide what Discover opens on.
        if (saved == null && !addonsAsked) return screen.background({ Stremio.addons(profile.authKey) }) { if (visit == mine) open(addonsAsked = true) }
        own = saved?.forYouList() != null
        val last = query ?: remembered()
        if (last.type != FOR_YOU) picked = last
        query = if (last.type == FOR_YOU && !own) picked else last
        before = null
        shown = null
        found.entries.removeAll { (query, titles) -> query.type == FOR_YOU || now() - titles.at > KEPT_MS }
        say()
        host.ready()
        load()
        for (media in listOf("movie", "tv")) if (!lists.containsKey(media)) screen.background({ listsOf(media) }) { if (visit == mine) say() }
    }

    fun close() {
        keepPlace()
        visit = 0
        shown = null
        before = null
        wall.removeCallbacks(ask)
    }

    private fun now() = android.os.SystemClock.elapsedRealtime()

    // ---------- the words ----------

    private fun listsOf(media: String): Lists = lists[media] ?: Lists(Tmdb.genres(media), runCatching { Tmdb.services(media) }.getOrDefault(emptyList()),
        runCatching { Tmdb.languages() }.getOrDefault(emptyList())).also { lists[media] = it }

    private fun choices(q: DiscoverQuery): Map<String, Choices> {
        val sorts = listOfNotNull((R.string.say_mine to FOR_YOU).takeIf { own }, R.string.say_popular to "popular", R.string.say_best to "top", R.string.say_newest to "new")
            .map { (words, value) -> screen.getString(words) to value }
        val sort = Choices("sort", sorts, if (q.type == FOR_YOU) FOR_YOU else q.sort, open = false)
        if (q.type == FOR_YOU) return mapOf("sort" to sort) // a list with an order of its own: there's nothing to choose
        val language = Locale.getDefault().language
        val lists = lists[q.media]
        fun <T> any(words: Int, all: List<Pair<T, String>>, name: (T, String) -> String) =
            listOf<Pair<String, Any?>>(screen.getString(words) to null) + all.map { (id, text) -> name(id, text) to id }
        val genres = lists?.genres.orEmpty().filter { q.type != "anime" || it.first != ANIMATION }
        return listOfNotNull(
            "sort" to sort,
            "kind" to Choices("kind", listOf(R.string.say_movies to "movie", R.string.say_shows to "series", R.string.say_anime to "anime").map { (words, value) -> screen.getString(words) to value }, q.type, open = false),
            "genre" to Choices("genre", any(R.string.say_any_genre, genres) { _, name -> screen.getString(R.string.say_genre, genreInSentence(name, language)) }, q.genre),
            "time" to Choices("time", screen.timeChoices(), q.decade to q.year),
            ("service" to Choices("service", any(R.string.say_any_service, lists?.services.orEmpty()) { _, name -> screen.getString(R.string.say_service, name) }, q.service)).takeIf { lists == null || lists.services.isNotEmpty() },
            ("language" to Choices("language", any(R.string.say_any_language, languagesInOrder(lists?.languages.orEmpty(), language)) { code, name ->
                screen.getString(R.string.say_language, Locale(code).displayLanguage.takeIf { it.isNotEmpty() && !it.equals(code, true) } ?: name)
            }, q.language)).takeIf { lists == null || lists.languages.isNotEmpty() },
        ).toMap()
    }

    private fun say() {
        val q = query ?: return
        wall.say(inOrder(screen.getString(if (q.genre == null) R.string.say_order_open else R.string.say_order), choices(q)))
    }

    /** The [word] stands at another choice. The titles follow once it stays there. */
    fun turn(word: String, to: Int) {
        val q = query ?: return
        val value = choices(q)[word]?.options?.getOrNull(to)?.second
        if (before == null) { before = q; keepPlace() }
        val base = if (q.type == FOR_YOU) picked else q
        val next = when (word) {
            "sort" -> if (value == FOR_YOU) DiscoverQuery(FOR_YOU) else base.copy(sort = value as String)
            "kind" -> {
                // A film's genre or service stays with shows if they have it too.
                val there = lists[DiscoverQuery(value as String).media]
                base.copy(type = value, genre = base.genre?.takeIf { id -> there?.genres?.any { it.first == id } == true && (value != "anime" || id != ANIMATION) },
                    service = base.service?.takeIf { id -> there?.services?.any { it.first == id } == true })
            }
            "genre" -> base.copy(genre = value as Int?)
            "time" -> (value as Pair<*, *>?).let { base.copy(decade = it?.first as Int?, year = it?.second as Int?) }
            "service" -> base.copy(service = value as Int?)
            else -> base.copy(language = value as String?)
        }
        to(next)
    }

    /** The open word is closed: as it is now, or [back] to what it was. */
    fun turned(back: Boolean) {
        val was = before ?: return
        before = null
        if (back) return to(was)
        query?.let(::remember)
    }

    private fun to(next: DiscoverQuery) {
        if (next == query) return
        query = next
        if (next.type != FOR_YOU) picked = next
        say()
        load()
    }

    // ---------- the titles ----------

    /** Shows what's there for the words, or asks for it once they have stayed the same for a moment. */
    private fun load() {
        val q = query ?: return
        wall.removeCallbacks(ask)
        val titles = found[q]
        if (titles != null && (titles.items.isNotEmpty() || titles.whole)) { host.trouble(null) {}; return show(q, titles) }
        wall.waiting = true
        wall.postDelayed(ask, if (before == null) 0L else REST_MS)
    }

    private val ask = Runnable { more() }

    private fun keepPlace() { shown?.let { found[it] }?.place = wall.chosen }

    private fun show(q: DiscoverQuery, titles: Found) {
        if (shown == q) return wall.add(titles.items.toList(), titles.whole)
        shown = q
        wall.none(screen.getString(R.string.discover_nothing))
        wall.show(titles.items.toList(), titles.whole, if (before == null) titles.place else 0)
        host.ready()
    }

    /** Asks for the next titles that go with the words. */
    fun more() {
        val q = query ?: return
        val titles = found.getOrPut(q) { Found(now()) }
        if (titles.asking || titles.whole || visit <= 0) return
        titles.asking = true
        val mine = visit
        val next = titles.next
        val notForMe = Library.savedNotForMe(screen, profile.id)
        screen.background({
            if (q.type == FOR_YOU) forYou(notForMe)
            else Tmdb.discover(q, next, runCatching { listsOf(q.media).genres.toMap() }.getOrDefault(emptyMap()))
        }) { answer ->
            titles.asking = false
            answer.fold({ page ->
                titles.next++
                titles.whole = page.last
                titles.items += page.titles.filter { titles.ids.add(it.id) }.map(host::item)
            }) { FailureLog.record(FailureLog.Operation.CATALOG, failureOf(it)) }
            if (visit != mine || query != q) return@background
            val error = answer.exceptionOrNull()
            if (error != null) {
                if (titles.items.isEmpty()) { // those there are now don't go with the words
                    shown = null
                    wall.none("")
                    wall.show(emptyList(), whole = true)
                    host.trouble(error, ::more)
                }
                return@background
            }
            host.trouble(null) {}
            // Too few to fill a row, and there are more.
            if (titles.items.size < WallPage.COLUMNS && !titles.whole) more() else show(q, titles)
        }
    }

    private fun List<Addon>.forYouList() = flatMap { it.catalogs }.firstOrNull { it.isForYou && it.required.isNotEmpty() }

    /** An add-on's whole "For you" list in its own order: films and shows together. */
    private fun forYou(notForMe: Set<String>): Tmdb.Page {
        val list = Stremio.addons(profile.authKey).forYouList()
        val titles = list?.addon?.catalog(list, null as String?).orEmpty().filterNot { it.id in notForMe }
        return Tmdb.Page(titles, titles.size, last = true)
    }

    // ---------- kept for the next time ----------

    private val store get() = screen.getSharedPreferences("home", Context.MODE_PRIVATE)
    private val key = "discover:${profile.id}"

    private fun remember(q: DiscoverQuery) = store.edit().putString(key, JSONObject()
        .put("type", q.type).putOpt("genre", q.genre).putOpt("decade", q.decade).putOpt("year", q.year)
        .putOpt("service", q.service).put("sort", q.sort).putOpt("language", q.language).toString()).apply()

    private fun remembered(): DiscoverQuery = runCatching { JSONObject(store.getString(key, null) ?: return DiscoverQuery()) }.getOrNull()?.let { j ->
        DiscoverQuery(j.optString("type").takeIf { it in setOf(FOR_YOU, "movie", "series", "anime") } ?: FOR_YOU, j.optInt("genre").takeIf { it > 0 },
            j.optInt("decade", -1).takeIf { it >= 0 }, j.optInt("service").takeIf { it > 0 }, j.optString("sort", "popular"),
            j.optInt("year").takeIf { it > 0 }, j.optString("language").takeIf { it.isNotBlank() })
    } ?: DiscoverQuery()

    private companion object {
        const val REST_MS = 350L // how long a word stays the same before its titles are asked for
        const val KEPT_MS = 30 * 60_000L
        const val ANIMATION = 16 // TMDB's: every anime has it, so there it's no genre to choose
    }
}
