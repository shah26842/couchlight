package dev.alder

import org.json.JSONObject

/** What Settings › Skip intros does with an intro or recap. */
enum class SkipMode { AUTO, BUTTON, OFF }

/**
 * Where an episode's intro and recap are, from the best source for each: the file's own named chapters, then the
 * community databases, then a guess from chapters that only have numbers. Only the first two are [IntroSegment.sure]
 * enough to skip without asking.
 */
object SkipIntro {
    private val SURE_LENGTH = 10_000L..180_000L
    private val GUESS_LENGTH = 30_000L..120_000L
    private const val GUESS_WITHIN = 600_000L // an intro starts in the first 10 minutes
    private const val COLD_OPEN = 120_000L
    private const val SHORTEST = 5_000L // a chapter that starts sooner is only a mark near the start of the intro

    private val opening = Regex("(?i)\\b(opening|op)\\b")
    private val story = Regex("(?i)\\bprologue\\b")
    private val unnamed = Regex("(?i)(chapter|chapitre|kapitel|capítulo|capitulo|capitolo|scene)?\\s*[\\d:.]*")

    private val IntroSegment.isRecap get() = label.contains("recap", ignoreCase = true)

    fun find(chapters: List<MkvChapter>, known: List<IntroSegment>, durationMs: Long, episodic: Boolean): List<IntroSegment> {
        val hasOpening = chapters.any { opening.containsMatchIn(it.title) }
        val named = MkvChapters.findIntroSegments(chapters, durationMs).map { s ->
            val title = chapters.first { it.startMs == s.startMs }.title
            // A prologue is part of the story, and so is an "Intro" next to an "Opening". A film's opening can be too.
            val sure = episodic && s.endMs - s.startMs in SURE_LENGTH && !story.containsMatchIn(title) &&
                (s.label.contains("recap", ignoreCase = true) || !hasOpening || opening.containsMatchIn(title))
            IntroSegment(s.label, s.startMs, s.endMs, sure)
        }
        // Timings from a start of 0 are often wrong for a file whose chapters show a scene before the intro.
        val coldOpen = chapters.any { it.startMs in 1L..COLD_OPEN }
        val timed = known.filterNot { k ->
            (k.startMs == 0L && coldOpen) || (durationMs > 0 && k.endMs > durationMs) || named.any { it.isRecap == k.isRecap || (it.startMs < k.endMs && k.startMs < it.endMs) }
        }.map { it.copy(sure = it.endMs - it.startMs <= SURE_LENGTH.last) }
        val found = named + timed
        val guessed = if (episodic && found.none { !it.isRecap }) guess(chapters).filterNot { g ->
            found.any { it.startMs < g.endMs && g.startMs < it.endMs }
        } else emptyList()
        return (found + guessed).sortedBy { it.startMs }
    }

    /** "Chapter 2", 90 seconds long, a few minutes in: most likely the intro. More than two like it: just short chapters. */
    private fun guess(chapters: List<MkvChapter>): List<IntroSegment> {
        val sorted = chapters.sortedBy { it.startMs }
        if (sorted.size < 3) return emptyList()
        return sorted.zipWithNext().filter { (a, b) ->
            a.startMs <= GUESS_WITHIN && b.startMs - a.startMs in GUESS_LENGTH && unnamed.matches(a.title.trim())
        }.takeIf { it.size <= 2 }.orEmpty().map { (a, b) -> IntroSegment("Skip intro", a.startMs, b.startMs, sure = false) }
    }

    /**
     * When the button for [s] goes: at the earliest end that any source gives, because the timings are often too long for
     * the file at hand. A new chapter in the middle of it also means the intro is over.
     */
    fun buttonEnd(s: IntroSegment, chapters: List<MkvChapter>, timings: List<IntroSegment>): Long {
        val ends = timings.filter { it.isRecap == s.isRecap && it.startMs < s.endMs && it.endMs > s.startMs }.map { it.endMs } +
            chapters.map { it.startMs }.filter { it - s.startMs >= SHORTEST }
        return minOf(s.endMs, ends.minOrNull() ?: s.endMs)
    }

    /** TheIntroDB's answer: lists of timings in ms, where no start means the beginning. Second: when the credits start, or 0. */
    fun fromTheIntroDb(json: JSONObject): Pair<List<IntroSegment>, Long> {
        fun list(name: String) = json.optJSONArray(name)?.let { a -> List(a.length()) { a.optJSONObject(it) }.filterNotNull() }.orEmpty()
        fun JSONObject.ms(name: String) = if (isNull(name)) null else optLong(name)
        fun parts(name: String, label: String) = list(name).mapNotNull { s ->
            val start = s.ms("start_ms") ?: 0L
            val end = s.ms("end_ms") ?: return@mapNotNull null
            IntroSegment(label, start, end).takeIf { start >= 0 && end > start }
        }
        val credits = list("credits").mapNotNull { s -> s.ms("start_ms")?.takeIf { it > 0 && (s.ms("end_ms") ?: Long.MAX_VALUE) > it } }
        return parts("recap", "Skip recap") + parts("intro", "Skip intro") to (credits.minOrNull() ?: 0L)
    }
}
