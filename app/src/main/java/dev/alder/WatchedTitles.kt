package dev.alder

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.View
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Which titles were watched: a film once, a show with every episode that's out. A card [follow]s its title and hears about
 * it as soon as that's known, and again when it changes. Nothing waits for it. It comes from the library that's saved on
 * this TV, which is read once and kept up to date by [learn]; only of a show that was begun the episodes are looked up.
 */
internal object WatchedTitles {
    private class Card(val type: String, val id: String, val tell: (Boolean) -> Unit) {
        val key = "$type:$id"
        var told: Boolean? = null
    }

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val library by lazy { quietThread("watched") }
    private val episodes by lazy { quietThread("watched-shows") }
    private val cards = HashMap<View, Card>() // on the pages that there are now
    private var asked = false

    // What's known, of one account.
    private var account: String? = null
    private var begun: Map<String, JSONObject>? = null // what the viewer has watched something of, by id
    private var edition = 0 // of that: an answer from an older one doesn't count
    private val seen: MutableMap<String, Boolean> = ConcurrentHashMap() // whether that's all of it, by type and id
    private val looking = java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>()) // shows whose episodes are on their way

    private fun quietThread(name: String): ExecutorService =
        Executors.newSingleThreadExecutor { work -> Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); work.run() }, name) }

    /** Tells whether the title was watched, now or later, for as long as [view] is on a page and shows it. */
    fun follow(view: View, type: String, id: String, tell: (Boolean) -> Unit) {
        val known = view.getTag(R.id.watched_card) != null
        view.setTag(R.id.watched_card, Card(type, id, tell))
        if (!known) view.addOnAttachStateChangeListener(follower)
        if (view.isAttachedToWindow) follower.onViewAttachedToWindow(view)
    }

    /** Whether the title was watched, as far as is known by now: what its mark says. */
    fun knows(type: String, id: String): Boolean = seen["$type:$id"] == true

    private val follower = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) {
            val card = view.getTag(R.id.watched_card) as Card
            cards[view] = card
            tell(card)
            if (card.key !in seen) ask()
        }

        override fun onViewDetachedFromWindow(view: View) { cards.remove(view) }
    }

    private fun tell(card: Card) {
        val on = seen[card.key] ?: card.told ?: false
        if (on == card.told) return
        card.told = on
        card.tell(on)
    }

    private fun tellAll() = cards.values.toList().forEach(::tell)

    /** Finds out about every title at once that came since the last time. */
    private fun ask() {
        if (asked) return
        asked = true
        main.post {
            asked = false
            val titles = cards.entries.filter { it.value.key !in seen }.distinctBy { it.value.key }
            val context = titles.firstOrNull()?.key?.context?.applicationContext ?: return@post
            val wanted = titles.map { it.value }
            library.execute { Profiles.active(context)?.authKey?.let { find(it, wanted) } }
        }
    }

    private fun find(account: String, titles: List<Card>) {
        val (items, edition) = synchronized(this) {
            if (account != this.account) { this.account = account; begun = null; seen.clear() }
            (begun ?: Library.history(Stremio.savedLibrary(account).orEmpty()).also { begun = it }) to edition
        }
        fun know(title: Card, all: Boolean) = synchronized(this) { if (account == this.account && edition == this.edition) seen[title.key] = all }
        val shows = titles.filter { title ->
            val item = items[title.id]
            if (item != null && title.type != "movie") return@filter true
            know(title, Library.seen(item, emptyList(), ::isEpisodeAired))
            false
        }
        // The library's index knows it of most shows, without all of their episodes.
        val unknown = shows.filter { show -> LibraryIndex.of(account, items.getValue(show.id), ::isEpisodeAired)?.let { know(show, it.seen) } == null }
        main.post(::tellAll)
        for (show in unknown) if (looking.add(show.key)) episodes.execute {
            Quiet.rest()
            val videos = runCatching {
                (Stremio.savedAddons(account).orEmpty().savedMeta(show.type, show.id, Screen.DETAILS_AGE) ?: Stremio.addons(account).meta(show.type, show.id))?.videos
            }.getOrNull()
            looking.remove(show.key)
            if (videos != null) { know(show, Library.seen(items[show.id], videos, ::isEpisodeAired)); main.post(::tellAll) }
        }
    }

    /** [items] of the library are new, or all of it is. Only titles of which more or less was watched are looked at again. */
    fun learn(account: String, items: List<JSONObject>, whole: Boolean) {
        synchronized(this) {
            val before = begun ?: return // it's read when somebody asks
            if (account != this.account) return
            val now = Library.history(items)
            val after = if (whole) now else before - items.map { it.optString("_id") }.toSet() + now
            val changed = changedTitles(before, after)
            begun = after
            if (changed.isEmpty()) return
            edition++
            seen.keys.removeAll { it.substringAfter(':') in changed }
        }
        main.post { if (cards.isNotEmpty()) ask() }
    }

    /** The ids of which more or less was watched in [after] than in [before]. */
    internal fun changedTitles(before: Map<String, JSONObject>, after: Map<String, JSONObject>): Set<String> {
        fun watched(item: JSONObject?) = item?.optJSONObject("state")?.let { it.optInt("timesWatched") to it.text("watched") }
        return (before.keys + after.keys).filterTo(HashSet()) { watched(before[it]) != watched(after[it]) }
    }
}

/** The mark of a watched title: in the corner at the top right of whatever it lies over, [inset] pixels from its edges. */
internal class WatchedMark(screen: Screen, private val size: Int, private val inset: Int = 0) : Drawable() {
    private val face = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SearchLook.WARM }
    private val check = screen.getDrawable(R.drawable.ic_check)!!.mutate().apply { setTint(SearchLook.INK) }

    override fun draw(canvas: Canvas) {
        val right = bounds.right - inset; val top = bounds.top + inset
        canvas.drawCircle(right - size / 2f, top + size / 2f, size / 2f, face)
        val rim = size / 6
        check.setBounds(right - size + rim, top + rim, right - rim, top + size - rim)
        check.draw(canvas)
    }

    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Lays the mark over this view once its title was watched. */
internal fun View.markWatched(look: SearchLook, type: String, id: String, size: Number, inset: Number) {
    if (!isLiveType(type)) WatchedTitles.follow(this, type, id) { on -> foreground = if (on) WatchedMark(look.screen, look.of(size), look.of(inset)) else null }
}

/** The mark before a line of words, where there's no picture for it. */
internal fun android.widget.TextView.leadWith(look: SearchLook, on: Boolean) {
    val mark = if (on) WatchedMark(look.screen, look.of(16)).apply { setBounds(0, 0, look.of(16), look.of(16)) } else null
    compoundDrawablePadding = look.of(7)
    setCompoundDrawablesRelative(mark, null, null, null)
}
