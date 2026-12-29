package dev.alder

import org.json.JSONArray
import org.json.JSONObject

/**
 * What the pages need to know about a title of the library, worked out once from its details and its history. A show's
 * details have every one of its episodes, and reading those of a whole library again each time took far too long.
 */
internal class Gist(
    val stand: Stand,
    val seen: Boolean = false, // all there is of it was watched
    val year: String? = null,
    val genres: List<String> = emptyList(),
    val seasons: Int = 0,
    val length: String? = null, // a show's is its usual episode's
    val rating: String? = null,
    val fresh: Fresh? = null, // what came out since it was watched
    private val until: String? = null, // when its next episode comes out: from then on this may not be right any more
    private val history: Int = 0, // what it was worked out from
    val out: String? = null, // the day a film came out: empty if its details don't say, null if nobody has looked yet
    val read: Long = 0, // when its details came in; 0: they aren't known, and this is what the history alone says
) {
    /** Still right for the title as it is in the library now. */
    fun fits(entry: JSONObject, isAired: (String?) -> Boolean): Boolean = history == historyOf(entry) && (until == null || !isAired(until))

    /**
     * It's time to ask the add-on again. A show that goes on can have new episodes any day; the rest hardly changes. One that
     * the viewer follows is asked for every day even if it's over: add-ons say so of a show between two seasons too.
     */
    fun old(entry: JSONObject, now: Long): Boolean = now - read >= when {
        entry.optString("type") == "movie" -> if (out != null && out > Library.now()) 7 * DAY else 30 * DAY // that day can still move
        stand == Stand.WAITING -> 7 * DAY
        ended.containsMatchIn(year.orEmpty()) -> DAY
        else -> MainActivity.META_REFRESH_MS
    }

    /** The same title after more or less of it was watched. A film's details have no part in that; null for a show, whose episodes are needed. */
    fun after(entry: JSONObject, isAired: (String?) -> Boolean): Gist? = if (entry.optString("type") != "movie") null else
        Gist(Library.stand(entry, emptyList(), isAired), Library.seen(entry, emptyList(), isAired), year, genres, seasons, length, rating, null, null, historyOf(entry), out, read)

    /** Once its day is known. */
    fun with(out: String) = Gist(stand, seen, year, genres, seasons, length, rating, fresh, until, history, out, read)

    fun json(): JSONObject = JSONObject().put("s", stand.name).put("h", history).put("r", read).putOpt("y", year).putOpt("l", length).putOpt("i", rating).putOpt("u", until).putOpt("o", out).also { j ->
        if (seen) j.put("w", 1)
        if (seasons > 0) j.put("n", seasons)
        if (genres.isNotEmpty()) j.put("g", JSONArray(genres))
        fresh?.let { j.put("f", it.json()) }
    }

    companion object {
        private const val DAY = 24 * 3600_000L
        private val ended = Regex("""[–-]\s*\d{4}$""") // "2008–2013"

        fun of(entry: JSONObject, meta: Meta?, read: Long, isAired: (String?) -> Boolean): Gist {
            val videos = meta?.videos.orEmpty()
            val stand = Library.stand(entry, videos, isAired)
            val fresh = if (stand == Stand.NEW) Fresh.of(Library.left(entry, videos, isAired), Library.airedEpisodes(videos, isAired)) else null
            return Gist(stand, Library.seen(entry, videos, isAired), meta?.year, meta?.genres.orEmpty(),
                if (entry.optString("type") == "movie") 0 else videos.mapNotNull { v -> v.season.takeIf { it > 0 } }.distinct().size,
                meta?.runtime, meta?.rating,
                fresh,
                videos.filter { it.season > 0 && !isAired(it.released) }.mapNotNull { it.released }.minOrNull(), historyOf(entry),
                if (meta != null && entry.optString("type") == "movie") meta.released.orEmpty() else null, read)
        }

        fun from(j: JSONObject): Gist? = Stand.entries.firstOrNull { it.name == j.optString("s") }?.let { stand ->
            val fresh = j.optJSONObject("f")?.let(Fresh::from)
            // Before 2.63 it was kept without what's new: then it's worked out again.
            Gist(stand, j.optInt("w") == 1, j.text("y"), j.optJSONArray("g").strings(), j.optInt("n"), j.text("l"), ratingIn(j.text("i")),
                fresh, j.text("u"), if (stand == Stand.NEW && fresh == null) 0 else j.optInt("h"), j.opt("o") as? String, j.optLong("r"))
        }

        /** All of a title's history that [Library.stand] and [Library.seen] look at. */
        private fun historyOf(entry: JSONObject): Int = entry.optJSONObject("state").let { s ->
            listOf("timesWatched", "watched", "timeOffset", "duration", "video_id", "lastWatched").map { "${s?.opt(it)}" }.hashCode()
        }
    }
}

/** The [Gist] of every title in one account's library. It's kept with the add-ons' answers, and goes when they go. Not for the main thread. */
internal object LibraryIndex {
    private var place: String? = null
    private val gists = HashMap<String, Gist>()

    /** What's known now. */
    @Synchronized fun of(account: String): Map<String, Gist> { open(account); return HashMap(gists) }

    /** One title of it, if that's still right. */
    @Synchronized fun of(account: String, entry: JSONObject, isAired: (String?) -> Boolean): Gist? {
        open(account)
        return gists[entry.optString("_id")]?.takeIf { it.read > 0 && it.fits(entry, isAired) }
    }

    @Synchronized fun learn(account: String, found: Map<String, Gist>) {
        if (found.isEmpty()) return
        open(account)
        gists += found
        Http.keep(place!!, null, JSONObject().also { all -> gists.forEach { (id, gist) -> all.put(id, gist.json()) } }.toString())
    }

    /** Titles that left the library. */
    @Synchronized fun keepOnly(account: String, ids: Set<String>) { open(account); gists.keys.retainAll(ids) }

    /** The answers it's kept with were thrown away. */
    @Synchronized fun forget() { place = null; gists.clear() }

    private fun open(account: String) {
        val now = "library-index:1:${java.util.Locale.getDefault()}:$account" // the genres are in the viewer's language
        if (now == place) return
        place = now
        gists.clear()
        val saved = Http.savedAnswer(now)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return
        for (id in saved.keys()) saved.optJSONObject(id)?.let(Gist::from)?.let { gists[id] = it }
    }
}
