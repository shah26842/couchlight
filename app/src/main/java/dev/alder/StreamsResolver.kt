package dev.alder

import android.content.SharedPreferences
import org.json.JSONObject
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.audio.AudioCapabilities
import java.util.concurrent.Executor

interface Cancellable {
    fun cancel()
}

internal data class PlaybackSource(val stream: Stream, val language: String? = null)

/**
 * The source each video last played, so Resume starts it at once instead of asking every add-on again. Links can expire:
 * one that fails is forgotten, and the add-ons are asked as usual.
 */
internal object LastSource {
    private const val KEEP = 200
    class Saved(val source: PlaybackSource, val durationMs: Long)

    fun save(prefs: SharedPreferences, videoId: String, source: PlaybackSource, durationMs: Long, now: Long = System.currentTimeMillis()) {
        val json = JSONObject().put("stream", source.stream.toJson()).put("language", source.language)
            .put("durationMs", durationMs.coerceAtLeast(0L)).put("at", now)
        val old = prefs.all.filterKeys { it.startsWith("stream:") && it != "stream:$videoId" }
            .map { (key, value) -> key to (runCatching { JSONObject(value as String).optLong("at") }.getOrDefault(0L)) }
            .sortedByDescending { it.second }.drop(KEEP - 1)
        prefs.edit().apply { old.forEach { remove(it.first) } }.putString("stream:$videoId", json.toString()).apply()
    }

    fun of(prefs: SharedPreferences, videoId: String): Saved? = prefs.getString("stream:$videoId", null)?.let {
        runCatching {
            val json = JSONObject(it)
            Saved(PlaybackSource(Stream.read(json.getJSONObject("stream")), json.text("language")), json.optLong("durationMs"))
        }.getOrNull()
    }

    fun forget(prefs: SharedPreferences, videoId: String) = prefs.edit().remove("stream:$videoId").apply()

    /** A debrid service answers a link it no longer has with a short "not available" clip: a very different length. */
    fun otherVideo(savedMs: Long, nowMs: Long) = savedMs > 0 && nowMs > 0 && kotlin.math.abs(savedMs - nowMs) > savedMs / 10
}

object StreamsResolver {
    const val TRY = 3
    const val SLOW_WAIT = 5_000L // ms slow add-ons get before the largest file known by then plays

    /**
     * Whether a source may be chosen from [answers] (null: still asked). By size that's once every add-on answered, for a slow
     * one often has the largest file, or once they [waited] long enough.
     */
    internal fun mayChoose(answers: Array<List<Stream>?>, bySize: Boolean, waited: Boolean): Boolean =
        !bySize || waited || answers.all { it != null }

    fun rank(
        context: Context,
        streams: List<Stream>,
        videoId: String,
        metaId: String?,
        maxHeight: Int = 0
    ): List<Stream> {
        val prefs = context.getSharedPreferences("sources", Context.MODE_PRIVATE)
        val file = prefs.getString("file:$videoId", null)
        val binge = metaId?.let { prefs.getString("binge:$it", null) }
        val tv = Device.of(context)
        if (bySize(context, maxHeight)) return rankBySize(streams, tv, file, Settings.preferredAudio(context, metaId))
        return rank(streams, tv, Settings.displayHeight(context), file, binge, maxHeight > 0, preference(context))
    }

    /** Settings › Sort sources › Size, except when the player asks for a lower quality because this one keeps stopping. */
    fun bySize(context: Context, maxHeight: Int = 0) = maxHeight == 0 && Settings.sourcesBySize(context)

    /**
     * The largest file first. Before size come only: the file this video last played, and what would play badly here
     * (peers instead of a link, a file the debrid service doesn't have yet, burnt-in subtitles or 3D, Dolby Vision this TV can't show, audio in another language).
     */
    internal fun rankBySize(streams: List<Stream>, tv: Device, file: String?, language: String): List<Stream> =
        streams.sortedWith(compareBy<Stream> { it.torrent != null }
            .thenBy { it.torrent != null && it.seeders == 0 }
            .thenByDescending { file != null && it.filename == file }
            .thenBy { it.debrid?.cached == false } // the debrid service must download it first: only a short clip plays
            .thenBy { it.awkward }
            .thenBy { it.dolbyVisionOnly && !tv.dolbyVision }
            .thenBy { if (streamSpeaks(it, language)) 0 else if (streamSpeaks(it, "en")) 1 else 2 }
            .thenByDescending { it.size })

    internal fun rank(
        streams: List<Stream>,
        tv: Device,
        displayOverride: Int,
        file: String?,
        binge: String?,
        lower: Boolean,
        prefer: (Stream) -> Int
    ): List<Stream> {
        val displayHeight = if (displayOverride > 0) displayOverride else tv.height
        // P2P after every direct or debrid source: peers start slower and can't be checked first.
        // A P2P source its add-on says nobody shares (👤 0) can't start: after every other.
        return streams.sortedWith(compareBy<Stream> { it.torrent != null }
            .thenBy { it.torrent != null && it.seeders == 0 }
            .thenByDescending { if (lower) it.height else 0 }
            .thenByDescending { file != null && it.filename == file }
            .thenByDescending { binge != null && it.bingeGroup == binge }
            .thenBy { it.awkward }
            .thenBy { it.dolbyVisionOnly && !tv.dolbyVision }
            .thenByDescending { it.fit(tv, displayHeight) }
            .thenByDescending(prefer)
            // Among equally preferred sources, the sharpest picture the TV can show, not the add-on's first.
            .thenByDescending { if (it.height <= displayHeight) it.height else 0 }
            .thenByDescending { if (it.torrent != null) it.seeders ?: 0 else 0 })
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun preference(context: Context): (Stream) -> Int {
        val release = Settings.release(context)
        val hdr = Settings.hdrPref(context)
        val surround = Settings.surroundPref(context)
        val dub = Settings.dub(context)
        val language = Settings.audioLanguage(context)
        val audio = if (Settings.decodeAudio(context)) null else AudioCapabilities.getCapabilities(context, AudioAttributes.DEFAULT, null)
        val trueHd = audio?.supportsEncoding(C.ENCODING_DOLBY_TRUEHD) == true
        val dtsHd = audio?.supportsEncoding(C.ENCODING_DTS_HD) == true
        return { s ->
            when (release) {
                "remux" -> if (s.remux) 3 else if (s.bluray) 1 else 0
                "encode" -> if (s.remux) -2 else if (s.bluray || s.web) 2 else 0
                "web" -> if (s.web && !s.remux) 2 else if (s.remux) -2 else 0
                else -> 0
            } + when (hdr) {
                "dv" -> if (s.dolbyVision) 2 else if (s.hdr) 1 else 0
                "hdr10" -> if (s.hdr) 2 else 0
                else -> 0
            } + (if (surround == "prefer" && s.surroundAudio) 1 else 0) + when (dub) {
                "original" -> if (s.dubbed) -2 else 0
                "mine" -> if (s.mentions(language)) 2 else if (s.multiAudio && s.audioLanguages.isEmpty()) 1 else 0
                else -> 0
            } + if ((trueHd && s.trueHdAudio) || (dtsHd && s.dtsHdAudio)) 1 else 0
        }
    }

    fun wanted(context: Context, s: Stream, maxHeight: Int = 0): Boolean {
        val limitHeight = maxHeight.takeIf { it > 0 } ?: Settings.maxHeight(context)
        val maxBytes = Settings.maxSizeGb(context) * 1_073_741_824L
        return (limitHeight == 0 || s.height == 0 || s.height <= limitHeight) &&
            (maxBytes == 0L || s.size == 0L || s.size <= maxBytes) &&
            (Settings.hdr(context) || !s.isHdr) && !s.cam
    }

    internal fun automaticLanguages(context: Context, metaId: String?): List<String> =
        if (Settings.dub(context) == "mine") languageOrder(Settings.preferredAudio(context, metaId), Settings.fallbackAudio(context))
        else emptyList()

    internal fun languageOrder(preferred: String, fallback: String): List<String> =
        if (fallback.isEmpty()) listOf(preferred) else listOf(preferred, fallback, "en").distinctBy(Languages::base)

    internal fun matchesAutomaticLanguage(stream: Stream, language: String): Boolean =
        Languages.base(language) in stream.audioLanguages ||
            (Languages.base(language) == "en" && stream.audioLanguages.isEmpty())

    internal fun playbackQueue(ranked: List<Stream>, languages: List<String>, most: Int = TRY): List<PlaybackSource> =
        if (languages.isEmpty()) ranked.take(most).map { PlaybackSource(it) }
        else languages.flatMap { language ->
            ranked.filter { matchesAutomaticLanguage(it, language) }.map { PlaybackSource(it, language) }
        }

    /**
     * Stream add-ons for [type] and [videoId]: the active profile's [own] add-ons first, then [lent] household
     * add-ons whose transport URL and id do not match an own add-on so a lender config never shadows own settings.
     */
    internal fun mergeStreamAddons(own: List<Addon>, lent: List<Addon>, type: String, videoId: String): List<Addon> {
        val ownServing = own.filter { it.serves("stream", type, videoId) }
        val household = lent.filter { it.serves("stream", type, videoId) }.distinctBy { it.id }
        return ownServing + household.filterNot { h ->
            ownServing.any {
                (it.transportUrl.isNotEmpty() && it.transportUrl == h.transportUrl) ||
                    (it.id.isNotEmpty() && it.id == h.id)
            }
        }
    }

    /** The add-ons to ask for sources, those that others in the household share too. Blocks. */
    internal fun serving(key: String, lenders: List<Profile>, type: String, videoId: String): List<Addon> {
        val own = Stremio.addons(key).filter { it.providesStreams }
        val lent = lenders.flatMap { lender ->
            runCatching {
                (Stremio.savedAddons(lender.authKey) ?: Stremio.addons(lender.authKey)).filter { it.shareable }
            }.getOrDefault(emptyList())
        }
        return mergeStreamAddons(own, lent, type, videoId)
    }

    internal fun resolve(
        context: Context,
        type: String,
        videoId: String,
        metaId: String,
        authKey: String?,
        maxHeight: Int = 0,
        all: Boolean = false, // wait for every add-on (10 seconds after the first source at most), and return more sources
        executor: Executor = Screen.pool,
        mainHandler: Handler = Handler(Looper.getMainLooper()),
        onPreferredReady: (List<PlaybackSource>) -> Unit,
        onReady: (List<PlaybackSource>) -> Unit,
        onFallback: () -> Unit
    ): Cancellable {
        val key = authKey ?: run {
            mainHandler.post(onFallback)
            return object : Cancellable { override fun cancel() {} }
        }

        var canceled = false
        var started = false
        var preferredStarted = false
        var waitingForEarlier = false
        val tv = Device.of(context)
        val languages = automaticLanguages(context, metaId)
        val bySize = bySize(context, maxHeight)
        val eligible: (Stream) -> Boolean = { it.isVideo && it.playableOn(tv) && wanted(context, it, maxHeight) }

        val cancellable = object : Cancellable {
            override fun cancel() {
                canceled = true
            }
        }

        val lenders = Profiles.streamLenders(context)

        executor.execute {
            if (canceled) return@execute
            val res = runCatching { serving(key, lenders, type, videoId) }

            val addons = res.getOrNull().orEmpty()
            if (addons.isEmpty()) {
                mainHandler.post { if (!canceled) onFallback() }
                return@execute
            }

            val answers = arrayOfNulls<List<Stream>>(addons.size)
            val waits = bySize && !all // with all, its own longer wait counts
            var waited = false

            fun tryStart(allowGaps: Boolean = false) {
                if (canceled || started || !mayChoose(answers, waits, waited)) return
                val pending = answers.any { it == null }
                val preferredOnly = pending && languages.isNotEmpty()
                if (preferredOnly && preferredStarted) return
                if (all && pending && !allowGaps) return
                val ready = readyStreams(answers, allowGaps || bySize)
                val ranked = rank(context, ready.filter(eligible), videoId, metaId, maxHeight)
                // A known preferred-language source can start now. Fallbacks wait for every add-on.
                if (preferredOnly) {
                    val preferred = playbackQueue(ranked, languages.take(1))
                    if (preferred.isEmpty()) return
                    preferredStarted = true
                    onPreferredReady(preferred)
                    return
                }
                val best = playbackQueue(ranked, languages, if (all) 10 else TRY)
                if (best.isEmpty() && pending) return
                if (best.isEmpty()) {
                    started = true
                    onFallback()
                    return
                }
                started = true
                onReady(best)
            }

            if (waits) mainHandler.postDelayed({ waited = true; tryStart() }, SLOW_WAIT)
            addons.forEachIndexed { i, addon ->
                executor.execute {
                    if (canceled) return@execute
                    val streamsResult = runCatching {
                        addon.streams(type, videoId, allowTorrents = languages.isNotEmpty() && supportsTorrentPlayback)
                    }
                    mainHandler.post {
                        if (canceled) return@post
                        answers[i] = streamsResult.getOrNull()?.playable.orEmpty()
                        if (answers.all { it != null }) {
                            tryStart(allowGaps = true)
                        } else {
                            tryStart(allowGaps = false)
                            val preferred = languages.firstOrNull()
                            if (!waits && !started && !preferredStarted && !waitingForEarlier && readyStreams(answers, true).any {
                                eligible(it) && (preferred == null || matchesAutomaticLanguage(it, preferred))
                            }) {
                                waitingForEarlier = true
                                mainHandler.postDelayed({ tryStart(allowGaps = true) }, if (all) 10_000 else 800)
                            }
                        }
                    }
                }
            }
        }

        return cancellable
    }
}
