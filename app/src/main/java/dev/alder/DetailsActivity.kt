package dev.alder

import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private val dayPattern = Regex("\\d{4}-\\d{2}-\\d{2}")

// Made once per thread, not per episode: building them for every episode of every series in Continue held Home's
// main thread for 1.5 s at start (SimpleDateFormat isn't thread-safe, so not one shared copy).
private class EpisodeDates {
    val utcDay = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false; timeZone = TimeZone.getTimeZone("UTC") }
    val utcTime = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    val localDay = SimpleDateFormat("yyyy-MM-dd", Locale.US)
}
private val episodeDates = object : ThreadLocal<EpisodeDates>() { override fun initialValue() = EpisodeDates() }

internal fun isEpisodeAired(released: String?, now: Long = System.currentTimeMillis()): Boolean {
    if (released.isNullOrBlank()) return true
    val day = released.take(10).takeIf { it.matches(dayPattern) } ?: return true
    val f = episodeDates.get()!!
    if (runCatching { f.utcDay.parse(day) }.getOrNull() == null) return true

    if (released.length >= 19 && released.contains('T')) {
        val full = runCatching { f.utcTime.parse(released.take(19)) }.getOrNull()
        if (full != null && full.time <= now) return true
    }

    f.localDay.timeZone = TimeZone.getDefault()
    val localToday = f.localDay.format(Date(now))
    val utcToday = f.utcDay.format(Date(now))
    return day <= localToday || day <= utcToday
}

/** "14 Nov" for an episode that airs later, in the viewer's language; the screen puts it in "Airs …". */
internal fun airDay(released: String?, locale: Locale = Locale.getDefault()): String? {
    val day = released?.take(10)?.takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) } ?: return null
    val source = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false; timeZone = TimeZone.getTimeZone("UTC") }
    val parsed = runCatching { source.parse(day) }.getOrNull() ?: return null
    return SimpleDateFormat("d MMM", locale).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(parsed)
}

internal fun isRecentlyAired(released: String?, now: Long = System.currentTimeMillis()): Boolean {
    if (!isEpisodeAired(released, now)) return false
    val day = released?.take(10)?.takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) } ?: return false
    val source = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false; timeZone = TimeZone.getTimeZone("UTC") }
    val parsed = runCatching { source.parse(day) }.getOrNull() ?: return false
    val age = now - parsed.time
    return age in 0..(8L * 24 * 60 * 60 * 1000L)
}

internal fun episodeDate(value: String?, locale: Locale = Locale.getDefault()): String? {
    val day = value?.take(10)?.takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) } ?: return null
    val source = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false; timeZone = TimeZone.getTimeZone("UTC") }
    val parsed = runCatching { source.parse(day) }.getOrNull() ?: return null
    return SimpleDateFormat("d MMM yyyy", locale).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(parsed)
}

/** The buttons of a title's page. */
internal enum class HeroControlFocus { PLAY, SOURCES, TRAILER, START_OVER, WATCHED, LIST, LIKE, NOT_FOR_ME }

internal fun shouldIncludeResumeAtExtra(resumeAt: Long, startOver: Boolean): Boolean =
    !startOver && resumeAt > 0L

// Three pages above each other: the story and the cast, the title itself over its living scene, and its episodes or titles
// like it. Up and Down turn to them, and Back always leads to the title.
class DetailsActivity : Screen() {
    private val type by lazy { intent.getStringExtra("type") ?: "movie" }
    private val libraryId by lazy { intent.getStringExtra("libraryId") ?: intent.getStringExtra("id")!! }
    private val metaId by lazy { metadataId(intent.getStringExtra("id")!!, intent.getStringExtra("videoId")) }
    private val name by lazy { intent.getStringExtra("name") ?: "" }
    private val poster by lazy { intent.getStringExtra("poster") }
    private val initialArt by lazy { intent.getStringExtra("background") }
    private val logo by lazy { intent.getStringExtra("logo") } // as the page before showed it: it stays, whatever the details bring
    private var shown: String? = null // the title's picture on the page before: this page opens with it
    private var tone: Int? = null // the picture's dark colour

    private lateinit var key: String
    override val backdrop get() = heroArt
    private lateinit var root: FrameLayout
    private lateinit var heroArt: ImageView // the still picture; the menus' glass takes its colours too
    private lateinit var scene: LivingScene
    private lateinit var hero: FrameLayout
    private lateinit var front: TitleFront
    private lateinit var clock: SoftClock
    private lateinit var marks: PageMarks
    private lateinit var story: StoryPage
    private lateinit var guide: SeasonRows
    private var guideTarget: String? = null // the episode that Play opened when the guide was last filled
    private lateinit var similar: TitlesStage
    private lateinit var filmography: PersonYears
    private var page: Stage? = null // what's over the title: the story, the episodes or the titles like it
    private var filmographyOpen = false // a person's titles, over the story
    private var extras: Tmdb.Extras? = null
    private var richCast: List<CastMember> = emptyList()
    private var meta: Meta? = null
    private val episodic get() = hasEpisodes(type, meta?.videos)
    private var item: JSONObject? = null // the title's library item: progress and whether it's in My List
    private var itemChangedHere = false
    private var savingEdit = false
    private var similarRequested = false
    private var imdbTrailers: List<Stream> = emptyList()
    private var trailerRequested = false
    private var certificate: String? = null
    private var certificateRequested = false
    private var letterboxdScore: String? = null
    private var letterboxdRequested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        key = authKey ?: return finish()
        val look = SearchLook(this)
        heroArt = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
        scene = LivingScene(this).apply { onCover = { heroArt.visibility = View.INVISIBLE } }
        front = TitleFront(look, onUp = { turn(-1) }, onDown = { turn(1) })
        hero = FrameLayout(this).apply { clipChildren = false; addView(front, FrameLayout.LayoutParams(-1, -1)) }
        clock = SoftClock(this)
        marks = PageMarks(look)
        root = FrameLayout(this).apply {
            clipChildren = false
            addView(scene, FrameLayout.LayoutParams(-1, -1))
            addView(hero, FrameLayout.LayoutParams(-1, -1))
            for (view in listOf(clock, marks)) view.translationZ = 1f // above the other pages
            addView(clock, clock.place().apply { // in line with what's at the top of the page; see [placeClock]
                clock.addOnLayoutChangeListener { v, _, top, _, bottom, _, oldTop, _, oldBottom ->
                    if (top != oldTop || bottom != oldBottom) v.translationY = clockShift(top, bottom)
                }
            })
            addView(marks, marks.place())
            val (loading, loadingText) = loadingOverlay()
            loadingView = loading
            loadingStatus = loadingText
            addView(loadingView, FrameLayout.LayoutParams(-1, -1))
        }
        setWindowed(root, heroArt, shaded = false)
        shown = intent.getStringExtra("shown")
        // Ready for the story and the episodes, which open over the same picture out of focus.
        scene.onStill = { url -> for (look in listOf(SceneArt.story, Images.blurred)) Images.prefetch(url, SceneArt.SOFT_W, look = look) }
        if (logo != null) front.title(name, logo, Images.logoFor(metaId))
        if (savedInstanceState == null && Entrance.moves()) { marks.alpha = 0f; front.enter(intent.getFloatArrayExtra("logoAt"), quick = intent.getBooleanExtra("quick", false), ::cameIn) } else inPlace = true
        (initialArt ?: poster)?.let(::showArt)

        fun show(m: Meta) {
            meta = m
            (m.background ?: initialArt ?: poster)?.let(::showArt)
            if (richCast.none { it.tmdbId != null }) richCast = m.castMembers // else the names with their faces are here already
            certificate = m.certification ?: certificate
            refresh()
            if (!similarRequested) { similarRequested = true; loadSimilar() }
            loadRichCast()
            loadExtras()
            if (!certificateRequested && certificate == null && m.id.startsWith("tt")) {
                certificateRequested = true
                background<String?>({ imdbCertificate(m.id) }) { r ->
                    val resolved = r.getOrNull()
                    if (resolved != null && resolved != certificate) {
                        certificate = resolved
                        showHero(meta)
                    }
                }
            }
            if (!letterboxdRequested && Settings.wantsLetterboxd(this, type, m.id)) {
                letterboxdRequested = true
                letterboxdScore = knownLetterboxd(m.id)
                val key = Settings.mdblistKey(this)
                background({ letterboxd(m.id, key, fresh = true) }) { r ->
                    val score = r.getOrNull()
                    if (score != null && score != letterboxdScore) {
                        letterboxdScore = score
                        showHero(meta)
                    }
                }
            }
            if (!trailerRequested && m.id.startsWith("tt")) {
                trailerRequested = true
                background({ imdbTrailerStreams(m.id) }) { r ->
                    val resolved = r.getOrDefault(emptyList())
                    if (resolved.isNotEmpty()) {
                        val hadTrailer = m.trailerStreams.isNotEmpty() || m.trailerYtId != null || imdbTrailers.isNotEmpty()
                        imdbTrailers = resolved
                        if (!hadTrailer) showHero(meta)
                    }
                }
            }
        }
        background({
            (Stremio.savedAddons(key) ?: Stremio.addons(key)).savedMeta(type, metaId, episodes = true) to Stremio.savedLibrary(key)?.firstOrNull { it.optString("_id") == libraryId }
        }) { result ->
            result.getOrNull()?.let { (saved, libraryItem) ->
                if (!itemChangedHere && item == null && libraryItem != null) {
                    item = libraryItem
                    refresh()
                }
                if (meta == null) saved?.let(::show)
            }
        }
        background({ Stremio.addons(key).meta(type, metaId, together = true, reportFailure = true, episodes = true) }) { result ->
            val fresh = result.getOrNull()
            if (fresh != null) show(fresh)
            else if (meta == null) {
                val failure = result.exceptionOrNull()?.let(::failureOf) ?: Failure.MISSING
                FailureLog.record(FailureLog.Operation.DETAILS, failure)
                showHero(null, failure)
            }
        }
        background({ Stremio.library(key, listOf(libraryId)).firstOrNull() }) { result ->
            if (!itemChangedHere && !savingEdit) {
                val loaded = result.getOrNull()
                if (loaded != null) item = loaded
                refresh()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (!::scene.isInitialized) return
        scene.move(page == null)
        root.post(minute)
    }

    override fun onStop() {
        if (::scene.isInitialized) { scene.move(false); root.removeCallbacks(minute) }
        super.onStop()
    }

    /** The main button says when the title would end, so it goes on with the clock. */
    private val minute = object : Runnable {
        override fun run() {
            meta?.let { front.dial.show(choices(it)) }
            root.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000)
        }
    }

    // ---------- the title ----------

    /** The art arrives: a touch close, settling back as the page opens (a transform only, no redraw). Then it starts to glide. */
    private fun showArt(own: String) {
        val url = shown ?: own
        if (url != own) scene.add(listOf(own)) // the title's main picture comes right after the one from the page before
        if (heroArt.tag == url) return
        val first = heroArt.tag == null
        val metrics = resources.displayMetrics
        if (first) lend(url)
        heroArt.visibility = if (page == null && !scene.covers) View.VISIBLE else View.INVISIBLE
        Images.load(url, heroArt, metrics.widthPixels, urgent = true, look = SceneArt.front(metrics.widthPixels, metrics.heightPixels),
            failed = { if (url == shown) { shown = null; showArt(own) } }) {
            val color = SceneArt.colorOf(heroArt) ?: BASE
            tint(color)
            refrost()
            heroArt.alpha = 1f
            if (scene.covers) return@load scene.start(url, color)
            if (first) { heroArt.scaleX = ARRIVE; heroArt.scaleY = ARRIVE }
            heroArt.enter(ART_MS).scaleX(1f).scaleY(1f).withEndAction { scene.start(url, color) }.start()
        }
    }

    /** What the page before has left of the picture in memory is there from the first moment on, so nobody waits before a black page. */
    private fun lend(url: String) {
        val copy = Images.copy(url) ?: return
        if (url == initialArt && url != poster) shown = url // it stays, also when the details bring another main picture: that one comes next
        fun put(color: Int) { if (!scene.covers && heroArt.drawable == null) { scene.lend(url, copy, color); tint(color) } }
        SceneArt.colorOf(copy)?.let { return put(it) }
        background({ SceneArt.findColor(copy) }) { r -> r.getOrNull()?.let(::put) }
    }

    private fun tint(color: Int) {
        tone = color
        front.dial.tint = lighter(color, .25f)
        front.tint(color)
        glow()
    }

    /** Stills for the living scene and for the page with the story, and who created a show. */
    private fun loadExtras() {
        if (extras != null) return
        background({ Tmdb.extras(metaId, type) }) { result ->
            val found = result.getOrNull() ?: return@background
            extras = found
            scene.add(found.stills)
            showHero(meta)
            root.postDelayed({ if (!isDestroyed) Images.warm(meta?.background, resources.displayMetrics.widthPixels) }, 600) // after what the page itself needs
        }
    }

    private var inPlace = false // the page has come in
    private val pending = LinkedHashMap<String, () -> Unit>()

    /** What lies above and below the title's page is built once that has come in, so that nothing holds it up. */
    private fun beside(what: String, build: () -> Unit) { if (inPlace) build() else pending[what] = build }

    private fun cameIn() {
        if (inPlace || isDestroyed) return
        inPlace = true
        if ("facts" in pending) pending.remove("story") // comes with them
        val builds = pending.values.toList()
        pending.clear()
        builds.forEach { it() }
    }

    /** Fills the title's page and the story above it. The remote stays where it is. */
    private fun showHero(m: Meta?, failure: Failure? = null) {
        // What comes in while the page does is shown once that's over, all in one go: each time takes a moment, and the page would falter.
        if (!inPlace && m != null && front.told) return beside("facts") { showHero(meta) }
        front.title(m?.name ?: name, titleLogo(m), m?.logo ?: Images.logoFor(metaId))
        if (hero.childCount > 1) hero.removeViewAt(1)
        if (m == null) {
            val error = failed(failure?.let { failureMessage(R.string.details_load_failed, it) }
                ?: getString(R.string.details_load_failed)) { recreate() }
            hero.addView(error, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(44) })
            error.post { if (error.isAttachedToWindow) error.getChildAt(1).requestFocus() }
            return
        }
        val seasons = m.videos.map { it.season }.filter { it > 0 }.distinct().size.takeIf { episodic && it > 0 }?.let(::seasons)
        val facts = listOfNotNull(m.year, seasons, m.runtime) // a show's length is its usual episode's
        val ratings = shownRatings(Settings.ratings(this), m.rating, letterboxdScore)
        front.facts(certificate, facts, m.genres.take(3), ratings)
        front.buttons(choices(m))
        if (page == null && !filmographyOpen && !front.hasFocus()) front.dial.take()
        beside("story") { tellStory(m, facts, ratings) }
    }

    private fun tellStory(m: Meta, facts: List<String>, ratings: List<Pair<String, String>>) {
        val people = peopleInOrder(richCast.ifEmpty { m.directors.map { CastMember(it, role = "director") } + m.castMembers })
        val directors = people.filter { it.isDirector }.map { it.name }
        val creators = extras?.creators.orEmpty().take(2)
        if (!::story.isInitialized) {
            story = underneath(StoryPage(SearchLook(this), m.name, titleLogo(m), onUp = { turn(-1) }, ::showFilmography))
            story.onLight = ::glow
            story.onRest = { person -> background({ Tmdb.personTitles(person) }) {} } // kept, so that OK opens the page at once
        }
        story.show(Story(m.description, certificate, facts, m.genres.take(3),
            by = when {
                episodic -> creators.ifEmpty { null }?.let { getString(R.string.created_by, it.joinToString(", ")) }
                else -> directors.ifEmpty { null }?.let { getString(R.string.directed_by, it.joinToString(", ")) }
            }, ratings = ratings, awards = awardsIn(m.awards).let { won ->
                if (won.oscars > 0) plural(R.plurals.award_oscars, won.oscars)
                else listOfNotNull(won.wins.takeIf { it > 0 }?.let { plural(R.plurals.award_wins, it) },
                    won.nominations.takeIf { it > 0 }?.let { plural(R.plurals.award_nominations, it) }).joinToString(DOT).ifEmpty { null }
            }, people = people))
        mark()
    }

    /** What the page's buttons are now, from left to right. */
    private fun choices(m: Meta): List<Choice> {
        val target = playTarget(m)
        val episode = target?.second
        val resumeAt = item?.let { Library.resumeAt(it, target?.first ?: metaId) } ?: 0L
        val videos = m.videos
        val watched = Library.watched(item, videos)
        val airedVideos = videos.filter { it.season > 0 && isEpisodeAired(it.released) }
        val currentVideoId = item?.optJSONObject("state")?.text("video_id")
        val currentVideo = videos.firstOrNull { it.id == currentVideoId }
        val unairedNext = when {
            // Unfinished playback always resumes
            !episodic || resumeAt > 0 -> null
            // Unpremiered show: first target episode is unaired
            episode != null && !isEpisodeAired(episode.released) -> episode
            // Caught up pointer is unaired
            currentVideo != null && !isEpisodeAired(currentVideo.released) -> currentVideo
            // All aired episodes watched: next in line is unaired
            airedVideos.isNotEmpty() && airedVideos.all { it.id in watched } ->
                videos.firstOrNull { it.season > 0 && !isEpisodeAired(it.released) && it.id !in watched }
            else -> null
        }
        val profile = Profiles.active(this)?.takeIf { it.authKey == key && (type == "movie" || type == "series") }
        val liked = profile != null && libraryId in Library.savedLiked(this, profile.id)
        val disliked = profile != null && libraryId in Library.savedNotForMe(this, profile.id)
        val aired = Library.airedEpisodes(videos, ::isEpisodeAired)
        val allWatched = Library.seen(item, videos, ::isEpisodeAired)
        val inList = Library.inList(item)
        val videoId = target?.first ?: metaId

        fun play(): Choice {
            if (unairedNext != null) {
                val airDate = airDay(unairedNext.released) ?: getString(R.string.details_airs_soon)
                return Choice(HeroControlFocus.PLAY, getString(R.string.action_episodes), R.drawable.ic_chevron_down,
                    aside = getString(if (airedVideos.isEmpty()) R.string.details_premiere else R.string.details_up_to_date,
                        unairedNext.season, unairedNext.episode, airDate)) { turn(1) }
            }
            val duration = item?.optJSONObject("state")?.optLong("duration") ?: 0L
            val number = episode?.let { "S${it.season} E${it.episode}" }
            return Choice(HeroControlFocus.PLAY, getString(if (resumeAt > 0) R.string.action_resume else R.string.action_play), R.drawable.ic_play,
                aside = listOfNotNull(number, endsIn(msLeft(duration, resumeAt, m.runtime))).joinToString(DOT).ifEmpty { null },
                part = if (resumeAt > 0 && duration > 0) resumeAt.toFloat() / duration else 0f,
                // Held OK: every source, to choose one by hand.
                hold = { openSources(videoId, startOver = false, pick = true) }) { openSources(videoId, startOver = false) }
        }

        fun rate(like: Boolean): Choice {
            val on = if (like) liked else disliked
            val words = if (!like) R.string.action_not_for_me else if (on) R.string.rated_liked else R.string.action_like
            val icon = if (like) { if (on) R.drawable.ic_like_on else R.drawable.ic_like } else { if (on) R.drawable.ic_not_for_me_on else R.drawable.ic_not_for_me }
            return Choice(if (like) HeroControlFocus.LIKE else HeroControlFocus.NOT_FOR_ME, getString(words), icon) {
                saveMark(profile!!, type, libraryId, m.name, m.poster ?: poster, like, !on) { title ->
                    if (title != null) {
                        itemChangedHere = true
                        item = title
                    }
                    meta?.let(::showHero)
                }
            }
        }

        return dialOrder(
            resuming = resumeAt > 0, waiting = unairedNext != null, sources = !Settings.alwaysList(this),
            trailer = m.trailerStreams.isNotEmpty() || m.trailerYtId != null || imdbTrailers.isNotEmpty(),
            watched = type == "movie" || aired.isNotEmpty(), marks = profile != null,
        ).map { control ->
            when (control) {
                HeroControlFocus.PLAY -> play()
                HeroControlFocus.TRAILER -> Choice(control, getString(R.string.action_trailer), R.drawable.ic_trailer) { playTrailer(m) }
                HeroControlFocus.WATCHED -> Choice(control, getString(if (allWatched) R.string.card_watched else R.string.action_mark_watched),
                    if (allWatched) R.drawable.ic_watched_on else R.drawable.ic_watched) {
                    if (type == "movie") markWatched(!allWatched) { if (allWatched) Library.markTitleUnwatched(it) else Library.markTitleWatched(it) }
                    else showWatchedMenu(allWatched)
                }
                HeroControlFocus.START_OVER -> Choice(control, getString(R.string.action_start_over), R.drawable.ic_start_over) { openSources(videoId, startOver = true) }
                HeroControlFocus.SOURCES -> Choice(control, getString(R.string.action_choose_source), R.drawable.ic_layers) { openSources(videoId, startOver = false, pick = true) }
                HeroControlFocus.LIST -> Choice(control, getString(if (inList) R.string.action_in_list else R.string.action_add_to_list),
                    if (inList) R.drawable.ic_bookmark_on else R.drawable.ic_bookmark, action = ::toggleList)
                HeroControlFocus.LIKE -> rate(true)
                HeroControlFocus.NOT_FOR_ME -> rate(false)
            }
        }
    }

    private fun seasonName(season: Int) = if (season == 0) getString(R.string.season_specials) else getString(R.string.season_number, season)

    /** What Play opens: the episode Continue Watching points at, or the first episode, or the movie itself. */
    private fun playTarget(m: Meta?): Pair<String, Video?>? {
        val videos = m?.videos.orEmpty()
        item?.let { entry ->
            val saved = Library.savedVideoId(entry)
            if (Library.resumeAt(entry, saved) > 0 || Library.nextEpisodePending(entry)) {
                return saved to videos.firstOrNull { it.id == saved }
            }
        }
        if (videos.isEmpty()) return metaId to null
        val current = item?.optJSONObject("state")?.text("video_id")
        return Library.currentEpisode(videos, current, Library.watched(item, videos), ::isEpisodeAired)?.let { it.id to it }
    }

    private fun markWatched(on: Boolean, change: (JSONObject) -> Unit) = editLibrary(change) {
        refresh(move = page == null)
        toast(if (on) R.string.marked_watched else R.string.marked_unwatched)
    }

    /** A show's page is about one episode and the whole show at once, so it asks which of the two was watched. */
    private fun showWatchedMenu(allWatched: Boolean) {
        val videos = meta?.videos.orEmpty()
        val episode = playTarget(meta)?.second?.takeIf { isEpisodeAired(it.released) }
        val seen = episode != null && episode.id in Library.watched(item, videos)
        val options = listOfNotNull(
            episode?.let { "S${it.season} E${it.episode}$DOT${getString(if (seen) R.string.action_mark_unwatched else R.string.action_mark_watched)}" },
            getString(if (allWatched) R.string.mark_show_unwatched else R.string.mark_show_watched))
        choose(meta?.name ?: name, options) { selected ->
            if (episode != null && selected == 0) markWatched(!seen) { Library.markEpisode(it, videos, episode, !seen) }
            else markWatched(!allWatched) { Library.markShow(it, videos, !allWatched, ::isEpisodeAired) }
        }
    }

    private fun toggleList() {
        val profile = Profiles.active(this)?.takeIf { it.authKey == key } ?: return
        val dates = Library.listDates(this, profile.id)
        val add = !Library.inList(item)
        editLibrary({ Library.setInList(it, add) }, R.string.list_update_failed, listDates = dates) {
            meta?.let(::showHero)
        }
    }

    // ---------- the episodes ----------

    /**
     * Fills the guide, also while it's open: fresh details, or the way back from the player. It moves only when Play now
     * opens another episode than before; else the remote stays where the viewer left it.
     */
    private fun buildGuide(videos: List<Video>, move: Boolean) {
        if (!::guide.isInitialized) {
            guide = SeasonRows(SearchLook(this), meta?.name ?: name, titleLogo(meta), meta?.background ?: initialArt ?: poster,
                onOpen = { video ->
                    val all = meta?.videos.orEmpty()
                    val next = all.getOrNull(all.indexOfFirst { it.id == video.id } + 1)?.id
                    openSources(video.id, startOver = false, next = next, label = "S${video.season} E${video.episode}")
                }, onHold = ::episodeMenu).apply { visibility = View.GONE }
            root.addView(guide, FrameLayout.LayoutParams(-1, -1))
        }
        val target = playTarget(meta)?.first
        guide.show(seasonsOf(videos), target.takeIf { move && (page !== guide || it != guideTarget) })
        if (move) guideTarget = target
    }

    /** The seasons as the guide shows them; the specials come after the real ones. */
    private fun seasonsOf(videos: List<Video>): List<Season> {
        val watched = Library.watched(item, videos)
        val blur = Settings.blurThumbnails(this)
        val state = item?.optJSONObject("state")
        return videos.groupBy { it.season }.toList().sortedBy { (season, _) -> season == 0 }.map { (season, episodes) ->
            val seen = episodes.count { it.id in watched }
            Season(season, seasonName(season), if (seen > 0) getString(R.string.season_progress, seen, episodes.size) else plural(R.plurals.episodes, episodes.size),
                done = seen == episodes.size, episodes = episodes.map { video ->
                    val resumeAt = item?.let { Library.resumeAt(it, video.id) } ?: 0L
                    val duration = state?.takeIf { it.text("video_id") == video.id }?.optLong("duration") ?: 0L
                    val aired = isEpisodeAired(video.released)
                    val plain = getString(R.string.episode_number, video.episode)
                    Episode(video, if (video.title.isBlank() || video.title == plain) plain else "${video.episode}. ${video.title}",
                        state = when {
                            !aired -> airDay(video.released)?.let { getString(R.string.airs_on, it) }.orEmpty()
                            video.id in watched -> getString(R.string.card_watched)
                            else -> timeLeft(duration, resumeAt) ?: meta?.runtime.orEmpty()
                        },
                        date = episodeDate(video.released), seen = aired && video.id in watched, aired = aired,
                        progress = (resumeAt.toFloat() / duration).takeIf { resumeAt > 0 && duration > resumeAt },
                        blur = blur && video.id !in watched)
                })
        }
    }

    // ---------- the pages above and below, and a person's titles ----------

    /** The pages from top to bottom; null is the title's own. What's like a film is below it, and above the story of a show, which has its episodes there. */
    private fun pages(): List<Stage?> {
        val like = if (::similar.isInitialized) similar else null
        val episodes = if (::guide.isInitialized) guide else null
        return listOfNotNull(like.takeIf { episodic }, if (::story.isInitialized) story else null) + listOf(null) + listOfNotNull(if (episodic) episodes else like)
    }

    private val stage: Stage? get() = if (filmographyOpen) filmography else page

    /** The page's colour around the clock's digits; none on the black bar of a stage. */
    private fun glow() { clock.glow = stage.let { if (it == null) tone else it.glow } }

    /** The lines at the right edge, and what the arrows lead to. */
    private fun mark() {
        val pages = pages()
        fun name(at: Int) = pages.getOrNull(at)?.let {
            getString(when (it) { is StoryPage -> R.string.details_story_and_cast; is SeasonRows -> R.string.action_episodes; else -> R.string.details_more_like_this })
        }
        val title = pages.indexOf(null)
        front.around(name(title - 1), name(title + 1))
        if (::story.isInitialized) story.above(name(pages.indexOf(story) - 1))
        marks.show(pages.size, pages.indexOf(page))
        val look = SearchLook(this)
        // The faces go on to the edge, so there the lines are beside the story. Rows of cards take the whole width: there they go.
        val y = if (page is StoryPage) look.of(158f) - look.height / 2f else 0f
        marks.animate().translationY(y).alpha(if (filmographyOpen) 0f else 1f).setStartDelay(0).setDuration(SearchLook.GLIDE_MS).setInterpolator(SearchLook.GLIDE)
            .withEndAction { if (page is TitleStage) marks.animate().alpha(0f).setStartDelay(700).setDuration(ENTER_MS).start() }.start()
    }

    /** The clock is in line with what's at the top of the page: the logo, or the name of the page above. */
    private fun placeClock() = clock.enter(SearchLook.GLIDE_MS).translationY(
        clockShift(clock.top, clock.bottom)).start()

    private fun clockShift(top: Int, bottom: Int) = SearchLook(this).of(stage?.firstLine ?: Stage.FIRST_LINE) - (top + bottom) / 2f

    /** To the page above this one, with [way] -1, or below it, if there is one. */
    private fun turn(way: Int) {
        cameIn() // the remote is faster than the page
        val pages = pages()
        val to = pages.indexOf(page) + way
        if (!filmographyOpen && to in pages.indices) turnTo(pages[to])
    }

    /** [next], or the title's own page, comes in from where it is, and this one goes out the other way. The title's scene stays a little behind. */
    private fun turnTo(next: Stage?) {
        val last = page
        if (next === last) return
        page = next
        val pages = pages()
        val way = if (pages.indexOf(next) < pages.indexOf(last)) -1f else 1f
        val high = resources.displayMetrics.heightPixels
        val from = (last ?: hero).translationY + way * high // right after this one, also when that was still moving
        if (last == null) {
            scene.move(false)
            hero.enter(SearchLook.TURN_MS).setInterpolator(SearchLook.GLIDE).translationY(-way * high).start()
            scene.enter(SearchLook.TURN_MS).setInterpolator(SearchLook.GLIDE).translationY(-way * high * SearchLook.BEHIND).start()
        } else last.enter(SearchLook.TURN_MS).setInterpolator(SearchLook.GLIDE).translationY(-way * high)
            .withEndAction { if (page !== last) last.visibility = View.GONE }.start()
        if (next == null) {
            hero.visibility = View.VISIBLE
            scene.visibility = View.VISIBLE
            if (!scene.covers) heroArt.visibility = View.VISIBLE
            front.dial.take()
            hero.enter(SearchLook.TURN_MS).setInterpolator(SearchLook.GLIDE).translationY(0f).start()
            scene.enter(SearchLook.TURN_MS).setInterpolator(SearchLook.GLIDE).translationY(0f).withEndAction { if (page == null) scene.move(true) }.start()
        } else {
            when (next) {
                is StoryPage -> next.light(behind())
                is SeasonRows -> next.behind(behind())
            }
            next.animate().cancel()
            next.visibility = View.VISIBLE
            next.alpha = 1f
            next.translationY = from
            next.enter(SearchLook.TURN_MS).setInterpolator(SearchLook.GLIDE).translationY(0f).withEndAction {
                if (page === next) for (view in listOf(hero, scene, heroArt)) view.visibility = View.INVISIBLE
            }.start()
            next.focus()
        }
        glow()
        placeClock()
        mark()
    }

    /** The picture that the story and the episodes open over. Titles like this one have their own. */
    private fun behind() = scene.showing ?: meta?.background ?: initialArt ?: poster

    private fun titleLogo(m: Meta?) = logo ?: m?.logo ?: Images.logoFor(metaId)

    private fun openTitle(title: Meta) = openOver(Intent(this, DetailsActivity::class.java)
        .putExtra("type", title.type).putExtra("id", title.id).putExtra("name", title.name).putExtra("logo", title.logo ?: Images.logoFor(title.id))
        .putExtra("poster", title.poster).putExtra("background", title.background), title.background)

    private fun <T : Stage> underneath(stage: T): T = stage.apply { visibility = View.GONE; root.addView(this, FrameLayout.LayoutParams(-1, -1)) }

    private fun editLibrary(change: (JSONObject) -> Unit, title: Int = R.string.library_edit_failed,
                            previous: Failure? = null, listDates: SharedPreferences? = null, done: () -> Unit) {
        if (savingEdit) return
        savingEdit = true
        val entry = Library.newItem(libraryId, type, meta?.name ?: name, meta?.poster ?: poster)
        val profile = Profiles.active(this)?.takeIf { it.authKey == key }
        val dates = listDates ?: profile?.let { Library.listDates(this, it.id) }
        val disliked = profile != null && libraryId in Library.savedNotForMe(this, profile.id)
        background({
            Stremio.editLibrary(key, libraryId, entry, dates) {
                val before = it.state.optInt("timesWatched")
                change(it)
                Library.addWatched(it, before, disliked)
            }
        }) { result ->
            savingEdit = false
            if (isFinishing) return@background
            result.onSuccess {
                previous?.let { FailureLog.record(FailureLog.Operation.LIBRARY_EDIT, it, recovered = true) }
                itemChangedHere = true
                item = it
                done()
            }.onFailure {
                val failure = failureOf(it)
                FailureLog.record(FailureLog.Operation.LIBRARY_EDIT, failure)
                choose(getString(title), listOf(getString(R.string.action_try_again), getString(R.string.action_cancel)),
                    getString(failure.message)) { choice -> if (choice == 0) editLibrary(change, title, failure, listDates, done) }
            }
        }
    }

    /** Everything on the page and below it, after the title or what's watched of it changed. */
    private fun refresh(move: Boolean = true) {
        val m = meta ?: return
        if (episodic && m.videos.isNotEmpty()) beside("episodes") { buildGuide(m.videos, move) }
        showHero(m)
    }

    /** OK held on an episode: the source, and what's watched of it, before it and of its season. */
    private fun episodeMenu(video: Video) {
        val videos = meta?.videos.orEmpty()
        val watched = Library.watched(item, videos)
        val isWatched = video.id in watched
        val aired = isEpisodeAired(video.released)
        val seasonWatched = videos.filter { it.season == video.season }.all { it.id in watched }
        val markSeason = if (seasonWatched) R.string.mark_season_unwatched else R.string.mark_season_watched
        val prior = Library.priorEpisodes(videos, video)

        val options = listOfNotNull(R.string.action_choose_source.takeIf { aired },
            (if (isWatched) R.string.action_mark_unwatched else R.string.action_mark_watched).takeIf { aired },
            R.string.action_mark_previous_watched.takeIf { aired && prior.isNotEmpty() }, markSeason)

        val epNumber = if (video.season > 0) "S${video.season} E${video.episode}" else "E${video.episode}"
        val title = video.title.ifBlank { epNumber }
        val message = if (video.title.isNotBlank()) epNumber else null

        choose(title, options.map { if (it == markSeason) getString(it, seasonName(video.season)) else getString(it) }, message = message) { selected ->
            when (options[selected]) {
                R.string.action_choose_source -> {
                    val next = videos.getOrNull(videos.indexOf(video) + 1)?.id
                    openSources(video.id, startOver = false, next = next,
                        label = "S${video.season} E${video.episode}", pick = true)
                }
                R.string.action_mark_watched -> markEpisodeWatched(video, true)
                R.string.action_mark_unwatched -> markEpisodeWatched(video, false)
                R.string.action_mark_previous_watched -> markPreviousEpisodesWatched(video, prior)
                markSeason -> markSeasonWatched(video.season, !seasonWatched)
            }
        }
    }

    private fun markEpisodeWatched(video: Video, watched: Boolean) {
        val videos = meta?.videos.orEmpty()
        editLibrary({ Library.markEpisode(it, videos, video, watched) }) { refresh(move = page == null) }
    }

    private fun markPreviousEpisodesWatched(video: Video, prior: List<Video>) {
        val videos = meta?.videos.orEmpty()
        editLibrary({ entry ->
            val s = entry.state
            Library.markEpisodesWatched(entry, videos, prior.map { it.id })
            s.put("timesWatched", maxOf(1, s.optInt("timesWatched")))
            s.put("video_id", video.id)
            s.put("timeOffset", 0L)
            s.put("flaggedWatched", 0)
            entry.put("_mtime", Library.now())
        }) { refresh(move = page == null) }
    }

    private fun markSeasonWatched(season: Int, watched: Boolean) {
        val videos = meta?.videos.orEmpty()
        val seasonVideos = videos.filter { it.season == season }
        val seasonIds = seasonVideos.map { it.id }.toSet()
        editLibrary({ entry ->
            val s = entry.state

            if (watched) {
                Library.markEpisodesWatched(entry, videos, seasonIds)
                s.put("timesWatched", maxOf(1, s.optInt("timesWatched")))
                val nextEp = Library.nextEpisodeAfterSeason(videos, season)
                if (nextEp != null) {
                    s.put("video_id", nextEp.id)
                    s.put("timeOffset", 0L)
                    s.put("flaggedWatched", 0)
                } else {
                    seasonVideos.lastOrNull()?.let { s.put("video_id", it.id) }
                    s.put("timeOffset", 0L)
                    s.put("flaggedWatched", 1)
                }
            } else {
                Library.unmarkEpisodesWatched(entry, videos, seasonIds)
                seasonVideos.firstOrNull()?.let { firstEp ->
                    s.put("video_id", firstEp.id)
                    s.put("timeOffset", 0L)
                    s.put("flaggedWatched", 0)
                }
            }
            entry.put("_mtime", Library.now())
        }) { refresh(move = page == null) }
    }

    private fun loadSimilar() {
        background({
            val fromAddons = (Stremio.savedAddons(key) ?: Stremio.addons(key)).firstNotNullOfOrNull { addon ->
                runCatching { addon.similar(type, metaId) }.getOrNull()?.takeIf { it.isNotEmpty() }
            }.orEmpty()
            fromAddons.ifEmpty { Tmdb.similar(metaId, type) }
        }) { result ->
            result.getOrNull()?.let { titles ->
                titles.asSequence().filter { it.id != metaId && it.type == type }
                    .distinctBy { it.id }.take(20).toList().takeIf { it.isNotEmpty() }
                    ?.let { list ->
                        val name = meta?.name?.ifBlank { null } ?: name.ifBlank { null }
                        // The way there shows once there's something to see: the page never opens with empty cards.
                        Images.gather(TitlesStage.first(SearchLook(this), list)) {
                            if (!isDestroyed) showSimilar(name?.let { getString(R.string.details_more_like, it) } ?: getString(R.string.details_more_like_this), list)
                        }
                    }
            }
        }
    }

    private fun showSimilar(heading: String, titles: List<Meta>) = beside("similar") {
        if (::similar.isInitialized) root.removeView(similar)
        similar = underneath(TitlesStage(SearchLook(this),
            meta?.background ?: initialArt ?: poster, meta?.poster ?: poster, heading, titles, ::openTitle))
        mark()
    }

    private fun loadRichCast() = background({ Tmdb.cast(metaId, type) }) { result ->
        result.getOrNull()?.takeIf { it.isNotEmpty() }?.let {
            richCast = it
            meta?.let(::showHero)
        }
    }

    private fun showFilmography(actor: CastMember) {
        if (resolvingStreams != null) return
        var canceled = false
        resolvingStreams = object : Cancellable { override fun cancel() { canceled = true } }
        loadingStatus.text = getString(R.string.filmography_loading)
        val mine = resolvingStreams
        // Mostly it's there already: see [StoryPage.onRest].
        root.postDelayed({ if (resolvingStreams === mine) { loadingView.visibility = View.VISIBLE; loadingView.bringToFront() } }, 200)
        background({
            Tmdb.personTitles(actor).ifEmpty {
                // TMDB has nothing: what the add-ons find under the name.
                val creditedTitles = runCatching {
                    Tmdb.personCredits(actor.tmdbId, actor.name, actor.isDirector)
                }.getOrDefault(emptySet())

                val searches = Stremio.addons(key).map { addon -> runCatching { addon.search(actor.name) } }
                // Every add-on failed: the viewer hears why, not an empty list.
                searches.takeIf { it.isNotEmpty() && it.all { r -> r.isFailure } }?.let { throw it.first().exceptionOrNull()!! }
                val allMetas = searches.flatMap { it.getOrNull().orEmpty() }.distinctBy { it.id }.filter { it.id != metaId }

                val actorLower = actor.name.lowercase().trim()

                allMetas.sortedWith(compareByDescending<Meta> { meta ->
                    val metaTitleLower = meta.name.lowercase().trim()
                    var score = 0
                    if (metaTitleLower in creditedTitles || creditedTitles.any { it.contains(metaTitleLower) || metaTitleLower.contains(it) }) {
                        score += 100
                    }
                    if (actor.isDirector) {
                        if (meta.directors.any { it.lowercase().contains(actorLower) || actorLower.contains(it.lowercase()) }) {
                            score += 80
                        }
                    } else {
                        if (meta.cast.any { it.lowercase().contains(actorLower) || actorLower.contains(it.lowercase()) }) {
                            score += 80
                        }
                    }
                    if (score == 0 && metaTitleLower.contains(actorLower)) {
                        score -= 50
                    }
                    score
                }.thenByDescending { it.year ?: "" }).filter { meta ->
                    val metaTitleLower = meta.name.lowercase().trim()
                    val isCredited = metaTitleLower in creditedTitles || creditedTitles.any { it.contains(metaTitleLower) || metaTitleLower.contains(it) }
                        || (if (actor.isDirector) meta.directors.any { it.lowercase().contains(actorLower) } else meta.cast.any { it.lowercase().contains(actorLower) })
                    isCredited || allMetas.size <= 4 || !metaTitleLower.contains(actorLower)
                }.take(16).mapNotNull { found -> found.year?.take(4)?.toIntOrNull()?.let { Credit(found, null, it) } }
            }
        }) { result ->
            if (canceled) return@background
            cancelStreamResolution()
            result.exceptionOrNull()?.let { error ->
                val reason = failureOf(error)
                FailureLog.record(FailureLog.Operation.SEARCH, reason)
                choose(actor.name, listOf(getString(R.string.action_ok)),
                    failureMessage(R.string.filmography_failed, reason, advice = false)) { page?.focus() }
                return@background
            }
            val credits = result.getOrNull().orEmpty()
            if (credits.isEmpty()) {
                choose(actor.name, listOf(getString(R.string.action_ok)),
                    getString(R.string.filmography_empty)) { page?.focus() }
                return@background
            }
            if (filmographyOpen) return@background
            if (::filmography.isInitialized) root.removeView(filmography)
            filmography = underneath(PersonYears(SearchLook(this), actor, creditYears(credits), plural(R.plurals.person_titles, credits.size)) { title ->
                if (title.id == metaId) hideFilmography() else openTitle(title) // this very title is right behind it
            })
            filmographyOpen = true
            filmography.visibility = View.VISIBLE
            filmography.alpha = 0f
            filmography.translationY = dp(28).toFloat()
            filmography.enter().alpha(1f).translationY(0f).withEndAction { if (filmographyOpen) story.visibility = View.INVISIBLE }.start()
            filmography.focus()
            glow(); placeClock(); mark()
        }
    }

    private fun hideFilmography() {
        if (!filmographyOpen) return
        filmographyOpen = false
        val closing = filmography
        story.visibility = View.VISIBLE
        story.focus()
        closing.exit().alpha(0f).translationY(dp(24).toFloat()).withEndAction { closing.visibility = View.GONE }.start()
        glow(); placeClock(); mark()
    }

    // ---------- shared ----------

    private var resolvingStreams: Cancellable? = null
    private lateinit var loadingView: FrameLayout
    private lateinit var loadingStatus: TextView

    private fun cancelStreamResolution() {
        resolvingStreams?.cancel()
        resolvingStreams = null
        if (::loadingView.isInitialized) loadingView.visibility = View.GONE
    }

    private fun playTrailer(m: Meta) {
        if (resolvingStreams != null) return
        val ready = m.trailerStreams + imdbTrailers
        if (ready.isNotEmpty()) {
            startTrailerPlayer(m, ready)
            return
        }
        if (!m.id.startsWith("tt")) {
            openExternalTrailer(m.trailerYtId)
            return
        }
        var canceled = false
        resolvingStreams = object : Cancellable { override fun cancel() { canceled = true } }
        loadingStatus.text = getString(R.string.loading_trailer)
        loadingView.visibility = View.VISIBLE
        loadingView.bringToFront()
        background({ imdbTrailerStreams(m.id) }) { result ->
            if (canceled) return@background
            cancelStreamResolution()
            val streams = result.getOrDefault(emptyList())
            if (streams.isNotEmpty()) {
                imdbTrailers = streams
                startTrailerPlayer(m, streams)
            } else {
                openExternalTrailer(m.trailerYtId)
            }
        }
    }

    private fun startTrailerPlayer(m: Meta, streams: List<Stream>) {
        startActivity(Intent(this, PlayerActivity::class.java)
            .putExtra("type", type)
            .putExtra("id", metaId)
            .putExtra("libraryId", libraryId)
            .putExtra("videoId", "$metaId:trailer")
            .putExtra("name", m.name.ifBlank { name })
            .putExtra("poster", m.poster ?: poster)
            .putExtra("background", scene.showing ?: m.background)
            .putExtra("logo", titleLogo(m))
            .putExtra("isTrailer", true)
            .putExtra("trailerYtId", m.trailerYtId)
            .putExtra("sources", org.json.JSONArray(streams.map { it.toJson() }).toString()))
    }

    private fun openExternalTrailer(ytId: String?) {
        val id = ytId?.takeIf { it.isNotBlank() } ?: return
        val opened = runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("vnd.youtube:$id")))
        }.isSuccess
        if (!opened && runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.youtube.com/watch?v=$id")))
        }.isFailure) choose(getString(R.string.action_trailer), listOf(getString(R.string.action_ok)), getString(R.string.trailer_no_app)) {}
    }

    private fun openSources(videoId: String, startOver: Boolean, next: String? = null, label: String? = null, pick: Boolean = false) {
        if (resolvingStreams != null) return
        val m = meta
        val nextId = next ?: m?.videos?.let { vs -> vs.getOrNull(vs.indexOfFirst { it.id == videoId } + 1)?.id }
        val video = m?.videos?.firstOrNull { it.id == videoId }
        val short = label ?: video?.let { "S${it.season} E${it.episode}" }
        val resumeAt = if (startOver) 0L else item?.let { Library.resumeAt(it, videoId) } ?: 0L
        val intent = Intent(this, StreamsActivity::class.java)
            .putExtra("type", type).putExtra("id", metaId).putExtra("libraryId", libraryId).putExtra("name", m?.name ?: name).putExtra("poster", m?.poster ?: poster)
            .putExtra("videoId", videoId).putExtra("nextVideoId", nextId).putExtra("startOver", startOver).putExtra("pick", pick)
            .putExtra("background", scene.showing ?: m?.background)
            .putExtra("label", listOfNotNull(m?.name ?: name, short).joinToString("  ·  "))
            // For the sources page: the title's logo, the episode's still and "S1 E3 · OutKast".
            .putExtra("logo", titleLogo(m)).putExtra("still", video?.thumbnail).putExtra("runtime", m?.runtime)
            .putExtra("blurStill", Settings.blurThumbnails(this) && video != null && video.id !in Library.watched(item, m?.videos.orEmpty()))
            .putExtra("episode", video?.let { v -> listOfNotNull("S${v.season} E${v.episode}", v.title.takeIf { it.isNotBlank() }).joinToString("  ·  ") })
            .apply { if (shouldIncludeResumeAtExtra(resumeAt, startOver)) putExtra("resumeAt", resumeAt) }

        if (pick || Settings.alwaysList(this)) {
            startActivity(intent)
            return
        }

        startActivity(Intent(this, PlayerActivity::class.java).putExtras(intent))
    }

    override fun onPause() {
        cancelStreamResolution()
        super.onPause()
    }

    // Back from the player: progress, the resume point and My List may have changed.
    override fun onRestart() {
        super.onRestart()
        background({ runCatching { Stremio.library(key, listOf(libraryId)).firstOrNull() }.getOrNull()
            ?: Stremio.savedLibrary(key)?.firstOrNull { it.optString("_id") == libraryId } }) { result ->
            item = result.getOrNull() ?: item
            refresh()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && ::scene.isInitialized) {
            scene.wake()
            if (event.keyCode == KeyEvent.KEYCODE_BACK && resolvingStreams != null) {
                cancelStreamResolution()
                return true
            }
            val first = event.repeatCount == 0 // an arrow that's held doesn't go on to another page
            val stage = stage
            if (event.keyCode in ARROWS && stage != null && stage.hasFocus()) {
                if (!stage.step(event.keyCode) && first) WAYS[event.keyCode]?.let(::turn)
                return true
            }
            if (event.keyCode in ARROWS && stage == null && front.hasFocus()) {
                val way = WAYS[event.keyCode]
                if (way == null) front.dial.step(event.keyCode) else if (first) turn(way)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onBackPressed() {
        when {
            filmographyOpen -> hideFilmography()
            page != null -> turnTo(null)
            else -> super.onBackPressed()
        }
    }

    private companion object {
        val WAYS = mapOf(KeyEvent.KEYCODE_DPAD_UP to -1, KeyEvent.KEYCODE_DPAD_DOWN to 1) // to the page above or below
        val ARROWS = WAYS.keys + setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
    }
}
