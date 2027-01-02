package dev.alder

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Of a new movie there are often only recordings from a cinema at first. One in the library that has nothing better waits
 * here until it does, and then stands in Continue Watching like a show with a new episode ([Fresh]).
 *
 * A size alone proves little: fakes and unnamed recordings are large too. So no source is trusted before the movie can be had
 * digitally ([Tmdb.digital]).
 *
 * Asking the add-ons for sources is work, so it's done for few movies and not often: only for one that wasn't started, in the
 * three months after it could first be had, and once a day while it waits. A good source ends that for good. What's known is kept by the movie's id, in words that also go to the viewer's own database ([OwnSettings]), so
 * another TV goes on from there.
 */
internal object GoodSources {
    /** The size doesn't prove it, but a recording from a cinema is hardly ever this large, and a good source nearly always. */
    const val LARGE = 10_000_000_000L
    private const val DAY = 24 * 3600_000L
    private const val NEW_FOR = 92 // days
    private const val HOLD = 75 // days after the cinema, when nothing says when it can be had digitally
    private const val AGAIN = 20 * 3600_000L // a day, also when the TV goes on a little earlier than yesterday

    enum class Kind {
        /** There's no good source yet. */
        WAITING,
        /** There is one, since the movie waited for it. */
        GOOD,
        /** There was one from the start. Without a time it was said by the first rule, which was fooled: looked at again. */
        THERE,
    }

    /** What's known of one movie: since when it's so, or when it was looked for last, and how sharp the picture is. */
    data class Known(val kind: Kind, val at: String = "", val height: Int = 0) {
        override fun toString() = listOf(kind.name.lowercase(), at, if (height > 0) "$height" else "").joinToString(" ").trimEnd()

        companion object {
            fun of(words: String?): Known? {
                val all = words?.split(' ') ?: return null
                val kind = Kind.entries.firstOrNull { it.name.lowercase() == all[0] } ?: return null
                return Known(kind, all.getOrNull(1).orEmpty(), all.getOrNull(2)?.toIntOrNull() ?: 0)
            }
        }
    }

    fun store(c: Context, profileId: String): SharedPreferences = c.getSharedPreferences("good_sources:$profileId", Context.MODE_PRIVATE)
    fun all(store: SharedPreferences): Map<String, Known> = store.all.mapNotNull { (id, words) -> Known.of(words as? String)?.let { id to it } }.toMap()
    fun keep(store: SharedPreferences, id: String, known: Known) = store.edit().putString(id, known.toString()).apply()

    // ---------- which movies, and when ----------

    /** A movie of the library that the viewer hasn't started. */
    fun counts(entry: JSONObject): Boolean = entry.optString("type") == "movie" && Library.inList(entry) &&
        !Library.seen(entry, emptyList()) { true } && entry.state.optLong("timeOffset") <= 0 && !entry.state.optBoolean("noNotif")

    enum class Age { AHEAD, NEW, OLD }

    /** From the day it came [out], or from its [year] alone if the add-on doesn't say the day. */
    fun age(out: String?, year: String?, now: Long = System.currentTimeMillis()): Age {
        val day = day(out)
        if (day != null) return if (day.time > now) Age.AHEAD else if (now - day.time <= NEW_FOR * DAY) Age.NEW else Age.OLD
        val its = year?.take(4)?.toIntOrNull() ?: return Age.OLD
        val today = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = now }
        val thisYear = today.get(Calendar.YEAR)
        return when {
            its > thisYear -> Age.AHEAD
            its == thisYear || its == thisYear - 1 && today.get(Calendar.DAY_OF_YEAR) <= NEW_FOR -> Age.NEW
            else -> Age.OLD
        }
    }

    /**
     * From when a source of a movie is trusted: the day it can be had [digital]ly, or else a while after it came [out].
     * Null if neither day is known.
     */
    fun trusted(out: String?, digital: String?): String? = digital?.takeIf { it.length >= 10 }
        ?: day(out)?.let { stamp(it.time + HOLD * DAY) }

    /** Whether it came [out] within a year: only then can its digital day still matter, and is it looked up. */
    fun recent(out: String?, now: Long = System.currentTimeMillis()): Boolean = day(out)?.let { now - it.time < 365 * DAY } == true

    /** Whether what's [known] leaves anything to find out today. */
    fun open(known: Known?, now: Long = System.currentTimeMillis()): Boolean = when (known?.kind) {
        null -> true
        Kind.WAITING -> known.at <= stamp(now - AGAIN) // all in UTC, so text order is time order
        Kind.THERE -> known.at.isEmpty()
        Kind.GOOD -> false
    }

    /** Whether to ask the add-ons now for a movie of this [age]. */
    fun due(known: Known?, age: Age, now: Long = System.currentTimeMillis()): Boolean = age == Age.NEW && open(known, now)

    private fun day(date: String?) = date?.take(10)?.takeIf { it.length == 10 }
        ?.let { runCatching { SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(it) }.getOrNull() }

    private fun stamp(ms: Long) = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(ms)

    // ---------- the sources ----------

    fun isGood(stream: Stream, tv: Device): Boolean = stream.size >= LARGE && !stream.cam && !stream.awkward && stream.playableOn(tv) &&
        !(stream.torrent != null && stream.seeders == 0)

    /** The height of the sharpest good one of [streams], 0 if its name doesn't say; null when none is good. */
    fun best(streams: List<Stream>, tv: Device): Int? = streams.filter { isGood(it, tv) }.maxOfOrNull { it.height }

    /**
     * Asks one add-on after the other, up to the first with a good source in 4K. One that doesn't answer doesn't keep the
     * movie from waiting: it's asked again tomorrow. Throws only if none answered. Blocks.
     */
    fun look(addons: List<Addon>, id: String, tv: Device): Int? {
        var best: Int? = null
        var failed: Throwable? = null
        var answered = false
        for (addon in addons) {
            runCatching { addon.streams("movie", id, allowTorrents = supportsTorrentPlayback).playable }
                .onSuccess { found -> answered = true; best = listOfNotNull(best, best(found, tv)).maxOrNull() }.onFailure { failed = it }
            if ((best ?: 0) >= 2160) break
        }
        if (!answered) failed?.let { throw it }
        return best
    }

    /** What's known once the sources were seen: [best] is null when none of them was good. */
    fun after(before: Known?, best: Int?, now: String = Library.now()): Known = when {
        best == null -> Known(Kind.WAITING, now)
        before?.kind == Kind.WAITING -> Known(Kind.GOOD, now, best)
        else -> Known(Kind.THERE, now)
    }

    /** The viewer looked at all the sources of a movie that waits and none was good: no need to ask for them again today. */
    fun saw(store: SharedPreferences, id: String, streams: List<Stream>, whole: Boolean, tv: Device) {
        val before = Known.of(store.getString(id, null))?.takeIf { it.kind == Kind.WAITING } ?: return
        // A good one is left to the daily look, which knows whether it's early enough to be a fake.
        if (whole && best(streams, tv) == null) keep(store, id, after(before, null))
    }

    /** For Continue Watching. */
    fun fresh(id: String, known: Known?): Fresh? = known?.takeIf { it.kind == Kind.GOOD }
        ?.let { Fresh(id, 0, 0, false, 1, it.at, it.at, 0, sharp = maxOf(it.height, 1)) }
}
