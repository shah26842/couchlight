package dev.alder

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * What came out of a show after the viewer had watched all of it: where it goes on, and since when that's there. Or a movie
 * that has a good source now ([GoodSources]): then it has no season, and [sharp] is the height of its picture.
 */
internal data class Fresh(
    val videoId: String, val season: Int, val episode: Int, // the first one to watch
    val opens: Boolean, // a season begins with it
    val count: Int, // how many there are
    val since: String, // the day of the first one
    val latest: String, // and of the last one
    val upTo: Int, // the season that the last one is in
    val sharp: Int = 0, // of a movie: 1 if nobody says how sharp
) {
    val movie get() = sharp > 0

    fun json(): JSONObject = JSONObject().put("v", videoId).put("s", season).put("e", episode).put("o", opens).put("n", count).put("d", since).put("l", latest).put("u", upTo)

    /** Adds to [mark], which is kept of a title hidden from Continue Watching, how long that holds for [entry]. */
    fun hide(mark: JSONObject, entry: JSONObject): JSONObject = mark.put("season", upTo).put("watched", lastWatched(entry))

    /** Hidden until its next season comes out, or until it's watched again. */
    fun hidden(mark: JSONObject?, entry: JSONObject): Boolean = mark != null && mark.has("season") && upTo <= mark.optInt("season") && mark.optString("watched") == lastWatched(entry)

    companion object {
        const val UP_FRONT = 3

        fun of(left: List<Video>, aired: List<Video>): Fresh? {
            val first = left.firstOrNull() ?: return null
            return Fresh(first.id, first.season, first.episode, aired.first { it.season == first.season }.id == first.id, left.size,
                first.released.orEmpty(), left.mapNotNull { it.released }.maxOrNull().orEmpty(), left.maxOf { it.season })
        }

        fun from(j: JSONObject): Fresh? = j.text("v")?.let { Fresh(it, j.optInt("s"), j.optInt("e"), j.optBoolean("o"), j.optInt("n"), j.optString("d"), j.optString("l"), j.optInt("u")) }

        private fun lastWatched(entry: JSONObject) = entry.optJSONObject("state")?.text("lastWatched").orEmpty()

        /**
         * [continuing], the last watched first, together with the shows that have something [new]. The title watched last
         * stays where it is, and the [UP_FRONT] that came out last follow it. The others stand among the rest by the day
         * they came out.
         */
        fun join(continuing: List<JSONObject>, new: List<Pair<JSONObject, Fresh>>): List<JSONObject> {
            fun id(entry: JSONObject) = entry.optString("_id")
            val ids = new.mapTo(HashSet()) { id(it.first) }
            val first = continuing.firstOrNull()
            // All dates are ISO 8601 in UTC, so text order is time order.
            val inTurn = new.filter { first == null || id(it.first) != id(first) }
                .sortedWith(compareByDescending<Pair<JSONObject, Fresh>> { it.second.latest }.thenByDescending { lastWatched(it.first) })
            val rest = continuing.drop(1).filter { id(it) !in ids }.map { it to lastWatched(it) } + inTurn.drop(UP_FRONT).map { it.first to it.second.latest }
            return listOfNotNull(first) + inTurn.take(UP_FRONT).map { it.first } + rest.sortedByDescending { it.second }.map { it.first }
        }
    }
}

/** How many days ago [released] was, by the calendar of the TV; null when there's no date. */
internal fun daysSince(released: String, now: Long = System.currentTimeMillis(), zone: TimeZone = TimeZone.getDefault()): Int? {
    val days = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    val day = released.take(10).takeIf { it.length == 10 }?.let { runCatching { days.parse(it) }.getOrNull() } ?: return null
    val today = days.parse(SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = zone }.format(now))!!
    return ((today.time - day.time) / (24 * 3600_000L)).toInt().coerceAtLeast(0)
}

/** On the ticket. */
internal fun Context.newOf(fresh: Fresh): String =
    if (fresh.movie) nowIn(fresh) else if (fresh.opens) getString(R.string.fresh_season) else resources.getQuantityString(R.plurals.fresh_episodes, fresh.count, fresh.count)

/** "Now in 4K", if this TV can show it. */
private fun Context.nowIn(fresh: Fresh): String {
    val shows = Settings.displayHeight(this).takeIf { it > 0 } ?: Device.of(this).height
    return getString(R.string.ready_in, if (minOf(fresh.sharp, shows) >= 2160) "4K" else "HD")
}

/** Below the poster, where there's room for a word or two. */
internal fun Context.newInShort(fresh: Fresh): String = when {
    fresh.movie -> nowIn(fresh)
    fresh.opens -> getString(R.string.fresh_season_short)
    fresh.count == 1 -> getString(R.string.fresh_one_short)
    else -> getString(R.string.fresh_more_short, fresh.count)
}

/** At the top of Home while the remote is on it. */
internal fun Context.newAloud(fresh: Fresh): String = when {
    fresh.movie -> getString(R.string.ready_says)
    fresh.opens -> getString(R.string.fresh_says_season, fresh.season)
    fresh.count == 1 -> getString(R.string.fresh_says_one)
    else -> getString(R.string.fresh_says_more)
}

/** "Out since Wednesday" within the last days, else with the date. A movie came out before: it's "Since Wednesday". */
internal fun Context.outSince(fresh: Fresh): String {
    val ago = daysSince(fresh.since) ?: return ""
    if (ago == 0) return getString(if (fresh.movie) R.string.ready_today else R.string.fresh_today)
    if (ago == 1) return getString(if (fresh.movie) R.string.ready_yesterday else R.string.fresh_yesterday)
    val language = Locale.getDefault()
    val day = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -ago) }
    fun say(pattern: String) = SimpleDateFormat(pattern, language).format(day.time)
    if (ago < 7) return getString(if (fresh.movie) R.string.ready_since else R.string.fresh_since_day, say("EEEE"))
    val thisYear = day.get(Calendar.YEAR) == Calendar.getInstance().get(Calendar.YEAR)
    return getString(if (fresh.movie) R.string.ready_since else R.string.fresh_since_date, say(android.text.format.DateFormat.getBestDateTimePattern(language, if (thisYear) "dMMMM" else "dMMMy")))
}
