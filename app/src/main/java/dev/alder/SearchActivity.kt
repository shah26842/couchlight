package dev.alder

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import java.text.Normalizer
import java.util.concurrent.Future

internal fun searchWords(s: String) = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "").split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }

/** Whether [query] is (part of) this [title]: every word of it is in there. In other scripts, the text itself. */
internal fun namesTitle(query: String, title: String): Boolean {
    val wanted = searchWords(query)
    return if (wanted.isEmpty()) title.contains(query.trim(), ignoreCase = true) else searchWords(title).containsAll(wanted)
}

/** More complete title matches lead; ties retain the installed add-ons' order. */
internal fun <T> rankSearchTitles(items: List<T>, query: String, rating: (T) -> Double? = { null }, title: (T) -> String): List<T> {
    val wanted = searchWords(query)
    if (wanted.isEmpty()) return items
    val articles = setOf("the", "a", "an")
    // "matrix" finds "The Matrix" as fully as the short film "Matrix"; then the better-rated title goes first.
    return items.sortedWith(compareBy<T> { item ->
        val actual = searchWords(title(item)).let { if (wanted.first() !in articles && it.firstOrNull() in articles) it.drop(1) else it }
        when {
            actual == wanted -> 0
            actual.take(wanted.size) == wanted -> 1
            wanted.all { it in actual } -> 2
            actual.joinToString(" ").contains(wanted.joinToString(" ")) -> 3
            else -> 4
        }
    }.thenByDescending { rating(it) ?: 0.0 })
}

internal fun <T> searchAnswersInAddonOrder(answers: Array<List<T>?>): List<T> = answers.filterNotNull().flatten()

// An AI search add-on takes longer than 5 s; the screen waits slightly past the add-on timeout so late answers render.
internal const val SEARCH_TIMEOUT_MS = 20_000
internal const val SEARCH_WAIT = SEARCH_TIMEOUT_MS + 5_000L

/**
 * Search, by voice or by keyboard. Both lead to the same results: a row of movies and a row of shows. Speak listens on
 * the page itself; Type predicts the title from its first letters. The switch at the top goes from one to the other.
 */
class SearchActivity : Screen() {
    private enum class Mode { SPEAK, TYPE, RESULTS }

    private lateinit var look: SearchLook
    private lateinit var menu: SideMenu
    private lateinit var switch: ModeSwitch
    private lateinit var beside: TextView // what was searched for
    private lateinit var finder: AnsweredBy // who found the titles
    private lateinit var askedFor: LinearLayout // the two together
    private lateinit var panes: Map<Mode, FrameLayout>
    private var mode = Mode.TYPE
    private var from = Mode.TYPE // the mode that the results came from
    private var navTabIds = emptyList<String>()

    // The picture behind Type and the results, blurred; two, so one fades into the next.
    private lateinit var scene: FrameLayout
    private lateinit var art: ImageView
    private lateinit var artBack: ImageView

    private val searchTasks = mutableListOf<Future<*>>()
    private var request = 0
    @Volatile private var popular = emptyList<Meta>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        authKey ?: return finish()
        look = SearchLook(this)
        val root = FrameLayout(this).apply { setBackgroundColor(SearchLook.INK); clipChildren = false }
        fun art() = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0f
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply {
                setSaturation(1.35f)
                postConcat(ColorMatrix().apply { setScale(.62f, .62f, .62f, 1f) })
            })
        }
        artBack = art()
        art = art()
        scene = FrameLayout(this).apply {
            addView(artBack, FrameLayout.LayoutParams(-1, -1))
            addView(art, FrameLayout.LayoutParams(-1, -1))
            addView(View(context).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x8C0B0A09.toInt(), 0xB80B0A09.toInt()))
            }, FrameLayout.LayoutParams(-1, -1))
            visibility = View.GONE
        }
        root.addView(scene, FrameLayout.LayoutParams(-1, -1))
        panes = mapOf(Mode.SPEAK to speakPane(), Mode.TYPE to typePane(), Mode.RESULTS to resultsPane())
        panes.values.forEach { root.addView(it.apply { visibility = View.GONE; clipChildren = false }, FrameLayout.LayoutParams(-1, -1)) }

        switch = ModeSwitch(look, onSpeak = { speak() }, onType = { stopSearch(); open(Mode.TYPE) })
        beside = look.oneLine("", 15, 0xCCFBF7F0.toInt(), bold = false).apply { maxWidth = look.of(440) }
        finder = AnsweredBy(look)
        askedFor = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(finder, LinearLayout.LayoutParams(look.of(18), look.of(18)))
            addView(beside, wrap().apply { marginStart = look.of(7) })
        }
        root.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(switch, LinearLayout.LayoutParams(-2, look.of(38)))
            addView(askedFor, wrap().apply { marginStart = look.of(16) })
        }, FrameLayout.LayoutParams(-2, look.of(38)).apply { leftMargin = look.left; topMargin = look.of(26) })
        root.addView(header(), FrameLayout.LayoutParams(-1, -1)) // last: its shade covers the page while it's open
        window.setBackgroundDrawable(null)
        setContentView(root)
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, _ -> menu.style() }

        // The posters of last time are there at once; today's are for the next time.
        wall.show(store.getString(wallKey(), "").orEmpty().split("\n").filter { it.isNotBlank() }.sortedByDescending { Images.copy(it) != null })
        loadPopular()
        loadWatched()
        WellKnown.prepare(sortNames)
        if (!canListen()) {
            switch.visibility = View.GONE // a TV without speech recognition only types
            open(Mode.TYPE)
        } else speak(listen = savedInstanceState == null && intent.getBooleanExtra(Launcher.TALK, false)) // else the page comes first: OK starts the microphone
        // The page comes in like the other tabs: the screen fades in, and its words or its keyboard rise a little.
        if (savedInstanceState == null && Entrance.moves()) Entrance(root, 0).begin {
            for ((i, view) in (if (mode == Mode.SPEAK) listOf(asks) else listOf(line, names, keys)).withIndex()) Entrance.rise(view, look.of(Entrance.TAB), after = 50L * i, fade = false)
        }
    }

    override fun finish() { left = true; super.finish() }

    /** The remote's button for Search, while Search is there already. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!::menu.isInitialized) return
        if (intent.getBooleanExtra(Launcher.TALK, false) && canListen()) speak() else if (menu.hasFocus()) focusPage()
    }

    override fun onRestart() {
        super.onRestart()
        if (::menu.isInitialized && menu.hasFocus()) focusPage() // Settings was opened from the menu
    }

    override fun onResume() {
        super.onResume()
        if (!::menu.isInitialized) return
        updateNavTabs()
        wall.drift(mode == Mode.SPEAK)
    }

    override fun onPause() {
        super.onPause()
        if (!::menu.isInitialized) return
        wall.drift(false)
        if (listening) hush()
    }

    override fun onDestroy() {
        voice?.stop()
        stopSearch()
        WellKnown.leave(sortNames)
        stopLooking()
        super.onDestroy()
    }

    /** Shows [next] and puts the remote on it. The page that goes keeps its focus until the new one has it. */
    private fun open(next: Mode) {
        if (next != Mode.SPEAK) hush()
        val before = mode
        mode = next
        if (next != Mode.RESULTS) from = next
        switch.here = if ((if (next == Mode.RESULTS) from else next) == Mode.SPEAK) switch.speak else switch.type
        askedFor.visibility = if (next == Mode.RESULTS) View.VISIBLE else View.GONE
        val pane = panes.getValue(next)
        if (pane.visibility != View.VISIBLE) {
            pane.visibility = View.VISIBLE
            pane.alpha = 0f
        }
        pane.enter().alpha(1f).withEndAction(null).start()
        scene.visibility = if (next == Mode.SPEAK) View.GONE else View.VISIBLE
        wall.drift(next == Mode.SPEAK)
        if (next == Mode.TYPE) predict() // its background too
        focusPage()
        if (before != next) panes.getValue(before).let { old ->
            old.exit().alpha(0f).withEndAction { if (mode != before) old.visibility = View.GONE }.start()
        }
    }

    private var parked = false // the remote is on the switch only because the page had nothing for it yet

    /** Where the remote belongs on the page that's open. */
    private fun focusPage() {
        parked = false
        when (mode) {
            Mode.SPEAK -> switch.speak.requestFocus()
            Mode.TYPE -> keys.focus()
            Mode.RESULTS -> if (!rows.focus() && retry?.requestFocus() != true) parked = switch.here.requestFocus()
        }
    }

    // ---------- Speak ----------

    private lateinit var wall: PosterWall
    private lateinit var light: VoiceLight
    private lateinit var headline: TextView
    private lateinit var examples: LinearLayout
    private lateinit var asks: LinearLayout // the question and the examples below it
    private lateinit var status: TextView
    private var voice: Voice? = null
    private var popUpOnly = false // the TV's recogniser didn't work here, and never has: Google's own window, until Search opens again
    private val listening get() = light.state == VoiceLight.State.WAKING || light.state == VoiceLight.State.LISTENING

    private fun speakPane() = FrameLayout(this).apply {
        wall = PosterWall(look)
        addView(wall, FrameLayout.LayoutParams(-1, -1))
        light = VoiceLight(look, look.left)
        addView(light, FrameLayout.LayoutParams(-1, look.of(240), Gravity.BOTTOM))
        headline = look.words("", 58).apply {
            letterSpacing = -.034f
            if (android.os.Build.VERSION.SDK_INT >= 26) fontVariationSettings = "'wght' 700"
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START // Arabic too starts above its examples
        }
        examples = column(Gravity.START)
        asks = column(Gravity.START).apply {
            addView(headline, LinearLayout.LayoutParams(-1, -2))
            addView(examples, LinearLayout.LayoutParams(-1, -2).apply { topMargin = look.of(24) })
        }
        addView(asks, FrameLayout.LayoutParams(look.of(HEADLINE_W), -2).apply { leftMargin = look.left; topMargin = look.of(118) })
        // One line above the light, on the same edge as the question.
        status = look.oneLine("", 19, SearchLook.WARM).apply { textAlignment = View.TEXT_ALIGNMENT_VIEW_START }
        addView(status, FrameLayout.LayoutParams(look.of(HEADLINE_W), -2, Gravity.BOTTOM).apply { leftMargin = look.left; bottomMargin = look.of(84) })
    }

    private var prompt = ""
    @Volatile private var watched: List<Meta>? = null // the latest first

    /**
     * Another question and other examples than last time. The question goes with the time of day, and one example is
     * about something watched lately, read from the library that's saved on this TV.
     */
    private fun freshen() {
        val shown = store.getString("spokenLines", "").orEmpty().split("\n")
        val random = kotlin.random.Random.Default
        fun lines(array: Int) = resources.getStringArray(array).toList()
        fun keep(lines: List<String>) = store.edit()
            .putString("spokenLines", (store.getString("spokenLines", "").orEmpty().split("\n") + lines).takeLast(SHOWN_LINES).joinToString("\n")).apply()
        val now = java.util.Calendar.getInstance()
        // While Gemini can't help, the page doesn't ask for a description: names, and titles like another, still work.
        val describe = if (Gemini.isReady) listOf(getString(R.string.speak_prompt_describe)) else emptyList()
        prompt = speakPrompt(lines(R.array.speak_prompts) + describe, momentsAt(now.get(java.util.Calendar.DAY_OF_WEEK), now.get(java.util.Calendar.HOUR_OF_DAY)).flatMap {
            lines(when (it) {
                Moment.MORNING -> R.array.speak_prompts_morning
                Moment.AFTERNOON -> R.array.speak_prompts_afternoon
                Moment.EVENING -> R.array.speak_prompts_evening
                Moment.NIGHT -> R.array.speak_prompts_night
                Moment.WEEKEND -> R.array.speak_prompts_weekend
            })
        }, shown, random)
        keep(listOf(prompt))
        fun show(said: List<String>) {
            examples.removeAllViews()
            said.forEach { examples.addView(look.words(it, 16, SearchLook.SOFT, bold = false), wrap().apply { bottomMargin = look.of(9) }) }
            examples.alpha = 0f
            examples.enter(ART_MS).alpha(1f).start()
        }
        val general = if (Gemini.isReady) lines(R.array.speak_examples) else listOf(getString(R.string.speak_names))
        fun examples(titles: List<Meta>) = show(speakExamples(general, lines(R.array.speak_examples_like),
            titles.map { it.name }.filter { it.length <= LONGEST_TITLE }.distinct().take(WATCHED), shown, random).also(::keep))
        examples.removeAllViews()
        watched?.let(::examples) ?: run { onWatched = ::examples }
    }

    private var onWatched: ((List<Meta>) -> Unit)? = null

    /** What the viewer has watched, from the library that's saved on this TV: for the examples, and names to suggest. */
    private fun loadWatched() {
        val profile = Profiles.active(this)
        background({
            profile ?: return@background emptyList<Meta>()
            val notForMe = Library.savedNotForMe(this, profile.id)
            Stremio.savedLibrary(profile.authKey).orEmpty()
                .filter { (it.optString("type") == "movie" || it.optString("type") == "series") && it.optString("_id") !in notForMe }
                .mapNotNull { item -> item.optJSONObject("state")?.text("lastWatched")?.let { it to item } }
                .sortedByDescending { it.first }.mapNotNull { (_, item) ->
                    item.text("name")?.let {
                        Meta(org.json.JSONObject().put("id", item.optString("_id")).put("type", item.optString("type")).put("name", it)
                            .putOpt("poster", item.text("poster")).putOpt("releaseInfo", item.text("year")))
                    }
                }.also { watched = it; known.sort() }
        }) { found ->
            val titles = found.getOrDefault(emptyList())
            watched = titles
            onWatched?.invoke(titles)
            onWatched = null
            predict()
        }
    }

    /** The words as they're heard, or the question, in the largest letters that leave room for what's below. */
    private fun hear(words: String) {
        headline.text = words.ifEmpty { prompt }
        examples.visibility = if (words.isEmpty()) View.VISIBLE else View.GONE
        val width = look.of(HEADLINE_W)
        val room = look.of(if (words.isEmpty()) 190 else 300)
        for (size in listOf(58, 50, 43, 36, 30, 25)) {
            headline.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, look.of(size).toFloat())
            headline.setLineSpacing(look.of(size * 1.05) - headline.paint.getFontMetricsInt(null).toFloat(), 1f)
            headline.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            if (headline.measuredHeight <= room && headline.text.split(' ').all { headline.paint.measureText(it) <= width }) break
        }
    }

    private fun still(words: Int = R.string.speak_press_ok) {
        light.state = VoiceLight.State.STILL
        status.setText(words)
        status.setTextColor(SearchLook.WARM)
    }

    /** [listen] only on a press of OK, or of the remote's button for Search: coming to the page another way leaves the microphone off. */
    private fun speak(listen: Boolean = true) {
        stopSearch()
        if (mode != Mode.SPEAK || prompt.isEmpty()) freshen() // other words at each visit, the same ones while it's open
        hear("")
        still()
        if (mode != Mode.SPEAK || !switch.speak.isFocused) open(Mode.SPEAK)
        if (listen) listen()
    }

    private val popUp = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)

    private fun hasPopUp() = popUp.resolveActivity(packageManager) != null
    private fun listensItself() = !popUpOnly && SpeechRecognizer.isRecognitionAvailable(this)
    private fun canListen() = hasPopUp() || listensItself()

    private val store get() = getSharedPreferences("search", MODE_PRIVATE)

    /**
     * On the page itself. Google's own window opens only when there's no other way: on a TV that has never managed to
     * listen on the page, or when the microphone was refused twice.
     */
    private fun listen() {
        val refused = store.getInt("micRefused", 0)
        when {
            !listensItself() -> listenInPopUp()
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> listenHere()
            refused >= 2 && hasPopUp() -> listenInPopUp() // Android doesn't ask a third time
            // Also when it was allowed "only this time": Android has taken that back since.
            else -> requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MIC_REQUEST)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val answer = grantResults.firstOrNull() ?: return // no answer yet: the question was interrupted
        if (requestCode != MIC_REQUEST) return
        val granted = answer == PackageManager.PERMISSION_GRANTED
        store.edit().putInt("micRefused", if (granted) 0 else store.getInt("micRefused", 0) + 1).apply()
        if (granted && mode == Mode.SPEAK) listenHere() // else the page says to press OK
    }

    private fun listenHere() {
        hear("")
        wakes()
        val voice = voice ?: Voice(this, object : Voice.Listener {
            override fun onReady() { if (!store.getBoolean("listensHere", false)) store.edit().putBoolean("listensHere", true).apply() }
            override fun onWaking() = wakes()
            override fun onLive() {
                light.state = VoiceLight.State.LISTENING
                status.setText(R.string.speak_listening)
                status.setTextColor(SearchLook.WARM)
            }
            override fun onLevel(level: Float) { light.level = level }
            override fun onWords(words: String) = hear(words)
            override fun onSaid(words: String) = said(words)
            override fun onNothing() = still(R.string.speak_nothing)
            override fun onUnavailable() {
                // A TV that has listened here before can do it again: the next press of OK tries here.
                popUpOnly = hasPopUp() && !store.getBoolean("listensHere", false)
                still(if (popUpOnly) R.string.speak_press_ok else R.string.speak_nothing)
            }
        }).also { voice = it }
        voice.start()
    }

    /** OK was seen, and the microphone comes on: it says so only once it does, for what's said before is lost. */
    private fun wakes() {
        light.state = VoiceLight.State.WAKING
        status.setText(R.string.speak_waking)
        status.setTextColor(SearchLook.SOFT)
    }

    private fun listenInPopUp() {
        still()
        runCatching { @Suppress("DEPRECATION") startActivityForResult(popUp, VOICE_REQUEST) }
    }

    /** Stops listening, without searching. */
    private fun hush(): Unit {
        voice?.stop()
        if (listening) still()
    }

    @Deprecated("Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != VOICE_REQUEST || resultCode != RESULT_OK) return
        data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let(::said)
    }

    /** The words stay on screen, with the light still moving, until there's something to show for them. */
    private fun said(words: String) {
        hear(words)
        light.state = VoiceLight.State.FINDING
        status.setText(R.string.speak_finding)
        search(words, Mode.SPEAK)
    }

    // ---------- Type ----------

    private lateinit var line: TypedLine
    private lateinit var names: NameCards
    private lateinit var keys: SearchKeys
    private lateinit var none: LinearLayout
    private lateinit var recentRow: LinearLayout
    private lateinit var recentHint: TextView
    private var typed = ""
    private val known = Names(WellKnown::fame) { popular + WellKnown.titles + watched.orEmpty() } // the library often leaves the year out
    private val sortNames = { known.sort(); main.post { if (!isDestroyed) predict() }; Unit } // for another thread
    private val answered = mutableSetOf<String>()
    private val lookups = mutableListOf<Future<*>>()
    private var looking: Looking? = null
    private var canSearch = true // whether there's an add-on that offers search
    private val ask = Runnable { lookUp(typed.trim()) }

    /** What the add-ons say to the letters typed last: how many are still to answer, how many did, and what went wrong. */
    private class Looking(val query: String) {
        var open = 1
        var answers = 0
        var failure: Failure? = null
    }

    private fun typePane() = FrameLayout(this).apply {
        line = TypedLine(look)
        addView(line, FrameLayout.LayoutParams(look.width - look.left - look.of(20), look.of(64)).apply { leftMargin = look.left; topMargin = look.of(77) })
        recentRow = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; clipChildren = false }
        addView(recentRow, FrameLayout.LayoutParams(-2, look.of(64)).apply { leftMargin = look.left + look.of(RECENT_X); topMargin = look.of(77) })
        recentHint = look.oneLine(getString(R.string.search_hold_to_remove), 11, SearchLook.SOFT, bold = false).apply { visibility = View.INVISIBLE }
        addView(recentHint, FrameLayout.LayoutParams(-2, -2).apply { leftMargin = look.left + look.of(RECENT_X + 4); topMargin = look.of(129) })
        names = NameCards(look, onFocus = { ambient(it) }, onOpen = { openTitle(it, it.name) })
        addView(names, names.place())
        none = column(Gravity.START).apply { visibility = View.GONE }
        addView(none, FrameLayout.LayoutParams(-2, -2).apply { leftMargin = look.left; topMargin = look.of(178) })
        keys = SearchKeys(look, onLetter = { type(typed + it) }, onDelete = { type(typed.dropLast(1)) }, onClear = { type("") },
            onShowAll = { search(typed.trim(), Mode.TYPE) })
        addView(keys, keys.place())
        showRecent()
        predict()
    }

    private fun type(text: String) {
        typed = text.trimStart().replace(Regex(" {2,}"), " ").take(LONGEST)
        main.removeCallbacks(ask)
        stopLooking()
        predict()
        if (typed.isNotBlank() && typed.trim() !in answered) main.postDelayed(ask, TYPING_PAUSE)
    }

    /** What waits to be asked isn't any more. A question that's on its way may finish: its titles often fit the next letters too. */
    private fun stopLooking() {
        lookups.forEach { it.cancel(false) }
        lookups.clear()
        looking = null
    }

    /**
     * Asks the add-ons that offer search, whichever are installed, except those that take too long for it ([Pace]). Each
     * adds its titles as soon as it answers.
     */
    private fun lookUp(query: String) {
        val now = Looking(query)
        looking = now
        lookups += searchPool.submit {
            val loaded = runCatching { Stremio.savedAddons(authKey.orEmpty()) ?: Stremio.addons(authKey.orEmpty()) }
            val able = loaded.getOrDefault(emptyList()).filter { it.searches }.associateBy { it.transportUrl }
            val quick = Pace.ofAddons.toAsk(able.keys.toList())
            main.post {
                if (isDestroyed || looking !== now) return@post
                canSearch = loaded.isFailure || able.isNotEmpty()
                now.open += quick.size
                for (url in quick) lookups += searchPool.submit { lookUp(now, able.getValue(url)) }
                heard(now, answered = !canSearch, loaded.exceptionOrNull()?.let(::failureOf))
            }
        }
    }

    /** Blocks. */
    private fun lookUp(now: Looking, addon: Addon) {
        val answer = runCatching { Pace.ofAddons.timed(addon.transportUrl) { addon.search(now.query) }.filterNot { isAddonMessage(it.name) } }
        answer.onSuccess { known.learn(inTurn(it)) }
        main.post { if (!isDestroyed) heard(now, answer.isSuccess, answer.exceptionOrNull()?.let(::failureOf)) }
        val titles = answer.getOrNull() ?: return
        if (WellKnown.compare(now.query, titles)) sortNames()
        Posters.check(titles) // known by the time OK shows the results
    }

    private fun heard(from: Looking, answered: Boolean, failure: Failure?) {
        from.open--
        if (answered) from.answers++
        if (failure != null) from.failure = failure
        if (from.open == 0 && from.answers > 0) this.answered += from.query
        predict()
        // Every add-on was busy with earlier letters: now one is free for these.
        looking?.takeIf { it !== from && it.open == 0 && it.answers == 0 && it.failure == null }?.let { lookUp(it.query) }
    }

    /** Shows what's known for the letters so far, at once; an answer on its way adds to it. */
    private fun predict() {
        val empty = typed.isBlank()
        val failure = looking?.takeIf { it.open == 0 && it.answers == 0 }?.failure
        // While the remote is on the cards they keep their places, and what's new comes after them.
        val there = if (names.hasFocus()) names.titles.map { it.type to it.id } else emptyList()
        val matches = known.matches(typed).sortedBy { m -> there.indexOf(m.item.type to m.item.id).let { if (it < 0) there.size else it } }
        val best = matches.firstOrNull()?.takeIf { !it.late }
        when {
            empty -> line.show("", getString(R.string.type_hint))
            best == null -> line.show(typed, "")
            else -> line.show(best.name.substring(best.from, best.end) + (if (typed.endsWith(' ')) " " else ""), best.rest(typed))
        }
        recentRow.visibility = if (empty) View.VISIBLE else View.GONE
        if (!empty) recentHint.visibility = View.INVISIBLE
        keys.light(if (empty) emptySet() else nextLetters(typed, matches))
        val shown = if (empty) popular.take(NAMES) else matches.take(NAMES).map { it.item }
        // Between two letters nothing may match yet: the cards stay until the answer says that nothing does.
        val waiting = !empty && shown.isEmpty() && failure == null && typed.trim() !in answered
        if (!waiting) {
            if (shown.isEmpty() && names.hasFocus()) keys.focus()
            names.show(shown)
        }
        none.visibility = if (!empty && !waiting && shown.isEmpty()) View.VISIBLE else View.GONE
        if (none.visibility == View.VISIBLE) {
            none.removeAllViews()
            none.addView(look.words(if (failure == null) getString(R.string.type_none) else failureMessage(R.string.search_unavailable, failure), 20))
            val hint = if (Gemini.isReady) R.string.type_none_describe else if (canSearch) R.string.type_none_add_ons else R.string.search_no_add_on
            if (failure == null) none.addView(look.words(getString(hint), 16, SearchLook.SOFT, bold = false), wrap().apply { topMargin = look.of(8) })
        }
        if (mode == Mode.TYPE && !names.hasFocus()) shown.firstOrNull()?.let(::ambient)
    }

    private fun wallKey() = "wall:${Profiles.active(this)?.id.orEmpty()}"

    private fun recentKey() = "recent:${Profiles.active(this)?.id.orEmpty()}"

    private fun recent() = getSharedPreferences("search", MODE_PRIVATE).getString(recentKey(), "").orEmpty()
        .split("\n").filter { it.isNotBlank() }

    private fun remember(query: String) = keepRecent(listOf(query) + recent().filterNot { it.equals(query, ignoreCase = true) })

    private fun keepRecent(values: List<String>) {
        getSharedPreferences("search", MODE_PRIVATE).edit().putString(recentKey(), values.take(RECENT).joinToString("\n")).apply()
        showRecent()
    }

    /** The last searches, beside the empty line. Hold OK to take one away. */
    private fun showRecent() {
        recentRow.removeAllViews()
        recent().take(RECENT).forEach { query ->
            recentRow.addView(chip(query).apply {
                maxWidth = look.of(112)
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.END
                contentDescription = getString(R.string.search_recent_hint, query)
                val style = onFocusChangeListener
                setOnFocusChangeListener { v, has ->
                    style.onFocusChange(v, has)
                    recentHint.visibility = if (has) View.VISIBLE else View.INVISIBLE
                }
                setOnClickListener { type(query); search(query, Mode.TYPE) }
                setOnLongClickListener {
                    choose(getString(R.string.search_remove_recent),
                        listOf(getString(R.string.search_remove_query, query), getString(R.string.action_cancel))) { picked ->
                        if (picked != 0) return@choose
                        keys.focus()
                        keepRecent(recent().filterNot { it == query })
                    }
                    true
                }
            }, wrap().apply { marginEnd = look.of(7) })
        }
    }

    // ---------- Results ----------

    private lateinit var rows: TitleRows
    private lateinit var message: LinearLayout
    private lateinit var note: TextView
    private var retry: View? = null

    private fun resultsPane() = FrameLayout(this).apply {
        rows = TitleRows(look, label = { getString(if (it == "movie") R.string.tab_movies else R.string.tab_shows) },
            onFocus = { ambient(it) }, onOpen = { openTitle(it, asked) }, onMore = { more(it) })
        addView(rows, FrameLayout.LayoutParams(-1, -1))
        message = column(Gravity.START).apply { visibility = View.GONE }
        addView(message, FrameLayout.LayoutParams(look.of(640), -2).apply { leftMargin = look.left; topMargin = look.of(118) })
        note = look.oneLine("", 12, SearchLook.SOFT, bold = false)
        addView(note, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM).apply { leftMargin = look.left; bottomMargin = look.of(16) })
    }

    private var asked = ""
    private var more: (String) -> Unit = {} // OK on the tile at the end of a row

    private fun openTitle(meta: Meta, query: String) {
        val art = meta.background ?: Images.backgroundFor(meta.id) // as on its card
        if (query.isNotEmpty()) remember(query)
        openOver(Intent(this, DetailsActivity::class.java)
            .putExtra("type", meta.type).putExtra("id", meta.id).putExtra("name", meta.name).putExtra("logo", meta.logo ?: Images.logoFor(meta.id))
            .putExtra("poster", meta.poster).putExtra("background", art), art)
    }

    /** The titles, on the results screen; from Speak it opens now, with the first ones. */
    private fun show(titles: List<Pair<String, List<Meta>>>, more: Set<String> = emptySet()) {
        clearMessage()
        rows.show(titles, more, asked)
        if (mode != Mode.RESULTS) open(Mode.RESULTS) else if (!menu.hasFocus() && (parked || !switch.hasFocus())) focusPage()
    }

    private fun clearMessage() {
        message.visibility = View.GONE
        retry = null
    }

    /** Words in place of the rows: still looking, nothing found, or what went wrong. */
    private fun say(words: String, busy: Boolean = false, again: (() -> Unit)? = null) {
        rows.clear()
        val had = message.hasFocus()
        message.removeAllViews()
        if (busy) message.addView(ring(), LinearLayout.LayoutParams(look.of(34), look.of(34)).apply { bottomMargin = look.of(16) })
        message.addView(look.words(words, 24))
        retry = again?.let { run -> pill(R.string.action_try_again).apply { setOnClickListener { run() } } }
        retry?.let { message.addView(it, wrap().apply { topMargin = look.of(18) }) }
        message.visibility = View.VISIBLE
        if (mode != Mode.RESULTS) open(Mode.RESULTS) else if (had || currentFocus == null || parked || !(menu.hasFocus() || switch.hasFocus())) focusPage()
    }

    private fun stopSearch() {
        ++request
        searchTasks.forEach { it.cancel(true) }
        searchTasks.clear()
    }

    private fun loadPopular() = background({
        val addons = Stremio.savedAddons(authKey.orEmpty()).orEmpty().ifEmpty { Stremio.addons(authKey.orEmpty()) }
        // Popular or trending first, then any other; one that fails or comes back empty gives way to the next.
        var failure: Throwable? = null
        fun best(type: String) = addons.flatMap { it.catalogs }.filter { it.type == type }
            .sortedByDescending { it.name.contains("popular", true) || it.name.contains("trending", true) }.take(4).asSequence()
            .map { c ->
                runCatching { c.addon.savedCatalog(c)?.takeIf { it.isNotEmpty() } ?: c.addon.catalog(c) }.onFailure { failure = it }
                    .getOrDefault(emptyList()).filterNot { isAddonMessage(it.name) }.take(PER_TYPE)
            }.firstOrNull { it.isNotEmpty() }.orEmpty()
        inTurn(best("movie") + best("series")).ifEmpty { throw failure ?: java.io.IOException("no popular titles") }
    }) { answer ->
        answer.onFailure { FailureLog.record(FailureLog.Operation.SEARCH, failureOf(it)) }
        popular = answer.getOrDefault(emptyList())
        searchPool.execute { sortNames() }
        val posters = popular.mapNotNull { it.poster }
        wall.show(posters.sortedByDescending { Images.copy(it) != null }) // first those that a page before has left in memory
        if (posters.isNotEmpty()) store.edit().putString(wallKey(), posters.take(WALL).joinToString("\n")).apply()
        predict()
    }

    private fun search(query: String, by: Mode, previous: Failure? = null) {
        stopSearch()
        val token = request
        from = by
        asked = query
        note.text = ""
        beside.text = "“${query.ifEmpty { getString(R.string.search_popular) }}”"
        finder.show(gemini = false)
        rows.clear()
        if (query.isEmpty()) {
            if (popular.isNotEmpty()) return show(searchRows("", popular, emptyList()))
            return say(getString(R.string.search_popular_unavailable)) { loadPopular(); open(Mode.TYPE) }
        }
        // What the predictions found already is there at once; the other add-ons add to it.
        val predicted = known.matches(query).map { it.item }
        if (by == Mode.TYPE) {
            if (predicted.isNotEmpty()) show(searchRows(query, predicted, emptyList())) else say(getString(R.string.speak_finding), busy = true)
        }
        background({ Stremio.savedAddons(authKey.orEmpty()) ?: Stremio.addons(authKey.orEmpty()) }) { loaded ->
            if (token != request) return@background
            val addons = loaded.getOrElse {
                val failure = failureOf(it)
                FailureLog.record(FailureLog.Operation.SEARCH, failure)
                return@background say(failureMessage(R.string.search_unavailable, failure, source = "Stremio")) { search(query, by, failure) }
            }
            // A search for anime alone is a question of its own: the other titles don't wait for it.
            val asks = addons.map { it to it.onlyAnime } + addons.filter { it.searchesAnime }.map { it to true }
            val answers = arrayOfNulls<List<Meta>>(asks.size)
            val failures = arrayOfNulls<Failure>(asks.size)
            var completed = 0
            var finished = false
            var patient = true
            val own = watched.orEmpty()
            var described = emptyList<Meta>()
            var trouble: Throwable? = null
            var byGemini = false // and it can find more of them
            var geminis = false // the described titles are Gemini's, also while it's still looking for others
            val extra = mutableMapOf<String, List<Meta>>() // what More brought, by type
            var asking = false
            var waiting = false
            lateinit var update: () -> Unit
            fun of(anime: Boolean) = searchAnswersInAddonOrder(Array(asks.size) { i -> answers[i].takeIf { asks[i].second == anime } })
            fun found() = withAnime(query, predicted + of(anime = false), of(anime = true))
                .filter { it.type == "movie" || it.type == "series" }
                .filterNot { isAddonMessage(it.name) }
                .distinctBy { it.type to it.id }
            fun settled() = finished || completed == asks.size
            // A description, not a name: Gemini knows what it means, or else what comes closest without it.
            fun describe() {
                val found = found()
                if (asking || carriesName(query, found) || !describesTitles(query, found.map { it.name }, true, settled())) return
                asking = true
                waiting = true
                fun early(titles: List<Meta>, gemini: Boolean) = main.post {
                    if (isDestroyed || token != request || !waiting) return@post
                    described = titles
                    geminis = gemini
                    update()
                }
                background({ Descriptions.answer(query, addons, own, ::early) }) { answer ->
                    if (token != request) return@background
                    waiting = false
                    described = answer.getOrNull()?.titles.orEmpty()
                    trouble = answer.getOrNull()?.trouble
                    byGemini = answer.getOrNull()?.byGemini == true
                    geminis = byGemini
                    update()
                }
            }
            update = update@{
                if (token != request) return@update
                if (settled()) describe()
                val found = found()
                // Add-ons only match the words of a description: those titles wait for the ones that fit it, within reason.
                if (patient && query.contains(' ') && !carriesName(query, found) && (waiting && described.isEmpty() || !asking && !settled())) {
                    if (by == Mode.TYPE && rows.isEmpty && waiting && Gemini.isReady) say(getString(R.string.gemini_looking), busy = true)
                    return@update
                }
                val titles = searchRows(query, found, described, PER_TYPE)
                    .map { (type, list) -> type to (list + extra[type].orEmpty()).distinctBy { it.id } }
                val endless = if (!byGemini) emptySet() else
                    titles.filter { (type, list) -> list.size < LONGEST_ROW && described.any { it.type == type } }.map { it.first }.toSet()
                if (titles.isNotEmpty()) show(titles, endless)
                finder.show(gemini = geminis && described.isNotEmpty())
                if (!settled() || waiting) return@update
                val failure = searchFailure(failures.filterNotNull(), completed, asks.size)
                if (failure != null) FailureLog.record(FailureLog.Operation.SEARCH, failure)
                else previous?.let { FailureLog.record(FailureLog.Operation.SEARCH, it, recovered = true) }
                val gemini = trouble?.takeIf { it !is Tmdb.Unreachable }?.let { geminiFailure(it) + " " }.orEmpty()
                when {
                    titles.isNotEmpty() -> note.text = if (trouble != null) gemini + getString(R.string.search_closest)
                        else failure?.let { failureMessage(R.string.search_incomplete, it, advice = false) }.orEmpty()
                    failure != null -> say(failureMessage(R.string.search_unavailable, failure)) { search(query, by, failure) }
                    popular.isNotEmpty() -> { // never an empty page
                        show(searchRows("", popular, emptyList()))
                        note.text = gemini + getString(if (addons.any { it.searches }) R.string.search_popular_instead else R.string.search_no_add_on)
                    }
                    addons.none { it.searches } -> say(getString(R.string.search_no_add_on))
                    else -> say(getString(R.string.search_no_matches))
                }
            }
            more = { type ->
                rows.looking(type)
                val given = (described + extra[type].orEmpty()).filter { it.type == type }
                background({ Gemini.more(query, type == "movie", given) }) { answer ->
                    if (token != request) return@background
                    val new = answer.getOrNull().orEmpty().filterNot { rows.has(it) }
                    val failure = answer.exceptionOrNull()
                    if (new.isEmpty()) return@background rows.tell(type, failure?.let(::geminiFailure) ?: getString(R.string.search_more_none), again = failure != null)
                    extra[type] = extra[type].orEmpty() + new.sortedByDescending(Posters::has)
                    update()
                }
            }
            if (addons.isEmpty()) { finished = true; return@background update() }
            main.postDelayed({ if (!isDestroyed && token == request && !finished) { finished = true; update() } }, SEARCH_WAIT)
            // A slow add-on shouldn't hold a description up, nor a slow answer to it what the add-ons found.
            main.postDelayed({ if (!isDestroyed && token == request) { describe(); update() } }, DESCRIBE_AFTER)
            main.postDelayed({ if (!isDestroyed && token == request) { patient = false; update() } }, PATIENCE)
            val sofar = predicted.toMutableList()
            asks.forEachIndexed { index, (addon, anime) ->
                searchTasks += searchPool.submit {
                    val answer = runCatching { addon.searchCatalogs(query, anime) }
                    answer.getOrNull()?.let { (titles, _) ->
                        // Before they're shown, so the two rows don't change places later. The movie may come from one add-on, the show from another.
                        WellKnown.compare(query, synchronized(sofar) { sofar += titles.filter { it.type == "movie" || it.type == "series" }; sofar.toList() })
                        Posters.check(titles)
                    }
                    main.post {
                        if (isDestroyed || token != request || finished) return@post
                        completed++
                        answer.fold({ (titles, error) ->
                            answers[index] = titles
                            failures[index] = error?.let(::failureOf)
                        }, { failures[index] = failureOf(it) })
                        update()
                    }
                }
            }
        }
    }

    /** The blurred picture behind the page takes the colours of [meta]. */
    private fun ambient(meta: Meta) {
        val url = meta.widePicture() ?: return
        if (url == art.tag) return
        art.animate().cancel()
        if (art.drawable != null) { artBack.setImageDrawable(art.drawable); artBack.alpha = art.alpha.coerceAtLeast(artBack.alpha) }
        art.alpha = 0f
        Images.load(url, art, 480, orElse = meta.poster, look = Images.blurred) { art.enter(ART_MS).alpha(1f).start() }
    }

    // ---------- the menu and the remote ----------

    // The add-ons' catalog types, for Live and the per-type tabs that Home shows too.
    private var catalogTypes: List<String> = emptyList()

    private fun header(): View {
        menu = SideMenu(this, Profiles.active(this)?.name?.take(1)?.uppercase() ?: "A",
            onSettings = { startActivity(Intent(this, SettingsActivity::class.java)) })
        menu.updateDot.visibility = if (Updates.hasUpdate(this)) View.VISIBLE else View.GONE
        menu.here = menu.item(getString(R.string.nav_search), R.drawable.ic_search).apply { setOnClickListener { focusPage() } }
        updateNavTabs()
        background({ Stremio.savedAddons(authKey.orEmpty()).orEmpty().flatMap { a -> a.catalogs.map { it.type } } }) { r ->
            r.getOrNull()?.takeIf { it.isNotEmpty() }?.let { catalogTypes = it; updateNavTabs() }
        }
        return menu
    }

    private fun updateNavTabs() {
        // The page goes to MainActivity by its English name; the menu shows it in the viewer's language.
        val pages = mapOf(
            "home" to ("Home" to getString(R.string.tab_home)),
            "discover" to ("Discover" to getString(R.string.tab_discover)),
            "shows" to ("Shows" to getString(R.string.tab_shows)),
            "movies" to ("Movies" to getString(R.string.tab_movies)),
            "live" to ("Live" to getString(R.string.tab_live)),
            "library" to ("My Alder" to getString(R.string.tab_my_list)),
        )
        val ids = orderTabs(Settings.tabOrder(this), tabsFor(catalogTypes)).filter { Settings.tabShown(this, it) }
        if (ids == navTabIds) return
        val focusedId = menu.pages.focusedChild?.let { navTabIds.getOrNull(menu.pages.indexOfChild(it)) }
        navTabIds = ids
        menu.pages.removeAllViews()
        ids.forEach { id ->
            if (id == "search") return@forEach menu.add(menu.here!!)
            // A per-type tab ("type:anime") goes to Home's page of that type, which Home names by the type.
            val (page, words) = pages[id] ?: id.removePrefix("type:").let { it to typeTabName(this, it) }
            menu.add(menu.item(words, SideMenu.icon(id)).apply {
                setOnClickListener {
                    startActivity(Intent(this@SearchActivity, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra("page", page))
                    finish()
                }
            })
        }
        menu.style()
        if (focusedId != null) menu.pages.getChildAt(ids.indexOf(focusedId))?.requestFocus()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!::menu.isInitialized || event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        if (menu.onKey(event, leave = ::focusPage)) return true
        val back = event.keyCode == KeyEvent.KEYCODE_BACK
        if (menu.hasFocus() && (back || event.unicodeChar == 0)) return super.dispatchKeyEvent(event) // Back leaves Search
        if (back) {
            if (event.repeatCount == 0) goBack()
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_SEARCH && canListen()) { speak(); return true } // some remotes' mic button
        if (event.keyCode in DIRECTIONS) return steer(event.keyCode, event.repeatCount > 0)
        // A real keyboard types from anywhere on the page.
        if (event.keyCode == KeyEvent.KEYCODE_DEL) { write(typed.dropLast(1)); return true }
        val char = event.unicodeChar.takeIf { it in 32..0xFFFF }?.toChar()
        if (char != null && !char.isISOControl() && !event.isCtrlPressed && !event.isAltPressed) { write(typed + char); return true }
        return super.dispatchKeyEvent(event)
    }

    private fun write(text: String) {
        if (mode != Mode.TYPE) open(Mode.TYPE)
        type(text)
    }

    /** From Type to Speak, without starting the microphone; else to the menu. The results stay as they are beside it. */
    private fun goBack() = if (mode == Mode.TYPE && canListen()) speak(listen = false) else openMenu()

    private fun openMenu() { menu.here?.requestFocus() }

    /** One press of the remote's ring. The page moves the remote itself: what's nearest on screen isn't always what's next. */
    private fun steer(code: Int, held: Boolean): Boolean {
        parked = false
        val left = code == KeyEvent.KEYCODE_DPAD_LEFT
        val right = code == KeyEvent.KEYCODE_DPAD_RIGHT
        val up = code == KeyEvent.KEYCODE_DPAD_UP
        val down = code == KeyEvent.KEYCODE_DPAD_DOWN
        when {
            mode == Mode.SPEAK -> if (left) { if (!held) openMenu() } else if (!up && !held) open(Mode.TYPE)
            switch.hasFocus() -> when {
                down -> if (mode != Mode.TYPE || !focusRecent() && !names.focus()) focusPage()
                left && switch.speak.isFocused -> if (!held) openMenu()
                left -> if (mode == Mode.TYPE) speak(listen = false) else switch.speak.requestFocus()
                right -> switch.type.requestFocus()
            }
            mode == Mode.RESULTS -> if (rows.hasFocus()) {
                if (!rows.step(code)) { if (up) switch.here.requestFocus() else if (left && !held) openMenu() }
            } else if (up) switch.here.requestFocus() else if (left && !held) openMenu()
            recentRow.hasFocus() -> {
                val at = recentRow.indexOfChild(recentRow.focusedChild)
                when {
                    left -> if (at > 0) recentRow.getChildAt(at - 1).requestFocus() else if (!held) openMenu()
                    right -> recentRow.getChildAt(at + 1)?.requestFocus()
                    up -> focusSwitch()
                    else -> if (!names.focus()) keys.focus()
                }
            }
            names.hasFocus() -> when {
                left -> if (!names.step(-1) && !held) openMenu()
                right -> names.step(1)
                up -> if (!focusRecent()) focusSwitch()
                else -> keys.focus()
            }
            keys.hasFocus() -> if (!keys.step(code, held)) {
                if (!names.focus() && !focusRecent()) focusSwitch()
            }
            else -> focusPage()
        }
        return true
    }

    private fun focusSwitch() { if (switch.visibility == View.VISIBLE) switch.here.requestFocus() }

    private fun focusRecent() = recentRow.visibility == View.VISIBLE && recentRow.getChildAt(0)?.requestFocus() == true

    companion object {
        /** Search was closed, and the page below hasn't come in again yet. */
        var left = false

        private const val HEADLINE_W = 510
        private const val SHOWN_LINES = 16 // about four visits
        private const val LONGEST_TITLE = 24
        private const val WATCHED = 8
        private const val RECENT = 4
        private const val RECENT_X = 372 // right of "Movie or show"
        private const val WALL = 25 // posters behind Speak
        private const val PER_TYPE = 20
        private const val LONGEST_ROW = 100
        private const val NAMES = 8
        private const val LONGEST = 80
        private const val TYPING_PAUSE = 150L
        private const val VOICE_REQUEST = 101
        private const val MIC_REQUEST = 102
        private const val DESCRIBE_AFTER = 1_500L
        private const val PATIENCE = 13_000L // the closest titles come before this, however slow Gemini is
        private val DIRECTIONS = setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN)
        private val searchPool = Images.newestFirst(8)
    }
}
