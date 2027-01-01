package dev.alder

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private val marks = Regex("\\p{M}+")
private val between = Regex("[^\\p{L}\\p{N}]+")

/** The words of a name without accents, marks or capitals, in any script. */
private fun plainWords(name: String): List<String> = Normalizer.normalize(name.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(marks, "")
    .split(between).filter { it.isNotEmpty() }

/** A name as it's compared: "&" is as good as "and". */
internal fun plainTitle(name: String): String = plainWords(name).filter { it != "and" }.joinToString(" ").ifEmpty { name.trim() }

private val Meta.since get() = year?.take(4)?.toIntOrNull()
private fun near(a: Int?, b: Int?) = a == null || b == null || a - b in -1..1

/**
 * Add-ons know a title by different numbers. One that comes without its IMDb number is left out when the same title is
 * there from another add-on. Two with an IMDb number each are two titles, even with the same name.
 */
internal fun withoutTwins(titles: List<Meta>): List<Meta> {
    if (titles.all { it.id.startsWith("tt") }) return titles
    fun source(m: Meta) = m.id.substringBefore(':', "")
    val kept = titles.filter { it.id.startsWith("tt") }.groupByTo(HashMap()) { it.type to it.plainName }
    return titles.filter { m ->
        if (m.id.startsWith("tt")) return@filter true
        val others = kept.getOrPut(m.type to m.plainName) { mutableListOf() }
        others.none { it.since != null && m.since != null && near(it.since, m.since) && source(it) != source(m) }.also { if (it) others += m }
    }
}

/** The best known first. Those that [fame] knows nothing about (0) follow, in the order they came in. */
internal fun bestKnownFirst(titles: List<Meta>, fame: (Meta) -> Double): List<Meta> = titles.sortedByDescending(fame)

/** Whether a title that's this well known is one that nearly everyone knows ([WellKnown] has it in its list). */
internal fun isFamous(fame: Double) = fame >= 1

/**
 * Every title that the suggestions know: what the add-ons answered so far, the latest answer first, and the [others],
 * which are always there. Learning and sorting are for other threads than the page's.
 */
internal class Names(private val fame: (Meta) -> Double, private val others: () -> List<Meta>) {
    /** A name's words without what's between them, and where each begins: a quick look at whether it can match at all. */
    private class Letters(words: List<String>) {
        private val all = words.joinToString("")
        private val starts = IntArray(words.size).also { at -> for (i in 1 until words.size) at[i] = at[i - 1] + words[i - 1].length }
        fun mayBegin(typed: String) = starts.any { all.startsWith(typed, it) }
    }

    private class Name(val meta: Meta, val famous: Boolean, val letters: Letters)

    private var answers = emptyList<Meta>()
    @Volatile private var names = emptyList<Name>()

    @Synchronized fun learn(titles: List<Meta>) {
        answers = (titles + answers).distinctBy { it.type to it.id }.take(ANSWERS)
        sort()
    }

    /** Again, because the others changed. */
    @Synchronized fun sort() {
        val before = names.associate { it.meta to it.letters }
        names = withoutTwins((answers + others()).distinctBy { it.type to it.id }).map { it to fame(it) }
            .sortedWith(compareByDescending<Pair<Meta, Double>> { it.second }.thenBy { (m) -> m.poster == null && m.background == null }) // the bare ones last
            .map { (meta, fame) -> Name(meta, isFamous(fame), before[meta] ?: Letters(plainWords(meta.name))) }
    }

    /** Those that go with the letters [typed], likeliest first. */
    fun matches(typed: String): List<NameMatch<Meta>> {
        val letters = plainWords(typed).joinToString("").ifEmpty { return emptyList() }
        // A single letter fits hundreds: the best known of them will do, so the keyboard never waits.
        return predictTitles(typed, names.asSequence().filter { it.letters.mayBegin(letters) }.take(MOST).toList(), { it.famous }) { it.meta.name }.map { NameMatch(it.item.meta, it.name, it.from, it.end, it.late) }
    }

    private companion object {
        const val ANSWERS = 400
        const val MOST = 100
    }
}

/**
 * Which add-ons to ask with every letter. One that takes long, because it asks an AI say, would always be a few letters
 * behind, and might use up a quota: it's left for the results. After a while it gets another chance.
 */
internal class Pace(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private class Seen { var took = 0L; var at = 0L; val since = ArrayList<Long>() }

    private val seen = HashMap<String, Seen>()

    private fun slowness(id: String): Long = seen[id]?.let { s ->
        maxOf(if (s.took > SOON && now() - s.at > FORGET) 0 else s.took, s.since.minOrNull()?.let { now() - it } ?: 0)
    } ?: 0

    /** Those of [ids] to ask now, in their order. When all are slow, that's the quickest. One that's busy with earlier letters isn't asked for more. */
    @Synchronized fun toAsk(ids: List<String>): List<String> {
        val quick = ids.filter { slowness(it) <= SOON }.ifEmpty { listOfNotNull(ids.minByOrNull(::slowness)) }
        return quick.filter { (seen[it]?.since?.size ?: 0) < AT_ONCE }
    }

    /** Does the [work] of asking [id], and remembers how long it took. */
    fun <T> timed(id: String, work: () -> T): T {
        val start = now()
        synchronized(this) { seen.getOrPut(id, ::Seen).since += start }
        try { return work() } finally {
            synchronized(this) { seen.getValue(id).run { since -= start; at = now(); took = at - start } }
        }
    }

    companion object {
        const val SOON = 2_000L // ms
        const val FORGET = 5 * 60_000L
        const val AT_ONCE = 2
        val ofAddons = Pace()
    }
}

/**
 * The films and shows that nearly everyone knows, by TMDB's votes and by what's popular now. The TV keeps the list, so
 * the first letters lead to a title before any add-on has answered, and whichever add-ons there are. It also tells
 * whether the movie or the show of a name is the better known one.
 */
internal object WellKnown {
    /** [number]: TMDB's. [original]: its name where it comes from, when that's another one. */
    class Title(val meta: Meta, val number: Int, val fame: Double, val original: String?, val poster: String?, val picture: String?)

    private class Book(val key: String, val at: Long, val titles: List<Title>) {
        val metas = titles.map { it.meta }
        val byName = HashMap<Pair<String, String>, MutableList<Title>>().also { map ->
            for (t in titles) for (name in setOfNotNull(t.meta.plainName, t.original?.let(::plainTitle))) map.getOrPut(t.meta.type to name, ::mutableListOf) += t
        }
    }

    @Volatile private var book: Book? = null
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { work ->
        Thread { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); work.run() }
    }

    private val asked = ConcurrentHashMap<String, Double>() // titles that aren't in the list, from 0 to 1

    val titles: List<Meta> get() = book?.metas.orEmpty()

    /** How well known a title is: [isFamous] when it's in the list, less when only [compare] asked about it, else 0. */
    fun fame(meta: Meta): Double = book?.byName?.get(meta.type to meta.plainName)
        ?.filter { it.meta.id == meta.id || near(it.meta.since, meta.since) }?.maxOfOrNull { it.fame }
        ?: asked["${meta.type}:${meta.id}"] ?: 0.0

    /**
     * When a movie and a show go equally well with [typed] and neither is in the list, asks TMDB which is the better
     * known one. Blocks. True when that's news.
     */
    fun compare(typed: String, titles: List<Meta>): Boolean {
        val best = predictTitles(typed, bestKnownFirst(inTurn(titles), ::fame), { isFamous(fame(it)) }) { it.name }
            .filterNot { it.late }.map { it.item }.distinctBy { it.type }
        if (best.size < 2 || best.any { isFamous(fame(it)) }) return false
        val new = best.filter { !asked.containsKey("${it.type}:${it.id}") }
        for (m in new) asked["${m.type}:${m.id}"] = Tmdb.fame(m.id, m.type).let { it / (it + 1) }
        return new.isNotEmpty()
    }

    @Volatile private var listener: (() -> Unit)? = null
    private fun changed() { listener?.invoke() }

    /** Nobody waits for the list any more. */
    fun leave(page: () -> Unit) { if (listener === page) listener = null }

    /** Reads the list, and renews it when it's old. [page] is called on another thread each time there's more. */
    fun prepare(page: () -> Unit) {
        listener = page
        worker.execute(::readOrRenew)
    }

    private fun readOrRenew() {
        val key = "well-known:1:${Locale.getDefault()}"
        if (book?.key != key) {
            book = null
            Http.savedAnswer(key)?.let { runCatching { read(key, JSONObject(it)) }.getOrNull() }?.let { book = it; changed() }
        } else changed()
        if (System.currentTimeMillis() - (book?.at ?: 0) > WEEK) runCatching { renew(key) }
    }

    private fun renew(key: String) {
        Quiet.rest()
        val found = Tmdb.wellKnown(VOTED, POPULAR).sortedByDescending { it.fame }
        val had = book?.titles.orEmpty().associate { (it.meta.type to it.number) to it.meta.id }
        val done = ArrayList<Title>()
        // Their IMDb numbers never change, so those are asked for only once: a few at a time, the best known titles first.
        for ((i, some) in found.chunked(STEP).withIndex()) {
            Quiet.rest()
            val unknown = some.filter { (it.type to it.number) !in had }
            val ids = had + unknown.map { it.type to it.number }.zip(Tmdb.imdbIds(unknown.map { (if (it.type == "movie") "movie" else "tv") to it.number }, keep = false, atOnce = 4)).mapNotNull { (k, id) -> id?.let { k to it } }
            if (unknown.isNotEmpty() && unknown.none { (it.type to it.number) in ids }) return // no connection any more; what there is stays
            some.mapNotNullTo(done) { t -> ids[t.type to t.number]?.let(t::title) }
            val last = (i + 1) * STEP >= found.size
            if (last || had.isEmpty() && i % 4 == 0) {
                // Until it's whole it counts as old, so the next time goes on from there.
                book = Book(key, if (last) System.currentTimeMillis() else 0, done.toList())
                Http.keep(key, null, write(book!!).toString())
                changed()
            }
        }
    }

    /** A title as TMDB lists it, before its IMDb number is known. */
    class Found(val type: String, val number: Int, val name: String, val original: String?, val year: String?, val fame: Double, val poster: String?, val picture: String?) {
        fun title(id: String) = Title(Meta(JSONObject().put("id", id).put("type", type).put("name", name).putOpt("releaseInfo", year)
            .putOpt("poster", poster?.let { "https://image.tmdb.org/t/p/w342$it" }).putOpt("background", picture?.let { "https://image.tmdb.org/t/p/w1280$it" })),
            number, fame, original, poster, picture)
    }

    private fun write(book: Book) = JSONObject().put("at", book.at).put("titles", JSONArray(book.titles.map { t ->
        JSONObject().put("i", t.meta.id).put("n", t.number).put("a", t.meta.name).put("f", t.fame).putOpt("y", t.meta.year).putOpt("o", t.original).putOpt("p", t.poster).putOpt("b", t.picture)
            .also { if (t.meta.type == "movie") it.put("m", 1) }
    }))

    private fun read(key: String, json: JSONObject) = Book(key, json.optLong("at"), json.optJSONArray("titles").objects().mapNotNull { t ->
        t.text("i")?.let { Found(if (t.has("m")) "movie" else "series", t.optInt("n"), t.optString("a"), t.text("o"), t.text("y"), t.optDouble("f", 0.0), t.text("p"), t.text("b")).title(it) }
    })

    private const val WEEK = 7 * 24 * 3600_000L
    private const val VOTED = 25 // pages of 20, for films and for shows each
    private const val POPULAR = 6
    private const val STEP = 40
}

/** One of TMDB's results as [WellKnown] keeps it; null without a name or number. */
internal fun wellKnownTitle(t: JSONObject, movie: Boolean): WellKnown.Found? {
    val name = t.text(if (movie) "title" else "name") ?: return null
    fun path(key: String) = t.text(key)?.takeIf { it.startsWith("/") }
    return WellKnown.Found(if (movie) "movie" else "series", t.optInt("id").takeIf { it > 0 } ?: return null, name,
        t.text(if (movie) "original_title" else "original_name")?.takeIf { it != name }, t.text(if (movie) "release_date" else "first_air_date")?.take(4),
        fameOf(t), path("poster_path"), path("backdrop_path"))
}

/** Many votes alone are the old favourites, much attention alone is this week's news: a title's fame is both. */
internal fun fameOf(t: JSONObject): Double = t.optDouble("popularity", 0.0).coerceAtLeast(.1) * (t.optInt("vote_count") + 10)
