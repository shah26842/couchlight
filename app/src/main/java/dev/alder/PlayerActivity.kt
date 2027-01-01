package dev.alder

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.TextUtils
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.text.Cue
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import android.os.Looper
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleExtractor
import androidx.media3.common.text.CueGroup
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** The year this episode came out, when it's known. */
internal fun episodeYear(video: Video): String? = video.released?.take(4)?.takeIf { it.matches(Regex("\\d{4}")) }

internal fun lowerSourceHeight(height: Int): Int? = listOf(1080, 720, 480).firstOrNull { it < height }
/** The episodes of the season that [videoId] is in, as far as they have aired; none when it isn't in [videos]. */
internal fun seasonEpisodes(videos: List<Video>, videoId: String): List<Video> {
    val now = videos.firstOrNull { it.id == videoId } ?: return emptyList()
    return videos.filter { it.season == now.season && (it.id == videoId || isEpisodeAired(it.released)) }
}

/**
 * Whether [durationMs] is the clip a debrid service sends for a file it still has to download, not the video itself:
 * two minutes at most, for a file of over 200 MB or a title that [usualMs] says is longer than ten.
 */
internal fun placeholderClip(durationMs: Long, size: Long, usualMs: Long) =
    durationMs in 1L..120_000L && (size > 200_000_000L || usualMs > 10 * 60_000L)
internal fun plausibleEpisode(durationMs: Long) = durationMs >= 2 * 60_000L

// Fall-asleep protection: episodes that end in a row with no remote key pressed are counted, and the next one waits
// behind "Still watching?" instead of streaming all night (debrid traffic, and Stremio's watched ticks).
internal const val QUIET_EPISODES = 3
internal const val SLEEP_TIMER = 60 * 60_000L
/** [endedQuietly] episodes in a row, this one included, ended with no key pressed: ask before the next one. */
internal fun askStillWatching(endedQuietly: Int) = endedQuietly >= QUIET_EPISODES
/** The Sleep row's value in Audio & subtitles: "Off", "After this episode" or "In 42 min". The screen passes its words. */
internal fun sleepLabel(stopAfter: Boolean, sleepAt: Long, now: Long,
                        afterEpisode: String = "After this episode", inMinutes: String = "In %1\$d min", off: String = "Off") = when {
    stopAfter -> afterEpisode
    sleepAt > now -> inMinutes.format(((sleepAt - now + 59_999) / 60_000).toInt())
    else -> off
}

internal fun formatTiming(delay: Long, onTime: String = "On time",
                          earlier: String = "%1\$+.2f s  earlier", later: String = "%1\$+.2f s  later") = when {
    delay == 0L -> onTime
    delay < 0L -> earlier.format(delay / 1000f)
    else -> later.format(delay / 1000f)
}

/** Holds track data for display and smart pinning in the Audio & Subtitles overlay. */
internal data class TrackChoice(
    val id: String,
    val name: String,
    val tag: String = "",
    val langCode: String? = null,
    val isSelected: Boolean = false,
    val isOff: Boolean = false
)

/**
 * Pinned vs more tracks for fast TV D-pad access:
 * 1. Off (if present)
 * 2. Active / selected track
 * 3. Device / preferred language track (if found and not already pinned)
 * 4. Recent language tracks (in order of recency, if found and not already pinned)
 * 5. All remaining tracks stay in `more` in their original order.
 */
internal fun partitionPinnedTracks(
    tracks: List<TrackChoice>,
    preferredLang: String?,
    recentLangs: List<String>
): Pair<List<TrackChoice>, List<TrackChoice>> {
    val pinned = mutableListOf<TrackChoice>()
    val seen = mutableSetOf<String>()

    fun pin(track: TrackChoice) {
        if (seen.add(track.id)) {
            pinned.add(track)
        }
    }

    // 1. Off track first
    tracks.firstOrNull { it.isOff }?.let { pin(it) }

    // 2. Currently selected track (if not Off)
    tracks.firstOrNull { it.isSelected && !it.isOff }?.let { pin(it) }

    // 3. Preferred language track
    if (!preferredLang.isNullOrBlank()) {
        tracks.firstOrNull { !it.isOff && Languages.match(it.langCode, preferredLang) > 0 && it.id !in seen }?.let { pin(it) }
    }

    // 4. Recently used language tracks
    for (recent in recentLangs) {
        if (recent.isBlank()) continue
        tracks.firstOrNull { !it.isOff && Languages.match(it.langCode, recent) > 0 && it.id !in seen }?.let { pin(it) }
    }

    // 5. Remaining tracks
    val more = tracks.filter { it.id !in seen }
    return pinned to more
}

/** Updates recent languages with [newLang] at the front, deduplicated and capped at [maxCount]. */
internal fun updateRecentLanguages(recents: List<String>, newLang: String, maxCount: Int = 3): List<String> {
    val code = Languages.code(newLang) ?: newLang.trim().lowercase()
    if (code.isBlank() || code == "und") return recents
    val list = recents.filterNot { Languages.same(it, code) || it.equals(code, ignoreCase = true) }.toMutableList()
    list.add(0, code)
    return list.take(maxCount)
}

/** Chunks a list of tracks into rows for a multi-column grid. */
internal fun <T> chunkGrid(tracks: List<T>, columns: Int = 3): List<List<T>> {
    require(columns > 0)
    return tracks.chunked(columns)
}

/** "Ends 21:40", under the player's clock: not for trailers and live channels. */
internal fun playerEndTime(endClock: String?, isTrailer: Boolean, isLive: Boolean, endsAt: String = "Ends %1\$s"): String =
    endClock?.takeIf { it.isNotBlank() && !isTrailer && !isLive }?.let { endsAt.format(it) }.orEmpty()

/**
 * What the player shows beside the length: the resolution, then the video and audio format in one, each only when known
 * ("2160p", "HEVC  ·  Dolby Atmos").
 */
internal fun playerBadges(
    stream: Stream?,
    videoHeight: Int = 0,
    videoWidth: Int = 0,
    videoMime: String? = null,
    audioMime: String? = null,
    audioLabel: String? = null,
): List<String> {
    // Widescreen films are stored without black bars (4K scope is 3840 x 1608), so the width's 16:9 height counts too.
    val height = maxOf(videoHeight.takeIf { it > 0 } ?: stream?.height ?: 0, videoWidth * 9 / 16)
    // Midway between sizes: a file cropped a few pixels (3836 or 1916 wide) keeps its class.
    val resolution = when {
        height >= 1800 -> "2160p"
        height >= 1260 -> "1440p"
        height >= 900 -> "1080p"
        height >= 600 -> "720p"
        height > 0 -> "${height}p"
        else -> null
    }
    val words = "${stream?.filename.orEmpty()} ${stream?.title.orEmpty()} ${stream?.description.orEmpty()} ${audioLabel.orEmpty()}".lowercase()
    fun named(pattern: String) = Regex(pattern).containsMatchIn(words)
    val video = when (videoMime) {
        MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
        MimeTypes.VIDEO_H265 -> "HEVC"
        MimeTypes.VIDEO_H264 -> "H.264"
        MimeTypes.VIDEO_AV1 -> "AV1"
        MimeTypes.VIDEO_VP9 -> "VP9"
        null -> when {
            named("hevc|[xh].?265") -> "HEVC"
            named("\\bavc\\b|[xh].?264") -> "H.264"
            named("\\bav1\\b") -> "AV1"
            else -> null
        }
        else -> null
    }
    // The file name describes the main audio track. Once the playing track is known, the name only refines its own
    // codec family (Matroska reports Atmos as plain E-AC-3, DTS-HD MA as DTS), so an AAC commentary is not Atmos.
    val unknown = audioMime == null
    val dolbyTrack = unknown || audioMime == MimeTypes.AUDIO_E_AC3 || audioMime == MimeTypes.AUDIO_TRUEHD
    val dtsTrack = audioMime?.startsWith("audio/vnd.dts") == true
    val audio = when {
        audioMime == MimeTypes.AUDIO_E_AC3_JOC || (dolbyTrack && "atmos" in words) -> "Dolby Atmos"
        audioMime == MimeTypes.AUDIO_TRUEHD || (unknown && "truehd" in words) -> "Dolby TrueHD"
        (unknown || dtsTrack) && named("dts[-_.: ]?x\\b") -> "DTS:X"
        audioMime == MimeTypes.AUDIO_DTS_HD || ((unknown || dtsTrack) && named("dts[-_.: ]?hd")) -> "DTS-HD"
        dtsTrack || (unknown && named("\\bdts\\b")) -> "DTS"
        audioMime == MimeTypes.AUDIO_E_AC3 || audioMime == MimeTypes.AUDIO_AC3 ||
            (unknown && named("\\b(ddp?|e-?ac-?3|ac-?3|dolby.?digital)(\\b|\\d)")) -> "Dolby Digital"
        audioMime == MimeTypes.AUDIO_AAC || (unknown && named("\\baac")) -> "AAC"
        audioMime == MimeTypes.AUDIO_FLAC || (unknown && named("\\bflac")) -> "FLAC"
        audioMime == MimeTypes.AUDIO_OPUS || (unknown && named("\\bopus")) -> "Opus"
        audioMime == MimeTypes.AUDIO_MPEG -> "MP3"
        else -> null
    }
    return listOfNotNull(resolution, listOfNotNull(video, audio).joinToString(Screen.DOT).ifEmpty { null })
}

internal class PlaybackCheckpoint {
    var handedOff: Boolean = false
        private set
    var resumeOnReturn: Boolean = false
        private set
    private var pauseCommitted = false
    private var externalCommitted = false

    fun onHandOffStarted() {
        handedOff = true
        resumeOnReturn = false
    }

    fun onHandOffCancelled() {
        handedOff = false
    }

    fun captureResumeOnPause(playWhenReady: Boolean, finishing: Boolean) {
        resumeOnReturn = playWhenReady && !finishing && !handedOff
    }

    /** The TV went off or the viewer went to another app: when they're back, the viewer starts playback again, not the player. */
    fun stayPaused() {
        resumeOnReturn = false
    }

    fun consumeResumeOnReturn(finishing: Boolean, destroyed: Boolean, prepared: Boolean): Boolean {
        val shouldResume = resumeOnReturn && !finishing && !destroyed && !handedOff && prepared
        resumeOnReturn = false
        return shouldResume
    }

    fun onResume(finishing: Boolean) {
        if (!handedOff && !externalCommitted && !finishing) {
            pauseCommitted = false
        }
    }

    fun commitOnPause(eligible: Boolean, action: () -> Unit): Boolean {
        if (!eligible || handedOff || pauseCommitted || externalCommitted) return false
        pauseCommitted = true
        action()
        return true
    }

    fun commitExternal(eligible: Boolean, action: () -> Unit): Boolean {
        if (!eligible || externalCommitted) return false
        externalCommitted = true
        pauseCommitted = true
        action()
        return true
    }
}

internal fun commitStopCheckpoint(
    record: () -> JSONObject?,
    nextVideoId: String?,
    push: (JSONObject) -> Unit,
    stop: (JSONObject, String?) -> Unit = Library::stopped,
): Boolean {
    val recorded = record() ?: return false
    val snapshot = JSONObject(recorded.toString())
    stop(snapshot, nextVideoId)
    push(snapshot)
    return true
}

internal fun selectedSubtitleTrackIndex(
    disabled: Boolean,
    addonSelected: Boolean,
    embeddedCount: Int,
    embeddedSelectedIndex: Int,
    addonSubUrls: List<String>,
    chosenSubUrl: String?,
): Int = when {
    disabled -> 0
    addonSelected -> {
        val idx = if (chosenSubUrl == null) -1 else addonSubUrls.indexOfFirst { it == chosenSubUrl }
        if (idx >= 0) 1 + embeddedCount + idx else -1
    }
    embeddedSelectedIndex >= 0 -> 1 + embeddedSelectedIndex
    else -> 0
}

/** A later subtitle round never clears files that an earlier successful round found when this round fails or is empty. */
internal fun subtitleListForRound(previous: List<Subtitle>, result: Result<List<Subtitle>>): List<Subtitle> {
    val incoming = result.getOrNull() ?: return previous
    return incoming.ifEmpty { previous }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class OffsettableTextRenderer(
    private val delegate: TextRenderer
) : Renderer by delegate, RendererCapabilities by delegate {
    @Volatile
    var offsetUs: Long = 0L

    override fun getName(): String = delegate.name
    override fun getTrackType(): Int = delegate.trackType
    override fun getCapabilities(): RendererCapabilities = this

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        delegate.render(maxOf(0L, positionUs - offsetUs), elapsedRealtimeUs)
    }

    override fun resetPosition(positionUs: Long, join: Boolean) {
        delegate.resetPosition(maxOf(0L, positionUs - offsetUs), join)
    }
}

// ExoPlayer with our own controls (buildControls) and audio/subtitle panel (openOptions). Resumes where Stremio says you stopped and
// writes progress back to the account, so Continue Watching matches on every device.
// It gets a short list of sources: one that fails, or hasn't shown a picture after START_WAIT, gives way to the next
// at the same second, and when the list runs out the sources page opens. Network blips are retried first, twice
// after 1.5 s (NuvioTV's rule), so a dropped connection doesn't cost the source.
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlayerActivity : Screen() {
    private lateinit var player: ExoPlayer
    private lateinit var view: PlayerView
    private val type by lazy { intent.getStringExtra("type") ?: "movie" }
    private val videoId by lazy { intent.getStringExtra("videoId")!! }
    private val metaId by lazy { metadataId(intent.getStringExtra("id")!!, videoId) }
    private val libraryId by lazy { intent.getStringExtra("libraryId") ?: intent.getStringExtra("id")!! }
    private val isTrailer by lazy { intent.getBooleanExtra("isTrailer", false) }

    private var item: JSONObject? = null
    private var provisionalProgress = false
    private var lastSourceFailure: Failure? = null
    private var lastPosition = 0L
    private var ticks = 0

    @Volatile private var sources: List<PlaybackSource> = emptyList()
    private val currentSource get() = sources.getOrNull(at)
    private var resolvingStreams: Cancellable? = null
    private var failureWhileFindingSources: Failure? = null
    // Playing the source this video used last time: asks the add-ons after all, once, if that one fails.
    private var findSources: (() -> Unit)? = null
    private var rememberedMs = 0L
    private var lookUp: ((all: Boolean) -> Unit)? = null
    private var askedAll = false
    private lateinit var backdropArt: ImageView
    private lateinit var backdropShade: FrameLayout
    @Volatile private var at = 0 // the source playing
    private var retries = 0 // network retries on this source
    private var asHls = false // tried as HLS: live and IPTV links often hide the playlist behind a plain URL
    private var started = false // a picture has shown
    private var startMessage = "" // under the title while this source starts: only why the last one failed, never its name
    private var watched = false // any source showed a picture this time: only then is progress saved
    private val checkpoint = PlaybackCheckpoint()
    private val tvOff by lazy { TvOff(this, main, ::tvWentOff) }
    private var wentOff = false // the TV went off since it last played
    private val handedOff get() = checkpoint.handedOff // this source went to another video app (Settings › Video player)
    private var externalUnavailable = false
    private var startAt = 0L
    private var prepared = false
    private var paused = false
    private var stopped = false // Alder is behind another app: a late load must not start the sound
    private var pendingForegroundAction: (() -> Unit)? = null
    // The current source's link (Stream.open), the source it belongs to, and the one still opening (a torrent's engine).
    private var opened: Opened? = null
    private var openedFor: PlaybackSource? = null
    private var opening: PlaybackSource? = null
    private val openLock = Any()
    @Volatile private var destroyed = false
    private val inFlightOpened = mutableListOf<Opened>()
    private var startWait = START_WAIT
    // Stremio's resume point when it differs from the TV's copy; used once the picture shows and the file can seek.
    private var lateResume: Long? = null
    private lateinit var titleCard: TitleCard
    private lateinit var stallPanel: FrameLayout
    private lateinit var screen: FrameLayout
    private lateinit var pausedShade: View
    // Subtitles from addons (OpenSubtitles): offered in Playback options after the file's own. Picking one reloads the
    // source from the same second with that file attached, then selects it once its track shows up.
    private var addonSubs: List<Subtitle> = emptyList()
    private var refreshOptionsSubtitles: (() -> Unit)? = null
    private var chosenSub: Subtitle? = null
    private val readySubs = mutableMapOf<String, SubtitleFiles.Ready?>() // add-on subtitle link -> local UTF-8 file
    private var selectAddonSub = false
    // The languages to start with: what was picked in Audio & subtitles for this title before (the next episode, a
    // resume), else the profile's Settings. Picks in the menu change them, are kept for the title, and hold when the
    // player moves to another source.
    private var wantAudio = ""
    private var audioChosenByViewer = false
    private val requiredAudioLanguage get() = currentSource?.language?.takeUnless { audioChosenByViewer }
    private var wantSub = ""
    private var subsOn = true
    private var viewerAddonSub = false // the viewer chose the addon file, over the file's own in the same language
    private val dialogueProcessor = DialogueAudioProcessor()
    @Volatile private var decodeAudio = false
    @Volatile private var retryWithPcm = false
    private var pickedSub: String? = null // the exact subtitle picked for this video before: "addon:<url>" or "file:<track id>"
    // Timing for subtitles (in the file or from add-ons): offset is applied directly to the TextRenderer live.
    private var subDelay = 0L
    private var textRenderer: OffsettableTextRenderer? = null
    private var subPref = "on"
    private var rememberedSubtitles: String? = null

    // A series' episodes (for the next one and Stremio's watched ticks), from the meta addon's saved answer when there is one.
    private var meta: Meta? = null
    private val episodic get() = hasEpisodes(type, meta?.videos)
    private var tickedWatched = false
    // "Up next": offered during credits; the current episode keeps playing until the viewer chooses the next one.
    private lateinit var upNextPanel: FrameLayout
    private var upNextDismissed = false
    private var stillFetched = false // the next episode's picture, a minute before it's needed
    private val loads = androidx.media3.common.PriorityTaskManager() // what's done for the next episode waits while this one loads
    private var settled = 0L // ms this source has played without a stall
    private var readyChapters: Pair<Stream, List<MkvChapter>>? = null // of this episode, read before it started
    private var handsOver = false // the next episode's player starts right after this one
    private var goesOn = false // another video, or another source of this one, starts right after this one
    private var unsent = false // played since Stremio last heard of it
    // "Still watching?": episodes before this one that ended with no key pressed (carried in the intent from one
    // episode to the next, and to another source), and the sleep choices: stop when this one ends, or pause at sleepAt.
    private lateinit var stillPanel: FrameLayout
    private var quiet = 0
    private var stopAfter = false
    private var sleepAt = 0L
    // The pill's other use: a source that keeps stalling (three times in a minute) is offered a lower quality once.
    private var offeringLower = false
    private val stalls = ArrayDeque<Long>()
    private var seekedAt = 0L
    private val loadingTask = object : Runnable {
        override fun run() {
            if (!titleCard.up || player.playbackState != Player.STATE_BUFFERING) return
            showLoading(if (started) getString(R.string.player_loading) else startMessage)
        }
    }
    private val startTimeout = Runnable {
        if (started) return@Runnable
        android.util.Log.w("Alder", "source ${at + 1}/${sources.size} timed out, state ${player.playbackState}")
        next(Failure.TIMEOUT)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = authKey ?: return finish()
        val sourcesJson = intent.getStringExtra("sources")
        if (!sourcesJson.isNullOrBlank()) {
            sources = JSONArray(sourcesJson).objects().map { PlaybackSource(Stream.read(it)) }
        }
        if (sources.isEmpty() && isTrailer) return finish()
        // The next episode, whose sources the last one found: they are chosen now, by the settings and the release that count now.
        val ready = if (sources.isEmpty() && intent.getBooleanExtra(NextReady.EXTRA, false)) NextReady.take(key, videoId) else null
        if (ready != null) sources = NextReady.queue(this, ready, metaId)
        val last = if (sources.isEmpty() && intent.getIntExtra("maxHeight", 0) == 0)
            LastSource.of(getSharedPreferences("sources", MODE_PRIVATE), videoId)?.takeIf { StreamsResolver.wanted(this, it.source.stream) } else null
        if (last != null) { sources = listOf(last.source); rememberedMs = last.durationMs }
        readyChapters = ready?.chapters?.let { chapters -> ready.checked?.to(chapters) }
        decodeAudio = Settings.decodeAudio(this)
        dialogueProcessor.enabled = Settings.clearDialogue(this)
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                playbackAudioSink(context, dialogueProcessor) { decodeAudio || retryWithPcm }

            override fun buildTextRenderers(
                context: Context,
                output: TextOutput,
                outputLooper: Looper,
                extensionRendererMode: Int,
                out: java.util.ArrayList<Renderer>
            ) {
                val list = java.util.ArrayList<Renderer>()
                super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, list)
                val wrapped = list.map { r ->
                    if (r is TextRenderer) {
                        OffsettableTextRenderer(r).also { textRenderer = it }
                    } else r
                }
                out.addAll(wrapped)
            }
        }.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON) // ffmpeg after the TV's own decoders
        // Start after 2 s of video and 4 s after a stall, not 1 s and 2 s: big files stall again at once on 2 s.
        val load = DefaultLoadControl.Builder().setBufferDurationsMs(DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
            DefaultLoadControl.DEFAULT_MAX_BUFFER_MS, 2_000, 4_000)
            .apply { bufferBytesFor(Runtime.getRuntime().maxMemory())?.let(::setTargetBufferBytes) }.build()
        val selector = DefaultTrackSelector(this).apply {
            setParameters(buildUponParameters().setAllowInvalidateSelectionsOnRendererCapabilitiesChange(true))
        }
        player = ExoPlayer.Builder(this, renderers).setLoadControl(load).setTrackSelector(selector)
            .setPriorityTaskManager(loads).build()
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
                android.util.Log.i("Alder", "Audio output: encoding=${audioTrackConfig.encoding}, sample rate=${audioTrackConfig.sampleRate}, channel mask=${audioTrackConfig.channelConfig}")
            }
        })
        val remembered = Settings.titleChoice(this, metaId)
        wantAudio = remembered?.audio ?: Settings.audioLanguage(this)
        subPref = Settings.subPref(this)
        rememberedSubtitles = remembered?.subtitles
        subsOn = remembered?.subtitles?.isNotEmpty() ?: (subPref != "off")
        wantSub = remembered?.subtitles?.ifEmpty { null } ?: Settings.subtitleLanguage(this)
        pickedSub = remembered?.takeIf { it.subtitleVideo == videoId }?.subtitle
        if (pickedSub != null) { subsOn = true; viewerAddonSub = pickedSub!!.startsWith("addon:") }
        // Release files carry many dubs; start in the chosen language (the TV's unless Settings says) instead of the first.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(wantAudio).setPreferredTextLanguage(wantSub).build()
        view = PlayerView(this).apply {
            player = this@PlayerActivity.player
            keepScreenOn = true
            useController = false
            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
            // Settings' size, color and background, with a shadow so text holds up on bright scenes either way.
            // A file's own font, bold, colour, box and size would overrule the viewer's: every text subtitle looks the same.
            subtitleView?.setApplyEmbeddedStyles(false)
            subtitleView?.setApplyEmbeddedFontSizes(false)
            subtitleView?.setStyle(CaptionStyleCompat(Settings.subtitleColor(context),
                if (Settings.subtitleBackground(context)) 0xB3000000.toInt() else Color.TRANSPARENT, Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, Color.BLACK, null))
            setBackgroundColor(Color.BLACK)
        }
        applyPictureFit()
        pausedShade = View(this).apply { setBackgroundColor(0x4D000000); visibility = View.GONE }
        upNextPanel = FrameLayout(this).apply { visibility = View.GONE }
        stillPanel = FrameLayout(this).apply { visibility = View.GONE }
        quiet = intent.getIntExtra("quiet", 0)
        sleepAt = intent.getLongExtra("sleepAt", 0L)
        stopAfter = intent.getBooleanExtra("stopAfter", false) // another source of this video; the next episode gets a fresh intent
        controls = buildControls()
        titleCard = TitleCard(this, intent.getStringExtra("name").orEmpty())
        titleCard.load(intent.getStringExtra("logo") ?: Images.logoFor(metaId))
        stallPanel = FrameLayout(this).apply { visibility = View.GONE }
        skip = text("", BODY, bold = true).onArt().apply {
            setPadding(dp(22), dp(12), dp(22), dp(12))
            asOffer(10)
            setOnClickListener { skipShown() }
            isFocusable = false
            visibility = View.GONE
        }
        skipNote = text("", BODY, bold = true).onArt().apply {
            setPadding(dp(22), dp(12), dp(22), dp(12))
            background = face(false, 10) // as Skip intro
            visibility = View.GONE
        }
        if (!isTrailer) fetchSegments()
        options = object : FrameLayout(this) {
            // The remote stays in the window: Down on its last row goes nowhere, not to what lies behind it.
            override fun focusSearch(focused: View?, direction: Int): View? =
                android.view.FocusFinder.getInstance().findNextFocus(this, focused, direction)
        }.apply { visibility = View.GONE }
        val (bArt, bShade) = buildBackdrop()
        backdropArt = bArt
        backdropShade = bShade
        screen = FrameLayout(this).apply {
            addView(view, FrameLayout.LayoutParams(-1, -1))
            addView(backdropArt, FrameLayout.LayoutParams(-1, -1))
            addView(backdropShade, FrameLayout.LayoutParams(-1, -1))
            addView(pausedShade, FrameLayout.LayoutParams(-1, -1))
            addView(controls, FrameLayout.LayoutParams(-1, -1))
            addView(titleCard, FrameLayout.LayoutParams(-1, -1))
            addView(options, FrameLayout.LayoutParams(-1, -1))
            addView(stallPanel, FrameLayout.LayoutParams(-1, -1))
            addView(upNextPanel, FrameLayout.LayoutParams(-1, -1))
            addView(stillPanel, FrameLayout.LayoutParams(-1, -1))
            addView(skip, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(PAD), dp(SKIP_LOW)) })
            addView(skipNote, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(PAD), dp(PAD + 40)) })
        }
        setContentView(screen)
        showLoading(getString(if (sources.isEmpty() && !isTrailer) R.string.finding_sources else R.string.player_loading))
        background({
            Stremio.savedAddons(key).orEmpty().savedMeta(type, metaId) ?: Stremio.addons(key).let { it.savedMeta(type, metaId) ?: it.meta(type, metaId) }
        }) { r ->
            meta = r.getOrNull()
            val m = meta ?: return@background
            if (!isTrailer) {
                fetchSegments() // anime episode ids get their IntroDB season and number from the meta
                if (episodic && nextVideo() == null) lookForNext()
            }
            val episode = if (isTrailer) null else m.videos.firstOrNull { it.id == videoId }
            if (!isTrailer) nameEpisode(episode?.let { e -> e.title.ifBlank { getString(R.string.episode_number, e.episode) } })
            subtitle.text = episode?.let { "S${it.season} E${it.episode}" }.orEmpty()
            yearBadge.text = if (isTrailer) "" else (if (episode != null) episodeYear(episode) else m.year).orEmpty()
            yearBadge.visibility = if (yearBadge.text.isEmpty()) View.GONE else View.VISIBLE
            if (!started) titleCard.load(m.logo ?: Images.logoFor(m.id))
            loadLogo(m.logo ?: Images.logoFor(m.id))
            showNeighbours(m)
        }

        placeSubtitles()
        // Added after the view's own listener, so this has the last word on each new line.
        player.addListener(object : Player.Listener {
            override fun onCues(cueGroup: CueGroup) {
                cues = cueGroup.cues
                pictureText.see(cues)
                placeSubtitles()
            }
        })
        player.addListener(object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                val format = (e as? ExoPlaybackException)?.rendererFormat
                val sinkFormat = when (val cause = e.cause) {
                    is AudioSink.ConfigurationException -> cause.format
                    is AudioSink.InitializationException -> cause.format
                    is AudioSink.WriteException -> cause.format
                    else -> null
                }
                val outputFailed = audioOutputFailure(e.errorCode)
                val selected = audioGroups.firstOrNull { it.isSelected }
                val failed = audioGroups.firstOrNull { it.getTrackFormat(0) == format || it.getTrackFormat(0) == sinkFormat } ?: selected
                if (shouldRetryWithPcm(decodeAudio || retryWithPcm, outputFailed, sinkFormat?.sampleMimeType)) {
                    retryWithPcm = true
                    retryAudio(failed, "Retrying the audio track as PCM after ${e.errorCodeName}")
                    return
                }
                if ((outputFailed || format?.sampleMimeType?.let(MimeTypes::isAudio) == true) &&
                    failed != null && failedAudio.add(failed.getTrackFormat(0))) {
                    bestAudio(audioGroups)?.let {
                        retryAudio(it, "Audio track changed after ${e.errorCodeName}")
                        return
                    }
                }
                // A link that isn't a file ExoPlayer knows may be an HLS playlist without .m3u8 in its name.
                if (!asHls && e.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED) {
                    asHls = true
                    return load(position())
                }
                val failure = playbackFailure(e.errorCode, e.cause)
                if (retryable(e) && retries < RETRIES) {
                    lastSourceFailure = failure
                    FailureLog.record(FailureLog.Operation.PLAYBACK, failure)
                    retries++
                    // ExoPlayer's own retries already took about 6 s: each of ours gets a fresh START_WAIT, or the
                    // start timeout would move on to the next source before the second retry ran.
                    main.removeCallbacks(startTimeout)
                    if (!paused && !stopped) main.postDelayed(startTimeout, RETRY_WAIT + startWait)
                    main.postDelayed({ if (!isFinishing && !isDestroyed && !paused && !stopped) player.prepare() }, RETRY_WAIT)
                    return
                }
                android.util.Log.w("Alder", "source ${at + 1}/${sources.size} failed: ${e.errorCodeName}", e)
                next(failure)
            }

            override fun onRenderedFirstFrame() {
                lastSourceFailure?.let { FailureLog.record(FailureLog.Operation.PLAYBACK, it, recovered = true) }
                lastSourceFailure = null
                if (started) return
                if (player.playbackState == Player.STATE_IDLE || isClip()) return // let go of already, or skipped once it says it is ready
                started = true
                applyLateResume()
                watched = true
                retries = 0
                hideLoading()
                dismissBackdrop()
                main.removeCallbacks(startTimeout)
                player.videoFormat?.frameRate?.let(::matchFrameRate)
                refreshBadges()
                // Next time: the same release for this video, and the same group (release and quality) for the next episode.
                if (!isTrailer && sources.isNotEmpty()) {
                    val s = sources[at].stream
                    getSharedPreferences("sources", MODE_PRIVATE).edit()
                        .putString("file:$videoId", s.filename).putString("binge:$metaId", s.bingeGroup).apply()
                    if (!isLiveType(type) && !(episodic && !plausibleEpisode(player.duration)))
                        LastSource.save(getSharedPreferences("sources", MODE_PRIVATE), videoId, sources[at], player.duration)
                }
                refreshOptionsSubtitles?.invoke()
                if (!player.playWhenReady) showControls()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if ((state == Player.STATE_READY || state == Player.STATE_ENDED) && isClip()) return skipClip()
                // At the real end the next episode starts, unless the viewer chose to stop after this one, or this is the third episode in a row with no key pressed: then "Still watching?" waits.
                if (state == Player.STATE_ENDED) {
                    if (isTrailer) {
                        finish()
                        return
                    }
                    val upcoming = nextVideo()
                    // shortcut: sub-two-minute series streams are treated as addon placeholders; revisit for short-form shows.
                    if (episodic && !plausibleEpisode(player.duration)) {
                        started = false // retry from the original resume point, not the placeholder's short ending
                        next(Failure.MISSING)
                    } else if (upcoming == null || stopAfter) finish()
                    else goOn()
                }
                if (state == Player.STATE_BUFFERING) showLoading(if (started) getString(R.string.player_loading) else startMessage)
                if (state == Player.STATE_READY) {
                    if (started) {
                        retries = 0 // the source recovered: the next network drop gets its own two retries
                        hideLoading()
                        updateMarkers()
                    }
                }
                // A seek buffers too; only stalls in plain playback count.
                if (state == Player.STATE_BUFFERING && started && player.playWhenReady && System.currentTimeMillis() - seekedAt > 2_000) stalled()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) Quiet.begin() else if (!goesOn) Quiet.end()
                icon(playPause, if (playWhenReady) R.drawable.ic_pause else R.drawable.ic_play)
                buttonLabels[playPause]?.text = getString(if (playWhenReady) R.string.player_pause else R.string.action_play)
                pausedShade.visibility = if (playWhenReady) View.GONE else View.VISIBLE
                if (playWhenReady && wentOff) { wentOff = false; view.keepScreenOn = true }
                if (playWhenReady) { if (shown) showControls(null) }
                else if (options.visibility != View.VISIBLE &&
                    stallPanel.visibility != View.VISIBLE && stillPanel.visibility != View.VISIBLE) showControls(playPause)
            }

            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    seekedAt = System.currentTimeMillis()
                    lastPosition = new.positionMs // a jump is not watched time
                    skipped.clear() // back into an intro: offer it again
                    skip.tag = null // with a new 5 s window, not the old one
                    // Someone went to a moment inside it, so they want to see it. The first start of a video isn't that.
                    if (started && touched) segments.filterTo(leftAlone) { new.positionMs > it.startMs + 1_000 && new.positionMs < it.endMs - 1_000 }
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                trackStatus.text = trackStatus(tracks)
                refreshBadges(tracks)
                val track = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.isSelected }?.mediaTrackGroup
                if (track != subtitleTrack) { subtitleTrack = track; pictureText.clear() } // another track, another text size
                if (selectAddonSub) tracks.groups.firstOrNull(::isAddonSub)?.let { g ->
                    selectAddonSub = false
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0)).build()
                }
                refreshOptionsSubtitles?.invoke()
                val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                if (audio.isNotEmpty()) audioGroups = audio
                val lostAudioSupport = audio.any { it.isSelected && !it.isTrackSupported(0) }
                val best = bestAudio(audio)
                val required = requiredAudioLanguage
                if (prepared && required != null && best == null &&
                    tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO || it.type == C.TRACK_TYPE_VIDEO }) {
                    prepared = false
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
                    return next(Failure.PREFERRED_AUDIO)
                }
                // Releases flag foreign subtitles as forced or default (Lanterns came up with Russian "Forced" under
                // English audio): start with subtitles only in the profile's subtitle language, whatever the sound, else
                // none. The file's own come first, then the addon file attached at the start, then the file's own from
                // another country (Portugal's for Brazil's). Once per video, like audio.
                if (!subsPicked && best != null) {
                    subsPicked = true
                    val texts = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT && it.isTrackSupported(0) }
                    // Blu-ray's subtitles are pictures, which can't take the viewer's look: they come after any text.
                    fun inFile(score: Int, pictures: Boolean) = texts.filterNot(::isAddonSub)
                        .filter { Languages.match(it.getTrackFormat(0).language, wantSub) == score }
                        .filter { g -> g.getTrackFormat(0).let { SubtitleLayout.isPicture(it.sampleMimeType, it.codecs) } == pictures }
                        .maxByOrNull { it.getTrackFormat(0).selectionFlags and C.SELECTION_FLAG_FORCED == 0 } // full, not forced-only
                    val addon = texts.firstOrNull { isAddonSub(it) && Languages.same(chosenSub?.lang, wantSub) }
                    // The same track of the file as last time, while its language still matches (another source's file
                    // numbers its tracks its own way).
                    val exact = pickedSub?.takeIf { it.startsWith("file:") }?.removePrefix("file:")?.let { id ->
                        texts.firstOrNull { g -> !isAddonSub(g) && g.getTrackFormat(0).let { it.id == id &&
                            (it.language == null || Languages.same(it.language, wantSub)) } }
                    }
                    val audioLang = best.getTrackFormat(0).language
                    val foreignAudio = !Languages.same(audioLang, wantSub)
                    val forcedTrack = texts.filterNot(::isAddonSub).firstOrNull {
                        Languages.match(it.getTrackFormat(0).language, wantSub) >= 1 &&
                            (it.getTrackFormat(0).selectionFlags and C.SELECTION_FLAG_FORCED != 0)
                    }
                    val pick = when {
                        !subsOn -> null
                        exact != null -> exact
                        subPref == "foreign" && !foreignAudio && rememberedSubtitles == null -> forcedTrack
                        else -> (if (viewerAddonSub) addon else null) ?: inFile(2, false) ?: addon ?: inFile(2, true) ?: inFile(1, false) ?: inFile(1, true)
                    }
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().apply {
                        if (pick == null) setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        else setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(TrackSelectionOverride(pick.mediaTrackGroup, 0))
                    }.build()
                }
                if (lostAudioSupport && best == null) {
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_AUDIO).build()
                    return
                }
                val matchingTrackSelected = required == null || audio.any {
                    it.isSelected && Languages.match(it.getTrackFormat(0).language, required) > 0
                }
                if ((audioPicked && !lostAudioSupport && matchingTrackSelected) || best == null) return
                audioPicked = true // once per video; picks made later in the settings menu stand
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                    .setOverrideForType(TrackSelectionOverride(best.mediaTrackGroup, (0 until best.length).toList())).build()
            }
        })

        // "Start Over" plays from the beginning; a switch to a lower quality carries its own second.
        val known = if (isTrailer || intent.getBooleanExtra("startOver", false)) 0L else intent.getLongExtra("resumeAt", -1L).takeIf { it >= 0 }
        // The addon's subtitles are waited for (SUB_WAIT at most) so a file in the profile's language is attached from
        // the start: attaching one later means loading the source again. The latest resume point asked for wins.
        var subsAnswered = isTrailer || !subsOn
        var waiting: Long? = null
        var pendingResume: Long? = null
        var beginStarted = false
        fun begin(resume: Long) {
            if (prepared || beginStarted) return
            if (sources.isEmpty()) {
                pendingResume = resume
                return
            }
            if (!subsAnswered) { waiting = resume; return }
            if (isFinishing || isDestroyed) return
            if (paused || stopped) {
                pendingForegroundAction = { begin(resume) }
                return
            }
            beginStarted = true
            lastPosition = resume
            load(resume)
        }
        if (isTrailer) {
            begin(0L)
            return
        }
        val waitMs = if (pickedSub?.startsWith("addon:") == true) 3_500L else SUB_WAIT
        val stopWaiting = Runnable { if (!isDestroyed) { subsAnswered = true; waiting?.let(::begin) } } // left during the wait: no start
        main.postDelayed(stopWaiting, waitMs)
        // Asked with the stream's file name and size when they're known, so the addon puts files for that release
        // first. A stream found here (Continue Watching) asks again once it's known; an older answer never replaces a newer one.
        var subsAsked = 0
        var subsShown = 0
        fun askSubs(stream: Stream?) = (++subsAsked).let { round -> background({
            ready?.subtitles?.takeIf { stream != null && stream === ready.checked } ?: addonSubtitles(key, type, videoId, stream, wantSub)
        }) { r ->
            if (round < subsShown || isFinishing || isDestroyed) return@background
            subsShown = round
            addonSubs = subtitleListForRound(addonSubs, r)
            android.util.Log.i("Alder", "addon subtitles: ${addonSubs.size}", r.exceptionOrNull())
            if (options.visibility == View.VISIBLE) {
                refreshOptionsSubtitles?.invoke()
            }
            val exact = addonSubs.firstOrNull { "addon:" + it.url == pickedSub }
            if (subsAnswered) { // too late for the start: offered in the list, and the file picked last time attached now
                if (exact != null && chosenSub == null) {
                    chosenSub = exact
                    if (prepared) {
                        selectAddonSub = true
                        val pos = position()
                        val play = if (paused || stopped) checkpoint.resumeOnReturn else player.playWhenReady
                        if (paused || stopped) pendingForegroundAction = { load(pos, play = play) }
                        else load(pos, play = play)
                    } else if (beginStarted) {
                        selectAddonSub = true
                    }
                }
                return@background
            }
            main.removeCallbacks(stopWaiting)
            if (chosenSub == null) chosenSub = exact ?: addonSubs.firstOrNull { Languages.same(it.lang, wantSub) } // attached, picked above
            stopWaiting.run()
        } }
        askSubs(sources.firstOrNull()?.stream)
        run {
            fun acceptSources(best: List<PlaybackSource>) {
                if (isFinishing || isDestroyed) return
                if (sources.isNotEmpty()) {
                    sources = sources + best.filterNot { found -> sources.any {
                        it == found || (it.stream.url.isNotEmpty() && it.stream.url == found.stream.url) ||
                            // Another add-on's link to a file the debrid service doesn't have gives the same clip.
                            (askedAll && it.stream.filename != null && it.stream.filename == found.stream.filename)
                    } }
                    failureWhileFindingSources?.let { reason ->
                        failureWhileFindingSources = null
                        next(reason)
                    }
                    return
                }
                sources = best
                best.firstOrNull()?.stream?.takeIf { subtitleExtras(it.filename, it.size).isNotEmpty() }?.let(::askSubs)
                refreshBadges()
                showLoading(getString(R.string.player_starting_stream))
                begin(pendingResume ?: known ?: 0L)
            }
            fun find(all: Boolean) { resolvingStreams = StreamsResolver.resolve(
                context = this,
                type = type,
                videoId = videoId,
                metaId = metaId,
                authKey = key,
                maxHeight = intent.getIntExtra("maxHeight", 0),
                all = all,
                onPreferredReady = ::acceptSources,
                onReady = { best ->
                    resolvingStreams = null
                    acceptSources(best)
                },
                onFallback = {
                    resolvingStreams = null
                    if (isFinishing || isDestroyed) return@resolve
                    if (ready != null && failureWhileFindingSources == null) return@resolve // another one that was ready plays or starts
                    val showSources = Intent(this, StreamsActivity::class.java).putExtras(intent).apply {
                        if (Settings.dub(this@PlayerActivity) == "mine") putExtra("pick", true)
                        if (failureWhileFindingSources != null) putExtra("startOver", false).putExtra("resumeAt", startAt)
                        // Never back to a source that only gave a clip: the viewer chooses.
                        if (askedAll) putExtra("pick", true)
                            .putExtra("message", failureMessage(R.string.player_source_failed_choose, Failure.NOT_READY, advice = false))
                    }
                    if (paused || stopped) {
                        pendingForegroundAction = {
                            startActivity(showSources)
                            finish()
                        }
                        return@resolve
                    }
                    startActivity(showSources)
                    finish()
                }
            ) }
            lookUp = ::find
            if (last != null || ready != null && sources.isNotEmpty()) findSources = { find(all = false) }
            else if (sources.isEmpty()) {
                showLoading(getString(R.string.finding_sources))
                find(all = false)
            }
        }
        // The stream starts at once from what's known here (the intent, or the library saved on the TV) instead of
        // waiting a round trip to Stremio for the resume point; Stremio's answer corrects it if it moved elsewhere.
        if (known != null) begin(known)
        background({ Stremio.savedLibrary(key)?.firstOrNull { it.optString("_id") == libraryId } }) { r ->
            val cached = r.getOrNull()
            if (cached != null && (item == null || provisionalProgress)) {
                item = cached
                provisionalProgress = false
                if (known == null) begin(Library.resumeAt(cached, videoId))
            }
        }
        background({ Stremio.library(key, listOf(libraryId)).firstOrNull() }) { result ->
            val fresh = result.getOrNull()
            if (fresh != null && newerProgress(fresh, item)) item = fresh
            if (item == null) {
                provisionalProgress = result.isFailure
                item = Library.newItem(libraryId, type, intent.getStringExtra("name") ?: "", intent.getStringExtra("poster"))
            }
            val resume = known ?: item?.let { Library.resumeAt(it, videoId) } ?: 0L
            if (!prepared && !beginStarted) begin(resume)
            else if (known == null && fresh != null) { lateResume = resume; applyLateResume() }
        }
    }

    /** Moves to [lateResume] unless the viewer has already moved on. Waits for the first picture: before it, a subtitle
     *  may still be getting ready (no file loaded) and the file doesn't yet say if it can seek (if not, a seek lands on 0:00). */
    private fun applyLateResume() {
        val resume = lateResume ?: return
        if (!started) return
        lateResume = null
        if (abs(resume - startAt) > RESUME_SLACK && player.currentPosition < startAt + RESUME_SLACK && player.isCurrentMediaItemSeekable) {
            startAt = resume
            player.seekTo(resume)
            lastPosition = resume
        }
    }

    private fun buildBackdrop(): Pair<ImageView, FrameLayout> {
        val art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        val bg = intent.getStringExtra("background") ?: intent.getStringExtra("poster")
        if (!bg.isNullOrBlank()) {
            Images.load(bg, art, resources.displayMetrics.widthPixels, urgent = true)
        }
        val shade = FrameLayout(this).apply {
            addView(View(context).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(0xEB0E0C0A.toInt(), 0x990E0C0A.toInt(), 0x330E0C0A)
                )
            }, FrameLayout.LayoutParams(-1, -1))
            addView(View(context).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.BOTTOM_TOP,
                    intArrayOf(0xF70E0C0A.toInt(), 0xB30E0C0A.toInt(), 0x000E0C0A)
                )
            }, FrameLayout.LayoutParams(-1, -1))
            addView(View(context).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0x8C0E0C0A.toInt(), 0x000E0C0A)
                )
            }, FrameLayout.LayoutParams(-1, dp(120), Gravity.TOP))
        }
        return art to shade
    }

    private fun dismissBackdrop() {
        if (::backdropArt.isInitialized && backdropArt.visibility == View.VISIBLE) {
            backdropArt.exit(PAGE_MS).alpha(0f).withEndAction { backdropArt.visibility = View.GONE }
            backdropShade.exit(PAGE_MS).alpha(0f).withEndAction { backdropShade.visibility = View.GONE }
        }
    }

    /** The breathing title: large before the first picture, small after it. [still]: nothing is loading, so the message shows at once. */
    private fun showLoading(message: String, still: Boolean = false) {
        if (started) {
            val words = if (message == getString(R.string.player_loading) && player.bufferedPercentage in 1..99)
                getString(R.string.player_loading_percent, player.bufferedPercentage) else message
            titleCard.show(words, still, small = true)
            main.removeCallbacks(loadingTask)
            if (player.playbackState == Player.STATE_BUFFERING) main.postDelayed(loadingTask, 500)
        } else {
            bar.isIndeterminate = true
            if (shown) hideControls(force = true)
            titleCard.show(message, still)
        }
    }

    private fun hideLoading() {
        main.removeCallbacks(loadingTask)
        titleCard.hide()
        bar.isIndeterminate = false
    }

    /** A subtitle pick in the menu: the language ("" for Off) for this title's next episode and resume, and for the
     *  next source if this one fails, and [pick] itself for this video. A track with no language turns subtitles on
     *  without naming one. */
    private fun remember(language: String?, addonFile: Boolean, pick: String) {
        subsOn = language != ""
        viewerAddonSub = addonFile
        pickedSub = pick.ifEmpty { null }
        val code = if (language == "") "" else Languages.code(language)
        rememberedSubtitles = code
        if (!code.isNullOrEmpty()) wantSub = code
        Settings.pickedInPlayer(this, metaId, subtitles = code, video = videoId, subtitle = pick)
    }

    /** Progressive or HLS only: DefaultMediaSourceFactory reflects into the DASH module, which Alder does not ship. */
    private fun mediaSource(item: MediaItem, dataSource: DefaultDataSource.Factory, extractors: ExtractorsFactory, hls: Boolean): MediaSource {
        val main = if (hls) HlsMediaSource.Factory(dataSource).createMediaSource(item)
            else ProgressiveMediaSource.Factory(dataSource, extractors).createMediaSource(item)
        val subs = item.localConfiguration?.subtitleConfigurations.orEmpty()
        if (subs.isEmpty()) return main
        val parserFactory = DefaultSubtitleParserFactory()
        val sources = mutableListOf(main)
        for (sub in subs) {
            val format = Format.Builder().setSampleMimeType(sub.mimeType).setLanguage(sub.language)
                .setSelectionFlags(sub.selectionFlags).setRoleFlags(sub.roleFlags)
                .setLabel(sub.label).setId(sub.id).build()
            if (!parserFactory.supportsFormat(format)) continue
            val subExtractors = ExtractorsFactory { arrayOf(SubtitleExtractor(parserFactory.create(format), format)) }
            sources += ProgressiveMediaSource.Factory(dataSource, subExtractors).createMediaSource(MediaItem.fromUri(sub.uri))
        }
        return if (sources.size == 1) main else MergingMediaSource(*sources.toTypedArray())
    }

    /** Plays the current source from [position], with its own request headers (debrid proxies need them). */
    private fun load(position: Long, message: String? = null, play: Boolean = true) {
        if (sources.isEmpty() || isFinishing || isDestroyed) return
        if (paused || stopped) {
            pendingForegroundAction = { load(position, message, play) }
            return
        }
        startAt = position
        started = false
        val attempt = sources[at]
        val s = attempt.stream
        // The source's link first (Stream.open). A link is ready at once; a torrent's engine starts on another thread,
        // then load runs again. A new source lets the last one go.
        if (openedFor !== attempt) {
            prepared = false
            if (player.playbackState != Player.STATE_IDLE) player.stop()
            retryWithPcm = false
            audioPicked = false
            audioGroups = emptyList()
            failedAudio.clear()
            // Keep audio quiet until Media3 reports a supported track in the required language.
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .setPreferredAudioLanguage(attempt.language ?: wantAudio)
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, attempt.language != null).build()
            closeInFlightOpened()
            if (opening !== attempt) opening = null
            opened?.close()
            opened = null
            openedFor = null
            if (!s.opensAtOnce) return openSource(attempt, position, message, play)
            opened = s.open(this)
            openedFor = attempt
        }
        val src = opened!!
        startWait = src.startWait ?: START_WAIT
        val app = Settings.externalPlayer(this)
        if (!isTrailer && attempt.language == null && !handedOff && !externalUnavailable && app != null) {
            if (handOff(src, position, app)) return
            // No other video app on this TV: Alder plays it, and says so.
            return load(position, getString(R.string.player_no_other_app), play)
        }
        // An add-on subtitle is fetched and made ready first (unpacked, UTF-8): see SubtitleFiles. Once per file.
        chosenSub?.let { sub ->
            if (sub.url !in readySubs) {
                prepared = false
                background({ SubtitleFiles.prepare(java.io.File(cacheDir, "subtitles"), sub) }) { r ->
                    r.exceptionOrNull()?.let { android.util.Log.w("Alder", "subtitle from ${sub.addon} not prepared", it) }
                    readySubs[sub.url] = r.getOrNull()
                    if (!isFinishing && !isDestroyed && chosenSub?.url == sub.url) {
                        if (paused || stopped) pendingForegroundAction = { load(position, message, play) }
                        else load(position, message, play)
                    }
                }
                return
            }
        }
        toldUnseekable = false
        startMessage = message.orEmpty()
        bar.isIndeterminate = true
        showLoading(startMessage)
        subDelay = 0L
        textRenderer?.offsetUs = 0L
        mkvChapters = emptyList()
        setChapterSnapMode(false)
        updateMarkers()
        refreshBadges()
        showControls(null)
        background({
            readyChapters?.takeIf { it.first === s }?.second ?: MkvChapters.fetch(src.url, src.headers)
        }) { r ->
            val chaps = r.getOrNull()
            if (!chaps.isNullOrEmpty() && currentSource === attempt) {
                mkvChapters = chaps
                reconcileSegments()
            }
        }
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(src.headers)
            .setReadTimeoutMs(src.readTimeoutMs)
        val item = MediaItem.Builder().setUri(src.url).apply { if (asHls) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .setSubtitleConfigurations(listOfNotNull(chosenSub?.let {
                val ready = readySubs[it.url] // null: not prepared, so the add-on's own link as before
                MediaItem.SubtitleConfiguration.Builder(ready?.file?.let(android.net.Uri::fromFile) ?: android.net.Uri.parse(it.url))
                    .setMimeType(ready?.mimeType ?: it.mimeType)
                    .setLanguage(it.lang).setLabel(it.addon).setId(ADDON_SUB).build()
            })).build()
        // Files with no index (.ts, raw audio, some .avi) seek by their bitrate instead of not at all: ExoPlayer turns
        // every seek in a file it can't seek into a jump to 0:00, so scrubbing restarted the movie.
        val dataSource = DefaultDataSource.Factory(this, http)
        val extractors = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true).setConstantBitrateSeekingAlwaysEnabled(true)
            .setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)
        player.setMediaSource(mediaSource(item, dataSource, extractors, asHls), position) // files too: shifted subtitles
        lastPosition = position
        prepared = true
        player.prepare()
        player.playWhenReady = play && !stopped && !paused
        main.removeCallbacks(startTimeout)
        if (!stopped && !paused) main.postDelayed(startTimeout, startWait) // else onResume starts it
        if (!isTrailer && !stopped && !paused) {
            main.removeCallbacks(tickTask)
            main.postDelayed(tickTask, TICK)
            main.removeCallbacks(skipTask)
            main.post(skipTask)
        }
    }

    /** Opens [s] off the main thread (a torrent finds peers and its file), then plays it; a failure moves on. */
    private fun openSource(attempt: PlaybackSource, position: Long, message: String?, play: Boolean) {
        val s = attempt.stream
        main.removeCallbacks(startTimeout)
        showLoading(message.orEmpty())
        if (opening === attempt) return
        opening = attempt
        val episode = if (isTrailer || type == "movie" || isLiveType(type)) null else {
            meta?.videos?.firstOrNull { it.id == videoId && it.season >= 0 && it.episode > 0 }
                ?.let { it.season to it.episode }
                ?: episodeNumbers(videoId)
                ?: intent.getStringExtra("episode")?.substringBefore("  ·  ")?.let(::parseEpisodeLabel)
        }
        val stale = { destroyed || isFinishing || isDestroyed || currentSource !== attempt }
        background({
            val o = s.open(applicationContext, episode, stale)
            synchronized(openLock) {
                if (closeStaleOpen(o, stale())) null
                else o.also { inFlightOpened += it }
            }
        }) { r ->
            if (opening === attempt) opening = null
            val o = r.getOrNull()
            if (o != null) synchronized(openLock) { inFlightOpened.remove(o) }
            if (closeStaleOpen(o, stale())) return@background
            if (o == null) {
                android.util.Log.w("Alder", "source ${at + 1}/${sources.size} didn't open", r.exceptionOrNull())
                startAt = position
                started = false
                val failure = r.exceptionOrNull()?.let(::failureOf) ?: Failure.OTHER
                if (paused || stopped) {
                    pendingForegroundAction = { next(failure) }
                    return@background
                }
                return@background next(failure)
            }
            opened = o
            openedFor = attempt
            if (paused || stopped) {
                pendingForegroundAction = { load(position, message, play) }
                return@background
            }
            load(position, message, play)
        }
    }

    /**
     * Settings › Video player › a video app: Alder still picks the source, the resume point and the subtitle, then the
     * other app plays it. False when no app on the TV opens video. Its answer comes back in [onActivityResult].
     */
    private fun handOff(s: Opened, position: Long, app: String): Boolean {
        checkpoint.onHandOffStarted()
        startAt = position
        // The chosen app, or Android's Open with list if it was uninstalled since.
        val pick = app.takeIf { a -> ExternalPlayer.installed(this).any { it.first == a } }
        val out = ExternalPlayer.intent(s.url, intent.getStringExtra("name").orEmpty(), s.headers, position, chosenSub?.url, pick)
        return try {
            startActivityForResult(out, ExternalPlayer.REQUEST)
            showLoading(getString(R.string.player_other_app), still = true)
            hideControls(force = true) // Alder's play and seek hints mean nothing while the other app plays
            true
        } catch (e: android.content.ActivityNotFoundException) {
            android.util.Log.i("Alder", "no other video player", e)
            checkpoint.onHandOffCancelled()
            externalUnavailable = true
            false
        }
    }

    // ponytail: VLC gives no duration for network streams; the title's last known duration stands in, else nothing is saved.
    @Deprecated("Activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == SOURCES_REQUEST) return sourcesClosed(resultCode, data)
        if (requestCode != ExternalPlayer.REQUEST) return
        val (position, told) = ExternalPlayer.result(data)
        val item = item
        val duration = told.takeIf { it > 0 } ?: item?.optJSONObject("state")?.optLong("duration") ?: 0L
        android.util.Log.i("Alder", "other player stopped at $position of $duration")
        val canCommit = item != null && position > 0 && duration > 0 && !isLiveType(type) && !(episodic && !plausibleEpisode(duration))
        checkpoint.commitExternal(canCommit) {
            val current = item!!
            val nextId = nextVideo(onlyAired = false)?.id ?: intent.getStringExtra("nextVideoId")
            commitStopCheckpoint(
                record = {
                    recordProgress(current, position, duration, (position - startAt).coerceAtLeast(0))
                    val videos = meta?.videos
                    if (videos != null && current.optJSONObject("state")?.optInt("flaggedWatched") == 1) Library.markWatched(current, videos, videoId)
                    current
                },
                nextVideoId = nextId,
                push = { snapshot ->
                    watched = true
                    push(snapshot)
                },
            )
        }
        finish()
    }

    private fun position() = if (started) player.currentPosition else startAt

    /** What one source learned about itself; a new source starts clean. */
    private fun resetSourceState() {
        stalls.clear()
        retries = 0
        asHls = false
        audioPicked = false
        audioChosenByViewer = false
        subsPicked = false
        failedAudio.clear()
    }

    private fun isClip(): Boolean {
        if (isTrailer || sources.isEmpty() || isLiveType(type) || player.isCurrentMediaItemLive) return false
        val remembered = findSources != null && !askedAll
        return placeholderClip(player.duration, sources[at].stream.size, runtimeMs(intent.getStringExtra("runtime"))) ||
            (remembered && LastSource.otherVideo(rememberedMs, player.duration))
    }

    /** The debrid service doesn't have this file yet: on to the next in the order, from every add-on this time. */
    private fun skipClip() {
        started = false // the resume point stays the film's, not the clip's
        if (!askedAll) {
            askedAll = true
            resolvingStreams?.cancel()
            resolvingStreams = null
            sources = sources.take(at + 1)
            findSources = { lookUp?.invoke(true) }
        }
        next(Failure.NOT_READY)
    }

    /** This source failed: the next one from the same second or, with none left, the list to choose from. */
    private fun next(reason: Failure) {
        if (isFinishing || isDestroyed) return
        if (paused || stopped) {
            pendingForegroundAction = { next(reason) }
            return
        }
        main.removeCallbacks(startTimeout)
        findSources?.let { find ->
            findSources = null
            LastSource.forget(getSharedPreferences("sources", MODE_PRIVATE), videoId)
            find()
        }
        if (at + 1 == sources.size && resolvingStreams != null) {
            if (failureWhileFindingSources != null) return
            failureWhileFindingSources = reason
            startAt = position()
            lastPosition = startAt
            started = false
            prepared = false
            player.stop()
            showLoading(getString(R.string.finding_sources))
            return
        }
        lastSourceFailure = reason
        FailureLog.record(FailureLog.Operation.PLAYBACK, reason)
        val position = position()
        if (at + 1 < sources.size) {
            at++
            resetSourceState()
            return load(position, failureMessage(R.string.player_source_failed_next, reason, advice = false))
        }
        if (isTrailer) {
            intent.getStringExtra("trailerYtId")?.takeIf { it.isNotBlank() }?.let { ytId ->
                val opened = runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("vnd.youtube:$ytId")))
                }.isSuccess
                if (!opened && runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.youtube.com/watch?v=$ytId")))
                }.isFailure) android.widget.Toast.makeText(this, R.string.trailer_no_app, android.widget.Toast.LENGTH_LONG).show()
            }
            finish()
            return
        }
        if (intent.getBooleanExtra("picked", false)) {
            if (started) record()
            startAt = position
            started = false
            showSourceError(reason)
            player.stop()
            showLoading(failureMessage(R.string.player_source_failed_choose, reason, advice = false), still = true)
            return
        }
        startActivity(Intent(this, StreamsActivity::class.java).putExtras(intent).putExtra("pick", true)
            .putExtra("message", failureMessage(R.string.player_source_failed_choose, reason, advice = false))
            .putExtra("startOver", false)
            .putExtra("resumeAt", position))
        finish()
    }

    /** Worth trying the same link again: a network or server hiccup, not a link that's gone (4xx) or a bad file. */
    private fun retryable(e: PlaybackException): Boolean {
        if (e.errorCode !in 2000..2999) return false
        val code = (e.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode ?: return true
        return code !in 400..499 || code == 408 || code == 429
    }

    private var audioPicked = false
    private var subsPicked = false
    private var audioGroups: List<Tracks.Group> = emptyList()
    private val failedAudio = mutableSetOf<Format>()

    private fun bestAudio(groups: List<Tracks.Group>): Tracks.Group? {
        val supported = groups.filter { it.isTrackSupported(0) }
        if (supported.isEmpty()) return null
        val lossless = if (decodeAudio || retryWithPcm) ({ _: Format -> false }) else losslessOutput(this, player.audioAttributes)
        val required = requiredAudioLanguage
        val best = bestAudioFormat(supported.map { it.getTrackFormat(0) }, required ?: wantAudio, failedAudio, required != null, lossless)
        return supported.firstOrNull { it.getTrackFormat(0) === best }
    }

    private fun retryAudio(track: Tracks.Group?, reason: String) {
        val resume = position()
        if (track != null) {
            audioPicked = true
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(track.mediaTrackGroup, (0 until track.length).toList())).build()
        }
        if (shouldSeekOnAudioRetry(player.isCurrentMediaItemLive, player.isCurrentMediaItemSeekable)) {
            player.seekTo(resume)
        }
        player.prepare()
        if (!started && !stopped && !paused) {
            main.removeCallbacks(startTimeout)
            main.postDelayed(startTimeout, startWait)
        }
        android.util.Log.i("Alder", reason)
    }

    private fun isLive() = isLiveType(type) || player.isCurrentMediaItemLive

    private val tickTask = Runnable { tick() }

    // Progress every 10 s, kept on the TV every minute. Stremio hears of it once the video is paused or left ([Quiet]).
    private fun tick() {
        if (sleepAt in 1..System.currentTimeMillis() && stillPanel.visibility != View.VISIBLE) {
            setSleepAt(0)
            showStillWatching(null)
        }
        record()
        makeNextReady()
        if (player.playWhenReady) {
            unsent = true
            if (++ticks % 6 == 0) push()
        } else if (unsent) {
            unsent = false
            push()
        }
        main.postDelayed(tickTask, TICK)
    }

    override fun onStart() {
        super.onStart()
        stopped = false
        tvOff.start()
    }

    private fun tvWentOff(agoMs: Long) {
        wentOff = true
        checkpoint.stayPaused()
        if (!::titleCard.isInitialized || handedOff || !player.playWhenReady) return
        player.pause()
        view.keepScreenOn = false // so a box whose TV is off can go to sleep
        if (agoMs > 0 && prepared && player.isCurrentMediaItemSeekable && !player.isCurrentMediaItemLive)
            player.seekTo((player.currentPosition - agoMs).coerceAtLeast(0))
    }

    override fun onResume() {
        super.onResume()
        paused = false
        stopped = false
        val shouldResume = checkpoint.consumeResumeOnReturn(isFinishing, isDestroyed, prepared)
        if (!::titleCard.isInitialized || isFinishing || isDestroyed || handedOff) return
        checkpoint.onResume(isFinishing)
        pendingForegroundAction?.let { action ->
            pendingForegroundAction = null
            action()
            return
        }
        if (prepared) {
            lastPosition = position()
            // A long sleep can end the connection; Play then needs a prepared player.
            if (wentOff && !shouldResume && player.playbackState == Player.STATE_IDLE) player.prepare()
            if (shouldResume) {
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
                // Left before the picture showed: nothing was seen, so it gets a fresh START_WAIT.
                if (!started && !isTrailer) {
                    main.removeCallbacks(startTimeout)
                    main.postDelayed(startTimeout, startWait)
                }
            }
            if (!isTrailer) {
                main.removeCallbacks(tickTask)
                main.postDelayed(tickTask, TICK)
                main.removeCallbacks(skipTask)
                main.post(skipTask)
            }
            if (started && titleCard.up && player.playbackState == Player.STATE_BUFFERING) {
                main.removeCallbacks(loadingTask)
                main.post(loadingTask)
            }
        }
    }

    private fun disliked(): Boolean =
        Profiles.active(this)?.takeIf { it.authKey == authKey }?.let { libraryId in Library.savedNotForMe(this, it.id) } == true

    private fun recordProgress(item: JSONObject, position: Long, duration: Long, played: Long) {
        val listed = Library.inList(item)
        Library.record(item, videoId, position, duration, played, ::disliked)
        if (listed || !Library.inList(item)) return
        Profiles.active(this)?.takeIf { it.authKey == authKey }?.let { Library.recordListDate(Library.listDates(this, it.id), item) }
    }

    private fun record(): JSONObject? {
        // Nothing is saved until a picture shows: a source that never starts would otherwise reset the resume point.
        // Live TV has no progress to keep, nor does a channel or event whose stream doesn't say it's live.
        if (isTrailer || !started || player.isCurrentMediaItemLive || isLiveType(type)) return null
        if (episodic && !plausibleEpisode(player.duration)) return null
        val item = item ?: return null
        val position = player.currentPosition
        val duration = player.duration.takeIf { it > 0 } ?: return null
        // Only real viewing counts as watched time: a seek moves the position by more than a tick allows.
        val played = (position - lastPosition).takeIf { it in 1..TICK * 2 } ?: 0
        lastPosition = position
        recordProgress(item, position, duration, played)
        val videos = meta?.videos
        if (!tickedWatched && videos != null && item.optJSONObject("state")?.optInt("flaggedWatched") == 1) {
            tickedWatched = true
            Library.markWatched(item, videos, videoId)
        }
        return item
    }

    /** The episode after this one, or null for a film, the last episode, or before the episode list is in. */
    private fun nextVideo(onlyAired: Boolean = true): Video? {
        val videos = meta?.videos ?: return null
        val at = videos.indexOfFirst { it.id == videoId }.takeIf { it >= 0 } ?: return null
        val next = videos.getOrNull(at + 1)?.takeIf { it.season != 0 || videos[at].season == 0 } // not from the finale into specials
        return if (onlyAired && next != null && !isEpisodeAired(next.released)) null else next
    }

    /** The list kept on the TV may be from before the next episode came out, or from another add-on than Home's: one look at a new one. */
    private fun lookForNext() {
        val key = authKey ?: return
        background({ Stremio.addons(key).meta(type, metaId) }) { r ->
            val newer = r.getOrNull()?.takeIf { m -> m.videos.any { it.id == videoId } } ?: return@background
            meta = newer
            fetchSegments()
            showNeighbours(newer)
        }
    }

    /** A minute into this episode the next one's sources are looked for, and shortly before it's offered the first is tried ([NextReady]). */
    private fun makeNextReady() {
        if (!started) settled = 0
        if (!started || !player.isPlaying) return
        settled += TICK
        if (settled < NextReady.SETTLED || !episodic || isTrailer || isLive() || stopAfter || player.duration <= 0) return
        val next = nextVideo() ?: return
        val offerAt = if (endAt > 0) endAt else UpNext.at(player.duration, outroAt)
        NextReady.go(this, loads, authKey ?: return, type, metaId, next.id, player.currentPosition >= offerAt - NextReady.SOON, wantSub, subsOn)
    }

    private fun showNeighbours(m: Meta) {
        hasNext = !isTrailer && nextVideo() != null
        episodesCell.visibility = if (isTrailer || seasonEpisodes(m.videos, videoId).size < 2) View.GONE else View.VISIBLE
    }

    private fun stalled() {
        settled = 0
        val now = System.currentTimeMillis()
        stalls.addLast(now)
        while (stalls.first() < now - 60_000) stalls.removeFirst()
        // Download speed against the file's bitrate tells a slow link (speed below bitrate) from a short buffer.
        val size = currentSource?.stream?.size ?: 0L
        val fileKbps = if (size > 0 && player.duration > 0) size * 8 / player.duration else -1
        android.util.Log.i("Alder", "stall: download ${DefaultBandwidthMeter.getSingletonInstance(this).bitrateEstimate / 1000} kbps, " +
            "file $fileKbps kbps, buffered ${player.totalBufferedDuration} ms, heap ${Runtime.getRuntime().maxMemory() shr 20} MB")
        val height = sources[at].stream.height
        if (stalls.size != 3 || offeringLower || nextOffered || lowerSourceHeight(height) == null) return
        showStall(height)
    }

    private fun showStall(height: Int) {
        val lower = lowerSourceHeight(height) ?: return
        offeringLower = true
        stallPanel.removeAllViews()
        val card = column(Gravity.START).apply {
            setPadding(dp(16), dp(15), dp(16), dp(14))
            background = videoGlass(14)
            addView(text(getString(R.string.player_switch_prompt, lower), SERIF_TITLE, serif = true))
            addView(text(getString(R.string.player_switch_desc, height, clock(position())),
                SMALL, color = TEXT_2), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
            val actions = LinearLayout(this@PlayerActivity).apply { gravity = Gravity.CENTER_VERTICAL }
            val lowerButton = pill(getString(R.string.player_switch_to, lower)).apply { asOffer(BUTTON_H / 2); setOnClickListener { lowerQuality() } }
            actions.addView(lowerButton, wrap())
            actions.addView(chip(getString(R.string.player_keep, height)).apply { asOffer(BUTTON_H / 2); setOnClickListener { dismissStall() } },
                wrap().apply { marginStart = dp(6) })
            actions.addView(chip(R.string.player_other_sources).apply { asOffer(BUTTON_H / 2); setOnClickListener { changeStream() } },
                wrap().apply { marginStart = dp(6) })
            addView(actions, wrap().apply { topMargin = dp(12) })
            lowerButton.post { lowerButton.requestFocus() }
        }
        stallPanel.addView(card, FrameLayout.LayoutParams(dp(460), -2, Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(PAD); bottomMargin = dp(48)
        })
        stallPanel.visibility = View.VISIBLE
    }

    private fun dismissStall() {
        offeringLower = false
        stallPanel.visibility = View.GONE
        stallPanel.removeAllViews()
    }

    private fun showSourceError(reason: Failure) {
        prepared = false
        stallPanel.removeAllViews()
        val card = column(Gravity.START,
            caps(R.string.player_source_failed, TUNGSTEN),
            text(failureMessage(R.string.player_try_another, reason), SERIF_TITLE, serif = true).marginTop(6),
            pill(R.string.player_other_sources).apply { setOnClickListener { changeStream() } }.marginTop(12)
        ).apply {
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = videoGlass(14)
        }
        stallPanel.addView(card, FrameLayout.LayoutParams(dp(310), -2, Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(PAD); bottomMargin = dp(48)
        })
        stallPanel.visibility = View.VISIBLE
        card.getChildAt(2).requestFocus()
    }

    /** Continue at the same second with one quality step lower. */
    private fun lowerQuality() {
        val height = sources[at].stream.height
        val lower = lowerSourceHeight(height) ?: return
        goesOn = true
        startActivity(Intent(this, StreamsActivity::class.java).putExtras(intent).apply {
            removeExtra("picked"); removeExtra("pick")
        }.putExtra("maxHeight", lower).putExtra("startOver", false).putExtra("resumeAt", player.currentPosition))
        finish()
    }

    /**
     * The next episode's window, from when the credits start. Its button fills up, and then the next episode starts. That time
     * runs whatever the remote does, and starts over only if the viewer goes back to before the credits. It stands still while
     * the video does, while someone looks for another moment on the timeline, and while a list is open. Hide only takes the
     * window away: the credits play on, and the next episode starts when they're over.
     */
    private fun offerNext() {
        val reached = player.duration > 0 && player.currentPosition >= (if (endAt > 0) endAt else UpNext.at(player.duration, outroAt))
        if (!reached || upNextDismissed || options.visibility == View.VISIBLE) closeNext()
        else if (!nextOffered && scrubTo < 0 && (shown || player.isPlaying)) showUpNext()
        val runs = nextOffered && !paused && player.playWhenReady && scrubTo < 0 && picked < 0
        if (runs != counting) count(runs)
        if (!reached) { waited = 0; offeredLeft = 0 }
    }

    private fun showUpNext() {
        if (episodic && !plausibleEpisode(player.duration)) return
        if (stopAfter || stillPanel.visibility == View.VISIBLE) return // Sleep: After this episode
        val next = nextVideo() ?: return
        if (offeringLower) dismissStall()
        hideLoading()
        upNextPanel.removeAllViews()
        if (offeredLeft == 0L) offeredLeft = leftToPlay()
        val time = Filling(dp(NEXT_BUTTON_H / 2).toFloat()) { UpNext.part(waitedFor(), leftToPlay(), offeredLeft, sure = outroAt > 0) }
        nextTime = time
        val playNext = pill(R.string.player_next_episode, R.drawable.ic_play).apply {
            minHeight = dp(NEXT_BUTTON_H)
            asOffer(NEXT_BUTTON_H / 2, time)
            setOnClickListener { playNext() }
        }
        playNextButton = playNext
        val about = column(Gravity.START).apply {
            addView(text(next.title.ifBlank { getString(R.string.episode_number, next.episode) }, SERIF_NAME, serif = true).onArt()
                .apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
            addView(text("S${next.season} E${next.episode}", SMALL, color = TEXT_2).onArt(), wrap().apply { topMargin = dp(3) })
        }
        val hide = pill(R.string.tab_hide).apply {
            gravity = Gravity.CENTER
            minHeight = dp(NEXT_BUTTON_H)
            asOffer(NEXT_BUTTON_H / 2)
            setOnClickListener { dismissUpNext() }
        }
        hideNextButton = hide
        val still = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(GLASS, CARD_RADIUS)
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }
        val content = column(Gravity.START).apply {
            setPadding(dp(12), dp(12), dp(12), dp(12))
            // Video can't be frosted: a dark base under the glass keeps it readable over white end cards.
            background = videoGlass(14)
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(still, LinearLayout.LayoutParams(dp(NEXT_STILL_W), dp(NEXT_STILL_W * 9 / 16)).apply { marginEnd = dp(14) })
                addView(about, LinearLayout.LayoutParams(0, -2, 1f))
            }, LinearLayout.LayoutParams(-1, -2))
            addView(LinearLayout(context).apply {
                addView(hide, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                addView(playNext, wrap())
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }
        Images.load(next.thumbnail, still, dp(NEXT_STILL_W), orElse = meta?.background, look = lookOf(next), failed = { still.visibility = View.GONE }) {
            val picture = (still.drawable as? BitmapDrawable)?.bitmap ?: return@load
            background({ samplePixels(picture, 48, 27)?.let(::fillColor) }) { r -> r.getOrNull()?.let { time.color = it } }
        }
        upNextPanel.addView(content, FrameLayout.LayoutParams(dp(310), -2, Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(PAD); bottomMargin = dp(if (shown) OFFER_RAISED else NEXT_LOW)
        })
        content.alpha = 0f; content.enter(FOCUS_MS).alpha(1f).start()
        upNextPanel.visibility = View.VISIBLE
        nextOffered = true
        offeredAt = android.os.SystemClock.uptimeMillis()
        if (!shown) playNext.requestFocus()
    }

    /** The time until the next episode starts goes on, or stands still. Its button fills up with it. */
    private fun count(on: Boolean) {
        main.removeCallbacks(nextTask)
        waited = waitedFor()
        countsFrom = android.os.SystemClock.uptimeMillis()
        counting = on
        nextTime?.runs = on
        if (on) UpNext.rest(waited, leftToPlay(), sure = outroAt > 0)?.let { main.postDelayed(nextTask, it) }
    }

    /** How long the next episode has been offered, without the time that stood still. */
    private fun waitedFor() = waited + if (counting) android.os.SystemClock.uptimeMillis() - countsFrom else 0L

    private fun leftToPlay() = ((player.duration - player.currentPosition) / player.playbackParameters.speed).toLong().coerceAtLeast(0)

    private val nextTask = Runnable { if (counting && player.playWhenReady && !paused) goOn() }

    /** The next episode starts by itself, or after the third one with no key pressed, "Still watching?" waits. */
    private fun goOn() {
        if (isFinishing) return // it's on its way
        val next = nextVideo() ?: return finish()
        if (askStillWatching(quiet + 1)) showStillWatching(next) else playNext(quiet + 1)
    }

    private fun closeNext() {
        if (!nextOffered) return
        nextOffered = false
        count(false)
        if (shown && upNextPanel.hasFocus()) playPause.requestFocus()
        upNextPanel.getChildAt(0)?.run { exit(ENTER_MS).alpha(0f).withEndAction { if (!nextOffered) upNextPanel.visibility = View.GONE }.start() }
    }

    // Skip intro and the next episode are offers: in the corner, OK takes them. With the controls up they are two buttons
    // more, above the seek bar: OK stays with what the remote is on, and Up from the bar leads to them.
    private var playNextButton: TextView? = null
    private var hideNextButton: TextView? = null
    private var nextTime: Filling? = null
    private var nextOffered = false // its window is there
    private var counting = false // and the time until it starts by itself runs
    private var countsFrom = 0L // since then
    private var waited = 0L // and this much of it was over before
    private var offeredLeft = 0L // what was left of the episode when the offer came
    private var over = false // this episode is finished, also if its credits weren't watched
    private var offeredAt = 0L // since when OK takes the offer

    private fun offer(): View? = if (nextOffered) playNextButton else skip.takeIf { it.visibility == View.VISIBLE }

    /** An OK right when the offer gets it was pressed before that could be seen, and meant for the video. */
    private fun tooSoon(event: KeyEvent) = event.action == KeyEvent.ACTION_DOWN && event.eventTime - offeredAt < TOO_SOON

    private fun TextView.asOffer(radius: Int, time: Filling? = null) {
        fun paint(focused: Boolean) {
            background = time?.apply { wear(face(focused, radius), focused) } ?: face(focused, radius)
            setTextColor(if (focused) BASE else TEXT)
            if (focused) setShadowLayer(0f, 0f, 0f, 0) else onArt()
            compoundDrawablesRelative[0]?.setTint(if (focused) BASE else TEXT)
        }
        paint(false)
        setOnFocusChangeListener { _, focused -> paint(focused) }
        setOnKeyListener { _, code, event ->
            if (!shown || code !in ARROWS) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_DOWN) when (code) {
                KeyEvent.KEYCODE_DPAD_DOWN -> bar.requestFocus()
                KeyEvent.KEYCODE_DPAD_UP -> if (this === skip) { bar.requestFocus(); upFromBar() }
                KeyEvent.KEYCODE_DPAD_LEFT -> if (this === playNextButton) hideNextButton?.requestFocus()
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (this === hideNextButton) playNextButton?.requestFocus()
            }
            true
        }
    }

    /** Moves the offers to where they belong with or without the controls, and gives OK to whom it belongs. */
    private fun placeOffers() {
        fun place(view: View, low: Int) {
            val at = view.layoutParams as FrameLayout.LayoutParams
            val bottom = dp(if (shown) OFFER_RAISED else low)
            val up = bottom - at.bottomMargin
            if (up == 0) return
            at.bottomMargin = bottom
            view.layoutParams = at
            view.translationY = up.toFloat()
            view.enter(FOCUS_MS).translationY(0f).start()
        }
        place(skip, SKIP_LOW)
        offerNext()
        if (nextOffered) {
            place(upNextPanel.getChildAt(0), NEXT_LOW)
            if (!shown) playNextButton?.requestFocus()
        }
        skip.isFocusable = shown
        (skip.tag as? IntroSegment)?.let(::labelSkip)
        if (shown) return
        offeredAt = android.os.SystemClock.uptimeMillis()
    }

    private fun withdraw(view: View) {
        val had = view.hasFocus()
        view.visibility = View.GONE
        if (had && shown) playPause.requestFocus()
    }

    /** An episode that wasn't watched yet is blurred, if the viewer wants that. */
    private fun lookOf(video: Video) =
        if (Settings.blurThumbnails(this) && video.id !in Library.watched(item, meta?.videos.orEmpty())) Images.blurred else null

    /** The window goes, and that's all: the next episode still starts at the end. Until then it's the last of the chapters. */
    private fun dismissUpNext() {
        upNextDismissed = true
        closeNext()
    }

    /** This season's episodes in the shared glass list with their pictures. Watched ones have their check mark, and the one
     *  that's playing has the sign for that and the focus; picking another plays it. */
    private fun openEpisodes() {
        val episodes = seasonEpisodes(meta?.videos ?: return, videoId)
        val playing = episodes.indexOfFirst { it.id == videoId }
        if (playing < 0) return
        val season = episodes[playing].season
        val seen = Library.watched(item, meta?.videos.orEmpty())
        val blurs = Settings.blurThumbnails(this)
        choose(if (season == 0) getString(R.string.season_specials) else getString(R.string.season_number, season),
            episodes.map { listOf("E${it.episode}", it.title).filter(String::isNotBlank).joinToString(DOT) },
            checked = playing, mark = R.drawable.ic_play, widthDp = 520, picture = { i, still ->
                if (episodes[i].id in seen) still.foreground = WatchedMark(this, dp(16), dp(4))
                Images.load(episodes[i].thumbnail, still, dp(Screen.STILL_W), orElse = meta?.background,
                    look = if (blurs && i != playing && episodes[i].id !in seen) Images.blurred else null)
            }) { i ->
            if (i == playing) showControls(episodesButton) else playEpisode(episodes[i])
        }
    }

    private fun playNext(quietly: Int = 0) {
        if (nextOffered) over = true
        nextVideo()?.let { playEpisode(it, quietly) } ?: finish()
    }

    /** Starts [next] at once if its sources are ready. If not, hands it to the sources page, which finds them and starts it
     *  (preferring this release's group). [quietly]: episodes in a row that ended with no key pressed (0 when the viewer chose it). */
    private fun playEpisode(next: Video, quietly: Int = 0) {
        val videos = meta!!.videos
        val after = videos.getOrNull(videos.indexOf(next) + 1)?.takeIf { it.season != 0 }
        val name = intent.getStringExtra("name") ?: ""
        NextReady.stop() // what isn't done by now is done the usual way
        goesOn = true
        handsOver = authKey?.let { NextReady.of(it, next.id) }?.let { NextReady.queue(this, it, metaId).isNotEmpty() } == true
        startActivity(Intent(this, if (handsOver) PlayerActivity::class.java else StreamsActivity::class.java)
            .putExtra(NextReady.EXTRA, handsOver).putExtra("type", type).putExtra("id", metaId).putExtra("libraryId", libraryId).putExtra("name", name)
            .putExtra("poster", intent.getStringExtra("poster")).putExtra("background", intent.getStringExtra("background"))
            .putExtra("videoId", next.id).putExtra("nextVideoId", after?.id)
            .putExtra("label", "$name  ·  S${next.season} E${next.episode}")
            .putExtra("logo", meta?.logo).putExtra("still", next.thumbnail).putExtra("runtime", meta?.runtime)
            .putExtra("episode", "S${next.season} E${next.episode}  ·  ${next.title}")
            .putExtra("quiet", quietly).putExtra("sleepAt", sleepAt))
        finish()
    }

    /**
     * "Still watching?", in the Up next place: before the next episode once [QUIET_EPISODES] ended with no key pressed
     * ([next]), or when the sleep timer runs out (null: Resume). Playback stops, and the screen may sleep.
     */
    private fun showStillWatching(next: Video?) {
        if (offeringLower) dismissStall()
        if (shown) hideControls(force = true)
        options.visibility = View.GONE
        nextOffered = false
        count(false)
        if (next != null) over = true
        upNextPanel.visibility = View.GONE
        hideLoading()
        stillPanel.removeAllViews()
        stillPanel.visibility = View.VISIBLE
        player.pause()
        pausedShade.visibility = View.VISIBLE
        view.keepScreenOn = false // nobody may be watching: let the TV's own screen saver and sleep take over
        val play = pill(if (next != null) getString(R.string.player_play_episode, next.season, next.episode)
            else getString(R.string.action_resume), R.drawable.ic_play).apply {
            asOffer(BUTTON_H / 2)
            setOnClickListener { if (next != null) playNext() else leaveStillWatching() }
        }
        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        actions.addView(play, wrap())
        actions.addView(chip(R.string.player_exit_home).apply {
            asOffer(BUTTON_H / 2)
            setOnClickListener {
                startActivity(Intent(this@PlayerActivity, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                finish()
            }
        }, wrap().apply { marginStart = dp(8) })
        val title = next?.let { it.title.ifBlank { getString(R.string.episode_number, it.episode) } } ?: pauseTitle.text.toString()
        val why = if (next != null) getString(R.string.player_quiet_episodes, QUIET_EPISODES) else getString(R.string.player_sleep_paused)
        val content = column(Gravity.START).apply {
            setPadding(dp(18), dp(14), dp(18), dp(14))
            background = videoGlass(14)
            addView(caps(R.string.player_still_watching, TUNGSTEN).onArt())
            addView(text(title, SERIF_HERO, serif = true).onArt().apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            addView(text(why, SMALL, color = TEXT_2).onArt(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
            addView(actions, wrap().apply { topMargin = dp(16) })
        }
        stillPanel.addView(content, FrameLayout.LayoutParams(dp(500), -2, Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(PAD); bottomMargin = dp(68)
        })
        play.requestFocus()
    }

    /** Back or Resume on "Still watching?": at the end the player closes; mid-episode it stays paused with the controls. */
    private fun leaveStillWatching(resume: Boolean = true) {
        if (over || player.playbackState == Player.STATE_ENDED) return finish()
        stillPanel.visibility = View.GONE
        stillPanel.removeAllViews()
        view.keepScreenOn = true
        if (resume) player.play()
        showControls(playPause)
    }

    private fun setSleepAt(at: Long) {
        sleepAt = at
        intent.putExtra("sleepAt", at) // so another source of this video keeps the timer
    }

    /** OK on the Sleep row: Off → After this episode (series) → In 60 min → Off. */
    private fun cycleSleep() {
        when {
            stopAfter -> { stopAfter = false; setSleepAt(System.currentTimeMillis() + SLEEP_TIMER) }
            sleepAt > 0 -> setSleepAt(0)
            episodic -> stopAfter = true
            else -> setSleepAt(System.currentTimeMillis() + SLEEP_TIMER)
        }
        intent.putExtra("stopAfter", stopAfter)
    }

    /**
     * Switches the TV to a refresh rate the film divides into (24 Hz for 24 fps, 50 Hz for 25), as Just Player does, so
     * pans don't judder. Same resolution only; the window gives the mode back when the player closes.
     */
    private fun matchFrameRate(fps: Float) {
        if (fps <= 0f || !Settings.matchFrameRate(this)) return
        val display = window.decorView.display ?: return
        val now = display.mode
        fun fits(m: Display.Mode) = (m.refreshRate / fps).let { r -> r.roundToInt() >= 1 && abs(r - r.roundToInt()) < 0.0005f }
        if (fits(now)) return
        val best = display.supportedModes
            .filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight && fits(it) }
            .minByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }

    private fun commitPauseCheckpoint() {
        val nextId = nextVideo(onlyAired = false)?.id ?: intent.getStringExtra("nextVideoId")
        val committed = commitStopCheckpoint(
            record = { (if (started) record() else null) ?: item },
            nextVideoId = nextId,
            push = ::push,
            stop = { stopped, next -> Library.stopped(stopped, next, finished = over) },
        )
        if (!committed || Quiet.on) return
        val key = authKey ?: return
        val generation = WatchNext.currentGeneration()
        // Home button leaves the player in the background: update the launcher's row without returning to Alder.
        background({
            val context = applicationContext
            val locked = Profiles.active(context)?.pin != null
            val items = if (locked) emptyList() else WatchNext.continueItems(Stremio.savedLibrary(key)) { Stremio.library(key) } ?: return@background
            WatchNext.sync(context, key, items, locked, generation)
        }) {}
    }

    private fun push(snapshot: JSONObject? = item?.let { JSONObject(it.toString()) }) {
        if (isTrailer || !watched || player.isCurrentMediaItemLive || isLiveType(type)) return
        val key = authKey ?: return
        val copy = snapshot ?: return
        ProgressSaves.keep(key, copy, provisionalProgress)
        if (Quiet.on) return
        background({ syncWatchProgress(key) }) {} // if it fails, the TV has it and tries again: nothing for the viewer to do
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Someone is awake: the count of episodes with no key pressed starts again (also for another source of this one).
        if (event.action == KeyEvent.ACTION_DOWN && quiet != 0) { quiet = 0; intent.removeExtra("quiet") }
        if (stillPanel.visibility == View.VISIBLE) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) leaveStillWatching(resume = false)
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        val ok = event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER
        // Back isn't for what's over the picture: it leaves the player, as always.
        if (nextOffered && !shown) {
            val hide = hideNextButton
            if (hide != null && (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && hide.isFocused)) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    (if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) hide else playNextButton)?.requestFocus()
                }
                return true
            }
            if (ok && !tooSoon(event)) return super.dispatchKeyEvent(event) // any other button brings up the controls
        }
        if (stallPanel.visibility == View.VISIBLE) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) dismissStall()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        val down = event.action == KeyEvent.ACTION_DOWN
        if (down && started) touched = true
        // An add-on's subtitle loads the video again: the window it was picked in keeps working meanwhile.
        if (!started && options.visibility != View.VISIBLE) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (down) {
                    resolvingStreams?.cancel()
                    resolvingStreams = null
                    finish()
                }
                return true
            }
            return true
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { if (down) { if (player.playWhenReady) player.pause() else player.play() }; return true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (down) player.play(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (down) player.pause(); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (down) { showControls(bar); scrub(SKIP) }; return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { if (down) { showControls(bar); scrub(-SKIP) }; return true }
        }
        if (options.visibility == View.VISIBLE) {
            if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
            if (!down) closeOptions()
            return true
        }
        // Undo, while the note says the intro was skipped: OK plays it after all.
        if (skipNote.visibility == View.VISIBLE && !shown && down && ok && !tooSoon(event)) {
            main.removeCallbacks(noteTask)
            skipNote.visibility = View.GONE
            player.seekTo(undoTo)
            wakeKey = event.keyCode
            return true
        }
        // The OK that woke the controls: its repeats and release would otherwise press the button it focused.
        // Skip intro: OK jumps past it while the pill shows over the picture (the controls down).
        if (skip.visibility == View.VISIBLE && !shown && down && ok && !tooSoon(event)) {
            skipShown()
            wakeKey = event.keyCode
            return true
        }
        if (wakeKey != 0 && event.keyCode == wakeKey) {
            if (!down) wakeKey = 0
            return true
        }
        // Back with the controls up closes them; the next Back leaves the player.
        if (shown && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (!down) hideControls(force = true)
            return true
        }
        if (!shown && down) when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> { showControls(bar); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                wakeKey = event.keyCode
                if (player.playWhenReady) player.pause() else player.play()
                showControls(playPause)
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { showControls(); return true }
        }
        if (shown) showControls(null) // any key keeps them up a while longer
        return super.dispatchKeyEvent(event)
    }

    // ---------- skip intro ----------
    // IntroDB (api.introdb.app, community timings by IMDb id, season and episode; no key, nothing personal sent) says where
    // an episode's intro, recap and credits are. TheIntroDB is asked when it has no intro, and the
    // file's own chapters come first ([SkipIntro]). Settings › Skip intros: a known intro or recap goes by itself (never in
    // a season's first episode), or gets a "Skip intro" pill until the first source says it's over ([SkipIntro.buttonEnd]); a guess only
    // ever gets the pill, for 5 s. The credits start, when known, is when Up next appears, rather than the last 4% guess.
    // ponytail: shows with IMDb ids only (anime episode ids under an IMDb show count); anime with no IMDb id
    // (AniSkip by MAL id) and films' credits aren't asked for.
    private lateinit var skip: TextView
    private var segments = emptyList<IntroSegment>()
    private var introDbSegments = emptyList<IntroSegment>()
    private var timings = emptyList<IntroSegment>() // what both databases say, for when the button goes
    private var outroAt = 0L
    private var credits = emptyList<Long>() // where the databases say they start
    private var measured = 0L // the file's length, as last looked at
    private var skipShownAt = 0L
    private val skipped = mutableSetOf<IntroSegment>() // shown once and left alone, or skipped: not offered again this time
    private val skipTask = Runnable { checkSegments() }

    private lateinit var skipNote: TextView // "Intro skipped", for a moment after it went by itself
    private val skipMode by lazy { Settings.skipIntros(this) }
    private val leftAlone = mutableSetOf<IntroSegment>() // skipped by itself once, or sought into: from then on only the button
    private var undoTo = 0L
    private var touched = false // a key was pressed in this video
    private val noteTask = Runnable { skipNote.visibility = View.GONE }

    private var introDbAsked = false
    private var introDbKnows = false
    private var secondAsk: Triple<String, Int, Int>? = null // for TheIntroDB, once the length is known

    private fun fetchSegments() {
        if (!episodic || introDbAsked) return
        // A Kitsu or MAL episode id needs the show's videos for its season and number, so it waits for the meta.
        val (imdbId, season, episode) = introDbEpisode(metaId, videoId, meta?.videos) ?: return
        introDbAsked = true
        background({
            val json = JSONObject(Http.get("https://api.introdb.app/segments?imdb_id=$imdbId&season=$season&episode=$episode"))
            fun part(name: String) = json.optJSONObject(name)?.let { seg ->
                val startSec = seg.optDouble("start_sec", -1.0)
                val endSec = seg.optDouble("end_sec", -1.0)
                val confidence = seg.optDouble("confidence", 1.0)
                // Filter out low confidence segments (must be >= 0.8)
                if (confidence < 0.8 || startSec < 0 || endSec <= startSec) null
                else (startSec * 1000).toLong() to (endSec * 1000).toLong()
            }
            Triple(part("intro"), part("recap"), part("outro"))
        }) { r ->
            val (intro, recap, outro) = r.getOrNull() ?: Triple(null, null, null) // not there, or no answer: the second one may know
            introDbSegments = listOfNotNull(
                recap?.let { IntroSegment("Skip recap", it.first, it.second) },
                intro?.let { IntroSegment("Skip intro", it.first, it.second) }
            )
            credits = listOfNotNull(outro?.first)
            timings = introDbSegments
            reconcileSegments()
            introDbKnows = intro != null
            secondAsk = Triple(imdbId, season, episode)
        }
    }

    /** TheIntroDB (api.theintrodb.org, no key, nothing personal sent), for what IntroDB doesn't have, or else only for when
     *  the button goes. It wants the file's length. */
    private fun fetchSecond(durationMs: Long) {
        val (imdbId, season, episode) = secondAsk ?: return
        secondAsk = null
        background({
            SkipIntro.fromTheIntroDb(JSONObject(Http.get(
                "https://api.theintrodb.org/v4/media?imdb_id=$imdbId&season=$season&episode=$episode&duration_ms=$durationMs")))
        }) { r ->
            val (parts, creditsAt) = r.getOrNull() ?: return@background
            timings = timings + parts
            if (creditsAt > 0) credits = credits + creditsAt
            if (!introDbKnows) introDbSegments = introDbSegments + parts.filter { p -> introDbSegments.none { it.label == p.label } }
            reconcileSegments()
        }
    }

    private fun reconcileSegments() {
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        segments = SkipIntro.find(mkvChapters, introDbSegments, duration, episodic)
        outroAt = UpNext.credits(duration, (if (episodic) UpNext.inChapters(mkvChapters) else emptyList()) + credits)
        updateMarkers()
    }

    private fun updateMarkers() {
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        markers = TimelineMarkers.merge(mkvChapters.filter(ChapterStops::hasName), segments, outroAt, duration)
        bar.setMarkers(markers)
        if (shown) updateProgress()
    }

    private fun checkSegments() {
        main.removeCallbacks(skipTask)
        if (!started || player.isCurrentMediaItemLive) return run { main.postDelayed(skipTask, 500) }
        val position = player.currentPosition
        if (player.duration > 0 && player.duration != measured) { measured = player.duration; reconcileSegments() } // which timings can be right depends on it
        if (secondAsk != null && player.duration > 0) fetchSecond(player.duration)
        val now = segments.firstOrNull { skipMode != SkipMode.OFF && position >= it.startMs && position < it.endMs - 1_000 && it !in skipped }
        if (now != null && skipMode == SkipMode.AUTO && now.sure && !seasonStart() && now !in leftAlone && idleControls() && player.isCurrentMediaItemSeekable) {
            skipByItself(now, position)
        } else if (now == null || options.visibility == View.VISIBLE || position >= SkipIntro.buttonEnd(now, mkvChapters, timings) - 500) withdraw(skip)
        else if (skip.tag !== now || skip.visibility != View.VISIBLE) {
            if (skip.tag !== now) skipShownAt = System.currentTimeMillis()
            skip.tag = now
            labelSkip(now)
            if (!shown) offeredAt = android.os.SystemClock.uptimeMillis()
            skip.visibility = View.VISIBLE
        }
        // A guess may be wrong, so it goes away by itself; a known intro keeps its button until it ends.
        if (now != null && !now.sure && skip.tag === now && !skip.hasFocus() && System.currentTimeMillis() - skipShownAt > SKIP_SHOWN) { skipped += now; skip.visibility = View.GONE }
        val offerAt = UpNext.at(player.duration, outroAt)
        if (player.duration > 0 && position >= offerAt - 60_000 && !stillFetched) nextVideo()?.let {
            stillFetched = true
            Images.prefetch(it.thumbnail, dp(NEXT_STILL_W), look = lookOf(it))
        }
        offerNext()
        main.postDelayed(skipTask, 500)
    }

    private val IntroSegment.isRecap get() = label.contains("recap", ignoreCase = true)

    /** Playing, with nobody at the controls: they are down, or only up because the video just started. */
    private fun idleControls() = player.isPlaying && scrubTo < 0 && options.visibility != View.VISIBLE &&
        !nextOffered && (!shown || !touched)

    /** A season's first episode: its intro is new, so it only gets the button. */
    private fun seasonStart() = startsSeason(metaId, videoId, meta?.videos)

    /** The label names the kind ("Skip recap"), in the viewer's language, and OK as long as that's all it takes. */
    private fun labelSkip(s: IntroSegment) {
        skip.text = getString(if (s.isRecap) R.string.skip_recap else R.string.skip_intro) + if (shown) "" else "   OK"
    }

    private fun skipShown() {
        (skip.tag as? IntroSegment)?.takeIf { canSeek() }?.let { jumpPast(it) }
        withdraw(skip)
        hideControls()
    }

    private fun jumpPast(s: IntroSegment) {
        player.seekTo(s.endMs)
        skipped += s // after the seek, which forgets them: landing a little early doesn't offer it again
        skip.visibility = View.GONE
    }

    /** Past [s] without asking, with a note that says so: OK returns to where it was, and there it only gets the button. */
    private fun skipByItself(s: IntroSegment, from: Long) {
        leftAlone += s
        jumpPast(s)
        if (shown) hideControls()
        undoTo = from
        skipNote.text = getString(if (s.isRecap) R.string.recap_skipped else R.string.intro_skipped) + "   OK"
        skipNote.visibility = View.VISIBLE
        offeredAt = android.os.SystemClock.uptimeMillis()
        main.removeCallbacks(noteTask)
        main.postDelayed(noteTask, NOTE_SHOWN)
    }

    // ---------- player controls ----------
    private lateinit var controls: FrameLayout
    private lateinit var bar: SeekBar
    private lateinit var chapterPill: TextView
    private lateinit var elapsed: TextView
    private lateinit var length: TextView
    private lateinit var playPause: TextView
    private lateinit var audioButton: TextView
    private lateinit var trackStatus: TextView // "English  ·  Spanish subtitles", under the bar whenever the controls are up
    private lateinit var logo: ImageView
    private lateinit var logoWords: TextView
    private lateinit var episodesCell: FrameLayout
    private lateinit var episodesButton: TextView
    private lateinit var endTime: TextView // under the clock
    private lateinit var pauseTitle: TextView
    private lateinit var pauseInfo: LinearLayout
    private lateinit var pauseFacts: TextView
    private lateinit var yearBadge: TextView // of a film or an episode, always in the same place
    private lateinit var pauseBadges: LinearLayout
    private lateinit var pauseMetaRow: LinearLayout
    private lateinit var subtitle: TextView // S5 E2
    private val buttonLabels = mutableMapOf<View, TextView>()
    private var shown = false
    private var wakeKey = 0
    private var scrubTo = -1L
    private var chapterSnapMode = false
    // Up from the timeline opens the chapters: the chosen one in the middle, with the names of its neighbours. Left and Right
    // only choose, while the video plays on. OK goes there, and Down leaves everything as it is ([ChapterStops]).
    private lateinit var chapterRow: LinearLayout
    private lateinit var chosenName: TextView
    private lateinit var nameBefore: TextView
    private lateinit var nameAfter: TextView
    private var stops = emptyList<Stop>()
    private var picked = -1 // in [stops]; -1 is the chapter that's playing
    private var cameFrom = -1L // where the viewer jumped from
    private var cameFromAt = 0L
    private var endAt = 0L // the last chapter, once the viewer went there: probably the credits
    private var hasNext = false
    private var markers = emptyList<Marker>()
    private var mkvChapters = emptyList<MkvChapter>()
    private var shownBadges = emptyList<String>()
    private val hideTask = Runnable { hideControls() }
    private val progressTask = Runnable { updateProgress() }
    private val seekTask = Runnable { if (scrubTo >= 0) { player.seekTo(scrubTo); scrubTo = -1 } }

    private val pillBackground get() = GradientDrawable().apply {
        cornerRadius = dp(12).toFloat()
        setColor(0xCC0E0C0A.toInt())
    }

    private fun setChapterSnapMode(enabled: Boolean) {
        if (chapterSnapMode == enabled) return
        chapterSnapMode = enabled
        picked = -1
        if (enabled) findStops()
        chapterRow.visibility = if (enabled) View.VISIBLE else View.INVISIBLE
        if (enabled) { chapterRow.alpha = 0f; chapterRow.enter(FOCUS_MS).alpha(1f).start() }
        pauseMetaRow.enter(FOCUS_MS).alpha(if (enabled) 0f else 1f).start() // only the chapters matter now
        bar.invalidate()
        if (shown) updateProgress()
    }

    /** Opens the chapters, if there's anywhere to go. */
    private fun upFromBar(): Boolean {
        if (markers.size <= 1 && !nextIsAStop()) return false
        setChapterSnapMode(true)
        return true
    }

    /**
     * Whether the next episode is one more chapter at the end. When the credits are a chapter they're the way there: they bring
     * its window, which the viewer may have hidden.
     */
    private fun nextIsAStop() = hasNext && !nextOffered &&
        (upNextDismissed || outroAt <= 0 && !UpNext.probably(player.duration, markers.lastOrNull()?.timeMs ?: 0L))

    private fun findStops() {
        val now = player.currentPosition
        val back = cameFrom.takeIf { it >= 0 && abs(it - now) > 5_000 && android.os.SystemClock.uptimeMillis() - cameFromAt < BACK_FOR }
        val whole = meta?.videos?.firstOrNull { it.id == videoId }?.let { getString(R.string.episode_number, it.episode) }
        stops = ChapterStops.of(markers, player.duration, whole ?: intent.getStringExtra("name").orEmpty(), now,
            back?.let { getString(R.string.player_back_to, clock(it)) to it }, if (nextIsAStop()) getString(R.string.player_next_episode) else null)
    }

    /** A dot marks the chapter that's playing. */
    private fun paintChapters() {
        val here = ChapterStops.here(stops, player.currentPosition)
        val chosen = if (picked < 0) here else picked
        fun name(i: Int) = stops.getOrNull(i)?.let { (if (i == here) "•  " else "") + it.title }
        fun put(view: TextView, words: String) {
            if (view.text.toString() != words) view.text = words
            view.visibility = if (words.isEmpty()) View.GONE else View.VISIBLE
        }
        put(chosenName, name(chosen).orEmpty())
        put(nameBefore, name(chosen - 1)?.let { "$it   ‹" }.orEmpty())
        put(nameAfter, name(chosen + 1)?.let { "›   $it" }.orEmpty())
    }

    private fun moveInChapters(by: Int) {
        val here = ChapterStops.here(stops, player.currentPosition)
        val to = ((if (picked < 0) here else picked) + by).coerceIn(stops.indices)
        picked = if (to == here) -1 else to
        updateProgress()
    }

    private fun goToChosen() {
        val stop = stops.getOrNull(picked)
        setChapterSnapMode(false)
        if (stop == null) return
        if (stop.kind == Stop.Kind.NEXT) return playNext()
        cameFrom = if (stop.kind == Stop.Kind.BACK) -1L else player.currentPosition
        cameFromAt = android.os.SystemClock.uptimeMillis()
        if (stop.timeMs == markers.lastOrNull()?.timeMs && UpNext.probably(player.duration, stop.timeMs)) endAt = stop.timeMs - 1_500
        player.seekTo(stop.timeMs)
        updateProgress()
    }

    /** What's playing below its show: [title], or nothing for a film, whose name is in the row of buttons already. */
    private fun nameEpisode(title: String?) {
        pauseTitle.text = title ?: intent.getStringExtra("name").orEmpty()
        pauseTitle.visibility = if (title == null) View.GONE else View.VISIBLE
    }

    /** The logo at [url] in the row of buttons, as large as its shape allows there, or the name in words. */
    private fun loadLogo(url: String?) {
        if (logo.visibility == View.VISIBLE) return
        Images.load(url, logo, SearchLook(this).of(SearchLook.LOGO_W), look = SearchLook.lightLogo, failed = { logoWords.visibility = View.VISIBLE }) {
            val shape = logo.drawable?.let { it.intrinsicWidth / it.intrinsicHeight.toFloat() } ?: return@load
            val width = minOf(LOGO_MOST.toFloat(), LOGO_H * shape)
            logo.layoutParams = logo.layoutParams.apply { this.width = dp(width.roundToInt()); height = dp((width / shape).roundToInt()) }
            logoWords.visibility = View.GONE
            logo.visibility = View.VISIBLE
        }
    }

    private fun buildControls(): FrameLayout {
        pauseTitle = text("", 22f, serif = true).onArt().apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        nameEpisode(if (isTrailer) getString(R.string.action_trailer) else intent.getStringExtra("episode")?.substringAfter("  ·  ", "")?.takeIf { it.isNotBlank() })
        subtitle = text(if (isTrailer) "" else intent.getStringExtra("episode")?.substringBefore("  ·  ").orEmpty(), SMALL, color = TEXT_2).onArt()
        pauseFacts = text(if (sources.isEmpty() && !isTrailer) getString(R.string.finding_sources) else "", SMALL, color = TEXT_2).onArt()
        yearBadge = badgeView("").apply { visibility = View.GONE }
        pauseBadges = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        pauseMetaRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(yearBadge, LinearLayout.LayoutParams(-2, dp(20)).apply { marginEnd = dp(6) })
            addView(pauseBadges, wrap())
        }
        pauseInfo = column(Gravity.START or Gravity.CENTER_VERTICAL).apply {
            addView(pauseTitle, LinearLayout.LayoutParams(dp(640), -2).apply { bottomMargin = dp(2) })
            addView(pauseFacts, wrap())
        }
        refreshBadges()

        trackStatus = text("", SMALL, color = TEXT_2).onArt().apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        chapterPill = text("", SMALL, color = TEXT_2).onArt().apply {
            setPadding(dp(10), dp(3), dp(10), dp(3))
            background = pillBackground
            visibility = View.INVISIBLE
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        fun name() = text("", SMALL, color = TEXT).apply { maxLines = 1; maxWidth = dp(250); ellipsize = TextUtils.TruncateAt.END }
        nameBefore = name()
        nameAfter = name()
        chosenName = text("", SMALL, color = BASE).apply {
            setPadding(dp(12), dp(3), dp(12), dp(3))
            background = rounded(TEXT, 12)
            maxLines = 1; maxWidth = dp(300); ellipsize = TextUtils.TruncateAt.END
        }
        chapterRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.INVISIBLE
            background = pillBackground
            addView(nameBefore, wrap().apply { marginStart = dp(12); marginEnd = dp(10) })
            addView(chosenName, wrap())
            addView(nameAfter, wrap().apply { marginStart = dp(10); marginEnd = dp(12) })
            // The chosen one stays in the middle of the screen, however long the names beside it are.
            addOnLayoutChangeListener { row, _, _, _, _, _, _, _, _ -> row.translationX = row.width / 2f - (chosenName.left + chosenName.right) / 2f }
        }
        elapsed = text("", SMALL).onArt()
        length = text("", SMALL).onArt()
        bar = SeekBar(this).apply {
            id = View.generateViewId()
            isFocusable = true
            contentDescription = getString(R.string.player_seek)
            setOnFocusChangeListener { _, focused ->
                if (!focused) setChapterSnapMode(false)
                invalidate()
                if (shown) updateProgress() // its chapter comes and goes with it, not half a second later
            }
            setOnClickListener {
                if (chapterSnapMode) goToChosen() else if (player.playWhenReady) player.pause() else player.play()
            }
            setOnKeyListener { _, code, event ->
                if (chapterSnapMode) {
                    val ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                    if (!ok && code !in ARROWS) return@setOnKeyListener false
                    if (ok && event.action == KeyEvent.ACTION_UP) goToChosen()
                    if (event.action == KeyEvent.ACTION_DOWN) when (code) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> moveInChapters(-1)
                        KeyEvent.KEYCODE_DPAD_RIGHT -> moveInChapters(1)
                        KeyEvent.KEYCODE_DPAD_DOWN -> setChapterSnapMode(false)
                        KeyEvent.KEYCODE_DPAD_UP -> offer()?.requestFocus()
                    }
                    true
                } else {
                    val by = when (code) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> -1
                        KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            offer()?.let { if (event.action == KeyEvent.ACTION_DOWN) it.requestFocus(); return@setOnKeyListener true }
                            return@setOnKeyListener event.action == KeyEvent.ACTION_DOWN && upFromBar()
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (scrubTo >= 0) {
                                scrubTo = -1
                                updateProgress()
                            }
                            return@setOnKeyListener false
                        }
                        else -> return@setOnKeyListener false
                    }
                    if (event.action == KeyEvent.ACTION_DOWN)
                        scrub(by * when { event.repeatCount < 10 -> SKIP; event.repeatCount < 30 -> 30_000L; else -> 60_000L })
                    true
                }
            }
        }

        audioButton = button(getString(R.string.player_audio_subtitles), R.drawable.ic_subtitles) { openOptions() }
        val streamButton = button(getString(R.string.player_change_stream), R.drawable.ic_layers) { changeStream() }
        playPause = button(getString(R.string.player_pause), R.drawable.ic_pause, primary = true) {
            if (player.playWhenReady) player.pause() else player.play()
        }
        episodesButton = button(getString(R.string.action_episodes), R.drawable.ic_episodes) { openEpisodes() }
        // Like and Not for me: a filled thumb shows which one is set. They say what they're about, for in an episode they
        // could be taken for that episode's.
        val profile = Profiles.active(this)?.takeIf { it.authKey == authKey && (type == "movie" || type == "series") }
        val thumbs = mutableListOf<Pair<TextView, () -> Unit>>()
        fun thumb(like: Boolean, words: Int, undo: Int, icon: Int, iconOn: Int): TextView {
            fun on() = profile != null && libraryId in
                if (like) Library.savedLiked(this, profile.id) else Library.savedNotForMe(this, profile.id)
            val button = button(getString(words), icon) {
                val name = intent.getStringExtra("name").orEmpty()
                val before = disliked()
                if (profile != null) saveMark(profile, type, libraryId, name, intent.getStringExtra("poster"), like, !on()) {
                    // The player saves its own copy of the title, so that has to know too.
                    if (before != disliked()) item?.let { Library.setDisliked(it, !before) }
                    thumbs.forEach { it.second() }
                }
            }
            fun paint() {
                icon(button, if (on()) iconOn else icon, if (on()) TUNGSTEN else TEXT)
                button.contentDescription = getString(if (on()) undo else words)
                buttonLabels.getValue(button).text = button.contentDescription
            }
            paint()
            thumbs += button to ::paint
            return button
        }
        val film = type == "movie"
        val likeButton = thumb(true, if (film) R.string.player_like_movie else R.string.player_like_show, R.string.action_undo_like, R.drawable.ic_like, R.drawable.ic_like_on)
        val notForMeButton = thumb(false, if (film) R.string.player_movie_not_for_me else R.string.player_show_not_for_me, R.string.action_undo_not_for_me, R.drawable.ic_not_for_me, R.drawable.ic_not_for_me_on)
        episodesCell = buttonCell(episodesButton).apply { visibility = View.GONE }
        // Play is alone in the middle. At the left is the title, with the thumbs next to it, for they are about all of it.
        // The rest is at the right, what's used most the nearest: one press from Play.
        fun side(edge: Int, vararg cells: View) = LinearLayout(this).apply {
            clipChildren = false // a focused button's label is wider than its cell
            clipToPadding = false
            gravity = edge or Gravity.TOP
            cells.forEach { addView(it) }
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        logo = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; visibility = View.GONE }
        logoWords = text(intent.getStringExtra("name").orEmpty(), 17f, serif = true).onArt().apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(NAME_MOST); visibility = View.GONE
        }
        val title = FrameLayout(this).apply {
            addView(logo, FrameLayout.LayoutParams(dp(LOGO_MOST), dp(LOGO_H), Gravity.CENTER_VERTICAL))
            addView(logoWords, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL))
            layoutParams = LinearLayout.LayoutParams(-2, dp(50)).apply { marginStart = dp(CELL_SIDE); marginEnd = dp(22 - CELL_SIDE) }
        }
        val rated = !isTrailer && profile != null
        val buttons = LinearLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
            val inset = dp(PAD - CELL_SIDE)
            setPadding(inset, 0, inset, 0)
            addView(if (rated) side(Gravity.START, title, buttonCell(likeButton), buttonCell(notForMeButton)) else side(Gravity.START, title))
            addView(buttonCell(playPause, true))
            addView(if (isTrailer) side(Gravity.END) else side(Gravity.END, buttonCell(audioButton), episodesCell, buttonCell(streamButton, edge = Gravity.END)))
        }
        for (button in listOf(streamButton, audioButton, episodesButton, playPause, likeButton, notForMeButton)) button.nextFocusUpId = bar.id
        playPause.id = View.generateViewId()
        bar.nextFocusDownId = playPause.id
        loadLogo(intent.getStringExtra("logo") ?: Images.logoFor(metaId))
        return FrameLayout(this).apply {
            visibility = View.GONE
            alpha = 0f
            addView(View(context).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0xBF0E0C0A.toInt(), 0x730E0C0A, 0x000E0C0A))
            }, FrameLayout.LayoutParams(-1, dp(150), Gravity.TOP))
            addView(View(context).apply {
                background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                    intArrayOf(0xBF0E0C0A.toInt(), 0x590E0C0A, 0x000E0C0A))
            }, FrameLayout.LayoutParams(-1, dp(200), Gravity.BOTTOM))
            addView(TextClock(this@PlayerActivity).apply {
                format12Hour = TIME; format24Hour = TIME
                textSize = BODY; setTextColor(TEXT); typeface = text("", BODY).typeface
                onArt()
            }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(CLOCK_TOP); rightMargin = dp(PAD)
            })
            endTime = text("", SMALL, color = TEXT_2).onArt()
            addView(endTime, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(54); rightMargin = dp(PAD)
            })
            // Level with the middle of the clock and the end time, across from them.
            addView(pauseInfo, FrameLayout.LayoutParams(-2, dp(64), Gravity.TOP or Gravity.START).apply {
                leftMargin = dp(PAD); topMargin = dp(20)
            })
            addView(pauseMetaRow, FrameLayout.LayoutParams(-2, dp(20), Gravity.BOTTOM or Gravity.START).apply {
                leftMargin = dp(PAD); bottomMargin = dp(OFFER_RAISED) // clear of the chapter's name
            })
            addView(chapterPill, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
                leftMargin = dp(PAD); bottomMargin = dp(147)
            })
            addView(chapterRow, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(147) })
            addView(bar, FrameLayout.LayoutParams(-1, dp(24), Gravity.BOTTOM).apply {
                leftMargin = dp(PAD); rightMargin = dp(PAD); bottomMargin = dp(121)
            })
            addView(elapsed, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
                leftMargin = dp(PAD); bottomMargin = dp(101)
            })
            addView(length, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = dp(PAD); bottomMargin = dp(101)
            })
            addView(buttons, FrameLayout.LayoutParams(-1, dp(76), Gravity.BOTTOM).apply {
                bottomMargin = dp(11)
            })
        }
    }

    private fun refreshBadges(tracks: Tracks = player.currentTracks) {
        if (!::pauseBadges.isInitialized) return
        if (isTrailer) {
            pauseBadges.visibility = View.GONE
            return
        }
        fun playing(type: Int) = tracks.groups.firstOrNull { it.type == type && it.isSelected }?.getTrackFormat(0)
        val video = playing(C.TRACK_TYPE_VIDEO)
        val audio = playing(C.TRACK_TYPE_AUDIO)
        val badges = playerBadges(
            stream = currentSource?.stream,
            videoHeight = player.videoFormat?.height?.takeIf { it > 0 } ?: video?.height ?: 0,
            videoWidth = player.videoFormat?.width?.takeIf { it > 0 } ?: video?.width ?: 0,
            videoMime = video?.sampleMimeType,
            audioMime = audio?.sampleMimeType,
            audioLabel = audio?.label,
        )
        if (badges == shownBadges && pauseBadges.childCount > 0) return
        shownBadges = badges
        pauseBadges.removeAllViews()
        pauseBadges.visibility = if (badges.isEmpty()) View.GONE else View.VISIBLE
        badges.forEachIndexed { index, badge ->
            pauseBadges.addView(badgeView(badge), LinearLayout.LayoutParams(-2, dp(20)).apply {
                if (index > 0) marginStart = dp(6)
            })
        }
    }

    private fun badgeView(label: String) = text(label, 9.5f, bold = true, color = TEXT_2).apply {
        gravity = Gravity.CENTER
        includeFontPadding = false
        letterSpacing = 0.05f
        background = GradientDrawable().apply {
            setColor(0xEB0E0C0A.toInt())
            cornerRadius = dp(4).toFloat()
            setStroke(dp(1), 0x66FFF0DC)
        }
        setPadding(dp(6), 0, dp(6), 0)
    }

    /** An icon of [size] dp in the middle of whatever it's drawn over (a button's circle). */
    private fun centred(res: Int, size: Int, tint: Int) = getDrawable(res)?.mutate()?.let { d ->
        d.setTint(tint)
        android.graphics.drawable.LayerDrawable(arrayOf(d)).apply {
            setLayerSize(0, dp(size), dp(size)); setLayerGravity(0, Gravity.CENTER)
        }
    }

    private fun button(label: String, res: Int, primary: Boolean = false, onClick: () -> Unit): TextView {
        val words = text(label, SMALL, color = TEXT_2).onArt().apply {
            gravity = Gravity.CENTER; visibility = View.INVISIBLE
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        val control = text("", BODY).apply {
            gravity = Gravity.CENTER
            contentDescription = label
            isFocusable = true
            setOnFocusChangeListener { view, focused ->
                paint(this)
                if (primary) view.grow(focused).start()
                words.visibility = if (focused) View.VISIBLE else View.INVISIBLE
            }
            setOnClickListener { onClick() }
        }
        buttonLabels[control] = words
        icons[control] = Icon(res, if (primary) 25 else 20)
        paint(control)
        return control
    }

    private class Icon(var res: Int, val radius: Int, var tint: Int = TEXT)
    private val icons = HashMap<View, Icon>()

    private fun icon(button: TextView, res: Int, tint: Int = TEXT) {
        icons.getValue(button).let { it.res = res; it.tint = tint }
        paint(button)
    }

    /** Only the button that the remote is on is light, also Play: a second light one would look chosen too. */
    private fun face(focused: Boolean, radius: Int): Drawable = if (focused) rounded(TEXT, radius) else
        android.graphics.drawable.LayerDrawable(arrayOf(rounded(VIDEO_CONTROL_BASE, radius), glass(radius)))

    private fun paint(button: TextView) {
        val icon = icons.getValue(button)
        button.background = face(button.isFocused, icon.radius)
        button.foreground = centred(icon.res, icon.radius, if (button.isFocused) BASE else icon.tint)
    }

    /** A button with its words below: in line with its outer side at the left or right [edge] of the screen, so long ones stay on it, else in the middle. The middles of all buttons are in one line: the [primary] one is larger. */
    private fun buttonCell(control: TextView, primary: Boolean = false, edge: Int = Gravity.CENTER_HORIZONTAL) = FrameLayout(this).apply {
        clipChildren = false
        clipToPadding = false
        addView(control, FrameLayout.LayoutParams(dp(if (primary) 50 else 40), dp(if (primary) 50 else 40),
            Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(if (primary) 0 else 5) })
        val side = if (edge == Gravity.CENTER_HORIZONTAL) 0 else dp(CELL_SIDE)
        addView(buttonLabels.getValue(control).apply { gravity = Gravity.CENTER_VERTICAL or edge }, FrameLayout.LayoutParams(dp(160), dp(18),
            Gravity.TOP or edge).apply { topMargin = dp(53); marginStart = side; marginEnd = side })
        layoutParams = LinearLayout.LayoutParams(dp(if (primary) 70 else CELL_W), dp(76))
    }

    private var cues = emptyList<Cue>()
    private val pictureText = SubtitleLayout.PictureText()
    private var subtitleTrack: androidx.media3.common.TrackGroup? = null

    /** The current subtitles at the viewer's size and position, or at the top while the controls and title show. */
    private fun placeSubtitles() {
        val size = Settings.subtitleSize(this)
        val room = SubtitleLayout.room(Settings.subtitleOffset(this))
        val top = if (shown) dp(SUBTITLES_TOP) / resources.displayMetrics.heightPixels.toFloat() else null
        val subs = view.subtitleView ?: return
        subs.setFractionalTextSize(SubtitleLayout.textFraction(size))
        subs.setBottomPaddingFraction(room)
        subs.setCues(SubtitleLayout.place(cues, size, room, top, filmFrame(), pictureText.height))
    }

    /** Brings the controls up with [focus] focused (null: leaves focus where it is) and restarts the time to hide. */
    private fun showControls(focus: View? = playPause) {
        if (!started) return // the title card has the screen until there's a picture to control
        if (options.visibility == View.VISIBLE) return // they would come up behind that window and take the remote
        main.removeCallbacks(hideTask)
        if (!shown) {
            shown = true
            placeOffers()
            skipNote.visibility = View.GONE // it would lie over the bar
            placeSubtitles() // to the top, clear of the title, seek bar and buttons
            controls.visibility = View.VISIBLE
            controls.enter(FOCUS_MS).alpha(1f).start()
            (focus ?: playPause).requestFocus() // first, for the bar gets it by itself and would flash its chapter
            updateProgress()
        } else focus?.requestFocus()
        if (player.playWhenReady) main.postDelayed(hideTask, HIDE)
    }

    private fun hideControls(force: Boolean = false) {
        if (!force && !player.playWhenReady) return
        setChapterSnapMode(false)
        chapterPill.visibility = View.INVISIBLE
        if (shown) { shown = false; placeOffers() }
        main.removeCallbacks(hideTask)
        main.removeCallbacks(progressTask)
        controls.exit(ENTER_MS).alpha(0f).withEndAction {
            if (!shown) {
                controls.visibility = View.GONE
                placeSubtitles()
            }
        }.start()
    }

    private fun updateProgress() {
        main.removeCallbacks(progressTask)
        if (!shown && options.visibility != View.VISIBLE) return
        val live = player.isCurrentMediaItemLive
        val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        val now = player.currentPosition
        val aim = if (chapterSnapMode) stops.getOrNull(picked) else null // the knob shows where OK would go
        val position = if (scrubTo >= 0) scrubTo else aim?.takeIf { it.kind != Stop.Kind.NEXT }?.timeMs ?: now
        if (shown) {
            if (!bar.isIndeterminate) {
                bar.set(if (aim != null) now else position, player.bufferedPosition, if (live) 0L else duration, aim?.timeMs ?: -1L)
                elapsed.text = if (live) getString(R.string.player_live) else clock(position)
                length.text = if (live || duration <= 0) "" else "−${clock((duration - position).coerceAtLeast(0))}"
            }
            if (chapterSnapMode) paintChapters()
            val active = if (markers.size > 1) TimelineMarkers.findCurrent(markers, position) else null
            val onlyNext = active == null && bar.isFocused && offer() == null && nextIsAStop()
            if ((bar.isFocused || scrubTo >= 0) && !chapterSnapMode && (active != null || onlyNext) && !live) {
                chapterPill.text = when {
                    active == null -> "▲  " + getString(R.string.player_next_episode)
                    bar.isFocused && scrubTo < 0 && offer() == null -> getString(R.string.player_chapters, active.title)
                    else -> active.title
                }
                chapterPill.visibility = View.VISIBLE
                val knob = dp(if (bar.isFocused) 9 else 6).toFloat()
                val barWidth = bar.width.takeIf { it > 0 } ?: (controls.width - 2 * dp(PAD))
                val knobX = knob + (barWidth - 2 * knob) * (if (duration > 0) position.coerceIn(0, duration) / duration.toFloat() else 0f)
                chapterPill.post {
                    val pillWidth = chapterPill.width
                    val targetX = (knobX - pillWidth / 2f).coerceIn(0f, (barWidth - pillWidth).toFloat().coerceAtLeast(0f))
                    chapterPill.translationX = targetX
                }
            } else {
                chapterPill.visibility = View.INVISIBLE
            }
        }
        if (options.visibility == View.VISIBLE) {
            optionsBar.set(position, player.bufferedPosition, if (live) 0L else duration)
            optionsElapsed.text = if (live) getString(R.string.player_live) else clock(position)
            optionsLeft.text = if (live || duration <= 0) "" else "−${clock((duration - position).coerceAtLeast(0))}"
        }
        val remaining = (duration - position).coerceAtLeast(0)
        val end = if (duration > 0) timeIn(remaining) else null
        if (started) {
            pauseFacts.text = subtitle.text
            endTime.text = playerEndTime(end, isTrailer, live, getString(R.string.player_ends_at))
            pauseFacts.visibility = if (pauseFacts.text.isEmpty()) View.GONE else View.VISIBLE
        }
        main.postDelayed(progressTask, 500)
    }

    private fun clock(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    /** Moves the playing point by [by] ms; the seek itself waits until the presses stop (SEEK_SETTLE). */
    private fun scrub(by: Long) {
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        if (player.isCurrentMediaItemLive || !canSeek()) return
        scrubTo = ((if (scrubTo >= 0) scrubTo else player.currentPosition) + by).coerceIn(0, maxOf(0, duration - 1_000))
        updateProgress()
        main.removeCallbacks(seekTask)
        main.postDelayed(seekTask, SEEK_SETTLE)
    }

    /** Whether this file can jump to another second. A seek in one that can't (no index, even by bitrate) lands on
     *  0:00, so it's refused with a word instead; once per source. */
    private fun canSeek(): Boolean {
        if (player.isCurrentMediaItemSeekable) return true
        if (!toldUnseekable) {
            toldUnseekable = true
            android.widget.Toast.makeText(this, getString(R.string.player_cannot_seek), android.widget.Toast.LENGTH_LONG).show()
        }
        return false
    }
    private var toldUnseekable = false

    /** The source list for this video, from this second; the player closes, and a pick starts a new one. */
    /**
     * The source list over a paused player, not in its place: Back comes back to the same picture at once, with no
     * reload (a debrid link can expire meanwhile, and a file that can't seek would restart at 0:00). A source picked
     * there comes back in [onActivityResult] and plays from the same second.
     */
    private fun changeStream() {
        playAfterSources = player.playWhenReady
        player.pause()
        startActivityForResult(Intent(this, StreamsActivity::class.java).putExtras(intent).apply {
            removeExtra("picked"); removeExtra("maxHeight")
            putExtra("pick", true); putExtra("fromPlayer", true)
            currentSource?.let { putExtra("playing", it.stream.toJson().toString()) }
            if (player.duration > 0) putExtra("durationMs", player.duration)
            if (!player.isCurrentMediaItemLive) putExtra("resumeAt", position())
        }, SOURCES_REQUEST)
    }
    private var playAfterSources = false

    /** Back from the source list: the picked source at the same second, or the paused one as it was. */
    private fun sourcesClosed(resultCode: Int, data: Intent?) {
        val picked = data?.getStringExtra("sources")?.takeIf { resultCode == RESULT_OK }
        if (picked == null) {
            // The list is see-through (Alder.Over), so this screen was only paused and its picture is still there.
            if (playAfterSources) player.play()
            return
        }
        resolvingStreams?.cancel()
        resolvingStreams = null
        failureWhileFindingSources = null
        findSources = null
        sources = JSONArray(picked).objects().map { PlaybackSource(Stream.read(it)) }
        at = 0
        resetSourceState()
        intent.putExtra("picked", true) // as before: if it fails, say so and offer the list again
        dismissStall()
        load(if (player.isCurrentMediaItemLive) 0L else position())
    }

    // ---------- playback options, after design/player-options-cinematic-minimal-glass.png ----------
    // A panel down the left over a darkening: the audio tracks, the subtitles (Off first), and Change stream with the
    // source playing, then the Sleep row. The chosen track has a tick; OK on another switches to it there and then. Back closes it.
    private lateinit var options: FrameLayout
    private lateinit var optionsBar: SeekBar
    private lateinit var optionsElapsed: TextView
    private lateinit var optionsLeft: TextView

    private fun openOptions() {
        hideControls(force = true)
        controls.visibility = View.GONE
        options.removeAllViews()

        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(22))
            clipToPadding = true
            clipChildren = true
            background = videoGlass(14)
        }
        val sheetWidth = dp(460)
        options.addView(sheet, FrameLayout.LayoutParams(sheetWidth, resources.displayMetrics.heightPixels - dp(54)).apply {
            leftMargin = dp(27); topMargin = dp(27)
        })

        sheet.addView(text(R.string.player_audio_subtitles, SERIF_TITLE, serif = true), wrap())
        sheet.addView(text(listOfNotNull(pauseTitle.text.toString().takeIf { it.isNotBlank() },
            subtitle.text.toString().takeIf { it.isNotBlank() }, yearBadge.text.toString().takeIf { it.isNotBlank() }).joinToString(DOT),
            SMALL, color = TEXT_2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, wrap().apply { topMargin = dp(4) })

        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        sheet.addView(tabsRow, LinearLayout.LayoutParams(-1, dp(36)).apply {
            topMargin = dp(14); bottomMargin = dp(12)
        })

        val tabPills = mutableListOf<TextView>()
        val tabNames = listOf(R.string.tab_subtitles, R.string.tab_audio, R.string.tab_sync_style).map(::getString)
        var currentTab = 0

        val panelsContainer = FrameLayout(this).apply {
            clipChildren = true
            clipToPadding = true
            setPadding(0, 0, 0, dp(48))
        }
        val contentScroll = object : ScrollView(this) {
            override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int {
                if (childCount == 0) return 0
                val screenTop = scrollY
                val screenBottom = screenTop + height
                val margin = dp(44)
                return when {
                    rect.top < screenTop + margin -> rect.top - (screenTop + margin)
                    rect.bottom > screenBottom - margin -> rect.bottom - (screenBottom - margin)
                    else -> 0
                }
            }
        }.apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = true
            clipChildren = true
            isFillViewport = true
            isSmoothScrollingEnabled = true
            addView(panelsContainer, FrameLayout.LayoutParams(-1, -2))
        }
        sheet.addView(contentScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val subtitlesPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = true
            clipToPadding = true
        }
        val audioPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = true
            clipToPadding = true
        }
        val syncPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = true
            clipToPadding = true
        }

        fun styleTabPill(index: Int) {
            val pill = tabPills[index]
            val isSelected = index == currentTab
            val isFocused = pill.isFocused
            // Only the remote's place is filled in; the open tab has a line under it.
            pill.background = when {
                isFocused -> GradientDrawable().apply {
                    setColor(ROW_FOCUSED)
                    cornerRadius = dp(13).toFloat()
                    setStroke(dp(1), TUNGSTEN_RIM)
                }
                isSelected -> underlined(null, pill.paint.measureText(pill.text.toString()).toInt())
                else -> null
            }
            pill.setTextColor(when {
                isFocused -> TEXT
                isSelected -> TUNGSTEN
                else -> TEXT_2
            })
        }

        fun switchTab(newTab: Int) {
            if (currentTab == newTab) return
            currentTab = newTab
            tabPills.indices.forEach { styleTabPill(it) }
            subtitlesPanel.visibility = if (currentTab == 0) View.VISIBLE else View.GONE
            audioPanel.visibility = if (currentTab == 1) View.VISIBLE else View.GONE
            syncPanel.visibility = if (currentTab == 2) View.VISIBLE else View.GONE
            contentScroll.scrollTo(0, 0)
        }

        tabNames.forEachIndexed { i, title ->
            val pill = text(title, SMALL, bold = true).apply {
                id = View.generateViewId()
                isFocusable = true
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(4), dp(12), dp(4))
                setOnFocusChangeListener { v, hasFocus ->
                    if (hasFocus) {
                        switchTab(i)
                        contentScroll.scrollTo(0, 0)
                    }
                    styleTabPill(i)
                }
                setOnClickListener {
                    switchTab(i)
                }
            }
            tabPills.add(pill)
            tabsRow.addView(pill, LinearLayout.LayoutParams(0, -1, 1f))
        }

        tabPills[0].nextFocusRightId = tabPills[1].id
        tabPills[0].nextFocusLeftId = tabPills[0].id
        tabPills[1].nextFocusLeftId = tabPills[0].id
        tabPills[1].nextFocusRightId = tabPills[2].id
        tabPills[2].nextFocusLeftId = tabPills[1].id
        tabPills[2].nextFocusRightId = tabPills[2].id

        tabPills.forEachIndexed { index, pill ->
            pill.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    val activePanel = when (index) {
                        0 -> subtitlesPanel
                        1 -> audioPanel
                        else -> syncPanel
                    }
                    val target = findFirstFocusable(activePanel)
                    if (target != null) {
                        target.requestFocus()
                        return@setOnKeyListener true
                    }
                }
                false
            }
        }

        var syncTimingHeader: TextView? = null
        val timingResetPills = mutableListOf<TextView>()

        fun updateAllTimingHeaders() {
            val label = timing(subDelay)
            syncTimingHeader?.text = getString(R.string.subtitle_timing_heading, label).uppercase()
            timingResetPills.forEach { it.setTextColor(if (subDelay != 0L) TUNGSTEN else TEXT_3) }
        }

        fun adjustTiming(delta: Long) {
            setSubtitleDelay((subDelay + delta).coerceIn(-10_000L, 10_000L))
            updateAllTimingHeaders()
        }

        fun resetTiming() {
            setSubtitleDelay(0L)
            updateAllTimingHeaders()
        }

        var currentBg = Settings.subtitleBackground(this)
        fun applySubtitleStyle() {
            view.subtitleView?.setStyle(CaptionStyleCompat(Settings.subtitleColor(this@PlayerActivity),
                if (currentBg) 0xB3000000.toInt() else Color.TRANSPARENT, Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, Color.BLACK, null))
        }

        val colors = listOf(
            "white" to getString(R.string.color_white),
            "gray" to getString(R.string.color_gray),
            "yellow" to getString(R.string.color_yellow),
            "cyan" to getString(R.string.color_cyan),
            "cream" to getString(R.string.color_cream),
            "warm_white" to getString(R.string.color_warm_white)
        )
        var currentSubColor = Settings.subtitleColorName(this)
        val colorPillUpdaters = mutableMapOf<String, () -> Unit>()

        fun selectColor(colorValue: String) {
            currentSubColor = colorValue
            Settings.setSubtitleColor(this@PlayerActivity, colorValue)
            applySubtitleStyle()
            colorPillUpdaters.values.forEach { it() }
        }

        fun createColorRow(slot: String): LinearLayout {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val pills = mutableListOf<TextView>()
            colors.forEachIndexed { idx, (colorValue, colorLabel) ->
                val p = text(colorLabel, SMALL, bold = true, color = if (currentSubColor == colorValue) TUNGSTEN else TEXT_2).apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    rowFocus(8, rest = { pillRest(currentSubColor == colorValue) }) { has ->
                        setTextColor(if (currentSubColor == colorValue) TUNGSTEN else if (has) TEXT else TEXT_2)
                    }
                    setOnClickListener { selectColor(colorValue) }
                }
                pills.add(p)
                row.addView(p, LinearLayout.LayoutParams(0, dp(30), 1f).apply {
                    if (idx < colors.lastIndex) marginEnd = dp(5)
                })
            }
            colorPillUpdaters[slot] = {
                pills.forEachIndexed { i, pill ->
                    val active = colors[i].first == currentSubColor
                    if (!pill.isFocused) pill.background = pillRest(active)
                    pill.setTextColor(if (active) TUNGSTEN else if (pill.isFocused) TEXT else TEXT_2)
                }
            }
            return row
        }

        fun timingPill(label: String, isReset: Boolean = false, onClick: () -> Unit) = text(label, SMALL, bold = true,
            color = if (isReset && subDelay == 0L) TEXT_3 else TEXT_2).apply {
            if (isReset) timingResetPills.add(this)
            gravity = Gravity.CENTER
            maxLines = 1
            background = glass(8)
            rowFocus(8, rest = { glass(8) }) { has ->
                setTextColor(when {
                    has -> TEXT
                    isReset && subDelay != 0L -> TUNGSTEN
                    isReset -> TEXT_3
                    else -> TEXT_2
                })
            }
            setOnClickListener { onClick() }
        }

        class TrackRowHolder(
            val track: TrackChoice,
            val row: LinearLayout,
            val check: View,
            val name: TextView,
            val tagText: TextView,
            val badge: TextView,
            var isSelected: Boolean,
        )

        fun createTrackRow(
            track: TrackChoice,
            isSelected: Boolean,
            isPreferred: Boolean,
            isRecent: Boolean,
            onUpToTabs: (() -> Unit)? = null,
            onClick: () -> Unit
        ): Pair<LinearLayout, TrackRowHolder> {
            val check = View(this).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(TUNGSTEN) }
                visibility = if (isSelected) View.VISIBLE else View.INVISIBLE
            }
            val name = text(track.name, BODY, color = if (isSelected) TEXT else TEXT_2).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            }
            val tagText = text(track.tag, SMALL, color = TEXT_3).apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                visibility = if (track.tag.isNotEmpty()) View.VISIBLE else View.GONE
            }
            val badgeText = when {
                isSelected && !track.isOff -> getString(R.string.track_active)
                isPreferred -> getString(R.string.track_preferred)
                isRecent -> getString(R.string.track_recent)
                else -> ""
            }
            val badge = text(badgeText, 10f, bold = true, color = if (isSelected) TUNGSTEN else TEXT_2).apply {
                setPadding(dp(5), dp(1), dp(5), dp(1))
                background = if (isSelected) null else rounded(0x22FFFFFF, 4)
                visibility = if (badgeText.isNotEmpty()) View.VISIBLE else View.GONE
            }

            lateinit var holder: TrackRowHolder
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                isFocusable = true
                setPadding(dp(10), 0, dp(10), 0)

                addView(check, LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(9) })
                addView(name, LinearLayout.LayoutParams(0, -2, 1f))
                addView(badge, wrap().apply { marginStart = dp(6) })
                addView(tagText, wrap().apply { marginStart = dp(6) })

                setOnFocusChangeListener { v, hasFocus ->
                    v.background = if (hasFocus) GradientDrawable().apply {
                        setColor(ROW_FOCUSED)
                        cornerRadius = dp(8).toFloat()
                        setStroke(dp(1), TUNGSTEN_RIM)
                    } else null
                    name.setTextColor(if (hasFocus || holder.isSelected) TEXT else TEXT_2)
                }

                setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        if (keyCode == KeyEvent.KEYCODE_DPAD_UP && onUpToTabs != null) {
                            onUpToTabs()
                            return@setOnKeyListener true
                        }
                        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                            return@setOnKeyListener true
                        }
                    }
                    false
                }

                setOnClickListener { onClick() }
            }

            holder = TrackRowHolder(track, row, check, name, tagText, badge, isSelected)
            return row to holder
        }

        // Subtitles tab setup
        val subHolders = mutableListOf<TrackRowHolder>()

        // What was picked in this window. The player says so only once the video has loaded again with an add-on's file.
        var pickedSubId: String? = null
        var pinnedIds: List<String>? = null // the order at opening, so a pick doesn't move the rows about
        var shownSubs: List<List<String>>? = null

        fun updateSubSelection(selectedId: String?) = subHolders.forEach { holder ->
            val track = holder.track
            val isSel = track.id == selectedId
            holder.isSelected = isSel
            holder.check.visibility = if (isSel) View.VISIBLE else View.INVISIBLE
            holder.name.setTextColor(if (isSel || holder.row.isFocused) TEXT else TEXT_2)

            val isPref = !track.isOff && Languages.match(track.langCode, Settings.subtitleLanguage(this)) > 0
            val isRec = !track.isOff && Settings.recentSubtitles(this).any { Languages.match(track.langCode, it) > 0 }
            val badgeLabel = when {
                isSel && !track.isOff -> getString(R.string.track_active)
                isPref -> getString(R.string.track_preferred)
                isRec -> getString(R.string.track_recent)
                else -> ""
            }
            holder.badge.text = badgeLabel
            holder.badge.setTextColor(if (isSel) TUNGSTEN else TEXT_2)
            holder.badge.background = if (isSel) null else rounded(0x22FFFFFF, 4)
            holder.badge.visibility = if (badgeLabel.isNotEmpty()) View.VISIBLE else View.GONE
        }

        fun textTracks() = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT && it.isTrackSupported(0) }

        fun selectSubtitleTrack(track: TrackChoice) {
            val texts = textTracks()
            val sub = addonSubs.firstOrNull { "addon:${it.url}" == track.id }
            val own = track.id.removePrefix("file:").toIntOrNull()?.let(texts.filterNot(::isAddonSub)::getOrNull)
            if (!track.isOff && sub == null && own == null) return // the file's own, while the video loads again
            val format = own?.getTrackFormat(0)
            remember(if (track.isOff) "" else sub?.lang ?: format?.language, addonFile = sub != null,
                pick = when { track.isOff -> ""; sub != null -> "addon:" + sub.url; else -> "file:" + format?.id.orEmpty() })
            if (!track.isOff) track.langCode?.let { Settings.addRecentSubtitle(this, it) }
            pickedSubId = track.id
            updateSubSelection(track.id)
            selectAddonSub = false
            val loaded = texts.firstOrNull(::isAddonSub)
            val p = player.trackSelectionParameters.buildUpon()
            when {
                track.isOff -> player.trackSelectionParameters = p.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                own != null -> player.trackSelectionParameters = p.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(own.mediaTrackGroup, 0)).build()
                sub!!.url == chosenSub?.url && loaded != null -> player.trackSelectionParameters = p.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(loaded.mediaTrackGroup, 0)).build()
                else -> { chosenSub = sub; subDelay = 0L; textRenderer?.offsetUs = 0L; selectAddonSub = true; load(position(), play = player.playWhenReady) }
            }
        }

        fun populateSubtitles() {
            val texts = textTracks()
            if (subHolders.isNotEmpty() && texts.isEmpty() && !started) return // loading again: the file's own come back
            val subs = texts.filterNot(::isAddonSub)
            val chosenSubIndex = selectedSubtitleTrackIndex(
                disabled = C.TRACK_TYPE_TEXT in player.trackSelectionParameters.disabledTrackTypes,
                addonSelected = texts.firstOrNull(::isAddonSub)?.isSelected == true,
                embeddedCount = subs.size,
                embeddedSelectedIndex = subs.indexOfFirst { it.isSelected },
                addonSubUrls = addonSubs.map { it.url },
                chosenSubUrl = chosenSub?.url,
            )

            val found = mutableListOf(TrackChoice("off", getString(R.string.state_off), isOff = true))
            subs.forEachIndexed { i, group ->
                val format = group.getTrackFormat(0)
                found += TrackChoice("file:$i", trackName(format, false), getString(R.string.track_in_file), Languages.code(format.language))
            }
            addonSubs.forEach { found += TrackChoice("addon:${it.url}", it.language, it.addon, Languages.code(it.lang)) }
            val chosenId = pickedSubId?.takeIf { id -> found.any { it.id == id } } ?: found.getOrNull(chosenSubIndex)?.id
            val subChoices = found.map { it.copy(isSelected = it.id == chosenId) }

            val (pinnedSubs, moreSubs) = pinnedIds?.let { ids ->
                subChoices.filter { it.id in ids }.sortedBy { ids.indexOf(it.id) } to subChoices.filter { it.id !in ids }
            } ?: partitionPinnedTracks(subChoices, Settings.subtitleLanguage(this), Settings.recentSubtitles(this))
            pinnedIds = pinnedSubs.map { it.id }

            // The same titles again: only the dot may move, the rows and the remote stay.
            val showing = listOf(pinnedSubs, moreSubs).map { list -> list.map { it.id + it.name } }
            if (showing == shownSubs) return updateSubSelection(chosenId)
            shownSubs = showing
            val focusedTrackId = subHolders.firstOrNull { it.row.isFocused }?.track?.id
            val scrolled = contentScroll.scrollY
            subtitlesPanel.removeAllViews()
            subHolders.clear()

            fun addRow(track: TrackChoice, first: Boolean) {
                val (row, holder) = createTrackRow(
                    track = track,
                    isSelected = track.isSelected,
                    isPreferred = !track.isOff && Languages.match(track.langCode, Settings.subtitleLanguage(this)) > 0,
                    isRecent = !track.isOff && Settings.recentSubtitles(this).any { Languages.match(track.langCode, it) > 0 },
                    onUpToTabs = if (first) { { tabPills[0].requestFocus() } } else null,
                    onClick = { selectSubtitleTrack(track) }
                )
                subHolders.add(holder)
                subtitlesPanel.addView(row, LinearLayout.LayoutParams(-1, dp(36)))
            }

            subtitlesPanel.addView(caps(R.string.tracks_pinned, TEXT_3), wrap().apply {
                topMargin = dp(6); bottomMargin = dp(4)
            })
            pinnedSubs.forEachIndexed { i, track -> addRow(track, first = i == 0) } // Off is always there
            if (moreSubs.isNotEmpty()) {
                subtitlesPanel.addView(divider().apply {
                    layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(0, dp(10), 0, dp(8)) }
                })
                subtitlesPanel.addView(caps(getString(R.string.all_languages, moreSubs.size), TEXT_3), wrap().apply {
                    bottomMargin = dp(4)
                })
                moreSubs.forEach { addRow(it, first = false) }
            }

            if (focusedTrackId != null) {
                (subHolders.firstOrNull { it.track.id == focusedTrackId } ?: subHolders.first()).row.requestFocus()
                contentScroll.post { contentScroll.scrollTo(0, scrolled) }
            }
        }

        populateSubtitles()
        refreshOptionsSubtitles = { if (options.visibility == View.VISIBLE) populateSubtitles() }

        // Audio tab setup
        val audio = audioGroups.filter { it.isTrackSupported(0) }
        var chosenAudioIndex = audio.indexOfFirst { it.isSelected }

        val audioChoices = audio.mapIndexed { i, group ->
            val format = group.getTrackFormat(0)
            TrackChoice(
                id = "audio:$i",
                name = trackName(format, true),
                langCode = Languages.code(format.language),
                isSelected = i == chosenAudioIndex
            )
        }
        val (pinnedAudio, moreAudio) = partitionPinnedTracks(audioChoices, Settings.audioLanguage(this), Settings.recentAudio(this))
        val initialChosenAudio = audioChoices.getOrNull(chosenAudioIndex)
        var currentSelectedAudioId = initialChosenAudio?.id.orEmpty()

        val audioHolders = mutableListOf<TrackRowHolder>()

        fun updateAudioSelection(selectedId: String) {
            audioHolders.forEach { holder ->
                val track = holder.track
                val isSel = track.id == selectedId
                holder.isSelected = isSel
                holder.check.visibility = if (isSel) View.VISIBLE else View.INVISIBLE
                holder.name.setTextColor(if (isSel || holder.row.isFocused) TEXT else TEXT_2)

                val isPref = Languages.match(track.langCode, Settings.audioLanguage(this@PlayerActivity)) > 0
                val isRec = Settings.recentAudio(this@PlayerActivity).any { Languages.match(track.langCode, it) > 0 }

                val badgeLabel = when {
                    isSel -> getString(R.string.track_active)
                    isPref -> getString(R.string.track_preferred)
                    isRec -> getString(R.string.track_recent)
                    else -> ""
                }
                holder.badge.text = badgeLabel
                holder.badge.setTextColor(if (isSel) TUNGSTEN else TEXT_2)
                holder.badge.background = if (isSel) null else rounded(0x22FFFFFF, 4)
                holder.badge.visibility = if (badgeLabel.isNotEmpty()) View.VISIBLE else View.GONE
            }
        }

        fun selectAudioTrack(track: TrackChoice) {
            val i = audioChoices.indexOfFirst { it.id == track.id }
            if (i >= 0) {
                audioPicked = true
                audioChosenByViewer = true
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setOverrideForType(TrackSelectionOverride(audio[i].mediaTrackGroup, (0 until audio[i].length).toList())).build()
                track.langCode?.let {
                    wantAudio = it
                    Settings.pickedInPlayer(this@PlayerActivity, metaId, audio = it)
                    Settings.addRecentAudio(this@PlayerActivity, it)
                }
                chosenAudioIndex = i
                currentSelectedAudioId = track.id
                updateAudioSelection(track.id)
            }
        }

        audioPanel.addView(caps(R.string.tracks_pinned, TEXT_3), wrap().apply {
            topMargin = dp(6); bottomMargin = dp(4)
        })

        pinnedAudio.forEachIndexed { idx, track ->
            val (row, holder) = createTrackRow(
                track = track,
                isSelected = track.id == currentSelectedAudioId,
                isPreferred = Languages.match(track.langCode, Settings.audioLanguage(this)) > 0,
                isRecent = Settings.recentAudio(this).any { Languages.match(track.langCode, it) > 0 },
                onUpToTabs = if (idx == 0) { { tabPills[1].requestFocus() } } else null,
                onClick = { selectAudioTrack(track) }
            )
            audioHolders.add(holder)
            audioPanel.addView(row, LinearLayout.LayoutParams(-1, dp(36)))
        }

        if (moreAudio.isNotEmpty()) {
            audioPanel.addView(divider().apply {
                layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(0, dp(10), 0, dp(8)) }
            })
            audioPanel.addView(caps(getString(R.string.all_audio_tracks, moreAudio.size), TEXT_3), wrap().apply {
                bottomMargin = dp(4)
            })
            moreAudio.forEach { track ->
                val (row, holder) = createTrackRow(
                    track = track,
                    isSelected = track.id == currentSelectedAudioId,
                    isPreferred = Languages.match(track.langCode, Settings.audioLanguage(this)) > 0,
                    isRecent = Settings.recentAudio(this).any { Languages.match(track.langCode, it) > 0 },
                    onClick = { selectAudioTrack(track) }
                )
                audioHolders.add(holder)
                audioPanel.addView(row, LinearLayout.LayoutParams(-1, dp(36)))
            }
        }

        run {
            audioPanel.addView(divider().apply {
                layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(0, dp(12), 0, dp(8)) }
            })
            var clearOn = dialogueProcessor.enabled
            val clearStatus = text(if (clearOn) R.string.state_on else R.string.state_off, 10f, bold = true, color = if (clearOn) TUNGSTEN else TEXT_3).apply {
                setPadding(dp(7), dp(2), dp(7), dp(2))
                background = rounded(if (clearOn) 0x3DF3D9B1.toInt() else 0x1AFFFFFF.toInt(), 4)
            }
            val clearRow = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                isFocusable = true
                setPadding(dp(10), 0, dp(10), 0)
                val label = text(R.string.clear_dialogue, BODY, color = TEXT_2).apply { maxLines = 1 }
                val sub = text(R.string.clear_dialogue_hint, SMALL, color = TEXT_3).apply { maxLines = 1 }
                val left = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(label)
                    addView(sub)
                }
                addView(left, LinearLayout.LayoutParams(0, -2, 1f))
                addView(clearStatus, wrap())
                rowFocus(8)
                setOnClickListener {
                    clearOn = !dialogueProcessor.enabled
                    dialogueProcessor.enabled = clearOn
                    Settings.setClearDialogue(this@PlayerActivity, clearOn)
                    clearStatus.text = getString(if (clearOn) R.string.state_on else R.string.state_off)
                    clearStatus.setTextColor(if (clearOn) TUNGSTEN else TEXT_3)
                    clearStatus.background = rounded(if (clearOn) 0x3DF3D9B1.toInt() else 0x1AFFFFFF.toInt(), 4)
                }
            }
            audioPanel.addView(clearRow, LinearLayout.LayoutParams(-1, dp(42)))
        }

        // Sync & Style tab setup
        fun timingHeading(delay: Long) = getString(R.string.subtitle_timing_heading, timing(delay))
        val timingHeader = caps(timingHeading(subDelay), TUNGSTEN)
        syncTimingHeader = timingHeader
        syncPanel.addView(timingHeader, wrap().apply { topMargin = dp(4); bottomMargin = dp(8) })

        syncPanel.addView(caps(R.string.timing_earlier_heading, TEXT_3), wrap().apply { bottomMargin = dp(4) })
        val earlierRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pills = listOf(
                timingPill("− 0.5s") { adjustTiming(-500L) },
                timingPill("− 0.25s") { adjustTiming(-250L) },
                timingPill("− 0.1s") { adjustTiming(-100L) }
            )
            pills.forEachIndexed { idx, pill ->
                pill.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                        tabPills[2].requestFocus()
                        return@setOnKeyListener true
                    }
                    false
                }
                addView(pill, LinearLayout.LayoutParams(0, dp(32), 1f).apply {
                    if (idx < pills.lastIndex) marginEnd = dp(6)
                })
            }
        }
        syncPanel.addView(earlierRow, LinearLayout.LayoutParams(-1, dp(32)).apply { bottomMargin = dp(8) })

        syncPanel.addView(caps(R.string.timing_later_heading, TEXT_3), wrap().apply { bottomMargin = dp(4) })
        val laterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val pills = listOf(
                timingPill("+ 0.1s") { adjustTiming(+100L) },
                timingPill("+ 0.25s") { adjustTiming(+250L) },
                timingPill("+ 0.5s") { adjustTiming(+500L) }
            )
            pills.forEachIndexed { idx, pill ->
                addView(pill, LinearLayout.LayoutParams(0, dp(32), 1f).apply {
                    if (idx < pills.lastIndex) marginEnd = dp(6)
                })
            }
        }
        syncPanel.addView(laterRow, LinearLayout.LayoutParams(-1, dp(32)).apply { bottomMargin = dp(8) })

        val resetPill = timingPill(getString(R.string.timing_reset), isReset = true) { resetTiming() }
        syncPanel.addView(resetPill, LinearLayout.LayoutParams(-1, dp(32)).apply { bottomMargin = dp(14) })

        syncPanel.addView(divider().apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(0, dp(4), 0, dp(10)) }
        })
        syncPanel.addView(caps(R.string.subtitle_appearance, TUNGSTEN), wrap().apply { bottomMargin = dp(8) })

        /** Less, the value now (OK: back to the default), more. */
        fun stepper(words: Int, range: IntRange, step: Int, default: Int, get: () -> Int, set: (Int) -> Unit) {
            syncPanel.addView(caps(words, TEXT_3), wrap().apply { bottomMargin = dp(4) })
            lateinit var now: TextView
            fun change(value: Int) {
                set(value.coerceIn(range))
                now.text = "${get()}%"
                placeSubtitles()
            }
            now = timingPill("${get()}%") { change(default) }
            syncPanel.addView(LinearLayout(this).apply {
                addView(timingPill("− $step%") { change(get() - step) }, LinearLayout.LayoutParams(0, dp(30), 1f).apply { marginEnd = dp(6) })
                addView(now, LinearLayout.LayoutParams(0, dp(30), 1.2f).apply { marginEnd = dp(6) })
                addView(timingPill("+ $step%") { change(get() + step) }, LinearLayout.LayoutParams(0, dp(30), 1f))
            }, LinearLayout.LayoutParams(-1, dp(30)).apply { bottomMargin = dp(10) })
        }
        stepper(R.string.subtitle_size, SubtitleLayout.SIZES, SubtitleLayout.SIZE_STEP, SubtitleLayout.SIZE,
            { Settings.subtitleSize(this) }) { Settings.setSubtitleSize(this, it) }
        stepper(R.string.subtitle_position, SubtitleLayout.OFFSETS, 1, SubtitleLayout.OFFSET,
            { Settings.subtitleOffset(this) }) { Settings.setSubtitleOffset(this, it) }

        syncPanel.addView(caps(R.string.color, TEXT_3), wrap().apply { bottomMargin = dp(4) })
        syncPanel.addView(createColorRow("sync"), LinearLayout.LayoutParams(-1, dp(30)).apply { bottomMargin = dp(10) })

        syncPanel.addView(caps(R.string.background_box, TEXT_3), wrap().apply { bottomMargin = dp(4) })
        val bgOptions = listOf(true to getString(R.string.state_on), false to getString(R.string.state_off))
        val bgRow = pillRow(bgOptions, currentBg, gap = 6) { bgValue ->
            currentBg = bgValue
            Settings.setSubtitleBackground(this@PlayerActivity, bgValue)
            applySubtitleStyle()
        }
        syncPanel.addView(bgRow, LinearLayout.LayoutParams(-1, dp(30)).apply { bottomMargin = dp(14) })

        syncPanel.addView(divider().apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(0, dp(4), 0, dp(10)) }
        })
        syncPanel.addView(caps(R.string.picture_fit, TUNGSTEN), wrap().apply { bottomMargin = dp(6) })
        val fits = listOf("fit" to getString(R.string.picture_fit_fit), "zoom" to getString(R.string.picture_fit_zoom),
            "stretch" to getString(R.string.picture_fit_stretch))
        syncPanel.addView(pillRow(fits, Settings.pictureFit(this)) { fit ->
            Settings.setPictureFit(this@PlayerActivity, fit)
            applyPictureFit()
        }, LinearLayout.LayoutParams(-1, dp(30)).apply { bottomMargin = dp(14) })

        syncPanel.addView(divider().apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(0, dp(4), 0, dp(10)) }
        })

        val sleepValue = text(sleep(), SMALL, color = TEXT_3)
        val sleepRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(10), 0)
            addView(text(R.string.sleep_timer, BODY, color = TEXT_2), wrap())
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(sleepValue, wrap())
            rowFocus(8)
            setOnClickListener {
                cycleSleep()
                sleepValue.text = sleep()
            }
        }
        syncPanel.addView(sleepRow, LinearLayout.LayoutParams(-1, dp(36)))

        val changeStreamRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val head = text(R.string.player_change_stream_arrow, BODY, bold = true).apply { setPadding(dp(10), dp(5), dp(10), dp(3)) }
            addView(head, wrap())
            val label = sources[at].stream.label.split(DOT.trim()).map { it.trim() }.filter { it.isNotEmpty() }
            addView(text((label.drop(1) + label.take(1)).joinToString(DOT), SMALL, color = TEXT_3).apply {
                setPadding(dp(10), 0, dp(10), 0)
            }, wrap())
            setPadding(0, 0, 0, dp(4))
            rowFocus(8)
            setOnClickListener { changeStream() }
        }
        syncPanel.addView(changeStreamRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        audioPanel.visibility = View.GONE
        syncPanel.visibility = View.GONE
        panelsContainer.addView(subtitlesPanel, FrameLayout.LayoutParams(-1, -2))
        panelsContainer.addView(audioPanel, FrameLayout.LayoutParams(-1, -2))
        panelsContainer.addView(syncPanel, FrameLayout.LayoutParams(-1, -2))

        optionsBar = SeekBar(this).apply { isFocusable = false }
        optionsElapsed = text("", SMALL, color = TEXT_2).onArt()
        optionsLeft = text("", SMALL, color = TEXT_2).onArt()
        options.addView(optionsBar, FrameLayout.LayoutParams(dp(280), dp(12), Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(PAD); bottomMargin = dp(48)
        })
        options.addView(optionsElapsed, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(PAD + 246); bottomMargin = dp(27)
        })
        options.addView(optionsLeft, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(PAD); bottomMargin = dp(27)
        })
        options.visibility = View.VISIBLE
        updateProgress()
        tabPills[0].requestFocus()
    }

    private fun findFirstFocusable(view: View): View? {
        if (view.visibility != View.VISIBLE) return null
        if (view.isFocusable) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findFirstFocusable(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun closeOptions() {
        refreshOptionsSubtitles = null
        options.visibility = View.GONE
        showControls(audioButton)
    }

    /** What's playing, in a few words: "English  ·  Spanish subtitles", or "English  ·  Subtitles off". */
    private fun trackStatus(tracks: Tracks): String {
        fun name(language: String?) = Languages.code(language)?.let(Languages::name)
        val audio = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }?.getTrackFormat(0)?.language
        val text = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
        val subtitles = when {
            text == null || C.TRACK_TYPE_TEXT in player.trackSelectionParameters.disabledTrackTypes -> getString(R.string.subtitles_off)
            else -> name(if (isAddonSub(text)) chosenSub?.lang else text.getTrackFormat(0).language)
                ?.let { getString(R.string.subtitles_in, it) } ?: getString(R.string.subtitles_on)
        }
        return listOfNotNull(name(audio), subtitles).joinToString(DOT)
    }

    /** "English · Dolby Digital 5.1": the language, then the release's own name for the track or, for audio, its format. */
    /** Sets subtitle delay in milliseconds live on the renderer without reloading playback. */
    private fun setSubtitleDelay(newDelay: Long) {
        val oldDelay = subDelay
        subDelay = newDelay
        textRenderer?.offsetUs = subDelay * 1000L
        // A seek to the same second drops cues already queued for the old timing. Only where the file can seek: ExoPlayer
        // takes any seek in a file it can't seek as a seek to 0:00, so Right (subtitle later) restarted the film, which
        // the 1.2 fix (canSeek) had stopped for scrubbing.
        if (subDelay > oldDelay && player.isCurrentMediaItemSeekable) {
            player.seekTo(player.currentPosition)
        }
    }

    private fun isAddonSub(g: Tracks.Group) = g.type == C.TRACK_TYPE_TEXT && g.getTrackFormat(0).id?.contains(ADDON_SUB) == true

    private fun trackName(f: Format, audio: Boolean): String {
        val language = f.language?.takeIf { it != "und" }?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault()) }?.ifBlank { null }
        val format = if (!audio) null else listOfNotNull(when (f.sampleMimeType) {
            MimeTypes.AUDIO_AC3 -> "Dolby Digital"
            MimeTypes.AUDIO_E_AC3 -> "Dolby Digital Plus"
            MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Atmos"
            MimeTypes.AUDIO_TRUEHD -> "Dolby TrueHD"
            MimeTypes.AUDIO_DTS -> "DTS"
            MimeTypes.AUDIO_DTS_HD -> "DTS-HD"
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_OPUS -> "Opus"
            MimeTypes.AUDIO_FLAC -> "FLAC"
            else -> null
        }, when (f.channelCount) {
            1 -> getString(R.string.audio_mono); 2 -> getString(R.string.audio_stereo); 6 -> "5.1"; 8 -> "7.1"
            Format.NO_VALUE -> null; else -> getString(R.string.audio_channels, f.channelCount)
        })
            .joinToString(" ").ifEmpty { null }
        val label = f.label?.takeIf { it.isNotBlank() && !it.equals(language, ignoreCase = true) }
        return listOfNotNull(language, label ?: format).joinToString("  ·  ").ifEmpty { getString(R.string.track_number, f.id.orEmpty()).trim() }
    }

    private fun timing(delay: Long) = formatTiming(delay, getString(R.string.timing_on_time),
        getString(R.string.timing_earlier), getString(R.string.timing_later))

    /** A tungsten line [width] px wide at the foot of [base]: what is on, where a filled box would look like the remote. */
    private fun underlined(base: Drawable?, width: Int) = LayerDrawable(listOfNotNull(base, rounded(TUNGSTEN, 1)).toTypedArray()).apply {
        val line = numberOfLayers - 1
        setLayerSize(line, width, dp(2))
        setLayerGravity(line, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        setLayerInsetBottom(line, dp(3))
    }

    private fun pillRest(on: Boolean): Drawable = if (on) underlined(glass(8), dp(18)) else glass(8)

    /** One choice as a row of pills (subtitle size, background box, picture fit); the picked one is in tungsten. */
    private fun <T> pillRow(options: List<Pair<T, String>>, current: T, gap: Int = 5, pick: (T) -> Unit): LinearLayout {
        var chosen = current
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val pills = options.mapIndexed { i, (value, label) ->
            text(label, SMALL, bold = true).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                rowFocus(8, rest = { pillRest(chosen == value) }) { has ->
                    setTextColor(if (chosen == value) TUNGSTEN else if (has) TEXT else TEXT_2)
                }
                row.addView(this, LinearLayout.LayoutParams(0, dp(30), 1f).apply { if (i < options.lastIndex) marginEnd = dp(gap) })
            }
        }
        fun paint() = pills.forEachIndexed { i, pill ->
            val on = options[i].first == chosen
            if (!pill.isFocused) pill.background = pillRest(on)
            pill.setTextColor(if (on) TUNGSTEN else if (pill.isFocused) TEXT else TEXT_2)
        }
        pills.forEachIndexed { i, pill -> pill.setOnClickListener { chosen = options[i].first; pick(chosen); paint() } }
        paint()
        return row
    }

    /**
     * Fit, Zoom or Stretch. Media3 keeps the subtitles inside the video's frame, so their size and place would change with
     * the film's shape. Here they are on the screen itself.
     */
    private fun applyPictureFit() {
        view.resizeMode = resizeModeFor(Settings.pictureFit(this))
        val subs = view.subtitleView ?: return
        val frame = view.findViewById<ViewGroup>(androidx.media3.ui.R.id.exo_content_frame) ?: return
        if (subs.parent === view) return
        (subs.parent as? ViewGroup)?.removeView(subs)
        view.addView(subs, view.indexOfChild(frame) + 1, FrameLayout.LayoutParams(-1, -1))
    }

    /** Where the film is on the screen, in parts of it. Under Zoom it reaches past the edges: the whole screen, then. */
    private fun filmFrame(): SubtitleLayout.Box {
        val film = view.findViewById<View>(androidx.media3.ui.R.id.exo_content_frame)
        if (film == null || film.width == 0 || view.width == 0 || film.width > view.width || film.height > view.height) return SubtitleLayout.SCREEN
        return SubtitleLayout.Box(film.left / view.width.toFloat(), film.top / view.height.toFloat(),
            film.width / view.width.toFloat(), film.height / view.height.toFloat())
    }

    private fun sleep() = sleepLabel(stopAfter, sleepAt, System.currentTimeMillis(), getString(R.string.sleep_after_episode),
        getString(R.string.sleep_in_minutes), getString(R.string.state_off))

    override fun onPause() {
        paused = true
        if (!goesOn) Quiet.end()
        if (::titleCard.isInitialized) {
            main.removeCallbacks(tickTask)
            main.removeCallbacks(progressTask)
            main.removeCallbacks(skipTask)
            main.removeCallbacks(loadingTask)
            main.removeCallbacks(startTimeout)
            main.removeCallbacks(seekTask)
            count(false)
            if (tvOff.asleep) wentOff = true
            checkpoint.captureResumeOnPause(player.playWhenReady && !tvOff.asleep, isFinishing)
            player.pause()
            val durationMs = player.duration.takeIf { it > 0 } ?: item?.optJSONObject("state")?.optLong("duration") ?: 0L
            val canCommit = !isTrailer && watched && !player.isCurrentMediaItemLive && !isLiveType(type) &&
                !(episodic && !plausibleEpisode(durationMs))
            checkpoint.commitOnPause(canCommit, ::commitPauseCheckpoint)
            if (handsOver) player.stop() // some TVs have one decoder for a 4K video, and the next episode needs it now
        } else {
            checkpoint.captureResumeOnPause(playWhenReady = false, finishing = isFinishing)
        }
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        stopped = true
        if (!handsOver) NextReady.stop()
        // The TV went off, or another app took its place: the viewer starts the video again. One of Couchlight's own
        // screens (the source list) hands it back playing, and so does a video that hadn't shown a picture yet.
        if (tvOff.asleep || (started && !Launcher.inFront)) { wentOff = true; checkpoint.stayPaused() }
        tvOff.stop()
        if (!::titleCard.isInitialized) return
        main.removeCallbacks(tickTask)
        main.removeCallbacks(progressTask)
        main.removeCallbacks(skipTask)
        main.removeCallbacks(loadingTask)
        // A paused source in the background shows no picture: timing it out would skip a good source.
        main.removeCallbacks(startTimeout)
        main.removeCallbacks(seekTask)
        player.pause()
    }

    private fun closeInFlightOpened(markDestroyed: Boolean = false) {
        val leftover = synchronized(openLock) {
            if (markDestroyed) destroyed = true
            inFlightOpened.toList().also { inFlightOpened.clear() }
        }
        leftover.forEach { it.close() }
    }

    override fun onDestroy() {
        resolvingStreams?.cancel()
        resolvingStreams = null
        closeInFlightOpened(markDestroyed = true)
        main.removeCallbacks(startTimeout)
        opened?.close()
        opened = null
        main.removeCallbacks(loadingTask)
        if (::titleCard.isInitialized) player.release()
        super.onDestroy()
    }

    private companion object {
        const val SOURCES_REQUEST = 42
        const val TICK = 10_000L
        const val TOO_SOON = 600L // ms
        // How far above the lower edge an offer is, in dp: in the corner, and above the seek bar and its chapter.
        const val SKIP_LOW = PAD + 40
        const val NEXT_LOW = 68
        const val OFFER_RAISED = 178
        const val NEXT_STILL_W = 104
        const val BACK_FOR = 5 * 60_000L // ms the chapters keep the place the viewer jumped from
        const val LOGO_H = 34 // a little lower than the buttons beside it
        const val CELL_W = 62 // a round button with the room around it
        const val LOGO_MOST = 2 * CELL_W // the widest: as wide as the two thumbs beside it. A wider one gets lower
        const val NAME_MOST = 132 // of a name in words, over two lines
        const val NEXT_BUTTON_H = 28
        val ARROWS = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
        const val RESUME_SLACK = 10_000L // how far apart the saved and fresh resume points may be before it jumps
        const val SKIP = 10_000L // ms a Left/Right press on the bar moves
        const val SEEK_SETTLE = 600L // ms after the last skip before seeking
        const val SKIP_SHOWN = 5_000L // ms the Skip intro pill stays for a guessed intro, whose end isn't known
        const val CELL_SIDE = 11 // dp, from the edge of its cell to a round button
        const val SUBTITLES_TOP = 84 // dp, just under the clock and the end time
        const val NOTE_SHOWN = 3_000L // ms the "Intro skipped" note stays
        const val HIDE = 5_000L // ms the controls stay up while playing
        const val START_WAIT = 12_000L // ms for a source to show a picture before the next is tried (4K DV from debrid took 6 s)
        const val ADDON_SUB = "addon-subtitle" // the id an addon subtitle file is attached under
        const val SUB_WAIT = 2_000L // ms the start waits for the addon's subtitles
        const val RETRIES = 2
        const val RETRY_WAIT = 1_500L
    }
}

/** Tungsten playback progress over a dark track, with a warm-white knob on focus. */
private class SeekBar(context: Context) : View(context) {
    private var position = 0L
    private var buffered = 0L
    private var duration = 0L
    private var markers = emptyList<Marker>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = context.resources.displayMetrics.density

    var isIndeterminate = false
        set(value) {
            if (field == value) return
            field = value
            if (value) startPulse() else stopPulse()
            invalidate()
        }
    private var pulseFraction = 0.5f
    private var pulseAnimator: android.animation.ValueAnimator? = null

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }

    private fun startPulse() {
        if (pulseAnimator?.isRunning == true) return
        pulseAnimator = android.animation.ValueAnimator.ofFloat(0.15f, 0.85f).apply {
            duration = 1100
            repeatMode = android.animation.ValueAnimator.REVERSE
            repeatCount = android.animation.ValueAnimator.INFINITE
            addUpdateListener {
                pulseFraction = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        pulseFraction = 0.5f
    }

    override fun onDetachedFromWindow() {
        stopPulse()
        super.onDetachedFromWindow()
    }

    private var aim = -1L // where the knob is instead, while a chapter is being chosen

    fun set(position: Long, buffered: Long, duration: Long, aim: Long = -1L) {
        this.position = position
        this.aim = aim
        this.buffered = buffered
        this.duration = duration
        invalidate()
    }

    fun setMarkers(markers: List<Marker>) {
        this.markers = markers
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val knob = (if (isFocused) 9 else 6) * d
        val line = (if (isFocused) 4 else 3) * d
        val y = height / 2f
        fun x(t: Long) = knob + (width - 2 * knob) * (if (duration > 0) t.coerceIn(0, duration) / duration.toFloat() else 0f)
        fun stretch(to: Float, color: Int) {
            paint.color = color
            canvas.drawRoundRect(knob, y - line / 2, to, y + line / 2, line / 2, line / 2, paint)
        }
        if (isIndeterminate) {
            stretch(width - knob, 0x33F3EEE6)
            val trackW = width - 2 * knob
            val centerX = knob + trackW * pulseFraction
            val halfSpan = trackW * 0.22f
            paint.color = Screen.TUNGSTEN
            paint.setShadowLayer(6 * d, 0f, 0f, Screen.TUNGSTEN_GLOW)
            canvas.drawRoundRect((centerX - halfSpan).coerceAtLeast(knob), y - line / 2,
                (centerX + halfSpan).coerceAtMost(width - knob), y + line / 2, line / 2, line / 2, paint)
            paint.clearShadowLayer()
            return
        }
        // A light track: the dark one vanished over a dark picture.
        stretch(width - knob, 0x40F3EEE6)

        // Tint spans for Intro / Recap if present
        if (duration > 0) {
            paint.color = 0x33F3D9B1.toInt()
            for (m in markers) {
                if (m.endMs != null && m.endMs > m.timeMs) {
                    val x1 = x(m.timeMs)
                    val x2 = x(m.endMs)
                    if (x2 > x1) canvas.drawRect(x1, y - line / 2, x2, y + line / 2, paint)
                }
            }
        }

        stretch(x(buffered), 0x73F3EEE6)
        paint.setShadowLayer(4 * d, 0f, 0f, Screen.TUNGSTEN_GLOW)
        stretch(x(position), Screen.TUNGSTEN)
        paint.clearShadowLayer()

        // Marker ticks along the bar
        if (duration > 0 && markers.size > 1) {
            val gapHalf = 1.5f * d
            val tickHalf = 0.8f * d
            val tickExtra = if (isFocused) 2.5f * d else 1f * d
            for (m in markers) {
                if (m.timeMs > 0 && m.timeMs < duration) {
                    val mx = x(m.timeMs)
                    paint.color = 0xFF0E0C0A.toInt()
                    canvas.drawRect(mx - gapHalf, y - line / 2 - 1f, mx + gapHalf, y + line / 2 + 1f, paint)
                    paint.color = if (m.type != MarkerType.CHAPTER) Screen.TUNGSTEN else 0xCCF3EEE6.toInt()
                    canvas.drawRect(mx - tickHalf, y - line / 2 - tickExtra, mx + tickHalf, y + line / 2 + tickExtra, paint)
                }
            }
        }

        if (duration <= 0) return
        if (aim >= 0) {
            paint.color = Screen.TUNGSTEN
            canvas.drawCircle(x(position), y, 5 * d, paint)
        }
        paint.color = Screen.TEXT
        canvas.drawCircle(x(if (aim >= 0) aim else position), y, knob, paint)
    }
}

/** Media3's resize mode for Settings' picture fit: Zoom fills the screen and crops, Stretch fills it and changes the shape. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun resizeModeFor(fit: String) = when (fit) {
    "zoom" -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    "stretch" -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
    else -> androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
}

/**
 * The buffer's size limit for the memory Android gives Alder ([maxHeap], bytes), or null for Media3's own (about 131 MB:
 * 10 to 17 s of a 4K remux). With the large heap (512 MB on most TV boxes) the buffer can use up to 200 MB, and
 * 250 MB stays free for decoders, pictures and screens. As NuvioTV does it.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun bufferBytesFor(maxHeap: Long): Int? {
    val mb = 1024L * 1024
    return (maxHeap - 250 * mb).coerceAtMost(200 * mb).takeIf { it > DefaultLoadControl.DEFAULT_VIDEO_BUFFER_SIZE }?.toInt()
}

/** The [face] of a button that's filled with [color] from its start, as far as its time is over ([part], 0 to 1). It moves while that [runs]. */
private class Filling(private val radius: Float, private val part: () -> Float) : Drawable() {
    var runs = false
        set(value) { field = value; invalidateSelf() }
    var color = 0xFFB88E52.toInt() // until the picture's own is known
        set(value) { field = value; invalidateSelf() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val again = Runnable { invalidateSelf() }
    private var focused = false
    private var face: Drawable? = null

    fun wear(face: Drawable, focused: Boolean) { this.face = face; this.focused = focused; invalidateSelf() }

    override fun draw(canvas: Canvas) {
        face?.let { it.bounds = bounds; it.draw(canvas) }
        val part = part()
        paint.color = if (focused) color else color and 0xFFFFFF or (0x99 shl 24) // darker under white words
        val saved = canvas.save()
        canvas.clipRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.left + bounds.width() * part, bounds.bottom.toFloat())
        canvas.drawRoundRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(), radius, radius, paint)
        canvas.restoreToCount(saved)
        if (runs && part < 1) scheduleSelf(again, android.os.SystemClock.uptimeMillis() + 32)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}
