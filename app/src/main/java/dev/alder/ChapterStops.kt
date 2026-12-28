package dev.alder

/** One of the chapters to go to. [Kind.BACK] is where the viewer jumped from, [Kind.NEXT] the next episode. */
internal data class Stop(val title: String, val timeMs: Long, val kind: Kind) {
    enum class Kind { CHAPTER, BACK, NEXT }
}

/** The chapters that Up from the timeline opens, one at a time. Moving through them only chooses: nothing jumps before OK. */
internal object ChapterStops {
    // "Chapter 6", "Part 2", "07" or "00:12:30.000": files have up to twenty of these, and they don't say where they lead.
    private val nameless = Regex("(?i)((chapter|chap|ch|kapitel|chapitre|cap[ií]tulo|capitolo|scene|part|act)\\b\\.?)?[\\s\\d#:.,_-]*")

    /** Whether [chapter] says what it is. The others are left out. */
    fun hasName(chapter: MkvChapter): Boolean = !nameless.matches(chapter.title.trim())

    /**
     * The chapters in [markers], or the [whole] video as one. [back] is the name and time of the place to return to, right
     * beside the chapter that plays at [positionMs], on the side it lies. [next], the next episode, is always last.
     */
    fun of(markers: List<Marker>, durationMs: Long, whole: String, positionMs: Long, back: Pair<String, Long>?, next: String?): List<Stop> {
        val chapters = if (markers.size > 1) markers.map { Stop(it.title, it.timeMs, Stop.Kind.CHAPTER) } else listOf(Stop(whole, 0L, Stop.Kind.CHAPTER))
        val places = chapters.toMutableList()
        back?.let { (title, time) -> places.add(here(chapters, positionMs) + if (time < positionMs) 0 else 1, Stop(title, time, Stop.Kind.BACK)) }
        return places + listOfNotNull(next?.let { Stop(it, durationMs, Stop.Kind.NEXT) })
    }

    /** The chapter that's playing. */
    fun here(stops: List<Stop>, positionMs: Long): Int =
        stops.indexOfLast { it.kind == Stop.Kind.CHAPTER && it.timeMs <= positionMs }.takeIf { it >= 0 }
            ?: stops.indexOfFirst { it.kind == Stop.Kind.CHAPTER }
}
