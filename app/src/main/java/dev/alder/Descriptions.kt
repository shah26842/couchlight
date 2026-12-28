package dev.alder

import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * The titles that fit a description. Gemini finds them when it can. Without it (no key, no quota left, no answer) the
 * search still leads somewhere: to titles like the one that's named in it, or of the genre it asks for.
 */
internal object Descriptions {
    /** [trouble]: why Gemini didn't answer, when it should have. [byGemini]: the titles are its own, so it can find more. */
    class Answer(val titles: List<Meta>, val trouble: Throwable?, val byGemini: Boolean = false)

    private const val SOON = 8_000L
    private val asking = Executors.newCachedThreadPool { Thread(it, "description").apply { isDaemon = true } }

    /**
     * Blocks. [addons]: whichever of them can search look for a title that's named. [watched]: the viewer's own titles,
     * the latest first; a name that several titles share means theirs.
     * [early] gets titles to show before the answer is complete: Gemini's first ones, or the closest while it takes long.
     */
    fun answer(query: String, addons: List<Addon>, watched: List<Meta>, early: (titles: List<Meta>, gemini: Boolean) -> Unit): Answer {
        val closest by lazy { closest(query, addons, watched) }
        if (!Gemini.isOn) return Answer(closest, null)
        var came = false // Gemini's own titles: the closest ones don't take their place any more
        val gemini = asking.submit<List<Meta>> { Gemini.find(query) { synchronized(this) { came = true; early(it, true) } } }
        val found = runCatching {
            try { gemini.get(SOON, TimeUnit.MILLISECONDS) } catch (e: TimeoutException) {
                val meanwhile = closest
                synchronized(this) { if (!came && meanwhile.isNotEmpty()) early(meanwhile, false) }
                gemini.get()
            }
        }
        found.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return Answer(it, null, byGemini = true) }
        return Answer(closest, found.exceptionOrNull()?.let { if (it is ExecutionException) it.cause ?: it else it })
    }

    private fun closest(query: String, addons: List<Addon>, watched: List<Meta>): List<Meta> {
        val kinds = kindsIn(query) ?: listOf("movie", "series")
        val thisYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val named = titlesNamed(query).firstNotNullOfOrNull { words ->
            meantTitle(words, watched, thisYear, kinds) ?: namedTitle(words, addons, WellKnown.titles, thisYear, kinds)
        }
        val like = named?.takeIf { it.type in kinds }?.let { Tmdb.similar(it.id, it.type) }.orEmpty()
        // Similar titles are of the same kind; the other kind goes by genre: the one asked for, with that of the title.
        val genres = named?.let { t -> runCatching { addons.meta(t.type, t.id)?.genres }.getOrNull() }.orEmpty().joinToString(" ")
        val byGenre = kinds.filter { kind -> like.none { it.type == kind } }.flatMap { kind ->
            runCatching {
                val names = Tmdb.genres(if (kind == "movie") "movie" else "tv")
                val (first, second) = (genresIn(query, names) + genresIn(genres, names)).distinct().let { it.getOrNull(0) to it.getOrNull(1) }
                fun top(also: Int?) = Tmdb.discover(DiscoverQuery(type = kind, genre = first, alsoGenre = also, sort = "top"), 1, names.toMap()).titles
                if (first == null) emptyList() else if (second == null) top(null) else top(second).let { if (it.size >= ENOUGH) it else (it + top(null)).distinctBy(Meta::id) }
            }.getOrDefault(emptyList())
        }
        return like + byGenre.filterNot { it.id == named?.id }
    }

    private const val ENOUGH = 6
}

/**
 * The title that [words] name, from the first of the [addons] that finds one. The [wellKnown] ones count too: they're
 * there also when no add-on can search, and before a slow one is asked. Blocks.
 */
internal fun namedTitle(
    words: String, addons: List<Addon>, wellKnown: List<Meta>, thisYear: Int, kinds: List<String> = emptyList(), pace: Pace = Pace.ofAddons, search: (Addon) -> List<Meta> = { it.search(words) },
): Meta? {
    val able = addons.filter { it.searches }.associateBy { it.transportUrl }
    val quick = pace.toAsk(able.keys.toList())
    fun ask(urls: Collection<String>) = urls.firstNotNullOfOrNull { url ->
        val found = runCatching { pace.timed(url) { search(able.getValue(url)) } }.getOrDefault(emptyList())
        if (meantTitle(words, found, thisYear) == null) null else meantTitle(words, withoutTwins(found + wellKnown), thisYear, kinds)
    }
    return ask(quick) ?: meantTitle(words, wellKnown, thisYear, kinds) ?: ask(able.keys - quick.toSet())
}

/**
 * The one of [titles] that [words] name: the longest name they begin with, and of several with that name one of the
 * [kinds] asked for, the best known, or else the newest that's out.
 */
internal fun meantTitle(
    words: String, titles: List<Meta>, thisYear: Int, kinds: List<String> = emptyList(), fame: (Meta) -> Double = WellKnown::fame,
): Meta? = titles.filter { startsWithTitle(words, it.name) }
    .maxWithOrNull(compareBy<Meta> { it.name.length }.thenBy { it.type in kinds }.thenBy(fame).thenBy { m -> m.year?.take(4)?.toIntOrNull()?.takeIf { it <= thisYear } ?: 0 })

private val before = Regex("(?i)(?<![\\p{L}\\p{N}])(?:like|as|of|loved|liked|como|encantó|adorei|comme|que|adoré|wie|bei|von|fand|come|di|adorato|مثل|أحببت|بجودة|أجواء) ")
private val after = Regex("(?i)[,.;?!،؟]| (?:but|only|with|and|as|pero|mas|mais|aber|nur|toll|ma|et|y|e|und|لكن) ")

/** What follows a word such as "like" in [query], up to the next "but" or comma: the places where a title may be named. */
internal fun titlesNamed(query: String): List<String> = before.findAll(query).map { found ->
    query.substring(found.range.last + 1).let { rest -> rest.substring(0, after.find(rest)?.range?.first ?: rest.length) }.trim().removeSurrounding("\"")
}.filter { it.length >= 2 && it.lowercase() !in NOT_TITLES }.distinct().toList()

private val NOT_TITLES = setOf("that", "this", "it", "me", "those", "these", "a", "the", "good", "short", "well")

/** Whether [words] begin with the whole name [title]. */
internal fun startsWithTitle(words: String, title: String): Boolean {
    fun plain(s: String) = " " + s.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }.joinToString(" ") + " "
    return title.any { it.isLetterOrDigit() } && plain(java.text.Normalizer.normalize(words, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), ""))
        .startsWith(plain(java.text.Normalizer.normalize(title, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")))
}

private fun wordsOf(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.isNotEmpty() }

private val MOVIE_WORDS = setOf("movie", "movies", "film", "films", "película", "películas", "filme", "filmes", "filmen", "फ़िल्म", "فيلم", "فيلمًا", "أفلام")
private val SHOW_WORDS = setOf("show", "shows", "series", "serie", "série", "séries", "serien", "sitcom", "सीरीज़", "शो", "مسلسل", "مسلسلات")

/** Only movies or only shows, when [query] asks for one of the two; else null. */
internal fun kindsIn(query: String): List<String>? {
    val words = wordsOf(query)
    val movie = words.any { it in MOVIE_WORDS }
    val show = words.any { it in SHOW_WORDS }
    return if (movie == show) null else listOf(if (movie) "movie" else "series")
}

// What people say for a genre, by TMDB's id for films; its shows have fewer and other ones ([SHOW_GENRES]).
private val GENRE_WORDS = mapOf(
    35 to "funny funnier comedy comedies laugh hilarious sitcom",
    27 to "scary scarier horror creepy frightening",
    80 to "crime detective detectives heist heists gangster mafia murder police",
    878 to "space scifi alien aliens robot robots",
    10749 to "romantic romance",
    10751 to "family kids children",
    28 to "action",
    53 to "thriller thrillers suspense",
    9648 to "mystery mysteries whodunit",
    16 to "animated animation cartoon anime",
    99 to "documentary documentaries",
    10752 to "war",
    37 to "western westerns cowboy",
    36 to "history historical",
    14 to "fantasy magic dragons",
    10402 to "music musical",
).mapValues { it.value.split(' ').toSet() }
private val SHOW_GENRES = mapOf(28 to 10759, 12 to 10759, 878 to 10765, 14 to 10765, 10752 to 10768, 53 to 9648, 27 to 9648)
private val NOT = setOf("no", "not", "nothing", "without", "less", "never", "sin", "sem", "sans", "ohne", "senza", "nada", "nichts", "niente", "rien")

/** Those of TMDB's [genres] that [query] asks for, by the genre's own name or a usual word for it. "Nothing scary" doesn't ask. */
internal fun genresIn(query: String, genres: List<Pair<Int, String>>): List<Int> {
    val words = wordsOf(query)
    val ids = genres.map { it.first }.toSet()
    return words.withIndex().mapNotNull { (i, word) ->
        if (words.subList(maxOf(0, i - 2), i).any { it in NOT }) return@mapNotNull null
        if (word in MOVIE_WORDS || word in SHOW_WORDS) return@mapNotNull null // "a funny movie" isn't one of the genre "TV Movie"
        genres.firstOrNull { (_, name) -> word.length > 2 && word in wordsOf(name) }?.first
            ?: GENRE_WORDS.entries.firstOrNull { word in it.value }?.key?.let { id -> if (id in ids) id else SHOW_GENRES[id]?.takeIf { it in ids } }
    }.distinct()
}
