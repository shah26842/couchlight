package dev.alder

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.PriorityTaskManager
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The next episode, made ready while this one plays, so that it starts without a search. A minute in, the add-ons are asked
 * for its sources. Shortly before it's offered, the link of the one that will play is tried, and its subtitles and chapters
 * are fetched. All of it waits whenever the player itself loads. What isn't done when the next episode starts is dropped,
 * and that episode starts with a search, as any other.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal object NextReady {
    const val EXTRA = "ready" // for the player: its sources are here
    const val SETTLED = 60_000L // ms this episode has played well before anything is asked
    const val SOON = 5 * 60_000L // ms before the offer when the link is tried: links can expire
    private const val KEEP = 3 * 3600_000L // ms the add-ons' answers are good for
    private const val WORKS_FOR = 30 * 60_000L // ms a link that was tried is trusted
    private const val REST = 60_000L // ms until a link is tried again when there was no answer

    /** What the add-ons gave for [videoId] at the time [at]. [whole]: each of them answered. */
    data class Ready(
        val account: String, val videoId: String, val at: Long, val streams: List<Stream>, val whole: Boolean,
        val dead: Set<String> = emptySet(), // links that don't work
        val checked: Stream? = null, // the one to play: its link works, or it has none to try
        val tryAt: Long = 0L, // from then on a link is tried, or tried again
        val subtitles: List<Subtitle>? = null, // for [checked]
        val chapters: List<MkvChapter>? = null, // in [checked]
    ) {
        /** An add-on that didn't answer may be the one whose sources come first: then only what was checked counts. */
        val usable get() = streams.isNotEmpty() && (whole || checked != null)
    }

    enum class Step { FIND, CHECK }
    enum class Link { WORKS, GONE, NO_ANSWER }

    /** What's left to do; [soon]: the next episode is about to be offered. */
    fun need(ready: Ready?, soon: Boolean, now: Long): Step? = when {
        ready == null || now - ready.at !in 0..KEEP -> Step.FIND
        soon && now >= ready.tryAt -> Step.CHECK
        else -> null
    }

    /** What an answer says about a link: its [code], what it [type]s itself as, and its [length], next to the [size] the add-on gave. */
    fun linkOf(code: Int, type: String?, length: Long, size: Long): Link = when {
        code in 200..299 -> when {
            type != null && (type.startsWith("text/html") || type.startsWith("application/json")) -> Link.GONE
            length > 0 && size > 0 && length < size / 10 -> Link.GONE // the debrid service's clip: it doesn't have the file yet
            else -> Link.WORKS
        }
        code in 400..499 && code != 408 && code != 416 && code != 429 -> Link.GONE
        else -> Link.NO_ANSWER
    }

    @Volatile internal var ready: Ready? = null
    private var work: Work? = null // main thread only

    /** The next episode's sources if they can be played now. */
    fun of(account: String, videoId: String, now: Long = System.currentTimeMillis()): Ready? = ready
        ?.takeIf { it.account == account && it.videoId == videoId && now - it.at in 0..KEEP && it.usable }

    /** The same, once: a player that comes back to this episode after they failed searches as usual. */
    fun take(account: String, videoId: String): Ready? = of(account, videoId)?.also { ready = null }

    /** In the order to try them, by the settings and the release that count now. */
    fun queue(context: Context, ready: Ready, metaId: String): List<PlaybackSource> {
        val tv = Device.of(context)
        val fit = ready.streams.filter { it.isVideo && it.playableOn(tv) && StreamsResolver.wanted(context, it) && it.url !in ready.dead }
        return StreamsResolver.playbackQueue(StreamsResolver.rank(context, fit, ready.videoId, metaId), StreamsResolver.automaticLanguages(context, metaId))
    }

    /** Goes on with what's left for [videoId], in the background. Main thread. */
    fun go(context: Context, player: PriorityTaskManager, account: String, type: String, metaId: String, videoId: String,
           soon: Boolean, subtitles: String, subtitlesOn: Boolean) {
        work?.let { if (it.isAlive && it.videoId == videoId) return else it.drop() }
        val known = ready?.takeIf { it.account == account && it.videoId == videoId }
        val step = need(known, soon, System.currentTimeMillis()) ?: return
        work = Work(context.applicationContext, player, account, type, metaId, videoId, subtitles, subtitlesOn, known, step).also { it.start() }
    }

    /** Drops what isn't done. Main thread. */
    fun stop() { work?.drop(); work = null }

    private class Work(
        private val context: Context, private val player: PriorityTaskManager, private val account: String, private val type: String,
        private val metaId: String, val videoId: String, private val language: String, private val subtitlesOn: Boolean,
        private val known: Ready?, private val step: Step,
    ) : Thread("next episode") {
        @Volatile private var dropped = false

        fun drop() { dropped = true; interrupt() }

        override fun run() {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            player.add(C.PRIORITY_PLAYBACK_PRELOAD)
            try {
                if (step == Step.FIND) keep(find()) else check(known ?: return)
            } catch (e: InterruptedException) {
                android.util.Log.i("Alder", "next episode: dropped")
            } catch (e: Exception) {
                android.util.Log.w("Alder", "next episode: not ready", e)
            } finally {
                player.remove(C.PRIORITY_PLAYBACK_PRELOAD)
            }
        }

        /** Before each request: waits until the player has loaded enough. */
        private fun turn() {
            player.proceed(C.PRIORITY_PLAYBACK_PRELOAD)
            if (dropped) throw InterruptedException()
        }

        private fun keep(now: Ready): Ready {
            if (dropped) throw InterruptedException()
            ready = now
            return now
        }

        /** One add-on after the other: there's time. */
        private fun find(): Ready {
            turn()
            val addons = StreamsResolver.serving(account, Profiles.streamLenders(context), type, videoId)
            var whole = addons.isNotEmpty()
            val streams = addons.flatMap { addon ->
                turn()
                runCatching { addon.streams(type, videoId, allowTorrents = supportsTorrentPlayback).playable }
                    .onFailure { whole = false; android.util.Log.w("Alder", "next episode: ${addon.name} failed", it) }.getOrDefault(emptyList())
            }
            android.util.Log.i("Alder", "next episode: ${streams.size} sources")
            return Ready(account, videoId, System.currentTimeMillis(), streams, whole)
        }

        private fun check(before: Ready) {
            var now = before.copy(checked = null, subtitles = null, chapters = null)
            var asked = false
            fun ask() { asked = true; now = find() }
            if (!now.usable) ask()
            var tries = 0
            while (true) {
                val first = queue(context, now, metaId).firstOrNull()?.stream
                if (first == null || tries == StreamsResolver.TRY) {
                    if (asked) { keep(now.copy(tryAt = later(WORKS_FOR))); return }
                    ask() // the links may just be too old
                    tries = 0
                    continue
                }
                // Not tried: a torrent would take from this episode, and a file the debrid service must download first gives a clip.
                val link = if (!first.opensAtOnce || first.debrid?.cached == false) null else { turn(); tries++; look(first) }
                if (link == Link.NO_ANSWER) { keep(now.copy(tryAt = later(REST))); return }
                if (link == Link.GONE) { now = now.copy(dead = now.dead + first.url); continue }
                android.util.Log.i("Alder", "next episode: ${if (link == null) "source chosen" else "link works"}")
                now = keep(now.copy(checked = first, tryAt = later(WORKS_FOR)))
                turn()
                val found = runCatching { addonSubtitles(account, type, videoId, first, language) }.getOrNull()
                if (subtitlesOn) found?.firstOrNull { Languages.same(it.lang, language) }?.let {
                    turn()
                    runCatching { SubtitleFiles.prepare(File(context.cacheDir, "subtitles"), it) }
                }
                now = keep(now.copy(subtitles = found))
                if (link != null) { turn(); keep(now.copy(chapters = MkvChapters.fetch(first.url, first.headers))) }
                return
            }
        }

        private fun later(ms: Long) = System.currentTimeMillis() + ms

        /** Asks for the first bytes of [stream] only, and reads none of them. */
        private fun look(stream: Stream): Link = runCatching {
            val host = URL(stream.url).host
            var url = URL(stream.url)
            repeat(MOVES) {
                val c = url.openConnection() as HttpURLConnection
                try {
                    c.instanceFollowRedirects = false
                    c.useCaches = false
                    c.connectTimeout = 8_000
                    c.readTimeout = 15_000 // the debrid service may have to look the file up
                    c.setRequestProperty("User-Agent", Http.userAgent)
                    // The add-on's headers may carry a key: only the host it named gets them.
                    if (url.host == host) stream.headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
                    c.setRequestProperty("Range", "bytes=0-1")
                    val code = c.responseCode
                    if (code !in 301..308) {
                        val length = c.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                            ?: c.getHeaderField("Content-Length")?.toLongOrNull().takeIf { code == 200 } ?: 0L
                        return@runCatching linkOf(code, c.contentType, length, stream.size)
                    }
                    url = URL(url, c.getHeaderField("Location") ?: return@runCatching Link.GONE)
                } finally { c.disconnect() }
            }
            Link.GONE
        }.getOrDefault(Link.NO_ANSWER)
    }

    private const val MOVES = 6 // redirects
}

/**
 * The add-ons' subtitle files for a video, best with its [stream] known. Every language: [language] and English first, three
 * files from each add-on in its order, then one file for each other language by name, so the list stays short enough for a
 * remote. Blocks.
 */
internal fun addonSubtitles(key: String, type: String, videoId: String, stream: Stream?, language: String): List<Subtitle> {
    val all = Stremio.addons(key).filter { it.serves("subtitles", type, videoId) }
        .flatMap { a -> runCatching { a.subtitles(type, videoId, stream) }
            .onFailure { android.util.Log.w("Alder", "subtitles from ${a.name} failed", it) }.getOrDefault(emptyList()) }
    return all.groupBy { Languages.code(it.lang) ?: it.lang }.entries
        .sortedWith(compareBy({ it.key != language }, { it.key != "en" }, { Languages.name(it.key) }))
        // The limit is per add-on: with one limit for all, OpenSubtitles' files filled it and SubDL's never showed.
        .flatMap { (code, files) -> files.groupBy { it.addon }.values.flatMap { it.take(if (code == language || code == "en") 3 else 1) } }
}
