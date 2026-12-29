package dev.alder

/** When an episode offers the next one. */
internal object UpNext {
    private const val LEAST = 15_000L // to read the offer and press OK
    private const val WAIT = 7_000L // until it starts by itself, once the credits run

    // A chapter's whole name, for "Opening credits" and "After the credits" are something else.
    private val named = Regex("(?i)((end(ing)?|closing) )?credits?( roll)?|end(ing)? titles?|(the )?end(ing)? theme|ending|outro|ed ?\\d*")

    /** Where the file's own [chapters] say the credits start. */
    fun inChapters(chapters: List<MkvChapter>): List<Long> = chapters.filter { named.matches(it.title.trim()) }.map { it.startMs }

    /**
     * Where the credits start in a file of [durationMs]: the first of the [known] timings that can be right for it, or 0.
     * The databases' timings are from one release, and another one is often a minute shorter or longer.
     */
    fun credits(durationMs: Long, known: List<Long>): Long = known.firstOrNull { it in durationMs / 2..durationMs - LEAST } ?: 0L

    /**
     * Whether a file's last chapter is probably its credits, whatever it's called: it starts in the last fifth (eight minutes
     * at most). Not sure enough to offer the next episode by itself, but enough when the viewer goes there.
     */
    fun probably(durationMs: Long, lastChapter: Long): Boolean =
        lastChapter in durationMs - minOf(8 * 60_000L, durationMs / 5)..durationMs - LEAST

    /**
     * How long until the next episode starts by itself, [waitedMs] after the offer: soon if the credits' time is known
     * ([sure]), and otherwise only at the end, for this may still be the story. Null when the end, in [leftMs], is what starts it.
     */
    fun rest(waitedMs: Long, leftMs: Long, sure: Boolean): Long? = (WAIT - waitedMs).coerceAtLeast(0).takeIf { sure && it < leftMs }

    /** How much of that time is over, 0 to 1. [offeredMs] is what was left of the episode when the offer came. */
    fun part(waitedMs: Long, leftMs: Long, offeredMs: Long, sure: Boolean): Float =
        (if (sure && offeredMs > WAIT) waitedMs / WAIT.toFloat() else 1 - leftMs / offeredMs.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)

    /** From here on it's offered: when the credits start, or shortly before the end if nobody knows ([creditsAt] is 0). */
    fun at(durationMs: Long, creditsAt: Long): Long = if (creditsAt > 0) creditsAt else durationMs - (durationMs / 60).coerceIn(20_000L, 45_000L)
}
