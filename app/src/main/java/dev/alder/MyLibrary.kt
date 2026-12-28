package dev.alder

import dev.alder.MainActivity.Item
import org.json.JSONObject
import java.util.Locale

/** Where the viewer is with a title of the library. */
internal enum class Stand(val words: Int, private val rows: Int) {
    GOING(R.string.library_going, 1), NEW(R.string.library_new, 2), WAITING(R.string.library_waiting, 3), WATCHED(R.string.library_watched, 4);

    /** The rows that so many titles stand in: more than the group's own when they would reach too far to the side. */
    fun rowsFor(count: Int): Int = maxOf(rows, ((count + ACROSS - 1) / ACROSS).coerceAtMost(3))

    private companion object { const val ACROSS = 8 }
}

/** A title of the library with what's known about it: [year] and [genres] once its details are in. */
internal class Kept(val entry: JSONObject, val stand: Stand, val added: String, val year: String?, val genres: List<String>) {
    val id: String = entry.optString("_id")
    val movie = entry.optString("type") == "movie"
    val name: String = entry.optString("name")

    /** When something was done with it last: it was watched, or came into the library. */
    val touched: String get() = if (stand == Stand.WAITING) added else entry.optJSONObject("state")?.text("lastWatched") ?: added
}

/** Which titles of the library to show, and in what order. */
internal data class LibraryWish(val movies: Boolean? = null, val genre: String? = null, val decade: Int? = null, val year: Int? = null, val byName: Boolean = false) {
    fun fits(title: Kept) = (movies == null || title.movie == movies) && (genre == null || genre in title.genres) &&
        (year == null || inYear(title.year, year)) && (decade == null || inDecade(title.year, decade))

    /** The titles that fit, in groups from now to then. */
    fun groups(all: List<Kept>): Map<Stand, List<Kept>> = all.filter(::fits)
        .let { list -> if (byName) list.sortedBy { it.name.lowercase() } else list.sortedByDescending { it.touched } }
        .groupBy { it.stand }
}

/** The genres of [all] titles, the most frequent first. */
internal fun genresOf(all: List<Kept>): List<String> = all.flatMap { it.genres }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }

/**
 * What My library shows, and the words that say so. The titles stand in groups: what the viewer is in the middle of, shows
 * that have new episodes, what isn't started, and what is watched.
 */
internal class MyLibrary(private val screen: Screen, private val river: RiverPage, private val make: (Kept) -> Item) {
    private var titles = emptyList<Kept>()
    private var byId = emptyMap<String, Kept>()
    private var wish = LibraryWish()
    private var before: LibraryWish? = null
    private val items = HashMap<String, Item>() // of the titles as they are now

    fun close() { titles = emptyList(); byId = emptyMap(); items.clear(); before = null }

    fun title(id: String): Kept? = byId[id]

    /** Made when it's needed: a library can have well over a thousand titles. */
    fun item(id: String): Item? = byId[id]?.let { title -> items.getOrPut(id) { make(title) } }

    fun show(all: List<Kept>) {
        titles = all
        byId = all.associateBy { it.id }
        items.clear()
        show()
    }

    private fun choices(): Map<String, Choices> {
        val genres = genresOf(titles.filter { wish.movies == null || it.movie == wish.movies })
        val language = Locale.getDefault().language
        return mapOf(
            "kind" to Choices("kind", listOf(R.string.say_both to null, R.string.say_movies to true, R.string.say_shows to false).map { (words, value) -> screen.getString(words) to value }, wish.movies, open = false),
            "genre" to Choices("genre", listOf<Pair<String, Any?>>(screen.getString(R.string.say_any_genre) to null) +
                genres.map { screen.getString(R.string.say_genre, genreInSentence(it, language)) to it }, wish.genre),
            "time" to Choices("time", screen.timeChoices(), wish.decade to wish.year),
            "sort" to Choices("sort", listOf(screen.getString(R.string.say_latest) to false, screen.getString(R.string.say_by_name) to true), wish.byName),
        )
    }

    private fun say() {
        val order = screen.getString(if (wish.genre == null) R.string.say_order_open else R.string.say_order).split(' ') - "sort" + "sort"
        river.say(inOrder(order.joinToString(" "), choices()))
    }

    private fun show(anew: Boolean = false) {
        if (wish.genre != null && titles.isNotEmpty() && titles.none { wish.genre in it.genres } && before == null) wish = wish.copy(genre = null)
        val groups = wish.groups(titles)
        river.none(screen.getString(if (titles.isEmpty()) R.string.list_empty else R.string.library_nothing))
        say()
        river.show(Stand.entries.map { stand -> groups[stand].orEmpty().let { group -> Shoal(screen.getString(stand.words), stand.rowsFor(group.size), group.map { it.id }) } }, anew)
    }

    fun turn(word: String, to: Int) {
        val value = choices()[word]?.options?.getOrNull(to)?.second
        if (before == null) before = wish
        wish = when (word) {
            "kind" -> (value as Boolean?).let { movies -> wish.copy(movies = movies, genre = wish.genre?.takeIf { genre -> titles.any { (movies == null || it.movie == movies) && genre in it.genres } }) }
            "genre" -> wish.copy(genre = value as String?)
            "time" -> (value as Pair<*, *>).let { wish.copy(decade = it.first as Int?, year = it.second as Int?) }
            else -> wish.copy(byName = value as Boolean)
        }
        show(anew = true)
    }

    fun turned(back: Boolean) {
        val was = before ?: return
        before = null
        if (back && was != wish) { wish = was; show(anew = true) }
    }
}
